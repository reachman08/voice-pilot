package com.jihoon.voicepilot

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.Typeface
import android.os.Handler
import android.os.Looper
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.WindowInsets
import android.view.WindowManager
import android.view.animation.PathInterpolator
import java.util.Locale
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

/**
 * NoahVoice 0.6.2: 전면 카메라 펀치홀 **바로 아래에 붙는** 초슬림 아이폰 다이나믹 아일랜드 풍 응답 알약입니다.
 *
 * - 색: 순수 피치 블랙(#000000). 흐린 회색 기운 없이, 거의 안 보이는 헤어라인(#10FFFFFF, 0.5dp)만 두릅니다.
 * - 모양: 위아래가 반원인 알약(단일 줄은 cornerRadius = 높이/2, 여러 줄은 min(16dp, 높이/2)).
 * - 위치: `DisplayCutout.boundingRects` 의 전면 카메라 구멍 **아래 끝 + 2dp** 에서 시작해
 *   렌즈를 가리지 않고 상태 표시줄 바로 밑에 납작하게 붙습니다. 컷아웃이 없으면 상태 표시줄 아래에 붙습니다.
 * - 크기: 0.6.4 밸런스 — 한 줄은 높이 **27.5dp** (위아래 여백 5dp), 좌우 여백 11dp, **5.5dp 상태 점** + 아주 작은 한 글자
 *   제공자 표시(G/Q, 9sp) + **11.5sp 흰색 글자**. 두 줄이면 최대 화면 폭의 **88%**까지 넓어지고,
 *   최대 2줄에서 말줄임(더 이상 두꺼워지지 않음)으로 위아래 여백 5dp만 남기고 꼭 필요한 만큼만 커집니다.
 *   (0.6.1 30dp = 너무 두꺼움, 0.6.2 24dp = 너무 얇음 → 27.5dp 가 적당한 중간값)
 * - 등장: 카메라 구멍 크기의 점에서 알약으로 **쏙 커지고**, 사라짐: 알약이 카메라 구멍 쪽으로
 *   **빨려 들어가듯** 줄어듭니다. 애니메이션 프레임마다 `requestLayout()` / `updateViewLayout()` 는 한 번도
 *   부르지 않고 `postInvalidateOnAnimation()` 만 사용합니다.
 * - 8초(긴 글은 최대 12초) 뒤 자동으로 사라지고, 알약을 탭하면 바로 닫힙니다.
 */
