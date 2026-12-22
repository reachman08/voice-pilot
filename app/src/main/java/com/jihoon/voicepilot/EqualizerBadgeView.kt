package com.jihoon.voicepilot

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.util.AttributeSet
import android.view.View
import kotlin.math.PI
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * NoahVoice 0.5.4: 접힌 떠 있는 버블 가운데의 점 행렬 이퀄라이저.
 * NoahVoice 0.5.6: 점 15열이 **세로로 촘촘하게 위아래로 출렁이도록** 키웠습니다.
 *
 * - 기준선 위 최대 8줄(#115E48 → #34C78D 숲초록 그라데이션), 기준선 아래로는 최대 6줄이
 *   위 높이를 거울처럼 뒤집어 함께 오르내립니다. (아래로 갈수록 흐려지는 #9FB0A8 반사)
 * - 마이크 크기(micLevel)는 `min(1, max(sqrt(m), m * 2.2))` 로 증폭해, 작은 목소리에도
 *   막대가 위 6~8줄까지 힘차게 솟아오릅니다. 맨 윗점은 높이에 따라 투명도가 서서히 올라가
 *   점 개수가 딱딱 끊기지 않고 부드럽게 밀려 올라갑니다.
 * - [MODE_LISTENING]: 듣기·VAD 대기 중 — 음절 사이에도 잔잔한 세로 숨쉬기 리플 + 목소리 크기 반응.
 * - [MODE_THINKING]: 생각·동작·말하기 중 — 왼쪽에서 오른쪽으로 흐르는 뚜렷한 세로 물결.
 * - [MODE_IDLE]: 꺼짐·정지 — 사진 버블과 어울리는 잔잔한 기본 물결.
 * - 오른쪽 위 상태 점: 초록(#00C853) 듣기, 파랑(#2979FF) 처리, 빨강(#EF4444) 정지, 주황(#F59E0B) 주의.
 *   모든 애니메이션은 postInvalidateOnAnimation() 만 사용하고 requestLayout() 은 부르지 않습니다.
 */
class EqualizerBadgeView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    companion object {
        private const val COLS = 15
        /** 0.5.6: 기준선 위 최대 점 개수 (기준선 줄 포함) — 최대 8줄 높이 */
        private const val ROWS_UP = 8
        /** 0.5.6: 기준선 아래로 거울처럼 뒤집히는 최대 점 개수 */
        private const val ROWS_DOWN = 6

        /** 0.5.6: 이퀄라이저 움직임 모드 */
        const val MODE_IDLE = 0
        const val MODE_LISTENING = 1
        const val MODE_THINKING = 2

        // 아래(기준선) → 위 순서로 밝아지는 초록 계열 (8줄)
        private val BAR_COLORS = intArrayOf(
            0xFF0F5741.toInt(),
            0xFF125F49.toInt(),
            0xFF176F59.toInt(),
            0xFF1F8A68.toInt(),
            0xFF24A075.toInt(),
            0xFF2BB382.toInt(),
            0xFF30BD88.toInt(),
            0xFF34C78D.toInt()
        )
        // 반사 색 (알파는 줄마다 따로 계산, 여기서는 불투명 RGB 에 곱합니다)
        private val REFLECT_COLOR = 0xFF9FB0A8.toInt()
    }

    private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val dotRect = RectF()

    /** 0..1 마이크 입력 크기 */
    var micLevel: Float = 0f
        set(value) {
            field = value.coerceIn(0f, 1f)
        }

    /** true 면 듣기·생각·말하기 중처럼 점들이 살아 움직입니다. */
    var lively: Boolean = false
        set(value) {
            if (field == value) return
            field = value
            ensureTicker()
        }

    /** 말하는 중이면 조금 더 크게 출렁입니다. */
    var speaking: Boolean = false

    /**
     * 0.5.6: 세로 물결 모드.
     * [MODE_LISTENING] = 숨쉬는 리플 + 목소리 반응, [MODE_THINKING] = 흐르는 세로 물결,
     * [MODE_IDLE] = 잔잔한 기본 물결.
     */
    var mode: Int = MODE_IDLE
        set(value) {
            val clean = when (value) {
                MODE_LISTENING, MODE_THINKING -> value
                else -> MODE_IDLE
            }
            if (field == clean) return
            field = clean
            ensureTicker()
        }

    /**
     * 0.5.4: 오른쪽 위 상태 점 색.
     * 초록(#00C853)=음성 인식·듣는 중, 파랑(#2979FF)=처리·생각·말하는 중,
     * 빨강(#EF4444)=정지·꺼짐, 주황(#F59E0B)=오류·주의·일시정지.
     */
    var statusColor: Int = 0xFF94A3B8.toInt()
        set(value) {
            if (field == value) return
            field = value
            postInvalidateOnAnimation()
        }

    /** 핸즈프리 중 상태 점 깜빡임용 투명도 (0..1) */
    var dotAlpha: Float = 1f
        set(value) {
            val clean = value.coerceIn(0f, 1f)
            if (field == clean) return
            field = clean
            postInvalidateOnAnimation()
        }

    private var phase = 0f
    private var levelSmoothed = 0f
    private var lastFrameNanos = 0L
    private var tickerRunning = false

    private val ticker = object : Runnable {
        override fun run() {
            tickerRunning = false
            if (!isAttachedToWindow || !isShown) return
            val now = System.nanoTime()
            val dt = if (lastFrameNanos == 0L) {
                0.016f
            } else {
                ((now - lastFrameNanos) / 1_000_000_000f).coerceIn(0f, 0.05f)
            }
            lastFrameNanos = now
            val effective = effectiveMode()
            // 0.5.6: 대기 중에는 잔잔하게, 듣기·대기 중에는 숨쉬듯, 생각·동작 중에는 빠르게 흐릅니다.
            val speed = when (effective) {
                MODE_THINKING -> 7.2f
                MODE_LISTENING -> 3.3f
                else -> 1.1f
            }
            phase += dt * speed
            if (phase > TWO_PI * 100f) phase -= TWO_PI * 100f

            // 0.5.6: 마이크 크기를 부드럽게 따라가되, 커질 때는 빠르게(attack) 작아질 때는 천천히(release)
            val target = levelCurve(micLevel)
            val follow = if (target > levelSmoothed) 0.55f else 0.16f
            levelSmoothed += (target - levelSmoothed) * follow

            postInvalidateOnAnimation()
            ensureTicker()
        }
    }

    private fun ensureTicker() {
        if (!isAttachedToWindow || tickerRunning) return
        if (!isShown || width == 0 || height == 0) return
        tickerRunning = true
        lastFrameNanos = 0L
        postOnAnimation(ticker)
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        ensureTicker()
    }

    override fun onDetachedFromWindow() {
        tickerRunning = false
        removeCallbacks(ticker)
        super.onDetachedFromWindow()
    }

    override fun onVisibilityChanged(changedView: View, visibility: Int) {
        super.onVisibilityChanged(changedView, visibility)
        if (visibility == VISIBLE) ensureTicker() else removeCallbacks(ticker)
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        ensureTicker()
    }

    private fun effectiveMode(): Int = when {
        mode != MODE_IDLE -> mode
        speaking -> MODE_THINKING
        lively -> MODE_LISTENING
        else -> MODE_IDLE
    }

    /** 0.5.6: 작은 목소리도 크게 반응하도록 micLevel 을 증폭한 0..1 곡선 */
    private fun levelCurve(level: Float): Float {
        val clean = level.coerceIn(0f, 1f)
        if (clean <= 0f) return 0f
        return min(1f, max(sqrt(clean), clean * 2.2f))
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        // 가로: 카드 안쪽 68% 폭에 15열을 고르게 배치 (오른쪽 위 상태 점과 겹치지 않게 왼쪽으로 살짝)
        val gridLeft = w * 0.125f
        val gridWidth = w * 0.68f
        val colStep = gridWidth / COLS
        // 0.5.6 세로: 기준선을 아래쪽 58.5%에 두고, 위 8줄·아래 6줄 거울 반사가 들어갈 줄 간격
        val baselineY = h * 0.585f
        val rowStep = h * 0.060f
        val dot = min(colStep * 0.62f, rowStep * 0.58f)
        val corner = dot * 0.28f

        val effective = effectiveMode()
        val level = levelSmoothed
        val ph = phase

        for (c in 0 until COLS) {
            val cx = gridLeft + colStep * (c + 0.5f)
            val x = c / (COLS - 1f)

            val rowsExact = when (effective) {
                MODE_LISTENING -> {
                    // 듣기·대기: 음절이 없어도 천천히 숨쉬는 리플 + 목소리 크기만큼 세로로 솟아오름
                    val breath = 0.5f + 0.5f * sin(ph - c * 0.46f + x * 0.9f)
                    val ripple = 0.5f + 0.5f * sin(ph * 0.63f + c * 0.29f + 1.4f)
                    val voiceWave = 0.5f + 0.5f * sin(ph * 0.85f - c * 0.58f)
                    val calmRows = 1.9f + 1.7f * (0.65f * breath + 0.35f * ripple)
                    val voiceRows = level * (5.1f * (0.72f + 0.28f * voiceWave))
                    calmRows + voiceRows
                }
                MODE_THINKING -> {
                    // 생각·동작·말하기: 왼쪽에서 오른쪽으로 뚜렷하게 흐르는 세로 물결
                    val travel = 0.5f + 0.5f * sin(ph - c * 0.60f)
                    val travel2 = 0.5f + 0.5f * sin(ph * 0.70f + c * 0.32f + 1.1f)
                    val mix = 0.72f * travel + 0.28f * travel2
                    1.6f + 5.9f * mix + level * 1.2f
                }
                else -> {
                    // 꺼짐: 사진 버블과 어울리는 잔잔한 기본 물결 (1~2줄)
                    val waveA = 0.5f + 0.5f * sin(ph + c * 0.62f)
                    val waveB = 0.5f + 0.5f * sin(ph * 1.63f - c * 0.37f + 1.2f + x * 1.9f)
                    val mixed = waveA * 0.6f + waveB * 0.4f
                    1f + 1.1f * mixed
                }
            }.coerceIn(1f, ROWS_UP.toFloat())

            // --- 기준선 위: 점이 아래에서 위로 차례로 켜지며 부드럽게 솟아오름 ---
            val upFull = rowsExact.toInt().coerceIn(1, ROWS_UP)
            val upFrac = rowsExact - upFull
            for (r in 0 until upFull) {
                val cy = baselineY - rowStep * r
                drawDot(canvas, cx, cy, dot, corner, BAR_COLORS[r.coerceAtMost(BAR_COLORS.size - 1)], 1f)
            }
            if (upFull < ROWS_UP && upFrac > 0.06f) {
                val partial = ((upFrac - 0.06f) / 0.94f).coerceIn(0f, 1f)
                val alpha = 0.12f + 0.88f * partial
                val cy = baselineY - rowStep * upFull
                drawDot(canvas, cx, cy, dot, corner, BAR_COLORS[upFull.coerceAtMost(BAR_COLORS.size - 1)], alpha)
            }

            // --- 기준선 아래: 위 높이를 거울처럼 뒤집어 함께 오르내리는 반사 ---
            val mirrorExact = (rowsExact - 1f).coerceIn(0f, ROWS_DOWN.toFloat())
            val downFull = mirrorExact.toInt().coerceIn(0, ROWS_DOWN)
            for (r in 1..downFull) {
                val fade = 1f - (r - 1) / ROWS_DOWN.toFloat()
                val alpha = (0.82f * fade.pow(1.4f)).coerceIn(0f, 0.85f)
                val cy = baselineY + rowStep * r
                drawDot(canvas, cx, cy, dot, corner, REFLECT_COLOR, alpha)
            }
            if (downFull < ROWS_DOWN && mirrorExact > downFull + 0.06f) {
                val partial = ((mirrorExact - downFull - 0.06f) / 0.94f).coerceIn(0f, 1f)
                val r = downFull + 1
                val fade = 1f - (r - 1) / ROWS_DOWN.toFloat()
                val alpha = (0.82f * fade.pow(1.4f) * partial).coerceIn(0f, 0.85f)
                val cy = baselineY + rowStep * r
                drawDot(canvas, cx, cy, dot, corner, REFLECT_COLOR, alpha)
            }
        }

        // 0.5.4: 오른쪽 위 상태 점 — 흐린 빛무리(글로우) 위에 또렷한 원
        drawStatusDot(canvas, w)
    }

    private fun drawStatusDot(canvas: Canvas, w: Float) {
        val density = resources.displayMetrics.density
        val facetColor = statusColor
        val rgb = facetColor and 0x00FFFFFF
        val alpha = dotAlpha.coerceIn(0f, 1f)
        if (alpha <= 0f) return
        val radius = 3.2f * density // 0.6.4: 3.8dp → 3.2dp (작아진 54×48dp 버블에 맞춤)
        val cx = w - 6.2f * density // 0.6.4: 7.5dp → 6.2dp
        val cy = 7.0f * density // 0.6.4: 8.5dp → 7.0dp
        // 부드러운 글로우
        dotPaint.color = rgb or (((0.24f * alpha * 255f).toInt().coerceIn(0, 255)) shl 24)
        canvas.drawCircle(cx, cy, radius * 1.75f, dotPaint)
        // 또렷한 상태 점
        dotPaint.color = rgb or (((alpha * 255f).toInt().coerceIn(0, 255)) shl 24)
        canvas.drawCircle(cx, cy, radius, dotPaint)
    }

    private fun drawDot(
        canvas: Canvas,
        cx: Float,
        cy: Float,
        size: Float,
        corner: Float,
        color: Int,
        alpha: Float
    ) {
        val half = size / 2f
        dotRect.set(cx - half, cy - half, cx + half, cy + half)
        val a = alpha.coerceIn(0f, 1f)
        dotPaint.color = if (a >= 0.999f) {
            color
        } else {
            val colorAlpha = Color.alpha(color)
            val outA = (colorAlpha * a).toInt().coerceIn(0, 255)
            (color and 0x00FFFFFF) or (outA shl 24)
        }
        canvas.drawRoundRect(dotRect, corner, corner, dotPaint)
    }
}

private const val TWO_PI = (PI * 2.0).toFloat()
