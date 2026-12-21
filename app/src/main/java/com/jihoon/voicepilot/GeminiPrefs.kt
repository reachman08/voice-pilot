package com.jihoon.voicepilot

import android.content.Context

/**
 * VoicePilot 3단계: Gemini API 키와 모델 이름을 이 기기의 SharedPreferences 에만 저장합니다.
 *
 * - API 키는 코드에 하드코딩하지 않고, 사용자가 메인 화면의 입력칸에 넣은 값을 여기에 저장합니다.
 * - 모델을 비워 두면 기본값 [DEFAULT_MODEL] 을 씁니다.
 * - 4단계: 핸즈프리 Live WebSocket 에 쓸 Live 모델도 따로 저장합니다. (비어 있으면 [DEFAULT_LIVE_MODEL])
 * - 4.3: 호출어 모드(말 앞에 '노아'를 붙일 때만 반응) 설정도 여기에 저장합니다. (기본 OFF)
 * - 화면에 보여 줄 때는 [maskedKey] 로 마지막 4글자만 보여 줍니다.
 */
object GeminiPrefs {

    private const val PREFS_NAME = "voicepilot_gemini_prefs"
    private const val KEY_API_KEY = "gemini_api_key"
    private const val KEY_MODEL = "gemini_model"
    private const val KEY_LIVE_MODEL = "gemini_live_model"
    private const val KEY_COMMAND_LANGUAGE = "command_language"
    private const val KEY_WAKE_WORD_MODE = "wake_word_mode"

    /** 4.2: 내 명령 언어 설정 값 */
    const val LANG_AUTO = "auto"
    const val LANG_KO = "ko"
    const val LANG_JA = "ja"
    const val LANG_EN = "en"

    @Volatile
    private var appContext: Context? = null

    /** Context 없이 쓰는 곳(GeminiClient)을 위해 앱 Context 를 한 번 기억해 둡니다. */
    fun init(context: Context) {
        appContext = context.applicationContext
    }

    /** 0.5.1: GeminiClient 가 로그 문자열(strings.xml)을 만들 때 쓰는 앱 Context */
    fun appContextOrNull(): Context? = appContext

    /** 기본 모델 (바꾸고 싶으면 메인 화면 모델 칸에서 바꿉니다) */
    const val DEFAULT_MODEL = "gemini-3.5-flash-lite"

    /** 4단계: 핸즈프리 Live WebSocket 기본 모델 (메인 화면 Live 모델 칸에서 바꿉니다) */
    const val DEFAULT_LIVE_MODEL = "gemini-2.5-flash-native-audio-preview-09-2025"

    /** 저장된 API 키. 없으면 빈 문자열. */
    fun getApiKey(context: Context): String =
        prefs(context).getString(KEY_API_KEY, "")?.trim() ?: ""

    /** 저장된 모델. 비어 있으면 기본 모델. */
    fun getModel(context: Context): String {
        val saved = prefs(context).getString(KEY_MODEL, "")?.trim() ?: ""
        return saved.ifEmpty { DEFAULT_MODEL }
    }

    /** API 키와 모델을 저장합니다. 모델이 비어 있으면 기본 모델을 저장합니다. */
    fun save(context: Context, apiKey: String, model: String) {
        val cleanKey = apiKey.trim()
        val cleanModel = model.trim().ifEmpty { DEFAULT_MODEL }
        prefs(context).edit()
            .putString(KEY_API_KEY, cleanKey)
            .putString(KEY_MODEL, cleanModel)
            .apply()
    }

    /** 4단계: 저장된 Live 모델. 비어 있으면 기본 Live 모델. */
    fun getLiveModel(context: Context): String {
        val saved = prefs(context).getString(KEY_LIVE_MODEL, "")?.trim() ?: ""
        return saved.ifEmpty { DEFAULT_LIVE_MODEL }
    }

    /** 4단계: Live 모델을 저장합니다. 비어 있으면 기본 Live 모델을 저장합니다. */
    fun saveLiveModel(context: Context, liveModel: String) {
        val clean = liveModel.trim().ifEmpty { DEFAULT_LIVE_MODEL }
        prefs(context).edit().putString(KEY_LIVE_MODEL, clean).apply()
    }

