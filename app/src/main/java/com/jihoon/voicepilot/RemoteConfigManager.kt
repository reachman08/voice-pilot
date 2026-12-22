package com.jihoon.voicepilot

import android.content.Context
import android.os.Handler
import android.os.Looper
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * VoicePilot 4.2: 원격 두뇌 규칙 & 설정 관리자.
 *
 * GitHub 저장소의 releases/config.json (수 KB짜리 작은 JSON 하나)을 앱 시작 시와
 * "업데이트 & 규칙 확인" 버튼을 눌렀을 때 가져와 SharedPreferences 에 캐시합니다.
 *
 *  - latestVersionCode / latestVersionName / apkUrl / releaseNotes → 앱 안 새 버전 확인 (AppUpdater·MainActivity)
 *  - extraPromptRules  → GeminiClient(3단계 REST)·GeminiLiveClient(4단계 Live) 시스템 프롬프트 끝에 덧붙이는 최신 규칙
 *  - extraAppAliases   → ActionExecutor.launchAppByNameOrPackage 가 함께 보는 앱 이름 → 패키지명 별칭
 *  - vadMinRms, vadSilenceMs → 사용자가 민감도를 직접 고르지 않았을 때 적용하는 VAD 기본값
 *  - fallbackModels (0.5.1) → 기본 모델이 503/429/타임아웃 등으로 실패할 때 순서대로 시도할 예비 모델 목록
 *
 * 오프라인·실패·JSON 오류가 나도 앱은 죽지 않고 "기존 캐시 → 내장 기본값" 순서로 안전하게 폴백합니다.
 */
object RemoteConfigManager {

    /** releases/config.json 주소 (GitHub main 브랜치) */
    const val CONFIG_URL =
        "https://raw.githubusercontent.com/reachman08/voice-pilot/main/releases/config.json"

    /** config.json 의 apkUrl 이 비어 있을 때 대신 쓰는 주소 */
    const val APK_FALLBACK_URL =
        "https://github.com/reachman08/voice-pilot/raw/main/releases/VoicePilot-app-debug.apk"

    private const val PREFS_NAME = "voicepilot_remote_config"
    private const val KEY_CONFIG_JSON = "config_json"
    private const val KEY_LAST_FETCH_MS = "last_fetch_ms"
    private const val KEY_VAD_SENSITIVITY = "vad_sensitivity"

    private const val CONNECT_TIMEOUT_MS = 8_000
    private const val READ_TIMEOUT_MS = 8_000
    private const val MAX_CONFIG_BYTES = 64 * 1024

    /** 내장 VAD 기본값 (원격 값도, 사용자의 직접 선택도 없을 때) */
    const val DEFAULT_VAD_MIN_RMS = 120.0 // 0.5.3: 220 → 120 (보통 거리 목소리도 넘게)
    const val DEFAULT_VAD_NOISE_FACTOR = 1.65 // 0.5.3: 2.0 → 1.65
    const val DEFAULT_VAD_SILENCE_MS = 500 // 0.6.4: 1200 → 500 (말이 끝나면 0.5초 무음에 바로 전송 · 원격 vadSilenceMs/민감도 설정이 있으면 그 값을 씁니다)

    /** 0.5.1: 예비 모델 기본 목록 (config.json 의 fallbackModels 가 없거나 비었을 때) */
    val DEFAULT_FALLBACK_MODELS: List<String> = listOf(
        "gemini-2.5-flash",
        "gemini-3.5-flash",
        "gemini-flash-latest"
    )

    /** 사용자가 직접 고른 음성 민감도 값 (SharedPreferences 에 저장되는 문자열) */
    const val SENSITIVITY_LOW = "low"
    const val SENSITIVITY_NORMAL = "normal"
    const val SENSITIVITY_HIGH = "high"

