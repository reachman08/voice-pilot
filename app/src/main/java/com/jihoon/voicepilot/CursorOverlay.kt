package com.jihoon.voicepilot

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import kotlin.math.hypot

/**
 * NoahVoice 0.5.7: 음성 지시로 누르는 위치에 순간이동하는 커서 오버레이입니다.
 *
 * 사용자 요청: "커서를 만들어 음성지시에 커서가 순간이동하여 클릭하게 커서 크기는 적당한 크기 너무 크면 싫다"
 *
 * - `TYPE_APPLICATION_OVERLAY` + `FLAG_NOT_FOCUSABLE | FLAG_NOT_TOUCHABLE | FLAG_LAYOUT_IN_SCREEN | FLAG_LAYOUT_NO_LIMITS`
 *   창이라 실제 터치나 접근성 제스처를 절대 가로막지 않습니다.
 *   (Android 12+ 의 "신뢰하지 않는 오버레이 터치 차단" 기준(창 투명도 0.8 초과)을 피하려고 창 alpha 를 0.78 로 둡니다.)
 * - 크기는 세로 약 23dp 의 작고 또렷한 화살표(흰색 채움 + #1F2937 얇은 테두리 + #2979FF 팁/은은한 파란 빛)이고,
 *   화살표의 **뾰족한 끝(tip)** 이 정확히 목표 좌표 `(x, y)` 에 닿습니다.
 * - `showClick(context, x, y, kind)` 을 부르면 커서가 즉시 `(x, y)` 로 순간이동하고,
 *   그 자리에 14dp → 32dp (280ms) 로 퍼지는 은은한 파랑/초록 리플 링을 그립니다.
 *   두 번 탭은 리플이 110ms 간격으로 두 번, 길게 누르기는 600ms 동안 천천히 퍼집니다.
 * - `showScroll(context, x1, y1, x2, y2)` 는 스와이프 시작점으로 순간이동한 뒤
 *   스와이프 방향(손가락이 움직이는 방향)을 따라 부드럽게 미끄러지며 초록 궤적·화살촉을 보여 줍니다.
 * - 마지막 동작 뒤 약 1.3초 유지하고 0.5초 동안 부드럽게 사라집니다(전체 1.8초). 그 뒤 창을 화면에서 내립니다.
 * - 매 프레임 `postInvalidateOnAnimation()` 으로 다시 그리기만 합니다. 프레임마다 `requestLayout()` 이나
 *   `updateViewLayout()` 은 한 번도 부르지 않습니다. (창은 동작이 시작될 때 한 번만 붙이고, 끝나면 뗍니다.)
 */
object CursorOverlay {

    /** 한 번 누르기(탭 · click_text · click_pct · click 포함) */
    const val KIND_CLICK = "click"
    /** 두 번 탭(유튜브 10초 건너뛰기 등) */
    const val KIND_DOUBLE_TAP = "double_tap"
    /** 길게 누르기(600ms) */
    const val KIND_LONG_PRESS = "long_press"
    /** 스와이프·스크롤 (손가락이 움직이는 방향으로 미끄러지는 궤적) */
    const val KIND_SCROLL = "scroll"
    /** 0.6.0: 두 손가락 핀치 줌 (화면 중앙으로 순간이동해 파란 리플을 보여 줌) */
    const val KIND_PINCH = "pinch"

    // 색
    private const val COLOR_ARROW_STROKE = 0xFF1F2937.toInt()
    private const val COLOR_ACCENT_BLUE = 0xFF2979FF.toInt()
    private const val COLOR_ACCENT_GREEN = 0xFF00C853.toInt()
    private const val COLOR_GLOW = 0x382979FF

    // 치수 (dp) — 화살표는 세로 23dp ("적당한 크기, 너무 크면 싫다")
    private const val RIPPLE_START_RADIUS_DP = 14f
    private const val RIPPLE_END_RADIUS_DP = 32f
    private const val GLIDE_MAX_DP = 76f

    // 시간 (ms)
    private const val RIPPLE_MS = 280L
    private const val LONG_PRESS_RIPPLE_MS = 600L
    private const val SCROLL_RIPPLE_MS = 320L
    private const val GLIDE_MS = 320L
    private const val CHEVRON_TAIL_MS = 380L
    private const val HOLD_MS = 1300L
    private const val TOTAL_MS = 1800L
    private const val DOUBLE_TAP_GAP_MS = 110L

