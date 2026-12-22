package com.jihoon.voicepilot

import android.graphics.Rect
import android.view.accessibility.AccessibilityNodeInfo
import java.util.Locale

/**
 * NoahVoice 0.6.2: 지금 화면의 **앱 종류(프로필)** 를 분류합니다.
 *
 * 같은 "일시정지"·"다음 영상"·"광고 건너뛰기" 라도 앱마다 동작 방식이 다릅니다.
 *   - YouTube Shorts / Instagram Reels / TikTok : 세로 숏폼 피드 → 화면 가운데 탭으로 재생·일시정지,
 *     위로 스와이프 = 다음 영상, 아래로 스와이프 = 이전 영상.
 *   - YouTube 일반 동영상 : OS 미디어 키(일시정지·재생) + 화면의 "건너뛰기/Skip" 버튼을 찾아 광고 건너뛰기.
 *   - 음악·팟캐스트 앱 : OS 미디어 키(화면이 꺼져 있어도 동작).
 *   - 그 밖의 일반 앱 : 평범한 미디어 키·스크롤·화면 조작 + AI 프롬프트에 [AppProfile: GENERAL_APP] 안내.
 *
 * 분류는 현재 포그라운드 앱 패키지 이름과 접근성 UI 트리의 표시(Shorts·릴스·리믹스·사운드·세로형
 * 오른쪽 액션바 등)를 함께 보고 판단합니다.
 */
enum class AppContextProfile {

    /** YouTube Shorts — 세로 숏폼 피드 (com.google.android.youtube + Shorts 표시) */
    YOUTUBE_SHORTS,

    /** YouTube 일반 동영상 (com.google.android.youtube, Shorts 아님) */
    YOUTUBE_VIDEO,

    /** Instagram Reels — 세로 숏폼 피드 (com.instagram.android + Reels 표시) */
    INSTAGRAM_REELS,

    /** TikTok — 세로 숏폼 피드 */
    TIKTOK,

    /** Spotify · YouTube Music · Apple Music · Samsung Music · MelOn · Genie · LINE Music · Podcasts 등 */
    MUSIC_AUDIO,

    /** 그 밖의 모든 앱 (브라우저·피드·메신저·편집기·지도·쇼핑·설정 …) */
    GENERAL_APP;

    /** 세로형 숏폼 피드인지 — 가운데 탭으로 재생/일시정지, 위/아래 스와이프로 다음/이전 */
    val isVerticalFeed: Boolean
        get() = this == YOUTUBE_SHORTS || this == INSTAGRAM_REELS || this == TIKTOK

    /** 로그·말풍선에 쓰는 짧은 이름 */
    val displayName: String
        get() = when (this) {
            YOUTUBE_SHORTS -> "YouTube Shorts"
            YOUTUBE_VIDEO -> "YouTube"
            INSTAGRAM_REELS -> "Instagram Reels"
            TIKTOK -> "TikTok"
            MUSIC_AUDIO -> "Music"
            GENERAL_APP -> "General"
        }

