package com.jihoon.voicepilot

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.content.res.ColorStateList
import android.graphics.PixelFormat
import android.graphics.Point
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import android.widget.Button
import android.widget.TextView
import org.json.JSONObject
import kotlin.math.abs

/**
 * VoicePilot 3단계: 다른 앱 위에 떠 있는 접기/펼치기 플로팅 버블입니다.
 *
 * - 접힌 상태(기본): 화면을 가리지 않는 작은 원형 "VP" 버블 + 상태 점.
 *     · 상태 점 색: 회색(마이크 꺼짐) / 파랑(소리 대기) / 초록(소리 감지) / 주황(박수 감지)
 *                   / 보라(음성 질문 녹음 중) / 노랑(Gemini 생각 중)
 *     · 끌면 이동하고(화면 경계 밖으로 나가지 않게 Clamping), 누르면 패널이 펼쳐집니다.
 * - 펼친 상태: 🎤 Ask AI 버튼, Gemini 답변 자막 영역, 박수 스크롤 ON/OFF, 스크롤 ↓/↑, UI 스캔,
 *              접기(—), 빨간 정지 버튼.
 * - 🎤 Ask AI 흐름 (3단계):
 *     누르면 녹음 시작(보라 점) → 다시 누르면 전송(또는 8초 자동 종료) → 생각 중(노랑 점)
 *     → Gemini 응답 수신 → 자막 표시 + TTS 로 읽어 주기 → action 이 있으면 1회 자동 실행.
 *     녹음 중에는 박수 스크롤(마이크 감지)을 잠시 멈췄다가, 질문이 끝나면 다시 켭니다.
 * - 🎙️ 핸즈프리 흐름 (4단계):
 *     패널의 🎙️ 핸즈프리 시작 버튼 → HandsFreeSessionManager 가 Live WebSocket(엔진 A)을 시도하고,
 *     실패/시간 초과 시 VAD 연속 모드(엔진 B)로 자동 전환합니다. 버튼을 다시 누르지 않아도
 *     말만 하면 알아듣고 화면을 보고 폰을 조작합니다. 버블을 길게 누르거나 패널 Stop 으로 언제든 긴급 정지.
 *     10분 자동 종료, 민감 앱(은행·결제) 보호 기능이 들어 있습니다.
 * - 4.2: 핸즈프리 중 접힌 VP 버블을 두 번 톡톡(더블탭)하면 미디어(유튜브 등)를 잠깐 멈추고
 *      바로 1회 듣기(HandsFreeSessionManager.triggerListenNow)를 시작합니다.
 *      (싱글탭 = 패널 펼치기, 롱프레스 = 핸즈프리 긴급 정지는 그대로입니다)
 */
class FloatingOverlayService : Service() {

    private lateinit var windowManager: WindowManager
    private var overlayView: View? = null
    private lateinit var layoutParams: WindowManager.LayoutParams

    private var bubbleView: View? = null
    private var panelView: View? = null
    private var bubbleDot: View? = null
    private var panelDot: View? = null
    // 0.5.4: 버블 가운데 점 행렬 이퀄라이저 (상태 점도 이 안에 그립니다)
    private var equalizerBadge: EqualizerBadgeView? = null
    private var overlayStatus: TextView? = null
    private var btnClapToggle: Button? = null
    private var btnOverlayAskAi: Button? = null
    private var tvOverlayAiAnswer: TextView? = null
    private var btnOverlayHandsFree: Button? = null
    /** 0.7.1: 플로팅 패널의 음성 출력 ON/OFF 1탭 버튼 */
    private var btnOverlayVoiceOutput: Button? = null

    // ---- 0.5.6: 화면 맨 위 카메라 펀치홀에 붙는 다이나믹 아일랜드 응답 알약 ----
    private var islandReply: IslandReplyOverlay? = null

    // ---- 4단계 핸즈프리 상태 ----
    private var handsFreeManager: HandsFreeSessionManager? = null
    private var handsFreeEngine: HandsFreeSessionManager.Engine = HandsFreeSessionManager.Engine.NONE
    private var handsFreeState: HandsFreeSessionManager.State = HandsFreeSessionManager.State.IDLE
    private var audioEnginePausedForHandsFree = false
    private var handsFreeBlinkOn = false
    private val handsFreeBlinkRunnable = object : Runnable {
        override fun run() {
            if (destroyed || handsFreeManager == null) return
            handsFreeBlinkOn = !handsFreeBlinkOn
            bubbleView?.alpha = if (handsFreeBlinkOn) 1f else 0.55f
            val dotAlpha = if (handsFreeBlinkOn) 1f else 0.35f
            bubbleDot?.alpha = dotAlpha
            panelDot?.alpha = dotAlpha
            equalizerBadge?.dotAlpha = dotAlpha
            mainHandler.postDelayed(this, 550L)
        }
    }

    private val handsFreeListener = object : HandsFreeSessionManager.Listener {
        override fun onEngineChanged(engine: HandsFreeSessionManager.Engine) {
            if (destroyed) return
            handsFreeEngine = engine
            updateHandsFreeUi()
            updateStatusDots(AudioTriggerEngine.soundActive, false)
            updateNotification()
        }

        override fun onStateChanged(state: HandsFreeSessionManager.State) {
            if (destroyed) return
            handsFreeState = state
            updateStatusDots(AudioTriggerEngine.soundActive, false)
        }

        override fun onStatus(text: String) {
            if (destroyed) return
            setPanelStatus(text)
        }

        override fun onSubtitle(text: String) {
            if (destroyed) return
            showAiAnswer(text)
        }

        override fun onLog(text: String) {
            VoicePilotLog.add(text)
        }

        override fun onSessionEnded(reason: String) {
            if (destroyed) return
            handsFreeManager = null
            handsFreeEngine = HandsFreeSessionManager.Engine.NONE
            handsFreeState = HandsFreeSessionManager.State.IDLE
            stopHandsFreeBlink()
            updateHandsFreeUi()
            setPanelStatus(reason)
            updateStatusDots(AudioTriggerEngine.soundActive, false)
            updateNotification()
            resumeAudioAfterHandsFree()
        }
    }

    private var expanded = false
    private var scanPreview: String? = null
    private var audioEngine: AudioTriggerEngine? = null
    private val mainHandler = Handler(Looper.getMainLooper())
    private var clapFlashActive = false

    @Volatile
    private var destroyed = false

    // ---- 3단계 AI 질문 상태 ----
    private var aiState = AI_IDLE
    private var clapEnginePausedForAi = false
    private val queryRecorder: VoiceQueryRecorder by lazy { VoiceQueryRecorder(this, aiRecorderListener) }

    private val clapFlashEnd = Runnable {
        clapFlashActive = false
        updateStatusDots(AudioTriggerEngine.soundActive, false)
    }

