package com.jihoon.voicepilot

import android.content.ClipData
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ResolveInfo
import android.graphics.Point
import android.media.AudioManager
import android.os.Bundle
import android.os.SystemClock
import android.view.KeyEvent
import android.view.WindowManager
import android.view.accessibility.AccessibilityNodeInfo
import org.json.JSONObject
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
 */
class ActionExecutor(context: Context) {

    private val appContext: Context = context.applicationContext

    private val service: VoicePilotAccessibilityService?
        get() = VoicePilotAccessibilityService.instance

    private fun failNoAccessibility(): Boolean {
        VoicePilotLog.add(appContext.getString(R.string.log_no_accessibility_action))
        return false
    }

    // ------------------------------------------------------------ 기본 동작

    /** 지정한 화면 좌표 (x, y)를 한 번 탭합니다. */
    fun clickAt(x: Float, y: Float): Boolean {
        val svc = service ?: return failNoAccessibility()
        return svc.clickAt(x, y)
    }

    /** (x1, y1)에서 (x2, y2)로 durationMs 동안 손가락을 끌어 스와이프합니다. */
    fun swipe(x1: Float, y1: Float, x2: Float, y2: Float, durationMs: Long = 300L): Boolean {
        val svc = service ?: return failNoAccessibility()
        return svc.swipe(x1, y1, x2, y2, durationMs)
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
    fun scrollDown(): Boolean {
        val svc = service ?: return failNoAccessibility()
        val size = svc.getScreenSize()
        val cx = size.x / 2f
        val startY = size.y * 0.72f
        val endY = size.y * 0.28f
        val sent = svc.swipe(cx, startY, cx, endY, 320L)
        VoicePilotLog.add(appContext.getString(R.string.log_scroll_down))
        return sent
    }

    /** 화면을 위로(scroll_up) 스크롤합니다. 손가락을 위에서 아래로 밉니다. */
    fun scrollUp(): Boolean {
        val svc = service ?: return failNoAccessibility()
        val size = svc.getScreenSize()
        val cx = size.x / 2f
        val startY = size.y * 0.28f
        val endY = size.y * 0.72f
        val sent = svc.swipe(cx, startY, cx, endY, 320L)
        VoicePilotLog.add(appContext.getString(R.string.log_scroll_up))
        return sent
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

        val found = best
        if (found == null || bestScore <= 0) {
            VoicePilotLog.add(appContext.getString(R.string.log_launch_not_found, q))
            return LaunchResult(false, null, null)
        }

        val info = found.activityInfo
        val launchIntent = Intent(Intent.ACTION_MAIN).apply {
            addCategory(Intent.CATEGORY_LAUNCHER)
            component = ComponentName(info.packageName, info.name)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
        }
        return try {
            appContext.startActivity(launchIntent)
            val shownLabel = bestLabel ?: info.packageName
            VoicePilotLog.add(appContext.getString(R.string.log_launch_ok, shownLabel, info.packageName))
            LaunchResult(true, shownLabel, info.packageName)
        } catch (e: Exception) {
            VoicePilotLog.add(
                appContext.getString(R.string.log_launch_failed, q, e.message ?: e.javaClass.simpleName)
            )
            LaunchResult(false, null, null)
        }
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

    /** 4.3: 재생 / 재개 (KEYCODE_MEDIA_PLAY) */
    fun mediaPlay(): Boolean = dispatchMediaKey(KeyEvent.KEYCODE_MEDIA_PLAY)

    /** 4.3: 일시정지 (KEYCODE_MEDIA_PAUSE) */
    fun mediaPause(): Boolean = dispatchMediaKey(KeyEvent.KEYCODE_MEDIA_PAUSE)

    /** 4.3: 재생/일시정지 토글 (KEYCODE_MEDIA_PLAY_PAUSE) */
    fun mediaToggle(): Boolean = dispatchMediaKey(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE)

    /** 4.3: 다음 곡 / 다음 영상 (KEYCODE_MEDIA_NEXT) */
    fun mediaNext(): Boolean = dispatchMediaKey(KeyEvent.KEYCODE_MEDIA_NEXT)

    /** 4.3: 이전 곡 / 이전 영상 (KEYCODE_MEDIA_PREVIOUS) */
    fun mediaPrevious(): Boolean = dispatchMediaKey(KeyEvent.KEYCODE_MEDIA_PREVIOUS)

    /**
     * 4.3: 미디어 음량을 조절합니다. 화면이 꺼져 있어도 STREAM_MUSIC 을 바로 바꿉니다.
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
                "scroll_down", "scrolldown" -> scrollDown()
                "scroll_up", "scrollup" -> scrollUp()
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
                // 4.3: 화면 잠금 없이 OS 수준에서 바로 동작하는 미디어·음량 액션
                "media_play", "mediaplay", "play_media", "media_resume", "resume_media" -> mediaPlay()
                "media_pause", "mediapause", "pause_media" -> mediaPause()
                "media_toggle", "mediatoggle", "play_pause", "toggle_media", "media_play_pause" -> mediaToggle()
                "media_next", "medianext", "next_media", "next_track" -> mediaNext()
                "media_previous", "mediaprevious", "media_prev", "prev_media", "previous_track" -> mediaPrevious()
                "volume_up", "volumeup", "volume_raise", "louder" -> volumeUp()
                "volume_down", "volumedown", "volume_lower", "quieter" -> volumeDown()
                "volume_mute", "volumemute", "mute", "toggle_mute", "unmute" -> volumeMute()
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

    private fun firstNonEmpty(json: JSONObject, vararg keys: String): String {
        for (key in keys) {
            val value = json.optString(key, "").trim()
            if (value.isNotEmpty()) return value
        }
        return ""
    }

    companion object {
        private const val CLIP_LABEL = "VoicePilot"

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
            listOf("voicepilot", "보이스파일럿", "ボイスパイロット"),
            listOf("recorder", "voice recorder", "녹음", "음성 녹음", "レコーダー", "ボイスレコーダー"),
            listOf("contacts", "연락처", "連絡先", "주소록"),
            listOf("weather", "날씨", "天気", "ウェザー"),
            listOf("music", "뮤직", "음악", "ミュージック", "youtube music", "유튜브 뮤직", "ユーチューブミュージック"),
            listOf("translate", "translator", "번역", "번역기", "翻訳", "google 번역", "google 翻訳")
        )
    }
}