    /** config.json 을 해석한 결과. 필드가 없으면 기본값을 씁니다. */
    data class Config(
        val latestVersionCode: Int = 0,
        val latestVersionName: String = "",
        val apkUrl: String = "",
        val releaseNotes: String = "",
        val extraPromptRules: String = "",
        val extraAppAliases: Map<String, String> = emptyMap(),
        val vadMinRms: Double? = null,
        val vadSilenceMs: Int? = null,
        val fallbackModels: List<String> = RemoteConfigManager.DEFAULT_FALLBACK_MODELS
    )

    /** 원격 설정 갱신 결과 */
    data class RefreshResult(
        val ok: Boolean,
        val config: Config,
        val error: String? = null
    )

    /** 지금 이 기기에 적용할 VAD 값 */
    data class VadParams(
        val minRms: Double,
        val noiseFactor: Double,
        val endSilenceMs: Int,
        /** true = 사용자가 직접 고른 민감도, false = 원격 기본값(또는 내장 기본값) */
        val manual: Boolean
    )

    private val mainHandler = Handler(Looper.getMainLooper())

    @Volatile
    private var appContext: Context? = null

    @Volatile
    private var cached: Config? = null

    /** MainActivity·FloatingOverlayService 처럼 Context 가 있는 곳에서 한 번 불러 주면 됩니다. */
    fun init(context: Context) {
        val app = context.applicationContext
        appContext = app
        if (cached == null) {
            cached = parseConfig(readRaw(app))
        }
    }

    /** Context 를 넘기면 필요할 때 SharedPreferences 캐시에서 읽어 옵니다. */
    fun get(context: Context): Config {
        init(context)
        return cached ?: Config()
    }

    /** Context 없이 이미 불러 둔 캐시만 읽습니다 (GeminiClient 등). */
    fun get(): Config = cached ?: Config()

    /** 마지막으로 원격 설정을 받아 온 시각(ms). 받은 적 없으면 0. */
    fun lastFetchMs(context: Context): Long =
        prefs(context).getLong(KEY_LAST_FETCH_MS, 0L)

    fun extraPromptRules(context: Context): String = get(context).extraPromptRules

    fun extraPromptRules(): String = get().extraPromptRules

    /**
     * 4.3: 시스템 프롬프트에 덧붙일 추가 규칙.
     * 0.4.2 시절 캐시에 남아 있을 수 있는 "volume(음량)은 할 수 없다"는 모순된 규칙 줄을 걸러 냅니다.
     * (이제 volume_up / volume_down / volume_mute 액션이 있으므로 그 규칙은 더 이상 맞지 않습니다)
     */
    fun extraPromptRulesForPrompt(context: Context): String = filterLegacyRules(extraPromptRules(context))

    fun extraPromptRulesForPrompt(): String = filterLegacyRules(extraPromptRules())

    private fun filterLegacyRules(raw: String): String {
        if (raw.isEmpty()) return ""
        return raw.lineSequence().filterNot { line ->
            val lower = line.lowercase()
            val oldVolume = lower.contains("volume") &&
                (lower.contains("cannot") || lower.contains("no action") || lower.contains("action null"))
            // 5.0: 0.4.x 캐시에 남아 있는 "Wi-Fi·Bluetooth·밝기 같은 설정은 할 수 없다"는 옛 규칙 줄을 걸러 냅니다.
            // (이제 open_settings 액션으로 설정 화면을 바로 열 수 있으므로 더 이상 맞지 않습니다)
            val oldSettings = (lower.contains("wi-fi") || lower.contains("bluetooth") || lower.contains("brightness")) &&
                (lower.contains("no action") || lower.contains("cannot") || lower.contains("action null"))
            oldVolume || oldSettings
        }.joinToString("\n").trim()
    }

    fun extraAppAliases(context: Context): Map<String, String> = get(context).extraAppAliases

    /** 0.5.1: 예비 모델 목록 (원격 설정 → 내장 기본 목록 순서) */
    fun fallbackModels(context: Context): List<String> =
        get(context).fallbackModels.ifEmpty { DEFAULT_FALLBACK_MODELS }

    /** Context 없이 부르는 버전 (GeminiClient 전용) */
    fun fallbackModels(): List<String> =
        get().fallbackModels.ifEmpty { DEFAULT_FALLBACK_MODELS }

