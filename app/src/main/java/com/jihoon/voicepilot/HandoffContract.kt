package com.jihoon.voicepilot

/**
 * DaonVoice 0.7.0: KaiVoice → DaonVoice 인계 계약 v1 (NOAHVOICE-2, 2026-12-24 3자 토론)
 *
 * - Intent action: `com.jihoon.voicepilot.action.HANDOFF` (패키지 `com.jihoon.voicepilot` 유지)
 * - 보낼 수 있는 앱 allowlist: `com.kaivoice.app`
 * - 필수 extras
 *     `app_name`   (String)                 — 실패한 앱 이름 (예: "KaiVoice")
 *     `reason`     (String)                 — "인식 실패" / "매칭 실패" / "오류"
 *     `heard_text` (String, trim 후 ≤ 200자) — 들린 말
 * - 선택 extras
 *     `timestamp_ms` (Long)   — 있으면 지금과 5초 이내일 때만 받습니다.
 *     `lang`         (String) — ko / ja / en / auto (없으면 auto)
 *     `handoff_id`   (String) — 최근 64개 LRU 로 같은 인계의 무한 왕복(루프)을 막습니다.
 * - 쿨다운: 받아들인 인계 뒤 5초 동안은 다음 인계를 받지 않습니다.
 *
 * 이 파일은 **순수 Kotlin** 입니다(안드로이드 import 없음). 그래서 JVM 단위 테스트로 그대로 검사합니다.
 */
object HandoffContract {

    const val ACTION = "com.jihoon.voicepilot.action.HANDOFF"
    const val TARGET_PACKAGE = "com.jihoon.voicepilot"

    const val EXTRA_APP_NAME = "app_name"
    const val EXTRA_REASON = "reason"
    const val EXTRA_HEARD_TEXT = "heard_text"
    const val EXTRA_TIMESTAMP_MS = "timestamp_ms"
    const val EXTRA_LANG = "lang"
    const val EXTRA_HANDOFF_ID = "handoff_id"

    /** 인계를 보낼 수 있는 앱(패키지) allowlist */
    val ALLOWED_SENDER_PACKAGES: Set<String> = setOf("com.kaivoice.app")

    const val REASON_RECOGNITION_FAILED = "인식 실패"
    const val REASON_MATCH_FAILED = "매칭 실패"
    const val REASON_ERROR = "오류"
    val ALLOWED_REASONS: Set<String> = setOf(
        REASON_RECOGNITION_FAILED,
        REASON_MATCH_FAILED,
        REASON_ERROR
    )

    const val LANG_AUTO = "auto"
    const val LANG_KO = "ko"
    const val LANG_JA = "ja"
    const val LANG_EN = "en"
    val ALLOWED_LANGS: Set<String> = setOf(LANG_KO, LANG_JA, LANG_EN, LANG_AUTO)

    const val MAX_APP_NAME_CHARS = 100
    const val MAX_HEARD_TEXT_CHARS = 200
    const val MAX_HANDOFF_ID_CHARS = 128
    const val FRESHNESS_WINDOW_MS = 5_000L
    const val COOLDOWN_MS = 5_000L
    const val MAX_RECENT_IDS = 64

    /** 검사를 통과한 인계 한 건 */
    data class Request(
        val appName: String,
        val reason: String,
        val heardText: String,
        val timestampMs: Long?,
        val lang: String,
        val handoffId: String?
    )

    /** 검사·가드 결과 */
    sealed class Result {
        data class Accepted(val request: Request) : Result()
        data class Rejected(val code: String, val detail: String) : Result()
    }

    /** 패키지 이름이 allowlist(`com.kaivoice.app`)에 있는지 */
    fun isAllowedSenderPackage(pkg: String?): Boolean = pkg != null && pkg in ALLOWED_SENDER_PACKAGES

    /**
     * trim 한 글자를 [max] 자 이하로 자릅니다. 이모지 같은 서로게이트 쌍 한가운데에서
     * 잘리지 않도록 마지막 글자가 고반쪽(high surrogate)이면 그 한 글자를 덜 남깁니다.
     */
    internal fun capChars(raw: String, max: Int): String {
        if (max <= 0) return ""
        if (raw.length <= max) return raw
        var end = max
        if (raw[end - 1].isHighSurrogate()) end--
        return raw.substring(0, end)
    }

