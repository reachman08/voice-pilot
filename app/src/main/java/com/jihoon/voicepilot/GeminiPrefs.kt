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
    // 0.5.6: 음성으로 대답하기 (기본 꺼짐 — 소리 대신 화면 맨 위 카메라 말풍선으로만 대답)
    private const val KEY_VOICE_REPLY_ENABLED = "voice_reply_enabled"
    // 0.6.5: 주변 소음 · 유튜브 대화 차단 (기본 켜짐) · 호출어("노아")로만 실행 (기본 꺼짐)
    private const val KEY_NOISE_ISOLATION_ENABLED = "noise_isolation_enabled"
    private const val KEY_WAKE_WORD_ONLY_ENABLED = "wake_word_only_enabled"

    // 0.5.4: Groq API 키·모델과 AI 제공자 번갈아 쓰기 설정 (모두 이 기기의 SharedPreferences 에만 저장)
    private const val KEY_GROQ_API_KEY = "groq_api_key"
    private const val KEY_GROQ_MODEL = "groq_model"
    private const val KEY_PROVIDER_MODE = "ai_provider_mode"
    private const val KEY_ALTERNATE_COUNTER = "ai_provider_alternate_counter"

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

    /** 0.5.4: Groq 채팅 기본 모델 (메인 화면 Groq 모델 칸에서 바꿉니다) */
    const val DEFAULT_GROQ_MODEL = "openai/gpt-oss-120b"

    /** 0.5.4: Groq 음성 받아쓰기(Whisper) 모델 */
    const val GROQ_WHISPER_MODEL = "whisper-large-v3-turbo"

    /** 0.5.4: AI 제공자 모드 — 자동 번갈아(Gemini → Groq → …), Gemini 먼저(폴백), Gemini만, Groq만 */
    const val MODE_AUTO_ALTERNATE = "auto_alternate"
    const val MODE_FAILOVER_GEMINI_FIRST = "failover_gemini_first"
    const val MODE_GEMINI_ONLY = "gemini_only"
    const val MODE_GROQ_ONLY = "groq_only"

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

    // ------------------------------------------------------------------ 0.5.4: Groq API

    /** 저장된 Groq API 키. 없으면 빈 문자열. */
    fun getGroqApiKey(context: Context): String =
        prefs(context).getString(KEY_GROQ_API_KEY, "")?.trim() ?: ""

    fun setGroqApiKey(context: Context, apiKey: String) {
        prefs(context).edit().putString(KEY_GROQ_API_KEY, apiKey.trim()).apply()
    }

    /** 저장된 Groq 모델. 비어 있으면 기본 모델 [DEFAULT_GROQ_MODEL]. */
    fun getGroqModel(context: Context): String {
        val saved = prefs(context).getString(KEY_GROQ_MODEL, "")?.trim() ?: ""
        return saved.ifEmpty { DEFAULT_GROQ_MODEL }
    }

    fun setGroqModel(context: Context, model: String) {
        prefs(context).edit().putString(KEY_GROQ_MODEL, model.trim().ifEmpty { DEFAULT_GROQ_MODEL }).apply()
    }

    /** Groq API 키와 모델을 한 번에 저장합니다. */
    fun saveGroq(context: Context, apiKey: String, model: String) {
        prefs(context).edit()
            .putString(KEY_GROQ_API_KEY, apiKey.trim())
            .putString(KEY_GROQ_MODEL, model.trim().ifEmpty { DEFAULT_GROQ_MODEL })
            .apply()
    }

    fun hasGroqApiKey(context: Context): Boolean = getGroqApiKey(context).isNotEmpty()

    /** Gemini 또는 Groq API 키 중 하나라도 저장되어 있는지 */
    fun hasAnyKey(context: Context): Boolean = hasApiKey(context) || hasGroqApiKey(context)

    /** 저장된 Groq 키를 마지막 4글자만 보이게 가린 문자열. 키가 없으면 빈 문자열. */
    fun maskedGroqKey(context: Context): String {
        val key = getGroqApiKey(context)
        if (key.isEmpty()) return ""
        val tail = if (key.length > 4) key.takeLast(4) else ""
        return "••••" + tail
    }

    // ------------------------------------------------------------------ 0.5.4: AI 제공자 모드

    /** 저장된 AI 제공자 모드. 기본은 자동 번갈아(AUTO_ALTERNATE). */
    fun getProviderMode(context: Context): String {
        val saved = prefs(context).getString(KEY_PROVIDER_MODE, MODE_AUTO_ALTERNATE)?.trim() ?: MODE_AUTO_ALTERNATE
        return when (saved) {
            MODE_AUTO_ALTERNATE, MODE_FAILOVER_GEMINI_FIRST, MODE_GEMINI_ONLY, MODE_GROQ_ONLY -> saved
            else -> MODE_AUTO_ALTERNATE
        }
    }

    fun setProviderMode(context: Context, mode: String) {
        val clean = when (mode) {
            MODE_AUTO_ALTERNATE, MODE_FAILOVER_GEMINI_FIRST, MODE_GEMINI_ONLY, MODE_GROQ_ONLY -> mode
            else -> MODE_AUTO_ALTERNATE
        }
        prefs(context).edit().putString(KEY_PROVIDER_MODE, clean).apply()
    }

    /**
     * 0.5.4: 자동 번갈아 모드의 턴 카운터.
     * 이번 턴을 Groq 로 시작해야 하면 true 를 돌려주고, 호출할 때마다 카운터를 1 늘립니다.
     * (첫 턴은 Gemini, 다음 턴은 Groq, 그다음은 다시 Gemini …)
     */
    fun consumeAlternateStartsGroq(context: Context): Boolean {
        val p = prefs(context)
        val turn = p.getInt(KEY_ALTERNATE_COUNTER, 0)
        p.edit().putInt(KEY_ALTERNATE_COUNTER, turn + 1).apply()
        return turn % 2 == 1
    }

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
     * 0.6.0: "auto" 일 때도 빈 문자열 대신 다국어(한국어·일본어·영어·중국어·스페인어 등 + 섞인 말) 규칙을 돌려줍니다.
     *        명시 언어(ko/ja/en)에서도 다른 언어·섞인 말이 섞인 짧은 명령은 알아듣고 실행하도록 넓혔습니다.
     */
    fun commandLanguageInstruction(context: Context): String {
        val label = when (getCommandLanguage(context)) {
            LANG_KO -> "Korean (ko)"
            LANG_JA -> "Japanese (ja)"
            LANG_EN -> "English (en)"
            else -> return "LANGUAGE RULE (multilingual auto): The user may speak ANY language — Korean, Japanese, " +
                "English, Chinese, Spanish, French, German, etc. — or a mix of languages (for example Konglish or " +
                "Japanglish). Always write what the user actually said in \"heard\" in its original language, run the " +
                "matching command in \"actions\" when it is a request, and write \"speech\" and \"lang\" in the SAME " +
                "language the user actually spoke (for example if the user spoke Japanese, answer in Japanese — do not " +
                "default to Korean). NEVER discard or ignore a command just because it is in another language. Even " +
                "while YouTube or other media is playing, if the user says a request (any language, any volume), " +
                "recognize and act on it. If the words are unclear or ambiguous, reply briefly asking to say it again " +
                "in the user's language instead of staying silent. Set \"speech\" to an empty string ONLY when the " +
                "audio is pure noise or clearly background video/YouTube dialogue with no request addressed to the " +
                "assistant."
        }
        return "LANGUAGE RULE: The user usually speaks $label, but short commands, app names and mixed-language " +
            "words may also appear in other languages (Korean, Japanese, English, Chinese, Spanish, etc.) — " +
            "always understand and act on them, and answer in the language the user actually spoke. Ignore only " +
            "background media/YouTube dialogue that has no request addressed to the assistant (or pure noise) — " +
            "for that, leave \"heard\" empty and stay silent. NEVER stay silent when you " +
            "hear ANY speech in $label or any directed request, even if it is faint, short or unclear: always write what " +
            "you heard in \"heard\", run the matching command in \"actions\" if it is a request, and put a short reply in " +
            "\"speech\". If the words are unclear or ambiguous, do NOT set \"speech\" to an empty string — " +
            "reply briefly asking to say it again (for example \"잘 못 들었어요, 한 번만 다시 말씀해 주세요\" in Korean, " +
            "\"よく聞き取れませんでした。もう一度お願いします\" in Japanese, \"I didn't catch that, please say it again\" " +
            "in English). Set \"speech\" to an empty string \"\" ONLY when the audio contains only background " +
            "video/YouTube dialogue in another language or pure noise — never when $label speech or any spoken " +
            "request is present."
    }

    /** Context 없이 부르는 버전 (GeminiClient 전용) */
    fun commandLanguageInstruction(): String {
        val ctx = appContext ?: return ""
        return commandLanguageInstruction(ctx)
    }

    // ------------------------------------------------------------------ 0.5.6: 음성으로 대답하기 (기본 OFF)

    /**
     * 0.5.6: TTS 로 소리 내어 대답할지 여부. 기본값은 false(꺼짐) — 주변에 피해를 주지 않도록
     * 카메라 펀치홀 아래 다이나믹 아일랜드 말풍선으로만 글로 대답합니다.
     */
    fun isVoiceReplyEnabled(context: Context): Boolean =
        prefs(context).getBoolean(KEY_VOICE_REPLY_ENABLED, false)

    fun setVoiceReplyEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_VOICE_REPLY_ENABLED, enabled).apply()
    }

    /** Context 없이 부르는 버전 (TtsSpeaker 전용). 앱 Context 가 없으면 안전하게 false. */
    fun isVoiceReplyEnabled(): Boolean {
        val ctx = appContext ?: return false
        return isVoiceReplyEnabled(ctx)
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
     * 0.6.5: 새 "호출어(\"노아\")로만 실행" 설정도 같은 지시를 씁니다.
     */
    fun wakeWordInstruction(context: Context): String {
        if (!isWakeWordMode(context) && !isWakeWordOnlyEnabled(context)) return ""
        return "Wake-word mode is ON: ONLY execute commands or answer when the user addresses '다온' " +
            "(or 'Daon', '다온아', '헤이 다온', 'Hey Daon', 'ダオン', or the old wake words '노아', '노아야', " +
            "'헤이 노아', 'Noah', 'Hey Noah', 'ノア', 'ねえノア', 'ノアボイス'). If the speech does not contain the wake word " +
            "(such as background YouTube dialogue), ignore it silently (`speech: \"\"`, `action: null`)."
    }

    // ------------------------------------------------------------------ 0.6.5: 소음 · 유튜브 대화 차단 센서

    /**
     * 0.6.5: "주변 소음 · 유튜브 대화 차단" — 기본값 true(켜짐).
     * 켜면 하드웨어 NS(소음 억제)·AEC(에코 제거), 적응형 소음 바닥 임계값, 근접 발화 게이트,
     * 유튜브·미디어 대사 필터가 함께 동작합니다.
     */
    fun isNoiseIsolationEnabled(context: Context): Boolean =
        prefs(context).getBoolean(KEY_NOISE_ISOLATION_ENABLED, true)

    fun setNoiseIsolationEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_NOISE_ISOLATION_ENABLED, enabled).apply()
    }

    /** Context 없이 부르는 버전 (VAD 루프 전용). 앱 Context 가 없으면 기본값 true. */
    fun isNoiseIsolationEnabled(): Boolean {
        val ctx = appContext ?: return true
        return isNoiseIsolationEnabled(ctx)
    }

    /**
     * 0.6.5: "호출어(\"다온\")로만 실행" — 기본값 false(꺼짐).
     * 켜면 미디어가 재생 중이지 않아도 말 맨 앞에 호출어(다온·Daon·ダオン, 예전 호출어 노아·Noah·ノア …)가 있는 명령만 실행합니다.
     * (알려진 단일 기기·미디어 명령은 호출어 없이도 즉시 실행됩니다)
     */
    fun isWakeWordOnlyEnabled(context: Context): Boolean =
        prefs(context).getBoolean(KEY_WAKE_WORD_ONLY_ENABLED, false)

    fun setWakeWordOnlyEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_WAKE_WORD_ONLY_ENABLED, enabled).apply()
    }

    /** Context 없이 부르는 버전. 앱 Context 가 없으면 기본값 false. */
    fun isWakeWordOnlyEnabled(): Boolean {
        val ctx = appContext ?: return false
        return isWakeWordOnlyEnabled(ctx)
    }

    /** 0.6.5: 소음·유튜브 대화 차단이 켜져 있을 때 AI 프롬프트에 덧붙이는 지시문. */
    fun noiseIsolationInstruction(context: Context): String {
        if (!isNoiseIsolationEnabled(context)) return ""
        return "AMBIENT NOISE / MEDIA-DIALOGUE ISOLATION IS ON: only respond to the user's near-field voice " +
            "(a person speaking directly to the phone). Distant TV, fan noise or YouTube/video dialogue is NOT " +
            "a request — never act on it. Short known device commands (재생, 일시정지, 멈춰, 뒤로 가, 스킵, 다음 곡, " +
            "이전 곡 …) and speech that starts with the wake word ('다온', '다온아', '헤이 다온', 'Daon', 'Hey Daon', " +
            "'ダオン', or the old '노아', '노아야', '헤이 노아', 'Noah', 'Hey Noah', 'ノア', 'ねえノア') are always for you and must be executed."
    }

    /** Context 없이 부르는 버전 (GeminiClient 전용) */
    fun noiseIsolationInstruction(): String {
        val ctx = appContext ?: return ""
        return noiseIsolationInstruction(ctx)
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