    /**
     * 창 자체의 투명도. Android 12+ 에서 다른 앱 위에 뜬 신뢰하지 않는 오버레이 창의 투명도가
     * 0.8 을 넘으면 그 아래로 지나가는 터치가 차단됩니다. 0.78 로 낮춰 두어
     * 커서가 떠 있는 동안에도 탭·스와이프·접근성 제스처가 절대 막히지 않게 합니다.
     */
    private const val WINDOW_ALPHA = 0.78f

    private val mainHandler = Handler(Looper.getMainLooper())

    private var cursorView: CursorView? = null
    private var windowManager: WindowManager? = null

    /** 커서를 (x, y) 로 순간이동시키고 클릭 리플을 보여 줍니다. 어느 스레드에서 불러도 됩니다. */
    fun showClick(context: Context, x: Float, y: Float, kind: String = KIND_CLICK) {
        val ctx = context.applicationContext
        if (Looper.myLooper() == Looper.getMainLooper()) {
            showOnMain(ctx, x, y, x, y, kind)
        } else {
            mainHandler.post { showOnMain(ctx, x, y, x, y, kind) }
        }
    }

    /**
     * 스와이프/스크롤: 커서가 스와이프 시작점 (startX, startY) 로 순간이동한 뒤
     * (endX, endY) 방향을 따라 미끄러지며 방향을 보여 줍니다. 어느 스레드에서 불러도 됩니다.
     */
    fun showScroll(context: Context, startX: Float, startY: Float, endX: Float, endY: Float) {
        val ctx = context.applicationContext
        if (Looper.myLooper() == Looper.getMainLooper()) {
            showOnMain(ctx, startX, startY, endX, endY, KIND_SCROLL)
        } else {
            mainHandler.post { showOnMain(ctx, startX, startY, endX, endY, KIND_SCROLL) }
        }
    }