    /**
     * Gemini · Groq 프롬프트에 그대로 들어가는 `[AppProfile: <NAME>]` 안내 줄.
     * AI 가 지금 앱에 맞는 액션(media_pause → 가운데 탭, skip_ad, 스와이프 등)을 고르도록 돕습니다.
     */
    fun promptLine(): String = when (this) {
        YOUTUBE_SHORTS ->
            "[AppProfile: YOUTUBE_SHORTS] The foreground app is YouTube Shorts (vertical short-video feed). " +
                "For pause/play return {\"type\":\"media_pause\"} / {\"type\":\"media_play\"} — the app taps the video center automatically (do not add a separate click). " +
                "For the next Short return {\"type\":\"media_next\"} (the app swipes up); for the previous Short {\"type\":\"media_previous\"} (swipes down). " +
                "For \"광고 건너뛰기\" / \"스킵\" / \"skip ad\" return {\"type\":\"skip_ad\"}."
        YOUTUBE_VIDEO ->
            "[AppProfile: YOUTUBE_VIDEO] The foreground app is YouTube playing a regular video (not Shorts). " +
                "For pause/play return {\"type\":\"media_pause\"} / {\"type\":\"media_play\"} (OS media keys). " +
                "For \"광고 건너뛰기\" / \"스킵\" / \"Skip ad\" / \"スキップ\" return {\"type\":\"skip_ad\"} — the app taps the visible Skip / 건너뛰기 button first and falls back to fast-forward. " +
                "Next/previous video: {\"type\":\"media_next\"} / {\"type\":\"media_previous\"}."
        INSTAGRAM_REELS ->
            "[AppProfile: INSTAGRAM_REELS] The foreground app is Instagram Reels (vertical short-video feed). " +
                "For pause/play return {\"type\":\"media_pause\"} / {\"type\":\"media_play\"} — the app taps the video center. " +
                "For the next Reel return {\"type\":\"media_next\"} (swipes up); previous Reel {\"type\":\"media_previous\"} (swipes down). " +
                "For \"광고 건너뛰기\" / \"스킵\" / \"skip ad\" return {\"type\":\"skip_ad\"}."
        TIKTOK ->
            "[AppProfile: TIKTOK] The foreground app is TikTok (vertical short-video feed). " +
                "For pause/play return {\"type\":\"media_pause\"} / {\"type\":\"media_play\"} — the app taps the video center. " +
                "For the next video return {\"type\":\"media_next\"} (swipes up); previous video {\"type\":\"media_previous\"} (swipes down). " +
                "For \"광고 건너뛰기\" / \"스킵\" / \"skip ad\" return {\"type\":\"skip_ad\"}."
        MUSIC_AUDIO ->
            "[AppProfile: MUSIC_AUDIO] The foreground app is a music or podcast player. " +
                "Pause, play, next and previous use the OS media keys: {\"type\":\"media_pause\"} / {\"type\":\"media_play\"} / {\"type\":\"media_next\"} / {\"type\":\"media_previous\"} — they work even with the screen off or locked."
        GENERAL_APP ->
            "[AppProfile: GENERAL_APP] The foreground app is a general app (browser, feed, messenger, editor, map, shop, settings…). " +
                "Pick the actions that fit what is actually on the screen (click_text / click_pct / scroll_down / scroll_up / media_pause / media_play …). " +
                "For \"광고 건너뛰기\" / \"스킵\" / \"skip ad\" use {\"type\":\"skip_ad\"} — it taps a visible Skip button, otherwise sends the next-media key."
    }

    companion object {
        /** 문자열(프로필 이름)을 다시 enum 으로 — 로그·테스트용 */
        fun fromName(raw: String?): AppContextProfile? {
            val key = raw?.trim()?.uppercase(Locale.ROOT) ?: return null
            return entries.firstOrNull { it.name == key }
        }
    }
}

/**
 * 0.6.2: 포그라운드 앱 패키지 + 접근성 UI 트리 표시를 보고 [AppContextProfile] 을 고릅니다.
 * 접근성 서비스가 꺼져 있거나 알 수 없으면 안전하게 [AppContextProfile.GENERAL_APP].
 */
object AppContextProfileClassifier {

    /** 지금 화면의 프로필 (기본은 현재 접근성 서비스) */
    fun current(service: VoicePilotAccessibilityService? = VoicePilotAccessibilityService.instance): AppContextProfile =
        detect(service)

    /** 지금 화면의 [AppProfile: …] 프롬프트 줄 */
    fun promptLine(profile: AppContextProfile = current()): String = profile.promptLine()

    fun detect(service: VoicePilotAccessibilityService?): AppContextProfile {
        val svc = service ?: return AppContextProfile.GENERAL_APP
        val pkg = try {
            svc.foregroundPackage()?.lowercase(Locale.ROOT)?.trim().orEmpty()
        } catch (e: Exception) {
            ""
        }
        if (pkg.isEmpty()) return AppContextProfile.GENERAL_APP

        // 1) TikTok (com.zhiliaoapp.musically / com.ss.android.ugc.trill / aweme)
        if (isTikTokPackage(pkg)) return AppContextProfile.TIKTOK

        // 2) YouTube 본 앱 (YouTube Music 은 com.google.android.apps.youtube.music 이라 아래 음악으로)
        if (pkg == "com.google.android.youtube" || pkg.startsWith("com.google.android.youtube.")) {
            return if (looksLikeShorts(svc)) AppContextProfile.YOUTUBE_SHORTS else AppContextProfile.YOUTUBE_VIDEO
        }

        // 3) Instagram — Reels 플레이어일 때만 INSTAGRAM_REELS, 일반 피드·DM 은 GENERAL_APP
        if (pkg == "com.instagram.android" || pkg.startsWith("com.instagram.android.") || pkg.contains("instagram")) {
            return if (looksLikeReels(svc)) AppContextProfile.INSTAGRAM_REELS else AppContextProfile.GENERAL_APP
        }

        // 4) 음악·팟캐스트
        if (isMusicAudioPackage(pkg)) return AppContextProfile.MUSIC_AUDIO

        // 5) 그 밖의 모든 앱
        return AppContextProfile.GENERAL_APP
    }

