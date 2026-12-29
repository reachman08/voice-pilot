package com.jihoon.voicepilot

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.AutomaticGainControl
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Base64
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.math.max
import kotlin.math.sqrt

/**
 * VoicePilot 4단계 · 엔진 A: Gemini Multimodal Live API WebSocket 클라이언트.
 *
 * - 엔드포인트: `wss://generativelanguage.googleapis.com/ws/google.ai.generativelanguage.v1beta.GenerativeService.BidiGenerateContent?key=...`
 * - 연결되면 `setup` 메시지에 모델(기본 gemini-2.5-flash-native-audio-preview-09-2025), `responseModalities: ["AUDIO"]`,
 *   다국어 자동 인식 systemInstruction, `tools.functionDeclarations` (click / scroll_down / scroll_up / swipe / type /
 *   back / home / launch_app / stop_hands_free)를 보냅니다. (OkHttp WebSocket, pingInterval 10초)
 * - 실시간 입력:
 *     · 마이크 16kHz 16-bit PCM (VOICE_COMMUNICATION + AcousticEchoCanceler)을 100ms 단위 base64 로
 *       `realtimeInput.mediaChunks` (audio/pcm;rate=16000) 로 계속 보냅니다.
 *     · 화면 캡처 세션(ScreenCaptureService.captureJpeg)을 약 1초(1 FPS) 간격으로 image/jpeg 로 보냅니다.
 *     · 발화/액션 직후와 주기적으로 VoicePilotAccessibilityService.dumpCurrentUi() 요약을 realtimeInput.text 로 보냅니다.
 * - 실시간 출력 & Barge-in:
 *     · serverContent.modelTurn.parts[].inlineData (24kHz PCM)를 AudioTrack 으로 즉시 스트리밍 재생합니다.
 *     · 서버가 interrupted:true 를 보내거나, 로컬 VAD 가 모델 목소리 중 사용자 음성을 크게 감지하면
 *       AudioTrack pause()/flush() 로 즉시 끊습니다.
 *     · toolCall.functionCalls 수신 시 ActionExecutor.executeAction(...) 을 실행하고 toolResponse 를 돌려줍니다.
 * - 연결 실패/종료/설정 시간 초과는 [Listener.onFailure] 로 알리고, HandsFreeSessionManager 가 VAD 연속 모드로 전환합니다.
 */
