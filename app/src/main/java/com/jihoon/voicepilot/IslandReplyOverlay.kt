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
import android.view.WindowManager
import android.view.animation.PathInterpolator
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * NoahVoice 0.5.6: 화면 맨 위 가운데 **전면 카메라 펀치홀**에 최대한 붙어 내려오는
 * "다이나믹 아일랜드" 스타일의 응답 말풍선 창입니다.
 *
 * - [WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY] +
 *   [WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES] +
 *   `fitInsetsTypes = 0` + `FLAG_LAYOUT_IN_SCREEN | FLAG_LAYOUT_NO_LIMITS` 으로
 *   상태 표시줄·카메라 구멍 영역까지 덮는 최상단에 창을 놓습니다.
 * - 카메라 구멍 위치는 `currentWindowMetrics.windowInsets.displayCutout?.boundingRects` 에서
 *   가운데에 가장 가까운 컷아웃 사각형으로 구하고, 없으면 화면 가운데·위 8dp 로 안전하게 대체합니다.
 * - 알약 본체는 딥 매트 블랙(#F20A0A0A), 둥근 모서리(최대 28dp), 흐린 테두리(#2AFFFFFF)와
 *   은은한 그림자를 [PillView.onDraw] 에서 직접 그립니다. (텍스트·상태 점·제공자 라벨도 캔버스에 직접)
 * - 등장: 카메라 구멍 크기의 점에서 알약으로 **쏙 커지고**, 사라짐: 알약이 카메라 구멍 속으로
 *   **빨려 들어가듯** 줄어듭니다. 애니메이션 프레임마다 `requestLayout()` /
 *   `updateViewLayout()` 는 한 번도 부르지 않고 `invalidate()` 만 사용합니다.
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

        private const val FILL_COLOR = 0xF20A0A0A.toInt()
        private const val STROKE_COLOR = 0x2AFFFFFF
        private const val MAX_TEXT_LINES = 4
        private const val BASE_SHOW_MS = 8_000L
        private const val MAX_SHOW_MS = 12_000L
        private const val EMERGE_MS = 330L
        private const val HIDE_MS = 250L
        private const val RETARGET_MS = 190L
    }

    private val mainHandler = Handler(Looper.getMainLooper())

    private var pillView: PillView? = null
    private var params: WindowManager.LayoutParams? = null
    private var visible = false
    private var animator: ValueAnimator? = null
    private var hideRunnable: Runnable? = null
    private var currentMetrics: PillMetrics? = null
    private var currentCorner: Float = 0f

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

    /** 컷아웃(전면 카메라 구멍)의 화면 좌표를 구합니다. 없으면 위쪽 가운데로 안전하게 대체합니다. */
    private fun readCutoutAnchor(screenW: Int): CutoutAnchor {
        val fallbackCy = dp(22f)
        return try {
            val rects = windowManager.currentWindowMetrics.windowInsets.displayCutout?.boundingRects
            val pick = rects
                ?.filter { it.width() > 0 && it.height() > 0 && it.top < dp(80f) }
                ?.minByOrNull { abs(it.centerX() - screenW / 2f) }
            if (pick != null) {
                val d = max(pick.width(), pick.height()).toFloat().coerceIn(dp(8f), dp(30f))
                CutoutAnchor(
                    cx = pick.centerX().toFloat(),
                    cy = pick.centerY().toFloat(),
                    diameter = d,
                    top = pick.top.toFloat(),
                    bottom = pick.bottom.toFloat(),
                    exists = true
                )
            } else {
                CutoutAnchor(screenW / 2f, fallbackCy, dp(18f), dp(6f), dp(22f), false)
            }
        } catch (e: Exception) {
            CutoutAnchor(screenW / 2f, fallbackCy, dp(18f), dp(6f), dp(22f), false)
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
     * @param text 본문 (필요하면 맨 앞의 "[Gemini] "/"[Groq] " 태그는 떼어 헤더에 표시합니다)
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
            // 1) 새 창을 알약 크기(그림자 여유 포함)로 화면 맨 위 가운데에 겹쳐 놓습니다.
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

            // 2) 카메라 구멍 점 → 알약으로 쏙 커지는 등장 애니메이션
            val anim = ValueAnimator.ofFloat(0f, 1f)
            anim.duration = EMERGE_MS
            anim.interpolator = PathInterpolator(0.2f, 0.9f, 0.25f, 1f)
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
                        currentCorner = metrics.corner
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
            anim.interpolator = PathInterpolator(0.2f, 0.8f, 0.25f, 1f)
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
                        currentCorner = metrics.corner
                    }
                }
            })
            animator = anim
            anim.start()
        }
    }

    // show() 안에서만 쓰는 임시 값 (실수로 필드처럼 보이지 않게 private)
    private fun updateAutoHide(ms: Long) {
        hideRunnable?.let { mainHandler.removeCallbacks(it) }
        val runnable = Runnable { hide(immediate = false) }
        hideRunnable = runnable
        mainHandler.postDelayed(runnable, ms)
    }

    /** 알약을 탭하거나 자동 시간이 되면 카메라 구멍 속으로 빨려 들어가듯 닫습니다. */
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
            val contentScale = lerp(startContentScale, 0.72f, contentFade.let { 1f - it })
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
            strokeWidth = dp(1f)
        }
        private val haloPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }

        private val labelPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xB8FFFFFF.toInt()
            textSize = sp(10.5f)
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            letterSpacing = 0.05f
        }
        private val bodyPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFFFFFFFF.toInt()
            textSize = sp(14f)
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.NORMAL)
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

        // 내용
        private var contentAlpha = 1f
        private var contentScale = 1f
        private var statusColor: Int = COLOR_PROCESSING
        private var providerLabel: String? = null
        private var bodyLayout: StaticLayout? = null
        private var contentLeft = 0f
        private var contentTop = 0f
        private var headerHeight = 0f
        private var headerGap = 0f
        private var textHeight = 0f
        private var padH = 0f
        private var dotRadius = 0f
        private var contentBlockHeight = 0f

        init {
            isClickable = true
            isFocusable = false
            contentDescription = null
            // 등장/숨김 프레임을 GPU 레이어에서 매끄럽게 그립니다. (프레임당 레이아웃 없음)
            setLayerType(View.LAYER_TYPE_HARDWARE, null)
        }

        /**
         * 글자 크기·줄바꿈·카메라 구멍 위치를 재서 알약과 창의 최종 크기·위치를 정합니다.
         * 측정만 할 뿐 창을 만들거나 레이아웃 패스를 일으키지 않습니다.
         */
        fun prepare(text: String, provider: String?, status: Int, screenW: Int): PillMetrics {
            val anchor = readCutoutAnchor(screenW)
            val maxPillW = min(screenW - dp(14f), screenW * 0.90f).coerceAtLeast(dp(120f))
            val horizontalPad = dp(16f)
            val textMaxW = (maxPillW - horizontalPad * 2f).coerceAtLeast(dp(80f))

            val layout = StaticLayout.Builder
                .obtain(text, 0, text.length, bodyPaint, ceil(textMaxW).toInt())
                .setAlignment(Layout.Alignment.ALIGN_NORMAL)
                .setLineSpacing(0f, 1.16f)
                .setIncludePad(false)
                .setMaxLines(MAX_TEXT_LINES)
                .setEllipsize(TextUtils.TruncateAt.END)
                .build()

            var widest = 0f
            for (i in 0 until layout.lineCount) {
                widest = max(widest, layout.getLineWidth(i))
            }

            val dRadius = dp(3.6f)
            val dotBox = dRadius * 1.8f * 2f
            val labelW = if (provider.isNullOrEmpty()) 0f else labelPaint.measureText(provider)
            val headerW = dotBox + if (provider.isNullOrEmpty()) 0f else dp(4f) + labelW
            val headerH = max(dp(13f), dotBox)

            val contentW = max(widest, headerW)
            val minPillW = dp(150f)
            val pillW = ceil((contentW + horizontalPad * 2f).coerceIn(minPillW, maxPillW))
            val textH = layout.height.toFloat()
            val hGap = dp(3f)
            val blockH = headerH + hGap + textH

            // 카메라 구멍 아래로 글자가 가리지 않도록 위쪽 여백을 둡니다.
            val pillTopScreen: Float
            val localContentTop: Float
            if (anchor.exists) {
                pillTopScreen = max(0f, anchor.top - dp(4f))
                localContentTop = max(dp(10f), anchor.bottom + dp(6f) - pillTopScreen)
            } else {
                pillTopScreen = dp(8f)
                localContentTop = dp(12f)
            }
            val bottomPad = dp(13f)
            val pillH = ceil(localContentTop + blockH + bottomPad).coerceAtLeast(dp(44f))
            val corner = min(dp(28f), pillH / 2f)

            // 은은한 그림자를 그릴 수 있게 사방 4dp 여유를 둔 창 안에 알약을 놓습니다.
            val halo = dp(4f)
            val centerLeftScreen = (screenW - pillW) / 2f
            val windowX = kotlin.math.floor(centerLeftScreen - halo).toInt().coerceAtLeast(0)
            val windowY = kotlin.math.floor(pillTopScreen - halo).toInt().coerceAtLeast(0)
            val pillLeft = centerLeftScreen - windowX
            val pillTop = pillTopScreen - windowY
            val windowW = ceil(pillLeft + pillW + halo).toInt().coerceAtLeast(1)
            val windowH = ceil(pillTop + pillH + halo).toInt().coerceAtLeast(1)

            // 내용 상태 저장 (알약 기준 좌표)
            providerLabel = provider
            statusColor = status
            bodyLayout = layout
            contentLeft = max(horizontalPad, (pillW - contentW) / 2f)
            contentTop = localContentTop
            headerHeight = headerH
            headerGap = hGap
            textHeight = textH
            padH = horizontalPad
            dotRadius = dRadius
            contentBlockHeight = blockH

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
                camLocalX = anchor.cx - windowX,
                camLocalY = anchor.cy - windowY,
                dotDiameter = anchor.diameter.coerceIn(dp(8f), dp(30f)),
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
            contentScale = 0.86f
            invalidate()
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
            invalidate()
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
            val c = ((f - 0.32f) / 0.60f).coerceIn(0f, 1f)
            contentAlpha = c
            contentScale = lerp(0.86f, 1f, c)
            invalidate()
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
            invalidate()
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
            invalidate()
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

            // 1) 은은한 그림자 (알약 뒤로 살짝 퍼지는 두 겹)
            val shadow1 = dp(2.5f)
            haloPaint.color = blackWithAlpha(0.30f * shapeAlpha)
            canvas.drawRoundRect(
                pillRect.left - shadow1, pillRect.top - shadow1 * 0.4f,
                pillRect.right + shadow1, pillRect.bottom + shadow1 * 1.4f,
                r + shadow1, r + shadow1, haloPaint
            )
            val shadow2 = dp(1f)
            haloPaint.color = blackWithAlpha(0.22f * shapeAlpha)
            canvas.drawRoundRect(
                pillRect.left - shadow2, pillRect.top - shadow2 * 0.3f,
                pillRect.right + shadow2, pillRect.bottom + shadow2,
                r + shadow2, r + shadow2, haloPaint
            )

            // 2) 딥 매트 블랙 알약 채우기 (#F20A0A0A)
            fillPaint.color = withAlpha(FILL_COLOR, shapeAlpha)
            canvas.drawRoundRect(pillRect, r, r, fillPaint)

            // 3) 알약 모양으로 클리핑한 뒤 내용(상태 점·제공자·글자)을 그립니다.
            val saved = canvas.save()
            clipPath.reset()
            clipPath.addRoundRect(pillRect, r, r, Path.Direction.CW)
            canvas.clipPath(clipPath)

            val layout = bodyLayout
            if (layout != null && contentAlpha > 0.01f) {
                val baseLeft = currentMetrics?.pillLeft ?: shapeLeft
                val baseTop = currentMetrics?.pillTop ?: shapeTop
                val blockW = currentMetrics?.pillW ?: w
                val pivotX = baseLeft + blockW / 2f
                val pivotY = baseTop + contentTop + contentBlockHeight / 2f
                val blockSaved = canvas.save()
                canvas.scale(contentScale, contentScale, pivotX, pivotY)

                val originX = baseLeft + contentLeft
                val originY = baseTop + contentTop
                val headerCy = originY + headerHeight / 2f
                val glowRadius = dotRadius * 1.8f
                val dotBox = glowRadius * 2f
                val dotCx = originX + glowRadius
                val a = contentAlpha.coerceIn(0f, 1f)

                // 상태 점: 흐린 빛무리 + 또렷한 점
                dotPaint.color = withAlpha(statusColor, 0.26f * a)
                canvas.drawCircle(dotCx, headerCy, glowRadius, dotPaint)
                dotPaint.color = withAlpha(statusColor, a)
                canvas.drawCircle(dotCx, headerCy, dotRadius, dotPaint)

                // 제공자 라벨 [Gemini] / [Groq]
                val label = providerLabel
                if (!label.isNullOrEmpty()) {
                    labelPaint.color = withAlpha(0xB8FFFFFF.toInt(), a)
                    val baseline = headerCy - (labelPaint.ascent() + labelPaint.descent()) / 2f
                    canvas.drawText(label, originX + dotBox + dp(4f), baseline, labelPaint)
                }

                // 본문 글자 (최대 4줄, 말줄임)
                bodyPaint.color = withAlpha(0xFFFFFFFF.toInt(), a)
                val bodySaved = canvas.save()
                canvas.translate(originX, originY + headerHeight + headerGap)
                layout.draw(canvas)
                canvas.restoreToCount(bodySaved)

                canvas.restoreToCount(blockSaved)
            }
            canvas.restoreToCount(saved)

            // 4) 얇은 테두리 (#2AFFFFFF)
            val sw = strokePaint.strokeWidth
            if (w > sw && h > sw) {
                val inset = sw / 2f
                strokeRect.set(
                    pillRect.left + inset, pillRect.top + inset,
                    pillRect.right - inset, pillRect.bottom - inset
                )
                val sr = (r - inset).coerceAtLeast(0f)
                strokePaint.color = withAlpha(STROKE_COLOR, shapeAlpha)
                canvas.drawRoundRect(strokeRect, sr, sr, strokePaint)
            }
        }
    }
}
