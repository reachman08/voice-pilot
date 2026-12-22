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

    /** 미디어(유튜브) 재생 중 노이즈 바닥 배수 */
    const val MEDIA_NOISE_MULTIPLIER = 2.2

    /** 미디어가 없을 때 배수 (기본 speechNoiseFactor 1.65 와 같음) */
    const val AMBIENT_NOISE_MULTIPLIER = 1.65

    /** 평평한 소리 판정 crest(peak/mean) 기준 — 이보다 낮으면 기복 없는 팬·모터 소리로 봅니다. */
    const val FLAT_HUM_CREST = 1.35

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
        if (activeFrames <= 2) return Verdict.TRANSIENT_CLICK
        if (mean > 0.0 && peak / mean < FLAT_HUM_CREST) return Verdict.FLAT_HUM
        return Verdict.ACCEPT
    }
}