class IslandReplyOverlay(
    private val context: Context,
    private val windowManager: WindowManager
) {

    companion object {
        const val COLOR_LISTENING = 0xFF00C853.toInt()
        const val COLOR_PROCESSING = 0xFF2979FF.toInt()
        const val COLOR_WARNING = 0xFFF59E0B.toInt()
        const val COLOR_STOPPED = 0xFFEF4444.toInt()

        /** 0.6.1: 순수 피치 블랙 */
        private const val FILL_COLOR = 0xFF000000.toInt()
        /** 0.6.2: 거의 보이지 않을 만큼 옅은 헤어라인 테두리 */
        private const val HAIRLINE_COLOR = 0x10FFFFFF
        private const val GLYPH_COLOR = 0x8CFFFFFF.toInt()
        private const val TEXT_COLOR = 0xFFFFFFFF.toInt()

        /** 0.6.2: 최대 2줄 + 말줄임 — 3~4줄 두꺼운 상자로 부풀지 않게 */
        private const val MAX_TEXT_LINES = 2
        private const val BASE_SHOW_MS = 8_000L
        private const val MAX_SHOW_MS = 12_000L
        private const val EMERGE_MS = 300L
        private const val HIDE_MS = 220L
        private const val RETARGET_MS = 170L

        /** 0.6.4: 한 줄 높이 27.5dp · 위아래 5dp · 좌우 11dp · 5.5dp 점 · 11.5sp 글자 · 폭 88% · 2줄 (0.6.1 30dp ↔ 0.6.2 24dp 사이 밸런스) */
        private const val COMPACT_HEIGHT_DP = 27.5f
        private const val PAD_H_DP = 11f
        private const val PAD_V_DP = 5f
        private const val DOT_DP = 5.5f
        private const val DOT_GAP_DP = 5.5f
        private const val GLYPH_GAP_DP = 3.5f
        private const val TEXT_SP = 11.5f
        private const val GLYPH_SP = 9f
        private const val MAX_PILL_WIDTH_PERCENT = 0.88f
        private const val MIN_PILL_WIDTH_DP = 56f
        private const val MULTILINE_CORNER_DP = 16f
        private const val LENS_GAP_DP = 2f
        private const val HALO_DP = 2f
        private const val FALLBACK_STATUS_BAR_DP = 24f
    }

    private val mainHandler = Handler(Looper.getMainLooper())

    private var pillView: PillView? = null
    private var params: WindowManager.LayoutParams? = null
    private var visible = false
    private var animator: ValueAnimator? = null
    private var hideRunnable: Runnable? = null
    private var currentMetrics: PillMetrics? = null

    /** 지금 응답 알약이 화면에 떠 있는지 */
    val isShowing: Boolean get() = visible

    private data class CutoutAnchor(
        val cx: Float,
        val cy: Float,
        val diameter: Float,
        val top: Float,
        val bottom: Float,
        val exists: Boolean
    )

    private data class PillMetrics(
        val windowW: Int,
        val windowH: Int,
        val windowX: Int,
        val windowY: Int,
        val pillLeft: Float,
        val pillTop: Float,
        val pillW: Float,
        val pillH: Float,
        val corner: Float,
        val camLocalX: Float,
        val camLocalY: Float,
        val dotDiameter: Float,
        val autoHideMs: Long
    )

    private data class RectSnapshot(
        val left: Float,
        val top: Float,
        val right: Float,
        val bottom: Float,
        val radius: Float,
        val contentAlpha: Float,
        val contentScale: Float
    )

    private fun dp(value: Float): Float = value * context.resources.displayMetrics.density

    private fun sp(value: Float): Float = value * context.resources.displayMetrics.scaledDensity

    private fun screenWidthPx(): Int = try {
        val bounds = windowManager.currentWindowMetrics.bounds
        if (bounds.width() > 0) bounds.width() else context.resources.displayMetrics.widthPixels
    } catch (e: Exception) {
        context.resources.displayMetrics.widthPixels
    }

    /**
     * 전면 카메라 구멍(컷아웃)의 화면 좌표를 구합니다.
     * 컷아웃이 없으면 상태 표시줄 높이를 기준으로 위쪽 가운데에 안전하게 대체합니다.
     */
    private fun readCutoutAnchor(screenW: Int): CutoutAnchor {
        val fallbackBase = dp(FALLBACK_STATUS_BAR_DP)
        try {
            val metrics = windowManager.currentWindowMetrics
            val rects = metrics.windowInsets.displayCutout?.boundingRects
            val pick = rects
                ?.filter { it.width() > 0 && it.height() > 0 && it.top < dp(80f) }
                ?.minByOrNull { abs(it.centerX() - screenW / 2f) }
            if (pick != null) {
                val d = max(pick.width(), pick.height()).toFloat().coerceIn(dp(8f), dp(30f))
                return CutoutAnchor(
                    cx = pick.centerX().toFloat(),
                    cy = pick.centerY().toFloat(),
                    diameter = d,
                    top = pick.top.toFloat(),
                    bottom = pick.bottom.toFloat(),
                    exists = true
                )
            }
            val sbTop = try {
                metrics.windowInsets.getInsets(WindowInsets.Type.statusBars()).top
            } catch (e: Exception) {
                0
            }
            val base = if (sbTop > 0) sbTop.toFloat() else fallbackBase
            return CutoutAnchor(
                cx = screenW / 2f,
                cy = base / 2f,
                diameter = dp(10f),
                top = base,
                bottom = base,
                exists = false
            )
        } catch (e: Exception) {
            return CutoutAnchor(
                cx = screenW / 2f,
                cy = fallbackBase / 2f,
                diameter = dp(10f),
                top = fallbackBase,
                bottom = fallbackBase,
                exists = false
            )
        }
    }

    private fun ensureView(): PillView {
        val existing = pillView
        if (existing != null) return existing
        val created = PillView(context)
        created.setOnClickListener { hide(immediate = false) }
        pillView = created
        return created
    }

    /**
     * 응답 글을 다이나믹 아일랜드 알약으로 띄웁니다. 이미 떠 있으면 내용만 바꾸고
     * 자동 닫힘 시간을 다시 셉니다.
     *
     * @param text 본문 (앞의 "[Gemini] "/"[Groq] " 태그는 떼어 작은 한 글자 표시로 바꿉니다)
     * @param provider "Gemini" / "Groq" / null
     * @param statusColor 앞쪽 상태 점 색 (듣기=초록, 처리·응답=파랑, 경고=주황, 정지=빨강)
     */
    fun show(text: String, provider: String?, statusColor: Int) {
        val clean = text.trim()
        if (clean.isEmpty()) return
        val view = ensureView()
        val screenW = screenWidthPx()
        val metrics = view.prepare(clean, provider, statusColor, screenW)
        updateAutoHide(metrics.autoHideMs)

        if (!visible) {
            // 1) 새 창을 (카메라 구멍 + 알약)을 감싸는 크기로 화면 맨 위 가운데에 겹쳐 놓습니다.
            val lp = WindowManager.LayoutParams(
                metrics.windowW,
                metrics.windowH,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                    WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT
            ).apply {
                gravity = Gravity.TOP or Gravity.START
                x = metrics.windowX
                y = metrics.windowY
                layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
                fitInsetsTypes = 0
                title = "NoahVoiceReplyPill"
            }
            cancelAnimator()
            view.resetToStart(metrics)
            try {
                windowManager.addView(view, lp)
            } catch (e: Exception) {
                return
            }
            params = lp
            currentMetrics = metrics
            visible = true
            view.visibility = View.VISIBLE

            // 2) 카메라 구멍 점 → 알약으로 쏙 커지는 등장 애니메이션 (감속 스프링 느낌)
            val anim = ValueAnimator.ofFloat(0f, 1f)
            anim.duration = EMERGE_MS
            anim.interpolator = PathInterpolator(0.16f, 1f, 0.3f, 1f)
            anim.addUpdateListener { va ->
                if (!visible || currentMetrics !== metrics) return@addUpdateListener
                val t = va.animatedValue as Float
                val f = va.animatedFraction
                view.applyEmerge(metrics, t, f)
            }
            anim.addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    if (animator === animation) animator = null
                    if (visible && currentMetrics === metrics) {
                        view.applyRest(metrics)
                    }
                }
            })
            animator = anim
            anim.start()
        } else {
            // 이미 떠 있으면: 현재 알약 모양에서 새 내용의 알약 크기로 짧게 모프합니다.
            val lp = params ?: return
            val old = view.snapshot()
            val oldLeftScreen = lp.x + old.left
            val oldRightScreen = lp.x + old.right
            val oldTopScreen = lp.y + old.top
            val oldBottomScreen = lp.y + old.bottom
            val oldCorner = old.radius

            val sizeChanged = lp.width != metrics.windowW || lp.height != metrics.windowH ||
                lp.x != metrics.windowX || lp.y != metrics.windowY
            if (sizeChanged) {
                lp.width = metrics.windowW
                lp.height = metrics.windowH
                lp.x = metrics.windowX
                lp.y = metrics.windowY
                try {
                    windowManager.updateViewLayout(view, lp)
                } catch (e: Exception) {
                    // 창이 사라진 순간이면 무시합니다.
                }
            }
            val startLeft = oldLeftScreen - metrics.windowX
            val startRight = oldRightScreen - metrics.windowX
            val startTop = oldTopScreen - metrics.windowY
            val startBottom = oldBottomScreen - metrics.windowY

            currentMetrics = metrics
            cancelAnimator()
            view.resetToRest(metrics, contentAlpha = 0.35f)
            val anim = ValueAnimator.ofFloat(0f, 1f)
            anim.duration = RETARGET_MS
            anim.interpolator = PathInterpolator(0.2f, 1f, 0.3f, 1f)
            anim.addUpdateListener { va ->
                if (!visible || currentMetrics !== metrics) return@addUpdateListener
                val t = va.animatedValue as Float
                view.applyRetarget(
                    metrics,
                    startLeft, startTop, startRight, startBottom, oldCorner,
                    t
                )
            }
            anim.addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    if (animator === animation) animator = null
                    if (visible && currentMetrics === metrics) {
                        view.applyRest(metrics)
                    }
                }
            })
            animator = anim
            anim.start()
        }
    }

    private fun updateAutoHide(ms: Long) {
        hideRunnable?.let { mainHandler.removeCallbacks(it) }
        val runnable = Runnable { hide(immediate = false) }
        hideRunnable = runnable
        mainHandler.postDelayed(runnable, ms)
    }

    /** 알약을 탭하거나 자동 시간이 되면 카메라 구멍 쪽으로 빨려 들어가듯 닫습니다. */
    fun hide(immediate: Boolean = false) {
        hideRunnable?.let { mainHandler.removeCallbacks(it) }
        hideRunnable = null
        if (!visible) {
            if (immediate) removeWindowNow()
            return
        }
        val view = pillView ?: run { visible = false; return }
        val metrics = currentMetrics
        if (immediate || metrics == null) {
            cancelAnimator()
            visible = false
            currentMetrics = null
            removeWindowNow()
            return
        }
        cancelAnimator()
        val snap = view.snapshot()
        val startLeft = snap.left
        val startRight = snap.right
        val startTop = snap.top
        val startBottom = snap.bottom
        val startRadius = snap.radius
        val startContentAlpha = snap.contentAlpha
        val startContentScale = snap.contentScale
        val dot = metrics.dotDiameter
        val dotLeft = (metrics.camLocalX - dot / 2f).coerceIn(0f, max(0f, metrics.windowW - dot))
        val dotTop = (metrics.camLocalY - dot / 2f).coerceIn(0f, max(0f, metrics.windowH - dot))

        val anim = ValueAnimator.ofFloat(0f, 1f)
        anim.duration = HIDE_MS
        anim.interpolator = PathInterpolator(0.45f, 0f, 0.85f, 0.25f)
        anim.addUpdateListener { va ->
            val t = va.animatedValue as Float
            val f = va.animatedFraction
            val left = lerp(startLeft, dotLeft, t)
            val top = lerp(startTop, dotTop, t)
            val right = lerp(startRight, dotLeft + dot, t)
            val bottom = lerp(startBottom, dotTop + dot, t)
            val radius = lerp(startRadius, dot / 2f, t)
            val pillAlpha = if (f < 0.78f) 1f else (1f - ((f - 0.78f) / 0.22f)).coerceIn(0f, 1f)
            val contentFade = (1f - (f / 0.35f)).coerceIn(0f, 1f)
            val contentAlpha = startContentAlpha * contentFade
            val contentScale = lerp(startContentScale, 0.78f, 1f - contentFade)
            view.applyMorph(left, top, right, bottom, radius, pillAlpha, contentAlpha, contentScale)
        }
        var cancelled = false
        anim.addListener(object : AnimatorListenerAdapter() {
            override fun onAnimationCancel(animation: Animator) {
                cancelled = true
            }

            override fun onAnimationEnd(animation: Animator) {
                if (animator === animation) animator = null
                if (cancelled) return
                visible = false
                currentMetrics = null
                removeWindowNow()
            }
        })
        animator = anim
        anim.start()
    }

    /** 패널을 펼쳤을 때처럼 즉시 없애야 할 때 */
    fun hideImmediately() {
        hide(immediate = true)
    }

    private fun removeWindowNow() {
        val view = pillView ?: return
        try {
            if (view.isAttachedToWindow) windowManager.removeViewImmediate(view)
        } catch (e: Exception) {
            // 이미 화면에서 사라졌으면 무시합니다.
        }
    }

    private fun cancelAnimator() {
        val a = animator
        animator = null
        try {
            a?.cancel()
        } catch (e: Exception) {
            // 무시합니다.
        }
    }

    /** 서비스가 끝날 때 모든 창과 애니메이션을 정리합니다. */
    fun destroy() {
        hideRunnable?.let { mainHandler.removeCallbacks(it) }
        hideRunnable = null
        cancelAnimator()
        visible = false
        currentMetrics = null
        removeWindowNow()
        pillView = null
        params = null
    }

    private fun lerp(a: Float, b: Float, t: Float): Float = a + (b - a) * t

    private fun withAlpha(color: Int, alpha: Float): Int {
        val a = (Color.alpha(color) * alpha.coerceIn(0f, 1f)).toInt().coerceIn(0, 255)
        return (color and 0x00FFFFFF) or (a shl 24)
    }

    private fun blackWithAlpha(alpha: Float): Int =
        (alpha.coerceIn(0f, 1f) * 255f).toInt().coerceIn(0, 255) shl 24

    // ------------------------------------------------------------------ 알약 본체 뷰

    private inner class PillView(ctx: Context) : View(ctx) {

        private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = dp(0.5f)
        }
        private val haloPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }

        /** 0.6.1: 아주 작은 한 글자 제공자 표시 (G / Q) */
        private val glyphPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = GLYPH_COLOR
            textSize = sp(GLYPH_SP)
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            letterSpacing = 0.02f
        }
        private val bodyPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = TEXT_COLOR
            textSize = sp(TEXT_SP)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        }

        private val clipPath = Path()
        private val pillRect = RectF()
        private val strokeRect = RectF()

        // 현재 그려질 알약 모양 (view-local px)
        private var shapeLeft = 0f
        private var shapeTop = 0f
        private var shapeRight = 0f
        private var shapeBottom = 0f
        private var shapeRadius = 0f
        private var shapeAlpha = 1f

        // 내용 (알약 기준 좌표)
        private var contentAlpha = 1f
        private var contentScale = 1f
        private var statusColor: Int = COLOR_PROCESSING
        private var providerGlyph: String? = null
        private var bodyLayout: StaticLayout? = null
        private var textLeft = 0f
        private var textTop = 0f
        private var dotCx = 0f
        private var dotCy = 0f
        private var dotRadius = 0f
        private var glyphX = 0f
        private var glyphBaseline = 0f
        private var hasGlyph = false

        init {
            isClickable = true
            isFocusable = false
            contentDescription = null
            // 등장/숨김 프레임을 GPU 레이어에서 매끄럽게 그립니다. (프레임당 레이아웃 없음)
            setLayerType(View.LAYER_TYPE_HARDWARE, null)
        }

        /** 프레임마다 레이아웃 패스를 일으키지 않고 다음 프레임에 다시 그리기만 예약합니다. */
        private fun requestRedraw() {
            postInvalidateOnAnimation()
        }

        /**
         * 글자 크기·줄바꿈·카메라 구멍 위치를 재서 초슬림 알약과 창의 최종 크기·위치를 정합니다.
         * 측정만 할 뿐 창을 만들거나 레이아웃 패스를 일으키지 않습니다.
         */
        fun prepare(text: String, provider: String?, status: Int, screenW: Int): PillMetrics {
            val anchor = readCutoutAnchor(screenW)

            val padH = dp(PAD_H_DP)
            val padV = dp(PAD_V_DP)
            val dotD = dp(DOT_DP)
            val dotGap = dp(DOT_GAP_DP)
            val glyphGap = dp(GLYPH_GAP_DP)

            // 제공자 표시: 아주 작은 한 글자 (G / Q)만 옅게
            val glyph = provider
                ?.trim()
                ?.takeIf { it.isNotEmpty() }
                ?.let { it.substring(0, 1).uppercase(Locale.ROOT) }
            val glyphW = if (glyph != null) glyphPaint.measureText(glyph) + glyphGap else 0f

            val maxPillW = min(screenW * MAX_PILL_WIDTH_PERCENT, screenW - dp(16f))
                .coerceAtLeast(dp(110f))
            val innerLeft = padH + dotD + dotGap + glyphW
            val textMaxW = (maxPillW - innerLeft - padH).coerceAtLeast(dp(60f))

            val layout = StaticLayout.Builder
                .obtain(text, 0, text.length, bodyPaint, ceil(textMaxW).toInt())
                .setAlignment(Layout.Alignment.ALIGN_NORMAL)
                .setLineSpacing(0f, 1.05f)
                .setIncludePad(false)
                .setMaxLines(MAX_TEXT_LINES)
                .setEllipsize(TextUtils.TruncateAt.END)
                .build()

            var widest = 0f
            for (i in 0 until layout.lineCount) {
                widest = max(widest, layout.getLineWidth(i))
            }

            val contentW = innerLeft + widest + padH
            val pillW = ceil(
                contentW.coerceIn(dp(MIN_PILL_WIDTH_DP), maxPillW)
            )
            val textH = layout.height.toFloat()
            val multiline = layout.lineCount > 1
            // 0.6.4: 한 줄은 27.5dp 밸런스, 두 줄은 위아래 5dp 여백만 남기고 꼭 필요한 만큼만
            val pillH = if (multiline) {
                ceil(textH + padV * 2f)
            } else {
                ceil(max(dp(COMPACT_HEIGHT_DP), textH + padV * 2f))
            }
            val corner = if (multiline) {
                min(dp(MULTILINE_CORNER_DP), pillH / 2f)
            } else {
                pillH / 2f
            }

            // 카메라 구멍 바로 아래에 바짝 붙입니다. (렌즈를 덮지 않음)
            val pillTopScreen = max(dp(1f), anchor.bottom + dp(LENS_GAP_DP))
            val centerX = screenW / 2f
            val pillLeftScreen = (centerX - pillW / 2f)
                .coerceIn(dp(4f), max(dp(4f), screenW - pillW - dp(4f)))

            // 창은 (카메라 구멍 점 ∪ 알약) + 아주 얇은 여유(그림자·헤어라인)만 감쌉니다.
            val halo = dp(HALO_DP)
            val dotCxScreen = if (anchor.exists) anchor.cx else centerX
            val dotCyScreen = if (anchor.exists) anchor.cy else pillTopScreen
            val holeD = if (anchor.exists) {
                anchor.diameter.coerceIn(dp(8f), dp(30f))
            } else {
                dp(10f)
            }
            val minX = min(pillLeftScreen, dotCxScreen - holeD / 2f) - halo
            val maxX = max(pillLeftScreen + pillW, dotCxScreen + holeD / 2f) + halo
            val minY = min(pillTopScreen, dotCyScreen - holeD / 2f) - halo
            val maxY = max(pillTopScreen + pillH, dotCyScreen + holeD / 2f) + halo

            val windowX = floor(max(0f, minX)).toInt()
            val windowY = floor(max(0f, minY)).toInt()
            val windowRight = ceil(min(screenW.toFloat(), maxX)).toInt()
            val windowBottom = ceil(maxY).toInt()
            val windowW = (windowRight - windowX).coerceAtLeast(1)
            val windowH = (windowBottom - windowY).coerceAtLeast(1)

            val pillLeft = pillLeftScreen - windowX
            val pillTop = pillTopScreen - windowY

            // 내용 위치 (알약 기준 좌표)
            val lineCenterY = (layout.getLineTop(0) + layout.getLineBottom(0)) / 2f
            val textTopLocal = (pillH - textH) / 2f

            providerGlyph = glyph
            hasGlyph = glyph != null
            statusColor = status
            bodyLayout = layout
            textLeft = innerLeft
            textTop = textTopLocal
            dotRadius = dotD / 2f
            dotCx = padH + dotD / 2f
            dotCy = textTopLocal + lineCenterY
            glyphX = padH + dotD + dotGap
            glyphBaseline = textTopLocal + lineCenterY - (glyphPaint.ascent() + glyphPaint.descent()) / 2f

            val autoHide = (BASE_SHOW_MS + (text.length - 20).coerceAtLeast(0) * 55L)
                .coerceAtMost(MAX_SHOW_MS)
            return PillMetrics(
                windowW = windowW,
                windowH = windowH,
                windowX = windowX,
                windowY = windowY,
                pillLeft = pillLeft,
                pillTop = pillTop,
                pillW = pillW,
                pillH = pillH,
                corner = corner,
                camLocalX = dotCxScreen - windowX,
                camLocalY = dotCyScreen - windowY,
                dotDiameter = holeD,
                autoHideMs = autoHide
            )
        }

        fun resetToStart(m: PillMetrics) {
            val dot = m.dotDiameter
            val cx = m.camLocalX.coerceIn(dot / 2f, max(dot / 2f, m.windowW - dot / 2f))
            val cy = m.camLocalY.coerceIn(dot / 2f, max(dot / 2f, m.windowH - dot / 2f))
            shapeLeft = cx - dot / 2f
            shapeRight = cx + dot / 2f
            shapeTop = cy - dot / 2f
            shapeBottom = cy + dot / 2f
            shapeRadius = dot / 2f
            shapeAlpha = 1f
            contentAlpha = 0f
            contentScale = 0.9f
            requestRedraw()
        }

        fun resetToRest(m: PillMetrics, contentAlpha: Float = 1f) {
            shapeLeft = m.pillLeft
            shapeTop = m.pillTop
            shapeRight = m.pillLeft + m.pillW
            shapeBottom = m.pillTop + m.pillH
            shapeRadius = m.corner
            shapeAlpha = 1f
            this.contentAlpha = contentAlpha
            contentScale = 1f
            requestRedraw()
        }

        fun applyRest(m: PillMetrics) {
            resetToRest(m, contentAlpha = 1f)
        }

        fun applyEmerge(m: PillMetrics, t: Float, f: Float) {
            val dot = m.dotDiameter
            val cx = m.camLocalX.coerceIn(dot / 2f, max(dot / 2f, m.windowW - dot / 2f))
            val cy = m.camLocalY.coerceIn(dot / 2f, max(dot / 2f, m.windowH - dot / 2f))
            val startLeft = cx - dot / 2f
            val startRight = cx + dot / 2f
            val startTop = cy - dot / 2f
            val startBottom = cy + dot / 2f
            shapeLeft = lerp(startLeft, m.pillLeft, t)
            shapeTop = lerp(startTop, m.pillTop, t)
            shapeRight = lerp(startRight, m.pillLeft + m.pillW, t)
            shapeBottom = lerp(startBottom, m.pillTop + m.pillH, t)
            shapeRadius = lerp(dot / 2f, m.corner, t)
            shapeAlpha = 1f
            val c = ((f - 0.28f) / 0.62f).coerceIn(0f, 1f)
            contentAlpha = c
            contentScale = lerp(0.9f, 1f, c)
            requestRedraw()
        }

        fun applyRetarget(
            m: PillMetrics,
            startLeft: Float,
            startTop: Float,
            startRight: Float,
            startBottom: Float,
            startRadius: Float,
            t: Float
        ) {
            shapeLeft = lerp(startLeft, m.pillLeft, t)
            shapeTop = lerp(startTop, m.pillTop, t)
            shapeRight = lerp(startRight, m.pillLeft + m.pillW, t)
            shapeBottom = lerp(startBottom, m.pillTop + m.pillH, t)
            shapeRadius = lerp(startRadius, m.corner, t)
            shapeAlpha = 1f
            contentAlpha = 0.35f + 0.65f * t
            contentScale = 1f
            requestRedraw()
        }

        fun applyMorph(
            left: Float,
            top: Float,
            right: Float,
            bottom: Float,
            radius: Float,
            alpha: Float,
            cAlpha: Float,
            cScale: Float
        ) {
            shapeLeft = left
            shapeTop = top
            shapeRight = right
            shapeBottom = bottom
            shapeRadius = radius
            shapeAlpha = alpha
            contentAlpha = cAlpha
            contentScale = cScale
            requestRedraw()
        }

        fun snapshot(): RectSnapshot = RectSnapshot(
            shapeLeft, shapeTop, shapeRight, shapeBottom, shapeRadius, contentAlpha, contentScale
        )

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val w = shapeRight - shapeLeft
            val h = shapeBottom - shapeTop
            if (w <= 0.5f || h <= 0.5f || shapeAlpha <= 0.001f) return
            val r = shapeRadius.coerceIn(0f, min(w, h) / 2f)
            pillRect.set(shapeLeft, shapeTop, shapeRight, shapeBottom)

            // 1) 아주 옅은 부드러운 그림자 (아이폰 아일랜드처럼 가볍게만 — 두께감을 더하지 않게 1.2dp)
            val shadow = dp(1.2f)
            haloPaint.color = blackWithAlpha(0.16f * shapeAlpha)
            canvas.drawRoundRect(
                pillRect.left - shadow, pillRect.top - shadow * 0.3f,
                pillRect.right + shadow, pillRect.bottom + shadow * 1.2f,
                r + shadow, r + shadow, haloPaint
            )

            // 2) 순수 피치 블랙 알약 채우기 (#000000)
            fillPaint.color = withAlpha(FILL_COLOR, shapeAlpha)
            canvas.drawRoundRect(pillRect, r, r, fillPaint)

            // 3) 알약 모양으로 클리핑한 뒤 내용(상태 점·한 글자 표시·글자)을 그립니다.
            val saved = canvas.save()
            clipPath.reset()
            clipPath.addRoundRect(pillRect, r, r, Path.Direction.CW)
            canvas.clipPath(clipPath)

            val layout = bodyLayout
            val m = currentMetrics
            if (layout != null && m != null && contentAlpha > 0.01f) {
                val pivotX = m.pillLeft + m.pillW / 2f
                val pivotY = m.pillTop + m.pillH / 2f
                val blockSaved = canvas.save()
                canvas.scale(contentScale, contentScale, pivotX, pivotY)

                val baseLeft = m.pillLeft
                val baseTop = m.pillTop
                val a = contentAlpha.coerceIn(0f, 1f)

                // 상태 점: 아주 옅은 빛무리 + 또렷한 5.5dp 점
                val cx = baseLeft + dotCx
                val cy = baseTop + dotCy
                dotPaint.color = withAlpha(statusColor, 0.22f * a)
                canvas.drawCircle(cx, cy, dotRadius * 1.7f, dotPaint)
                dotPaint.color = withAlpha(statusColor, a)
                canvas.drawCircle(cx, cy, dotRadius, dotPaint)

                // 제공자 한 글자 표시 (G / Q)
                val glyph = providerGlyph
                if (hasGlyph && !glyph.isNullOrEmpty()) {
                    glyphPaint.color = withAlpha(GLYPH_COLOR, a)
                    canvas.drawText(glyph, baseLeft + glyphX, baseTop + glyphBaseline, glyphPaint)
                }

                // 본문 글자 (11.5sp 흰색, 최대 2줄, 말줄임)
                bodyPaint.color = withAlpha(TEXT_COLOR, a)
                val bodySaved = canvas.save()
                canvas.translate(baseLeft + textLeft, baseTop + textTop)
                layout.draw(canvas)
                canvas.restoreToCount(bodySaved)

                canvas.restoreToCount(blockSaved)
            }
            canvas.restoreToCount(saved)

            // 4) 눈에 띄지 않을 만큼 옅은 헤어라인 테두리 (#14FFFFFF)
            val sw = strokePaint.strokeWidth
            if (w > sw && h > sw) {
                val inset = sw / 2f
                strokeRect.set(
                    pillRect.left + inset, pillRect.top + inset,
                    pillRect.right - inset, pillRect.bottom - inset
                )
                val sr = (r - inset).coerceAtLeast(0f)
                strokePaint.color = withAlpha(HAIRLINE_COLOR, shapeAlpha)
                canvas.drawRoundRect(strokeRect, sr, sr, strokePaint)
            }
        }
    }
}