    /**
     * 인터넷에서 config.json 을 다시 받아와 SharedPreferences 에 저장합니다.
     * 결과는 메인 스레드의 [callback] 으로 돌려줍니다. 실패해도 기존 캐시는 그대로 남습니다.
     */
    fun refreshAsync(context: Context, callback: ((RefreshResult) -> Unit)? = null) {
        val app = context.applicationContext
        init(app)
        val thread = Thread({
            val result = try {
                fetchAndSave(app)
            } catch (e: Exception) {
                RefreshResult(false, get(app), e.message ?: e.javaClass.simpleName)
            }
            mainHandler.post { callback?.invoke(result) }
        }, "VoicePilotRemoteConfig")
        thread.isDaemon = true
        thread.start()
    }

    // ------------------------------------------------------------------ 다운로드

    private fun fetchAndSave(app: Context): RefreshResult {
        var currentUrl = CONFIG_URL
        var connection: HttpURLConnection? = null
        try {
            var hops = 0
            while (true) {
                connection = (URL(currentUrl).openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"
                    connectTimeout = CONNECT_TIMEOUT_MS
                    readTimeout = READ_TIMEOUT_MS
                    instanceFollowRedirects = false
                    setRequestProperty("Accept", "application/json")
                    setRequestProperty("Cache-Control", "no-cache")
                    setRequestProperty("User-Agent", "VoicePilot-Android")
                }
                val code = connection.responseCode
                if (code in 300..399 && hops < 5) {
                    val location = connection.getHeaderField("Location")
                    connection.disconnect()
                    if (location.isNullOrBlank()) {
                        return RefreshResult(false, get(app), "HTTP $code (no redirect location)")
                    }
                    currentUrl = URL(URL(currentUrl), location).toString()
                    hops++
                    continue
                }
                if (code !in 200..299) {
                    connection.disconnect()
                    return RefreshResult(false, get(app), "HTTP $code")
                }
                val text = readLimited(connection)
                connection.disconnect()

                if (!isPlausibleConfig(text)) {
                    return RefreshResult(false, get(app), "invalid config JSON")
                }
                val parsed = parseConfig(text)
                prefs(app).edit()
                    .putString(KEY_CONFIG_JSON, text)
                    .putLong(KEY_LAST_FETCH_MS, System.currentTimeMillis())
                    .apply()
                cached = parsed
                return RefreshResult(true, parsed)
            }
        } catch (e: Exception) {
            return RefreshResult(false, get(app), e.message ?: e.javaClass.simpleName)
        } finally {
            try {
                connection?.disconnect()
            } catch (e: Exception) {
                // 무시합니다.
            }
        }
    }

    private fun readLimited(connection: HttpURLConnection): String {
        connection.inputStream.bufferedReader(Charsets.UTF_8).use { reader ->
            val sb = StringBuilder()
            val buf = CharArray(2048)
            while (sb.length <= MAX_CONFIG_BYTES) {
                val n = reader.read(buf)
                if (n < 0) break
                sb.append(buf, 0, n)
            }
            return sb.toString()
        }
    }

    private fun isPlausibleConfig(raw: String): Boolean {
        return try {
            val obj = JSONObject(raw)
            obj.has("latestVersionCode") || obj.has("latestVersionName") ||
                obj.has("extraPromptRules") || obj.has("extraAppAliases") || obj.has("apkUrl") ||
                obj.has("fallbackModels")
        } catch (e: Exception) {
            false
        }
    }