    /** 테스트용: 패키지 이름만으로 프로필 골격을 빠르게 확인합니다. (UI 표시가 필요한 Shorts/Reels 는 패키지만으로 판정) */
    fun classifyPackageOnly(pkgName: String?): AppContextProfile {
        val pkg = pkgName?.lowercase(Locale.ROOT)?.trim().orEmpty()
        if (pkg.isEmpty()) return AppContextProfile.GENERAL_APP
        if (isTikTokPackage(pkg)) return AppContextProfile.TIKTOK
        if (pkg == "com.google.android.youtube" || pkg.startsWith("com.google.android.youtube.")) {
            return AppContextProfile.YOUTUBE_VIDEO
        }
        if (pkg == "com.instagram.android" || pkg.startsWith("com.instagram.android.") || pkg.contains("instagram")) {
            return AppContextProfile.GENERAL_APP
        }
        if (isMusicAudioPackage(pkg)) return AppContextProfile.MUSIC_AUDIO
        return AppContextProfile.GENERAL_APP
    }

    // ------------------------------------------------------------------ 패키지 분류

    private val TIKTOK_PACKAGES = setOf(
        "com.zhiliaoapp.musically", "com.zhiliaoapp.musically.go",
        "com.ss.android.ugc.trill", "com.ss.android.ugc.aweme",
        "com.ss.android.ugc.live"
    )

    private fun isTikTokPackage(pkg: String): Boolean =
        pkg in TIKTOK_PACKAGES ||
            pkg.contains("zhiliaoapp.musically") ||
            pkg.contains("ss.android.ugc.trill") ||
            pkg.contains("ss.android.ugc.aweme")

    /** 음악·팟캐스트 앱 패키지/키워드 (TikTok 의 musically 는 위에서 먼저 걸러집니다) */
    private val MUSIC_KEYWORDS = listOf(
        "spotify", "youtubemusic", "youtube.music", "apple.android.music", "apple.music",
        "samsung.android.app.music", "sec.android.app.music", "melon", "genie",
        "linemusic", "line.music", "linecorp.linemusic", "podcast", "soundcloud",
        "deezer", "tidal", "audible", "amazon.mp3", "doubletwist", "poweramp",
        "neutron", "blackplayer", "musicolet", "aimp", "bubbleupnp", "kakaomusic",
        "audioplayer", "radio", "music"
    )

    private fun isMusicAudioPackage(pkg: String): Boolean {
        if (isTikTokPackage(pkg)) return false
        if (pkg.contains("music") && !pkg.contains("musically")) return true
        return MUSIC_KEYWORDS.any { pkg.contains(it) }
    }

    // ------------------------------------------------------------------ UI 표시 수집

    private data class LabelNode(val label: String, val bounds: Rect)

    /** 접근성 활성 창(대화상자 포함)을 돌며 보이는 글자·설명과 화면 좌표를 모읍니다. */
    private fun collectLabels(svc: VoicePilotAccessibilityService, maxNodes: Int = 800): List<LabelNode> {
        val out = ArrayList<LabelNode>()
        val roots = try {
            svc.activeRoots()
        } catch (e: Exception) {
            emptyList()
        }
        for (root in roots) {
            val queue = ArrayList<AccessibilityNodeInfo>()
            queue.add(root)
            var head = 0
            var visited = 0
            while (head < queue.size && visited < maxNodes && out.size < 400) {
                val node = queue[head]
                head++
                visited++
                try {
                    if (node.isVisibleToUser) {
                        val text = node.text?.toString()?.trim().orEmpty()
                        val desc = node.contentDescription?.toString()?.trim().orEmpty()
                        if (text.isNotEmpty() || desc.isNotEmpty()) {
                            val b = Rect()
                            try {
                                node.getBoundsInScreen(b)
                            } catch (e: Exception) {
                                b.setEmpty()
                            }
                            if (text.isNotEmpty()) out.add(LabelNode(text, Rect(b)))
                            if (desc.isNotEmpty() && desc != text) out.add(LabelNode(desc, Rect(b)))
                        }
                    }
                    for (i in 0 until node.childCount) {
                        val child = try {
                            node.getChild(i)
                        } catch (e: Exception) {
                            null
                        }
                        if (child != null) queue.add(child)
                    }
                } catch (e: Exception) {
                    // 노드 하나를 읽지 못해도 나머지는 계속 봅니다.
                }
            }
        }
        return out
    }

