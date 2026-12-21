package com.jihoon.voicepilot

import android.content.Context

/**
 * VoicePilot 3단계: Gemini API 키와 모델 이름을 이 기기의 SharedPreferences 에만 저장합니다.
 *
 * - API 키는 코드에 하드코딩하지 않고, 사용자가 메인 화면의 입력칸에 넣은 값을 여기에 저장합니다.
 * - 모델을 비워 두면 기본값 [DEFAULT_MODEL] 을 씁니다.
 * - 4단계: 핸즈프리 Live WebSocket 에 쓸 Live 모델도 따로 저장합니다. (비어 있으면 [DEFAULT_LIVE_MODEL])
 * - 화면에 보여 줄 때는 [maskedKey] 로 마지막 4글자만 보여 줍니다.
 */
object GeminiPrefs {

    private const val PREFS_NAME = "voicepilot_gemini_prefs"
    private const val KEY_API_KEY = "gemini_api_key"
    private const val KEY_MODEL = "gemini_model"
    private const val KEY_LIVE_MODEL = "gemini_live_model"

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