    /**
     * extras 값만으로 계약을 검사합니다. (보낸 앱 확인은 [HandoffReceiver] 가 한다)
     * @return [Result.Accepted] 또는 [Result.Rejected](code, detail)
     */
    fun validate(
        appName: String?,
        reason: String?,
        heardText: String?,
        timestampMs: Long? = null,
        lang: String? = null,
        handoffId: String? = null,
        nowMs: Long = System.currentTimeMillis()
    ): Result {
        if (appName == null) {
            return Result.Rejected("missing_app_name", "app_name extra is required")
        }
        val cleanApp = capChars(appName.trim(), MAX_APP_NAME_CHARS)
        if (cleanApp.isEmpty()) {
            return Result.Rejected("missing_app_name", "app_name is blank")
        }

        if (reason == null) {
            return Result.Rejected("missing_reason", "reason extra is required")
        }
        val cleanReason = reason.trim()
        if (cleanReason.isEmpty()) {
            return Result.Rejected("missing_reason", "reason is blank")
        }
        if (cleanReason !in ALLOWED_REASONS) {
            return Result.Rejected("invalid_reason", "reason must be one of $ALLOWED_REASONS")
        }

        if (heardText == null) {
            return Result.Rejected("missing_heard_text", "heard_text extra is required")
        }
        val cleanHeard = capChars(heardText.trim(), MAX_HEARD_TEXT_CHARS)
        if (cleanHeard.isEmpty() && cleanReason != REASON_RECOGNITION_FAILED) {
            // "인식 실패"일 때만 들린 말이 비어 있을 수 있습니다.
            return Result.Rejected("empty_heard_text", "heard_text is empty for reason '$cleanReason'")
        }

        if (timestampMs != null) {
            if (timestampMs - nowMs > FRESHNESS_WINDOW_MS) {
                return Result.Rejected("future_timestamp", "timestamp_ms is more than 5s in the future")
            }
            if (nowMs - timestampMs > FRESHNESS_WINDOW_MS) {
                return Result.Rejected("stale_timestamp", "timestamp_ms is older than 5s")
            }
        }

        val cleanLang = (lang ?: LANG_AUTO).trim().lowercase()
        if (cleanLang !in ALLOWED_LANGS) {
            return Result.Rejected("invalid_lang", "lang must be one of $ALLOWED_LANGS")
        }

        var cleanId: String? = null
        if (handoffId != null) {
            val id = handoffId.trim()
            if (id.isNotEmpty()) {
                if (id.length > MAX_HANDOFF_ID_CHARS) {
                    return Result.Rejected("invalid_handoff_id", "handoff_id is longer than $MAX_HANDOFF_ID_CHARS chars")
                }
                cleanId = id
            }
        }

        return Result.Accepted(
            Request(
                appName = cleanApp,
                reason = cleanReason,
                heardText = cleanHeard,
                timestampMs = timestampMs,
                lang = cleanLang,
                handoffId = cleanId
            )
        )
    }
}

/**
 * DaonVoice 0.7.0: 인계 수신 가드 — 5초 쿨다운 + 최근 64개 `handoff_id` LRU 루프 방지.
 * 순수 Kotlin 이라 JVM 단위 테스트에서 시각([nowMs])을 직접 넣어 검사합니다.
 */
class HandoffGuard(
    private val nowProvider: () -> Long = { System.currentTimeMillis() }
) {
    private var lastAcceptedAtMs: Long? = null
    private val recentIds = LinkedHashSet<String>()

    /** extras 검사([HandoffContract.validate]) → 쿨다운·루프 가드까지 한 번에 처리 */
    fun process(
        appName: String?,
        reason: String?,
        heardText: String?,
        timestampMs: Long? = null,
        lang: String? = null,
        handoffId: String? = null,
        nowMs: Long = nowProvider()
    ): HandoffContract.Result {
        val validated = HandoffContract.validate(
            appName = appName,
            reason = reason,
            heardText = heardText,
            timestampMs = timestampMs,
            lang = lang,
            handoffId = handoffId,
            nowMs = nowMs
        )
        return guard(validated, nowMs)
    }

    /** 이미 검사한 결과에 쿨다운·루프 가드를 적용합니다. 통과한 인계는 시각과 id 를 기억합니다. */
    fun guard(validated: HandoffContract.Result, nowMs: Long = nowProvider()): HandoffContract.Result {
        if (validated is HandoffContract.Result.Rejected) return validated
        val request = (validated as HandoffContract.Result.Accepted).request

        val id = request.handoffId
        if (id != null && recentIds.contains(id)) {
            return HandoffContract.Result.Rejected(
                "duplicate_handoff_id",
                "handoff_id was already handled (loop guard, last ${HandoffContract.MAX_RECENT_IDS})"
            )
        }

        val last = lastAcceptedAtMs
        if (last != null && nowMs - last < HandoffContract.COOLDOWN_MS) {
            val remaining = HandoffContract.COOLDOWN_MS - (nowMs - last)
            return HandoffContract.Result.Rejected("cooldown", "cooldown active, ${remaining}ms remaining")
        }

        lastAcceptedAtMs = nowMs
        if (id != null) {
            recentIds.add(id)
            while (recentIds.size > HandoffContract.MAX_RECENT_IDS) {
                val oldest = recentIds.first()
                recentIds.remove(oldest)
            }
        }
        return validated
    }

    /** 기억하고 있는 최근 handoff_id 개수 (최대 64) */
    fun recentIdCount(): Int = recentIds.size

    /** 테스트·디버그용 초기화 */
    fun reset() {
        lastAcceptedAtMs = null
        recentIds.clear()
    }
}
