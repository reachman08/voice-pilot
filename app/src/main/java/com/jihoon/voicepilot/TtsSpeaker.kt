package com.jihoon.voicepilot

import android.content.Context
import android.speech.tts.TextToSpeech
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

    private var tts: TextToSpeech? = null
    private var initListener: TextToSpeech.OnInitListener? = null

    /** 앱 시작 시 한 번만 준비하면 됩니다. 여러 번 불러도 안전합니다. */
    fun init(context: Context) {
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
        val engine = tts ?: return
        if (!ready) return
        val locale = localeFor(lang)
        try {
            val result = engine.setLanguage(locale)
            if (result == TextToSpeech.LANG_MISSING_DATA || result == TextToSpeech.LANG_NOT_SUPPORTED) {
                engine.setLanguage(Locale.US)
            }
            engine.speak(clean, TextToSpeech.QUEUE_FLUSH, null, "vp-" + System.nanoTime())
        } catch (e: Exception) {
            // 말하기 실패는 앱 동작에 영향을 주지 않습니다.
        }
    }

    /** 읽고 있던 소리를 바로 멈춥니다. */
    fun stop() {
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
