package com.jihoon.voicepilot

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.util.AttributeSet
import android.view.View
import kotlin.math.PI
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * NoahVoice 0.5.4: 접힌 떠 있는 버블 가운데의 점 행렬 이퀄라이저.
 *
 * - 15열의 작은 둥근 사각형 점들이 기준선(baseline) 위로 물결 모양으로 솟아오릅니다.
 * - 기준선 맨 아랫줄은 가장 진한 숲초록(#115E48), 위로 올라갈수록 #1F8A68 → #2BB382 → #34C78D 로 밝아집니다.
 * - 기준선 아래에는 같은 높이를 거울처럼 뒤집은 반사가 흐린 회녹색(#9FB0A8, 55% → 투명)으로 비칩니다.
 * - 대기 중에는 천천히 잔잔하게, 듣기·생각·말하기 중에는 마이크 크기(micLevel)에 맞춰 부드럽게 출렁입니다.
 *   애니메이션은 postOnAnimation + postInvalidateOnAnimation() 만 사용하고 requestLayout() 은 부르지 않습니다.
 */
class EqualizerBadgeView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    companion object {
        private const val COLS = 15
        /** 기준선 위 최대 점 개수 (기준선 줄 포함) */
        private const val ROWS_UP = 4
        /** 기준선 아래 최대 반사 줄 수 */
        private const val ROWS_DOWN = 3

        // 아래(기준선) → 위 순서로 밝아지는 초록 계열
        private val BAR_COLORS = intArrayOf(
            0xFF115E48.toInt(),
            0xFF1F8A68.toInt(),
            0xFF2BB382.toInt(),
            0xFF34C78D.toInt()
        )
        // 반사 색 (알파는 줄마다 따로 계산)
        private const val REFLECT_RGB = 0x9FB0A8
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
            // 대기 중에는 느리게, 활발할 때는 빠르게 파도가 흐릅니다.
            val speed = if (lively || speaking) 5.2f else 1.1f
            phase += dt * speed
            if (phase > TWO_PI * 100f) phase -= TWO_PI * 100f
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

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        // 가로: 카드 안쪽 72% 폭에 15열을 고르게 배치
        val gridLeft = w * 0.14f
        val gridWidth = w * 0.72f
        val colStep = gridWidth / COLS
        // 세로: 기준선은 카드 높이의 약 62% 지점, 위 3줄·아래 3줄 반사
        val baselineY = h * 0.615f
        val rowStep = h * 0.094f
        val dot = min(colStep * 0.62f, rowStep * 0.58f)
        val corner = dot * 0.28f

        val level = micLevel
        // 활발할 때는 마이크 크기를 반영하고, 마이크 값이 없으면 기본 출렁임으로 보여 줍니다.
        val energy = when {
            speaking -> 0.9f
            lively -> if (level > 0.04f) 0.42f + 0.58f * level else 0.68f
            else -> 0.22f
        }

        for (c in 0 until COLS) {
            val cx = gridLeft + colStep * (c + 0.5f)
            val x = c / (COLS - 1f)

            // 파도 두 겹을 섞어 자연스러운 이퀄라이저 물결을 만듭니다.
            val waveA = 0.5f + 0.5f * sin(phase + c * 0.62f)
            val waveB = 0.5f + 0.5f * sin(phase * 1.63f - c * 0.37f + 1.2f + x * 1.9f)
            val mixed = waveA * 0.6f + waveB * 0.4f
            val waveHeight = 1f + mixed * 2f           // 1..3 칸
            val toDesk = 1f + (waveHeight - 1f) * energy

            // 기준선 줄(0)은 항상 보이고, 위로 1~3줄이 물결 높이만큼 올라갑니다.
            val upCount = toDesk.roundToInt().coerceIn(1, ROWS_UP)

            for (r in 0 until upCount) {
                val cy = baselineY - rowStep * r
                dotPaint.color = BAR_COLORS[r.coerceAtMost(BAR_COLORS.size - 1)]
                drawDot(canvas, cx, cy, dot, corner)
            }

            // 기준선 아래 반사: 같은 높이를 거울처럼 뒤집고, 아래로 갈수록 흐려집니다.
            val downCount = min(upCount, ROWS_DOWN)
            for (r in 1..downCount) {
                val cy = baselineY + rowStep * r
                val fade = 1f - (r - 1) / ROWS_DOWN.toFloat()
                val alpha = (0.55f * fade * fade).coerceIn(0f, 0.55f)
                dotPaint.color = (REFLECT_RGB and 0x00FFFFFF) or ((alpha * 255f).toInt() shl 24)
                drawDot(canvas, cx, cy, dot, corner)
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
        val radius = 4.5f * density
        val cx = w - 9.5f * density
        val cy = 10.5f * density
        // 부드러운 글로우
        dotPaint.color = rgb or (((0.24f * alpha * 255f).toInt().coerceIn(0, 255)) shl 24)
        canvas.drawCircle(cx, cy, radius * 1.75f, dotPaint)
        // 또렷한 상태 점
        dotPaint.color = rgb or (((alpha * 255f).toInt().coerceIn(0, 255)) shl 24)
        canvas.drawCircle(cx, cy, radius, dotPaint)
    }

    private fun drawDot(canvas: Canvas, cx: Float, cy: Float, size: Float, corner: Float) {
        val half = size / 2f
        dotRect.set(cx - half, cy - half, cx + half, cy + half)
        canvas.drawRoundRect(dotRect, corner, corner, dotPaint)
    }
}

private const val TWO_PI = (PI * 2.0).toFloat()