    fun hasApiKey(context: Context): Boolean = getApiKey(context).isNotEmpty()

    // ------------------------------------------------------------------ 4.2: 내 명령 언어

    /** 저장된 내 명령 언어: "auto"(기본) / "ko" / "ja" / "en" */
    fun getCommandLanguage(context: Context): String {
        val saved = prefs(context).getString(KEY_COMMAND_LANGUAGE, LANG_AUTO)?.trim() ?: LANG_AUTO
        return when (saved) {
            LANG_KO, LANG_JA, LANG_EN -> saved
            else -> LANG_AUTO
        }
    }

    fun setCommandLanguage(context: Context, language: String) {
        val clean = when (language) {
            LANG_KO, LANG_JA, LANG_EN -> language
            else -> LANG_AUTO
        }
        prefs(context).edit().putString(KEY_COMMAND_LANGUAGE, clean).apply()
    }

    /**
     * 4.2: 사용자가 고른 명령 언어를 Gemini 시스템 프롬프트에 덧붙일 지시문으로 만듭니다.
     * "auto" 면 빈 문자열(추가 지시 없음).
     */
    fun commandLanguageInstruction(context: Context): String {
        val label = when (getCommandLanguage(context)) {
            LANG_KO -> "Korean (ko)"
            LANG_JA -> "Japanese (ja)"
            LANG_EN -> "English (en)"
            else -> return ""
        }
        return "LANGUAGE RULE: The user speaks ONLY in $label. Ignore background media/YouTube speech in other " +
            "languages (or pure noise) — for that, leave \"heard\" empty and stay silent. NEVER stay silent when you " +
            "hear ANY speech in $label, even if it is faint, short or unclear: always write what you heard in " +
            "\"heard\", run the matching command in \"actions\" if it is a request, and put a short reply in " +
            "\"speech\". If the words in $label are unclear or ambiguous, do NOT set \"speech\" to an empty string — " +
            "reply briefly asking to say it again (for example \"잘 못 들었어요, 한 번만 다시 말씀해 주세요\" in Korean, " +
            "\"よく聞き取れませんでした。もう一度お願いします\" in Japanese, \"I didn't catch that, please say it again\" " +
            "in English). Set \"speech\" to an empty string \"\" ONLY when the audio contains only background " +
            "video/YouTube dialogue in another language or pure noise — never when $label speech is present."
    }

    /** Context 없이 부르는 버전 (GeminiClient 전용) */
    fun commandLanguageInstruction(): String {
        val ctx = appContext ?: return ""
        return commandLanguageInstruction(ctx)
    }

    // ------------------------------------------------------------------ 4.3: 호출어 모드 ("노아")

    /** 4.3: 호출어 모드 — 말 앞에 '노아'(또는 Noah·ノア·파일럿·Pilot)가 있을 때만 반응. 기본 꺼짐(OFF). */
    fun isWakeWordMode(context: Context): Boolean =
        prefs(context).getBoolean(KEY_WAKE_WORD_MODE, false)

    fun setWakeWordMode(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_WAKE_WORD_MODE, enabled).apply()
    }

    /**
     * 4.3: 호출어 모드가 켜져 있을 때만 Gemini 시스템 프롬프트에 덧붙이는 지시문.
     * 꺼져 있으면 빈 문자열(추가 지시 없음).
     */
    fun wakeWordInstruction(context: Context): String {
        if (!isWakeWordMode(context)) return ""
        return "Wake-word mode is ON: ONLY execute commands or answer when the user addresses '노아' " +
            "(or 'Noah', 'ノア', '파일럿', 'Pilot'). If the speech does not contain the wake word " +
            "(such as background YouTube dialogue), ignore it silently (`speech: \"\"`, `action: null`)."
    }

    /** Context 없이 부르는 버전 (GeminiClient 전용) */
    fun wakeWordInstruction(): String {
        val ctx = appContext ?: return ""
        return wakeWordInstruction(ctx)
    }

    /** 저장된 키를 마지막 4글자만 보이게 가린 문자열. 키가 없으면 빈 문자열. */
    fun maskedKey(context: Context): String {
        val key = getApiKey(context)
        if (key.isEmpty()) return ""
        val tail = if (key.length > 4) key.takeLast(4) else ""
        return "••••" + tail
    }

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
}
