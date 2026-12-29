package com.jihoon.voicepilot

import android.annotation.SuppressLint

import android.Manifest
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.AutomaticGainControl
import android.media.audiofx.NoiseSuppressor
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.util.ArrayDeque
import java.util.Locale
import kotlin.math.max
import kotlin.math.sqrt

/**
 * VoicePilot 4단계 · 엔진 B: 자동 VAD 핸즈프리 폴백 + 통합 세션 제어.
 *
 * - [start] 하면 먼저 엔진 A( GeminiLiveClient · Live WebSocket )로 연결을 시도합니다.
 *   · 3~4초 안에 setupComplete 를 못 받거나 onFailure/onClosed(권한·모델 미지원·네트워크 오류)가 오면
 *     즉시 자동으로 **VAD 연속 핸즈프리 모드**로 전환합니다. (어떤 Gemini API 키로도 버튼 없이 동작)
 * - VAD 연속 루프:
 *     · AudioRecord(16kHz, VOICE_RECOGNITION → 실패 시 MIC 폴백 + AGC)로 주변 소음 바닥을 자동 보정하며
 *       말소리 시작을 감지 → 녹음 → 1.2초 무음(발화 종료) 감지 시 WAV 로 묶어
 *       ScreenCaptureService.captureJpeg + dumpCurrentUi() 와 함께 기존 3단계 GeminiClient(REST)로 전송
 *     · 자막 표시 + TtsSpeaker 음성 출력 + action 실행 → TtsSpeaker 발화가 완전히 끝날 때까지
 *       마이크 입력을 게이트(에코 방지)한 뒤 자동으로 다시 대기 상태로 복귀
 *     · 0.5.1: "핸즈프리 종료 / 핸즈프리 정지 / 핸즈프리 꺼 / 보이스파일럿 종료 / stop hands free / quit voicepilot / ハンズフリー終了" 처럼
 *       핸즈프리·VoicePilot 자체를 끄라고 명확히 말할 때만 세션 종료 ("정지·그만·스톱" 같은 짧은 단어로는 끄지 않음)
 * - 안전장치:
 *     · 10분 자동 종료 타이머 (9분에 1분 남음 안내, 10분에 안전 종료)
 *     · 민감 앱(은행·결제·비밀번호 관리자) 포그라운드 감지 시 화면/마이크 전송과 조작을 멈추고 일시정지 안내
 */
