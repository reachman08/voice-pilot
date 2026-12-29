package com.jihoon.voicepilot

import android.accessibilityservice.AccessibilityService
import android.app.KeyguardManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ResolveInfo
import android.graphics.Point
import android.graphics.Rect
import android.media.AudioManager
import android.net.Uri
import android.os.Bundle
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.provider.MediaStore
import android.provider.Settings
import android.view.KeyEvent
import android.view.WindowManager
import android.view.accessibility.AccessibilityNodeInfo
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.util.Locale

/**
 * VoicePilot 2단계: 접근성 서비스로 실제 폰 동작을 실행하는 도우미입니다.
 *
 * - [scrollDown] / [scrollUp]: 현재 화면 크기(DisplayMetrics 비율)로 안전한 스와이프 좌표를 계산해 실행합니다.
 * - [typeText]: 포커스된 글자 입력 칸에 ACTION_SET_TEXT 를 먼저 시도하고,
 *              실패하면 클립보드 복사 + ACTION_PASTE 로 대신 입력합니다.
 * - [launchAppByNameOrPackage]: 설치된 런처 앱 목록에서 앱 이름(한국어·일본어·영어)이나
 *              패키지명 부분 일치로 앱을 찾아 실행합니다.
 * - [executeAction]: 3~4단계 Gemini Live API 가 보내는 JSON 액션
 *              (click, swipe, scroll_down, scroll_up, type, back, home, launch_app)을 바로 실행합니다.
 * - 4.3: 화면이 꺼져 있거나 잠금 상태에서도 OS 수준에서 바로 동작하는 미디어·음량 액션
 *              (media_play, media_pause, media_toggle, media_next, media_previous,
 *               volume_up, volume_down, volume_mute)을 실행합니다.
 *              미디어 키는 AudioManager.dispatchMediaKeyEvent, 음량은 adjustStreamVolume 을 씁니다.
 * - 5.0: 특정 앱에 묶이지 않는 범용 폰 제어 액션을 추가합니다.
 *              · click_text / long_click_text : 화면의 text·contentDescription 으로 노드를 찾아 클릭
 *                (접근성 ACTION_CLICK → 실패 시 bounds 중심 좌표 폴백)
 *              · click_pct / double_tap_pct / long_click_pct : 0~1000 정규화 좌표를 실제 화면 픽셀로 변환
 *              · double_tap / long_click : 100ms 간격 두 번 탭(600ms 길게 누르기는 longClick)
 *              · wait : 100~3000ms 대기, notifications / quick_settings / recents : 전역 동작
 *              · open_settings(section) / open_url(url) : 설정 화면과 웹사이트·검색을 바로 열기
 *              · executeActions(JSONArray) : 최대 5개 액션을 순서대로 실행
 * - 0.5.7: 클릭·두 번 탭·길게 누르기·스크롤·스와이프를 실행할 때 [CursorOverlay] 커서를 그 위치로 순간이동시켜
 *              누르는 자리와 클릭 리플(스크롤은 방향 궤적)을 화면에 보여 줍니다.
 */