class GeminiLiveClient(
    private val context: Context,
    apiKey: String,
    model: String,
    private val listener: Listener,
    private val isPausedForSensitive: () -> Boolean
) {

    interface Listener {
        /** setupComplete 를 받은 순간 (메인 스레드) */
        fun onSetupComplete()

        /** 모델이 말하기 시작/끝 (메인 스레드) */
        fun onSpeakingChanged(speaking: Boolean)

        /** 모델의 출력 자막(있으면) (메인 스레드) */
        fun onOutputText(text: String) {}

        /** 사용자 발화의 입력 받아쓰기(있으면) (메인 스레드) */
        fun onInputTranscription(text: String) {}

        /** 툴 실행 결과 (메인 스레드) */
        fun onToolExecuted(name: String, ok: Boolean) {}

        /** 0.5.1: "핸즈프리 종료/보이스파일럿 꺼/stop hands free/quit voicepilot/ハンズフリー終了" 처럼 핸즈프리 자체를 끌 때만 stop_hands_free 툴이 호출됨 (메인 스레드) */
        fun onStopRequested() {}

        /** 연결 실패/종료/오류 (세션당 한 번, 메인 스레드) */
        fun onFailure(reason: String)

        /** 로그용 안내 (메인 스레드) */
        fun onStatusMessage(message: String) {}
    }

    private val apiKey: String = apiKey.trim()
    private val model: String = model.trim().ifEmpty { GeminiPrefs.DEFAULT_LIVE_MODEL }
    private val mainHandler = Handler(Looper.getMainLooper())

    private val httpClient: OkHttpClient = OkHttpClient.Builder()
        .pingInterval(PING_INTERVAL_SECONDS, TimeUnit.SECONDS)
        .connectTimeout(CONNECT_TIMEOUT_SECONDS, TimeUnit.SECONDS)
        .build()

    @Volatile
    private var stopped = false

    @Volatile
    private var ready = false

    @Volatile
    private var failureReported = false

    private var webSocket: WebSocket? = null

    // ---- 마이크 입력 ----
    private var audioRecord: AudioRecord? = null
    private var echoCanceler: AcousticEchoCanceler? = null
    private var gainControl: AutomaticGainControl? = null
    private var micThread: Thread? = null

    // ---- 화면 입력 ----
    private var screenThread: Thread? = null
    private val screenCaptureLock = Any()

    // ---- 오디오 출력 ----
    private var audioTrack: AudioTrack? = null
    private var audioThread: Thread? = null
    private val audioQueue = LinkedBlockingQueue<ByteArray>()

    @Volatile
    private var speaking = false

    @Volatile
    private var suppressAudio = false

    @Volatile
    private var playbackGeneration = 0

    // 현재 턴의 모델 출력 자막을 모읍니다. (outputTranscription 또는 modelTurn text 중 하나만 사용)
    private val turnTranscript = StringBuilder()

    // 4.1: 현재 턴의 사용자 발화 받아쓰기를 모읍니다. (조각으로 오는 받아쓰기를 문장으로 합침)
    private val inputTurnTranscript = StringBuilder()

    val isConnected: Boolean
        get() = ready && !stopped

    // ------------------------------------------------------------------ 시작 / 정지

    fun start(): Boolean {
        if (stopped) return false
        if (apiKey.isEmpty()) {
            reportFailure("missing API key")
            return false
        }
        val encodedKey = try {
            URLEncoder.encode(apiKey, "UTF-8").replace("+", "%20")
        } catch (e: Exception) {
            apiKey
        }
        val url = "$LIVE_ENDPOINT?key=$encodedKey"

        startAudioPlayer()
        if (!startMicrophone()) {
            // 마이크를 열지 못해도 화면/오디오 연결은 유지하되, 실패를 알려 VAD 로 넘긴다.
            reportFailure("microphone unavailable")
            stop()
            return false
        }
        startScreenLoop()

        val request = Request.Builder().url(url).build()
        webSocket = httpClient.newWebSocket(request, socketListener)
        return true
    }

    fun stop() {
        if (stopped) return
        stopped = true
        ready = false
        try {
            webSocket?.close(1000, "stop")
        } catch (e: Exception) {
            // 이미 닫힌 경우는 무시합니다.
        }
        webSocket = null

        interruptPlayback(false)

        try {
            audioRecord?.stop()
        } catch (e: Exception) {
            // 무시합니다.
        }
        micThread?.interrupt()
        screenThread?.interrupt()
        audioThread?.interrupt()
        audioQueue.clear()
    }

    // ------------------------------------------------------------------ WebSocket 이벤트

    private val socketListener = object : WebSocketListener() {
        override fun onOpen(webSocket: WebSocket, response: Response) {
            if (stopped) return
            try {
                val ok = webSocket.send(buildSetupMessage())
                if (!ok) reportFailure("could not send setup message")
            } catch (e: Exception) {
                reportFailure(e.message ?: e.javaClass.simpleName)
            }
        }

        override fun onMessage(webSocket: WebSocket, text: String) {
            if (stopped) return
            try {
                handleServerMessage(JSONObject(text))
            } catch (e: Exception) {
                post { listener.onStatusMessage(context.getString(R.string.log_hf_live_parse_error_fmt, e.message ?: e.javaClass.simpleName)) }
            }
        }

        override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
            if (stopped) return
            onMessage(webSocket, bytes.utf8())
        }

        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
            try {
                webSocket.close(1000, null)
            } catch (e: Exception) {
                // 무시합니다.
            }
            reportFailure("closed ($code${if (reason.isNotBlank()) " $reason" else ""})")
        }

        override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
            reportFailure("closed ($code${if (reason.isNotBlank()) " $reason" else ""})")
        }

        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
            val detail = t.message ?: t.javaClass.simpleName
            val http = response?.let { " (HTTP ${it.code})" } ?: ""
            reportFailure(detail + http)
        }
    }

    private fun reportFailure(reason: String) {
        if (stopped || failureReported) return
        failureReported = true
        mainHandler.post {
            if (!stopped) {
                try {
                    listener.onFailure(reason)
                } catch (e: Exception) {
                    // 무시합니다.
                }
            }
        }
    }

    private fun post(action: () -> Unit) {
        mainHandler.post {
            if (stopped) return@post
            try {
                action()
            } catch (e: Exception) {
                // 콜백 도중 오류는 앱 동작에 영향을 주지 않습니다.
            }
        }
    }

    // ------------------------------------------------------------------ setup 메시지

    private fun buildSetupMessage(): String {
        val modelName = if (model.startsWith("models/")) model else "models/$model"
        val setup = JSONObject()
            .put("model", modelName)
            .put(
                "generationConfig",
                JSONObject()
                    .put("responseModalities", JSONArray().put("AUDIO"))
                    .put(
                        "speechConfig",
                        JSONObject().put(
                            "voiceConfig",
                            JSONObject().put(
                                "prebuiltVoiceConfig",
                                JSONObject().put("voiceName", VOICE_NAME)
                            )
                        )
                    )
            )
            .put(
                "systemInstruction",
                JSONObject().put("parts", JSONArray().put(JSONObject().put("text", buildSystemInstruction())))
            )
            .put(
                "tools",
                JSONArray().put(JSONObject().put("functionDeclarations", buildFunctionDeclarations()))
            )
            .put("inputAudioTranscription", JSONObject())
            .put("outputAudioTranscription", JSONObject())
        return JSONObject().put("setup", setup).toString()
    }

    /**
     * 4.2: 기본 Live 시스템 지시 끝에 원격 설정(config.json)의 extraPromptRules 와
     * 사용자가 고른 내 명령 언어 규칙을 덧붙입니다.
     * (3단계 REST GeminiClient 와 같은 원격·언어 규칙을 Live 모드에서도 따릅니다.)
     */
    private fun buildSystemInstruction(): String {
        val sb = StringBuilder(SYSTEM_INSTRUCTION)
        val extra = try {
            RemoteConfigManager.extraPromptRulesForPrompt(context).trim()
        } catch (e: Exception) {
            ""
        }
        if (extra.isNotEmpty()) sb.append("\n\n").append(extra)
        val langRule = try {
            GeminiPrefs.commandLanguageInstruction(context).trim()
        } catch (e: Exception) {
            ""
        }
        if (langRule.isNotEmpty()) sb.append("\n\n").append(langRule)
        // 4.3: 호출어 모드 ON 이면 '노아'가 들어간 말에만 반응하도록 지시를 덧붙입니다.
        val wakeRule = try {
            GeminiPrefs.wakeWordInstruction(context).trim()
        } catch (e: Exception) {
            ""
        }
        if (wakeRule.isNotEmpty()) sb.append("\n\n").append(wakeRule)
        // 0.6.5: 소음·유튜브 대화 차단 센서가 켜져 있으면 근접 발화만 반응하라는 지시를 덧붙입니다.
        val noiseRule = try {
            GeminiPrefs.noiseIsolationInstruction(context).trim()
        } catch (e: Exception) {
            ""
        }
        if (noiseRule.isNotEmpty()) sb.append("\n\n").append(noiseRule)
        // 5.0: 실제 폰 화면 크기를 알려 좌표·비율 계산 오차를 줄입니다.
        try {
            val size = ActionExecutor(context).screenSize()
            if (size.x > 0 && size.y > 0) {
                sb.append("\n\nPhone screen size in pixels: screen: {").append(size.x).append("}x{").append(size.y)
                sb.append("}. Use click_pct (0..1000 normalized) for positions estimated from the screenshot, or pixel ")
                sb.append("coordinates from the UI tree bounds. The screenshot image may be scaled down.")
            }
        } catch (e: Exception) {
            // 화면 크기를 읽지 못해도 Live 세션은 계속 진행합니다.
        }
        return sb.toString()
    }

    private fun buildFunctionDeclarations(): JSONArray {
        fun prop(type: String, description: String) =
            JSONObject().put("type", type).put("description", description)

        fun declaration(name: String, description: String, properties: JSONObject?, required: List<String>?) =
            JSONObject().apply {
                put("name", name)
                put("description", description)
                val params = JSONObject().put("type", "OBJECT")
                if (properties != null) params.put("properties", properties)
                if (!required.isNullOrEmpty()) params.put("required", JSONArray(required))
                put("parameters", params)
            }

        val declarations = JSONArray()
        declarations.put(
            declaration(
                "click",
                "Tap the screen once at pixel (x, y). Use the center coordinates of the UI element from the UI tree or the screenshot.",
                JSONObject()
                    .put("x", prop("NUMBER", "Pixel x coordinate on the current screen"))
                    .put("y", prop("NUMBER", "Pixel y coordinate on the current screen")),
                listOf("x", "y")
            )
        )
        // ---- 5.0: 이름 기반 클릭 · 비율 좌표 · 범용 제스처 · 설정 · URL
        declarations.put(
            declaration(
                "click_text",
                "Find the visible on-screen element whose text or content description equals or contains the label, " +
                    "and tap it. Use this FIRST whenever a button or link has a readable label (e.g. 전체화면, 일시정지, " +
                    "Pause, 구독, 좋아요, 로그인, 검색, 送信). Much more reliable than guessing coordinates.",
                JSONObject().put("text", prop("STRING", "Visible text or content description of the element")),
                listOf("text")
            )
        )
        declarations.put(
            declaration(
                "long_click_text",
                "Long-press the visible element whose text or content description equals or contains the label.",
                JSONObject().put("text", prop("STRING", "Visible text or content description of the element")),
                listOf("text")
            )
        )
        declarations.put(
            declaration(
                "click_pct",
                "Tap at a normalized position on the real phone screen: x_pct and y_pct are 0 to 1000 " +
                    "(0,0 = top-left, 500,500 = center, 1000,1000 = bottom-right). Resolution independent — use this for " +
                    "positions estimated from the screenshot.",
                JSONObject()
                    .put("x_pct", prop("NUMBER", "Horizontal position 0..1000"))
                    .put("y_pct", prop("NUMBER", "Vertical position 0..1000")),
                listOf("x_pct", "y_pct")
            )
        )
        declarations.put(
            declaration(
                "double_tap",
                "Double-tap at pixel (x, y) — two quick taps about 100 ms apart (e.g. YouTube skip 10 seconds).",
                JSONObject()
                    .put("x", prop("NUMBER", "Pixel x coordinate"))
                    .put("y", prop("NUMBER", "Pixel y coordinate")),
                listOf("x", "y")
            )
        )
        declarations.put(
            declaration(
                "double_tap_pct",
                "Double-tap at normalized (x_pct, y_pct) 0..1000 — two quick taps about 100 ms apart.",
                JSONObject()
                    .put("x_pct", prop("NUMBER", "Horizontal position 0..1000"))
                    .put("y_pct", prop("NUMBER", "Vertical position 0..1000")),
                listOf("x_pct", "y_pct")
            )
        )
        declarations.put(
            declaration(
                "long_click",
                "Press and hold at pixel (x, y) for 600 ms (context menu, select text, etc.).",
                JSONObject()
                    .put("x", prop("NUMBER", "Pixel x coordinate"))
                    .put("y", prop("NUMBER", "Pixel y coordinate")),
                listOf("x", "y")
            )
        )
        declarations.put(
            declaration(
                "long_click_pct",
                "Press and hold at normalized (x_pct, y_pct) 0..1000 for 600 ms.",
                JSONObject()
                    .put("x_pct", prop("NUMBER", "Horizontal position 0..1000"))
                    .put("y_pct", prop("NUMBER", "Vertical position 0..1000")),
                listOf("x_pct", "y_pct")
            )
        )
        declarations.put(
            declaration(
                "wait",
                "Pause for ms milliseconds (100 to 3000) between steps, for example while an animation or video controls appear.",
                JSONObject().put("ms", prop("NUMBER", "Wait time in milliseconds (100..3000)")),
                listOf("ms")
            )
        )
        declarations.put(
            declaration(
                "notifications",
                "Open the notification shade.",
                JSONObject(),
                null
            )
        )
        declarations.put(
            declaration(
                "quick_settings",
                "Open the quick settings panel (Wi-Fi, brightness toggles, etc.).",
                JSONObject(),
                null
            )
        )
        declarations.put(
            declaration(
                "recents",
                "Open the recent apps / app switcher screen.",
                JSONObject(),
                null
            )
        )
        declarations.put(
            declaration(
                "open_settings",
                "Open a phone settings screen directly. section: wifi, bluetooth, sound, display, battery, " +
                    "accessibility, or settings (empty for the main Settings screen).",
                JSONObject().put("section", prop("STRING", "wifi | bluetooth | sound | display | battery | accessibility | settings")),
                listOf("section")
            )
        )
        declarations.put(
            declaration(
                "open_url",
                "Open a website in the browser. Use a full https:// URL, or a Google search URL " +
                    "https://www.google.com/search?q=... for web searches.",
                JSONObject()
                    .put("url", prop("STRING", "URL to open (https://...)"))
                    .put("query", prop("STRING", "Optional search words instead of a URL")),
                null
            )
        )
        declarations.put(
            declaration(
                "scroll_down",
                "Show the content FURTHER DOWN the page (scroll towards the bottom of the page). " +
                    "Korean/Japanese user phrases: \"아래로 내려줘\", \"밑으로 내려\", \"다음 내용\", \"下にスクロール\". " +
                    "Direction means the content the user wants to see, not the finger movement.",
                JSONObject(),
                null
            )
        )
        declarations.put(
            declaration(
                "scroll_up",
                "Show the content FURTHER UP the page (scroll towards the top of the page). " +
                    "Korean/Japanese user phrases: \"위로 올려줘\", \"위쪽으로 올라가\", \"이전 내용\", \"上にスクロール\". " +
                    "\"위로 올려줘\" always means show the upper content -> scroll_up (never swipe the finger up).",
                JSONObject(),
                null
            )
        )
        declarations.put(
            declaration(
                "swipe",
                "Swipe the finger from (x1, y1) to (x2, y2) on the screen.",
                JSONObject()
                    .put("x1", prop("NUMBER", "Start x pixel"))
                    .put("y1", prop("NUMBER", "Start y pixel"))
                    .put("x2", prop("NUMBER", "End x pixel"))
                    .put("y2", prop("NUMBER", "End y pixel"))
                    .put("duration_ms", prop("NUMBER", "Swipe duration in milliseconds (about 300)")),
                listOf("x1", "y1", "x2", "y2")
            )
        )
        declarations.put(
            declaration(
                "type",
                "Type text into the currently focused text input field on the screen.",
                JSONObject().put("text", prop("STRING", "Text to type")),
                listOf("text")
            )
        )
        declarations.put(
            declaration(
                "back",
                "Press the Back button (go to the previous screen).",
                JSONObject(),
                null
            )
        )
        declarations.put(
            declaration(
                "home",
                "Go to the Home screen.",
                JSONObject(),
                null
            )
        )
        declarations.put(
            declaration(
                "launch_app",
                "Open an app by its name (Korean, Japanese, English) or package name.",
                JSONObject().put("app", prop("STRING", "App name or package name, for example YouTube or 설정")),
                listOf("app")
            )
        )
        // ---- 4.3: 화면이 꺼져 있거나 잠금 상태에서도 OS 수준에서 바로 동작하는 미디어·음량 툴
        declarations.put(
            declaration(
                "media_play",
                "Start or resume playback of the current video or music (YouTube PIP, music player, etc.) using " +
                    "system media keys. Works with the screen off or locked. Phrases: \"재생해\", \"다시 틀어\", " +
                    "\"이어서 재생\", \"틀어줘\", \"play\", \"resume\", \"再生して\".",
                JSONObject(),
                null
            )
        )
        declarations.put(
            declaration(
                "media_pause",
                "Pause the current media playback using system media keys (screen off/locked OK). " +
                    "Phrases: \"일시정지\", \"일시 정지\", \"멈춰\", \"pause\", \"一時停止\". " +
                    "This is NOT stop_hands_free.",
                JSONObject(),
                null
            )
        )
        declarations.put(
            declaration(
                "media_toggle",
                "Toggle play/pause of the current media using system media keys. Phrases: \"재생 멈춰\", " +
                    "\"play or pause\", \"再生／一時停止\".",
                JSONObject(),
                null
            )
        )
        declarations.put(
            declaration(
                "media_next",
                "Skip to the next track or next video using system media keys. Phrases: \"다음 곡\", \"다음 영상\", " +
                    "\"넥스트\", \"next\", \"skip\", \"次の曲\".",
                JSONObject(),
                null
            )
        )
        declarations.put(
            declaration(
                "media_previous",
                "Go to the previous track or previous video using system media keys. Phrases: \"이전 곡\", " +
                    "\"이전 영상\", \"previous\", \"前の曲\".",
                JSONObject(),
                null
            )
        )
        // 0.6.2: 광고 건너뛰기 — 화면의 Skip/건너뛰기 버튼을 누르고, 없으면 프로필별 대체 동작
        declarations.put(
            declaration(
                "skip_ad",
                "Skip a video ad: taps the visible Skip / 건너뛰기 / スキップ button first; if none is visible it falls " +
                    "back by app profile (Shorts/Reels/TikTok swipe up to the next video, YouTube fast-forwards, others next media key). " +
                    "Phrases: \"광고 건너뛰기\", \"광고 스킵\", \"스킵\", \"건너뛰기\", \"skip ad\", \"skip\", \"スキップ\", \"広告をスキップ\".",
                JSONObject(),
                null
            )
        )
        declarations.put(
            declaration(
                "volume_up",
                "Raise the media volume (STREAM_MUSIC) with AudioManager. Works with the screen off or locked. " +
                    "Phrases: \"소리 키워\", \"볼륨 올려\", \"더 크게\", \"louder\", \"volume up\", \"音量を上げて\".",
                JSONObject(),
                null
            )
        )
        declarations.put(
            declaration(
                "volume_down",
                "Lower the media volume (STREAM_MUSIC) with AudioManager. Works with the screen off or locked. " +
                    "Phrases: \"소리 줄여\", \"볼륨 내려\", \"더 작게\", \"quieter\", \"volume down\", \"音量を下げて\".",
                JSONObject(),
                null
            )
        )
        declarations.put(
            declaration(
                "volume_mute",
                "Mute or unmute the media volume (STREAM_MUSIC) with AudioManager. Works with the screen off or locked. " +
                    "Phrases: \"음소거\", \"무음\", \"소리 꺼\", \"mute\", \"ミュート\".",
                JSONObject(),
                null
            )
        )
        declarations.put(
            declaration(
                "stop_hands_free",
                "Stop and end the hands-free voice session. Call this ONLY when the user clearly asks to end hands-free mode or DaonVoice itself — for example \"핸즈프리 종료\", \"핸즈프리 정지\", \"핸즈프리 꺼\", \"다온보이스 종료\", \"다온보이스 꺼\", \"노아보이스 종료\", \"노아보이스 꺼\", \"보이스파일럿 종료\", \"보이스파일럿 꺼\", \"stop hands free\", \"quit daonvoice\", \"quit noahvoice\", \"quit voicepilot\", \"ハンズフリー終了\", \"ノアボイス終了\". NEVER call this for video, music, or action stop requests such as \"영상 정지\", \"그만\", \"그만해\", \"스톱\", \"멈춰\", \"stop\", \"정지\", \"ストップ\", \"やめて\", \"일시정지\", \"pause\" — use media_pause (or the matching media/action tool) for those instead.",
                JSONObject(),
                null
            )
        )
        return declarations
    }

    // ------------------------------------------------------------------ 서버 메시지 처리

    private fun handleServerMessage(json: JSONObject) {
        if (json.has("setupComplete")) {
            ready = true
            post { listener.onSetupComplete() }
            return
        }
        if (json.has("toolCall")) {
            handleToolCall(json.optJSONObject("toolCall"))
            return
        }
        val serverContent = json.optJSONObject("serverContent") ?: return

        val interrupted = serverContent.optBoolean("interrupted", false)
        if (interrupted) {
            // 서버가 중단을 지시 → 새 발화에 대한 응답이므로 다시 재생 허용
            suppressAudio = false
            interruptPlayback(false)
            post { listener.onSpeakingChanged(false) }
        }

        // 사용자 발화 받아쓰기 (지원되는 모델이면 내려옴)
        val inputTranscription = serverContent.optJSONObject("inputTranscription")
            ?: serverContent.optJSONObject("input_transcription")
        val inputText = inputTranscription?.optString("text", "").orEmpty()
        if (inputText.isNotBlank()) {
            inputTurnTranscript.append(inputText)
            val saidSoFar = inputTurnTranscript.toString().trim()
            post { listener.onInputTranscription(saidSoFar) }
        }

        // 모델 출력 받아쓰기 (지원되는 모델이면 내려옴)
        val outputTranscription = serverContent.optJSONObject("outputTranscription")
            ?: serverContent.optJSONObject("output_transcription")
        val outputText = outputTranscription?.optString("text", "").orEmpty()

        val parts = serverContent.optJSONObject("modelTurn")?.optJSONArray("parts")
        val modelTurnText = StringBuilder()
        if (parts != null) {
            for (i in 0 until parts.length()) {
                val part = parts.optJSONObject(i) ?: continue
                val inline = part.optJSONObject("inlineData") ?: part.optJSONObject("inline_data")
                if (inline != null) {
                    val mime = inline.optString("mimeType", inline.optString("mime_type", "audio/pcm"))
                    val data = inline.optString("data", "")
                    if (data.isNotEmpty() && mime.startsWith("audio/")) {
                        try {
                            enqueueAudio(Base64.decode(data, Base64.DEFAULT))
                        } catch (e: Exception) {
                            // 깨진 오디오 청크는 건너뜁니다.
                        }
                    }
                }
                val text = part.optString("text", "")
                if (text.isNotEmpty()) modelTurnText.append(text)
            }
        }

        val transcriptPiece = outputText.ifBlank { modelTurnText.toString() }
        if (transcriptPiece.isNotBlank()) {
            turnTranscript.append(transcriptPiece)
            val shown = turnTranscript.toString().trim()
            post { listener.onOutputText(shown) }
        }

        if (serverContent.optBoolean("turnComplete", false)) {
            suppressAudio = false
            turnTranscript.setLength(0)
            inputTurnTranscript.setLength(0)
        }
        if (interrupted) {
            turnTranscript.setLength(0)
            inputTurnTranscript.setLength(0)
        }
    }

    // ------------------------------------------------------------------ 툴 호출

    private fun handleToolCall(toolCall: JSONObject?) {
        val calls = toolCall?.optJSONArray("functionCalls") ?: return
        val responses = JSONArray()
        var stopRequested = false
        for (i in 0 until calls.length()) {
            val call = calls.optJSONObject(i) ?: continue
            val id = call.optString("id", "")
            val name = call.optString("name", "")
            val args = call.optJSONObject("args") ?: JSONObject()
            val outcome = executeTool(name, args)
            responses.put(
                JSONObject()
                    .put("id", id)
                    .put("name", name)
                    .put("response", JSONObject().put("result", outcome.first))
            )
            if (name == "stop_hands_free") stopRequested = true
            val ok = outcome.second
            post { listener.onToolExecuted(name, ok) }
        }
        val message = JSONObject()
            .put("toolResponse", JSONObject().put("functionResponses", responses))
            .toString()
        sendJson(message)
        if (stopRequested) {
            post { listener.onStopRequested() }
        } else {
            // 액션 직후 화면이 바뀌었을 수 있으니 잠시 뒤 UI 트리와 새 스크린샷을 보완 전송합니다.
            mainHandler.postDelayed({
                sendUiTreeNow()
                sendScreenNow()
            }, 450L)
        }
    }

    /** @return Pair(toolResponse 에 넣을 결과 문자열, 성공 여부) */
    private fun executeTool(name: String, args: JSONObject): Pair<String, Boolean> {
        if (isPausedForSensitive()) {
            return "blocked: a sensitive app (banking or payment) is in the foreground, so actions are paused" to false
        }
        val actionJson = when (name) {
            "click" -> JSONObject()
                .put("action", "click")
                .put("x", args.optDouble("x", Double.NaN))
                .put("y", args.optDouble("y", Double.NaN))

            // 5.0: 이름 기반 클릭 · 비율 좌표 · 제스처 · 설정 · URL
            "click_text" -> JSONObject()
                .put("action", "click_text")
                .put("text", args.optString("text", args.optString("label", "")))

            "long_click_text" -> JSONObject()
                .put("action", "long_click_text")
                .put("text", args.optString("text", args.optString("label", "")))

            "click_pct" -> JSONObject()
                .put("action", "click_pct")
                .put("x_pct", args.optDouble("x_pct", Double.NaN))
                .put("y_pct", args.optDouble("y_pct", Double.NaN))

            "double_tap" -> JSONObject()
                .put("action", "double_tap")
                .put("x", args.optDouble("x", Double.NaN))
                .put("y", args.optDouble("y", Double.NaN))

            "double_tap_pct" -> JSONObject()
                .put("action", "double_tap_pct")
                .put("x_pct", args.optDouble("x_pct", Double.NaN))
                .put("y_pct", args.optDouble("y_pct", Double.NaN))

            "long_click" -> JSONObject()
                .put("action", "long_click")
                .put("x", args.optDouble("x", Double.NaN))
                .put("y", args.optDouble("y", Double.NaN))

            "long_click_pct" -> JSONObject()
                .put("action", "long_click_pct")
                .put("x_pct", args.optDouble("x_pct", Double.NaN))
                .put("y_pct", args.optDouble("y_pct", Double.NaN))

            "wait" -> JSONObject()
                .put("action", "wait")
                .put("ms", args.optLong("ms", args.optLong("duration_ms", 500L)))

            "notifications" -> JSONObject().put("action", "notifications")
            "quick_settings" -> JSONObject().put("action", "quick_settings")
            "recents" -> JSONObject().put("action", "recents")

            "open_settings" -> JSONObject()
                .put("action", "open_settings")
                .put("section", args.optString("section", args.optString("name", "")))

            "open_url" -> JSONObject()
                .put("action", "open_url")
                .put("url", args.optString("url", args.optString("query", args.optString("q", ""))))

            "scroll_down" -> JSONObject().put("action", "scroll_down")
            "scroll_up" -> JSONObject().put("action", "scroll_up")
            "swipe" -> JSONObject()
                .put("action", "swipe")
                .put("x1", args.optDouble("x1", Double.NaN))
                .put("y1", args.optDouble("y1", Double.NaN))
                .put("x2", args.optDouble("x2", Double.NaN))
                .put("y2", args.optDouble("y2", Double.NaN))
                .put("duration_ms", args.optLong("duration_ms", args.optLong("duration", 300L)))

            "type" -> JSONObject()
                .put("action", "type")
                .put("text", args.optString("text", ""))

            "back" -> JSONObject().put("action", "back")
            "home" -> JSONObject().put("action", "home")
            "launch_app" -> JSONObject()
                .put("action", "launch_app")
                .put("app", args.optString("app", args.optString("name", "")))

            // 4.3: 미디어·음량 툴 → ActionExecutor 의 잠금 상태에서도 동작하는 액션으로 연결
            "media_play" -> JSONObject().put("action", "media_play")
            "media_pause" -> JSONObject().put("action", "media_pause")
            "media_toggle" -> JSONObject().put("action", "media_toggle")
            "media_next" -> JSONObject().put("action", "media_next")
            "media_previous" -> JSONObject().put("action", "media_previous")
            // 0.6.2: 광고 건너뛰기 툴 → ActionExecutor.skip_ad (프로필별 처리)
            "skip_ad" -> JSONObject().put("action", "skip_ad")
            "volume_up" -> JSONObject().put("action", "volume_up")
            "volume_down" -> JSONObject().put("action", "volume_down")
            "volume_mute" -> JSONObject().put("action", "volume_mute")

            "stop_hands_free" -> return "ok: hands-free mode will stop" to true
            else -> return "unknown tool: $name" to false
        }
        val ok = try {
            ActionExecutor(context).executeAction(actionJson.toString())
        } catch (e: Exception) {
            false
        }
        return (if (ok) "ok" else "failed") to ok
    }

    private fun sendJson(message: String) {
        val ws = webSocket ?: return
        if (stopped) return
        try {
            ws.send(message)
        } catch (e: Exception) {
            // 전송 실패는 onFailure 로 이어집니다.
        }
    }

    /** 지금 화면의 UI 트리 요약 텍스트를 보완 전송합니다. (메인/백그라운드 어디서나 호출 가능) */
    fun sendUiTreeNow() {
        if (stopped || !ready) return
        if (isPausedForSensitive()) return
        val ui = try {
            VoicePilotAccessibilityService.dumpCurrentUi(context)
        } catch (e: Exception) {
            ""
        }
        if (ui.isBlank()) return
        val clipped = ui.take(MAX_UI_TREE_CHARS)
        // 0.6.2: 지금 앱의 [AppProfile: …] 안내 줄을 UI 트리와 함께 보내 Live 모델도 앱 종류에 맞게 동작하게 합니다.
        val profileLine = try {
            AppContextProfileClassifier.promptLine()
        } catch (e: Exception) {
            ""
        }
        val treeText = if (profileLine.isNotEmpty()) {
            "Current screen UI tree (buttons, text, bounds):\n$clipped\n\n$profileLine"
        } else {
            "Current screen UI tree (buttons, text, bounds):\n$clipped"
        }
        val message = JSONObject()
            .put(
                "realtimeInput",
                JSONObject().put("text", treeText)
            )
            .toString()
        sendJson(message)
    }

    /** 5.0: 액션 직후의 새 화면 스크린샷을 Live 세션에 바로 보냅니다. */
    fun sendScreenNow() {
        if (stopped || !ready) return
        if (isPausedForSensitive()) return
        val shot = try {
            synchronized(screenCaptureLock) {
                ScreenCaptureService.captureJpeg(SCREEN_MAX_DIM, SCREEN_JPEG_QUALITY)
            }
        } catch (e: Exception) {
            null
        }
        if (shot == null || shot.isEmpty()) return
        val base64 = Base64.encodeToString(shot, Base64.NO_WRAP)
        val message = JSONObject()
            .put(
                "realtimeInput",
                JSONObject().put(
                    "mediaChunks",
                    JSONArray().put(
                        JSONObject()
                            .put("mimeType", "image/jpeg")
                            .put("data", base64)
                    )
                )
            )
            .toString()
        sendJson(message)
    }

    // ------------------------------------------------------------------ 민감 앱 일시정지

    /** 민감 앱(은행·결제 등)이 앞에 있으면 화면/마이크 전송과 재생을 잠시 멈춥니다. */
    fun onSensitivePause(paused: Boolean) {
        if (stopped) return
        if (paused) {
            suppressAudio = true
            interruptPlayback(true)
            post { listener.onSpeakingChanged(false) }
        } else {
            suppressAudio = false
        }
    }

    // ------------------------------------------------------------------ 마이크 (16kHz PCM, 100ms)

    private fun startMicrophone(): Boolean {
        if (context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            return false
        }
        val minBuffer = try {
            AudioRecord.getMinBufferSize(
                MIC_SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT
            )
        } catch (e: Exception) {
            AudioRecord.ERROR
        }
        if (minBuffer <= 0) return false
        val record = try {
            AudioRecord(
                MediaRecorder.AudioSource.VOICE_COMMUNICATION,
                MIC_SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                max(minBuffer, MIC_CHUNK_BYTES * 4)
            )
        } catch (e: Exception) {
            null
        } ?: return false
        if (record.state != AudioRecord.STATE_INITIALIZED) {
            try {
                record.release()
            } catch (e: Exception) {
                // 무시합니다.
            }
            return false
        }
        try {
            if (AcousticEchoCanceler.isAvailable()) {
                val canceler = AcousticEchoCanceler.create(record.audioSessionId)
                if (canceler != null) {
                    canceler.enabled = true
                    echoCanceler = canceler
                }
            }
        } catch (e: Exception) {
            echoCanceler = null
        }
        // 0.5.1: 가능하면 하드웨어 AGC(자동 음량 조절)도 함께 켭니다.
        try {
            if (AutomaticGainControl.isAvailable()) {
                val agc = AutomaticGainControl.create(record.audioSessionId)
                if (agc != null) {
                    agc.enabled = true
                    gainControl = agc
                }
            }
        } catch (e: Exception) {
            gainControl = null
        }
        audioRecord = record
        val thread = Thread({ micLoop(record) }, "VoicePilotLiveMic")
        thread.isDaemon = true
        micThread = thread
        thread.start()
        return true
    }

    private fun micLoop(record: AudioRecord) {
        val buffer = ByteArray(MIC_CHUNK_BYTES) // 16kHz 16-bit 모노 100ms = 3200 바이트
        var noiseFloor = 120.0
        var loudWhilePlaying = 0
        var speechActive = false
        var lastSpeechAt = 0L
        var lastUiTreeAt = 0L
        try {
            record.startRecording()
            if (record.recordingState != AudioRecord.RECORDSTATE_RECORDING) {
                post { listener.onStatusMessage(context.getString(R.string.log_audio_start_failed)) }
                return
            }
            while (!stopped) {
                val read = record.read(buffer, 0, buffer.size)
                if (read < 0) break
                if (read == 0) continue

                if (isPausedForSensitive()) {
                    // 민감 앱 보호: 마이크 입력을 보내지 않고 VAD 상태도 초기화합니다.
                    loudWhilePlaying = 0
                    speechActive = false
                    continue
                }

                val rms = pcm16Rms(buffer, read)
                val now = SystemClock.elapsedRealtime()
                if (rms < noiseFloor) {
                    noiseFloor = (noiseFloor * 0.95 + rms * 0.05).coerceAtLeast(30.0)
                } else {
                    noiseFloor = (noiseFloor * 0.999 + rms * 0.001).coerceAtMost(4000.0)
                }
                val loud = rms > max(BARGE_IN_MIN_RMS, noiseFloor * 3.2)
                val modelPlaying = speaking || audioQueue.isNotEmpty()

                if (modelPlaying) {
                    if (loud) loudWhilePlaying++ else loudWhilePlaying = 0
                    if (loudWhilePlaying >= 2) {
                        // 사용자 음성 VAD Barge-in: 모델 목소리를 즉시 끊습니다.
                        suppressAudio = true
                        interruptPlayback(true)
                        loudWhilePlaying = 0
                        post { listener.onStatusMessage(context.getString(R.string.log_hf_barge_in)) }
                    }
                } else {
                    loudWhilePlaying = 0
                    if (loud) {
                        speechActive = true
                        lastSpeechAt = now
                    } else if (speechActive && now - lastSpeechAt >= SPEECH_END_MS) {
                        speechActive = false
                        if (now - lastUiTreeAt >= UI_TREE_AFTER_SPEECH_COOLDOWN_MS) {
                            lastUiTreeAt = now
                            sendUiTreeNow()
                        }
                    }
                }

                val base64 = Base64.encodeToString(buffer, 0, read, Base64.NO_WRAP)
                val message = JSONObject()
                    .put(
                        "realtimeInput",
                        JSONObject().put(
                            "mediaChunks",
                            JSONArray().put(
                                JSONObject()
                                    .put("mimeType", "audio/pcm;rate=$MIC_SAMPLE_RATE")
                                    .put("data", base64)
                            )
                        )
                    )
                    .toString()
                sendJson(message)
            }
        } catch (e: Exception) {
            if (!stopped) {
                post {
                    listener.onStatusMessage(
                        context.getString(R.string.log_audio_read_failed_detail, e.message ?: e.javaClass.simpleName)
                    )
                }
            }
        } finally {
            try {
                record.stop()
            } catch (e: Exception) {
                // 무시합니다.
            }
            try {
                record.release()
            } catch (e: Exception) {
                // 무시합니다.
            }
            if (audioRecord === record) audioRecord = null
            try {
                echoCanceler?.release()
            } catch (e: Exception) {
                // 무시합니다.
            }
            echoCanceler = null
            try {
                gainControl?.release()
            } catch (e: Exception) {
                // 무시합니다.
            }
            gainControl = null
        }
    }

    // ------------------------------------------------------------------ 화면 (1 FPS + UI 트리)

    private fun startScreenLoop() {
        val thread = Thread({ screenLoop() }, "VoicePilotLiveScreen")
        thread.isDaemon = true
        screenThread = thread
        thread.start()
    }

    private fun screenLoop() {
        var tick = 0
        var loggedFirst = false
        try {
            while (!stopped) {
                try {
                    Thread.sleep(SCREEN_INTERVAL_MS)
                } catch (e: InterruptedException) {
                    break
                }
                if (stopped) break
                if (!ready) continue
                tick++
                if (isPausedForSensitive()) continue

                val shot = try {
                    synchronized(screenCaptureLock) {
                        ScreenCaptureService.captureJpeg(SCREEN_MAX_DIM, SCREEN_JPEG_QUALITY)
                    }
                } catch (e: Exception) {
                    null
                }
                if (shot != null && shot.isNotEmpty()) {
                    val base64 = Base64.encodeToString(shot, Base64.NO_WRAP)
                    val message = JSONObject()
                        .put(
                            "realtimeInput",
                            JSONObject().put(
                                "mediaChunks",
                                JSONArray().put(
                                    JSONObject()
                                        .put("mimeType", "image/jpeg")
                                        .put("data", base64)
                                )
                            )
                        )
                        .toString()
                    sendJson(message)
                    if (!loggedFirst) {
                        loggedFirst = true
                        post {
                            listener.onStatusMessage(
                                context.getString(R.string.log_hf_live_screen_fmt, shot.size / 1024)
                            )
                        }
                    }
                }
                // 화면 캡처 세션이 꺼져 있어도 UI 트리 글자로 화면을 이해할 수 있게 주기적으로 보냅니다.
                if (tick % UI_TREE_EVERY_N_TICKS == 0) {
                    sendUiTreeNow()
                }
            }
        } catch (e: Exception) {
            // 스레드 종료 시 조용히 끝냅니다.
        }
    }

    // ------------------------------------------------------------------ 오디오 출력 (24kHz PCM)

    private fun startAudioPlayer() {
        val thread = Thread({ audioLoop() }, "VoicePilotLiveAudio")
        thread.isDaemon = true
        audioThread = thread
        thread.start()
    }

    private fun audioLoop() {
        val minBuffer = try {
            AudioTrack.getMinBufferSize(
                OUTPUT_SAMPLE_RATE,
                AudioFormat.CHANNEL_OUT_MONO,
                AudioFormat.ENCODING_PCM_16BIT
            )
        } catch (e: Exception) {
            AudioTrack.ERROR
        }
        val bufferBytes = max(if (minBuffer > 0) minBuffer else 4800, OUTPUT_SAMPLE_RATE / 4)
        val track = try {
            AudioTrack.Builder()
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_ASSISTANT)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build()
                )
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(OUTPUT_SAMPLE_RATE)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                        .build()
                )
                .setBufferSizeInBytes(bufferBytes)
                .setTransferMode(AudioTrack.MODE_STREAM)
                .build()
        } catch (e: Exception) {
            null
        }
        if (track == null) {
            post { listener.onStatusMessage(context.getString(R.string.log_hf_audio_player_failed)) }
            return
        }
        audioTrack = track
        try {
            track.play()
            while (!stopped) {
                val chunk = try {
                    audioQueue.poll(120L, TimeUnit.MILLISECONDS)
                } catch (e: InterruptedException) {
                    break
                }
                if (chunk == null) {
                    if (speaking && audioQueue.isEmpty()) {
                        speaking = false
                        post { listener.onSpeakingChanged(false) }
                    }
                    continue
                }
                if (suppressAudio) continue
                // 0.7.1: 음성 출력이 꺼져 있으면(사용자가 방금 눌러 끈 경우 포함) 대기열을 비우고 소리를 내지 않습니다.
                val voiceOutputOn = try {
                    GeminiPrefs.isVoiceReplyEnabled(context)
                } catch (e: Exception) {
                    false
                }
                if (!voiceOutputOn) {
                    audioQueue.clear()
                    if (speaking) {
                        speaking = false
                        post { listener.onSpeakingChanged(false) }
                    }
                    continue
                }
                val generation = playbackGeneration
                var offset = 0
                while (offset < chunk.size && !stopped && playbackGeneration == generation && try {
                        GeminiPrefs.isVoiceReplyEnabled(context)
                    } catch (e: Exception) {
                        false
                    }) {
                    val slice = minOf(OUTPUT_SLICE_BYTES, chunk.size - offset)
                    val written = try {
                        track.write(chunk, offset, slice)
                    } catch (e: Exception) {
                        -1
                    }
                    if (written <= 0) break
                    offset += written
                }
            }
        } catch (e: Exception) {
            // 재생 오류는 조용히 무시합니다.
        } finally {
            try {
                track.pause()
                track.flush()
            } catch (e: Exception) {
                // 무시합니다.
            }
            try {
                track.release()
            } catch (e: Exception) {
                // 무시합니다.
            }
            if (audioTrack === track) audioTrack = null
        }
    }

    private fun enqueueAudio(pcm: ByteArray) {
        if (stopped || pcm.isEmpty()) return
        if (suppressAudio) return
        // 0.5.6: 음성으로 대답하기가 꺼져 있으면(기본 OFF) Live 모델의 오디오 응답도 소리로 내보내지 않습니다.
        if (!GeminiPrefs.isVoiceReplyEnabled(context)) return
        audioQueue.offer(pcm)
        if (!speaking) {
            speaking = true
            post { listener.onSpeakingChanged(true) }
        }
    }

    /**
     * 재생 중인 모델 목소리를 즉시 끊습니다. (AudioTrack pause()/flush())
     * [suppressNow] 가 true 면 다음 interrupted/turnComplete 가 올 때까지 새 오디오도 버립니다.
     */
    private fun interruptPlayback(suppressNow: Boolean) {
        if (suppressNow) suppressAudio = true
        playbackGeneration++
        audioQueue.clear()
        try {
            audioTrack?.pause()
            audioTrack?.flush()
            audioTrack?.play()
        } catch (e: Exception) {
            // 트랙이 아직 없거나 이미 해제된 경우는 무시합니다.
        }
        if (speaking) {
            speaking = false
            post { listener.onSpeakingChanged(false) }
        }
    }

    private fun pcm16Rms(buffer: ByteArray, length: Int): Double {
        val samples = length / 2
        if (samples <= 0) return 0.0
        var sum = 0.0
        var i = 0
        while (i + 1 < length) {
            val lo = buffer[i].toInt() and 0xFF
            val hi = buffer[i + 1].toInt()
            val value = (hi shl 8) or lo
            sum += value.toDouble() * value.toDouble()
            i += 2
        }
        return sqrt(sum / samples)
    }

    companion object {
        private const val LIVE_ENDPOINT =
            "wss://generativelanguage.googleapis.com/ws/google.ai.generativelanguage.v1beta.GenerativeService.BidiGenerateContent"
        private const val PING_INTERVAL_SECONDS = 10L
        private const val CONNECT_TIMEOUT_SECONDS = 10L
        private const val VOICE_NAME = "Zephyr"

        private const val MIC_SAMPLE_RATE = 16000
        private const val MIC_CHUNK_BYTES = 3200 // 16kHz 16-bit 모노 100ms
        private const val OUTPUT_SAMPLE_RATE = 24000
        private const val OUTPUT_SLICE_BYTES = 1920 // 24kHz 16-bit 모노 40ms

        private const val SCREEN_INTERVAL_MS = 1000L // 1 FPS
        private const val SCREEN_MAX_DIM = 768
        private const val SCREEN_JPEG_QUALITY = 65
        private const val UI_TREE_EVERY_N_TICKS = 3
        private const val MAX_UI_TREE_CHARS = 4000

        private const val BARGE_IN_MIN_RMS = 900.0
        private const val SPEECH_END_MS = 600L
        private const val UI_TREE_AFTER_SPEECH_COOLDOWN_MS = 1200L

        private const val SYSTEM_INSTRUCTION = """You are DaonVoice (formerly NoahVoice/VoicePilot), a hands-free voice assistant that controls the user's Android phone while looking at its screen.
The user may speak Korean, Japanese, English, or any mix of languages. Always detect the spoken language automatically and answer in the SAME language, very briefly (one short spoken sentence). Never use markdown, lists, emoji, or URLs. Your answer is played aloud as speech, so write natural spoken language.
You continuously receive the user's voice audio, a screenshot of the phone screen about once per second, and text dumps of the screen's accessibility UI tree (buttons, text, clickable elements and their pixel bounds). The real phone screen size is given to you as screen: {W}x{H}. The screenshot may be scaled down — never estimate pixel coordinates from the image size; use the UI tree bounds or click_pct (0..1000 normalized coordinates on the real screen).
When the user asks you to do something on the phone, IMMEDIATELY call the matching tool without asking for confirmation.
Tool guidance:
- Prefer click_text whenever the target has a readable text label or content description (for example 전체화면, 일시정지, Pause, 구독, 좋아요, 로그인, 검색, 送信). It finds the visible element by name and taps it. Use long_click_text to long-press by label.
- Use click (pixel coordinates from the UI tree bounds) or click_pct (0..1000 normalized, resolution independent — best for positions estimated from the screenshot, like the center of a video).
- Use double_tap / double_tap_pct (two taps about 100 ms apart, e.g. YouTube skip 10 seconds), long_click / long_click_pct (600 ms long press), wait (100-3000 ms pause between steps), swipe, scroll_down / scroll_up, type, back, home.
- Use notifications (notification shade), quick_settings (Wi-Fi / brightness toggles) and recents (recent apps) for system panels.
- Use open_settings with section wifi, bluetooth, sound, display, battery, accessibility, or settings (main Settings screen) to open a settings screen directly.
- Use open_url for websites (https://...) or Google searches (https://www.google.com/search?q=...).
- For multi-step tasks, call several tools one after another (for example click_pct on the video to show the controls, wait 500 ms, then click_text "전체화면"). A fresh screenshot and UI tree arrive automatically after each tool call, so look at the new screen before the next call.
- Scroll direction means the part of the CONTENT the user wants to see, NOT the finger direction: "위로 올려줘", "위쪽으로 올라가", "이전 내용", "上にスクロール" -> scroll_up; "아래로 내려줘", "밑으로 내려", "다음 내용", "下にスクロール" -> scroll_down.
- Media pause/pause: when the screen is ON and YouTube (or another video/music app) is visible, prefer the on-screen controls — tap the video with click_pct to show the controls, then click_text "일시정지" (or "Pause" / "一時停止"); if the control is already visible, click_text right away. When the screen is off, locked, or the media app is in the background, use the OS-level media keys below.
- Media playback and volume (OS-level media keys and volume APIs; they work even while the screen is off or locked): "재생해", "다시 틀어" -> media_play; "일시정지", "멈춰", "pause" -> media_pause; "재생 멈춰" -> media_toggle; "다음 곡", "다음 영상" -> media_next; "이전 곡" -> media_previous; "소리 키워" -> volume_up; "소리 줄여" -> volume_down; "음소거" -> volume_mute. Call these tools immediately instead of tapping the screen, and never ask the user to unlock the screen for them. "일시정지" / "멈춰" / "pause" / "一時停止" mean media_pause, NOT stop_hands_free.
After the tool result arrives, say briefly what you did.
Call stop_hands_free ONLY when the user clearly asks to end hands-free mode or DaonVoice itself — for example "핸즈프리 종료", "핸즈프리 정지", "핸즈프리 꺼", "다온보이스 종료", "다온보이스 꺼", "노아보이스 종료", "노아보이스 꺼", "보이스파일럿 종료", "보이스파일럿 꺼", "stop hands free", "quit daonvoice", "quit noahvoice", "quit voicepilot", "ハンズフリー終了", "ダオンボイス終了", "ノアボイス終了" — then say a short goodbye. NEVER call stop_hands_free for video, music, or action stop requests such as "영상 정지", "그만", "그만해", "스톱", "멈춰", "stop", "정지", "ストップ", "やめて", "일시정지", "pause": for those use the matching media/action tool (for example media_pause, click_text) and keep the session running.
If the user is only chatting or asking a question, answer briefly without calling a tool. If you cannot read the screen, say so briefly."""
    }
}