    // ------------------------------------------------------------------ Shorts / Reels 판별

    private fun startsWithAny(t: String, vararg prefixes: String): Boolean {
        for (p in prefixes) if (t.startsWith(p)) return true
        return false
    }

    /**
     * YouTube Shorts 플레이어인지: (1) 화면 위쪽(상위 30%)의 "Shorts/쇼츠" 머리글,
     * (2) "리믹스/Remix" 또는 "사운드/Sound/원본 오디오" 표시,
     * (3) 화면 오른쪽 가장자리(x ≥ 65%)에 세로로 놓인 좋아요·싫어요·댓글·공유 액션바 중 3개 이상.
     * 일반 동영상 화면의 좋아요 줄(왼쪽 아래 가로 배치)과 구분됩니다.
     */
    private fun looksLikeShorts(svc: VoicePilotAccessibilityService): Boolean {
        val screen = try {
            svc.getScreenSize()
        } catch (e: Exception) {
            return false
        }
        if (screen.x <= 0 || screen.y <= 0) return false
        val labels = collectLabels(svc)
        var sawShortsHeader = false
        var sawRemixOrSound = false
        val actionBar = HashSet<String>()
        var rightSideLike = false
        for (ln in labels) {
            val t = ln.label.lowercase(Locale.ROOT).trim()
            if (t.isEmpty()) continue
            val topArea = ln.bounds.top < screen.y * 0.30f
            if (t == "shorts" || t == "쇼츠" || t == "숏츠" || t == "ショート" || t == "ショート動画") {
                if (topArea) sawShortsHeader = true
            }
            if (t.contains("리믹스") || t.contains("リミックス") || t.contains("remix")) sawRemixOrSound = true
            if (t.contains("사운드") || t.contains("サウンド") || t.contains("original audio") ||
                t.contains("원본 오디오") || t.contains("原音")
            ) {
                sawRemixOrSound = true
            }
            val rightSide = ln.bounds.left >= screen.x * 0.65f
            if (startsWithAny(t, "좋아요", "高評価", "like")) {
                actionBar.add("like")
                if (rightSide) rightSideLike = true
            }
            if (startsWithAny(t, "싫어요", "低評価", "dislike")) actionBar.add("dislike")
            if (startsWithAny(t, "댓글", "コメント", "comment")) actionBar.add("comment")
            if (startsWithAny(t, "공유", "共有", "share")) actionBar.add("share")
        }
        return sawShortsHeader || sawRemixOrSound || (rightSideLike && actionBar.size >= 3)
    }

    /**
     * Instagram Reels 플레이어인지: "Reels/릴스/リール/리믹스/Remix" 표시, 또는
     * 화면 오른쪽 가장자리의 좋아요·댓글·공유·저장 액션바(3개 이상), 또는 오디오 표시 + 오른쪽 액션바 2개 이상.
     * 일반 피드의 좋아요·댓글·공유 줄은 게시물 아래 가로 전체에 놓여 왼쪽에 있어 구분됩니다.
     */
    private fun looksLikeReels(svc: VoicePilotAccessibilityService): Boolean {
        val screen = try {
            svc.getScreenSize()
        } catch (e: Exception) {
            return false
        }
        val labels = collectLabels(svc)
        var sawReelsMarker = false
        var sawAudioMarker = false
        val rightBar = HashSet<String>()
        for (ln in labels) {
            val t = ln.label.lowercase(Locale.ROOT).trim()
            if (t.isEmpty()) continue
            if (t.contains("reels") || t.contains("릴스") || t.contains("リール") ||
                t.contains("리믹스") || t.contains("リミックス") || t.contains("remix")
            ) {
                sawReelsMarker = true
            }
            if (t.contains("오디오") || t.contains("オーディオ") || t.contains("original audio") || t.contains("audio")) {
                sawAudioMarker = true
            }
            val rightSide = ln.bounds.left >= screen.x * 0.65f
            if (rightSide) {
                if (startsWithAny(t, "좋아요", "いいね", "like")) rightBar.add("like")
                if (startsWithAny(t, "댓글", "コメント", "comment")) rightBar.add("comment")
                if (startsWithAny(t, "공유", "シェア", "share", "보내기", "send")) rightBar.add("share")
                if (startsWithAny(t, "저장", "保存", "save", "bookmark")) rightBar.add("save")
            }
        }
        return sawReelsMarker || rightBar.size >= 3 || (sawAudioMarker && rightBar.size >= 2)
    }
}