class HandsFreeSessionManager(
    private val context: Context,
    private val listener: Listener
) {

    interface Listener {
        /** 엔진이 바뀌었을 때 (NONE → LIVE/VAD → NONE) */
        fun onEngineChanged(engine: Engine)

        /** 현재 상태 (대기/생각/말하는 중/일시정지) */
        fun onStateChanged(state: State)

        /** 패널 상태 줄에 보여 줄 짧은 안내 */
        fun onStatus(text: String)

        /** 자막 영역에 보여 줄 답변/안내 */
        fun onSubtitle(text: String)

        /** 실행 로그에 남길 메시지 */
        fun onLog(text: String)

        /** 핸즈프리 세션이 완전히 끝났을 때 (이유 문구와 함께) */
        fun onSessionEnded(reason: String)
    }

    enum class Engine { NONE, LIVE, VAD }

    // 0.5.3: WAITING = VAD 모드에서 말소리를 기다리는 대기 상태(주황 점), LISTENING = 말소리를 듣는 중(보라 점)
    enum class State { IDLE, CONNECTING, WAITING, LISTENING, THINKING, SPEAKING, PAUSED_SENSITIVE }

    private val mainHandler = Handler(Looper.getMainLooper())

    @Volatile
    private var running = false

    private var engine: Engine = Engine.NONE
    private var state: State = State.IDLE

    private var liveClient: GeminiLiveClient? = null
    private var vadLoop: VadLoop? = null
    private var switchedToVad = false

    /** 0.5.1: VAD AudioRecord 일시 오류 연속 실패 횟수 (0.8초 뒤 자동 재시작, 연속 3회 실패 시에만 종료) */
    private var vadErrorCount = 0

    /** 4.1: Live 모드에서 마지막으로 표시한 내 말 받아쓰기 (같은 문장을 반복 기록하지 않기 위해) */
    private var lastLiveHeard = ""

    /** 0.7.1: 10분 자동 종료가 듣기·처리 중인 턴과 겹칠 때 미룬 횟수 */
    private var timeoutDeferCount = 0

    /** 0.7.2: 호출어 무장 창이 8초 뒤 저절로 닫혔을 때 대기 표시를 되돌리는 예약 */
    private val wakeArmExpiryRunnable = Runnable {
        if (!running) return@Runnable
        if (!WakeWordArm.isArmed(SystemClock.uptimeMillis())) {
            WakeWordArm.clear()
            if (engine == Engine.VAD && state == State.WAITING && !TtsSpeaker.isSpeaking) {
                listener.onStatus(context.getString(R.string.hf_status_vad_ready))
                setState(State.WAITING, force = true)
            }
        }
    }

    /** 0.7.2: 호출어 모드가 켜져 있어 무시될 때 한 번만 안내하는 팁 */
    private var wakeOnlyHintLogged = false

    @Volatile
    private var pausedForSensitive = false

    private var activePackage: String? = null

    // ---- 4.3: 화면 꺼짐 대기 (PARTIAL_WAKE_LOCK) ----
    // 핸즈프리 활성 중에만 유지하고, 세션이 끝나면(stop) 반드시 반환합니다.
    private var wakeLock: PowerManager.WakeLock? = null

    // ---- 4.2: 미디어(유튜브 등) 오디오 포커스 ----
    private val mediaFocus by lazy { MediaAudioFocus(context) }
    private var mediaFocusMode = MediaAudioFocus.MODE_NONE
    private val releaseLiveFocusRunnable = Runnable {
        if (engine == Engine.LIVE) releaseMediaFocus()
    }

    /**
     * 0.6.0: 발화 캡처 중 유튜브 등 미디어를 잠깐 duck 으로 낮춰 둔 포커스가 어떤 이유로 해제되지 못하더라도
     * 재생이 영구히 작아진 채로 남지 않도록 일정 시간(20초) 뒤 자동으로 풀어 주는 안전장치입니다.
     */
    private val duckWatchdogRunnable = Runnable {
        if (engine == Engine.VAD && state != State.SPEAKING && !TtsSpeaker.isSpeaking) {
            releaseMediaFocus()
        }
    }

    // ------------------------------------------------------------------ 시작 / 종료

    fun start(): Boolean {
        if (running) return true
        if (!AiRouter.hasAnyKey(context)) {
            val msg = context.getString(R.string.overlay_ai_no_key)
            listener.onLog(context.getString(R.string.log_gemini_no_key))
            listener.onStatus(msg)
            notifySubtitle(msg)
            return false
        }
        if (context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            val msg = context.getString(R.string.overlay_ai_mic_needed)
            listener.onLog(context.getString(R.string.log_audio_no_permission))
            listener.onStatus(msg)
            notifySubtitle(msg)
            return false
        }

        running = true
        switchedToVad = false
        vadErrorCount = 0
        timeoutDeferCount = 0
        WakeWordArm.clear()
        wakeOnlyHintLogged = false
        pausedForSensitive = false
        activePackage = null
        engine = Engine.NONE
        HandsFreeSessionManager.isActive = true
        HandsFreeSessionManager.currentEngine = Engine.NONE
        HandsFreeSessionManager.sensitivePaused = false
        HandsFreeSessionManager.currentState = State.CONNECTING

        listener.onEngineChanged(Engine.NONE)
        setState(State.CONNECTING, force = true)

        // 10분 자동 종료 타이머 (9분 안내 + 10분 종료) 와 민감 앱 보호 감시
        mainHandler.postDelayed(warnRunnable, WARN_BEFORE_MS)
        mainHandler.postDelayed(stopTimeoutRunnable, SESSION_LIMIT_MS)
        mainHandler.postDelayed(guardRunnable, GUARD_TICK_MS)

        listener.onLog(context.getString(R.string.log_hf_started))
        // 4.3: 화면이 꺼져도 CPU·마이크가 멈추지 않고 계속 대기하도록 PARTIAL_WAKE_LOCK 을 잡습니다.
        acquireWakeLock()
        // 0.6.3: 화면 꺼짐·잠금 전환을 감시해 세션과 WAKE_LOCK 을 계속 유지합니다.
        registerScreenReceiver()
        // 0.5.4: Groq 전용이거나 자동 번갈아 모드(Groq 키 있음)면 VAD 경로에서 턴마다 제공자를 골라 씁니다.
        if (AiRouter.shouldUseGeminiLive(context)) {
            listener.onStatus(context.getString(R.string.hf_status_connecting_live))
            startLive()
        } else {
            switchToVad(context.getString(R.string.hf_reason_rotate_vad), direct = true)
        }
        return true
    }

    val isRunning: Boolean
        get() = running

    /**
     * 핸즈프리 세션을 멈춥니다. 여러 번 불러도 안전합니다.
     * [announceAfter] 가 있으면 세션이 끝난 뒤 그 문구를 TTS 로 읽어 줍니다.
     */
    fun stop(reason: String, announceAfter: String? = null) {
        if (!running && !HandsFreeSessionManager.isActive) return
        running = false
        liveInputLevel = 0f
        mainHandler.removeCallbacksAndMessages(null)
        WakeWordArm.clear()
        // 4.3: 세션이 끝나면 화면 꺼짐 대기용 WAKE_LOCK 을 즉시 반환합니다.
        releaseWakeLock()
        unregisterScreenReceiver()

        try {
            liveClient?.stop()
        } catch (e: Exception) {
            // 무시합니다.
        }
        liveClient = null

        try {
            vadLoop?.stop()
        } catch (e: Exception) {
            // 무시합니다.
        }
        vadLoop = null
        vadErrorCount = 0

        engine = Engine.NONE
        state = State.IDLE
        pausedForSensitive = false
        activePackage = null
        HandsFreeSessionManager.isActive = false
        HandsFreeSessionManager.currentEngine = Engine.NONE
        HandsFreeSessionManager.currentState = State.IDLE
        HandsFreeSessionManager.sensitivePaused = false
        lastLiveHeard = ""
        lastSubtitle = ""

        try {
            listener.onEngineChanged(Engine.NONE)
            listener.onStateChanged(State.IDLE)
            listener.onSessionEnded(reason)
        } catch (e: Exception) {
            // 화면이 이미 사라진 경우 등은 무시합니다.
        }

        TtsSpeaker.stop()
        releaseMediaFocus()
        if (!announceAfter.isNullOrBlank() && GeminiPrefs.isVoiceReplyEnabled(context)) {
            TtsSpeaker.speak(announceAfter, Locale.getDefault().language)
        }
    }

    /** 4.3: 화면이 꺼져도 CPU·마이크가 계속 동작하도록 PARTIAL_WAKE_LOCK 을 획득합니다. */
    private fun acquireWakeLock() {
        try {
            releaseWakeLock()
            val pm = context.getSystemService(PowerManager::class.java) ?: return
            val lock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, WAKE_LOCK_TAG)
            lock.setReferenceCounted(false)
            // 10분 자동 종료 타이머보다 1분 더 길게 잡아 두고, 종료 시 release 합니다.
            lock.acquire(WAKE_LOCK_TIMEOUT_MS)
            wakeLock = lock
            listener.onLog(context.getString(R.string.log_hf_wake_lock_acquired))
        } catch (e: Exception) {
            // WAKE_LOCK 권한이 없거나 실패해도 핸즈프리 세션은 계속 진행합니다.
        }
    }

    /** 4.3: 화면 꺼짐 대기용 PARTIAL_WAKE_LOCK 을 반환합니다. 여러 번 불러도 안전합니다. */
    private fun releaseWakeLock() {
        val lock = wakeLock ?: return
        wakeLock = null
        try {
            if (lock.isHeld) lock.release()
            listener.onLog(context.getString(R.string.log_hf_wake_lock_released))
        } catch (e: Exception) {
            // 이미 반환되었거나 화면이 사라진 경우 등은 무시합니다.
        }
    }

    // ---- 0.6.3: 화면 꺼짐·잠금 전환 감시 ----
    // 화면이 꺼지거나 잠겨도 핸즈프리 세션·VAD·미디어 명령을 멈추지 않고,
    // PARTIAL_WAKE_LOCK 이 풀려 있으면(시간 초과 등) 다시 잡아 둡니다.
    private var screenReceiver: BroadcastReceiver? = null

    private val screenStateReceiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context?, intent: Intent?) {
            if (!running) return
            try {
                when (intent?.action) {
                    Intent.ACTION_SCREEN_OFF -> {
                        // 화면이 꺼져도 세션은 그대로 대기합니다. (미디어 명령은 OS 미디어 키로 계속 동작)
                        listener.onLog(context.getString(R.string.log_hf_screen_off_keep))
                        ensureWakeLockHeld()
                    }
                    Intent.ACTION_SCREEN_ON -> {
                        ensureWakeLockHeld()
                        listener.onLog(context.getString(R.string.log_hf_screen_on))
                    }
                    Intent.ACTION_USER_PRESENT -> {
                        ensureWakeLockHeld()
                        listener.onLog(context.getString(R.string.log_hf_user_present))
                    }
                }
            } catch (e: Exception) {
                // 화면 전환 알림을 처리하는 중 오류가 나도 세션은 계속 진행합니다.
            }
        }
    }

    private fun registerScreenReceiver() {
        if (screenReceiver != null) return
        try {
            val filter = IntentFilter().apply {
                addAction(Intent.ACTION_SCREEN_OFF)
                addAction(Intent.ACTION_SCREEN_ON)
                addAction(Intent.ACTION_USER_PRESENT)
            }
            context.registerReceiver(screenStateReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
            screenReceiver = screenStateReceiver
        } catch (e: Exception) {
            // 등록에 실패해도 세션·미디어 명령은 계속 진행합니다.
        }
    }

    private fun unregisterScreenReceiver() {
        val receiver = screenReceiver ?: return
        screenReceiver = null
        try {
            context.unregisterReceiver(receiver)
        } catch (e: Exception) {
            // 이미 해지되었거나 화면이 사라진 경우는 무시합니다.
        }
    }

    /** 0.6.3: 핸즈프리 중에 PARTIAL_WAKE_LOCK 이 풀려 있으면 다시 잡습니다. */
    private fun ensureWakeLockHeld() {
        if (!running) return
        try {
            val lock = wakeLock
            if (lock != null && lock.isHeld) return
            acquireWakeLock()
        } catch (e: Exception) {
            // 무시합니다.
        }
    }

    // ------------------------------------------------------------------ 4.2: 미디어 오디오 포커스 · 더블탭 즉시 듣기

    /**
     * 유튜브 등 미디어 소리를 잠깐 줄이거나(duck) 멈춥니다(pause).
     * 발화를 감지해 녹음에 들어가거나 강제 듣기를 시작한 순간에만 부릅니다.
     * (대기·캘리브레이션 중에는 절대 포커스를 잡지 않습니다)
     */
    private fun acquireMediaFocus(mode: Int) {
        val changed = try {
            mediaFocus.request(mode)
        } catch (e: Exception) {
            false
        }
        if (changed) {
            mediaFocusMode = if (mode == MediaAudioFocus.MODE_PAUSE) {
                MediaAudioFocus.MODE_PAUSE
            } else {
                MediaAudioFocus.MODE_DUCK
            }
            // 0.6.0: duck 은 잠깐만 유지 — 20초 뒤 자동 해제 안전장치를 겁니다. (재생이 영구히 작아지지 않게)
            mainHandler.removeCallbacks(duckWatchdogRunnable)
            if (mediaFocusMode == MediaAudioFocus.MODE_DUCK) {
                mainHandler.postDelayed(duckWatchdogRunnable, DUCK_WATCHDOG_MS)
            }
            listener.onLog(
                context.getString(
                    if (mediaFocusMode == MediaAudioFocus.MODE_PAUSE) R.string.log_hf_focus_pause
                    else R.string.log_hf_focus_duck
                )
            )
        } else if (mediaFocus.currentMode != MediaAudioFocus.MODE_NONE) {
            mediaFocusMode = mediaFocus.currentMode
        }
    }

    /** 포커스를 해제해 유튜브 등이 원래 소리로 돌아오게 합니다. */
    private fun releaseMediaFocus() {
        mainHandler.removeCallbacks(releaseLiveFocusRunnable)
        mainHandler.removeCallbacks(duckWatchdogRunnable)
        if (mediaFocusMode == MediaAudioFocus.MODE_NONE && mediaFocus.currentMode == MediaAudioFocus.MODE_NONE) return
        mediaFocusMode = MediaAudioFocus.MODE_NONE
        try {
            mediaFocus.abandon()
        } catch (e: Exception) {
            // 무시합니다.
        }
        listener.onLog(context.getString(R.string.log_hf_focus_release))
    }

    /**
     * 4.2: 유튜브 소리가 너무 커서 자동 감지가 어려울 때, 접힌 VP 버블 더블탭으로 부릅니다.
     *  - VAD 모드: 미디어를 AUDIOFOCUS_GAIN_TRANSIENT 로 잠깐 멈추고 바로 1회 녹음을 시작합니다.
     *  - Live 모드: 미디어를 잠깐(8초) 멈춰 모델이 내 목소리를 듣기 쉽게 합니다.
     *  - 연결 중이거나 응답·발화 처리 중이면 false 를 돌려줍니다.
     */
    fun triggerListenNow(): Boolean {
        if (!running) return false
        if (pausedForSensitive) return false
        if (TtsSpeaker.isSpeaking) return false
        return when (engine) {
            Engine.VAD -> {
                val vad = vadLoop ?: return false
                if (!vad.requestForceListen()) return false
                acquireMediaFocus(MediaAudioFocus.MODE_PAUSE)
                listener.onLog(context.getString(R.string.log_hf_force_listen))
                listener.onStatus(context.getString(R.string.hf_status_force_listen))
                notifySubtitle(context.getString(R.string.hf_status_force_listen))
                true
            }
            Engine.LIVE -> {
                acquireMediaFocus(MediaAudioFocus.MODE_PAUSE)
                mainHandler.removeCallbacks(releaseLiveFocusRunnable)
                mainHandler.postDelayed(releaseLiveFocusRunnable, LIVE_FORCE_FOCUS_MS)
                listener.onLog(context.getString(R.string.log_hf_force_listen_live))
                listener.onStatus(context.getString(R.string.hf_status_force_listen))
                notifySubtitle(context.getString(R.string.hf_status_force_listen))
                true
            }
            else -> false
        }
    }

    /** 4.1: 자막을 갱신하고, 메인 화면 답변란에서도 읽을 수 있게 마지막 자막을 보관합니다. */
    private fun notifySubtitle(text: String) {
        lastSubtitle = text
        try {
            listener.onSubtitle(text)
        } catch (e: Exception) {
            // 화면이 이미 사라진 경우 등은 무시합니다.
        }
    }

    private fun setState(newState: State, force: Boolean = false) {
        if (!running && newState != State.IDLE) return
        if (!force && pausedForSensitive && newState != State.PAUSED_SENSITIVE) return
        if (!force && state == newState) return
        state = newState
        HandsFreeSessionManager.currentState = newState
        try {
            listener.onStateChanged(newState)
        } catch (e: Exception) {
            // 무시합니다.
        }
    }

    // ------------------------------------------------------------------ 10분 타이머

    private val warnRunnable = Runnable {
        if (!running) return@Runnable
        val msg = context.getString(R.string.hf_one_minute_left)
        listener.onStatus(msg)
        notifySubtitle(msg)
        listener.onLog(msg)
        // 0.5.6: 음성으로 대답하기가 꺼져 있으면(기본 OFF) 안내도 말풍선으로만 보여 줍니다.
        if (GeminiPrefs.isVoiceReplyEnabled(context)) {
            TtsSpeaker.speak(msg, Locale.getDefault().language)
        }
    }

    private val stopTimeoutRunnable = object : Runnable {
        override fun run() {
            if (!running) return
            // 0.7.1: 말을 듣거나 생각·발화 중인 한 턴이 진행 중이면 그 턴이 끝난 뒤로 10분 자동 종료를 미룹니다.
            //        (v0.7.0 실제 폰 로그: 'Speech detected' 바로 다음 초에 자동 종료가 겹쳐 방금 한 말이 통째로 버려짐)
            if ((state == State.LISTENING || state == State.THINKING || state == State.SPEAKING) &&
                timeoutDeferCount < MAX_TIMEOUT_DEFERRALS
            ) {
                timeoutDeferCount++
                listener.onLog(context.getString(R.string.log_hf_timeout_deferred_fmt, timeoutDeferCount, MAX_TIMEOUT_DEFERRALS))
                mainHandler.postDelayed(this, TIMEOUT_DEFER_MS)
                return
            }
            val msg = context.getString(R.string.hf_stopped_timeout)
            stop(msg, announceAfter = msg)
        }
    }

    // ------------------------------------------------------------------ 민감 앱 보호

    private val guardRunnable = object : Runnable {
        override fun run() {
            if (!running) return
            try {
                checkSensitiveGuard()
            } catch (e: Exception) {
                // 상태 확인 실패는 세션에 영향을 주지 않습니다.
            }
            mainHandler.postDelayed(this, GUARD_TICK_MS)
        }
    }

    private fun checkSensitiveGuard() {
        val pkg = VoicePilotAccessibilityService.currentForegroundPackage()
        val sensitive = isSensitivePackage(pkg)
        if (sensitive == pausedForSensitive) {
            activePackage = pkg
            return
        }
        pausedForSensitive = sensitive
        HandsFreeSessionManager.sensitivePaused = sensitive
        activePackage = pkg

        if (sensitive) {
            val msg = context.getString(R.string.hf_sensitive_paused_fmt, pkg ?: "?")
            listener.onStatus(msg)
            notifySubtitle("⚠️ " + msg)
            listener.onLog(msg)
            liveClient?.onSensitivePause(true)
            vadLoop?.pauseForSensitive(true)
            state = State.PAUSED_SENSITIVE
            HandsFreeSessionManager.currentState = State.PAUSED_SENSITIVE
            try {
                listener.onStateChanged(State.PAUSED_SENSITIVE)
            } catch (e: Exception) {
                // 무시합니다.
            }
        } else {
            val msg = context.getString(R.string.hf_sensitive_resumed)
            listener.onStatus(msg)
            notifySubtitle(msg)
            listener.onLog(msg)
            liveClient?.onSensitivePause(false)
            vadLoop?.pauseForSensitive(false)
            val resumed = when (engine) {
                Engine.NONE -> State.CONNECTING
                // 0.5.3: VAD 는 말소리를 기다리는 WAITING, Live 는 LISTENING 으로 복귀합니다.
                Engine.VAD -> State.WAITING
                else -> State.LISTENING
            }
            setState(resumed, force = true)
        }
    }

    // ------------------------------------------------------------------ 엔진 A: Live WebSocket

    private val liveSetupTimeout = Runnable {
        if (!running || engine == Engine.LIVE) return@Runnable
        switchToVad(context.getString(R.string.hf_reason_live_timeout))
    }

    private fun startLive() {
        val apiKey = GeminiPrefs.getApiKey(context)
        val liveModel = GeminiPrefs.getLiveModel(context)
        val client = GeminiLiveClient(
            context = context,
            apiKey = apiKey,
            model = liveModel,
            listener = liveListener,
            isPausedForSensitive = { pausedForSensitive }
        )
        liveClient = client
        mainHandler.postDelayed(liveSetupTimeout, SETUP_TIMEOUT_MS)
        listener.onLog(context.getString(R.string.log_hf_live_connecting_fmt, liveModel))
        val started = try {
            client.start()
        } catch (e: Exception) {
            false
        }
        if (!started) {
            switchToVad(context.getString(R.string.hf_reason_live_start_failed))
        }
    }

    private val liveListener = object : GeminiLiveClient.Listener {
        override fun onSetupComplete() {
            if (!running || engine == Engine.LIVE || switchedToVad) return
            mainHandler.removeCallbacks(liveSetupTimeout)
            engine = Engine.LIVE
            HandsFreeSessionManager.currentEngine = Engine.LIVE
            listener.onEngineChanged(Engine.LIVE)
            listener.onLog(context.getString(R.string.log_hf_live_ready_fmt, GeminiPrefs.getLiveModel(context)))
            listener.onStatus(context.getString(R.string.hf_status_live_ready))
            if (pausedForSensitive) {
                liveClient?.onSensitivePause(true)
                setState(State.PAUSED_SENSITIVE, force = true)
            } else {
                setState(State.LISTENING, force = true)
            }
            liveClient?.sendUiTreeNow()
        }

        override fun onSpeakingChanged(speaking: Boolean) {
            if (!running || engine != Engine.LIVE) return
            if (pausedForSensitive) return
            if (speaking) {
                lastLiveHeard = ""
                setState(State.SPEAKING)
            } else if (state == State.SPEAKING) {
                setState(State.LISTENING)
                // 4.2: 더블탭으로 잡은 미디어 일시정지 포커스를 응답이 끝나면 천천히 풀어 줍니다.
                if (mediaFocusMode != MediaAudioFocus.MODE_NONE) {
                    mainHandler.removeCallbacks(releaseLiveFocusRunnable)
                    mainHandler.postDelayed(releaseLiveFocusRunnable, 800L)
                }
            }
        }

        override fun onOutputText(text: String) {
            if (!running) return
            if (text.isNotBlank()) notifySubtitle(text.trim())
        }

        override fun onInputTranscription(text: String) {
            if (!running || engine != Engine.LIVE) return
            val said = text.trim()
            if (said.isEmpty()) return
            if (containsStopWord(said)) {
                stop(context.getString(R.string.hf_stopped_by_voice))
                return
            }
            if (said != lastLiveHeard) {
                lastLiveHeard = said
                listener.onLog(context.getString(R.string.log_hf_heard_fmt, said))
            }
            // 4.1: 내가 한 말을 자막에 🗣️ "..." 로 바로 보여 줍니다. (답을 말하는 중에는 덮어쓰지 않음)
            if (state == State.LISTENING) {
                notifySubtitle(GeminiClient.formatWithHeard(said, ""))
            }
        }

        override fun onToolExecuted(name: String, ok: Boolean) {
            if (!running) return
            val msg = if (ok) {
                context.getString(R.string.hf_tool_ok_fmt, name)
            } else {
                context.getString(R.string.hf_tool_fail_fmt, name)
            }
            listener.onLog(msg)
            if (name != "stop_hands_free") listener.onStatus(msg)
        }

        override fun onStopRequested() {
            if (!running) return
            stop(context.getString(R.string.hf_stopped_by_voice))
        }

        override fun onFailure(reason: String) {
            if (!running || switchedToVad) return
            switchToVad(reason)
        }

        override fun onStatusMessage(message: String) {
            if (running) listener.onLog(message)
        }
    }

    private fun switchToVad(reason: String, direct: Boolean = false) {
        if (!running || switchedToVad || engine == Engine.VAD) return
        switchedToVad = true
        mainHandler.removeCallbacks(liveSetupTimeout)
        // 4.2: Live 모드에서 잡아 둔 미디어 포커스가 있으면 풀어 줍니다.
        releaseMediaFocus()
        try {
            liveClient?.stop()
        } catch (e: Exception) {
            // 무시합니다.
        }
        liveClient = null

        if (direct) {
            // 0.5.4: Live 를 거치지 않고 VAD 모드로 바로 시작합니다. (Groq 전용 · 자동 번갈아 모드)
            listener.onLog(context.getString(R.string.log_hf_vad_direct_fmt, reason))
        } else {
            listener.onLog(context.getString(R.string.log_hf_fallback_fmt, reason))
        }
        engine = Engine.VAD
        HandsFreeSessionManager.currentEngine = Engine.VAD
        listener.onEngineChanged(Engine.VAD)
        listener.onLog(context.getString(R.string.log_hf_vad_started))

        val vad = VadLoop()
        vadLoop = vad
        if (!vad.start()) {
            // 0.5.1: 즉시 종료하지 않고 onVadError 의 자동 재시작(0.8초 뒤, 연속 3회 실패 시에만 종료)으로 넘깁니다.
            onVadError(context.getString(R.string.hf_error_no_mic))
            return
        }
        if (pausedForSensitive) {
            vad.pauseForSensitive(true)
            setState(State.PAUSED_SENSITIVE, force = true)
        } else {
            listener.onStatus(context.getString(R.string.hf_status_vad_ready))
            setState(State.WAITING, force = true)
        }
    }

    // ------------------------------------------------------------------ 엔진 B: VAD 연속 루프

    private inner class VadLoop {

        @Volatile
        private var alive = false

        @Volatile
        private var paused = false

        @Volatile
        private var processing = false

        @Volatile
        private var recalibrate = true

        /** 4.2: 더블탭 강제 듣기 요청 */
        @Volatile
        private var forceListenRequested = false

        private var worker: Thread? = null
        private var record: AudioRecord? = null
        /** 0.7.1: 실제로 열린 마이크 소스 (VOICE_RECOGNITION 이면 하드웨어 NS·AEC 를 건너뜁니다) */
        private var recordSource: Int = MediaRecorder.AudioSource.MIC
        /** 0.5.1: 가능하면 하드웨어 AGC(자동 음량 조절)를 켜 둡니다. */
        private var gainControl: AutomaticGainControl? = null
        /** 0.6.5: 하드웨어 소음 억제(NS) · 에코 제거(AEC) 센서 */
        private var noiseSuppressor: NoiseSuppressor? = null
        private var echoCanceler: AcousticEchoCanceler? = null
        /** 0.6.5: 미디어 재생 여부(AudioManager.isMusicActive) 조회용 */
        private val audioManager: AudioManager? = try {
            context.applicationContext.getSystemService(AudioManager::class.java)
        } catch (e: Exception) {
            null
        }
        /** 0.6.5: 소음·유튜브 대사로 무시된 직후 바로 듣게 하기 위해 다음 보정(0.8초) 건너뛰기 */
        @Volatile
        private var skipNextCalibration = false

        fun start(): Boolean {
            if (context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                listener.onLog(context.getString(R.string.log_audio_no_permission))
                return false
            }
            val minBuffer = try {
                AudioRecord.getMinBufferSize(
                    VAD_SAMPLE_RATE,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT
                )
            } catch (e: Exception) {
                AudioRecord.ERROR
            }
            if (minBuffer <= 0) return false
            val rec = createAudioRecord(max(minBuffer, VAD_FRAME_SAMPLES * 2 * 8)) ?: return false
            // 0.5.3: 통화용 AcousticEchoCanceler 는 더 이상 켜지 않습니다.
            //         VAD 루프는 TtsSpeaker.isSpeaking 동안 마이크 입력을 게이트해 에코를 막으므로 불필요하고,
            //         통화용 오디오 처리 경로가 삼성 갤럭시에서 작은 목소리를 묻히게 만듭니다.
            // 0.5.1: 가능하면 하드웨어 AGC(자동 음량 조절)도 함께 켭니다.
            try {
                if (AutomaticGainControl.isAvailable()) {
                    val agc = AutomaticGainControl.create(rec.audioSessionId)
                    if (agc != null) {
                        agc.enabled = true
                        gainControl = agc
                    }
                }
            } catch (e: Exception) {
                gainControl = null
            }
            // 0.6.5: 소음 차단 센서 — "주변 소음 · 유튜브 대화 차단"(기본 켜짐)이면 하드웨어 NS(소음 억제)와
            //         AEC(에코 제거)를 붙입니다. 다만 0.7.1: VOICE_RECOGNITION 소스는 삼성 기기에서 이미
            //         음성 인식용 전처리가 들어가 있어, 여기에 NoiseSuppressor 를 또 붙이면 작은 한국어 목소리가
            //         먹히는 경우가 있어 건너뜁니다. (MIC 폴백일 때만 붙임) OEM 이 거부해도 절대 죽지 않고
            //         NS=on/off, AEC=on/off 결과를 실행 로그에 남깁니다.
            val effectsLog = attachAcousticEffects(rec, recordSource)
            listener.onLog(effectsLog)
            record = rec
            alive = true
            processing = false
            val thread = Thread({ loop(rec) }, "VoicePilotVadLoop")
            thread.isDaemon = true
            worker = thread
            thread.start()
            return true
        }

        /**
         * 0.5.3: 마이크 소스 — 통화용 VOICE_COMMUNICATION 은 삼성 갤럭시의 하드웨어 노이즈 억제가
         * 너무 강해서 보통 거리 목소리가 MIN_SPEECH_RMS 를 넘지 못하고 VAD 가 계속 주황색만 깜빡였습니다.
         * 음성 인식용 VOICE_RECOGNITION 을 1순위로 쓰고, 초기화에 실패하면 일반 MIC 로 폴백합니다.
         */
        // 권한은 이 함수를 부르기 전(start())에 이미 확인합니다. (lint MissingPermission 오탐 방지)
        @SuppressLint("MissingPermission")
        private fun createAudioRecord(bufferSize: Int): AudioRecord? {
            val sources = intArrayOf(
                MediaRecorder.AudioSource.VOICE_RECOGNITION,
                MediaRecorder.AudioSource.MIC
            )
            for (source in sources) {
                val rec = try {
                    AudioRecord(
                        source,
                        VAD_SAMPLE_RATE,
                        AudioFormat.CHANNEL_IN_MONO,
                        AudioFormat.ENCODING_PCM_16BIT,
                        bufferSize
                    )
                } catch (e: Exception) {
                    null
                } ?: continue
                if (rec.state == AudioRecord.STATE_INITIALIZED) {
                    recordSource = source
                    return rec
                }
                try {
                    rec.release()
                } catch (e: Exception) {
                    // 무시합니다.
                }
            }
            return null
        }

        fun stop() {
            alive = false
            processing = false
            forceListenRequested = false
            val rec = record
            try {
                rec?.stop()
            } catch (e: Exception) {
                // 무시합니다.
            }
            val thread = worker
            if (thread != null && thread !== Thread.currentThread()) {
                try {
                    thread.join(800L)
                } catch (e: InterruptedException) {
                    Thread.currentThread().interrupt()
                }
            }
            worker = null
            try {
                gainControl?.release()
            } catch (e: Exception) {
                // 무시합니다.
            }
            gainControl = null
            // 0.6.5: NS·AEC 도 함께 깔끔하게 해제합니다.
            releaseAcousticEffects()
            if (record === rec) {
                record = null
                try {
                    rec?.release()
                } catch (e: Exception) {
                    // 무시합니다.
                }
            }
        }

        /**
         * 0.6.5: 하드웨어 소음 억제(NoiseSuppressor) · 에코 제거(AcousticEchoCanceler)를 붙입니다.
         * 차단 설정이 꺼져 있으면 둘 다 붙이지 않습니다. 실패해도 try/catch 로 삼키고 결과를 로그 문자열로 돌려줍니다.
         */
        private fun attachAcousticEffects(rec: AudioRecord, source: Int): String {
            val isolationOn = try {
                GeminiPrefs.isNoiseIsolationEnabled(context)
            } catch (e: Exception) {
                true
            }
            // 0.7.1: VOICE_RECOGNITION 은 기기 자체 전처리 + 소프트웨어 게이트로 버티고, 하드웨어 NS·AEC 는 붙이지 않습니다.
            val hardwareEffectsAllowed = isolationOn && source != MediaRecorder.AudioSource.VOICE_RECOGNITION
            var nsOn = false
            var aecOn = false
            if (hardwareEffectsAllowed) {
                try {
                    if (NoiseSuppressor.isAvailable()) {
                        val ns = NoiseSuppressor.create(rec.audioSessionId)
                        if (ns != null) {
                            ns.enabled = true
                            if (ns.enabled) {
                                noiseSuppressor = ns
                                nsOn = true
                            } else {
                                try {
                                    ns.release()
                                } catch (e: Exception) {
                                    // 무시합니다.
                                }
                            }
                        }
                    }
                } catch (e: Exception) {
                    nsOn = false
                }
                try {
                    if (AcousticEchoCanceler.isAvailable()) {
                        val aec = AcousticEchoCanceler.create(rec.audioSessionId)
                        if (aec != null) {
                            aec.enabled = true
                            if (aec.enabled) {
                                echoCanceler = aec
                                aecOn = true
                            } else {
                                try {
                                    aec.release()
                                } catch (e: Exception) {
                                    // 무시합니다.
                                }
                            }
                        }
                    }
                } catch (e: Exception) {
                    aecOn = false
                }
            }
            val agcLabel = if (gainControl != null) "on" else "off"
            val skipLabel = if (isolationOn && source == MediaRecorder.AudioSource.VOICE_RECOGNITION) "off(VR)" else "off"
            val nsLabel = if (nsOn) "on" else skipLabel
            val aecLabel = if (aecOn) "on" else skipLabel
            val isoLabel = if (isolationOn) "on" else "off"
            return try {
                context.getString(R.string.log_hf_acoustic_effects_fmt, nsLabel, aecLabel, agcLabel, isoLabel)
            } catch (e: Exception) {
                "NS=$nsLabel, AEC=$aecLabel, AGC=$agcLabel · isolation=$isoLabel"
            }
        }

        /** 0.6.5: 붙인 NS · AEC 를 해제합니다. 여러 번 불러도 안전합니다. */
        private fun releaseAcousticEffects() {
            try {
                noiseSuppressor?.enabled = false
                noiseSuppressor?.release()
            } catch (e: Exception) {
                // 무시합니다.
            }
            noiseSuppressor = null
            try {
                echoCanceler?.enabled = false
                echoCanceler?.release()
            } catch (e: Exception) {
                // 무시합니다.
            }
            echoCanceler = null
        }

        fun pauseForSensitive(value: Boolean) {
            paused = value
            if (!value) recalibrate = true
        }

        fun finishProcessing(skipCalibration: Boolean = false) {
            processing = false
            recalibrate = true
            // 0.6.5: 유튜브 대사·주변 잡음으로 버린 경우에는 0.8초 보정 대기 없이 바로 다시 듣습니다.
            skipNextCalibration = skipCalibration
        }

        /** 4.2: 더블탭으로 받은 강제 듣기 요청. 녹음·처리 중이거나 일시정지 상태면 false. */
        fun requestForceListen(): Boolean {
            if (!alive || paused || processing || TtsSpeaker.isSpeaking) return false
            forceListenRequested = true
            return true
        }

        private fun loop(rec: AudioRecord) {
            val frame = ShortArray(VAD_FRAME_SAMPLES)
            val preRoll = ArrayDeque<ShortArray>()
            val pcm = ByteArrayOutputStream()
            var noiseFloor = 120.0
            var calibrateStart = SystemClock.elapsedRealtime()
            var calibrated = false
            var consecutiveLoud = 0
            var recording = false
            var totalMs = 0
            var silenceMs = 0
            var activeMs = 0
            // 4.2: 원격 설정(vadMinRms·vadSilenceMs) 또는 사용자가 고른 민감도를 반영합니다.
            val vadParams = try {
                RemoteConfigManager.effectiveVadParams(context)
            } catch (e: Exception) {
                RemoteConfigManager.VadParams(
                    minRms = MIN_SPEECH_RMS,
                    noiseFactor = SPEECH_NOISE_FACTOR,
                    endSilenceMs = END_SILENCE_MS,
                    manual = false
                )
            }
            val minSpeechRms = vadParams.minRms
            val speechNoiseFactor = vadParams.noiseFactor
            val endSilenceMs = vadParams.endSilenceMs
            var forcedRecording = false
            var relativeSilenceMs = 0
            var activePeakRms = 0.0
            // 0.6.5: 소음·유튜브 대화 차단 센서 상태 (주변 소음 바닥은 noiseFloor EMA 가 계속 추적합니다)
            var noiseIsolationOn = try {
                GeminiPrefs.isNoiseIsolationEnabled(context)
            } catch (e: Exception) {
                true
            }
            var mediaActive = false
            var mediaCheckedAt = 0L
            val frameLevels = ArrayList<Double>(MAX_GATE_FRAMES)
            var utteranceThreshold = 0.0

            try {
                rec.startRecording()
                if (rec.recordingState != AudioRecord.RECORDSTATE_RECORDING) {
                    postToMain { onVadError(context.getString(R.string.log_audio_start_failed)) }
                    return
                }
                var healthyFrames = 0
                var reportedHealthy = false
                while (alive && running) {
                    val read = rec.read(frame, 0, VAD_FRAME_SAMPLES)
                    if (read < 0) {
                        if (alive) postToMain { onVadError(context.getString(R.string.log_audio_read_failed)) }
                        break
                    }
                    if (read != VAD_FRAME_SAMPLES) continue
                    // 0.5.1: VAD 루프가 실제로 오디오를 읽기 시작하면 자동 복구 성공으로 보고 연속 실패 횟수를 초기화합니다.
                    if (!reportedHealthy) {
                        healthyFrames++
                        if (healthyFrames >= VAD_HEALTHY_FRAMES) {
                            reportedHealthy = true
                            postToMain { onVadHealthy() }
                        }
                    }

                    val now = SystemClock.elapsedRealtime()
                    val gated = paused || processing || TtsSpeaker.isSpeaking || !alive || !running
                    if (gated) {
                        // 0.5.4: 이퀄라이저가 잠잠해지도록 입력 크기를 0 으로 내립니다.
                        liveInputLevel = 0f
                        if (recording) {
                            recording = false
                            forcedRecording = false
                            pcm.reset()
                            frameLevels.clear()
                        }
                        preRoll.clear()
                        consecutiveLoud = 0
                        relativeSilenceMs = 0
                        recalibrate = true
                        continue
                    }
                    if (recalibrate) {
                        recalibrate = false
                        calibrated = false
                        if (skipNextCalibration) {
                            // 0.6.5: 미디어·잡음으로 버린 직후에는 0.8초 보정 대기 없이 바로 듣습니다.
                            skipNextCalibration = false
                            calibrated = true
                            calibrateStart = now - CALIBRATE_MS
                        } else {
                            calibrateStart = now
                        }
                    }

                    var sum = 0.0
                    for (i in 0 until read) {
                        val s = frame[i].toInt()
                        sum += s.toDouble() * s.toDouble()
                    }
                    val rms = sqrt(sum / read)
                    // 0.5.4: 떠 있는 이퀄라이저가 실시간으로 움직이도록 마이크 크기(0..1)를 매 프레임(약 30ms) 올려 보냅니다.
                    val levelNorm = sqrt((rms / 2500.0).coerceIn(0.0, 1.0)).toFloat()
                    liveInputLevel = liveInputLevel * 0.45f + levelNorm * 0.55f

                    // 0.6.5: 미디어 재생 여부(AudioManager.isMusicActive)와 차단 설정을 약 300ms마다 갱신합니다.
                    if (now - mediaCheckedAt >= MEDIA_ACTIVE_POLL_MS) {
                        mediaCheckedAt = now
                        mediaActive = try {
                            audioManager?.isMusicActive == true
                        } catch (e: Exception) {
                            false
                        }
                        noiseIsolationOn = try {
                            GeminiPrefs.isNoiseIsolationEnabled(context)
                        } catch (e: Exception) {
                            true
                        }
                    }

                    // 4.2: 더블탭 강제 듣기 — 캘리브레이션·임계값을 건너뛰고 바로 녹음을 시작합니다.
                    //       (미디어는 이미 AUDIOFOCUS_GAIN_TRANSIENT 로 멈춰 있는 상태)
                    if (forceListenRequested && !recording) {
                        forceListenRequested = false
                        forcedRecording = true
                        recording = true
                        pcm.reset()
                        frameLevels.clear()
                        for (f in preRoll) writeShorts(pcm, f)
                        totalMs = preRoll.size * VAD_FRAME_MS
                        activeMs = 0
                        silenceMs = 0
                        relativeSilenceMs = 0
                        activePeakRms = 0.0
                        consecutiveLoud = 0
                        preRoll.clear()
                        noiseFloor = minOf(noiseFloor, rms).coerceIn(MIN_NOISE_FLOOR, MAX_NOISE_FLOOR)
                        calibrated = true
                        calibrateStart = now
                        writeShorts(pcm, frame)
                        totalMs += VAD_FRAME_MS
                        postToMain {
                            if (running && engine == Engine.VAD && !pausedForSensitive) {
                                listener.onStatus(context.getString(R.string.hf_status_hearing))
                                setState(State.LISTENING)
                            }
                        }
                        continue
                    }

                    // 말소리가 나기 전에는 주변 소음 바닥(noise floor)을 자동 보정합니다.
                    // 0.6.5: 차단이 켜져 있으면 비발화 구간에서 천천히 올라가고(slow rise) 적당히 빠르게 내려가며(moderate decay)
                    //       유튜브·선풍기·에어컨 소리 바닥을 계속 따라갑니다.
                    if (!recording) {
                        if (now - calibrateStart < CALIBRATE_MS) {
                            noiseFloor = if (!calibrated) rms else noiseFloor * 0.85 + rms * 0.15
                            noiseFloor = noiseFloor.coerceIn(MIN_NOISE_FLOOR, MAX_NOISE_FLOOR)
                            calibrated = true
                            continue
                        }
                        noiseFloor = if (rms < noiseFloor) {
                            val decay = if (noiseIsolationOn) NOISE_FLOOR_DECAY_ALPHA else 0.05
                            (noiseFloor * (1.0 - decay) + rms * decay).coerceAtLeast(MIN_NOISE_FLOOR)
                        } else {
                            val rise = if (noiseIsolationOn) NOISE_FLOOR_RISE_ALPHA else 0.005
                            (noiseFloor * (1.0 - rise) + rms * rise).coerceAtMost(MAX_NOISE_FLOOR)
                        }
                    }

                    val baseThreshold = max(minSpeechRms, noiseFloor * speechNoiseFactor)
                    // 0.6.5: 차단 켜짐 → 주변/미디어 소음 바닥 위로 임계값을 올립니다. (미디어 재생 중에는 더 높게)
                    val threshold = AmbientSpeechGate.effectiveThreshold(
                        baseThreshold,
                        noiseFloor,
                        mediaActive,
                        noiseIsolationOn
                    )
                    val loud = rms >= threshold

                    if (!recording) {
                        preRoll.addLast(frame.copyOf(read))
                        while (preRoll.size > PRE_ROLL_FRAMES) preRoll.removeFirst()
                        if (loud) {
                            consecutiveLoud++
                            if (consecutiveLoud >= ONSET_FRAMES) {
                                recording = true
                                forcedRecording = false
                                pcm.reset()
                                // 0.6.5: 근접 발화 게이트용 프레임별 RMS 기록 시작
                                frameLevels.clear()
                                frameLevels.add(rms)
                                utteranceThreshold = threshold
                                for (f in preRoll) writeShorts(pcm, f)
                                totalMs = preRoll.size * VAD_FRAME_MS
                                activeMs = (preRoll.size - 1) * VAD_FRAME_MS
                                silenceMs = 0
                                relativeSilenceMs = 0
                                activePeakRms = 0.0
                                consecutiveLoud = 0
                                preRoll.clear()
                                postToMain {
                                    if (running && engine == Engine.VAD && !pausedForSensitive) {
                                        listener.onStatus(context.getString(R.string.hf_status_hearing))
                                        setState(State.LISTENING)
                                        // 4.2: 발화가 감지된 순간에만 오디오 포커스로 미디어 소리를 줄입니다.
                                        //       (대기·캘리브레이션 중에는 포커스를 잡지 않습니다)
                                        acquireMediaFocus(MediaAudioFocus.MODE_DUCK)
                                    }
                                }
                            }
                        } else {
                            consecutiveLoud = 0
                        }
                    } else {
                        writeShorts(pcm, frame)
                        totalMs += VAD_FRAME_MS
                        if (frameLevels.size < MAX_GATE_FRAMES) frameLevels.add(rms)
                        if (loud) {
                            silenceMs = 0
                            relativeSilenceMs = 0
                            activeMs += VAD_FRAME_MS
                            if (rms > activePeakRms) activePeakRms = rms
                        } else {
                            // 4.2: 미디어가 더킹/일시정지되어 배경이 갑자기 작아지면
                            //       소음 바닥도 빠르게 낮춰 사용자 목소리가 다시 기준을 넘게 합니다.
                            if (rms < noiseFloor) {
                                noiseFloor = (noiseFloor * 0.8 + rms * 0.2).coerceAtLeast(MIN_NOISE_FLOOR)
                            }
                            silenceMs += VAD_FRAME_MS
                            // 4.2: 발화 피크 대비 에너지가 확 떨어지면(말이 끝나고 배경 수준으로 돌아옴)
                            //       더 짧은 무음으로도 문장 종료를 판단합니다.
                            if (activePeakRms > 0.0 && rms < activePeakRms * RELATIVE_DROP_FACTOR) {
                                relativeSilenceMs += VAD_FRAME_MS
                            } else {
                                relativeSilenceMs = 0
                            }
                        }
                        // 0.6.5: 미디어(유튜브) 재생 중에는 최대 발화 길이를 짧게 제한해
                        //       끝나지 않는 유튜브 대사가 녹음기를 10초 넘게 붙잡지 않게 합니다.
                        val maxUtteranceMs = when {
                            forcedRecording -> FORCED_LISTEN_MAX_MS
                            noiseIsolationOn && mediaActive -> MAX_UTTERANCE_MEDIA_MS
                            else -> MAX_UTTERANCE_MS
                        }
                        val timeUp = totalMs >= maxUtteranceMs
                        val silenceUp = (silenceMs >= endSilenceMs || relativeSilenceMs >= RELATIVE_END_SILENCE_MS) &&
                            (!forcedRecording || activeMs >= MIN_ACTIVE_MS)
                        if (timeUp || silenceUp) {
                            val pcmBytes = pcm.toByteArray()
                            pcm.reset()
                            val wasForced = forcedRecording
                            recording = false
                            forcedRecording = false
                            preRoll.clear()
                            consecutiveLoud = 0
                            silenceMs = 0
                            relativeSilenceMs = 0
                            // 0.6.5: 근접 발화 게이트 — 평평한 팬·모터 소리(FLAT_HUM)나 똑똑/쿵 하고 짧게 튀는 소리
                            //       (TRANSIENT_CLICK)는 Whisper 로 보내지 않고 버립니다. (더블탭 강제 듣기는 제외)
                            val gateVerdict = if (wasForced || !noiseIsolationOn) {
                                AmbientSpeechGate.Verdict.ACCEPT
                            } else {
                                AmbientSpeechGate.evaluate(frameLevels.toList(), utteranceThreshold)
                            }
                            if (activeMs >= MIN_ACTIVE_MS && totalMs >= MIN_UTTERANCE_MS &&
                                gateVerdict == AmbientSpeechGate.Verdict.ACCEPT
                            ) {
                                processing = true
                                // 0.5.1: 작은 목소리는 WAV 로 묶기 전에 자동으로 키워 Gemini 인식률을 높입니다.
                                val wav = VoiceQueryRecorder.encodeWav(
                                    VoiceQueryRecorder.normalizePcm16(pcmBytes),
                                    VAD_SAMPLE_RATE
                                )
                                recalibrate = true
                                postToMain { onVadUtterance(wav) }
                            } else {
                                recalibrate = true
                                // 0.7.1: 왜 버렸는지 이유 코드(TOO_SHORT/TRANSIENT_CLICK/FLAT_HUM)와 길이를 함께 남깁니다.
                                val discardCode = AmbientSpeechGate.discardReason(
                                    gateVerdict, activeMs, totalMs, MIN_ACTIVE_MS, MIN_UTTERANCE_MS
                                )
                                val aMs = activeMs
                                val tMs = totalMs
                                postToMain { onVadSpeechDiscarded(wasForced, discardCode, aMs, tMs) }
                            }
                        }
                    }
                }
            } catch (e: Exception) {
                if (alive) {
                    postToMain {
                        onVadError(
                            context.getString(
                                R.string.log_audio_read_failed_detail,
                                e.message ?: e.javaClass.simpleName
                            )
                        )
                    }
                }
            } finally {
                try {
                    rec.stop()
                } catch (e: Exception) {
                    // 무시합니다.
                }
                try {
                    rec.release()
                } catch (e: Exception) {
                    // 무시합니다.
                }
                if (record === rec) record = null
                try {
                    gainControl?.release()
                } catch (e: Exception) {
                    // 무시합니다.
                }
                gainControl = null
                // 0.6.5: NS · AEC 도 함께 해제합니다.
                releaseAcousticEffects()
            }
        }

        private fun writeShorts(out: ByteArrayOutputStream, samples: ShortArray) {
            for (i in samples.indices) {
                val s = samples[i].toInt()
                out.write(s and 0xFF)
                out.write((s shr 8) and 0xFF)
            }
        }

        private fun postToMain(action: () -> Unit) {
            mainHandler.post {
                if (running) {
                    try {
                        action()
                    } catch (e: Exception) {
                        // 무시합니다.
                    }
                } else {
                    processing = false
                }
            }
        }
    }

    /**
     * 0.5.1: VAD AudioRecord 일시 오류 처리.
     * 다른 앱과의 일시적인 마이크 충돌 등으로 한 번 실패했다고 곧바로 핸즈프리를 끄지 않고,
     * 0.8초 뒤 VAD 루프를 자동으로 다시 시작합니다. 연속 3회 실패했을 때만 종료합니다.
     */
    private fun onVadError(message: String) {
        if (!running || engine != Engine.VAD) return
        vadErrorCount++
        if (vadErrorCount >= MAX_VAD_ERROR_RETRIES) {
            listener.onLog(context.getString(R.string.log_hf_vad_gave_up_fmt, vadErrorCount, message))
            listener.onStatus(message)
            notifySubtitle(message)
            stop(message)
            return
        }
        listener.onLog(context.getString(R.string.log_hf_vad_retry_fmt, message, vadErrorCount, MAX_VAD_ERROR_RETRIES))
        listener.onStatus(context.getString(R.string.hf_status_vad_reconnecting))
        notifySubtitle(context.getString(R.string.hf_status_vad_reconnecting))
        mainHandler.postDelayed({
            if (!running || engine != Engine.VAD) return@postDelayed
            restartVadLoop()
        }, VAD_ERROR_RETRY_DELAY_MS)
    }

    /** 0.5.1: 오류로 멈춘 VAD 루프를 새로 만들어 다시 시작합니다. */
    private fun restartVadLoop() {
        if (!running || engine != Engine.VAD) return
        try {
            vadLoop?.stop()
        } catch (e: Exception) {
            // 무시합니다.
        }
        val vad = VadLoop()
        vadLoop = vad
        if (!vad.start()) {
            onVadError(context.getString(R.string.log_audio_start_failed))
            return
        }
        if (pausedForSensitive) {
            vad.pauseForSensitive(true)
            setState(State.PAUSED_SENSITIVE, force = true)
            return
        }
        if (TtsSpeaker.isSpeaking) {
            setState(State.SPEAKING, force = true)
        } else {
            setState(State.WAITING, force = true)
        }
        listener.onStatus(context.getString(R.string.hf_status_vad_ready))
    }

    /** 0.5.1: VAD 가 다시 정상적으로 프레임을 읽고 있음 → 연속 실패 횟수를 초기화합니다. */
    private fun onVadHealthy() {
        if (vadErrorCount > 0) {
            vadErrorCount = 0
            if (running && engine == Engine.VAD) {
                listener.onLog(context.getString(R.string.log_hf_vad_recovered))
            }
        }
    }

    /** 4.2: 녹음된 소리가 너무 짧거나 말소리가 없어 버릴 때 (포커스 해제·다시 대기) */
    private fun onVadSpeechDiscarded(
        wasForced: Boolean,
        reasonCode: String = AmbientSpeechGate.REASON_TOO_SHORT,
        activeMs: Int = 0,
        totalMs: Int = 0
    ) {
        if (!running) return
        val reasonLabel = discardReasonLabel(reasonCode)
        // 0.7.1: 버린 이유를 실행 로그에 항상 남기고, 실제로 말하려던 소리(150ms 이상)면 알약·메인 화면에 잠깐 보여 줍니다.
        listener.onLog(context.getString(R.string.log_hf_vad_discarded_fmt, reasonLabel, activeMs, totalMs))
        if (totalMs >= 150) {
            val msg = context.getString(R.string.hf_vad_discarded_pill_fmt, reasonLabel, totalMs)
            listener.onStatus(msg)
            notifySubtitle(msg)
        }
        if (wasForced) {
            listener.onLog(context.getString(R.string.log_hf_force_listen_no_speech))
            listener.onStatus(context.getString(R.string.hf_status_vad_ready))
        }
        if (!TtsSpeaker.isSpeaking) {
            releaseMediaFocus()
        }
        if (!pausedForSensitive && engine == Engine.VAD) {
            setState(State.WAITING, force = true)
        }
    }

    /** 0.7.1: 게이트가 버린 이유 코드를 사람이 읽는 문구로 바꿉니다. */
    private fun discardReasonLabel(code: String): String = when (code) {
        AmbientSpeechGate.REASON_FLAT_HUM -> context.getString(R.string.hf_discard_flat_hum)
        AmbientSpeechGate.REASON_TRANSIENT_CLICK -> context.getString(R.string.hf_discard_transient_click)
        else -> context.getString(R.string.hf_discard_too_short)
    }

    /** VAD 가 발화 한 건(WAV)을 끝냈을 때 메인 스레드에서 불립니다. */
    private fun onVadUtterance(wav: ByteArray) {
        if (!running || engine != Engine.VAD || pausedForSensitive) {
            vadLoop?.finishProcessing()
            if (pausedForSensitive) releaseMediaFocus()
            return
        }
        if (!AiRouter.hasAnyKey(context)) {
            val msg = context.getString(R.string.overlay_ai_no_key)
            listener.onStatus(msg)
            notifySubtitle(msg)
            listener.onLog(context.getString(R.string.log_gemini_no_key))
            finishVadAfter(ERROR_RESUME_DELAY_MS)
            return
        }
        val modeLabel = context.getString(R.string.log_hf_vad_sending_fmt, wav.size / 1024, currentProviderHint(context))
        setState(State.THINKING, force = true)
        listener.onStatus(context.getString(R.string.hf_status_thinking))
        listener.onLog(modeLabel)

        val thread = Thread({
            val shot = if (!pausedForSensitive && ScreenCaptureService.isSessionActive()) {
                try {
                    ScreenCaptureService.captureJpeg()
                } catch (e: Exception) {
                    null
                }
            } else {
                null
            }
            val uiTree = try {
                VoicePilotAccessibilityService.dumpCurrentUi(context)
            } catch (e: Exception) {
                ""
            }
            val size = try {
                ActionExecutor(context).screenSize()
            } catch (e: Exception) {
                null
            }
            listener.onLog(
                context.getString(
                    R.string.log_ai_request_fmt,
                    context.getString(R.string.common_on),
                    context.getString(if (shot != null) R.string.common_on else R.string.common_off),
                    uiTree.length
                )
            )
            if (shot != null) {
                listener.onLog(context.getString(R.string.log_gemini_screenshot_fmt, shot.size / 1024))
            }
            // 0.5.4: 선택한 제공자 모드에 따라 Gemini 또는 Groq 로 보냅니다. (Groq 차례면 Whisper 받아쓰기 후 채팅)
            AiRouter.ask(
                context,
                GeminiClient.Query(
                    audioWav = wav,
                    screenshotJpeg = shot,
                    uiTree = uiTree,
                    screenWidth = size?.x ?: 0,
                    screenHeight = size?.y ?: 0,
                    allowContinueLoop = true
                )
            ) { reply ->
                if (running && engine == Engine.VAD) {
                    handleVadTurn(reply, 1, reply.heard.trim(), "")
                } else {
                    vadLoop?.finishProcessing()
                }
            }
        }, "VoicePilotVadAsk")
        thread.isDaemon = true
        thread.start()
    }

    /**
     * 5.0: VAD 모드에서 Gemini REST 응답 한 턴을 처리합니다. (메인 스레드)
     * continue_loop 가 true 면 중간 턴으로 보고 액션 실행 → 350ms 대기 → 새 화면으로 다시 확인합니다.
     * 0.6.0: 최대 6턴(MAX_AUTONOMOUS_TURNS)이며, 마지막 턴에서만 최종 답을 TTS 로 읽습니다.
     */
    private fun handleVadTurn(
        reply: GeminiClient.Reply,
        turn: Int,
        originalHeard: String,
        actionSummary: String,
        languageHint: String = ""
    ) {
        if (!running || engine != Engine.VAD) return
        if (pausedForSensitive) {
            finishVadAfter(0L)
            return
        }
        if (!reply.ok) {
            val err = reply.error ?: "unknown"
            val msg = context.getString(R.string.overlay_ai_error_fmt, err)
            listener.onLog(context.getString(R.string.log_gemini_error_fmt, err))
            if (turn <= 1) {
                listener.onStatus(msg)
                notifySubtitle(msg)
            }
            finishVadAfter(ERROR_RESUME_DELAY_MS)
            return
        }

        // 0.6.5: 소음·유튜브 대화 차단 센서 — 유튜브 대사·주변 잡음으로 분류한 받아쓰기는
        //       AI 답변·말풍선·소리·액션 없이 조용히 무시하고 바로 다시 듣습니다. (0.8초 보정 대기도 건너뜀)
        if (reply.silentIgnore) {
            val ignoredText = (if (turn <= 1) reply.heard.trim() else originalHeard).ifEmpty { "-" }
            val reason = reply.ignoreReason.ifEmpty { "IGNORED" }
            // 0.7.1: 이유 코드를 함께 남기고, 알약·메인 화면에 잠깐 "들린 말 + 무시됨(이유)"을 보여 줍니다.
            listener.onLog(context.getString(R.string.log_hf_media_ignored_reason_fmt, reason, ignoredText))
            // 0.7.2: 호출어 모드 때문에 버린 말이면 "메인 화면 버튼으로 끌 수 있다"는 안내를 알약에 담고, 로그에 한 번 팁을 남깁니다.
            val notice = if (reason == "NO_WAKE_WORD") {
                if (!wakeOnlyHintLogged) {
                    wakeOnlyHintLogged = true
                    listener.onLog(context.getString(R.string.log_wake_only_off_hint))
                }
                context.getString(R.string.hf_ignored_no_wake_pill_fmt, ignoredText, reason)
            } else {
                context.getString(R.string.hf_ignored_pill_fmt, ignoredText, reason)
            }
            listener.onStatus(notice)
            notifySubtitle(notice)
            finishVadAfter(0L, skipCalibration = true)
            return
        }

        // 0.7.2: 호출어("다온아")만 말하고 멈춤 → 조용히 버리지 않고 8초 명령 대기 창을 엽니다. (Siri/Alexa 스타일)
        //        무장 창 안의 다음 말은 호출어 모드(wake_word_only_enabled)여도 그대로 받습니다. (TTS 무음 유지)
        if (reply.wakeArmed) {
            val wakeHeard = (if (turn <= 1) reply.heard.trim() else originalHeard).ifEmpty { "-" }
            val armedUntil = WakeWordArm.arm(SystemClock.uptimeMillis())
            listener.onLog(context.getString(R.string.log_wake_armed_fmt, wakeHeard))
            val notice = context.getString(R.string.wake_armed_pill_fmt)
            listener.onStatus(notice)
            notifySubtitle(notice)
            scheduleWakeArmExpiry(armedUntil)
            finishVadAfter(0L, skipCalibration = true)
            return
        }

        val speech = reply.speech.trim()
        val said = if (turn <= 1) reply.heard.trim() else originalHeard
        val actions = reply.actionsJson.take(MAX_ACTIONS_PER_TURN)
        if (turn <= 1 && said.isNotEmpty()) {
            listener.onLog(context.getString(R.string.log_hf_heard_fmt, said))
        }

        // 사용자 말에 "그만 / 정지 / 스톱 / stop / ストップ …" 이 있으면 자동 종료 (첫 턴에서만)
        if (turn <= 1 && (reply.stop || containsStopWord(said))) {
            val reason = context.getString(R.string.hf_stopped_by_voice)
            listener.onStatus(reason)
            notifySubtitle(GeminiClient.formatWithHeard(said, if (speech.isNotEmpty()) speech else reason, reply.provider))
            listener.onLog(context.getString(R.string.log_hf_stop_by_voice_fmt, said.ifEmpty { "stop" }))
            stop(reason, announceAfter = speech.ifEmpty { null })
            return
        }

        // 4.2: 배경 미디어(유튜브 대사 등)만 들렸거나 순수 잡음일 때 — 조용히 무시
        if (turn <= 1 && speech.isEmpty() && actions.isEmpty() && !reply.continueLoop) {
            if (said.isNotEmpty()) {
                // 0.5.3: Gemini 가 사용자의 말을 받아쓰긴 했는데 빈 응답을 돌려준 경우 —
                //        조용히 넘기지 않고 짧게 다시 말해 달라고 안내합니다.
                val unclear = context.getString(R.string.hf_unclear_reply)
                listener.onLog(context.getString(R.string.log_hf_unclear_heard_fmt, said))
                notifySubtitle(GeminiClient.formatWithHeard(said, unclear, reply.provider))
                // 0.5.6: 음성 답변이 켜져 있을 때만 TTS 로 읽고, 꺼져 있으면 말풍선만 보여 주고 짧게 쉰 뒤 다시 듣습니다.
                val speakAloud = GeminiPrefs.isVoiceReplyEnabled(context)
                if (speakAloud) {
                    TtsSpeaker.speak(unclear, Locale.getDefault().language)
                    setState(State.SPEAKING, force = true)
                }
                val thread = Thread({
                    if (speakAloud) {
                        TtsSpeaker.waitUntilDone(TTS_WAIT_MAX_MS)
                    } else {
                        try {
                            Thread.sleep(silentLingerMs(unclear))
                        } catch (e: InterruptedException) {
                            Thread.currentThread().interrupt()
                        }
                    }
                    try {
                        Thread.sleep(ECHO_GRACE_MS)
                    } catch (e: InterruptedException) {
                        Thread.currentThread().interrupt()
                    }
                    vadLoop?.finishProcessing()
                    mainHandler.post {
                        if (running && engine == Engine.VAD && !pausedForSensitive) {
                            setState(State.WAITING, force = true)
                        }
                        if (running && engine == Engine.VAD && !TtsSpeaker.isSpeaking) {
                            releaseMediaFocus()
                        }
                    }
                }, "VoicePilotTtsGate")
                thread.isDaemon = true
                thread.start()
                return
            }
            listener.onLog(context.getString(R.string.log_hf_media_ignored_fmt, "-"))
            finishVadAfter(0L)
            return
        }

        val wantsContinue = reply.continueLoop && !reply.stop && turn < MAX_AUTONOMOUS_TURNS
        listener.onLog(
            context.getString(
                R.string.log_autoloop_turn_fmt,
                turn,
                MAX_AUTONOMOUS_TURNS,
                actions.size,
                wantsContinue.toString()
            )
        )
        if (reply.continueLoop && !reply.stop && turn >= MAX_AUTONOMOUS_TURNS) {
            listener.onLog(context.getString(R.string.log_autoloop_max_reached_fmt, MAX_AUTONOMOUS_TURNS))
        }
        if (turn > 1 && speech.isNotEmpty()) {
            listener.onLog(context.getString(R.string.log_gemini_reply_fmt, reply.lang.ifEmpty { "?" }, speech))
        }

        if (wantsContinue) {
            // 중간 턴: 완료 멘트를 읽지 않고, 액션 실행 → 350ms 뒤 새 화면으로 다시 확인합니다.
            if (speech.isNotEmpty()) {
                notifySubtitle(GeminiClient.formatWithHeard(said, speech, reply.provider))
            }
            val replyLang = reply.lang.ifEmpty { languageHint }
            runActionsInBackground(actions, replyLang) { _, summary ->
                continueVadLoop(turn + 1, originalHeard, (actionSummary + " " + summary).trim(), replyLang)
            }
            return
        }

        // 마지막 턴: 최종 답을 말하고 액션을 실행한 뒤 대기 상태로 복귀합니다.
        listener.onLog(context.getString(R.string.log_gemini_reply_fmt, reply.lang.ifEmpty { "?" }, speech))
        // 0.5.6: 음성으로 대답하기가 꺼져 있으면(기본 OFF) TTS 를 건너뛰고 말풍선으로만 보여 줍니다.
        val speakAloud = GeminiPrefs.isVoiceReplyEnabled(context)
        if (speech.isNotEmpty()) {
            notifySubtitle(GeminiClient.formatWithHeard(said, speech, reply.provider))
            if (speakAloud) {
                TtsSpeaker.speak(speech, reply.lang)
                setState(State.SPEAKING, force = true)
            }
        } else if (actions.isEmpty()) {
            notifySubtitle(GeminiClient.formatWithHeard(said, context.getString(R.string.overlay_ai_empty_reply), reply.provider))
        }

        // TtsSpeaker 발화가 완전히 끝날 때까지 마이크 입력을 게이트(에코 방지)한 뒤 자동 대기 복귀
        // (0.5.6: 음성 답변이 꺼져 있으면 TTS 를 기다리지 않고 말풍선을 읽을 짧은 여유 뒤 바로 다음 듣기로 돌아갑니다)
        val thread = Thread({
            if (actions.isNotEmpty()) {
                executeActionsInBackground(actions, said, speech, reply.provider, reply.lang.ifEmpty { languageHint })
            }
            if (speech.isNotEmpty()) {
                if (speakAloud) {
                    TtsSpeaker.waitUntilDone(TTS_WAIT_MAX_MS)
                } else {
                    try {
                        Thread.sleep(silentLingerMs(speech))
                    } catch (e: InterruptedException) {
                        Thread.currentThread().interrupt()
                    }
                }
            } else {
                try {
                    Thread.sleep(300L)
                } catch (e: InterruptedException) {
                    Thread.currentThread().interrupt()
                }
            }
            try {
                Thread.sleep(ECHO_GRACE_MS)
            } catch (e: InterruptedException) {
                Thread.currentThread().interrupt()
            }
            vadLoop?.finishProcessing()
            mainHandler.post {
                if (running && engine == Engine.VAD && !pausedForSensitive) {
                    setState(State.WAITING, force = true)
                }
                if (running && engine == Engine.VAD && !TtsSpeaker.isSpeaking) {
                    // 4.2: 응답과 TTS 가 끝나면 미디어 포커스를 풀어 유튜브 소리를 되살립니다.
                    releaseMediaFocus()
                }
            }
        }, "VoicePilotTtsGate")
        thread.isDaemon = true
        thread.start()
    }

    /**
     * 0.6.0: 이번 턴 언어(lang)를 기억하고, 가게 확인 결과 같은 긴 안내를 메인 스레드의 다이나믹 아일랜드 말풍선으로
     * 보여 줄 수 있는 ActionExecutor 를 만듭니다.
     */
    private fun newActionExecutor(lang: String): ActionExecutor {
        return ActionExecutor(context) { text ->
            mainHandler.post { notifySubtitle(text) }
        }.also { it.replyLanguage = lang }
    }

    /**
     * 5.0: 최종 턴의 액션 목록을 백그라운드 스레드에서 순서대로 실행합니다.
     * 각 액션 결과는 로그·상태·자막에 남깁니다. (메인 스레드가 아닌 곳에서 호출)
     */
    private fun executeActionsInBackground(
        actions: List<String>,
        said: String,
        speech: String,
        provider: String,
        lang: String = ""
    ): Boolean {
        if (actions.isEmpty()) return true
        val executor = newActionExecutor(lang)
        var allOk = true
        for (actionJson in actions.take(MAX_ACTIONS_PER_TURN)) {
            if (pausedForSensitive || !running) break
            val ok = try {
                executor.executeAction(actionJson)
            } catch (e: Exception) {
                false
            }
            if (!ok) allOk = false
            mainHandler.post {
                if (!running) return@post
                listener.onLog(context.getString(R.string.log_gemini_action_fmt, actionJson, ok.toString()))
                val msg = if (ok) {
                    context.getString(R.string.overlay_ai_action_ok_fmt, actionLabel(actionJson))
                } else {
                    actionFailMessage(actionJson)
                }
                listener.onStatus(msg)
                notifySubtitle(
                    GeminiClient.formatWithHeard(said, (if (speech.isNotEmpty()) "$speech\n" else "") + msg, provider)
                )
            }
        }
        return allOk
    }

    /** 5.0: 중간 턴의 액션을 백그라운드에서 실행하고 결과 요약과 함께 onDone(메인 스레드)을 부릅니다. */
    private fun runActionsInBackground(
        actions: List<String>,
        lang: String = "",
        onDone: (Boolean, String) -> Unit
    ) {
        if (actions.isEmpty()) {
            onDone(true, "")
            return
        }
        val thread = Thread({
            val executor = newActionExecutor(lang)
            var allOk = true
            val doneNames = ArrayList<String>()
            for (actionJson in actions.take(MAX_ACTIONS_PER_TURN)) {
                if (pausedForSensitive || !running) break
                val ok = try {
                    executor.executeAction(actionJson)
                } catch (e: Exception) {
                    false
                }
                if (!ok) allOk = false
                doneNames.add(actionLabel(actionJson))
                mainHandler.post {
                    if (!running) return@post
                    listener.onLog(context.getString(R.string.log_gemini_action_fmt, actionJson, ok.toString()))
                    val msg = if (ok) {
                        context.getString(R.string.overlay_ai_action_ok_fmt, actionLabel(actionJson))
                    } else {
                        actionFailMessage(actionJson)
                    }
                    listener.onStatus(msg)
                }
            }
            val summary = doneNames.joinToString(", ")
            mainHandler.post {
                if (running && engine == Engine.VAD) onDone(allOk, summary)
                else vadLoop?.finishProcessing()
            }
        }, "VoicePilotVadActions")
        thread.isDaemon = true
        thread.start()
    }

    /** 5.0: 자율 루프 다음 턴 — 350ms 기다린 뒤 최신 스크린샷과 UI 트리로 Gemini 에게 다시 확인합니다. */
    private fun continueVadLoop(
        nextTurn: Int,
        originalHeard: String,
        actionSummary: String,
        languageHint: String = ""
    ) {
        if (!running || engine != Engine.VAD) {
            vadLoop?.finishProcessing()
            return
        }
        if (pausedForSensitive) {
            finishVadAfter(0L)
            return
        }
        if (!AiRouter.hasAnyKey(context)) {
            val msg = context.getString(R.string.overlay_ai_no_key)
            listener.onStatus(msg)
            notifySubtitle(msg)
            listener.onLog(context.getString(R.string.log_gemini_no_key))
            finishVadAfter(ERROR_RESUME_DELAY_MS)
            return
        }
        listener.onLog(
            context.getString(
                R.string.log_autoloop_recheck_fmt,
                RECHECK_DELAY_MS.toInt(),
                nextTurn,
                MAX_AUTONOMOUS_TURNS
            )
        )
        listener.onStatus(context.getString(R.string.hf_status_thinking))

        val thread = Thread({
            try {
                Thread.sleep(RECHECK_DELAY_MS)
            } catch (e: InterruptedException) {
                Thread.currentThread().interrupt()
            }
            if (!running || engine != Engine.VAD || pausedForSensitive) {
                mainHandler.post { if (running && !pausedForSensitive) finishVadAfter(0L) }
                return@Thread
            }
            val shot = if (ScreenCaptureService.isSessionActive()) {
                try {
                    ScreenCaptureService.captureJpeg()
                } catch (e: Exception) {
                    null
                }
            } else {
                null
            }
            val uiTree = try {
                VoicePilotAccessibilityService.dumpCurrentUi(context)
            } catch (e: Exception) {
                ""
            }
            val size = try {
                ActionExecutor(context).screenSize()
            } catch (e: Exception) {
                null
            }
            AiRouter.ask(
                context,
                GeminiClient.Query(
                    audioWav = null,
                    screenshotJpeg = shot,
                    uiTree = uiTree,
                    screenWidth = size?.x ?: 0,
                    screenHeight = size?.y ?: 0,
                    loopTurn = nextTurn,
                    originalCommand = originalHeard,
                    previousActionsSummary = actionSummary,
                    allowContinueLoop = true,
                    detectedLanguage = languageHint
                )
            ) { reply ->
                if (running && engine == Engine.VAD) {
                    handleVadTurn(reply, nextTurn, originalHeard, actionSummary, languageHint)
                } else {
                    vadLoop?.finishProcessing()
                }
            }
        }, "VoicePilotVadRecheck")
        thread.isDaemon = true
        thread.start()
    }

    /** 0.5.4: 로그에 남길 이번 턴 제공자 안내 (예: "Gemini/Groq 자동 번갈아") */
    private fun currentProviderHint(ctx: Context): String {
        val mode = GeminiPrefs.getProviderMode(ctx)
        return when (mode) {
            GeminiPrefs.MODE_GEMINI_ONLY -> "Gemini"
            GeminiPrefs.MODE_GROQ_ONLY -> "Groq"
            GeminiPrefs.MODE_FAILOVER_GEMINI_FIRST -> "Gemini→Groq"
            else -> if (GeminiPrefs.hasGroqApiKey(ctx)) "Gemini/Groq" else "Gemini"
        }
    }

    /** 0.5.6 · 0.6.4: 음성 답변이 꺼져 있을 때 화면 말풍선을 읽을 짧은 여유 시간 (0.6~2.0초). */
    private fun silentLingerMs(text: String): Long =
        (600L + text.length * 32L).coerceAtMost(2000L)

    private fun finishVadAfter(delayMs: Long, skipCalibration: Boolean = false) {
        val resume = Runnable {
            if (!running || engine != Engine.VAD) return@Runnable
            vadLoop?.finishProcessing(skipCalibration)
            if (!pausedForSensitive) setState(State.WAITING, force = true)
            if (!TtsSpeaker.isSpeaking) releaseMediaFocus()
        }
        if (delayMs <= 0L) {
            mainHandler.post(resume)
        } else {
            mainHandler.postDelayed(resume, delayMs)
        }
    }

    private fun actionLabel(actionJson: String): String {
        return try {
            val obj = JSONObject(actionJson)
            obj.optString("type", "").ifEmpty { obj.optString("action", "") }.ifEmpty { actionJson }
        } catch (e: Exception) {
            actionJson
        }
    }

    /** 0.7.2: 앱 열기 실패는 친절한 한글 안내로, 나머지는 기존 실행 실패 문구로 보여 줍니다. */
    private fun actionFailMessage(actionJson: String): String {
        val label = actionLabel(actionJson)
        return if (label == "launch_app" || label == "app_home") {
            context.getString(R.string.overlay_app_open_fail_fmt)
        } else {
            context.getString(R.string.overlay_ai_action_fail_fmt, label)
        }
    }

    /** 0.7.2: 8초 뒤 무장 창이 저절로 닫히면 상태 점을 원래 대기 색으로 돌리고 안내를 바꿉니다. */
    private fun scheduleWakeArmExpiry(untilMs: Long) {
        mainHandler.removeCallbacks(wakeArmExpiryRunnable)
        val delay = (untilMs - SystemClock.uptimeMillis()).coerceAtLeast(0L) + 60L
        mainHandler.postDelayed(wakeArmExpiryRunnable, delay)
    }

    companion object {
        /** 지금 핸즈프리 세션이 실행 중인지 (메인 화면 상태 표시용) */
        @Volatile
        var isActive: Boolean = false
            private set

        /**
         * 0.5.4: 지금 마이크에 들어오는 목소리 크기 (0..1, RMS 를 부드럽게 정규화한 값).
         * 떠 있는 버블의 점 행렬 이퀄라이저가 이 값을 읽어 실시간으로 출렁입니다.
         */
        @Volatile
        var liveInputLevel: Float = 0f

        /** 지금 사용 중인 엔진 (NONE / LIVE / VAD) — 메인 화면에 Live WebSocket / VAD 연속 모드 로 표시 */
        @Volatile
        var currentEngine: Engine = Engine.NONE
            private set

        /** 현재 세션 상태 */
        @Volatile
        var currentState: State = State.IDLE
            private set

        /** 민감 앱 보호로 일시정지 중인지 */
        @Volatile
        var sensitivePaused: Boolean = false
            private set

        /** 4.1: 핸즈프리 중 마지막으로 표시한 자막 (메인 화면 답변란 표시용) */
        @Volatile
        var lastSubtitle: String = ""
            private set

        private const val SETUP_TIMEOUT_MS = 4000L
        private const val SESSION_LIMIT_MS = 10 * 60 * 1000L
        private const val WARN_BEFORE_MS = 9 * 60 * 1000L
        private const val GUARD_TICK_MS = 500L
        // 4.3: 화면 꺼짐 대기용 PARTIAL_WAKE_LOCK (세션 자동 종료 10분보다 여유 있게 11분)
        private const val WAKE_LOCK_TAG = "VoicePilot:HandsFreeSession"
        private const val WAKE_LOCK_TIMEOUT_MS = 11 * 60 * 1000L

        private const val VAD_SAMPLE_RATE = 16000
        private const val VAD_FRAME_SAMPLES = 480 // 16kHz 에서 30ms
        private const val VAD_FRAME_MS = 30
        private const val PRE_ROLL_FRAMES = 17 // 510ms (약 500ms) — 첫 글자 잘림 방지
        private const val ONSET_FRAMES = 2 // 60ms 이상 말소리가 이어지면 시작
        private const val CALIBRATE_MS = 800L // 0.8초 — 시작 직후 바로 말해도 놓치지 않게 단축
        private const val END_SILENCE_MS = 750 // 0.7.1: 500 → 750 (조금 느리게/조용히 말하는 한국어 명령이 끝나기 전에 잘리는 일을 줄임 · 원격 vadSilenceMs/민감도 설정이 있으면 그 값을 씁니다)
        private const val MAX_UTTERANCE_MS = 7_000 // 4.2: 12초 → 7초 (유튜브 소음 환경에서 녹음이 너무 길게 끌리지 않게)
        // 0.6.5: 유튜브·미디어 재생 중에는 최대 발화 길이를 3.5초로 짧게 제한 (끝나지 않는 대사가 녹음기를 붙잡지 않게)
        private const val MAX_UTTERANCE_MEDIA_MS = 3_500
        // 0.6.5: 소음·유튜브 대화 차단 센서 — 적응형 소음 바닥 EMA 계수(30ms 프레임 기준)와 미디어 상태 갱신 주기
        private const val NOISE_FLOOR_RISE_ALPHA = 0.03 // 천천히 올라감 (약 1초)
        private const val NOISE_FLOOR_DECAY_ALPHA = 0.12 // 적당히 빠르게 내려감 (약 0.25초)
        private const val MEDIA_ACTIVE_POLL_MS = 300L
        private const val MAX_GATE_FRAMES = 500 // 약 15초분(3.5~7초 발화보다 충분히 큼)
        private const val FORCED_LISTEN_MAX_MS = 6_000 // 4.2: 더블탭 1회 듣기 최대 길이
        private const val RELATIVE_END_SILENCE_MS = 600 // 0.7.1: 450 → 600 — 발화 피크 대비 에너지 급하강 시 조금 더 여유 있게 종료
        private const val RELATIVE_DROP_FACTOR = 0.35 // 4.2: 발화 피크의 35% 아래로 떨어지면 배경 수준으로 간주
        private const val LIVE_FORCE_FOCUS_MS = 8_000L // 4.2: Live 모드 더블탭 시 미디어 일시정지 유지 시간
        private const val DUCK_WATCHDOG_MS = 20_000L // 0.6.0: duck(재생 소리만 잠깐 낮춤) 최대 유지 시간 — 넘으면 자동 해제
        private const val MIN_ACTIVE_MS = 140 // 0.6.4: 180 → 140 (음성 반응속도 ↑ · 짧은 대답도 받아들이게)
        private const val MIN_UTTERANCE_MS = 240 // 0.6.4: 300 → 240
        private const val MIN_NOISE_FLOOR = 30.0
        private const val MAX_NOISE_FLOOR = 600.0 // 0.5.3: 4000 → 600 (배경 소음이 커도 임계값이 무한정 높아지지 않게)
        private const val MIN_SPEECH_RMS = 120.0 // 0.5.3: 220 → 120 (기본값 · 원격 vadMinRms/민감도 설정이 있으면 그 값을 씁니다)
        private const val SPEECH_NOISE_FACTOR = 1.65 // 0.5.3: 2.0 → 1.65 (소음 바닥보다 조금만 커도 발화로 인식)
        private const val ECHO_GRACE_MS = 250L // 0.6.4: 350 → 250 (에코 방지 여유는 지키면서 다음 듣기까지 더 빠르게)
        private const val ERROR_RESUME_DELAY_MS = 900L
        private const val TTS_WAIT_MAX_MS = 20_000L
        // 0.5.1: VAD AudioRecord 일시 오류 자동 복구
        private const val VAD_ERROR_RETRY_DELAY_MS = 800L
        private const val MAX_VAD_ERROR_RETRIES = 3
        // 0.7.1: 10분 자동 종료가 진행 중인 턴과 겹치면 5초씩 최대 6번(30초) 미룹니다.
        private const val MAX_TIMEOUT_DEFERRALS = 6
        private const val TIMEOUT_DEFER_MS = 5_000L
        private const val VAD_HEALTHY_FRAMES = 10 // 30ms × 10 = 약 0.3초 동안 정상으로 읽히면 복구 성공으로 간주
        // 5.0: 다중 스텝 자율 루프 · 0.6.0: Joyride 식 다단계 흐름(카메라→간판→지도→가게 확인, 편집→자르기→자막→재생)을
        //      끝까지 마칠 수 있도록 3 → 6턴으로 늘렸습니다.
        private const val MAX_AUTONOMOUS_TURNS = 6

        private const val MAX_ACTIONS_PER_TURN = 5
        private const val RECHECK_DELAY_MS = 350L // 0.6.4: 450 → 350 (동작 후 화면 재확인 대기 단축)

        /**
         * 민감 앱(은행·결제·비밀번호 관리자 등) 패키지 이름 키워드입니다.
         * 하나라도 포함되면 핸즈프리가 화면/마이크 전송과 조작을 잠시 멈춥니다.
         */
        private val SENSITIVE_KEYWORDS = listOf(
            "bank", "pay", "pass", "wallet",
            "kakaopay", "kakaobank", "toss", "paypay", "linepay", "rakutenpay", "merpay", "dbarai",
            "smbc", "mufg", "mizuho", "sbi", "shinhan", "kbcard", "woori", "hana",
            "bitwarden", "1password", "lastpass", "keepass", "password"
        )

        /**
         * 0.5.4: 이름을 NoahVoice 로 바꿨습니다. "노아보이스 꺼/종료", "noah voice off", "ノアボイス終了" 와
         *       예전 이름("보이스파일럿 꺼/종료", "quit voicepilot") 둘 다 인정합니다.
         * 0.7.0: 새 이름 DaonVoice("다온보이스 꺼/종료", "daon voice off", "ダオンボイス終了")도 인정합니다.
         * 0.5.1: 말로 핸즈프리를 끄는 것은 '핸즈프리/보이스파일럿 자체를 끄는' 명확한 표현만 인정합니다.
         * 예) "핸즈프리 종료", "핸즈프리 정지", "핸즈프리 꺼", "다온보이스 종료", "다온보이스 꺼", "노아보이스 종료", "노아보이스 꺼", "보이스파일럿 종료", "보이스파일럿 꺼",
         *     "stop hands free", "quit daonvoice", "quit noahvoice", "quit voicepilot", "ハンズフリー終了", "ダオンボイス終了", "ノアボイス終了".
         * "정지", "그만", "스톱", "stop", "영상 정지", "그만해" 같은 짧은 단어나 미디어·동작 정지 명령은
         * 더 이상 핸즈프리를 끄지 않습니다. (유튜브 대사에 섞여도 세션이 꺼지지 않게)
         */
        private val STOP_PHRASE_REGEX = Regex(
            "(?i)(" +
                "(?:핸즈프리|핸드프리|다온\\s*보이스|daon\\s*voice|노아\\s*보이스|noah\\s*voice|보이스\\s*파일럿|voice\\s*pilot|hands?[\\s-]*free|ハンズフリー|ダオン\\s*ボイス|ノア\\s*ボイス|ボイス\\s*パイロット)" +
                "(?:\\s*(?:모드|mode))?" +
                "(?:\\s*(?:를|을|を))?" +
                "\\s*(?:종료|정지|중지|그만|꺼|끄|해제|멈춰|stop|quit|exit|end|off|disable|終了|停止|やめ|止め|オフ)" +
                "|" +
                "(?:stop|quit|exit|end|turn\\s+off|disable)\\s+(?:the\\s+)?(?:hands?[\\s-]*free|daon\\s*voice|noah\\s*voice|voice\\s*pilot)" +
                ")"
        )

        /** 패키지 이름이 민감한 앱(은행·결제·비밀번호 관리자)인지 판단합니다. 우리 앱은 제외합니다. */
        fun isSensitivePackage(pkg: String?): Boolean {
            if (pkg.isNullOrBlank()) return false
            val lower = pkg.lowercase(Locale.ROOT)
            if (lower == "com.jihoon.voicepilot" || lower.startsWith("com.jihoon.voicepilot.")) return false
            return SENSITIVE_KEYWORDS.any { lower.contains(it) }
        }

        /**
         * 0.5.1: 사용자가 핸즈프리·DaonVoice(예전 이름 NoahVoice·VoicePilot) 자체를 끄라고 명확히 말했는지 확인합니다.
         * 짧은 단어("정지", "그만", "스톱", "stop")만으로는 false 를 돌려줍니다.
         */
        fun containsStopWord(text: String): Boolean {
            val clean = text.trim()
            if (clean.isEmpty()) return false
            return STOP_PHRASE_REGEX.containsMatchIn(clean)
        }
    }
}