    /** 커서 창을 바로 내립니다. (플로팅 서비스가 멈출 때 호출) */
    fun hide() {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            removeOnMain()
        } else {
            mainHandler.post { removeOnMain() }
        }
    }

    private fun showOnMain(ctx: Context, sx: Float, sy: Float, ex: Float, ey: Float, kind: String) {
        try {
            if (!Settings.canDrawOverlays(ctx)) return
            val existing = cursorView
            if (existing != null) {
                // 이미 커서 창이 떠 있으면 창을 옮기지 않고 그 자리에서 상태만 바꿔 다시 그립니다. (제로 지연 순간이동)
                existing.show(sx, sy, ex, ey, kind)
                return
            }
            val wm = ctx.getSystemService(WindowManager::class.java) ?: return
            val dm = ctx.resources.displayMetrics
            val params = WindowManager.LayoutParams(
                dm.widthPixels,
                dm.heightPixels,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                    WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT
            ).apply {
                gravity = Gravity.TOP or Gravity.START
                x = 0
                y = 0
                layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
                alpha = WINDOW_ALPHA
                title = "NoahVoiceCursor"
            }
            val view = CursorView(ctx) { removeOnMain() }
            wm.addView(view, params)
            cursorView = view
            windowManager = wm
            view.show(sx, sy, ex, ey, kind)
        } catch (e: Exception) {
            // 오버레이 권한이 없거나 창 추가가 거부되어도 명령 실행 자체는 계속되어야 합니다.
            cursorView = null
        }
    }

    private fun removeOnMain() {
        val view = cursorView
        cursorView = null
        val wm = windowManager
        windowManager = null
        if (view != null) {
            try {
                wm?.removeViewImmediate(view)
            } catch (e: Exception) {
                // 이미 화면에서 사라졌으면 무시합니다.
            }
        }
    }

    // ------------------------------------------------------------------ 실제로 그리는 뷰

    private class CursorView(
        context: Context,
        private val onFinished: () -> Unit
    ) : View(context) {

        private val density = resources.displayMetrics.density

        private fun dp(value: Float): Float = value * density

        private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
        }
        private val shadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = 0x331F2937
        }
        private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            color = COLOR_GLOW
            strokeWidth = dp(4.6f)
            strokeJoin = Paint.Join.ROUND
            strokeCap = Paint.Cap.ROUND
        }
        private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            color = COLOR_ARROW_STROKE
            strokeWidth = dp(1.5f)
            strokeJoin = Paint.Join.ROUND
            strokeCap = Paint.Cap.ROUND
        }
        private val tipPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = COLOR_ACCENT_BLUE
        }
        private val rippleRingPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
        }
        private val rippleDiscPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
        }
        private val trailPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
        }
        private val chevronPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
            strokeWidth = dp(2.1f)
        }

        private val arrowPath = Path()
        private val chevronPath = Path()

        private var tipX = 0f
        private var tipY = 0f
        private var endX = 0f
        private var endY = 0f
        private var kind = KIND_CLICK
        private var startNanos = 0L
        private var active = false
        private var token = 0

        fun show(sx: Float, sy: Float, ex: Float, ey: Float, newKind: String) {
            tipX = sx
            tipY = sy
            endX = ex
            endY = ey
            kind = newKind
            startNanos = System.nanoTime()
            active = true
            token++
            invalidate()
        }

        override fun onDraw(canvas: Canvas) {
            if (!active) return
            val elapsed = ((System.nanoTime() - startNanos) / 1_000_000L).coerceAtLeast(0L)
            if (elapsed >= TOTAL_MS) {
                active = false
                val finishedToken = token
                post {
                    if (token == finishedToken && !active) onFinished()
                }
                return
            }

            // 마지막 0.5초 동안 부드럽게 사라집니다.
            val fade = if (elapsed <= HOLD_MS) {
                1f
            } else {
                1f - (elapsed - HOLD_MS).toFloat() / (TOTAL_MS - HOLD_MS).toFloat()
            }.coerceIn(0f, 1f)

            val accent = if (kind == KIND_SCROLL) COLOR_ACCENT_GREEN else COLOR_ACCENT_BLUE
            val d = density

            // 커서가 그려질 위치 (스크롤이면 시작점에서 스와이프 방향으로 미끄러짐)
            var cursorX = tipX
            var cursorY = tipY
            var dirX = 0f
            var dirY = 0f
            var glideLen = 0f
            if (kind == KIND_SCROLL) {
                val dx = endX - tipX
                val dy = endY - tipY
                val len = hypot(dx, dy)
                if (len > 1f) {
                    dirX = dx / len
                    dirY = dy / len
                    glideLen = minOf(len, GLIDE_MAX_DP * d)
                    val g = (elapsed.toFloat() / GLIDE_MS).coerceIn(0f, 1f)
                    val eased = 1f - (1f - g) * (1f - g) * (1f - g)
                    cursorX = tipX + dirX * glideLen * eased
                    cursorY = tipY + dirY * glideLen * eased
                }
            }

            // 1) 리플 링 — 동작 지점에서 14dp → 32dp 로 퍼지며 사라짐
            when (kind) {
                KIND_DOUBLE_TAP -> {
                    drawRipple(canvas, tipX, tipY, elapsed, RIPPLE_MS, accent, fade)
                    drawRipple(canvas, tipX, tipY, elapsed - DOUBLE_TAP_GAP_MS, RIPPLE_MS, accent, fade)
                }
                KIND_LONG_PRESS -> drawRipple(canvas, tipX, tipY, elapsed, LONG_PRESS_RIPPLE_MS, accent, fade)
                KIND_SCROLL -> drawRipple(canvas, tipX, tipY, elapsed, SCROLL_RIPPLE_MS, accent, fade)
                else -> drawRipple(canvas, tipX, tipY, elapsed, RIPPLE_MS, accent, fade)
            }

            // 2) 스크롤 궤적과 방향 화살촉 (손가락이 움직이는 방향을 한눈에 보여 줌)
            if (kind == KIND_SCROLL && glideLen > 0f) {
                trailPaint.color = accent
                trailPaint.alpha = (70f * fade).toInt().coerceIn(0, 255)
                trailPaint.strokeWidth = 3.4f * d
                canvas.drawLine(tipX, tipY, cursorX, cursorY, trailPaint)

                val chevronAlphaBase = if (elapsed <= GLIDE_MS) {
                    1f
                } else {
                    1f - (elapsed - GLIDE_MS).toFloat() / CHEVRON_TAIL_MS.toFloat()
                }.coerceIn(0f, 1f)
                if (chevronAlphaBase > 0.01f) {
                    val a1 = (235f * chevronAlphaBase * fade).toInt().coerceIn(0, 255)
                    val a2 = (150f * chevronAlphaBase * fade).toInt().coerceIn(0, 255)
                    drawChevron(canvas, cursorX + dirX * dp(14f), cursorY + dirY * dp(14f), dirX, dirY, accent, a1)
                    drawChevron(canvas, cursorX + dirX * dp(25f), cursorY + dirY * dp(25f), dirX, dirY, accent, a2)
                }
            }

            // 3) 커서 화살표 — 뾰족한 끝(tip)이 정확히 (cursorX, cursorY) 에 닿습니다.
            drawArrow(canvas, cursorX, cursorY, fade)

            postInvalidateOnAnimation()
        }

        /** 14dp → 32dp 로 퍼지는 리플 링. elapsedMs 가 0 보다 작거나 durationMs 를 넘으면 그리지 않습니다. */
        private fun drawRipple(
            canvas: Canvas,
            x: Float,
            y: Float,
            elapsedMs: Long,
            durationMs: Long,
            accent: Int,
            fade: Float
        ) {
            if (elapsedMs < 0L || elapsedMs >= durationMs) return
            val t = (elapsedMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f)
            val eased = 1f - (1f - t) * (1f - t)
            val radius = dp(RIPPLE_START_RADIUS_DP) + (dp(RIPPLE_END_RADIUS_DP) - dp(RIPPLE_START_RADIUS_DP)) * eased
            val remain = (1f - t) * (1f - t)
            val ringAlpha = (remain * 0.85f * fade * 255f).toInt().coerceIn(0, 255)
            rippleRingPaint.color = accent
            rippleRingPaint.alpha = ringAlpha
            rippleRingPaint.strokeWidth = dp(2.4f - 1.0f * t).coerceAtLeast(dp(1.0f))
            canvas.drawCircle(x, y, radius, rippleRingPaint)

            // 가운데 작은 원 — 누른 자리를 살짝 보여 줍니다.
            rippleDiscPaint.color = accent
            rippleDiscPaint.alpha = (remain * 0.22f * fade * 255f).toInt().coerceIn(0, 255)
            canvas.drawCircle(x, y, dp(6f) * (1f - 0.35f * t), rippleDiscPaint)
        }

        /** 손가락이 움직이는 방향 (dx, dy) 을 가리키는 작은 화살촉(∨) */
        private fun drawChevron(
            canvas: Canvas,
            px: Float,
            py: Float,
            dx: Float,
            dy: Float,
            color: Int,
            alpha: Int
        ) {
            val size = dp(6.2f)
            val half = size * 0.8f
            val nx = -dy
            val ny = dx
            val backX = px - dx * size
            val backY = py - dy * size
            chevronPath.reset()
            chevronPath.moveTo(backX + nx * half, backY + ny * half)
            chevronPath.lineTo(px, py)
            chevronPath.lineTo(backX - nx * half, backY - ny * half)
            chevronPaint.color = color
            chevronPaint.alpha = alpha
            canvas.drawPath(chevronPath, chevronPaint)
        }

        /** 세로 약 23dp 의 작고 또렷한 화살표. tip 이 정확히 (x, y) 입니다. */
        private fun drawArrow(canvas: Canvas, x: Float, y: Float, fade: Float) {
            val d = density
            val alpha = (255f * fade).toInt().coerceIn(0, 255)
            buildArrowPath(x, y, arrowPath)

            // 은은한 그림자 (밝은 화면에서도 또렷하게)
            canvas.save()
            canvas.translate(0.7f * d, 1.0f * d)
            shadowPaint.alpha = (60f * fade).toInt().coerceIn(0, 255)
            canvas.drawPath(arrowPath, shadowPaint)
            canvas.restore()

            // #2979FF 은은한 빛 테두리
            glowPaint.alpha = (110f * fade).toInt().coerceIn(0, 255)
            canvas.drawPath(arrowPath, glowPaint)

            // 흰색 채움
            fillPaint.color = Color.WHITE
            fillPaint.alpha = alpha
            canvas.drawPath(arrowPath, fillPaint)

            // #2979FF 팁 강조 — 화살표 안쪽 뾰족한 끝만 파랗게
            canvas.save()
            canvas.clipPath(arrowPath)
            tipPaint.alpha = (235f * fade).toInt().coerceIn(0, 255)
            canvas.drawCircle(x + 1.0f * d, y + 1.2f * d, 5.4f * d, tipPaint)
            canvas.restore()

            // #1F2937 얇고 또렷한 테두리
            strokePaint.alpha = alpha
            canvas.drawPath(arrowPath, strokePaint)
        }

        private fun buildArrowPath(x: Float, y: Float, path: Path) {
            val d = density
            path.reset()
            path.moveTo(x, y) // 뾰족한 끝 (tip) — 정확히 목표 좌표
            path.lineTo(x, y + 19.2f * d)
            path.lineTo(x + 4.65f * d, y + 14.9f * d)
            path.lineTo(x + 7.9f * d, y + 23.0f * d)
            path.lineTo(x + 11.1f * d, y + 21.6f * d)
            path.lineTo(x + 7.8f * d, y + 13.6f * d)
            path.lineTo(x + 13.7f * d, y + 13.6f * d)
            path.close()
        }
    }
}
