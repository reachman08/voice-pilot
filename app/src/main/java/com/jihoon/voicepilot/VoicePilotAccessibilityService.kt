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
        val lines = ArrayList<String>()

        while (head < queue.size && lines.size < maxNodes) {
            val node = queue[head]
            head++
            visited++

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

                val line = getString(R.string.log_ui_tree_line, lines.size + 1, parts.joinToString(" "))
                lines.add(line)
            }

            for (i in 0 until node.childCount) {
                val child = node.getChild(i)
                if (child != null) {
                    queue.add(child)
                }
            }
        }

        val sb = StringBuilder()
        sb.append(getString(R.string.log_ui_tree_header, lines.size, pkgName, visited))
        for (line in lines) {
            sb.append('\n').append(line)
        }
        return sb.toString()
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

    /** 여러 줄 글자를 한 줄 요약에 넣기 위해 줄바꿈만 공백으로 바꿉니다. 글자 자체는 바꾸지 않습니다. */
    private fun String.toSingleLine(): String =
        replace('\n', ' ').replace('\r', ' ').trim()

    companion object {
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