    private fun parseConfig(raw: String?): Config {
        if (raw.isNullOrBlank()) return Config()
        return try {
            val obj = JSONObject(raw)
            val aliases = LinkedHashMap<String, String>()
            val aliasObj = obj.optJSONObject("extraAppAliases")
            if (aliasObj != null) {
                val keys = aliasObj.keys()
                while (keys.hasNext()) {
                    val key = keys.next()
                    val name = key.trim()
                    val pkg = aliasObj.optString(key, "").trim()
                    if (name.isNotEmpty() && pkg.isNotEmpty()) aliases[name] = pkg
                }
            }
            val minRms = obj.optDouble("vadMinRms", Double.NaN)
            val silence = obj.optInt("vadSilenceMs", -1)
            // 0.5.1: 예비 모델 순서 (fallbackModels 배열). 비었으면 내장 기본 목록을 씁니다.
            val fallback = ArrayList<String>()
            val fallbackSet = HashSet<String>()
            val fallbackArray = obj.optJSONArray("fallbackModels")
            if (fallbackArray != null) {
                for (i in 0 until fallbackArray.length()) {
                    val name = fallbackArray.optString(i, "").trim()
                        .removePrefix("models/").trimStart('/')
                    if (name.isNotEmpty() && fallbackSet.add(name.lowercase())) fallback.add(name)
                }
            }
            Config(
                latestVersionCode = obj.optInt("latestVersionCode", 0),
                latestVersionName = obj.optString("latestVersionName", "").trim(),
                apkUrl = obj.optString("apkUrl", "").trim(),
                releaseNotes = obj.optString("releaseNotes", "").trim(),
                extraPromptRules = obj.optString("extraPromptRules", "").trim(),
                extraAppAliases = aliases,
                vadMinRms = if (minRms.isFinite() && minRms > 0 && minRms < 5000) minRms else null,
                vadSilenceMs = if (silence in 300..4000) silence else null,
                fallbackModels = if (fallback.isNotEmpty()) fallback else DEFAULT_FALLBACK_MODELS
            )
        } catch (e: Exception) {
            Config()
        }
    }

    // ------------------------------------------------------------------ 음성 민감도

    /** 저장된 사용자 선택: ""(고른 적 없음) / "low" / "normal" / "high" */
    fun userSensitivity(context: Context): String =
        prefs(context).getString(KEY_VAD_SENSITIVITY, "")?.trim() ?: ""

    fun setUserSensitivity(context: Context, value: String) {
        val clean = when (value) {
            SENSITIVITY_LOW, SENSITIVITY_NORMAL, SENSITIVITY_HIGH -> value
            else -> ""
        }
        prefs(context).edit().putString(KEY_VAD_SENSITIVITY, clean).apply()
    }

    /**
     * 지금 적용할 VAD 값.
     * 사용자가 직접 고른 민감도(낮음/보통/높음) → 원격 기본값(vadMinRms·vadSilenceMs) → 내장 기본값 순서.
     */
    fun effectiveVadParams(context: Context): VadParams {
        when (userSensitivity(context)) {
            SENSITIVITY_LOW -> return VadParams(
                minRms = 280.0, // 0.5.3: 700 → 280
                noiseFactor = 2.2, // 0.5.3: 3.6 → 2.2
                endSilenceMs = 1200, // 0.6.4: 1400 → 1200 (기본 500보다 느긋하게)
                manual = true
            )
            SENSITIVITY_HIGH -> return VadParams(
                minRms = 70.0, // 0.5.3: 110 → 70 (작은 목소리도 민감하게)
                noiseFactor = 1.45, // 0.5.3: 1.7 → 1.45
                endSilenceMs = 400, // 0.6.4: 1000 → 400 (기본 500보다 한 박자 빠르게)
                manual = true
            )
            SENSITIVITY_NORMAL -> return VadParams(
                minRms = DEFAULT_VAD_MIN_RMS,
                noiseFactor = DEFAULT_VAD_NOISE_FACTOR,
                endSilenceMs = DEFAULT_VAD_SILENCE_MS,
                manual = true
            )
        }
        val cfg = get(context)
        return VadParams(
            minRms = cfg.vadMinRms ?: DEFAULT_VAD_MIN_RMS,
            noiseFactor = DEFAULT_VAD_NOISE_FACTOR,
            endSilenceMs = cfg.vadSilenceMs ?: DEFAULT_VAD_SILENCE_MS,
            manual = false
        )
    }

    private fun readRaw(context: Context): String? =
        prefs(context).getString(KEY_CONFIG_JSON, null)

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
}