    /**
     * 0.5.4: 떠 있는 이퀄라이저에 실시간 마이크 크기를 약 30ms 마다 넘깁니다.
     * 값만 바꾸고 postInvalidateOnAnimation() 으로 다시 그리게 합니다. (requestLayout 없음)
     */
    private val badgeLevelTicker = object : Runnable {
        override fun run() {
            if (destroyed) return
            val badge = equalizerBadge
            if (badge != null) {
                val level = when {
                    handsFreeManager != null ->
                        if (handsFreeState == HandsFreeSessionManager.State.LISTENING) {
                            HandsFreeSessionManager.liveInputLevel
                        } else {
                            0f
                        }
                    aiState == AI_RECORDING -> VoiceQueryRecorder.liveLevel
                    AudioTriggerEngine.engineRunning -> AudioTriggerEngine.soundLevelPercent / 100f
                    else -> 0f
                }
                badge.micLevel = level
                badge.postInvalidateOnAnimation()
            }
            mainHandler.postDelayed(this, 30L)
        }
    }

    private val audioListener = object : AudioTriggerEngine.Listener {
        override fun onClapDetected() {
            if (destroyed) return
            if (aiState != AI_IDLE) return
            if (!AudioTriggerEngine.isClapScrollEnabled(this@FloatingOverlayService)) return
            flashClapIndicator()
            val ok = ActionExecutor(this@FloatingOverlayService).scrollDown()
            setPanelStatus(getString(if (ok) R.string.overlay_clap_scrolled else R.string.overlay_clap_scroll_failed))
            VoicePilotLog.add(getString(R.string.log_clap_detected))
        }

        override fun onLevelChanged(levelPercent: Int, soundActive: Boolean) {
            if (destroyed) return
            if (aiState != AI_IDLE) return
            if (!clapFlashActive) {
                updateStatusDots(soundActive, false)
            }
        }

        override fun onEngineStateChanged(running: Boolean) {
            if (destroyed) return
            updateNotification()
            if (aiState != AI_IDLE || clapEnginePausedForAi) return
            updateStatusDots(AudioTriggerEngine.soundActive, false)
            if (expanded) setPanelStatus(idleStatusText())
            if (!running) {
                VoicePilotLog.add(getString(R.string.log_audio_stopped))
            }
        }

        override fun onEngineError(message: String) {
            if (destroyed) return
            VoicePilotLog.add(message)
            if (aiState != AI_IDLE) return
            setPanelStatus(message)
            updateStatusDots(false, false)
        }
    }

    private val aiRecorderListener = object : VoiceQueryRecorder.Listener {
        override fun onStarted() {
            // 시작 안내는 beginAiRecording() 에서 이미 했습니다.
        }

        override fun onProgress(fraction: Float) {
            if (destroyed || aiState != AI_RECORDING) return
            val seconds = fraction * VoiceQueryRecorder.MAX_DURATION_MS / 1000f
            setPanelStatus(getString(R.string.overlay_recording_progress_fmt, seconds))
        }

        override fun onAutoStopped(wav: ByteArray) {
            if (destroyed || aiState != AI_RECORDING) return
            VoicePilotLog.add(getString(R.string.log_voice_query_auto_stopped_fmt, wav.size / 1024))
            notifyRecordingAutoStopped()
            sendVoiceQuery(wav)
        }

        override fun onError(message: String) {
            if (destroyed) return
            VoicePilotLog.add(message)
            if (aiState == AI_RECORDING) {
                aiState = AI_IDLE
                updateAiUi()
                setPanelStatus(message)
                resumeAudioAfterAi()
            } else {
                setPanelStatus(message)
            }
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        windowManager = getSystemService(WindowManager::class.java)
        createChannel()
        TtsSpeaker.init(this)
        // 4.2: 원격 규칙·설정 캐시와 명령 언어 설정을 서비스에서도 읽을 수 있게 초기화합니다.
        RemoteConfigManager.init(this)
        GeminiPrefs.init(this)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val action = intent?.action
        if (action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }

        val notification = buildNotification()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            var types = ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            if (hasMicPermission()) {
                types = types or ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
            }
            startForeground(NOTIFICATION_ID, notification, types)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }

        if (intent != null && intent.hasExtra(EXTRA_CLAP_ENABLED)) {
            AudioTriggerEngine.setClapScrollEnabled(this, intent.getBooleanExtra(EXTRA_CLAP_ENABLED, false))
        }

        if (overlayView == null) {
            if (!Settings.canDrawOverlays(this)) {
                VoicePilotLog.add(getString(R.string.log_floating_start_failed_no_overlay))
                stopSelf()
                return START_NOT_STICKY
            }
            showOverlay()
        }

        if (overlayView != null) {
            applyClapEnabled(AudioTriggerEngine.isClapScrollEnabled(this))
            val wantHandsFree = action == ACTION_START_HANDSFREE ||
                intent?.getBooleanExtra(EXTRA_START_HANDSFREE, false) == true
            if (!wantHandsFree) {
                startAudioIfPossible()
            }
            if (action == ACTION_SET_CLAP) {
                val enabled = AudioTriggerEngine.isClapScrollEnabled(this)
                VoicePilotLog.add(getString(if (enabled) R.string.log_clap_scroll_on else R.string.log_clap_scroll_off))
            }
            updateStatusDots(AudioTriggerEngine.soundActive, false)
            if (expanded) refreshIdleStatus()

            // 4단계: 다른 화면(메인 화면 버튼 등)에서 요청한 핸즈프리 시작/중지
            if (action == ACTION_STOP_HANDSFREE) {
                stopHandsFree(getString(R.string.hf_stopped_by_button))
            } else if (wantHandsFree) {
                mainHandler.post { startHandsFree() }
            }
        }
        return START_NOT_STICKY
    }

    private fun showOverlay() {
        val view = LayoutInflater.from(this).inflate(R.layout.overlay_floating, null)

        layoutParams = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = 24
            y = 160
        }

        overlayView = view
        bubbleView = view.findViewById(R.id.overlayBubble)
        panelView = view.findViewById(R.id.overlayPanel)
        // 0.5.4: 버블의 상태 점은 EqualizerBadgeView 안에 그립니다. (패널 점은 기존 View 사용)
        panelDot = view.findViewById(R.id.viewPanelStatusDot)
        equalizerBadge = view.findViewById(R.id.viewEqualizerBadge)
        overlayStatus = view.findViewById(R.id.overlayStatus)
        btnClapToggle = view.findViewById(R.id.btnOverlayClapToggle)
        btnOverlayAskAi = view.findViewById(R.id.btnOverlayAskAi)
        tvOverlayAiAnswer = view.findViewById(R.id.tvOverlayAiAnswer)
        btnOverlayHandsFree = view.findViewById(R.id.btnOverlayHandsFree)
        // 0.7.1: 음성 출력 ON/OFF 1탭 버튼
        btnOverlayVoiceOutput = view.findViewById(R.id.btnOverlayVoiceOutput)
        btnOverlayVoiceOutput?.setOnClickListener { toggleVoiceOutputFromOverlay() }