class ActionExecutor(
    context: Context,
    /** 0.6.0: 가게 확인 결과("가게명 · 평점/평판 요약")를 화면 맨 위 다이나믹 아일랜드 말풍선에 보여 줄 때 부르는 콜백 (없어도 됩니다) */
    private val subtitleCallback: ((String) -> Unit)? = null
) {

    private val appContext: Context = context.applicationContext

    /** 0.6.0: 이번 턴에 사용자가 말한(또는 답한) 언어 코드 — 가게 확인 결과 문장을 같은 언어로 받기 위해 씁니다. */
    @Volatile
    var replyLanguage: String = ""

    private val service: VoicePilotAccessibilityService?
        get() = VoicePilotAccessibilityService.instance

    private fun failNoAccessibility(): Boolean {
        VoicePilotLog.add(appContext.getString(R.string.log_no_accessibility_action))
        return false
    }

    // ------------------------------------------------------------ 기본 동작

    /** 0.5.7: 커서를 (x, y) 로 순간이동시켜 누르는 위치를 보여 줍니다. 실패해도 동작에는 영향이 없습니다. */
    private fun showCursorClick(x: Float, y: Float, kind: String = CursorOverlay.KIND_CLICK) {
        try {
            CursorOverlay.showClick(appContext, x, y, kind)
        } catch (e: Exception) {
            // 커서 오버레이를 못 띄워도 클릭·스크롤 자체는 계속합니다.
        }
    }

    /** 0.5.7: 커서를 스와이프 시작점으로 옮기고 손가락이 움직이는 방향을 따라 미끄러지게 합니다. */
    private fun showCursorSwipe(x1: Float, y1: Float, x2: Float, y2: Float) {
        try {
            CursorOverlay.showScroll(appContext, x1, y1, x2, y2)
        } catch (e: Exception) {
            // 커서 오버레이를 못 띄워도 스와이프 자체는 계속합니다.
        }
    }

    /** 지정한 화면 좌표 (x, y)를 한 번 탭합니다. */
    fun clickAt(x: Float, y: Float): Boolean {
        val svc = service ?: return failNoAccessibility()
        val sent = svc.clickAt(x, y)
        showCursorClick(x, y, CursorOverlay.KIND_CLICK)
        return sent
    }

    /** (x1, y1)에서 (x2, y2)로 durationMs 동안 손가락을 끌어 스와이프합니다. */
    fun swipe(x1: Float, y1: Float, x2: Float, y2: Float, durationMs: Long = 300L): Boolean {
        val svc = service ?: return failNoAccessibility()
        val sent = svc.swipe(x1, y1, x2, y2, durationMs)
        showCursorSwipe(x1, y1, x2, y2)
        return sent
    }

    /**
     * 현재 화면 크기를 돌려줍니다.
     * WindowManager.currentWindowMetrics 를 먼저 쓰고, 비어 있으면 resources.displayMetrics 로 대신합니다.
     */
    fun screenSize(): Point {
        val svc = service
        if (svc != null) return svc.getScreenSize()
        return contextScreenSize()
    }

    private fun contextScreenSize(): Point {
        val wm = appContext.getSystemService(WindowManager::class.java)
        val bounds = wm?.currentWindowMetrics?.bounds
        if (bounds != null && bounds.width() > 0 && bounds.height() > 0) {
            return Point(bounds.width(), bounds.height())
        }
        val dm = appContext.resources.displayMetrics
        return Point(dm.widthPixels, dm.heightPixels)
    }

    /** 화면을 아래로(scroll_down) 스크롤합니다. 손가락을 아래에서 위로 밉니다. */
    fun scrollDown(): Boolean = scrollDownBy(small = false)

    /** 0.5.8: 화면을 조금만 아래로(scroll_down_small) — 화면 높이의 약 30%만 천천히 내립니다. */
    fun scrollDownSmall(): Boolean = scrollDownBy(small = true)

    /** 화면을 위로(scroll_up) 스크롤합니다. 손가락을 위에서 아래로 밉니다. */
    fun scrollUp(): Boolean = scrollUpBy(small = false)

    /** 0.5.8: 화면을 조금만 위로(scroll_up_small) — 화면 높이의 약 30%만 천천히 올립니다. */
    fun scrollUpSmall(): Boolean = scrollUpBy(small = true)

    /**
     * 0.5.8: 스크롤 스와이프 공통 계산.
     * - 일반 스크롤: 화면 높이의 44%(0.72→0.28), 320ms
     * - 조금만 스크롤: 화면 높이의 30%(0.65→0.35), 360ms — 천천히 밀어 관성(플링)으로 영상을 지나치지 않게 합니다.
     */
    private fun scrollDownBy(small: Boolean): Boolean {
        val svc = service ?: return failNoAccessibility()
        val size = svc.getScreenSize()
        val cx = size.x / 2f
        val span = if (small) SMALL_SCROLL_FRACTION else NORMAL_SCROLL_FRACTION
        val center = 0.5f
        val startY = size.y * (center + span / 2f)
        val endY = size.y * (center - span / 2f)
        val durationMs = if (small) SMALL_SCROLL_DURATION_MS else NORMAL_SCROLL_DURATION_MS
        val sent = svc.swipe(cx, startY, cx, endY, durationMs)
        showCursorSwipe(cx, startY, cx, endY)
        VoicePilotLog.add(appContext.getString(if (small) R.string.log_scroll_down_small else R.string.log_scroll_down))
        return sent
    }

    private fun scrollUpBy(small: Boolean): Boolean {
        val svc = service ?: return failNoAccessibility()
        val size = svc.getScreenSize()
        val cx = size.x / 2f
        val span = if (small) SMALL_SCROLL_FRACTION else NORMAL_SCROLL_FRACTION
        val center = 0.5f
        val startY = size.y * (center - span / 2f)
        val endY = size.y * (center + span / 2f)
        val durationMs = if (small) SMALL_SCROLL_DURATION_MS else NORMAL_SCROLL_DURATION_MS
        val sent = svc.swipe(cx, startY, cx, endY, durationMs)
        showCursorSwipe(cx, startY, cx, endY)
        VoicePilotLog.add(appContext.getString(if (small) R.string.log_scroll_up_small else R.string.log_scroll_up))
        return sent
    }

    /** 0.5.8: scroll_down/scroll_up 의 amount 값이 small/short/little 이면 조금만 스크롤합니다. */
    private fun wantsSmallAmount(json: JSONObject): Boolean {
        if (json.optBoolean("small", false) || json.optBoolean("short", false)) return true
        val amount = firstNonEmpty(json, "amount", "size", "distance", "strength", "extent")
            .lowercase(Locale.ROOT)
        return amount in SMALL_AMOUNT_WORDS
    }

    /** 홈 버튼을 누른 것처럼 바탕 화면으로 돌아갑니다. */
    fun performGlobalHome(): Boolean {
        val svc = service ?: return failNoAccessibility()
        return svc.performGlobalHome()
    }

    /** 뒤로 가기 버튼을 누른 것처럼 이전 화면으로 돌아갑니다. */
    fun performGlobalBack(): Boolean {
        val svc = service ?: return failNoAccessibility()
        return svc.performGlobalBack()
    }

    // ------------------------------------------------------------ 글자 입력

    /**
     * 포커스된(또는 첫 번째) 편집 가능한 칸에 text 를 입력합니다.
     * 1) ACTION_SET_TEXT 시도 → 2) 실패하면 클립보드 복사 + ACTION_PASTE 폴백.
     */
    fun typeText(text: String): Boolean {
        val svc = service ?: return failNoAccessibility()
        val target = svc.findEditableNode()
        if (target == null) {
            VoicePilotLog.add(appContext.getString(R.string.log_type_no_field))
            return false
        }

        // 1) ACTION_SET_TEXT
        val setOk = try {
            val args = Bundle().apply {
                putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
            }
            target.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
        } catch (e: Exception) {
            false
        }
        if (setOk) {
            VoicePilotLog.add(appContext.getString(R.string.log_type_set_text_ok, text))
            return true
        }

        // 2) 클립보드 복사 + ACTION_PASTE 폴백
        val copied = try {
            val clipboard = appContext.getSystemService(ClipboardManager::class.java)
            clipboard.setPrimaryClip(ClipData.newPlainText(CLIP_LABEL, text))
            true
        } catch (e: Exception) {
            false
        }
        if (!copied) {
            VoicePilotLog.add(appContext.getString(R.string.log_type_paste_failed))
            return false
        }
        try {
            target.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
        } catch (e: Exception) {
            // 포커스 요청이 거부되어도 붙여넣기는 시도해 봅니다.
        }
        val pasteOk = try {
            target.performAction(AccessibilityNodeInfo.ACTION_PASTE)
        } catch (e: Exception) {
            false
        }
        VoicePilotLog.add(
            appContext.getString(
                if (pasteOk) R.string.log_type_paste_ok else R.string.log_type_paste_failed,
                text
            )
        )
        return pasteOk
    }

    // ------------------------------------------------------------ 앱 열기

    data class LaunchResult(val success: Boolean, val label: String?, val packageName: String?)

    /**
     * 설치된 런처 앱(ACTION_MAIN + CATEGORY_LAUNCHER) 중에서
     * 앱 이름(한국어·일본어·영어) 또는 패키지명 부분 일치로 찾아 실행합니다.
     */
    fun launchAppByNameOrPackage(query: String): LaunchResult {
        val q = query.trim()
        if (q.isEmpty()) {
            VoicePilotLog.add(appContext.getString(R.string.log_launch_empty))
            return LaunchResult(false, null, null)
        }

        val found = findLauncherActivity(q)
        if (found == null) {
            VoicePilotLog.add(appContext.getString(R.string.log_launch_not_found, q))
            return LaunchResult(false, null, null)
        }

        val info = found.first.activityInfo
        val launchIntent = Intent(Intent.ACTION_MAIN).apply {
            addCategory(Intent.CATEGORY_LAUNCHER)
            component = ComponentName(info.packageName, info.name)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
        }
        return try {
            appContext.startActivity(launchIntent)
            val shownLabel = found.second
            VoicePilotLog.add(appContext.getString(R.string.log_launch_ok, shownLabel, info.packageName))
            LaunchResult(true, shownLabel, info.packageName)
        } catch (e: Exception) {
            VoicePilotLog.add(
                appContext.getString(R.string.log_launch_failed, q, e.message ?: e.javaClass.simpleName)
            )
            LaunchResult(false, null, null)
        }
    }

    /**
     * 0.7.1: 앱 이름·패키지명으로 설치된 런처 앱을 찾습니다. (launchAppByNameOrPackage 와 appHome 이 함께 씀)
     * @return (ResolveInfo, 보여 줄 라벨) 또는 못 찾으면 null
     */
    private fun findLauncherActivity(q: String): Pair<ResolveInfo, String>? {
        val pm = appContext.packageManager
        val launcherIntent = Intent(Intent.ACTION_MAIN, null).addCategory(Intent.CATEGORY_LAUNCHER)
        val activities: List<ResolveInfo> = try {
            pm.queryIntentActivities(launcherIntent, 0)
        } catch (e: Exception) {
            emptyList()
        }

        val aliases = expandAliases(q)
        val candidates = ArrayList<Pair<ResolveInfo, String>>()
        val seenPackages = HashSet<String>()
        for (ri in activities) {
            val info = ri.activityInfo ?: continue
            if (!seenPackages.add(info.packageName)) continue
            val label = try {
                ri.loadLabel(pm)?.toString() ?: ""
            } catch (e: Exception) {
                ""
            }
            candidates.add(ri to label)
        }

        var best: ResolveInfo? = null
        var bestLabel: String? = null
        var bestScore = 0
        for ((ri, label) in candidates) {
            val pkg = ri.activityInfo.packageName
            val labelNorm = normalize(label)
            val pkgNorm = normalize(pkg)
            var score = 0
            for (alias in aliases) {
                if (alias.isEmpty()) continue
                val allowContains = alias.length >= 4 || alias.any { it.code > 0x2E80 }
                if (labelNorm == alias) score = maxOf(score, 100)
                if (pkgNorm == alias) score = maxOf(score, 95)
                if (labelNorm.startsWith(alias)) score = maxOf(score, 80)
                if (pkgNorm.endsWith(".$alias")) score = maxOf(score, 75)
                if (allowContains && labelNorm.contains(alias)) score = maxOf(score, 60)
                if (allowContains && pkgNorm.contains(alias)) score = maxOf(score, 45)
            }
            if (score > bestScore) {
                bestScore = score
                best = ri
                bestLabel = label.ifEmpty { pkg }
            }
        }

        val found = best ?: return null
        if (bestScore <= 0) return null
        return found to (bestLabel ?: found.activityInfo.packageName)
    }

    /**
     * 0.7.1: "유튜브 홈으로" 같은 '<앱> 홈으로' 명령을 실행합니다.
     *  - 그 앱이 이미 화면에 있으면 앱 안의 '홈' 탭을 누릅니다.
     *  - 다른 앱을 보고 있거나 찾지 못하면 그 앱을 먼저 엽니다.
     */
    fun appHome(query: String): Boolean {
        val q = query.trim()
        if (q.isEmpty()) return false
        val target = findLauncherActivity(q)
        val fg = try {
            VoicePilotAccessibilityService.currentForegroundPackage()
        } catch (e: Exception) {
            null
        }
        if (target != null && fg != null && fg.equals(target.first.activityInfo.packageName, ignoreCase = true)) {
            val label = target.second
            for (tab in HOME_TAB_LABELS) {
                val ok = try {
                    clickText(tab)
                } catch (e: Exception) {
                    false
                }
                if (ok) {
                    VoicePilotLog.add(appContext.getString(R.string.log_app_home_tab_ok_fmt, label, tab))
                    return true
                }
            }
            VoicePilotLog.add(appContext.getString(R.string.log_app_home_not_found_fmt, label))
            return false
        }
        return launchAppByNameOrPackage(q).success
    }

    /** 앱 이름 검색어를 한국어·일본어·영어 별칭과 원격 설정의 별칭(extraAppAliases)까지 넓혀 줍니다. */
    private fun expandAliases(query: String): List<String> {
        val q = normalize(query)
        val result = LinkedHashSet<String>()
        if (q.isNotEmpty()) result.add(q)
        for (group in ALIAS_GROUPS) {
            if (group.any { normalize(it) == q }) {
                for (alias in group) result.add(normalize(alias))
            }
        }
        // 4.2: 원격 설정(config.json)의 extraAppAliases — 예: {"카톡": "com.kakao.talk"}
        // 앱 이름(별칭)으로 말했을 때 그 별칭과 패키지명을 모두 검색어에 더합니다.
        try {
            val remoteAliases = RemoteConfigManager.extraAppAliases(appContext)
            for ((alias, pkg) in remoteAliases) {
                val aliasNorm = normalize(alias)
                val pkgNorm = normalize(pkg)
                if (aliasNorm.isEmpty()) continue
                val matched = q == aliasNorm ||
                    (pkgNorm.isNotEmpty() && q == pkgNorm) ||
                    (pkgNorm.isNotEmpty() && q.endsWith(".$aliasNorm"))
                if (matched) {
                    result.add(aliasNorm)
                    if (pkgNorm.isNotEmpty()) result.add(pkgNorm)
                }
            }
        } catch (e: Exception) {
            // 원격 별칭을 읽지 못해도 기본 별칭으로 계속 찾습니다.
        }
        return result.toList()
    }

    private fun normalize(raw: String): String =
        raw.trim()
            .lowercase(Locale.ROOT)
            .replace(" ", "")
            .replace("\u3000", "")
            .replace("-", "")
            .replace("_", "")

    // ------------------------------------------------------------ 4.3: 미디어 · 음량 제어 (잠금 화면에서도 동작)

    /**
     * 4.3: 시스템 미디어 키(재생/일시정지/다음/이전)를 보냅니다.
     * AudioManager.dispatchMediaKeyEvent 는 현재 활성 미디어 세션(유튜브 PIP·음악 앱 등)으로
     * 키 이벤트를 전달하므로 화면 잠금 해제나 접근성 서비스 없이도 동작합니다.
     */
    private fun dispatchMediaKey(keyCode: Int): Boolean {
        val audioManager = try {
            appContext.getSystemService(AudioManager::class.java)
        } catch (e: Exception) {
            null
        }
        if (audioManager == null) {
            VoicePilotLog.add(appContext.getString(R.string.log_media_no_audio))
            return false
        }
        return try {
            val now = SystemClock.uptimeMillis()
            audioManager.dispatchMediaKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_DOWN, keyCode, 0))
            audioManager.dispatchMediaKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_UP, keyCode, 0))
            true
        } catch (e: Exception) {
            VoicePilotLog.add(
                appContext.getString(R.string.log_media_failed_fmt, e.message ?: e.javaClass.simpleName)
            )
            false
        }
    }

    /** 4.3 · 0.6.2: 재생/재개 — 숏폼 피드(쇼츠·릴스·틱톡)는 가운데 탭, 그 외는 KEYCODE_MEDIA_PLAY */
    fun mediaPlay(): Boolean = mediaPlayPause(MediaKeyKind.PLAY)

    /** 4.3 · 0.6.2: 일시정지 — 숏폼 피드(쇼츠·릴스·틱톡)는 가운데 탭, 그 외는 KEYCODE_MEDIA_PAUSE */
    fun mediaPause(): Boolean = mediaPlayPause(MediaKeyKind.PAUSE)

    /** 4.3 · 0.6.2: 재생/일시정지 토글 — 숏폼 피드는 가운데 탭 */
    fun mediaToggle(): Boolean = mediaPlayPause(MediaKeyKind.TOGGLE)

    /** 0.6.2: 세로 숏폼 피드(쇼츠·릴스·틱톡)는 OS 미디어 키를 무시하므로 화면 가운데를 직접 탭하고,
     * 그 밖의 앱(일반 유튜브·음악·화면 꺼짐)은 기존처럼 OS 미디어 키를 보냅니다. */
    private enum class MediaKeyKind { PLAY, PAUSE, TOGGLE }

    /** 0.6.2: 지금 화면의 앱 프로필 (접근성 서비스가 없으면 GENERAL_APP) */
    private fun currentProfile(svc: VoicePilotAccessibilityService?): AppContextProfile =
        try {
            AppContextProfileClassifier.current(svc)
        } catch (e: Exception) {
            AppContextProfile.GENERAL_APP
        }

    /**
     * 0.6.3: 화면이 꺼져 있거나 잠금 화면인지 확인합니다.
     * 이 상태에서는 접근성 화면 탭·스와이프(숏폼 가운데 탭, 위/아래 스와이프 등)를 절대 시도하지 않고
     * OS 미디어 키(AudioManager.dispatchMediaKeyEvent)만 보냅니다. (잠금 화면에는 앱 화면이 없습니다)
     */
    internal fun isScreenLockedOrOff(): Boolean {
        return try {
            val pm = appContext.getSystemService(PowerManager::class.java)
            val km = appContext.getSystemService(KeyguardManager::class.java)
            val screenOff = pm != null && !pm.isInteractive
            val locked = km != null && km.isKeyguardLocked
            screenOff || locked
        } catch (e: Exception) {
            false
        }
    }

    /** 0.6.3: 로그에 남길 미디어 키 이름 */
    private fun mediaKeyName(keyCode: Int): String = when (keyCode) {
        KeyEvent.KEYCODE_MEDIA_PLAY -> "KEYCODE_MEDIA_PLAY"
        KeyEvent.KEYCODE_MEDIA_PAUSE -> "KEYCODE_MEDIA_PAUSE"
        KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE -> "KEYCODE_MEDIA_PLAY_PAUSE"
        KeyEvent.KEYCODE_MEDIA_NEXT -> "KEYCODE_MEDIA_NEXT"
        KeyEvent.KEYCODE_MEDIA_PREVIOUS -> "KEYCODE_MEDIA_PREVIOUS"
        else -> "KEYCODE_$keyCode"
    }

    /** 0.6.3: 잠금·화면 꺼짐 상태에서 OS 미디어 키로 보낸 사실을 로그에 남깁니다. */
    private fun logLockedMediaKey(keyCode: Int) {
        VoicePilotLog.add(appContext.getString(R.string.log_media_locked_os_key, mediaKeyName(keyCode)))
    }

    private fun mediaPlayPause(kind: MediaKeyKind): Boolean {
        val keyCode = when (kind) {
            MediaKeyKind.PLAY -> KeyEvent.KEYCODE_MEDIA_PLAY
            MediaKeyKind.PAUSE -> KeyEvent.KEYCODE_MEDIA_PAUSE
            MediaKeyKind.TOGGLE -> KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE
        }
        // 0.6.3: 잠금·화면 꺼짐이면 프로필과 상관없이 항상 OS 미디어 키만 보냅니다.
        if (isScreenLockedOrOff()) {
            logLockedMediaKey(keyCode)
            return dispatchMediaKey(keyCode)
        }
        val svc = service
        val profile = currentProfile(svc)
        if (svc != null && profile.isVerticalFeed) {
            return tapFeedCenter(profile)
        }
        return dispatchMediaKey(keyCode)
    }

    /** 0.6.2: 숏폼 피드 영상 가운데(500, 450)를 탭해 일시정지/재생합니다. 누르는 자리에 커서도 표시됩니다. */
    private fun tapFeedCenter(profile: AppContextProfile): Boolean {
        val svc = service ?: return failNoAccessibility()
        val size = svc.getScreenSize()
        val x = size.x * FEED_CENTER_X_PCT / 1000f
        val y = size.y * FEED_CENTER_Y_PCT / 1000f
        VoicePilotLog.add(appContext.getString(R.string.log_feed_center_tap, profile.displayName))
        return clickAt(x, y)
    }

    /** 0.6.2: 세로 피드에서 위로 스와이프(toNext=true, 다음 영상) 또는 아래로 스와이프(이전 영상) */
    private fun swipeFeed(profile: AppContextProfile, toNext: Boolean): Boolean {
        val svc = service ?: return failNoAccessibility()
        val size = svc.getScreenSize()
        val cx = size.x / 2f
        val fromY = size.y * if (toNext) FEED_SWIPE_BOTTOM_Y else FEED_SWIPE_TOP_Y
        val toY = size.y * if (toNext) FEED_SWIPE_TOP_Y else FEED_SWIPE_BOTTOM_Y
        val sent = svc.swipe(cx, fromY, cx, toY, FEED_SWIPE_MS)
        showCursorSwipe(cx, fromY, cx, toY)
        VoicePilotLog.add(
            appContext.getString(if (toNext) R.string.log_feed_next else R.string.log_feed_prev, profile.displayName)
        )
        return sent
    }

    /**
     * 4.3 · 0.6.2 · 0.6.3: 다음 곡 / 다음 영상
     * - 잠금·화면 꺼짐: 항상 KEYCODE_MEDIA_NEXT (화면 스와이프 금지)
     * - 잠금 해제 + 숏폼 피드(쇼츠·릴스·틱톡): 위로 스와이프 → 다음 영상
     * - 그 외(음악 앱·일반 YouTube·PIP): KEYCODE_MEDIA_NEXT
     */
    fun mediaNext(): Boolean {
        if (isScreenLockedOrOff()) {
            logLockedMediaKey(KeyEvent.KEYCODE_MEDIA_NEXT)
            return dispatchMediaKey(KeyEvent.KEYCODE_MEDIA_NEXT)
        }
        val svc = service
        val profile = currentProfile(svc)
        if (svc != null && profile.isVerticalFeed) return swipeFeed(profile, toNext = true)
        return dispatchMediaKey(KeyEvent.KEYCODE_MEDIA_NEXT)
    }

    /**
     * 4.3 · 0.6.2 · 0.6.3: 이전 곡 / 이전 영상
     * - 잠금·화면 꺼짐: 항상 KEYCODE_MEDIA_PREVIOUS (음악 플레이어·YouTube PIP 모두 OS 미디어 키)
     * - 잠금 해제 + 숏폼 피드(쇼츠·릴스·틱톡): 아래로 스와이프 → 이전 영상
     * - 그 외(음악 앱·일반 YouTube·PIP): KEYCODE_MEDIA_PREVIOUS
     */
    fun mediaPrevious(): Boolean {
        if (isScreenLockedOrOff()) {
            logLockedMediaKey(KeyEvent.KEYCODE_MEDIA_PREVIOUS)
            return dispatchMediaKey(KeyEvent.KEYCODE_MEDIA_PREVIOUS)
        }
        val svc = service
        val profile = currentProfile(svc)
        if (svc != null && profile.isVerticalFeed) return swipeFeed(profile, toNext = false)
        return dispatchMediaKey(KeyEvent.KEYCODE_MEDIA_PREVIOUS)
    }

    /**
     * 0.6.2: 광고 건너뛰기 — 화면에 보이는 "건너뛰기 / 광고 건너뛰기 / Skip / Skip Ad / スキップ" 버튼을
     * 먼저 찾아 누릅니다. 버튼이 없으면 프로필에 맞는 대체 동작을 합니다:
     *   · 숏폼 피드(쇼츠·릴스·틱톡) → 위로 스와이프(다음 영상)
     *   · YouTube 일반 동영상 → 오른쪽을 두 번 탭해 10초 빨리감기
     *   · 그 밖 → 다음 미디어 키(KEYCODE_MEDIA_NEXT)
     */
    fun skipAd(): Boolean {
        // 0.6.3: 잠금·화면 꺼짐에서는 화면의 버튼을 찾거나 두 번 탭할 수 없으므로 OS 미디어 키로 대체합니다.
        if (isScreenLockedOrOff()) {
            logLockedMediaKey(KeyEvent.KEYCODE_MEDIA_NEXT)
            return dispatchMediaKey(KeyEvent.KEYCODE_MEDIA_NEXT)
        }
        val svc = service
        if (svc != null) {
            for (label in SKIP_BUTTON_LABELS) {
                val node = try {
                    svc.findBestNodeByText(label)
                } catch (e: Exception) {
                    null
                }
                if (node == null) continue
                val ok = try {
                    clickText(label)
                } catch (e: Exception) {
                    false
                }
                if (ok) {
                    VoicePilotLog.add(appContext.getString(R.string.log_skip_ad_button_ok, label))
                    return true
                }
            }
        }
        val profile = currentProfile(svc)
        VoicePilotLog.add(appContext.getString(R.string.log_skip_ad_fallback, profile.displayName))
        return when {
            svc != null && profile.isVerticalFeed -> swipeFeed(profile, toNext = true)
            profile == AppContextProfile.YOUTUBE_VIDEO -> doubleTapPct(850f, 500f)
            else -> dispatchMediaKey(KeyEvent.KEYCODE_MEDIA_NEXT)
        }
    }

    /**
     * 4.3: 미디어 음량을 조절합니다. 화면이 꺼져 있어도·잠겨 있어도 STREAM_MUSIC 을 바로 바꿉니다.
     * 0.6.3: 음량은 원래부터 OS AudioManager.adjustStreamVolume 만 쓰므로 잠금 화면에서도
     *        접근성 화면 조작 없이 항상 이 경로로 동작합니다.
     * [direction] 은 AudioManager.ADJUST_RAISE / ADJUST_LOWER / ADJUST_TOGGLE_MUTE.
     */
    private fun adjustMediaVolume(direction: Int): Boolean {
        val audioManager = try {
            appContext.getSystemService(AudioManager::class.java)
        } catch (e: Exception) {
            null
        }
        if (audioManager == null) {
            VoicePilotLog.add(appContext.getString(R.string.log_media_no_audio))
            return false
        }
        return try {
            audioManager.adjustStreamVolume(AudioManager.STREAM_MUSIC, direction, AudioManager.FLAG_SHOW_UI)
            true
        } catch (e: Exception) {
            VoicePilotLog.add(
                appContext.getString(R.string.log_media_failed_fmt, e.message ?: e.javaClass.simpleName)
            )
            false
        }
    }

    /** 4.3: 미디어 소리 키우기 */
    fun volumeUp(): Boolean = adjustMediaVolume(AudioManager.ADJUST_RAISE)

    /** 4.3: 미디어 소리 줄이기 */
    fun volumeDown(): Boolean = adjustMediaVolume(AudioManager.ADJUST_LOWER)

    /** 4.3: 미디어 음소거 / 해제 (토글) */
    fun volumeMute(): Boolean = adjustMediaVolume(AudioManager.ADJUST_TOGGLE_MUTE)

    // ------------------------------------------------------------ 5.0: 이름 기반 클릭 · 비율 좌표 · 범용 제스처

    /**
     * 5.0: 현재 화면에서 text 또는 contentDescription 이 text 와 일치/포함되는 노드를 찾아 탭합니다.
     * 1) 노드(또는 클릭 가능한 부모)에 ACTION_CLICK 시도 → 2) 실패하면 노드 bounds 중심 좌표로 clickAt 폴백.
     */
    fun clickText(text: String): Boolean = performTextAction(text, longClick = false)

    /** 5.0: text 로 찾은 노드를 길게 누릅니다. (ACTION_LONG_CLICK → 실패 시 600ms 길게 누르기 폴백) */
    fun longClickText(text: String): Boolean = performTextAction(text, longClick = true)

    private fun performTextAction(rawText: String, longClick: Boolean): Boolean {
        val query = rawText.trim()
        if (query.isEmpty()) {
            VoicePilotLog.add(
                appContext.getString(R.string.log_action_missing_param, if (longClick) "long_click_text" else "click_text")
            )
            return false
        }
        val svc = service ?: return failNoAccessibility()
        val node = try {
            svc.findBestNodeByText(query)
        } catch (e: Exception) {
            null
        }
        if (node == null) {
            VoicePilotLog.add(appContext.getString(R.string.log_click_text_not_found, query))
            return false
        }

        // 0.5.7: 커서를 누를 노드의 한가운데로 순간이동시키기 위해 좌표를 먼저 계산해 둡니다.
        val nodeBounds = Rect()
        node.getBoundsInScreen(nodeBounds)
        val target = findActionableAncestor(node, longClick)
        val targetBounds = Rect()
        if (target != null) {
            try {
                target.getBoundsInScreen(targetBounds)
            } catch (e: Exception) {
                targetBounds.setEmpty()
            }
        }
        val cursorBounds = if (nodeBounds.width() > 0 && nodeBounds.height() > 0) nodeBounds else targetBounds
        val hasCursorPos = cursorBounds.width() > 0 && cursorBounds.height() > 0
        val cursorCenterX = if (hasCursorPos) cursorBounds.exactCenterX() else 0f
        val cursorCenterY = if (hasCursorPos) cursorBounds.exactCenterY() else 0f
        val cursorKind = if (longClick) CursorOverlay.KIND_LONG_PRESS else CursorOverlay.KIND_CLICK

        // 1) 노드 자신 또는 클릭/길게 클릭 가능한 부모에서 접근성 액션 시도
        val actionOk = if (target != null) {
            try {
                target.performAction(
                    if (longClick) AccessibilityNodeInfo.ACTION_LONG_CLICK else AccessibilityNodeInfo.ACTION_CLICK
                )
            } catch (e: Exception) {
                false
            }
        } else {
            false
        }
        if (actionOk) {
            if (hasCursorPos) showCursorClick(cursorCenterX, cursorCenterY, cursorKind)
            VoicePilotLog.add(
                appContext.getString(
                    if (longClick) R.string.log_text_long_click_node_ok else R.string.log_text_click_node_ok,
                    query
                )
            )
            return true
        }

        // 2) 폴백: 노드 bounds 중심 좌표로 직접 탭 / 길게 누르기
        var cx = Float.NaN
        var cy = Float.NaN
        val bounds = Rect()
        node.getBoundsInScreen(bounds)
        if (bounds.width() > 0 && bounds.height() > 0) {
            cx = bounds.exactCenterX()
            cy = bounds.exactCenterY()
        } else if (target != null) {
            val targetBounds = Rect()
            target.getBoundsInScreen(targetBounds)
            if (targetBounds.width() > 0 && targetBounds.height() > 0) {
                cx = targetBounds.exactCenterX()
                cy = targetBounds.exactCenterY()
            }
        }
        if (cx.isNaN() || cy.isNaN()) {
            VoicePilotLog.add(appContext.getString(R.string.log_click_text_not_found, query))
            return false
        }
        val ok = if (longClick) svc.longPressAt(cx, cy, LONG_PRESS_MS) else svc.clickAt(cx, cy)
        showCursorClick(cx, cy, cursorKind)
        VoicePilotLog.add(
            appContext.getString(
                if (longClick) R.string.log_text_long_click_bounds_ok else R.string.log_text_click_bounds_ok,
                query
            )
        )
        return ok
    }

    /** 노드에서 위로 올라가며 클릭(또는 길게 클릭) 가능한 첫 노드를 찾습니다. */
    private fun findActionableAncestor(node: AccessibilityNodeInfo, longClick: Boolean): AccessibilityNodeInfo? {
        var current: AccessibilityNodeInfo? = node
        var depth = 0
        while (current != null && depth < 8) {
            val enabled = current.isEnabled
            if (enabled) {
                if (longClick) {
                    if (current.isLongClickable) return current
                } else if (current.isClickable) {
                    return current
                }
            }
            val parent = try {
                current.parent
            } catch (e: Exception) {
                null
            }
            current = parent
            depth++
        }
        return null
    }

    /** 5.0: 0~1000 정규화 좌표를 실제 화면 픽셀로 변환해 탭합니다. */
    fun clickPct(xPct: Float, yPct: Float): Boolean {
        val svc = service ?: return failNoAccessibility()
        val size = svc.getScreenSize()
        val x = size.x * xPct.coerceIn(0f, 1000f) / 1000f
        val y = size.y * yPct.coerceIn(0f, 1000f) / 1000f
        val sent = svc.clickAt(x, y)
        showCursorClick(x, y, CursorOverlay.KIND_CLICK)
        return sent
    }

    /** 5.0: 픽셀 좌표를 100ms 간격으로 두 번 탭합니다. */
    fun doubleTap(x: Float, y: Float): Boolean {
        val svc = service ?: return failNoAccessibility()
        val sent = svc.doubleTapAt(x, y, DOUBLE_TAP_GAP_MS)
        showCursorClick(x, y, CursorOverlay.KIND_DOUBLE_TAP)
        return sent
    }

    /** 5.0: 0~1000 정규화 좌표를 두 번 탭합니다. */
    fun doubleTapPct(xPct: Float, yPct: Float): Boolean {
        val svc = service ?: return failNoAccessibility()
        val size = svc.getScreenSize()
        val x = size.x * xPct.coerceIn(0f, 1000f) / 1000f
        val y = size.y * yPct.coerceIn(0f, 1000f) / 1000f
        val sent = svc.doubleTapAt(x, y, DOUBLE_TAP_GAP_MS)
        showCursorClick(x, y, CursorOverlay.KIND_DOUBLE_TAP)
        return sent
    }

    /** 5.0: 픽셀 좌표를 600ms 길게 누릅니다. */
    fun longClick(x: Float, y: Float): Boolean {
        val svc = service ?: return failNoAccessibility()
        val sent = svc.longPressAt(x, y, LONG_PRESS_MS)
        showCursorClick(x, y, CursorOverlay.KIND_LONG_PRESS)
        return sent
    }

    /** 5.0: 0~1000 정규화 좌표를 600ms 길게 누릅니다. */
    fun longClickPct(xPct: Float, yPct: Float): Boolean {
        val svc = service ?: return failNoAccessibility()
        val size = svc.getScreenSize()
        val x = size.x * xPct.coerceIn(0f, 1000f) / 1000f
        val y = size.y * yPct.coerceIn(0f, 1000f) / 1000f
        val sent = svc.longPressAt(x, y, LONG_PRESS_MS)
        showCursorClick(x, y, CursorOverlay.KIND_LONG_PRESS)
        return sent
    }

    /**
     * 5.0: 100~3000ms 동안 대기합니다. (연속 스텝 사이 화면 애니메이션·컨트롤 바 표시 대기용)
     * Thread.sleep 은 백그라운드 스레드에서만 실행하고, UI 스레드에서는 대기를 건너뜁니다.
     */
    fun waitMs(ms: Long): Boolean {
        val duration = ms.coerceIn(WAIT_MIN_MS, WAIT_MAX_MS)
        VoicePilotLog.add(appContext.getString(R.string.log_wait_action, duration.toInt()))
        if (Looper.myLooper() == Looper.getMainLooper()) {
            return true
        }
        return try {
            Thread.sleep(duration)
            true
        } catch (e: InterruptedException) {
            Thread.currentThread().interrupt()
            false
        }
    }

    /** 5.0: 알림 패널을 엽니다. */
    fun notifications(): Boolean = globalAction(AccessibilityService.GLOBAL_ACTION_NOTIFICATIONS)

    /** 5.0: 빠른 설정(퀵 패널)을 엽니다. */
    fun quickSettings(): Boolean = globalAction(AccessibilityService.GLOBAL_ACTION_QUICK_SETTINGS)

    /** 5.0: 최근 앱(앱 전환) 화면을 엽니다. */
    fun recents(): Boolean = globalAction(AccessibilityService.GLOBAL_ACTION_RECENTS)

    private fun globalAction(action: Int): Boolean {
        val svc = service ?: return failNoAccessibility()
        return svc.performGlobalActionSafe(action)
    }

    /**
     * 5.0: 설정 화면을 바로 엽니다.
     * section: wifi / bluetooth / sound / display / battery / accessibility / (빈값·settings = 기본 설정)
     */
    fun openSettings(section: String): Boolean {
        val key = section.trim().lowercase(Locale.ROOT)
        val actions: List<String> = when {
            key.isEmpty() || key == "settings" || key == "main" || key == "home" -> listOf(Settings.ACTION_SETTINGS)
            isSectionWifi(key) -> listOf(Settings.ACTION_WIFI_SETTINGS)
            isSectionBluetooth(key) -> listOf(Settings.ACTION_BLUETOOTH_SETTINGS)
            isSectionSound(key) -> listOf(Settings.ACTION_SOUND_SETTINGS)
            isSectionDisplay(key) -> listOf(Settings.ACTION_DISPLAY_SETTINGS)
            isSectionBattery(key) -> listOf(
                Settings.ACTION_BATTERY_SAVER_SETTINGS,
                Settings.ACTION_SETTINGS
            )
            isSectionAccessibility(key) -> listOf(Settings.ACTION_ACCESSIBILITY_SETTINGS)
            else -> listOf(Settings.ACTION_SETTINGS)
        }
        val label = section.trim().ifEmpty { "settings" }
        var lastError: String? = null
        for (action in actions) {
            try {
                val intent = Intent(action).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                appContext.startActivity(intent)
                VoicePilotLog.add(appContext.getString(R.string.log_open_settings_ok, label))
                return true
            } catch (e: Exception) {
                lastError = e.message ?: e.javaClass.simpleName
            }
        }
        VoicePilotLog.add(
            appContext.getString(R.string.log_open_settings_failed, label, lastError ?: "unknown")
        )
        return false
    }

    private fun isSectionWifi(key: String): Boolean =
        key.contains("wifi") || key.contains("wi-fi") || key.contains("와이파이") ||
            key.contains("무선") || key.contains("無線") || key.contains("インターネット")

    private fun isSectionBluetooth(key: String): Boolean =
        key.contains("bluetooth") || key.contains("블루투스") || key.contains("ブルートゥース") || key.contains("蓝牙")

    private fun isSectionSound(key: String): Boolean =
        key.contains("sound") || key.contains("소리") || key.contains("음향") ||
            key.contains("サウンド") || key.contains("音量") || key.contains("벨소리") || key.contains("ringtone")

    private fun isSectionDisplay(key: String): Boolean =
        key.contains("display") || key.contains("화면") || key.contains("밝기") ||
            key.contains("ディスプレイ") || key.contains("brightness") || key.contains("明るさ")

    private fun isSectionBattery(key: String): Boolean =
        key.contains("battery") || key.contains("배터리") || key.contains("バッテリー") ||
            key.contains("power") || key.contains("절전")

    private fun isSectionAccessibility(key: String): Boolean =
        key.contains("accessibility") || key.contains("접근성") ||
            key.contains("ユーザー補助") || key.contains("アクセシビリティ")

    /** 5.0: 웹사이트 주소나 검색어를 브라우저로 엽니다. (ACTION_VIEW + FLAG_ACTIVITY_NEW_TASK) */
    fun openUrl(rawUrl: String): Boolean {
        val raw = rawUrl.trim()
        if (raw.isEmpty()) {
            VoicePilotLog.add(appContext.getString(R.string.log_action_missing_param, "open_url"))
            return false
        }
        val url = normalizeUrl(raw)
        return try {
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            appContext.startActivity(intent)
            VoicePilotLog.add(appContext.getString(R.string.log_open_url_ok, url))
            true
        } catch (e: Exception) {
            VoicePilotLog.add(
                appContext.getString(R.string.log_open_url_failed, url, e.message ?: e.javaClass.simpleName)
            )
            false
        }
    }

    /** 검색어(공백 포함·스킴 없음)는 구글 검색 URL 로, 도메인만 있으면 https:// 를 붙입니다. */
    private fun normalizeUrl(raw: String): String {
        val lower = raw.lowercase(Locale.ROOT)
        if (lower.startsWith("http://") || lower.startsWith("https://")) return raw
        if (raw.contains(" ")) {
            return "https://www.google.com/search?q=" + URLEncoder.encode(raw, "UTF-8")
        }
        if (raw.matches(Regex("^[a-zA-Z0-9-]+(\\.[a-zA-Z0-9-]+)+(/.*)?$"))) {
            return "https://$raw"
        }
        return "https://www.google.com/search?q=" + URLEncoder.encode(raw, "UTF-8")
    }

    // ------------------------------------------------------------ 0.6.0: 드래그 · 핀치 줌 · 클립보드 · 분할 화면 · 카메라

    /**
     * 0.6.0: 0~1000 정규화 좌표 (x1_pct, y1_pct) → (x2_pct, y2_pct) 를 한 손가락으로 끌어 드래그합니다.
     * 기본 350ms. 사진 보정 슬라이더(밝기·따뜻함·채도), 자막·스티커 미세 이동, 타임라인 클립 옮기기에 씁니다.
     */
    fun dragPct(
        x1Pct: Float,
        y1Pct: Float,
        x2Pct: Float,
        y2Pct: Float,
        durationMs: Long = DRAG_DEFAULT_DURATION_MS
    ): Boolean {
        val svc = service ?: return failNoAccessibility()
        val size = svc.getScreenSize()
        val x1 = size.x * x1Pct.coerceIn(0f, 1000f) / 1000f
        val y1 = size.y * y1Pct.coerceIn(0f, 1000f) / 1000f
        val x2 = size.x * x2Pct.coerceIn(0f, 1000f) / 1000f
        val y2 = size.y * y2Pct.coerceIn(0f, 1000f) / 1000f
        val duration = durationMs.coerceIn(DRAG_MIN_DURATION_MS, DRAG_MAX_DURATION_MS)
        val sent = svc.swipe(x1, y1, x2, y2, duration)
        showCursorSwipe(x1, y1, x2, y2)
        VoicePilotLog.add(
            appContext.getString(R.string.log_drag_pct, x1Pct, y1Pct, x2Pct, y2Pct, sent.toString())
        )
        return sent
    }

    /** 0.6.0: 화면 중앙(또는 지정한 (x_pct, y_pct))에서 두 손가락으로 확대(in) 또는 축소(out) 핀치 줌을 합니다. */
    fun pinchZoom(zoomIn: Boolean, xPct: Float = 500f, yPct: Float = 500f): Boolean {
        val svc = service ?: return failNoAccessibility()
        val size = svc.getScreenSize()
        val x = size.x * xPct.coerceIn(0f, 1000f) / 1000f
        val y = size.y * yPct.coerceIn(0f, 1000f) / 1000f
        val sent = svc.pinchAt(x, y, zoomIn)
        showCursorClick(x, y, CursorOverlay.KIND_PINCH)
        if (sent) {
            VoicePilotLog.add(
                appContext.getString(if (zoomIn) R.string.log_pinch_in else R.string.log_pinch_out)
            )
        }
        return sent
    }

    /**
     * 0.6.0: 클립보드에 복사합니다.
     * - text 가 있으면 그 글자를 복사합니다. (가게 이름·주소·링크를 메모나 채팅에 붙여넣을 때)
     * - text 가 비어 있으면("복사해") 포커스된 입력칸의 선택 글자를 ACTION_COPY 로 복사하고,
     *   그것이 안 되면 입력칸 글자 전체를 복사합니다.
     */
    fun clipboardCopy(text: String): Boolean {
        val clipboard = try {
            appContext.getSystemService(ClipboardManager::class.java)
        } catch (e: Exception) {
            null
        } ?: return false
        val clean = text.trim()
        if (clean.isNotEmpty()) {
            return try {
                clipboard.setPrimaryClip(ClipData.newPlainText(CLIP_LABEL, clean))
                VoicePilotLog.add(appContext.getString(R.string.log_clipboard_copy_ok, clean))
                true
            } catch (e: Exception) {
                VoicePilotLog.add(appContext.getString(R.string.log_clipboard_copy_fail, e.message ?: e.javaClass.simpleName))
                false
            }
        }
        val svc = service ?: return failNoAccessibility()
        val node = try {
            svc.findEditableNode()
        } catch (e: Exception) {
            null
        }
        var ok = false
        if (node != null) {
            ok = try {
                node.performAction(AccessibilityNodeInfo.ACTION_COPY)
            } catch (e: Exception) {
                false
            }
            if (!ok) {
                val nodeText = try {
                    node.text?.toString().orEmpty()
                } catch (e: Exception) {
                    ""
                }
                if (nodeText.isNotEmpty()) {
                    ok = try {
                        clipboard.setPrimaryClip(ClipData.newPlainText(CLIP_LABEL, nodeText))
                        true
                    } catch (e: Exception) {
                        false
                    }
                }
            }
        }
        VoicePilotLog.add(
            appContext.getString(
                if (ok) R.string.log_clipboard_copy_ok else R.string.log_clipboard_copy_fail,
                ""
            )
        )
        return ok
    }

    /** 0.6.0: 포커스된(또는 첫 번째) 입력칸에 클립보드 내용을 붙여넣습니다. */
    fun clipboardPaste(): Boolean {
        val svc = service ?: return failNoAccessibility()
        val target = try {
            svc.findEditableNode()
        } catch (e: Exception) {
            null
        }
        if (target == null) {
            VoicePilotLog.add(appContext.getString(R.string.log_clipboard_paste_fail))
            return false
        }
        try {
            target.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
        } catch (e: Exception) {
            // 포커스 요청이 거부되어도 붙여넣기는 시도해 봅니다.
        }
        val ok = try {
            target.performAction(AccessibilityNodeInfo.ACTION_PASTE)
        } catch (e: Exception) {
            false
        }
        VoicePilotLog.add(appContext.getString(if (ok) R.string.log_clipboard_paste_ok else R.string.log_clipboard_paste_fail))
        return ok
    }

    /** 0.6.0: 분할 화면(화면 반으로 나누기)을 켜거나 끕니다. (GLOBAL_ACTION_TOGGLE_SPLIT_SCREEN) */
    fun splitScreen(): Boolean {
        val svc = service ?: return failNoAccessibility()
        val ok = svc.performGlobalActionSafe(AccessibilityService.GLOBAL_ACTION_TOGGLE_SPLIT_SCREEN)
        VoicePilotLog.add(appContext.getString(R.string.log_split_screen, ok.toString()))
        return ok
    }

    /** 0.6.0: 화면 캡처(스크린샷)를 찍습니다. (GLOBAL_ACTION_TAKE_SCREENSHOT) */
    fun screenCapture(): Boolean {
        val svc = service ?: return failNoAccessibility()
        val ok = svc.performGlobalActionSafe(AccessibilityService.GLOBAL_ACTION_TAKE_SCREENSHOT)
        VoicePilotLog.add(appContext.getString(R.string.log_screen_capture, ok.toString()))
        return ok
    }

    /** 0.6.0: 카메라 앱을 엽니다. (설치된 카메라 앱 → 실패 시 기본 사진 촬영 인텐트) */
    fun openCamera(): Boolean {
        val launched = launchAppByNameOrPackage("카메라")
        if (launched.success) return true
        return try {
            val intent = Intent(MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            appContext.startActivity(intent)
            VoicePilotLog.add(appContext.getString(R.string.log_open_camera_ok))
            true
        } catch (e: Exception) {
            VoicePilotLog.add(appContext.getString(R.string.log_open_camera_fail, e.message ?: e.javaClass.simpleName))
            false
        }
    }

    /**
     * 0.6.0: 카메라 셔터를 눌러 사진을 찍습니다.
     * 1) 화면에서 셔터 버튼(셔터·촬영·Shutter·Take photo·Capture·シャッター·撮影)을 글자/설명으로 찾아 누릅니다.
     * 2) 못 찾으면 일반 카메라 앱의 셔터 자리(화면 아래 가운데, 87%)를 누릅니다.
     */
    fun takePhoto(): Boolean {
        val svc = service ?: return failNoAccessibility()
        for (label in SHUTTER_LABELS) {
            val node = try {
                svc.findBestNodeByText(label)
            } catch (e: Exception) {
                null
            }
            if (node != null && clickText(label)) {
                VoicePilotLog.add(appContext.getString(R.string.log_take_photo_shutter, label))
                return true
            }
        }
        val size = svc.getScreenSize()
        val x = size.x / 2f
        val y = size.y * SHUTTER_FALLBACK_Y
        val sent = svc.clickAt(x, y)
        showCursorClick(x, y, CursorOverlay.KIND_CLICK)
        VoicePilotLog.add(appContext.getString(R.string.log_take_photo_fallback, sent.toString()))
        return sent
    }

    /** 0.6.0: 갤러리(또는 Google 포토) 앱을 엽니다. */
    fun openGallery(): Boolean {
        if (launchAppByNameOrPackage("갤러리").success) return true
        if (launchAppByNameOrPackage("photos").success) return true
        return try {
            val intent = Intent(Intent.ACTION_VIEW, MediaStore.Images.Media.EXTERNAL_CONTENT_URI)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            appContext.startActivity(intent)
            VoicePilotLog.add(appContext.getString(R.string.log_open_gallery_ok))
            true
        } catch (e: Exception) {
            VoicePilotLog.add(appContext.getString(R.string.log_open_gallery_fail, e.message ?: e.javaClass.simpleName))
            false
        }
    }

    /** 0.6.0: 지도 앱(Google Maps)을 엽니다. */
    fun openMapApp(): Boolean {
        if (launchAppByNameOrPackage("com.google.android.apps.maps").success) return true
        if (launchAppByNameOrPackage("지도").success) return true
        return openUrl("https://www.google.com/maps")
    }

    /**
     * 0.6.0: 검색어가 있으면 Google Maps 에서 그 장소를 검색해 열고(geo: 인텐트 → 웹 지도 → 구글 검색 순 폴백),
     * 검색어가 없으면 지도 앱만 엽니다.
     */
    fun searchMap(query: String): Boolean {
        val q = query.trim()
        if (q.isEmpty()) return openMapApp()
        val encoded = URLEncoder.encode(q, "UTF-8")
        try {
            val geo = Intent(Intent.ACTION_VIEW, Uri.parse("geo:0,0?q=$encoded"))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            appContext.startActivity(geo)
            VoicePilotLog.add(appContext.getString(R.string.log_search_map_ok, q, "geo"))
            return true
        } catch (e: Exception) {
            // 지도 앱이 없거나 geo: 를 처리하지 못하면 웹 지도로 시도합니다.
        }
        try {
            val web = Intent(
                Intent.ACTION_VIEW,
                Uri.parse("https://www.google.com/maps/search/?api=1&query=$encoded")
            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            appContext.startActivity(web)
            VoicePilotLog.add(appContext.getString(R.string.log_search_map_ok, q, "https"))
            return true
        } catch (e: Exception) {
            VoicePilotLog.add(appContext.getString(R.string.log_search_map_fail, q, e.message ?: e.javaClass.simpleName))
            return openUrl("https://www.google.com/search?q=$encoded")
        }
    }

    /**
     * 0.6.0: 카메라로 비춘 가게·식당이 맛집인지 확인합니다.
     * 1) GeminiClient.checkPlaceWithSearch (Google Search 그라운딩)로 가게명·평점·평판을 짧게 받아
     *    다이나믹 아일랜드 말풍선(subtitleCallback)에 crisp 하게 보여 줍니다.
     * 2) 그라운딩이 안 되면(키 없음·모델 미지원·타임아웃 등) 조용히 Google Maps 검색으로 대체합니다.
     */
    fun checkPlace(query: String): Boolean {
        val q = query.trim()
        if (q.isEmpty()) {
            VoicePilotLog.add(appContext.getString(R.string.log_action_missing_param, "check_place"))
            return false
        }
        val key = GeminiPrefs.getApiKey(appContext)
        val model = GeminiPrefs.getModel(appContext)
        val lang = replyLanguage.ifEmpty { "ko" }
        val res = if (key.isNotEmpty()) {
            try {
                GeminiClient.checkPlaceWithSearch(key, model, q, lang)
            } catch (e: Exception) {
                GeminiClient.PlaceCheck(false, error = e.message ?: e.javaClass.simpleName)
            }
        } else {
            GeminiClient.PlaceCheck(false, error = "missing Gemini API key")
        }
        if (res.ok && res.text.isNotBlank()) {
            val summary = res.text.trim()
            VoicePilotLog.add(appContext.getString(R.string.log_place_check_ok_fmt, q, summary))
            val pill = appContext.getString(R.string.place_check_pill_fmt, q, summary)
            try {
                subtitleCallback?.invoke(pill)
            } catch (e: Exception) {
                // 말풍선 표시에 실패해도 결과 로그는 남아 있습니다.
            }
            return true
        }
        VoicePilotLog.add(appContext.getString(R.string.log_place_check_fail_fmt, q, res.error ?: "unknown"))
        try {
            subtitleCallback?.invoke(appContext.getString(R.string.place_check_fallback_pill, q))
        } catch (e: Exception) {
            // 무시합니다.
        }
        return searchMap(q)
    }

    // ------------------------------------------------------------ JSON 액션 실행

    /**
     * 3~4단계 Gemini Live API 가 보내는 구조화된 JSON 액션을 실행합니다.
     *
     * 예:
     *   {"action":"click","x":540,"y":1200}
     *   {"action":"swipe","x1":540,"y1":1600,"x2":540,"y2":600,"duration_ms":300}
     *   {"action":"scroll_down"}
     *   {"action":"scroll_up"}
     *   {"action":"type","text":"안녕하세요"}
     *   {"action":"back"}
     *   {"action":"home"}
     *   {"action":"launch_app","app":"YouTube"}
     *   4.3: {"action":"media_play"} / media_pause / media_toggle / media_next / media_previous
     *        {"action":"volume_up"} / volume_down / volume_mute
     *   5.0: {"action":"click_text","text":"일시정지"} / {"action":"long_click_text","text":"..."}
     *        {"action":"click_pct","x_pct":500,"y_pct":280}
     *        {"action":"double_tap","x":540,"y":1200} / {"action":"double_tap_pct","x_pct":500,"y_pct":500}
     *        {"action":"long_click","x":540,"y":1200} / {"action":"long_click_pct","x_pct":500,"y_pct":500}
     *        {"action":"wait","ms":500}
     *        {"action":"notifications"} / quick_settings / recents
     *        {"action":"open_settings","section":"wifi"}
     *        {"action":"open_url","url":"https://www.google.com/search?q=..."}
     */
    fun executeAction(actionJson: String): Boolean {
        val actionName: String
        val result: Boolean
        try {
            val json = JSONObject(actionJson)
            val rawAction = json.optString("action", "").ifEmpty { json.optString("type", "") }
            actionName = rawAction.trim().lowercase(Locale.ROOT)
            result = when (actionName) {
                "click", "tap" -> {
                    val x = json.optDouble("x", Double.NaN)
                    val y = json.optDouble("y", Double.NaN)
                    if (x.isNaN() || y.isNaN()) {
                        VoicePilotLog.add(appContext.getString(R.string.log_action_missing_param, actionJson))
                        false
                    } else {
                        clickAt(x.toFloat(), y.toFloat())
                    }
                }
                // 5.0: 이름 기반 클릭 — text / contentDescription 이 일치·포함되는 노드를 찾아 누르기
                "click_text", "clicktext", "tap_text", "tapp_text", "click_by_text", "tap_by_text" -> {
                    val text = firstNonEmpty(json, "text", "label", "name", "content_description", "desc", "query")
                    if (text.isEmpty()) {
                        VoicePilotLog.add(appContext.getString(R.string.log_action_missing_param, actionJson))
                        false
                    } else {
                        clickText(text)
                    }
                }
                "long_click_text", "longclicktext", "long_press_text", "longpresstext", "long_tap_text" -> {
                    val text = firstNonEmpty(json, "text", "label", "name", "content_description", "desc", "query")
                    if (text.isEmpty()) {
                        VoicePilotLog.add(appContext.getString(R.string.log_action_missing_param, actionJson))
                        false
                    } else {
                        longClickText(text)
                    }
                }
                // 5.0: 0~1000 정규화 좌표
                "click_pct", "clickpct", "tap_pct", "tappct" -> {
                    val xPct = json.optDouble("x_pct", json.optDouble("x", Double.NaN))
                    val yPct = json.optDouble("y_pct", json.optDouble("y", Double.NaN))
                    if (xPct.isNaN() || yPct.isNaN()) {
                        VoicePilotLog.add(appContext.getString(R.string.log_action_missing_param, actionJson))
                        false
                    } else {
                        clickPct(xPct.toFloat(), yPct.toFloat())
                    }
                }
                "double_tap", "doubletap" -> {
                    val x = json.optDouble("x", Double.NaN)
                    val y = json.optDouble("y", Double.NaN)
                    if (x.isNaN() || y.isNaN()) {
                        VoicePilotLog.add(appContext.getString(R.string.log_action_missing_param, actionJson))
                        false
                    } else {
                        doubleTap(x.toFloat(), y.toFloat())
                    }
                }
                "double_tap_pct", "doubletappct", "doubletap_pct" -> {
                    val xPct = json.optDouble("x_pct", json.optDouble("x", Double.NaN))
                    val yPct = json.optDouble("y_pct", json.optDouble("y", Double.NaN))
                    if (xPct.isNaN() || yPct.isNaN()) {
                        VoicePilotLog.add(appContext.getString(R.string.log_action_missing_param, actionJson))
                        false
                    } else {
                        doubleTapPct(xPct.toFloat(), yPct.toFloat())
                    }
                }
                "long_click", "longclick", "long_press", "longpress" -> {
                    val x = json.optDouble("x", Double.NaN)
                    val y = json.optDouble("y", Double.NaN)
                    if (x.isNaN() || y.isNaN()) {
                        VoicePilotLog.add(appContext.getString(R.string.log_action_missing_param, actionJson))
                        false
                    } else {
                        longClick(x.toFloat(), y.toFloat())
                    }
                }
                "long_click_pct", "longclickpct", "long_press_pct", "longpresspct" -> {
                    val xPct = json.optDouble("x_pct", json.optDouble("x", Double.NaN))
                    val yPct = json.optDouble("y_pct", json.optDouble("y", Double.NaN))
                    if (xPct.isNaN() || yPct.isNaN()) {
                        VoicePilotLog.add(appContext.getString(R.string.log_action_missing_param, actionJson))
                        false
                    } else {
                        longClickPct(xPct.toFloat(), yPct.toFloat())
                    }
                }
                "wait", "sleep", "delay" -> {
                    val ms = json.optLong("ms", json.optLong("duration_ms", json.optLong("duration", 500L)))
                    waitMs(ms)
                }
                "notifications", "notification", "open_notifications", "notification_shade", "notification_panel" ->
                    notifications()
                "quick_settings", "quicksettings", "quick_settings_panel", "open_quick_settings" ->
                    quickSettings()
                "recents", "recent", "recent_apps", "app_switcher", "overview" -> recents()
                "open_settings", "opensettings", "open_setting", "settings" -> {
                    val section = firstNonEmpty(json, "section", "name", "page", "screen", "setting", "target")
                    openSettings(section)
                }
                "open_url", "openurl", "open_link", "url", "browse", "search_web", "web_search", "google_search" -> {
                    val raw = firstNonEmpty(json, "url", "query", "q", "text", "search")
                    val target = if (actionName == "search_web" || actionName == "web_search" || actionName == "google_search") {
                        if (raw.isEmpty()) raw else "https://www.google.com/search?q=" + URLEncoder.encode(raw, "UTF-8")
                    } else {
                        raw
                    }
                    if (target.isEmpty()) {
                        VoicePilotLog.add(appContext.getString(R.string.log_action_missing_param, actionJson))
                        false
                    } else {
                        openUrl(target)
                    }
                }
                "swipe" -> {
                    val x1 = json.optDouble("x1", Double.NaN)
                    val y1 = json.optDouble("y1", Double.NaN)
                    val x2 = json.optDouble("x2", Double.NaN)
                    val y2 = json.optDouble("y2", Double.NaN)
                    if (x1.isNaN() || y1.isNaN() || x2.isNaN() || y2.isNaN()) {
                        VoicePilotLog.add(appContext.getString(R.string.log_action_missing_param, actionJson))
                        false
                    } else {
                        val duration = json.optLong("duration_ms", json.optLong("duration", 300L))
                        swipe(x1.toFloat(), y1.toFloat(), x2.toFloat(), y2.toFloat(), duration.coerceAtLeast(1L))
                    }
                }
                // 0.5.8: scroll_down / scroll_up 에 amount:"small" 을 주면 조금만 스크롤합니다.
                "scroll_down", "scrolldown" -> if (wantsSmallAmount(json)) scrollDownSmall() else scrollDown()
                "scroll_up", "scrollup" -> if (wantsSmallAmount(json)) scrollUpSmall() else scrollUp()
                // 0.5.8: 조금만 스크롤 전용 액션
                "scroll_down_small", "scrolldownsmall", "scroll_down_short", "scrolldown_short",
                "scroll_down_little", "small_scroll_down", "short_scroll_down", "scroll_a_little_down" -> scrollDownSmall()
                "scroll_up_small", "scrollupsmall", "scroll_up_short", "scrollup_short",
                "scroll_up_little", "small_scroll_up", "short_scroll_up", "scroll_a_little_up" -> scrollUpSmall()
                "type", "text", "input" -> {
                    val text = json.optString("text", "")
                    if (text.isEmpty()) {
                        VoicePilotLog.add(appContext.getString(R.string.log_action_missing_param, actionJson))
                        false
                    } else {
                        typeText(text)
                    }
                }
                "back" -> performGlobalBack()
                "home" -> performGlobalHome()
                "launch_app", "launchapp", "open_app", "openapp" -> {
                    val query = firstNonEmpty(json, "app", "name", "package", "query", "text")
                    if (query.isEmpty()) {
                        VoicePilotLog.add(appContext.getString(R.string.log_action_missing_param, actionJson))
                        false
                    } else {
                        launchAppByNameOrPackage(query).success
                    }
                }
                // 0.7.1: '<앱> 홈으로' — 같은 앱이면 홈 탭 클릭, 아니면 앱 열기
                "app_home", "apphome", "open_app_home", "openapphome", "go_app_home" -> {
                    val query = firstNonEmpty(json, "app", "name", "package", "query", "text")
                    if (query.isEmpty()) {
                        VoicePilotLog.add(appContext.getString(R.string.log_action_missing_param, actionJson))
                        false
                    } else {
                        appHome(query)
                    }
                }
                // 4.3 · 0.6.3: 화면 잠금·꺼짐 상태에서도 OS 수준에서 바로 동작하는 미디어·음량 액션
                //   (잠금·화면 꺼짐이면 media_* 는 프로필과 상관없이 OS 미디어 키만 보냅니다)
                "media_play", "mediaplay", "play_media", "media_resume", "resume_media" -> mediaPlay()
                "media_pause", "mediapause", "pause_media" -> mediaPause()
                "media_toggle", "mediatoggle", "play_pause", "toggle_media", "media_play_pause" -> mediaToggle()
                "media_next", "medianext", "next_media", "next_track" -> mediaNext()
                "media_previous", "mediaprevious", "media_prev", "prev_media", "previous_track" -> mediaPrevious()
                // 0.6.2: 광고 건너뛰기 — 화면의 건너뛰기/Skip 버튼을 먼저 누르고, 없으면 프로필에 맞게 대체
                "skip_ad", "skipad", "skip_ads", "skipads", "skip_advert", "skip_advertisement", "skip", "건너뛰기", "광고건너뛰기", "스킵" -> skipAd()
                "volume_up", "volumeup", "volume_raise", "louder" -> volumeUp()
                "volume_down", "volumedown", "volume_lower", "quieter" -> volumeDown()
                "volume_mute", "volumemute", "mute", "toggle_mute", "unmute" -> volumeMute()
                // 0.6.0: 드래그(정규화 좌표) · 핀치 줌 · 클립보드 · 분할 화면 · 캡처 · 카메라/갤러리 · 지도/가게 확인
                "drag_pct", "dragpct", "drag", "drag_and_drop_pct" -> {
                    val x1 = json.optDouble("x1_pct", json.optDouble("x1", Double.NaN))
                    val y1 = json.optDouble("y1_pct", json.optDouble("y1", Double.NaN))
                    val x2 = json.optDouble("x2_pct", json.optDouble("x2", Double.NaN))
                    val y2 = json.optDouble("y2_pct", json.optDouble("y2", Double.NaN))
                    if (x1.isNaN() || y1.isNaN() || x2.isNaN() || y2.isNaN()) {
                        VoicePilotLog.add(appContext.getString(R.string.log_action_missing_param, actionJson))
                        false
                    } else {
                        val duration = json.optLong("duration_ms", json.optLong("duration", DRAG_DEFAULT_DURATION_MS))
                        dragPct(x1.toFloat(), y1.toFloat(), x2.toFloat(), y2.toFloat(), duration)
                    }
                }
                "pinch_zoom", "pinchzoom", "pinch", "zoom", "zoom_in_out" -> {
                    val dir = firstNonEmpty(json, "direction", "dir", "zoom", "direction_value", "mode", "value")
                        .lowercase(Locale.ROOT)
                    val zoomIn = when {
                        dir.startsWith("out") || dir.contains("out") || dir.contains("축소") || dir.contains("缩小") || dir.contains("縮小") || dir.contains("out") -> false
                        dir.startsWith("in") || dir.contains("in") || dir.contains("확대") || dir.contains("放大") || dir.contains("拡大") -> true
                        json.optBoolean("zoom_out", false) -> false
                        !json.optDouble("scale", Double.NaN).isNaN() -> json.optDouble("scale", 1.0) >= 1.0
                        else -> true
                    }
                    val xPct = json.optDouble("x_pct", json.optDouble("x", 500.0)).toFloat()
                    val yPct = json.optDouble("y_pct", json.optDouble("y", 500.0)).toFloat()
                    pinchZoom(zoomIn, xPct, yPct)
                }
                "clipboard_copy", "clipboardcopy", "copy_text", "copytext", "copy", "copy_selection" -> {
                    val text = firstNonEmpty(json, "text", "value", "content", "query", "url", "link")
                    clipboardCopy(text)
                }
                "clipboard_paste", "clipboardpaste", "paste_text", "pastetext", "paste", "paste_clipboard" -> clipboardPaste()
                "split_screen", "splitscreen", "screen_split", "toggle_split_screen", "split_screen_toggle" -> splitScreen()
                "screen_capture", "screencapture", "screenshot", "take_screenshot", "capture_screen", "screen_shot" -> screenCapture()
                "open_camera", "opencamera", "open_camera_app" -> openCamera()
                "take_photo", "takephoto", "take_picture", "takepicture", "capture_photo", "shutter", "press_shutter" -> takePhoto()
                "open_gallery", "opengallery", "open_photos", "openphotos", "gallery" -> openGallery()
                "search_map", "searchmap", "map_search", "find_on_map", "find_place_on_map", "open_map", "openmap", "maps", "open_maps" -> {
                    val query = firstNonEmpty(json, "query", "q", "name", "place", "store", "text", "address")
                    searchMap(query)
                }
                "check_place", "checkplace", "place_check", "placecheck", "restaurant_check", "check_restaurant", "check_store", "is_good_restaurant" -> {
                    val query = firstNonEmpty(json, "query", "q", "name", "place", "store", "shop", "text")
                    checkPlace(query)
                }
                else -> {
                    VoicePilotLog.add(appContext.getString(R.string.log_action_unknown, actionJson))
                    false
                }
            }
        } catch (e: Exception) {
            VoicePilotLog.add(
                appContext.getString(R.string.log_action_invalid, actionJson, e.message ?: e.javaClass.simpleName)
            )
            return false
        }
        VoicePilotLog.add(appContext.getString(R.string.log_action_result, actionName, result.toString()))
        return result
    }

    /**
     * 5.0: 여러 액션을 순서대로 실행합니다. (최대 5개)
     * `wait` 액션은 Thread.sleep 으로 대기하므로 백그라운드 스레드에서 호출하세요.
     * 중간 액션이 실패해도 나머지 액션은 계속 실행하고, 하나라도 실패하면 false 를 돌려줍니다.
     */
    fun executeActions(actionsJsonArray: JSONArray): Boolean {
        val total = actionsJsonArray.length()
        if (total <= 0) return false
        val count = minOf(total, MAX_ACTIONS)
        if (total > MAX_ACTIONS) {
            VoicePilotLog.add(appContext.getString(R.string.log_action_limit_fmt, total, MAX_ACTIONS))
        }
        var allOk = true
        for (i in 0 until count) {
            val item = actionsJsonArray.opt(i) ?: continue
            val actionJson = when (item) {
                is JSONObject -> item.toString()
                is String -> item
                else -> continue
            }
            val ok = executeAction(actionJson)
            if (!ok) allOk = false
        }
        return allOk
    }

    /** 5.0: JSON 배열 문자열("[{...},{...}]")을 받아 순서대로 실행합니다. */
    fun executeActions(actionsJsonArray: String): Boolean {
        val array = try {
            JSONArray(actionsJsonArray.trim())
        } catch (e: Exception) {
            VoicePilotLog.add(
                appContext.getString(R.string.log_action_invalid, actionsJsonArray, e.message ?: e.javaClass.simpleName)
            )
            return false
        }
        return executeActions(array)
    }

    private fun firstNonEmpty(json: JSONObject, vararg keys: String): String {
        for (key in keys) {
            val value = json.optString(key, "").trim()
            if (value.isNotEmpty()) return value
        }
        return ""
    }

    companion object {
        private const val CLIP_LABEL = "DaonVoice"
        private const val MAX_ACTIONS = 5
        private const val DOUBLE_TAP_GAP_MS = 100L
        private const val LONG_PRESS_MS = 600L
        private const val WAIT_MIN_MS = 100L
        private const val WAIT_MAX_MS = 3000L

        /** 0.5.8: 스크롤 거리(화면 높이 대비 비율). 일반 44% · 조금만 30% */
        /** 0.6.0: drag_pct 기본·최소·최대 시간(ms) 과 take_photo 대체 탭 높이 비율 */
        private const val DRAG_DEFAULT_DURATION_MS = 350L
        private const val DRAG_MIN_DURATION_MS = 50L
        private const val DRAG_MAX_DURATION_MS = 3000L
        private const val SHUTTER_FALLBACK_Y = 0.87f

        /** 0.6.0: 카메라 셔터 버튼으로 보이는 글자·설명들 (한국어·일본어·영어·중국어) */
        private val SHUTTER_LABELS = listOf(
            "셔터", "촬영", "사진 촬영", "사진찍기", "Shutter", "Take photo", "Capture", "Take picture",
            "シャッター", "撮影", "写真を撮る", "拍照", "拍摄"
        )

        private const val NORMAL_SCROLL_FRACTION = 0.44f
        private const val SMALL_SCROLL_FRACTION = 0.30f
        private const val NORMAL_SCROLL_DURATION_MS = 320L
        private const val SMALL_SCROLL_DURATION_MS = 360L

        /** 0.6.2: 숏폼 피드(쇼츠·릴스·틱톡) 가운데 탭 좌표(0~1000) · 위/아래 스와이프 높이 비율 · 시간 */
        private const val FEED_CENTER_X_PCT = 500f
        private const val FEED_CENTER_Y_PCT = 450f
        private const val FEED_SWIPE_TOP_Y = 0.24f
        private const val FEED_SWIPE_BOTTOM_Y = 0.76f
        private const val FEED_SWIPE_MS = 260L

        /** 0.7.1: 앱 안의 '홈' 탭을 찾을 글자들 (한국어·영어·일본어) */
        private val HOME_TAB_LABELS = listOf("홈", "Home", "ホーム")

        /** 0.6.2: 광고 건너뛰기 버튼으로 찾을 글자들 (한국어·영어·일본어·중국어·스페인어·프랑스어) */
        private val SKIP_BUTTON_LABELS = listOf(
            "광고 건너뛰기", "건너뛰기", "광고 스킵", "스킵",
            "Skip Ad", "Skip ad", "Skip ads", "Skip Ads", "Skip",
            "スキップ", "広告をスキップ", "広告スキップ",
            "跳过广告", "跳过", "跳過廣告", "跳過",
            "Saltar anuncio", "Saltar", "Passer l'annonce", "Passer", "Überspringen", "Ignorar"
        )

        /** 0.5.8: scroll_down/scroll_up 의 amount 값으로 조금만 스크롤을 고르는 말들 */
        private val SMALL_AMOUNT_WORDS = setOf(
            "small", "short", "little", "slight", "slightly", "tiny", "bit", "a little",
            "조금", "살짝", "약간", "少し", "ちょっと"
        )

        /**
         * 같은 앱을 가리키는 한국어·일본어·영어 이름 묶음입니다.
         * (기기 언어와 상관없이 어떤 언어로 말해도 앱을 찾을 수 있게 합니다.)
         */
        private val ALIAS_GROUPS: List<List<String>> = listOf(
            listOf("youtube", "유튜브", "ユーチューブ"),
            listOf("settings", "설정", "設定"),
            listOf("chrome", "크롬", "クローム"),
            listOf("camera", "카메라", "カメラ"),
            listOf("phone", "전화", "電話", "다이얼러", "ダイヤル"),
            listOf("messages", "메시지", "メッセージ", "문자", "sms"),
            listOf("gmail", "지메일", "ジーメール"),
            listOf("maps", "지도", "マップ", "google maps", "구글 지도", "グーグルマップ"),
            listOf("play store", "플레이 스토어", "プレイストア", "google play", "구글 플레이", "グーグルプレイ"),
            listOf("gallery", "갤러리", "ギャラリー", "photos", "포토", "フォト"),
            listOf("clock", "시계", "時計", "알람", "アラーム"),
            listOf("calculator", "계산기", "電卓"),
            listOf("calendar", "캘린더", "カレンダー"),
            listOf("files", "파일", "ファイル", "my files", "내 파일", "マイファイル"),
            listOf("browser", "브라우저", "ブラウザ", "internet", "인터넷", "インターネット"),
            listOf("kakaotalk", "카카오톡", "카톡", "kakao"),
            listOf("line", "라인", "ライン"),
            listOf("instagram", "인스타그램", "인스타", "インスタ"),
            listOf("whatsapp", "왓츠앱", "ワッツアップ"),
            listOf("telegram", "텔레그램", "テレグラム"),
            listOf("slack", "슬랙", "スラック"),
            listOf("notion", "노션", "ノーション"),
            listOf("amazon", "아마존", "アマゾン"),
            listOf("naver", "네이버", "ネイバー"),
            listOf("daonvoice", "다온보이스", "다온", "daon", "ダオンボイス", "noahvoice", "노아보이스", "ノアボイス", "voicepilot", "보이스파일럿", "ボイスパイロット"),
            listOf("recorder", "voice recorder", "녹음", "음성 녹음", "レコーダー", "ボイスレコーダー"),
            listOf("contacts", "연락처", "連絡先", "주소록"),
            listOf("weather", "날씨", "天気", "ウェザー"),
            listOf("music", "뮤직", "음악", "ミュージック", "youtube music", "유튜브 뮤직", "ユーチューブミュージック"),
            listOf("translate", "translator", "번역", "번역기", "翻訳", "google 번역", "google 翻訳")
        )
    }
}
