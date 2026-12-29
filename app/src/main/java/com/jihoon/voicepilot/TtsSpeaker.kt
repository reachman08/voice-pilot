package com.jihoon.voicepilot

import android.content.Context
import android.os.SystemClock
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import java.util.Locale

/**
 * VoicePilot 3단계: Gemini 답변(speech)을 소리로 읽어 주는 싱글톤입니다.
 *
 * - 앱 시작 시 [init] 으로 [TextToSpeech] 를 미리 준비해 두고, 준비가 끝나면 [ready] 가 true 가 됩니다.
 * - 응답의 lang(ko, ja, en …)에 맞춰 [Locale.forLanguageTag] 로 언어를 적용하고,
 *   그 언어를 TTS 엔진이 지원하지 않으면 Locale.US 로 대신 읽습니다.
 */
object TtsSpeaker {

    @Volatile
    var ready: Boolean = false
        private set

    /** 4단계: 지금 소리로 읽고 있는 중인지 (핸즈프리 마이크 에코 방지 게이트에 사용) */
    @Volatile
    var isSpeaking: Boolean = false
        private set

    private var tts: TextToSpeech? = null
    private var initListener: TextToSpeech.OnInitListener? = null

    /** 0.5.6: Context 없이 부르는 speak() 에서도 음성 답변 설정을 확인하기 위해 보관 */
    @Volatile
    private var appContext: Context? = null

    /** 앱 시작 시 한 번만 준비하면 됩니다. 여러 번 불러도 안전합니다. */
    fun init(context: Context) {
        appContext = context.applicationContext
        if (tts != null) return
        val app = context.applicationContext
        val listener = TextToSpeech.OnInitListener { status ->
            ready = status == TextToSpeech.SUCCESS
            if (ready) {
                try {
                    tts?.setLanguage(Locale.US)
                } catch (e: Exception) {
                    // 기본 언어 설정 실패는 speak() 에서 다시 시도합니다.
                }
                try {
                    tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                        override fun onStart(utteranceId: String?) {
                            isSpeaking = true
                        }

                        override fun onDone(utteranceId: String?) {
                            isSpeaking = false
                        }

                        @Deprecated("Deprecated in Java")
                        override fun onError(utteranceId: String?) {
                            isSpeaking = false
                        }

                        override fun onError(utteranceId: String?, errorCode: Int) {
                            isSpeaking = false
                        }

                        override fun onStop(utteranceId: String?, interrupted: Boolean) {
                            isSpeaking = false
                        }
                    })
                } catch (e: Exception) {
                    // 진행 리스너를 붙이지 못해도 말하기 자체는 동작합니다.
                }
                VoicePilotLog.add(app.getString(R.string.log_tts_ready))
            } else {
                VoicePilotLog.add(app.getString(R.string.log_tts_init_failed))
            }
        }
        initListener = listener
        try {
            tts = TextToSpeech(app, listener)
        } catch (e: Exception) {
            ready = false
            tts = null
            VoicePilotLog.add(app.getString(R.string.log_tts_init_failed))
        }
    }

    /**
     * [text] 를 [lang] 언어로 읽어 줍니다.
     * 준비 전이면 조용히 넘어가고(다음에 다시 준비), 빈 글자는 읽지 않습니다.
     */
    fun speak(text: String, lang: String) {
        val clean = text.trim()
        if (clean.isEmpty()) return
        // 0.5.6: 음성으로 대답하기가 꺼져 있으면(기본 OFF) 절대 소리로 읽지 않습니다.
        // 0.7.1: 앱 Context 를 아직 모르면 소리 내지 않도록 안전하게 닫아 둡니다. (fail-closed)
        val ctx = appContext ?: return
        if (!GeminiPrefs.isVoiceReplyEnabled(ctx)) return
        val engine = tts ?: return
        if (!ready) return
        val locale = localeFor(lang)
        try {
            val result = engine.setLanguage(locale)
            if (result == TextToSpeech.LANG_MISSING_DATA || result == TextToSpeech.LANG_NOT_SUPPORTED) {
                engine.setLanguage(Locale.US)
            }
            isSpeaking = true
            val status = engine.speak(clean, TextToSpeech.QUEUE_FLUSH, null, "vp-" + System.nanoTime())
            if (status != TextToSpeech.SUCCESS) {
                isSpeaking = false
            }
        } catch (e: Exception) {
            isSpeaking = false
            // 말하기 실패는 앱 동작에 영향을 주지 않습니다.
        }
    }

    /**
     * 4단계: 지금 읽고 있는 말이 완전히 끝날 때까지(최대 [maxMs]) 기다립니다.
     * 반드시 백그라운드 스레드에서 부르세요. (TTS 엔진이 없으면 바로 돌아옵니다)
     */
    fun waitUntilDone(maxMs: Long = 20_000L) {
        val deadline = SystemClock.elapsedRealtime() + maxMs
        // onStart 가 아주 늦게 오는 경우까지 대비해 짧게 한 번 더 확인합니다.
        while (isSpeaking && SystemClock.elapsedRealtime() < deadline) {
            try {
                Thread.sleep(50L)
            } catch (e: InterruptedException) {
                Thread.currentThread().interrupt()
                break
            }
        }
    }

    /**
     * 0.7.1: 메인 화면·플로팅 패널의 음성 출력 ON/OFF 버튼이 함께 부르는 함수.
     * 설정을 저장하고, 끄는 순간 읽고 있던 TTS 를 즉시 멈춥니다. (Live 모드 AudioTrack 도 별도로 확인해 끊습니다)
     */
    fun setVoiceOutputEnabled(context: Context, enabled: Boolean) {
        val app = context.applicationContext
        appContext = app
        GeminiPrefs.setVoiceReplyEnabled(app, enabled)
        if (!enabled) stop()
    }

    /** 지금 음성 출력(TTS)이 허용돼 있는지 — 버튼 표시·진단용 */
    fun isVoiceOutputAllowed(context: Context): Boolean = GeminiPrefs.isVoiceReplyEnabled(context)

    /** 읽고 있던 소리를 바로 멈춥니다. */
    fun stop() {
        isSpeaking = false
        try {
            tts?.stop()
        } catch (e: Exception) {
            // 무시합니다.
        }
    }

    /** lang 코드(ko, ja, en, ja-JP …)를 Locale 로 바꿉니다. 비었으면 Locale.US. */
    fun localeFor(lang: String): Locale {
        val clean = lang.trim().replace('_', '-')
        if (clean.isEmpty()) return Locale.US
        return when (clean.lowercase(Locale.ROOT)) {
            "ko", "kr", "korean", "한국어" -> Locale.KOREAN
            "ja", "jp", "japanese", "日本語" -> Locale.JAPANESE
            "en", "english" -> Locale.US
            else -> {
                val locale = Locale.forLanguageTag(clean)
                if (locale.language.isNullOrEmpty()) Locale.US else locale
            }
        }
    }

    /** 앱이 완전히 끝날 때만 부릅니다. (보통은 부를 필요 없음) */
    fun shutdown() {
        ready = false
        isSpeaking = false
        try {
            tts?.stop()
            tts?.shutdown()
        } catch (e: Exception) {
            // 무시합니다.
        }
        tts = null
        initListener = null
    }
}