        val bubble = bubbleView
        if (bubble != null) {
            // 버블은 끌면 이동, 한 번 누르면 패널 펼치기, 두 번 톡톡하면(핸즈프리 중) 미디어를 멈추고 바로 듣기,
            // 길게 누르면 핸즈프리 긴급 정지
            attachDragHandler(
                bubble,
                onTap = { expandPanel() },
                onLongPress = { onBubbleLongPress() },
                onDoubleTap = { onBubbleDoubleTap() }
            )
        }
        val dragHandle = view.findViewById<TextView>(R.id.overlayDragHandle)
        attachDragHandler(dragHandle, null)

        // 4단계: 🎙️ 핸즈프리 시작 / 중지
        btnOverlayHandsFree?.setOnClickListener {
            if (handsFreeManager != null) {
                stopHandsFree(getString(R.string.hf_stopped_by_button))
            } else {
                startHandsFree()
            }
        }

        view.findViewById<Button>(R.id.btnOverlayCollapse).setOnClickListener {
            collapsePanel()
        }

        view.findViewById<Button>(R.id.btnOverlayScrollDown).setOnClickListener {
            val ok = ActionExecutor(this).scrollDown()
            setPanelStatus(getString(if (ok) R.string.overlay_scroll_down_done else R.string.overlay_action_failed))
        }

        view.findViewById<Button>(R.id.btnOverlayScrollUp).setOnClickListener {
            val ok = ActionExecutor(this).scrollUp()
            setPanelStatus(getString(if (ok) R.string.overlay_scroll_up_done else R.string.overlay_action_failed))
        }

        view.findViewById<Button>(R.id.btnOverlayScan).setOnClickListener {
            setPanelStatus(getString(R.string.overlay_scanning))
            val summary = VoicePilotAccessibilityService.dumpCurrentUi(this)
            VoicePilotLog.add(getString(R.string.log_ui_scan_tag, summary))
            val preview = summary.lineSequence().take(4).joinToString("\n")
            scanPreview = preview.ifEmpty { getString(R.string.toast_ui_scan_none) }
            setPanelStatus(scanPreview ?: getString(R.string.overlay_ready))
        }

        // 3단계: 🎤 Ask AI — 누르면 녹음 시작, 다시 누르면 전송
        btnOverlayAskAi?.setOnClickListener {
            onAskAiClicked()
        }

        btnClapToggle?.setOnClickListener {
            val newValue = !AudioTriggerEngine.isClapScrollEnabled(this)
            AudioTriggerEngine.setClapScrollEnabled(this, newValue)
            applyClapEnabled(newValue)
            if (newValue) {
                startAudioIfPossible()
            }
            VoicePilotLog.add(getString(if (newValue) R.string.log_clap_scroll_on else R.string.log_clap_scroll_off))
        }

        view.findViewById<Button>(R.id.btnOverlayStop).setOnClickListener {
            VoicePilotLog.add(getString(R.string.log_floating_stop_pressed))
            // 핸즈프리 중이면 먼저 즉시 멈춥니다.
            if (handsFreeManager != null) {
                stopHandsFree(getString(R.string.hf_stopped_emergency))
            }
            stopService(Intent(this, ScreenCaptureService::class.java))
            stopSelf()
        }

        try {
            windowManager.addView(view, layoutParams)
            isRunning = true
            // 0.5.6: 화면 맨 위 카메라 펀치홀 다이나믹 아일랜드 응답 알약 컨트롤러
            if (islandReply == null) islandReply = IslandReplyOverlay(this, windowManager)
            VoicePilotLog.add(getString(R.string.log_floating_overlay_shown))
            mainHandler.removeCallbacks(badgeLevelTicker)
            mainHandler.post(badgeLevelTicker)
        } catch (e: Exception) {
            VoicePilotLog.add(getString(R.string.log_floating_overlay_add_failed, e.message ?: e.javaClass.simpleName))
            overlayView = null
            bubbleView = null
            panelView = null
            bubbleDot = null
            panelDot = null
            equalizerBadge = null
            overlayStatus = null
            btnClapToggle = null
            btnOverlayAskAi = null
            tvOverlayAiAnswer = null
            btnOverlayHandsFree = null
            btnOverlayVoiceOutput = null
            isRunning = false
            stopSelf()
            return
        }

