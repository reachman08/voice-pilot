package com.jihoon.voicepilot

/**
 * NoahVoice 0.6.5: 적응형 소음 바닥 · 근접 발화 게이트 (순수 Kotlin 계산 — 안드로이드 의존 없음).
 *
 *  - [effectiveThreshold] : 주변 소음 바닥(noise floor)에서 동적 발화 임계값을 계산합니다.
 *    차단이 켜져 있으면 `max(기본 임계값, noise floor × 배수)` 로 올리고, 미디어(유튜브 등)가
 *    재생 중이면 배수를 더 높여 **멀리서 나는 스피커 소리는 못 넘고 가까운 내 목소리만 넘도록** 합니다.
 *  - [evaluate] : 녹음된 한 발화의 프레임별 RMS(30ms)를 보고
 *    · 평평한 팬·에어컨·모터 소리(기복이 거의 없음, crest = peak/mean 이 낮음) → FLAT_HUM
 *    · 똑똑/쿵 하고 짧게 튀는 소리(임계값을 넘은 프레임이 2개 이하 = 60ms 이하) → TRANSIENT_CLICK
 *    로 판단해 버립니다. (Whisper 호출 전에 걸러 내는 1차 방어선)
 */
object AmbientSpeechGate {

    /** 프레임 판정 결과 */
    enum class Verdict { ACCEPT, FLAT_HUM, TRANSIENT_CLICK, TOO_SHORT }

    /** 미디어(유튜브) 재생 중 노이즈 바닥 배수 (0.7.1: 2.2 → 1.9 — 조용한 한국어 목소리가 묻히지 않게 완화) */
    const val MEDIA_NOISE_MULTIPLIER = 1.9

    /** 미디어가 없을 때 배수 (0.7.1: 1.65 → 1.55 — 작은 목소리를 덜 깎아내도록 완화) */
    const val AMBIENT_NOISE_MULTIPLIER = 1.55

    /** 평평한 소리 판정 crest(peak/mean) 기준 — 이보다 낮으면 기복 없는 팬·모터 소리로 봅니다. (0.7.1: 1.35 → 1.25) */
    const val FLAT_HUM_CREST = 1.25

    /** 0.7.1: 짧은 클릭·충격음 판정 — 피크가 임계값의 이 배수 이상이면 짧아도 충격음으로 봅니다. */
    const val TRANSIENT_CLICK_PEAK_RATIO = 3.0

    /** 0.7.1: 이 프레임 수(30ms×6 = 180ms) 이하의 아주 짧은 소리만 충격음 후보로 봅니다. */
    const val TRANSIENT_CLICK_MAX_FRAMES = 6

    /** 0.7.1: VAD 루프가 소리를 버린 이유 코드 (로그·진단 표시용) */
    const val REASON_FLAT_HUM = "FLAT_HUM"
    const val REASON_TRANSIENT_CLICK = "TRANSIENT_CLICK"
    const val REASON_TOO_SHORT = "TOO_SHORT"

    /**
     * 동적 발화 임계값.
     * 차단이 꺼져 있으면 [baseThreshold] 그대로, 켜져 있으면 `max(baseThreshold, floorRms × 배수)`.
     */
    fun effectiveThreshold(
        baseThreshold: Double,
        floorRms: Double,
        mediaActive: Boolean,
        noiseIsolationOn: Boolean
    ): Double {
        if (!noiseIsolationOn) return baseThreshold
        val mult = if (mediaActive) MEDIA_NOISE_MULTIPLIER else AMBIENT_NOISE_MULTIPLIER
        return maxOf(baseThreshold, floorRms * mult)
    }

    /**
     * 녹음된 한 발화의 프레임별 RMS 목록을 보고 받아들일지 판단합니다.
     * @param frameRms 녹음 중 30ms 프레임마다의 RMS (진폭)
     * @param threshold 발화 시작 때의 발화 임계값
     */
    fun evaluate(frameRms: List<Double>, threshold: Double): Verdict {
        val valid = frameRms.filter { it.isFinite() && it >= 0.0 }
        if (valid.size < 3) return Verdict.TOO_SHORT
        val mean = valid.average()
        val peak = valid.max()
        val activeFrames = valid.count { it >= threshold }
        if (activeFrames == 0) return Verdict.TRANSIENT_CLICK
        // 0.7.1: 예전에는 활성 프레임이 2개 이하면 무조건 버렸으나, 조용하고 느린 한국어 한 단어
        //        (예: "멈춰")는 활성 프레임이 1~2개뿐일 수 있어 정상 발화를 버렸습니다.
        //        이제 '짧은 녹음(6프레임 이하)'이거나 '피크가 임계값의 3배 이상인 뚝/쿵 소리'만 충격음으로 버립니다.
        val clickLike = activeFrames <= 2 &&
            (valid.size <= TRANSIENT_CLICK_MAX_FRAMES || peak >= threshold * TRANSIENT_CLICK_PEAK_RATIO)
        if (clickLike) return Verdict.TRANSIENT_CLICK
        if (mean > 0.0 && peak / mean < FLAT_HUM_CREST) return Verdict.FLAT_HUM
        return Verdict.ACCEPT
    }

    /** 0.7.1: VAD 루프가 발화를 버릴 때의 이유 코드. (로그·메인 화면에 표시) */
    fun discardReason(
        verdict: Verdict,
        activeMs: Int,
        totalMs: Int,
        minActiveMs: Int,
        minUtteranceMs: Int
    ): String = when {
        verdict == Verdict.FLAT_HUM -> REASON_FLAT_HUM
        verdict == Verdict.TRANSIENT_CLICK -> REASON_TRANSIENT_CLICK
        verdict == Verdict.TOO_SHORT || totalMs < minUtteranceMs || activeMs < minActiveMs -> REASON_TOO_SHORT
        else -> REASON_TOO_SHORT
    }
}
