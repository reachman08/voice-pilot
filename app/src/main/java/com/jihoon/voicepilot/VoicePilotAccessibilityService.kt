package com.jihoon.voicepilot

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.Context
import android.content.Intent
import android.graphics.Path
import android.graphics.Point
import android.graphics.Rect
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import java.util.Locale

/**
 * VoicePilot 의 "눈"과 "손" 역할을 하는 접근성 서비스입니다.
 *
 * - 눈: [dumpUiTree] 로 현재 화면의 글자·설명·좌표를 읽습니다.
 *       text / contentDescription 은 유니코드 원문을 그대로 보존하므로
 *       한국어·일본어·영어·아랍어 등 어떤 언어의 앱 화면도 읽을 수 있습니다.
 * - 손: [clickAt], [swipe], [performGlobalHome], [performGlobalBack] 같은 낮은 수준의 동작과
 *       2단계에서 추가한 [getScreenSize], [findEditableNode] 도우미를 제공합니다.
 *       실제 스크롤·입력·앱 열기 같은 높은 수준의 동작은 [ActionExecutor] 가 맡습니다.
 */
class VoicePilotAccessibilityService : AccessibilityService() {

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        VoicePilotLog.add(getString(R.string.log_accessibility_connected))
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // 현재 화면은 필요할 때 dumpUiTree() / rootInActiveWindow 로 읽습니다.
    }

    override fun onInterrupt() {
        VoicePilotLog.add(getString(R.string.log_accessibility_interrupted))
    }

    override fun onUnbind(intent: Intent?): Boolean {
        if (instance === this) {
            instance = null
        }
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        if (instance === this) {
            instance = null
        }
        super.onDestroy()
    }

    /**
     * 현재 화면의 UI 요소를 위에서 아래로(너비 우선) 읽어 요약 문자열로 돌려줍니다.
     *
     * 한 줄 예시:
     *   3. Button text="로그인" clickable=true bounds=(120,1830)-(960,1980)
     *
     * - text 와 contentDescription 은 자르거나 바꾸지 않고 유니코드 원문 그대로 넣습니다.
     *   (여러 줄 글자는 한 줄 요약에 넣기 위해 줄바꿈만 공백으로 바꿉니다.)
     * - 글자도 설명도 없고 누를 수도 없는 레이아웃 상자(LinearLayout 등)는 건너뜁니다.
     */
    fun dumpUiTree(maxNodes: Int = 300): String {
        val root = rootInActiveWindow
            ?: return getString(R.string.log_scan_needs_accessibility)

        val pkgName = root.packageName?.toString() ?: "-"
        val queue = ArrayList<AccessibilityNodeInfo>()
        queue.add(root)
        var head = 0
        var visited = 0

        // 0.5.8: 유튜브 광고 카드를 [AD-SKIP] 로 표시하기 위해 노드를 먼저 모읍니다.
        val collected = ArrayList<AccessibilityNodeInfo>()
        while (head < queue.size && visited < MAX_TREE_NODES) {
            val node = queue[head]
            head++
            visited++
            collected.add(node)
            for (i in 0 until node.childCount) {
                val child = node.getChild(i)
                if (child != null) {
                    queue.add(child)
                }
            }
        }

        // 0.5.8: 유튜브에서만 스폰서(광고) 카드에 [AD-SKIP] 표시를 붙입니다.
        val isYoutube = pkgName.lowercase(Locale.ROOT).contains("youtube")
        val adKeys: Set<AccessibilityNodeInfo> = if (isYoutube) findYoutubeAdKeys(collected) else emptySet()

        val lines = ArrayList<String>()
        for (node in collected) {
            if (lines.size >= maxNodes) break

            val text = node.text?.toString()?.toSingleLine() ?: ""
            val desc = node.contentDescription?.toString()?.toSingleLine() ?: ""
            val clickable = node.isClickable
            val scrollable = node.isScrollable
            val editable = node.isEditable
            val className = node.className?.toString()?.substringAfterLast('.') ?: "View"

            if (node.isVisibleToUser &&
                (text.isNotEmpty() || desc.isNotEmpty() || clickable || scrollable || editable)
            ) {
                val bounds = Rect()
                node.getBoundsInScreen(bounds)

                val parts = ArrayList<String>()
                parts.add(className)
                if (text.isNotEmpty()) parts.add("text=\"$text\"")
                if (desc.isNotEmpty() && desc != text) parts.add("desc=\"$desc\"")
                parts.add("clickable=$clickable")
                if (scrollable) parts.add("scrollable=true")
                if (editable) parts.add("editable=true")
                parts.add("bounds=(${bounds.left},${bounds.top})-(${bounds.right},${bounds.bottom})")
                if (adKeys.contains(node)) parts.add(AD_MARKER)

                val line = getString(R.string.log_ui_tree_line, lines.size + 1, parts.joinToString(" "))
                lines.add(line)
            }
        }

        val sb = StringBuilder()
        sb.append(getString(R.string.log_ui_tree_header, lines.size, pkgName, visited))
        if (adKeys.isNotEmpty()) {
            sb.append('\n').append(getString(R.string.log_ui_tree_ad_note))
        }
        for (line in lines) {
            sb.append('\n').append(line)
        }
        return sb.toString()
    }

    // ------------------------------------------------------------ 0.5.8: 유튜브 광고 카드 표시

    /**
     * 0.5.8: 유튜브 화면에서 "Sponsored"·"광고"·"広告" 같은 스폰서 배지가 붙은 카드와
     * 그 카드에 속한 모든 노드(제목·채널·썸네일 설명)의 key 를 모읍니다.
     * 배지에서 위로 최대 3칸까지 올라가되, 스크롤 목록이나 화면 높이의 55% 를 넘는 상자는
     * 카드가 아니라 목록 전체이므로 거기서 멈춥니다. (일반 영상까지 광고로 표시하지 않음)
     */
    private fun findYoutubeAdKeys(nodes: List<AccessibilityNodeInfo>): Set<AccessibilityNodeInfo> {
        val screen = getScreenSize()
        val maxCardHeight = screen.y * 0.55f
        val adKeys = HashSet<AccessibilityNodeInfo>()
        for (node in nodes) {
            if (!node.isVisibleToUser) continue
            val text = node.text?.toString().orEmpty()
            val desc = node.contentDescription?.toString().orEmpty()
            if (!isSponsoredBadge(text) && !isSponsoredBadge(desc)) continue
            adKeys.add(node)
            var current: AccessibilityNodeInfo? = node
            var depth = 0
            while (current != null && depth < 3) {
                val parent = try {
                    current.parent
                } catch (e: Exception) {
                    null
                } ?: break
                if (parent.isScrollable) break
                val bounds = Rect()
                parent.getBoundsInScreen(bounds)
                if (bounds.height() <= 0 || bounds.height() > maxCardHeight) break
                adKeys.add(parent)
                addSubtreeKeys(parent, adKeys, limit = 120)
                current = parent
                depth++
            }
        }
        return adKeys
    }

    private fun addSubtreeKeys(root: AccessibilityNodeInfo, out: MutableSet<AccessibilityNodeInfo>, limit: Int) {
        val q = ArrayList<AccessibilityNodeInfo>()
        q.add(root)
        var h = 0
        var count = 0
        while (h < q.size && count < limit) {
            val n = q[h]
            h++
            count++
            out.add(n)
            for (i in 0 until n.childCount) {
                val child = try {
                    n.getChild(i)
                } catch (e: Exception) {
                    null
                }
                if (child != null) q.add(child)
            }
        }
    }

    /** 0.5.8: 유튜브 광고 배지 글자인지 판별합니다. "Ad"·"PR" 같은 짧은 배지는 단어 전체가 정확히 그 말일 때만 인정합니다. */
    private fun isSponsoredBadge(raw: String): Boolean {
        val t = raw.trim().lowercase(Locale.ROOT).replace('\u3000', ' ')
        if (t.isEmpty()) return false
        for (badge in SPONSORED_BADGE_PHRASES) {
            if (t.contains(badge)) return true
        }
        for (token in t.split(' ', '·', ':', '|', '(', ')', '-', '/', ',', '.')) {
            if (token in SPONSORED_BADGE_WORDS) return true
        }
        return false
    }

    /**
     * 현재 화면 크기를 px 단위로 돌려줍니다.
     * WindowManager.currentWindowMetrics 를 먼저 쓰고, 값이 없으면 resources.displayMetrics 로 대신합니다.
     */
    fun getScreenSize(): Point {
        val wm = getSystemService(WindowManager::class.java)
        val bounds = wm?.currentWindowMetrics?.bounds
        if (bounds != null && bounds.width() > 0 && bounds.height() > 0) {
            return Point(bounds.width(), bounds.height())
        }
        val dm = resources.displayMetrics
        return Point(dm.widthPixels, dm.heightPixels)
    }

    /**
     * 글자를 입력할 수 있는(editable + enabled) 칸을 찾습니다.
     * 1) 현재 입력 포커스를 가진 칸 → 2) 다른 창(대화상자 등)의 포커스 칸 →
     * 3) 현재 화면에서 처음 만나는 editable 칸 순서로 찾습니다.
     */
    fun findEditableNode(): AccessibilityNodeInfo? {
        val root = rootInActiveWindow ?: return null

        val focused = try {
            root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
        } catch (e: Exception) {
            null
        }
        if (focused != null && focused.isEditable && focused.isEnabled) {
            return focused
        }

        try {
            for (window in windows) {
                val wRoot = window.root ?: continue
                val wFocused = try {
                    wRoot.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
                } catch (e: Exception) {
                    null
                }
                if (wFocused != null && wFocused.isEditable && wFocused.isEnabled) {
                    return wFocused
                }
            }
        } catch (e: Exception) {
            // 창 목록을 읽지 못해도 아래 첫 번째 입력 칸 탐색은 계속합니다.
        }

        return findFirstEditable(root)
    }

    private fun findFirstEditable(root: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        val queue = ArrayList<AccessibilityNodeInfo>()
        queue.add(root)
        var head = 0
        var visited = 0
        while (head < queue.size && visited < 600) {
            val node = queue[head]
            head++
            visited++
            if (node.isEditable && node.isEnabled && node.isVisibleToUser) {
                return node
            }
            for (i in 0 until node.childCount) {
                val child = node.getChild(i)
                if (child != null) {
                    queue.add(child)
                }
            }
        }
        return null
    }

    /**
     * 4단계: 지금 사용자가 보고 있는(포그라운드) 앱의 패키지 이름을 돌려줍니다.
     * 은행·결제·비밀번호 관리자 같은 민감한 앱을 감지해 화면 전송을 잠시 멈추는 데 씁니다.
     */
    fun foregroundPackage(): String? {
        val rootPkg = try {
            rootInActiveWindow?.packageName?.toString()
        } catch (e: Exception) {
            null
        }
        if (!rootPkg.isNullOrEmpty()) return rootPkg
        return try {
            windows.firstOrNull { it.isActive }?.root?.packageName?.toString()
                ?: windows.firstOrNull()?.root?.packageName?.toString()
        } catch (e: Exception) {
            null
        }
    }

    /** 지정한 화면 좌표(x, y)를 한 번 탭합니다. (2단계 자동 조작에서 사용) */
    fun clickAt(x: Float, y: Float): Boolean {
        val path = Path().apply { moveTo(x, y) }
        val stroke = GestureDescription.StrokeDescription(path, 0L, 60L)
        val gesture = GestureDescription.Builder().addStroke(stroke).build()
        val sent = dispatchGesture(gesture, null, null)
        VoicePilotLog.add(getString(R.string.log_click_at, x, y, sent.toString()))
        return sent
    }

    /** (x1, y1)에서 (x2, y2)로 durationMs 동안 손가락을 끌어 스와이프합니다. */
    fun swipe(x1: Float, y1: Float, x2: Float, y2: Float, durationMs: Long = 300L): Boolean {
        val path = Path().apply {
            moveTo(x1, y1)
            lineTo(x2, y2)
        }
        val stroke = GestureDescription.StrokeDescription(path, 0L, durationMs.coerceAtLeast(1L))
        val gesture = GestureDescription.Builder().addStroke(stroke).build()
        val sent = dispatchGesture(gesture, null, null)
        VoicePilotLog.add(getString(R.string.log_swipe, x1, y1, x2, y2, sent.toString()))
        return sent
    }

    /** 홈 버튼을 누른 것처럼 바탕 화면으로 돌아갑니다. */
    fun performGlobalHome(): Boolean {
        val sent = performGlobalAction(AccessibilityService.GLOBAL_ACTION_HOME)
        VoicePilotLog.add(getString(R.string.log_global_action, AccessibilityService.GLOBAL_ACTION_HOME, sent.toString()))
        return sent
    }

    /** 뒤로 가기 버튼을 누른 것처럼 이전 화면으로 돌아갑니다. */
    fun performGlobalBack(): Boolean {
        val sent = performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK)
        VoicePilotLog.add(getString(R.string.log_global_action, AccessibilityService.GLOBAL_ACTION_BACK, sent.toString()))
        return sent
    }

    /** 5.0: 알림·빠른 설정·최근 앱 같은 전역 동작을 실행하고 로그를 남깁니다. */
    fun performGlobalActionSafe(action: Int): Boolean {
        val sent = performGlobalAction(action)
        VoicePilotLog.add(getString(R.string.log_global_action, action, sent.toString()))
        return sent
    }

    // ------------------------------------------------------------ 5.0: 이름 기반 클릭 · 제스처 도우미

    /**
     * 5.0: 현재 활성 창(rootInActiveWindow)과 모든 상호작용 창(windows)의 루트 노드를 모읍니다.
     * 대화상자·키보드·오버레이처럼 별도 창에 뜬 버튼도 찾을 수 있게 합니다.
     */
    fun activeRoots(): List<AccessibilityNodeInfo> {
        val roots = ArrayList<AccessibilityNodeInfo>()
        try {
            rootInActiveWindow?.let { roots.add(it) }
        } catch (e: Exception) {
            // 활성 창을 읽지 못해도 windows 목록은 계속 봅니다.
        }
        try {
            for (window in windows) {
                val root = try {
                    window.root
                } catch (e: Exception) {
                    null
                } ?: continue
                if (roots.none { it.windowId == root.windowId }) {
                    roots.add(root)
                }
            }
        } catch (e: Exception) {
            // 창 목록을 읽지 못해도 활성 창은 이미 들어 있습니다.
        }
        return roots
    }

    /**
     * 5.0: text 또는 contentDescription 이 query 와 정확히 같거나 포함되는
     * 가장 짧고 정확한(visible) 노드를 찾습니다.
     * 우선순위: 정확히 일치 > 앞부분 일치 > 단어 경계 포함 > 부분 포함,
     * 같은 순위에서는 글자가 짧은 노드 → 화면 면적이 작은 노드 순으로 고릅니다.
     */
    fun findBestNodeByText(query: String): AccessibilityNodeInfo? {
        val q = normalizeLabel(query)
        if (q.isEmpty()) return null
        val screen = getScreenSize()
        var best: AccessibilityNodeInfo? = null
        var bestRank = Int.MAX_VALUE
        var bestLen = Int.MAX_VALUE
        var bestArea = Long.MAX_VALUE

        for (root in activeRoots()) {
            val queue = ArrayList<AccessibilityNodeInfo>()
            queue.add(root)
            var head = 0
            var visited = 0
            while (head < queue.size && visited < 1200) {
                val node = queue[head]
                head++
                visited++

                if (node.isVisibleToUser) {
                    val labels = ArrayList<String>(2)
                    node.text?.toString()?.let { labels.add(it) }
                    node.contentDescription?.toString()?.let { labels.add(it) }

                    if (labels.isNotEmpty()) {
                        val bounds = Rect()
                        node.getBoundsInScreen(bounds)
                        val onScreen = bounds.width() > 0 && bounds.height() > 0 &&
                            bounds.right > 0 && bounds.bottom > 0 &&
                            bounds.left < screen.x && bounds.top < screen.y
                        if (onScreen) {
                            val area = bounds.width().toLong() * bounds.height().toLong()
                            for (raw in labels) {
                                val norm = normalizeLabel(raw)
                                if (norm.isEmpty()) continue
                                val rank = when {
                                    norm == q -> 0
                                    norm.startsWith(q) -> 1
                                    norm.contains(q) -> if (isWordBoundaryMatch(norm, q)) 2 else 3
                                    else -> continue
                                }
                                val len = norm.length
                                val better = rank < bestRank ||
                                    (rank == bestRank && len < bestLen) ||
                                    (rank == bestRank && len == bestLen && area < bestArea)
                                if (better) {
                                    best = node
                                    bestRank = rank
                                    bestLen = len
                                    bestArea = area
                                }
                            }
                        }
                    }
                }

                for (i in 0 until node.childCount) {
                    val child = try {
                        node.getChild(i)
                    } catch (e: Exception) {
                        null
                    }
                    if (child != null) {
                        queue.add(child)
                    }
                }
            }
        }
        return best
    }

    private fun normalizeLabel(raw: String): String =
        raw.lowercase()
            .replace('\u3000', ' ')
            .replace(Regex("\\s+"), " ")
            .trim()

    private fun isWordBoundaryMatch(text: String, query: String): Boolean {
        var index = text.indexOf(query)
        while (index >= 0) {
            val before = index == 0 || !text[index - 1].isLetterOrDigit()
            val afterIndex = index + query.length
            val after = afterIndex >= text.length || !text[afterIndex].isLetterOrDigit()
            if (before && after) return true
            index = text.indexOf(query, index + 1)
        }
        return false
    }

    /** 5.0: 같은 좌표를 약 100ms 간격으로 두 번 탭합니다. (유튜브 10초 건너뛰기 등) */
    fun doubleTapAt(x: Float, y: Float, gapMs: Long = 100L): Boolean {
        val firstPath = Path().apply { moveTo(x, y) }
        val secondPath = Path().apply { moveTo(x, y) }
        val first = GestureDescription.StrokeDescription(firstPath, 0L, 50L)
        val second = GestureDescription.StrokeDescription(
            secondPath,
            50L + gapMs.coerceIn(30L, 400L),
            50L
        )
        val gesture = GestureDescription.Builder().addStroke(first).addStroke(second).build()
        val sent = dispatchGesture(gesture, null, null)
        VoicePilotLog.add(getString(R.string.log_double_tap, x, y, sent.toString()))
        return sent
    }

    /** 5.0: 지정한 좌표를 durationMs 동안 길게 누릅니다. (기본 600ms) */
    fun longPressAt(x: Float, y: Float, durationMs: Long = 600L): Boolean {
        val path = Path().apply { moveTo(x, y) }
        val stroke = GestureDescription.StrokeDescription(path, 0L, durationMs.coerceIn(100L, 3000L))
        val gesture = GestureDescription.Builder().addStroke(stroke).build()
        val sent = dispatchGesture(gesture, null, null)
        VoicePilotLog.add(getString(R.string.log_long_press, x, y, durationMs, sent.toString()))
        return sent
    }

    /**
     * 0.6.0: 두 손가락 핀치 줌 제스처. zoomIn=true 면 두 손가락을 바깥으로 벌려 확대, false 면 안쪽으로 모아 축소합니다.
     * 카메라 2배 확대, 사진 확대, 영상 편집 타임라인 줌에 씁니다.
     */
    fun pinchAt(cx: Float, cy: Float, zoomIn: Boolean, durationMs: Long = 320L): Boolean {
        val size = getScreenSize()
        val span = minOf(size.x, size.y) * 0.16f
        val start = (if (zoomIn) span * 0.35f else span * 1.10f).coerceAtMost(size.x / 2f - 8f)
        val end = (if (zoomIn) span * 1.10f else span * 0.35f).coerceAtMost(size.x / 2f - 8f)
        val x = cx.coerceIn(end + 4f, maxOf(end + 4f, size.x - end - 4f))
        val y = cy.coerceIn(4f, maxOf(4f, size.y - 4f))
        val p1 = Path().apply {
            moveTo(x - start, y)
            lineTo(x - end, y)
        }
        val p2 = Path().apply {
            moveTo(x + start, y)
            lineTo(x + end, y)
        }
        val dur = durationMs.coerceIn(80L, 1500L)
        val stroke1 = GestureDescription.StrokeDescription(p1, 0L, dur)
        val stroke2 = GestureDescription.StrokeDescription(p2, 0L, dur)
        val gesture = GestureDescription.Builder().addStroke(stroke1).addStroke(stroke2).build()
        val sent = dispatchGesture(gesture, null, null)
        VoicePilotLog.add(getString(R.string.log_pinch_action, sent.toString()))
        return sent
    }

    /** 여러 줄 글자를 한 줄 요약에 넣기 위해 줄바꿈만 공백으로 바꿉니다. 글자 자체는 바꾸지 않습니다. */
    private fun String.toSingleLine(): String =
        replace('\n', ' ').replace('\r', ' ').trim()

    companion object {
        /** 0.5.8: 유튜브 광고 카드 표시 (UI 트리 줄 끝에 붙임) */
        private const val AD_MARKER = "[AD-SKIP]"
        private const val MAX_TREE_NODES = 1200

        /** 광고 배지로만 쓰이는 말 — 글자에 포함만 되어도 광고로 봅니다. */
        private val SPONSORED_BADGE_PHRASES = listOf(
            "sponsored", "sponsorisé", "sponsorisée", "gesponsert", "patrocinado", "赞助",
            "スポンサー", "스폰서", "広告", "광고", "advertisement", "プロモーション", "promoted",
            "지금 설치", "앱 설치", "install now", "shop now", "visit advertiser", "learn more",
            "더 알아보기", "구매하기", "パートナー", "제휴", "ad ·", "· ad", "ad:", "ad·",
            "·ad", "ad -", "- ad", "paid promotion", "유료 광고 포함"
        )

        /** 단어 전체가 정확히 이 말일 때만 광고 배지로 봅니다. ("add"·"upload"·"product" 오인 방지) */
        private val SPONSORED_BADGE_WORDS = setOf("ad", "ads", "pr", "adv", "advert", "advertisement")

        /** 접근성 서비스가 켜져서 연결되면 이 변수에 자기 자신을 넣습니다. */
        @Volatile
        var instance: VoicePilotAccessibilityService? = null
            private set

        fun isRunning(): Boolean = instance != null

        /** 서비스가 켜져 있으면 현재 화면의 UI 트리를, 꺼져 있으면 안내 문구를 돌려줍니다. */
        fun dumpCurrentUi(context: Context): String {
            val service = instance ?: return context.getString(R.string.log_scan_needs_accessibility)
            return service.dumpUiTree()
        }

        /** 4단계: 현재 포그라운드 앱의 패키지 이름. 서비스가 꺼져 있거나 알 수 없으면 null. */
        fun currentForegroundPackage(): String? = instance?.foregroundPackage()
    }
}