        applyClapEnabled(AudioTriggerEngine.isClapScrollEnabled(this))
        updateAiUi()
        updateHandsFreeUi()
        refreshOverlayVoiceOutputUi()
        refreshIdleStatus()
        view.post { clampAndUpdate() }
    }

    // ------------------------------------------------------------------ 4단계: 핸즈프리

    /** 패널의 핸즈프리 버튼 / 메인 화면의 '핸즈프리 바로 시작' 에서 부릅니다. */
    private fun startHandsFree() {
        if (destroyed) return
        if (handsFreeManager?.isRunning == true) return
        if (!AiRouter.hasAnyKey(this)) {
            VoicePilotLog.add(getString(R.string.log_gemini_no_key))
            setPanelStatus(getString(R.string.overlay_ai_no_key))
            showAiAnswer(getString(R.string.overlay_ai_no_key))
            return
        }
        if (!hasMicPermission()) {
            VoicePilotLog.add(getString(R.string.log_audio_no_permission))
            setPanelStatus(getString(R.string.overlay_ai_mic_needed))
            return
        }
        if (aiState != AI_IDLE) {
            setPanelStatus(getString(R.string.hf_status_busy_ask_ai))
            return
        }

        // 핸즈프리 엔진이 마이크를 쓰므로 박수 감지 엔진은 잠시 멈춥니다.
        pauseAudioForHandsFree()

        val manager = HandsFreeSessionManager(this, handsFreeListener)
        handsFreeManager = manager
        handsFreeEngine = HandsFreeSessionManager.Engine.NONE
        handsFreeState = HandsFreeSessionManager.State.CONNECTING
        updateHandsFreeUi()
        startHandsFreeBlink()
        updateStatusDots(AudioTriggerEngine.soundActive, false)

        val ok = try {
            manager.start()
        } catch (e: Exception) {
            VoicePilotLog.add(getString(R.string.log_hf_start_failed_fmt, e.message ?: e.javaClass.simpleName))
            false
        }
        if (!ok) {
            handsFreeManager = null
            handsFreeEngine = HandsFreeSessionManager.Engine.NONE
            handsFreeState = HandsFreeSessionManager.State.IDLE
            stopHandsFreeBlink()
            updateHandsFreeUi()
            updateStatusDots(AudioTriggerEngine.soundActive, false)
            resumeAudioAfterHandsFree()
        }
    }

    /** 패널의 핸즈프리 중지 버튼 / 버블 길게 누르기 / 정지 버튼 / 메인 화면에서 부릅니다. */
    private fun stopHandsFree(reason: String) {
        val manager = handsFreeManager ?: return
        try {
            manager.stop(reason.ifEmpty { getString(R.string.hf_stopped_by_button) })
        } catch (e: Exception) {
            handsFreeManager = null
            handsFreeEngine = HandsFreeSessionManager.Engine.NONE
            handsFreeState = HandsFreeSessionManager.State.IDLE
            stopHandsFreeBlink()
            updateHandsFreeUi()
            resumeAudioAfterHandsFree()
        }
    }

    /** 접힌 VP 버블을 길게 누르면 핸즈프리를 즉시 긴급 정지합니다. */
    private fun onBubbleLongPress() {
        if (handsFreeManager != null) {
            VoicePilotLog.add(getString(R.string.log_hf_emergency_stop))
            stopHandsFree(getString(R.string.hf_stopped_emergency))
        }
    }

    /** 4.2: 접힌 VP 버블을 두 번 톡톡(더블탭) — 핸즈프리 중이면 미디어를 멈추고 바로 1회 듣기 */
    private fun onBubbleDoubleTap() {
        if (handsFreeManager != null) {
            onBubbleForceListen()
        } else {
            // 핸즈프리 중이 아니면 더블탭도 패널 열기로 동작합니다.
            expandPanel()
        }
    }

    /** 4.2: 유튜브 볼륨이 커서 자동 감지가 어려울 때 더블탭으로 바로 듣습니다. */
    private fun onBubbleForceListen() {
        val manager = handsFreeManager ?: return
        val ok = try {
            manager.triggerListenNow()
        } catch (e: Exception) {
            false
        }
        if (ok) {
            try {
                bubbleView?.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
            } catch (e: Exception) {
                // 진동 피드백을 못 줘도 계속합니다.
            }
        } else {
            VoicePilotLog.add(getString(R.string.log_hf_force_listen_unavailable))
            setPanelStatus(getString(R.string.hf_force_listen_unavailable))
        }
    }

    private fun pauseAudioForHandsFree() {
        val engine = audioEngine
        if (engine != null && engine.isRunning) {
            audioEnginePausedForHandsFree = true
            try {
                engine.stop()
            } catch (e: Exception) {
                // 이미 멈춘 경우는 무시합니다.
            }
        }
    }

    private fun resumeAudioAfterHandsFree() {
        if (!audioEnginePausedForHandsFree) return
        audioEnginePausedForHandsFree = false
        startAudioIfPossible()
        VoicePilotLog.add(getString(R.string.log_audio_resumed_after_handsfree))
    }

    private fun startHandsFreeBlink() {
        mainHandler.removeCallbacks(handsFreeBlinkRunnable)
        handsFreeBlinkOn = true
        mainHandler.post(handsFreeBlinkRunnable)
    }

    private fun stopHandsFreeBlink() {
        mainHandler.removeCallbacks(handsFreeBlinkRunnable)
        handsFreeBlinkOn = false
        bubbleView?.alpha = 1f
        bubbleDot?.alpha = 1f
        panelDot?.alpha = 1f
        equalizerBadge?.dotAlpha = 1f
    }

    private fun updateHandsFreeUi() {
        val active = handsFreeManager != null
        val button = btnOverlayHandsFree
        if (button != null) {
            button.text = getString(if (active) R.string.overlay_handsfree_stop else R.string.overlay_handsfree_start)
            button.backgroundTintList = ColorStateList.valueOf(getColor(if (active) R.color.bad else R.color.handsfree_teal))
        }
        val bubble = bubbleView
        if (bubble != null) {
            // 0.5.4: 미색 스쿼클 배경은 그대로 두고, 상태는 이퀄라이저와 상태 점으로 보여 줍니다.
            bubble.backgroundTintList = null
            bubble.alpha = 1f
        }
        equalizerBadge?.lively = active
        updateAiUi()
    }

    // ------------------------------------------------------------------ 3단계: Ask AI

    private fun onAskAiClicked() {
        if (destroyed) return
        if (handsFreeManager != null) {
            setPanelStatus(getString(R.string.hf_status_busy_handsfree))
            return
        }
        when (aiState) {
            AI_RECORDING -> finishRecordingAndSend()
            AI_THINKING -> setPanelStatus(getString(R.string.overlay_thinking_status))
            else -> beginAiRecording()
        }
    }

    /** 🎤 Ask AI 첫 번째 누름: 녹음 시작 (마이크 감지 엔진은 잠시 멈춤) */
    private fun beginAiRecording() {
        if (!AiRouter.hasAnyKey(this)) {
            VoicePilotLog.add(getString(R.string.log_gemini_no_key))
            setPanelStatus(getString(R.string.overlay_ai_no_key))
            return
        }
        if (!hasMicPermission()) {
            VoicePilotLog.add(getString(R.string.log_audio_no_permission))
            setPanelStatus(getString(R.string.overlay_ai_mic_needed))
            return
        }

        // 박수 스크롤 엔진이 켜져 있었다면 녹음 중 충돌하지 않도록 잠시 멈춥니다.
        val engine = audioEngine
        if (engine != null && engine.isRunning) {
            clapEnginePausedForAi = true
            try {
                engine.stop()
            } catch (e: Exception) {
                // 이미 멈춘 경우는 무시합니다.
            }
        }

        if (!queryRecorder.start()) {
            resumeAudioAfterAi()
            return
        }
        aiState = AI_RECORDING
        VoicePilotLog.add(getString(R.string.log_voice_query_started))
        setPanelStatus(getString(R.string.overlay_recording_status))
        updateAiUi()
    }

    /** 🎤 Ask AI 두 번째 누름: 녹음을 끝내고 Gemini 로 전송 */
    private fun finishRecordingAndSend() {
        val wav = queryRecorder.stop()
        if (wav == null) {
            aiState = AI_IDLE
            updateAiUi()
            setPanelStatus(getString(R.string.overlay_recording_too_short))
            VoicePilotLog.add(getString(R.string.log_voice_query_too_short))
            resumeAudioAfterAi()
            return
        }
        VoicePilotLog.add(getString(R.string.log_voice_query_stopped_fmt, wav.size / 1024))
        sendVoiceQuery(wav)
    }

    /** 8초 자동 종료 직후: 녹음 상태 표시를 잠깐 바꿔 줍니다. */
    private fun notifyRecordingAutoStopped() {
        setPanelStatus(getString(R.string.overlay_recording_stopped_auto))
    }

    private fun sendVoiceQuery(wav: ByteArray) {
        aiState = AI_THINKING
        updateAiUi()
        setPanelStatus(getString(R.string.overlay_thinking_status))

        if (!AiRouter.hasAnyKey(this)) {
            aiState = AI_IDLE
            updateAiUi()
            setPanelStatus(getString(R.string.overlay_ai_no_key))
            VoicePilotLog.add(getString(R.string.log_gemini_no_key))
            resumeAudioAfterAi()
            return
        }
        val uiTree = VoicePilotAccessibilityService.dumpCurrentUi(this)
        val captureActive = ScreenCaptureService.isSessionActive()
        VoicePilotLog.add(
            getString(
                R.string.log_ai_request_fmt,
                getString(R.string.common_on),
                getString(if (captureActive) R.string.common_on else R.string.common_off),
                uiTree.length
            )
        )

        val thread = Thread({
            val shot = if (captureActive) ScreenCaptureService.captureJpeg() else null
            if (captureActive && shot == null) {
                VoicePilotLog.add(getString(R.string.log_capture_frame_missing))
            }
            if (shot != null) {
                VoicePilotLog.add(getString(R.string.log_gemini_screenshot_fmt, shot.size / 1024))
            }
            val size = try {
                ActionExecutor(this).screenSize()
            } catch (e: Exception) {
                null
            }
            // 0.5.4: 선택한 제공자 모드(번갈아 쓰기·폴백·전용)에 따라 Gemini 또는 Groq 로 보냅니다.
            AiRouter.ask(
                this,
                GeminiClient.Query(
                    audioWav = wav,
                    screenshotJpeg = shot,
                    uiTree = uiTree,
                    screenWidth = size?.x ?: 0,
                    screenHeight = size?.y ?: 0
                )
            ) { reply ->
                if (!destroyed) handleVoiceAiReply(reply)
            }
        }, "VoicePilotAskAi")
        thread.isDaemon = true
        thread.start()
    }

    private fun handleVoiceAiReply(reply: GeminiClient.Reply) {
        aiState = AI_IDLE
        updateAiUi()
        resumeAudioAfterAi()

        if (!reply.ok) {
            val err = reply.error ?: "unknown"
            VoicePilotLog.add(getString(R.string.log_gemini_error_fmt, err))
            setPanelStatus(getString(R.string.overlay_ai_error_fmt, err))
            return
        }

        val speech = reply.speech.trim()
        val heard = reply.heard.trim()
        if (heard.isNotEmpty()) {
            VoicePilotLog.add(getString(R.string.log_hf_heard_fmt, heard))
        }
        val langLabel = reply.lang.ifEmpty { "?" }
        VoicePilotLog.add(getString(R.string.log_gemini_reply_fmt, langLabel, speech))

        if (speech.isNotEmpty()) {
            showAiAnswer(GeminiClient.formatWithHeard(heard, speech, reply.provider))
            // 0.5.6: 음성으로 대답하기가 켜져 있을 때만 TTS 로 읽습니다. (기본 꺼짐)
            if (GeminiPrefs.isVoiceReplyEnabled(this)) {
                TtsSpeaker.speak(speech, reply.lang)
            }
        } else {
            showAiAnswer(GeminiClient.formatWithHeard(heard, getString(R.string.overlay_ai_empty_reply), reply.provider))
        }

        val actions = reply.actionsJson
        if (actions.isNotEmpty()) {
            // 5.0: 응답의 actions 배열(최대 5개)을 백그라운드 스레드에서 순서대로 실행합니다.
            val executor = ActionExecutor(this)
            val execThread = Thread({
                for (actionJson in actions.take(5)) {
                    if (destroyed) break
                    val ok = try {
                        executor.executeAction(actionJson)
                    } catch (e: Exception) {
                        false
                    }
                    VoicePilotLog.add(getString(R.string.log_gemini_action_fmt, actionJson, ok.toString()))
                    val message = if (ok) {
                        getString(R.string.overlay_ai_action_ok_fmt, actionLabel(actionJson))
                    } else {
                        getString(R.string.overlay_ai_action_fail_fmt, actionLabel(actionJson))
                    }
                    mainHandler.post {
                        if (destroyed) return@post
                        setPanelStatus(message)
                        if (speech.isNotEmpty()) {
                            showAiAnswer(GeminiClient.formatWithHeard(heard, speech + "\n" + message, reply.provider))
                        } else if (heard.isNotEmpty()) {
                            showAiAnswer(GeminiClient.formatWithHeard(heard, message, reply.provider))
                        } else {
                            showAiAnswer(GeminiClient.formatWithHeard("", message, reply.provider))
                        }
                    }
                }
            }, "VoicePilotAskAiActions")
            execThread.isDaemon = true
            execThread.start()
        } else if (speech.isNotEmpty()) {
            setPanelStatus(idleStatusText())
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

    private fun showAiAnswer(text: String) {
        lastAiAnswer = text
        val answerView = tvOverlayAiAnswer
        if (answerView != null) {
            answerView.text = text
            answerView.visibility = View.VISIBLE
        }
        // 5.0: 패널이 접혀 VP 버블만 보이는 상태에서도 글자로 보이도록 응답 알약을 띄웁니다.
        // 0.5.6: 버블 옆 풍선말 대신 화면 맨 위 카메라 펀치홀 아래 다이나믹 아일랜드 알약으로 보여 줍니다.
        if (!expanded) {
            showSpeechBubble(text)
        } else {
            hideSpeechBubble(animate = false)
        }
        overlayView?.post { clampAndUpdate() }
    }

    /**
     * 0.5.6: 화면 맨 위 가운데 전면 카메라 구멍에 최대한 붙는 다이나믹 아일랜드 알약을 띄웁니다.
     * 0.6.1: 카메라 구멍 바로 아래에 붙는 초슬림 순수 블랙(#000000) 알약으로 다듬었습니다.
     * 몸통 글은 흰색 12sp 로 최대 3줄, 맨 앞의 [Gemini]/[Groq] 태그는 작은 한 글자(G/Q) 표시로 옮깁니다.
     * 약 8초(긴 글은 최대 12초) 뒤 카메라 구멍 쪽으로 빨려 들어가듯 사라지고, 알약을 탭하면 바로 닫힙니다.
     */
    private fun showSpeechBubble(text: String) {
        if (destroyed) return
        val overlay = islandReply ?: return
        val providerRegex = Regex("\\[(Gemini|Groq)]")
        val provider = providerRegex.find(text)?.groupValues?.getOrNull(1)
        val body = text.replace(Regex("\\[(Gemini|Groq)]\\s*"), "").trim().ifEmpty { text.trim() }
        overlay.show(body, provider, replyStatusColor(text))
    }

    /** 응답 알약의 앞쪽 상태 점 색: 듣기·대기=초록, 처리·응답=파랑, 경고=주황, 정지=빨강 */
    private fun replyStatusColor(text: String): Int {
        val lower = text.lowercase()
        // 0.7.2: 호출어 무장 창("🟢 듣는 중 — 말씀하세요 (8초)")은 처리 중이어도 초록(듣는 중)으로 보여 줍니다.
        if (text.contains("🟢")) return IslandReplyOverlay.COLOR_LISTENING
        val warnText = text.contains("⚠") || text.startsWith("❌") ||
            lower.contains("error") || text.contains("오류") || text.contains("エラー") ||
            text.contains("실패") || text.contains("失敗") || text.contains("없")
        if (warnText) return IslandReplyOverlay.COLOR_WARNING
        if (handsFreeManager != null) {
            return when (handsFreeState) {
                HandsFreeSessionManager.State.LISTENING,
                HandsFreeSessionManager.State.WAITING -> IslandReplyOverlay.COLOR_LISTENING
                HandsFreeSessionManager.State.PAUSED_SENSITIVE -> IslandReplyOverlay.COLOR_WARNING
                HandsFreeSessionManager.State.THINKING,
                HandsFreeSessionManager.State.SPEAKING -> IslandReplyOverlay.COLOR_PROCESSING
                HandsFreeSessionManager.State.IDLE -> IslandReplyOverlay.COLOR_STOPPED
                else -> IslandReplyOverlay.COLOR_PROCESSING
            }
        }
        return when (aiState) {
            AI_RECORDING -> IslandReplyOverlay.COLOR_LISTENING
            AI_THINKING -> IslandReplyOverlay.COLOR_PROCESSING
            else -> IslandReplyOverlay.COLOR_PROCESSING
        }
    }

    /** 응답 알약을 닫습니다. animate=true 면 카메라 구멍 속으로 빨려 들어가고, false 면 바로 없앱니다. */
    private fun hideSpeechBubble(animate: Boolean) {
        val overlay = islandReply ?: return
        if (animate) overlay.hide(immediate = false) else overlay.hideImmediately()
    }

    /** 녹음·생각 중에는 박수 감지 엔진을 잠시 멈췄으니, 끝나면 원래대로 다시 켭니다. */
    private fun resumeAudioAfterAi() {
        if (!clapEnginePausedForAi) return
        clapEnginePausedForAi = false
        startAudioIfPossible()
        VoicePilotLog.add(getString(R.string.log_audio_resumed_after_voice))
    }

    private fun updateAiUi() {
        val button = btnOverlayAskAi ?: return
        button.text = getString(
            when (aiState) {
                AI_RECORDING -> R.string.overlay_ask_ai_recording
                AI_THINKING -> R.string.overlay_ask_ai_thinking
                else -> R.string.overlay_ask_ai_idle
            }
        )
        button.isEnabled = aiState != AI_THINKING && handsFreeManager == null
        updateStatusDots(AudioTriggerEngine.soundActive, false)
    }

    // ------------------------------------------------------------------ 터치·창 관리

    /**
     * 버블(또는 패널 제목)을 끌면 이동하고, onTap 이 있으면 짧게 눌렀을 때,
     * onLongPress 가 있으면 길게 눌렀을 때 실행합니다. (4단계: 길게 누르면 핸즈프리 긴급 정지)
     */
    private fun attachDragHandler(
        target: View,
        onTap: (() -> Unit)?,
        onLongPress: (() -> Unit)? = null,
        onDoubleTap: (() -> Unit)? = null
    ) {
        val touchSlop = ViewConfiguration.get(this).scaledTouchSlop
        val longPressTimeout = ViewConfiguration.getLongPressTimeout().toLong()
        val doubleTapTimeout = ViewConfiguration.getDoubleTapTimeout().toLong()
        target.setOnTouchListener(object : View.OnTouchListener {
            private var startX = 0
            private var startY = 0
            private var downRawX = 0f
            private var downRawY = 0f
            private var dragging = false
            private var longPressFired = false
            private var lastTapUpTime = 0L
            private var singleTapRunnable: Runnable? = null
            private val longPressRunnable = Runnable {
                if (!dragging && onLongPress != null) {
                    longPressFired = true
                    try {
                        target.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                    } catch (e: Exception) {
                        // 진동 피드백을 못 줘도 계속합니다.
                    }
                    onLongPress.invoke()
                }
            }

            fun cancelSingleTap() {
                singleTapRunnable?.let { mainHandler.removeCallbacks(it) }
                singleTapRunnable = null
            }

            override fun onTouch(v: View, event: MotionEvent): Boolean {
                when (event.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        startX = layoutParams.x
                        startY = layoutParams.y
                        downRawX = event.rawX
                        downRawY = event.rawY
                        dragging = false
                        longPressFired = false
                        if (onLongPress != null) {
                            mainHandler.postDelayed(longPressRunnable, longPressTimeout)
                        }
                        return true
                    }
                    MotionEvent.ACTION_MOVE -> {
                        val dx = event.rawX - downRawX
                        val dy = event.rawY - downRawY
                        if (!dragging && (abs(dx) > touchSlop || abs(dy) > touchSlop)) {
                            dragging = true
                            mainHandler.removeCallbacks(longPressRunnable)
                        }
                        if (dragging) {
                            layoutParams.x = startX + dx.toInt()
                            layoutParams.y = startY + dy.toInt()
                            clampAndUpdate()
                        }
                        return true
                    }
                    MotionEvent.ACTION_UP -> {
                        mainHandler.removeCallbacks(longPressRunnable)
                        if (!dragging && !longPressFired) {
                            if (onDoubleTap != null) {
                                // 4.2: 더블탭을 확인하기 위해 더블탭 시간(약 300ms)만큼 단일 탭을 기다립니다.
                                val now = SystemClock.uptimeMillis()
                                if (lastTapUpTime > 0L && now - lastTapUpTime <= doubleTapTimeout) {
                                    lastTapUpTime = 0L
                                    cancelSingleTap()
                                    onDoubleTap.invoke()
                                } else {
                                    lastTapUpTime = now
                                    cancelSingleTap()
                                    val runnable = Runnable {
                                        singleTapRunnable = null
                                        if (lastTapUpTime > 0L) {
                                            lastTapUpTime = 0L
                                            onTap?.invoke()
                                        }
                                    }
                                    singleTapRunnable = runnable
                                    mainHandler.postDelayed(runnable, doubleTapTimeout + 16L)
                                }
                            } else {
                                onTap?.invoke()
                            }
                        }
                        return true
                    }
                    MotionEvent.ACTION_CANCEL -> {
                        mainHandler.removeCallbacks(longPressRunnable)
                        return true
                    }
                }
                return false
            }
        })
    }

    /** 창이 화면 밖으로 나가지 않도록 위치를 가두고 다시 그립니다. */
    private fun clampAndUpdate() {
        val view = overlayView ?: return
        val screen = screenSize()
        val width = view.width
        val height = view.height
        val maxX = (screen.x - width).coerceAtLeast(0)
        val maxY = (screen.y - height).coerceAtLeast(0)
        layoutParams.x = layoutParams.x.coerceIn(0, maxX)
        layoutParams.y = layoutParams.y.coerceIn(0, maxY)
        try {
            windowManager.updateViewLayout(view, layoutParams)
        } catch (e: Exception) {
            // 창이 이미 사라진 순간이면 무시합니다.
        }
    }

    private fun screenSize(): Point {
        val wm = getSystemService(WindowManager::class.java)
        val bounds = wm?.currentWindowMetrics?.bounds
        if (bounds != null && bounds.width() > 0 && bounds.height() > 0) {
            return Point(bounds.width(), bounds.height())
        }
        val dm = resources.displayMetrics
        return Point(dm.widthPixels, dm.heightPixels)
    }

    private fun expandPanel() {
        val bubble = bubbleView ?: return
        val panel = panelView ?: return
        hideSpeechBubble(animate = false)
        bubble.visibility = View.GONE
        panel.visibility = View.VISIBLE
        expanded = true
        updateClapToggleUi()
        updateAiUi()
        refreshOverlayVoiceOutputUi()
        overlayStatus?.text = scanPreview ?: idleStatusText()
        overlayView?.post { clampAndUpdate() }
    }

    // ------------------------------------------------------------------ 0.7.1: 음성 출력 ON/OFF (플로팅 패널)

    /** 플로팅 패널의 음성 출력 버튼 — 메인 화면 맨 위 버튼·설정 스위치와 같은 설정을 바로 뒤집습니다. */
    private fun toggleVoiceOutputFromOverlay() {
        val newValue = !GeminiPrefs.isVoiceReplyEnabled(this)
        // TtsSpeaker.setVoiceOutputEnabled 가 설정 저장 + 끌 때 즉시 TtsSpeaker.stop() 까지 처리합니다.
        TtsSpeaker.setVoiceOutputEnabled(this, newValue)
        VoicePilotLog.add(getString(if (newValue) R.string.log_voice_output_on else R.string.log_voice_output_off))
        refreshOverlayVoiceOutputUi()
        val label = getString(if (newValue) R.string.voice_output_short_on else R.string.voice_output_short_off)
        setPanelStatus(label)
        mainHandler.post { if (!destroyed) clampAndUpdate() }
    }

    /** 0.7.1: 플로팅 패널 버튼의 글자·색을 지금 설정에 맞춥니다. */
    private fun refreshOverlayVoiceOutputUi() {
        val button = btnOverlayVoiceOutput ?: return
        val on = GeminiPrefs.isVoiceReplyEnabled(this)
        button.text = getString(if (on) R.string.voice_output_short_on else R.string.voice_output_short_off)
        button.backgroundTintList = ColorStateList.valueOf(getColor(if (on) R.color.ok else R.color.voice_off))
        button.setTextColor(getColor(R.color.card))
    }

    private fun collapsePanel() {
        val bubble = bubbleView ?: return
        val panel = panelView ?: return
        hideSpeechBubble(animate = false)
        panel.visibility = View.GONE
        bubble.visibility = View.VISIBLE
        expanded = false
        overlayView?.post { clampAndUpdate() }
    }

    private fun hasMicPermission(): Boolean =
        checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    private fun startAudioIfPossible() {
        // 핸즈프리 엔진이 마이크를 쓰는 동안에는 박수 감지 엔진을 켜지 않습니다.
        if (handsFreeManager != null) return
        val current = audioEngine
        if (current != null && current.isRunning) {
            current.clapEnabled = AudioTriggerEngine.isClapScrollEnabled(this)
            return
        }
        val engine = AudioTriggerEngine(this, audioListener)
        engine.clapEnabled = AudioTriggerEngine.isClapScrollEnabled(this)
        val ok = engine.start()
        if (ok) {
            audioEngine = engine
            VoicePilotLog.add(
                getString(
                    R.string.log_audio_started_fmt,
                    getString(if (engine.clapEnabled) R.string.common_on else R.string.common_off)
                )
            )
            updateNotification()
        }
    }

    private fun applyClapEnabled(enabled: Boolean) {
        audioEngine?.clapEnabled = enabled
        updateClapToggleUi()
    }

    private fun updateClapToggleUi() {
        val enabled = AudioTriggerEngine.isClapScrollEnabled(this)
        btnClapToggle?.text = getString(if (enabled) R.string.overlay_clap_on else R.string.overlay_clap_off)
    }

    private fun idleStatusText(): String = when {
        AudioTriggerEngine.engineRunning -> getString(R.string.overlay_status_listening)
        hasMicPermission() -> getString(R.string.overlay_ready)
        else -> getString(R.string.overlay_status_no_mic)
    }

    private fun refreshIdleStatus() {
        setPanelStatus(scanPreview ?: idleStatusText())
    }

    private fun setPanelStatus(text: String) {
        overlayStatus?.text = text
    }

    private fun updateStatusDots(soundActive: Boolean, clapFlash: Boolean) {
        // 0.5.4 상태 점 색:
        //  초록(#00C853) = 음성 인식·듣는 중 / 파랑(#2979FF) = 처리·생각·말하는 중·동작 실행
        //  빨강(#EF4444) = 정지·꺼짐 / 주황(#F59E0B) = 오류·주의·일시정지·VAD 대기(폴백)
        // 0.7.2: 호출어 무장 창(8초)이 열려 있으면 VAD 대기(주황)여도 듣는 중(초록)으로 빛납니다.
        val wakeArmedNow = handsFreeManager != null && WakeWordArm.isArmed(SystemClock.uptimeMillis())
        val colorRes = when {
            handsFreeManager != null -> if (wakeArmedNow &&
                (handsFreeState == HandsFreeSessionManager.State.WAITING ||
                    handsFreeState == HandsFreeSessionManager.State.LISTENING)
            ) {
                R.color.dot_listening
            } else when (handsFreeState) {
                HandsFreeSessionManager.State.LISTENING -> R.color.dot_handsfree_live
                HandsFreeSessionManager.State.THINKING,
                HandsFreeSessionManager.State.SPEAKING -> R.color.dot_thinking
                HandsFreeSessionManager.State.PAUSED_SENSITIVE -> R.color.dot_sensitive
                HandsFreeSessionManager.State.WAITING -> R.color.dot_handsfree_vad
                HandsFreeSessionManager.State.IDLE -> R.color.dot_idle
                else -> if (handsFreeEngine == HandsFreeSessionManager.Engine.VAD) {
                    R.color.dot_handsfree_vad
                } else {
                    R.color.dot_handsfree_live
                }
            }
            aiState == AI_RECORDING -> R.color.dot_recording
            aiState == AI_THINKING -> R.color.dot_thinking
            clapFlash -> R.color.dot_clap
            AudioTriggerEngine.engineRunning -> if (soundActive) R.color.dot_sound else R.color.dot_listening
            else -> R.color.dot_idle
        }
        val tint = ColorStateList.valueOf(getColor(colorRes))
        bubbleDot?.backgroundTintList = tint
        panelDot?.backgroundTintList = tint
        equalizerBadge?.let { badge ->
            badge.statusColor = getColor(colorRes)
            val hf = handsFreeManager != null
            val hfListening = hf && (
                handsFreeState == HandsFreeSessionManager.State.LISTENING ||
                    handsFreeState == HandsFreeSessionManager.State.WAITING ||
                    wakeArmedNow
                )
            val hfThinking = hf && (
                handsFreeState == HandsFreeSessionManager.State.THINKING ||
                    handsFreeState == HandsFreeSessionManager.State.SPEAKING
                )
            // 0.5.6: 듣기·VAD 대기 중에는 숨쉬는 리플, 생각·동작·말하기 중에는 흐르는 세로 물결,
            //        꺼짐(IDLE)일 때는 잔잔한 기본 물결로 움직입니다.
            badge.lively = hfListening || hfThinking || aiState != AI_IDLE ||
                AudioTriggerEngine.engineRunning || clapFlash
            badge.speaking = hf && handsFreeState == HandsFreeSessionManager.State.SPEAKING
            badge.mode = when {
                hfThinking -> EqualizerBadgeView.MODE_THINKING
                hfListening -> EqualizerBadgeView.MODE_LISTENING
                aiState == AI_RECORDING -> EqualizerBadgeView.MODE_LISTENING
                aiState == AI_THINKING -> EqualizerBadgeView.MODE_THINKING
                clapFlash -> EqualizerBadgeView.MODE_LISTENING
                AudioTriggerEngine.engineRunning -> EqualizerBadgeView.MODE_LISTENING
                else -> EqualizerBadgeView.MODE_IDLE
            }
            if (!hf) badge.dotAlpha = 1f
        }
    }

    private fun flashClapIndicator() {
        clapFlashActive = true
        updateStatusDots(true, true)
        mainHandler.removeCallbacks(clapFlashEnd)
        mainHandler.postDelayed(clapFlashEnd, 400L)
    }

    override fun onDestroy() {
        destroyed = true
        // 0.5.7: 플로팅 서비스가 멈추면 순간이동 커서 창도 바로 내립니다.
        try {
            CursorOverlay.hide()
        } catch (e: Exception) {
            // 무시합니다.
        }
        mainHandler.removeCallbacks(badgeLevelTicker)
        mainHandler.removeCallbacksAndMessages(null)
        clapFlashActive = false

        // 4단계: 핸즈프리 세션이 남아 있으면 안전하게 멈춥니다.
        try {
            handsFreeManager?.stop(getString(R.string.hf_stopped_service))
        } catch (e: Exception) {
            // 무시합니다.
        }
        handsFreeManager = null
        handsFreeEngine = HandsFreeSessionManager.Engine.NONE
        handsFreeState = HandsFreeSessionManager.State.IDLE

        try {
            queryRecorder.cancel()
        } catch (e: Exception) {
            // 녹음 중이 아니면 무시합니다.
        }
        TtsSpeaker.stop()

        val engine = audioEngine
        audioEngine = null
        if (engine != null) {
            try {
                engine.stop()
            } catch (e: Exception) {
                // 이미 멈춘 경우는 무시합니다.
            }
        }

        val view = overlayView
        overlayView = null
        bubbleView = null
        panelView = null
        bubbleDot = null
        panelDot = null
        equalizerBadge = null
        overlayStatus = null
        btnClapToggle = null
        btnOverlayAskAi = null
        tvOverlayAiAnswer = null
        btnOverlayHandsFree = null
        btnOverlayVoiceOutput = null
        val reply = islandReply
        islandReply = null
        try {
            reply?.destroy()
        } catch (e: Exception) {
            // 이미 사라졌으면 무시합니다.
        }
        if (view != null) {
            try {
                windowManager.removeViewImmediate(view)
            } catch (e: Exception) {
                // 이미 화면에서 사라졌으면 무시합니다.
            }
        }
        isRunning = false
        try {
            stopForeground(STOP_FOREGROUND_REMOVE)
        } catch (e: Exception) {
            // 무시합니다.
        }
        VoicePilotLog.add(getString(R.string.log_floating_stopped))
        super.onDestroy()
    }

    private fun createChannel() {
        val channel = NotificationChannel(
            CHANNEL_ID,
            getString(R.string.overlay_channel_name),
            NotificationManager.IMPORTANCE_LOW
        )
        channel.description = getString(R.string.overlay_channel_desc)
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(channel)
    }

    private fun buildNotification(): Notification {
        val openApp = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val textRes = when {
            handsFreeManager != null && handsFreeEngine == HandsFreeSessionManager.Engine.VAD ->
                R.string.overlay_notification_text_handsfree_vad
            handsFreeManager != null ->
                R.string.overlay_notification_text_handsfree_live
            AudioTriggerEngine.engineRunning ->
                R.string.overlay_notification_text_mic
            else ->
                R.string.overlay_notification_text
        }
        return Notification.Builder(this, CHANNEL_ID)
            .setContentTitle(getString(R.string.overlay_notification_title))
            .setContentText(getString(textRes))
            .setSmallIcon(R.drawable.ic_notification)
            .setOngoing(true)
            .setContentIntent(openApp)
            .build()
    }

    private fun updateNotification() {
        try {
            val manager = getSystemService(NotificationManager::class.java)
            manager.notify(NOTIFICATION_ID, buildNotification())
        } catch (e: Exception) {
            // 알림을 갱신하지 못해도 서비스 동작에는 영향이 없습니다.
        }
    }

    companion object {
        const val ACTION_STOP = "com.jihoon.voicepilot.action.STOP_OVERLAY"
        const val ACTION_SET_CLAP = "com.jihoon.voicepilot.action.SET_CLAP"
        const val EXTRA_CLAP_ENABLED = "clap_enabled"
        const val ACTION_START_HANDSFREE = "com.jihoon.voicepilot.action.START_HANDSFREE"
        const val ACTION_STOP_HANDSFREE = "com.jihoon.voicepilot.action.STOP_HANDSFREE"
        const val EXTRA_START_HANDSFREE = "start_handsfree"
        private const val CHANNEL_ID = "voicepilot_overlay"
        private const val NOTIFICATION_ID = 1001

        private const val AI_IDLE = 0
        private const val AI_RECORDING = 1
        private const val AI_THINKING = 2

        /** 플로팅 창이 화면에 떠 있는지 여부 (메인 화면 상태 표시에 사용) */
        @Volatile
        var isRunning: Boolean = false
            private set

        /** 4.1: 플로팅 패널 자막에 마지막으로 표시한 글 (메인 화면 답변란에도 함께 표시) */
        @Volatile
        var lastAiAnswer: String = ""
            private set
    }
}
