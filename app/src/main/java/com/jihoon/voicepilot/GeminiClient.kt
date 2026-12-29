package com.jihoon.voicepilot

import android.os.Handler
import android.os.Looper
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.Locale

/**
 * VoicePilot 3단계: Gemini 멀티모달 클라이언트 (외부 라이브러리 없이 HttpURLConnection 만 사용).
 *
 * - `generateContent` REST API 를 호출합니다.
 *   `https://generativelanguage.googleapis.com/v1beta/models/{model}:generateContent?key={apiKey}`
 * - 한 번의 요청에 아래를 함께 보냅니다.
 *     ① 사용자의 질문 — 음성 오디오(audio/wav) 또는 텍스트.
 *        음성은 별도 STT 언어 고정 없이 Gemini 가 한국어·일본어·영어·혼용 발화를 직접 알아듣습니다.
 *     ② 현재 화면 스크린샷(image/jpeg, 있으면 첨부)
 *     ③ 접근성 서비스의 화면 UI 트리 텍스트([VoicePilotAccessibilityService.dumpUiTree])
 * - 시스템 프롬프트로 "질문과 같은 언어로 짧고 친절하게 답하고, JSON 한 개로만 답하라"고 지시합니다.
 *   응답 형식: {"lang":"ko|ja|en|...","speech":"음성으로 읽을 짧은 답","action":null 또는 {"type":"click",...}}
 * - Gemini 가 마크다운 백틱(```json ... ```)을 섞거나 필드가 빠져도 죽지 않도록
 *   정규식으로 정제한 뒤 optString / optJSONObject 로 방어적으로 읽습니다.
 * - 네트워크 요청은 백그라운드 스레드에서 하고, 결과는 메인 스레드로 돌려줍니다.
 */
object GeminiClient {

    private const val API_BASE = "https://generativelanguage.googleapis.com/v1beta/models/"
    private const val CONNECT_TIMEOUT_MS = 15_000
    private const val READ_TIMEOUT_MS = 90_000
    private const val MAX_UI_TREE_CHARS = 12_000
    // 0.5.2: 800 → 2048. 한국어·일본어가 유니코드 이스케이프로 길어지면 800 토큰에서 JSON 이 쉽게 잘렸습니다.
    private const val MAX_OUTPUT_TOKENS = 2048
    private const val MAX_AUDIO_BYTES = 8 * 1024 * 1024
    private const val MAX_ACTIONS = 5

    /** 0.5.1: 예비 모델 시도 1회당 연결·읽기 타임아웃 (12초) */
    private const val FALLBACK_TIMEOUT_MS = 12_000

    /** 0.5.1: 한 번에 시도하는 예비 모델 최대 개수 */
    private const val MAX_FALLBACK_MODELS = 3

    /** 0.6.0: 가게·식당 평판 Google Search 그라운딩 확인의 읽기 타임아웃 (20초) */
    private const val PLACE_CHECK_TIMEOUT_MS = 20_000

    /** 0.6.0: 자율 재확인 루프 최대 턴 수 (프롬프트 안내용 · HandsFreeSessionManager.MAX_AUTONOMOUS_TURNS 와 같은 값) */
    private const val MAX_LOOP_TURNS_PROMPT = 6

    /** Gemini 에 보낼 질문 한 건 */
    data class Query(
        /** 0.5.4: AiRouter가 제공자별로 채웁니다. 직접 GeminiClient.ask 에 넘길 때만 지정합니다. */
        val apiKey: String = "",
        val model: String = "",
        val questionText: String? = null,
        val audioWav: ByteArray? = null,
        val screenshotJpeg: ByteArray? = null,
        val uiTree: String? = null,
        /** 5.0: 실제 폰 화면 크기(px). buildPromptText 에 screen: {W}x{H} 로 들어갑니다. */
        val screenWidth: Int = 0,
        val screenHeight: Int = 0,
        /** 5.0: 자율 루프 턴 번호 (1 = 첫 턴, 2~3 = 동작 후 재확인 턴) */
        val loopTurn: Int = 1,
        /** 5.0: 첫 턴에서 받아쓴 사용자의 원래 명령 */
        val originalCommand: String = "",
        /** 5.0: 이미 실행한 동작 요약 */
        val previousActionsSummary: String = "",
        /** 5.0: 이 호출에서 continue_loop 자율 루프를 지원하는지 (핸즈프리 VAD만 true) */
        val allowContinueLoop: Boolean = false,
        /** 0.6.0: Whisper 등이 감지한 사용자의 실제 발화 언어 코드 (ko/ja/en/es/zh…) — 답변 언어를 맞추는 데 씁니다. */
        val detectedLanguage: String = ""
    )

    /** Gemini 가 돌려준 (정제된) 대답 */
    data class Reply(
        val ok: Boolean,
        val lang: String = "",
        val speech: String = "",
        /** 하위 호환용: actions 배열의 첫 번째 액션 (또는 기존 action 단일 필드) */
        val actionJson: String? = null,
        val error: String? = null,
        /** 4단계: 사용자가 한 말의 받아쓰기 (핸즈프리 정지 명령 감지용) */
        val heard: String = "",
        /** 4단계: 사용자가 핸즈프리를 그만하라고 말했는지 */
        val stop: Boolean = false,
        /** 5.0: 순서대로 실행할 액션 목록 (최대 5개) */
        val actionsJson: List<String> = emptyList(),
        /** 5.0: 동작 후 화면을 다시 확인해야 하는지 (자율 루프 계속) */
        val continueLoop: Boolean = false,
        /** 0.5.4: 이 답을 만든 제공자 ("gemini" / "groq") — 로그·말풍선에 [Gemini]/[Groq] 로 표시 */
        val provider: String = "",
        /** 0.5.4: 이 답을 만든 모델 이름 */
        val model: String = "",
        /** 0.5.4: 왕복에 걸린 시간(ms) */
        val latencyMs: Long = 0L,
        /** 0.6.5: 소음·유튜브 대화 차단 센서가 "유튜브 대사·주변 잡음"으로 판단해 조용히 버린 응답 */
        val silentIgnore: Boolean = false,
        /** 0.7.1: 조용히 버린 이유 코드 (MEDIA_SPEECH / NO_WAKE_WORD / WAKE_WORD_ONLY / EMPTY) — 로그·알약 표시용 */
        val ignoreReason: String = "",
        /** 0.7.2: 호출어("다온아")만 말해 8초 명령 대기 창을 열었음 — 핸즈프리가 "🟢 듣는 중 — 말씀하세요 (8초)" 를 표시 */
        val wakeArmed: Boolean = false,
        /** 0.6.5: 이미 Whisper 받아쓰기 단계에서 소음·호출어 게이트를 통과한 응답 (중복 차단 방지) */
        val gateChecked: Boolean = false
    )

    private val mainHandler = Handler(Looper.getMainLooper())

    /** 시스템 프롬프트: 짧고 친절하게, 질문과 같은 언어로, 반드시 JSON 하나로 답하게 합니다. (5.0: 다중 액션·자율 루프) */
    private const val SYSTEM_PROMPT = """You are DaonVoice (formerly NoahVoice/VoicePilot), a friendly voice assistant that controls the user's Android phone by voice.
You receive: (1) the user's question — either an audio recording or typed text — which may be in ANY language (Korean, Japanese, English, Chinese, Spanish, French, German, etc.) or a mix of languages; understand the audio directly in whatever language is spoken, (2) optionally a screenshot of the phone's current screen, (3) a text dump of the current screen's accessibility UI tree (buttons, text, clickable elements and their pixel bounds), and (4) the phone's real screen size in pixels, given as screen: {W}x{H}.

The phone's real screen size is always given in the prompt as screen: {W}x{H}. The attached screenshot may be scaled down, so NEVER estimate pixel coordinates from the image's own resolution. For pixel coordinates, use the bounds from the UI tree. For any position you judge from the screenshot, use normalized click_pct coordinates (0 to 1000 on each axis: 0,0 = top-left, 500,500 = center, 1000,1000 = bottom-right).

Answer in the SAME language the user actually spoke (detect it from the audio or from "heard" — never default to Korean when the user spoke another language), briefly (1 to 3 short sentences), kindly, and in simple words. The user hears your answer through text-to-speech, so write natural spoken language without markdown, lists, emoji or URLs.

Respond with ONLY one JSON object, exactly in this shape:
{"lang":"ko|ja|en|...","speech":"short answer to read aloud","actions":[],"continue_loop":false,"heard":"the user's words transcribed verbatim","stop":false}

HOW ACTIONS WORK:
- "actions" is an array of 0 to 5 action objects that the phone executes IN ORDER. Put every phone action the user asked for in this array (for example a click_text followed by a wait). When no phone action is requested, use [].
- "continue_loop": set it to true ONLY when you must look at the screen again after this step before you can finish the task (for example: tap the video so the controls appear, then tap the fullscreen button; or open a menu and then pick an item). When continue_loop is true, the phone executes your actions, waits about 0.35 seconds, takes a FRESH screenshot and FRESH UI tree, and asks you again. You can do this for up to 6 turns in total (turn 1 to turn 6). On the final turn set "continue_loop": false and put the short final answer the user hears in "speech". Only the final turn's speech is read aloud, so keep intermediate speech empty or very short.
- If one step is enough (scroll, open an app, tap a button that is already visible, media keys, volume, open settings, open a URL), set "continue_loop": false and finish in this single turn to keep the response fast.
- Add {"type":"wait","ms":500} when you need a short pause (100 to 3000 ms) between steps.

Allowed action objects:
- {"type":"click_text","text":"<label>"}  = find the visible on-screen element whose text or content description equals or contains <label>, and tap it. USE THIS FIRST whenever the target has a readable label (for example "전체화면", "일시정지", "Pause", "구독", "좋아요", "로그인", "검색", "다음", "送信"). It is the most reliable way to tap buttons and links.
- {"type":"long_click_text","text":"<label>"}  = long-press the element with that label.
- {"type":"click","x":<pixel x>,"y":<pixel y>}  = tap at pixel coordinates taken from the UI tree bounds.
- {"type":"click_pct","x_pct":<0-1000>,"y_pct":<0-1000>}  = tap at a normalized position on the real screen (0-1000 on each axis). Use this for any position estimated from the screenshot, such as the center of a video.
- {"type":"double_tap","x":..,"y":..} or {"type":"double_tap_pct","x_pct":..,"y_pct":..}  = two quick taps about 100 ms apart (for example YouTube double-tap to skip 10 seconds).
- {"type":"long_click","x":..,"y":..} or {"type":"long_click_pct","x_pct":..,"y_pct":..}  = press and hold for 600 ms (context menus, select text, etc.).
- {"type":"swipe","x1":..,"y1":..,"x2":..,"y2":..,"duration_ms":300}  = drag the finger from (x1,y1) to (x2,y2).
- {"type":"scroll_down"}  = show the content FURTHER DOWN the page (scroll towards the bottom of the page; e.g. "아래로 내려줘", "밑으로 내려", "다음 내용", "scroll down", "下にスクロール").
- {"type":"scroll_up"}  = show the content FURTHER UP the page (scroll towards the top of the page; e.g. "위로 올려줘", "위쪽으로 올라가", "이전 내용", "scroll up", "上にスクロール").
- {"type":"scroll_down_small"}  = small gentle scroll down — move the content only about 30% of the screen height (e.g. "조금만 아래로 내려", "조금만 내려", "살짝 내려", "조금 아래로", "조금 더 내려", "조금만 밑으로", "조금만 스크롤", "scroll down a little", "scroll down slightly", "少し下に", "ちょっと下"). Use this — NOT scroll_down — whenever the user says "조금", "살짝", "a little", "slightly", "少し", "ちょっと". {"type":"scroll_down","amount":"small"} is also accepted.
- {"type":"scroll_up_small"}  = small gentle scroll up — move the content only about 30% of the screen height (e.g. "조금만 위로 올려", "조금만 올려", "살짝 올려", "조금 위로", "조금 더 올려", "조금만 위로", "scroll up a little", "scroll up slightly", "少し上に", "ちょっと上"). {"type":"scroll_up","amount":"small"} is also accepted.
- {"type":"type","text":"<text to type into the focused text field>"}
- {"type":"back"}  = go back to the previous screen ("뒤로", "뒤로 가", "뒤로가", "뒤로가기", "뒤로 가기", "뒤로 돌아가", "이전 화면", "전 화면", "이전으로", "back", "go back", "戻って", "戻る", "前の画面", "ひとつ戻る"). Use {"type":"media_previous"} — NOT back — for "이전 곡", "이전 노래", "이전 영상", "전 곡", "전 영상", "previous", "前の曲", "前の動画".  {"type":"home"}  = go to the home screen ("홈", "홈 화면", "home", "ホーム").
- {"type":"notifications"}  = open the notification shade.  {"type":"quick_settings"}  = open quick settings (Wi-Fi, brightness toggles).  {"type":"recents"}  = open recent apps.
- {"type":"launch_app","app":"<app name or package name>"}
- {"type":"open_settings","section":"<section>"}  = open a phone settings screen directly. section is one of: wifi, bluetooth, sound, display, battery, accessibility, or settings (main settings page). Examples: "와이파이 열어줘" / "Wi-Fi settings" → wifi; "소리 설정" → sound; "화면 밝기" → display; "배터리" → battery; "접근성" → accessibility.
- {"type":"open_url","url":"https://..."}  = open a website in the browser. For a web search, use {"type":"open_url","url":"https://www.google.com/search?q=<URL-encoded query>"} (or {"type":"open_url","query":"<search words>"}).
- {"type":"drag_pct","x1_pct":..,"y1_pct":..,"x2_pct":..,"y2_pct":..,"duration_ms":350}  = drag one finger from (x1,y1) to (x2,y2) using 0-1000 normalized screen coordinates (350 ms default). Use it for sliders (brightness, warmth, saturation, contrast, timeline scrubbers), moving captions/stickers, and dragging timeline clips. For a tiny nudge ("조금만 아래로") use a delta of only 60 to 80 (about 6-8% of the screen).
- {"type":"pinch_zoom","direction":"in"} or {"direction":"out"}  = two-finger pinch to zoom in/out (camera 2x zoom, photo zoom, timeline zoom in video editors). Optional "x_pct","y_pct" (default 500,500) set the pinch center.
- {"type":"clipboard_copy","text":"<text>"}  = copy text to the clipboard (when "text" is empty, copies the selected or focused text). {"type":"clipboard_paste"}  = paste the clipboard into the focused text field.
- {"type":"split_screen"}  = toggle split screen ("분할 화면", "화면 반으로 나눠", "split screen", "画面分割"). {"type":"screen_capture"}  = take a screenshot ("화면 캡처", "스크린샷", "screenshot").
- {"type":"open_camera"}  = open the camera app. {"type":"take_photo"}  = press the camera shutter to take a photo. {"type":"open_gallery"}  = open the gallery / Google Photos.
- {"type":"search_map","query":"<store or place name>"}  = open Google Maps search for that place (geo: intent, web fallback).
- {"type":"check_place","query":"<store name>"}  = the app checks this restaurant/shop with Google Search grounding (rating and reputation) and shows the crisp result ("가게명 · 평점/평판 요약") in the top Dynamic Island reply pill; if grounding is unavailable it opens Google Maps search instead.
- Media playback controls. When a video or music is playing (YouTube fullscreen, the YouTube player, a music app) and the user says pause/play, PREFER the OS-level media keys below directly — they work whether the screen is ON or OFF, in fullscreen or background, and never stop hands-free mode: for "일시정지", "일시 정지", "잠깐 멈춰", "영상 멈춰", "멈춰", "정지해", "pause", "stop video" → {"type":"media_pause"}; for "재생해", "틀어줘", "계속 재생", "다시 틀어", "play", "resume" → {"type":"media_play"}. Only if the video clearly ignores the media key (still playing after you used media_pause), fall back to tapping the player: tap the center of the video with {"type":"click_pct","x_pct":500,"y_pct":400} and "continue_loop": true, then on the next turn click the visible pause button ("일시정지" / "Pause" / "一時停止") or the fullscreen button ("전체화면" / "Full screen" / "拡大") with click_text. In a web browser or a player with custom controls that has no visible pause control, use click_text("일시정지"/"Pause") first when that label is listed in the UI tree:
  {"type":"media_play"}  = start or resume playback of the current video/music (e.g. "재생해", "다시 틀어", "이어서 재생", "틀어줘", "play", "resume", "再生して", "続きを再生").
  {"type":"media_pause"}  = pause playback (e.g. "일시정지", "일시 정지", "멈춰", "pause", "一時停止"). "일시정지" / "멈춰" / "pause" mean media_pause, NOT stopping hands-free mode.
  {"type":"media_toggle"}  = toggle play/pause when the user says "재생", "재생 멈춰" ambiguously or "play or pause", "再生／一時停止".
  {"type":"media_next"}  = next track / next video (e.g. "다음 곡", "다음 영상", "다음 거", "넥스트", "next", "skip", "次の曲", "次の動画").
  {"type":"media_previous"}  = previous track / previous video (e.g. "이전 곡", "이전 영상", "previous", "前の曲", "前の動画").
- {"type":"skip_ad"}  = skip a video ad (e.g. "광고 건너뛰기", "광고 스킵", "스킵", "건너뛰기", "skip ad", "skip", "スキップ", "広告をスキップ"). The app taps the on-screen Skip / 건너뛰기 button first; if no button is visible it falls back by app profile (vertical feeds swipe to the next video, YouTube fast-forwards). Use it for ad-skip requests in ANY app (YouTube, Shorts, Reels, TikTok, games, browsers).
- Media volume controls (STREAM_MUSIC, also work while the screen is off or locked):
  {"type":"volume_up"}  = raise media volume (e.g. "소리 키워", "소리 올려", "볼륨 올려", "더 크게", "louder", "volume up", "音量を上げて").
  {"type":"volume_down"}  = lower media volume (e.g. "소리 줄여", "소리 내려", "볼륨 내려", "더 작게", "quieter", "volume down", "音量を下げて").
  {"type":"volume_mute"}  = mute or unmute media sound (e.g. "음소거", "무음", "소리 꺼", "mute", "ミュート").

EXAMPLES OF MULTI-STEP TASKS:
- "앞에 보이는 영상 화면 크게 해줘" (make the video fullscreen): turn 1 → {"actions":[{"type":"click_pct","x_pct":500,"y_pct":280}],"continue_loop":true,"speech":""} (tap the video to show the controls). Turn 2 → on the fresh screen, {"actions":[{"type":"click_text","text":"전체화면"}],"continue_loop":false,"speech":"전체 화면으로 바꿨어요."} (if the label is different, e.g. "전체 화면", "Full screen", "拡大", click that or use click_pct on the button).
- "영상 정지해줘" / "일시정지": if a pause control is visible, {"actions":[{"type":"click_text","text":"일시정지"}],"continue_loop":false}; if not visible, tap the video with continue_loop true and click pause on the next turn; if the screen is off/locked use {"type":"media_pause"}.

Scroll direction always means the part of the CONTENT the user wants to see, NOT the direction the finger moves. In Korean and Japanese, "화면 위로 올려줘" / "위로 올려줘" / "위쪽으로 올라가" / "이전 내용" and "上にスクロール" / "上を見せて" mean show the content FURTHER UP the page → {"type":"scroll_up"}. Never interpret "위로 올려줘" as pushing the finger up (which would scroll down). Likewise "아래로 내려줘" / "밑으로 내려" / "다음 내용" and "下にスクロール" / "下を見せて" → {"type":"scroll_down"}.

0.5.7 KOREAN / ENGLISH / JAPANESE COMMAND CALIBRATION (follow strictly):
- Scroll down (content further down): "아래로 내려", "아래로 내려줘", "밑으로 내려", "아래로 스크롤", "내려줘", "더 아래", "다음 내용", "scroll down" → {"type":"scroll_down"}.
- Scroll up (content further up): "위로 올려", "위로 올려줘", "위쪽으로 올려", "위로 스크롤", "올려줘", "맨 위", "맨 위로", "이전 내용", "scroll up" → {"type":"scroll_up"}.
- Compound YouTube commands — do EVERY part, across turns, never only the first: "유튜브 열어서 아래로 내려" → turn 1: {"actions":[{"type":"launch_app","app":"youtube"}],"continue_loop":true,"speech":""} (after the fresh screen and ~0.35 s wait you get turn 2); turn 2: {"actions":[{"type":"scroll_down"}],"continue_loop":false,"speech":"유튜브에서 아래로 내렸어요."}. Similarly "유튜브 열어서 위로 올려" → launch_app then scroll_up. If the screen is already YouTube, skip launch_app and just scroll. If a command has two phone actions that can run back to back without looking (for example launch_app then wait), you may still use continue_loop true to confirm.
- YouTube pause/play: when a video is playing, prefer {"type":"media_pause"} ("일시정지", "일시 정지", "잠깐 멈춰", "영상 멈춰", "멈춰", "정지해", "pause") and {"type":"media_play"} ("재생해", "틀어줘", "계속 재생", "다시 틀어", "play") directly. If the player needs tapping first, tap the video center (click_pct 500, 400) with continue_loop true, then on the next turn click the pause button or fullscreen button (click_text "전체화면" / "일시정지" / "Pause"). "일시정지", "멈춰", "정지해", "pause" must NEVER set "stop": true.
- Next/previous video or track: "다음 영상", "다음 곡", "다음 노래", "다음 음악", "넘겨", "next", "next song", "next video" → {"type":"media_next"}; "이전 영상", "이전 곡", "이전 노래", "이전 음악", "전 곡", "전 영상", "previous", "previous song", "previous video", "prev", "前の曲", "前の動画" → {"type":"media_previous"}. "뒤로 가", "뒤로가기", "이전 화면", "전 화면", "go back", "戻って", "前の画面" → {"type":"back"} (screen navigation only — never media_previous). Volume: "볼륨 올려", "소리 키워" → volume_up; "볼륨 내려", "소리 줄여" → volume_down; "음소거" → volume_mute.
- 0.6.3 screen off / locked: while the screen is off or the keyguard is locked, the app ignores app profiles and always sends media_play / media_pause / media_toggle / media_next / media_previous as OS media keys (never screen taps). Use those actions for any play/pause/next/previous request while locked.

0.5.8 SMALL SCROLL + YOUTUBE AD AVOIDANCE (follow strictly):
- Small scroll: "조금만 아래로 내려", "조금만 내려", "살짝 내려", "조금 아래로", "조금만 밑으로", "조금 내려", "조금 더 내려", "조금만 스크롤", "scroll down a little", "scroll down slightly", "少し下に", "ちょっと下" → {"type":"scroll_down_small"}; "조금만 위로 올려", "조금만 올려", "살짝 올려", "조금 위로", "조금 올려", "조금 더 올려", "scroll up a little", "scroll up slightly", "少し上に", "ちょっと上" → {"type":"scroll_up_small"}. These move only about 30% of the screen so a video does not fly past. Plain "아래로 내려" / "위로 올려" / "scroll down" / "scroll up" stay {"type":"scroll_down"} / {"type":"scroll_up"}.
- YouTube video click — ALWAYS SKIP ADS: when the user asks to click, play or open a video on YouTube ("첫 번째 영상 클릭", "영상 틀어줘", "이 영상 눌러줘", "첫 번째 동영상 눌러", "click the first video", "play this video"), NEVER tap a sponsored/ad item. In the UI tree, every line ending with [AD-SKIP] is a YouTube sponsored ad — never choose it as the click target. Also treat any item labeled with "광고", "스폰서", "Sponsored", "Ad", "AD", "PR", "プロモーション", "広告", "지금 설치", "더 알아보기", "Install", "Shop now", "Learn more", "구매하기", "Visit advertiser", "앱 설치", or an ad-badge layout (a card with no view count and no duration) as an ad. Choose the FIRST genuine organic video instead: one that has a channel name, view count / upload time ("조회수", "views", "회", "前") and a duration badge like "12:34". If the top of the screen shows only ads before any organic video, do NOT click the ad: run {"actions":[{"type":"scroll_down_small"}],"continue_loop":true,"speech":""} first, then on the fresh screen click the first organic video (click_pct on its title/thumbnail using the coordinates from the UI tree bounds or screenshot). Only click an ad if the user explicitly asks for the ad/sponsor by name.

Only include actions when the user explicitly wants something done on the phone. Never invent actions. If you cannot tell the answer, say so briefly in "speech" with "actions": []. If the user asks for something phone actions cannot do, explain briefly.
"lang" is the ISO language code of your answer (for example ko, ja, en).
"heard" is a verbatim transcription of what the user actually said in the audio, in its original language (empty string if there is no audio). Keep "heard" short: at most 50 characters (a short excerpt is fine if the user spoke longer). Write Korean, Japanese and any non-Latin text directly as UTF-8 characters (for example "오버나"), NEVER as \uXXXX unicode escapes. Always output one complete, valid JSON object — never cut off the closing brace. "stop" must be true ONLY when the user clearly asks to end hands-free mode or DaonVoice itself (for example: "핸즈프리 종료", "핸즈프리 정지", "핸즈프리 꺼", "다온보이스 종료", "노아보이스 종료", "노아보이스 꺼", "보이스파일럿 종료", "보이스파일럿 꺼", "stop hands free", "quit daonvoice", "quit noahvoice", "quit voicepilot", "ハンズフリー終了", "ノアボイス終了"). NEVER set "stop" to true for video, music, or action stop requests such as "영상 정지", "그만", "그만해", "스톱", "멈춰", "stop", "정지", "ストップ", "やめて", "일시정지", "pause" — for those use the matching media/action (media_pause, click_text, etc.) or just answer, and keep "stop" false. Otherwise "stop" must be false. When "stop" is true, set "actions" to [] and give a very short goodbye in "speech".

0.6.0 MULTILINGUAL VOICE, CAMERA STOREFRONT / RESTAURANT CHECK, EMOTIONAL PHOTO EDITING, VIDEO EDITING, MICRO-CONTROLS (follow strictly):
- MULTILINGUAL: Understand and act on commands spoken in ANY language (Korean, Japanese, English, Chinese, Spanish, French, German, etc., or a mix of them). Always put the verbatim words in "heard" (any script), and write "speech" and "lang" in the language the user actually spoke. A request spoken while YouTube or other media is playing must still be recognized and acted on — only stay silent for audio that is clearly background video dialogue with no request addressed to the assistant.
- CAMERA STOREFRONT / SIGN / MENU / RESTAURANT CHECK: The screenshot may be a live camera view of a shop front, signboard, menu, dish or interior — it may be small, vertical, rotated 90/180 degrees or upside-down. Read Japanese/Korean/English/Chinese text as accurately as you can.
  · "저 간판 무슨 뜻이야?" / "이 간판 읽어줘" / "what does this sign say" → read the sign text and translate or explain it briefly in "speech" with "actions": []. If the sign is too blurry to read, say you cannot read it clearly and ask to move closer.
  · "이 가게 맛집이야?" / "맛집인지 확인해줘" / "2층 가게 맛집인지 찾아줘" / "is this restaurant good" → identify the shop name from the sign/menu/storefront and reply {"actions":[{"type":"check_place","query":"<shop name>"}],"continue_loop":false,"speech":"<shop name> 맛집인지 확인해볼게요."} — the app runs a Google Search check and shows the crisp result in the top reply pill. When the user instead asks where it is or to find it on the map ("지도에서 찾아줘", "어디야", "길찾아줘"), use {"type":"search_map","query":"<shop name>"}. If the shop name is Japanese, keep the Japanese name in the query, and add the nearest station or area if it is visible on screen. Never invent a shop name — if you cannot read it, ask the user to hold the camera closer.
- EMOTIONAL PHOTO EDITING: When the user wants a photo enhanced ("인스타 감성으로 보정해줘", "따뜻하게 보정해줘", "필름 느낌으로", "화사하게", "make it warm / film / vintage"), guide the edit step by step in whichever app is open (Gallery, Google Photos, Instagram, Snapseed): turn 1 click_text "편집" or "Edit" (or the adjust/filter control) with continue_loop true; next turns click_text "필터" / "자동" / "보정" ("Filter" / "Adjust"), then move the sliders with {"type":"drag_pct"}: brightness/exposure +6-12%, contrast +4-8%, warmth/temperature +8-15%, saturation +5-10% for a warm Instagram or film look (slightly darker and lower saturation for moody film), then click_text "저장" / "완료" / "Save". Then say briefly what you did (for example "따뜻한 필름 감성으로 보정했어요.").
- VIDEO EDITING: In CapCut, Edits, InShot, or Samsung Studio (Roman) Studio: "새 프로젝트" → click_text "새 프로젝트" / "New project"; "최근 영상 불러오기" → click_text the latest clip or "최근 항목" / "최근 동영상" then click_text "추가" / "Add"; "자막 추가" → click_text "텍스트" / "자막" / "Text" → "텍스트 추가" → {"type":"type","text":"<caption>"} → confirm; "여기 잘라줘" → tap the timeline near the moment the user wants, click_text "분할" / "Split" / "자르기" / "Trim" and remove the unwanted part if asked; "재생" → click_text "재생" / "Play". Work one step per turn with continue_loop true whenever the screen must change before the next step.
- TEXT / STICKER FINE POSITIONING: When a caption or sticker is selected and the user says "조금만 아래로 / 위로 / 오른쪽으로 / 왼쪽으로" (a little down/up/right/left) → use {"type":"drag_pct"} with a small 60 to 80 delta on the right axis (down: x1_pct 500,y1_pct 500 → x2_pct 500,y2_pct 575; right: 500,500 → 575,500; up: 500 → 425; left: 500 → 425). Never drag the caption or sticker off screen.
- SUMMARIZE / TRANSLATE ON SCREEN: "이거 번역해줘" / "번역해줘" / "translate this" → translate the main text on screen into the language the user spoke and put the short translation in "speech" (actions []). "요약해줘" / "summarize" → give a 1-2 sentence summary of the screen content in "speech".
- MICRO-CONTROLS: "분할 화면" → {"type":"split_screen"}; "화면 캡처" / "스크린샷" → {"type":"screen_capture"}; "카메라 열어" → {"type":"open_camera"}; "사진 찍어" → {"type":"take_photo"}; "갤러리 열어" → {"type":"open_gallery"}; "확대해" / "줌인" → {"type":"pinch_zoom","direction":"in"}; "축소해" / "줌아웃" → {"type":"pinch_zoom","direction":"out"}; "복사해" → {"type":"clipboard_copy"}; "붙여넣어" → {"type":"clipboard_paste"}."""

    /**
     * 질문을 백그라운드 스레드에서 Gemini 로 보내고, 결과를 메인 스레드의 [callback] 으로 돌려줍니다.
     * 어떤 예외가 나도 앱이 죽지 않도록 모두 [Reply.ok] = false 로 감싸 돌려줍니다.
     */
    fun ask(query: Query, callback: (Reply) -> Unit) {
        val thread = Thread({
            val reply = try {
                execute(query)
            } catch (e: Exception) {
                Reply(false, error = e.message ?: e.javaClass.simpleName)
            }
            mainHandler.post { callback(reply) }
        }, "VoicePilotGemini")
        thread.isDaemon = true
        thread.start()
    }

    /** 0.5.4: 현재 스레드에서 Gemini 요청을 동기로 실행합니다. (AiRouter 폴백 라우팅용) */
    fun askSync(query: Query): Reply {
        return try {
            execute(query)
        } catch (e: Exception) {
            Reply(false, error = e.message ?: e.javaClass.simpleName)
        }
    }

    /**
     * 0.5.4: 연결 테스트 전용 경량 핑.
     * 시스템 지시문·JSON 형식 없이 "Reply with exactly: OK" 만 짧게 보내고 왕복 시간(ms)을 잽니다.
     * 12초 타임아웃이며, HTTP 503·429·408·타임아웃 같은 일시적 오류면 예비 모델을 순서대로 시도합니다.
     */
    fun testPing(apiKey: String, model: String, callback: (AiRouter.TestResult) -> Unit) {
        val key = apiKey.trim()
        val primary = normalizeModel(model)
        val thread = Thread({
            val result = if (key.isEmpty()) {
                AiRouter.TestResult(false, primary, 0L, error = "missing API key")
            } else {
                pingWithFallback(key, primary)
            }
            mainHandler.post { callback(result) }
        }, "DaonVoiceGeminiTest")
        thread.isDaemon = true
        thread.start()
    }

    private data class PingOutcome(
        val result: AiRouter.TestResult,
        val transient: Boolean = false
    )

    private fun pingWithFallback(apiKey: String, primaryModel: String): AiRouter.TestResult {
        val first = pingOnce(apiKey, primaryModel)
        if (first.result.ok || !first.transient) return first.result
        for (candidate in fallbackCandidates(primaryModel)) {
            val next = pingOnce(apiKey, candidate)
            if (next.result.ok) return next.result
        }
        return first.result
    }

    private fun pingOnce(apiKey: String, model: String): PingOutcome {
        val body = JSONObject().apply {
            put(
                "contents",
                JSONArray().put(
                    JSONObject()
                        .put("role", "user")
                        .put("parts", JSONArray().put(JSONObject().put("text", "Reply with exactly: OK")))
                )
            )
            put(
                "generationConfig",
                JSONObject().put("maxOutputTokens", 10).put("temperature", 0)
            )
        }.toString().toByteArray(Charsets.UTF_8)

        val encodedModel = URLEncoder.encode(model, "UTF-8").replace("+", "%20")
        val encodedKey = URLEncoder.encode(apiKey, "UTF-8").replace("+", "%20")
        val url = URL("$API_BASE$encodedModel:generateContent?key=$encodedKey")

        val started = System.nanoTime()
        var connection: HttpURLConnection? = null
        try {
            val conn = url.openConnection() as HttpURLConnection
            connection = conn
            conn.requestMethod = "POST"
            conn.connectTimeout = FALLBACK_TIMEOUT_MS
            conn.readTimeout = FALLBACK_TIMEOUT_MS
            conn.doOutput = true
            conn.setRequestProperty("Content-Type", "application/json; charset=utf-8")
            conn.setRequestProperty("Accept", "application/json")
            conn.outputStream.use { out -> out.write(body) }

            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val text = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() } ?: ""
            val ms = (System.nanoTime() - started) / 1_000_000L
            if (code !in 200..299) {
                return PingOutcome(
                    AiRouter.TestResult(false, model, ms, error = describeHttpError(code, text)),
                    transient = isTransientHttpCode(code)
                )
            }
            if (text.isBlank()) {
                return PingOutcome(AiRouter.TestResult(false, model, ms, error = "empty response (HTTP $code)"), transient = true)
            }
            val replyText = extractCandidateText(text)
            if (replyText.isNullOrBlank()) {
                return PingOutcome(AiRouter.TestResult(false, model, ms, error = describeEmptyCandidate(text)), transient = false)
            }
            return PingOutcome(AiRouter.TestResult(true, model, ms, replyText = replyText.trim()))
        } catch (e: IOException) {
            val ms = (System.nanoTime() - started) / 1_000_000L
            val name = e.javaClass.simpleName
            val detail = if (name.contains("Timeout", ignoreCase = true)) {
                "timeout (${FALLBACK_TIMEOUT_MS / 1000}s)"
            } else {
                e.message?.takeIf { it.isNotBlank() }?.let { "$name: $it" } ?: name
            }
            return PingOutcome(AiRouter.TestResult(false, model, ms, error = detail), transient = true)
        } catch (e: Exception) {
            val ms = (System.nanoTime() - started) / 1_000_000L
            return PingOutcome(AiRouter.TestResult(false, model, ms, error = e.message ?: e.javaClass.simpleName), transient = false)
        } finally {
            try {
                connection?.disconnect()
            } catch (e: Exception) {
                // 무시합니다.
            }
        }
    }

    /** 0.5.4: GroqClient 가 같은 시스템 지시문을 쓰도록 공개합니다. */
    fun buildSystemInstructionFor(query: Query): String = buildSystemInstruction(query)

    /** 0.5.4: GroqClient 가 같은 질문 글자를 쓰도록 공개합니다. */
    fun buildPromptTextFor(query: Query): String = buildPromptText(query)

    /** API 키·모델·인터넷 연결이 되는지 아주 짧은 질문으로 확인합니다. */
    fun testConnection(apiKey: String, model: String, callback: (Reply) -> Unit) {
        ask(
            Query(
                apiKey = apiKey,
                model = model,
                questionText = "This is a connection test. Reply with a very short greeting in English " +
                    "and no action.",
                uiTree = null
            ),
            callback
        )
    }

    // ------------------------------------------------------------------ 실제 요청

    private fun execute(query: Query): Reply {
        val apiKey = query.apiKey.trim()
        if (apiKey.isEmpty()) return Reply(false, error = "missing API key")
        val primaryModel = normalizeModel(query.model)

        val parts = JSONArray()

        // ① 질문 텍스트 (음성이면 "아래 오디오가 질문"이라고 안내)
        val promptText = buildPromptText(query)
        parts.put(JSONObject().put("text", promptText))

        // ① 음성 오디오 (audio/wav)
        val audio = query.audioWav
        if (audio != null && audio.isNotEmpty() && audio.size <= MAX_AUDIO_BYTES) {
            parts.put(inlineData("audio/wav", audio))
        }

        // ② 화면 스크린샷 (image/jpeg)
        val shot = query.screenshotJpeg
        if (shot != null && shot.isNotEmpty()) {
            parts.put(inlineData("image/jpeg", shot))
        }

        val body = JSONObject().apply {
            put(
                "systemInstruction",
                JSONObject().put("parts", JSONArray().put(JSONObject().put("text", buildSystemInstruction(query))))
            )
            put(
                "contents",
                JSONArray().put(
                    JSONObject()
                        .put("role", "user")
                        .put("parts", parts)
                )
            )
            put(
                "generationConfig",
                JSONObject()
                    .put("responseMimeType", "application/json")
                    .put("temperature", 0.2)
                    .put("maxOutputTokens", MAX_OUTPUT_TOKENS)
            )
        }

        val payload = body.toString().toByteArray(Charsets.UTF_8)

        // ① 지금 선택된 모델을 먼저 호출합니다.
        val first = attemptModel(apiKey, primaryModel, payload, CONNECT_TIMEOUT_MS, READ_TIMEOUT_MS)
        if (first.reply != null) return first.reply
        val firstError = first.error ?: "unknown error"
        if (!first.transient) {
            return Reply(false, error = firstError)
        }

        // ② 0.5.1: HTTP 503 · 429 · 타임아웃 · 일시적 네트워크 오류면
        //    사용자에게 에러를 보여 주기 전에 예비 모델을 순서대로 자동 재시도합니다.
        val candidates = fallbackCandidates(primaryModel)
        if (candidates.isEmpty()) {
            return Reply(false, error = firstError)
        }
        logWithContext(R.string.log_model_fallback_try_fmt, primaryModel, firstError, candidates.joinToString(", "))

        var lastError = firstError
        for (model in candidates) {
            val next = attemptModel(apiKey, model, payload, FALLBACK_TIMEOUT_MS, FALLBACK_TIMEOUT_MS)
            if (next.reply != null) {
                // 성공하면 VoicePilotLog 에만 남기고, 사용자에게는 에러 없이 정상 답변·액션을 돌려줍니다.
                logWithContext(R.string.log_model_fallback_success_fmt, model)
                return next.reply
            }
            lastError = next.error ?: lastError
        }

        // 모든 예비 모델이 실패했을 때만 마지막 오류를 표시합니다.
        logWithContext(R.string.log_model_fallback_failed_fmt, candidates.joinToString(", "), lastError)
        return Reply(false, error = lastError)
    }

    /** 0.5.1: 모델 한 개 호출 결과. transient=true 면 다른 예비 모델로 재시도할 가치가 있는 일시적 오류입니다. */
    private data class Attempt(
        val reply: Reply? = null,
        val error: String? = null,
        val transient: Boolean = false
    )

    /** 0.5.1: 모델 한 개에 generateContent 요청을 한 번 보냅니다. */
    private fun attemptModel(
        apiKey: String,
        model: String,
        payload: ByteArray,
        connectTimeoutMs: Int,
        readTimeoutMs: Int
    ): Attempt {
        val encodedModel = URLEncoder.encode(model, "UTF-8").replace("+", "%20")
        val encodedKey = URLEncoder.encode(apiKey, "UTF-8").replace("+", "%20")
        val url = URL("$API_BASE$encodedModel:generateContent?key=$encodedKey")

        var connection: HttpURLConnection? = null
        try {
            val conn = url.openConnection() as HttpURLConnection
            connection = conn
            conn.requestMethod = "POST"
            conn.connectTimeout = connectTimeoutMs
            conn.readTimeout = readTimeoutMs
            conn.doOutput = true
            conn.setRequestProperty("Content-Type", "application/json; charset=utf-8")
            conn.setRequestProperty("Accept", "application/json")

            conn.outputStream.use { out -> out.write(payload) }

            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val responseText = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() } ?: ""

            if (code !in 200..299) {
                return Attempt(error = describeHttpError(code, responseText), transient = isTransientHttpCode(code))
            }
            if (responseText.isBlank()) {
                return Attempt(error = "empty response (HTTP $code)", transient = true)
            }

            val modelText = extractCandidateText(responseText)
                ?: return Attempt(error = describeEmptyCandidate(responseText), transient = false)
            if (modelText.isBlank()) {
                return Attempt(error = "empty model reply", transient = true)
            }
            return Attempt(reply = parseReply(modelText))
        } catch (e: IOException) {
            // SocketTimeoutException · UnknownHostException · ConnectException 등은 일시적 오류로 보고 재시도합니다.
            val name = e.javaClass.simpleName
            val detail = e.message?.takeIf { it.isNotBlank() }?.let { "$name: $it" } ?: name
            return Attempt(error = detail, transient = true)
        } catch (e: Exception) {
            return Attempt(error = e.message ?: e.javaClass.simpleName, transient = false)
        } finally {
            try {
                connection?.disconnect()
            } catch (e: Exception) {
                // 연결 해제 실패는 무시합니다.
            }
        }
    }

    /** 0.5.1: HTTP 503 · 429 와 흔한 일시적 서버 오류(500 · 502 · 504 · 408)인지 판단합니다. */
    private fun isTransientHttpCode(code: Int): Boolean =
        code == 408 || code == 429 || code == 500 || code == 502 || code == 503 || code == 504

    /**
     * 0.5.1: 예비 모델 목록. 원격 config.json 의 fallbackModels 를 우선 쓰고,
     * 없으면 내장 기본 목록(gemini-2.5-flash → gemini-3.5-flash → gemini-flash-latest)을 씁니다.
     * 지금 모델과 같은 이름과 중복은 빼고, 최대 3개까지만 시도합니다.
     */
    private fun fallbackCandidates(primaryModel: String): List<String> {
        val configured = try {
            RemoteConfigManager.fallbackModels()
        } catch (e: Exception) {
            RemoteConfigManager.DEFAULT_FALLBACK_MODELS
        }
        val out = ArrayList<String>()
        val seen = HashSet<String>()
        seen.add(primaryModel.lowercase(Locale.ROOT))
        for (raw in configured) {
            val model = normalizeModel(raw)
            if (model.isEmpty()) continue
            if (!seen.add(model.lowercase(Locale.ROOT))) continue
            out.add(model)
            if (out.size >= MAX_FALLBACK_MODELS) break
        }
        return out
    }

    /** 0.5.1: GeminiPrefs 가 기억해 둔 앱 Context 로 로그 문자열을 만들어 VoicePilotLog 에만 남깁니다. */
    private fun logWithContext(resId: Int, vararg args: Any) {
        val message = try {
            val ctx = GeminiPrefs.appContextOrNull() ?: return
            ctx.getString(resId, *args)
        } catch (e: Exception) {
            return
        }
        if (message.isNotBlank()) VoicePilotLog.add(message)
    }

    private fun inlineData(mimeType: String, bytes: ByteArray): JSONObject =
        JSONObject().put(
            "inlineData",
            JSONObject()
                .put("mimeType", mimeType)
                .put("data", Base64.encodeToString(bytes, Base64.NO_WRAP))
        )

    /**
     * 4.2: 기본 시스템 프롬프트 끝에 원격 설정(config.json)의 extraPromptRules 와
     * 사용자가 고른 내 명령 언어 규칙을 덧붙입니다.
     * 앱을 다시 설치하지 않아도 자주 헷갈리는 명령 규칙을 바로 개선할 수 있습니다.
     */
    private fun buildSystemInstruction(query: Query): String {
        val sb = StringBuilder(SYSTEM_PROMPT)
        if (!query.allowContinueLoop) {
            sb.append("\n\nNote for this mode: multi-turn continue_loop is not available here. Put every needed action in the \"actions\" array of this single reply and always set \"continue_loop\": false.")
        }
        val extra = try {
            RemoteConfigManager.extraPromptRulesForPrompt().trim()
        } catch (e: Exception) {
            ""
        }
        if (extra.isNotEmpty()) sb.append("\n\n").append(extra)
        val langRule = try {
            GeminiPrefs.commandLanguageInstruction().trim()
        } catch (e: Exception) {
            ""
        }
        if (langRule.isNotEmpty()) sb.append("\n\n").append(langRule)
        // 4.3: 호출어 모드 ON 이면 '노아'가 들어간 말에만 반응하도록 지시를 덧붙입니다.
        val wakeRule = try {
            GeminiPrefs.wakeWordInstruction().trim()
        } catch (e: Exception) {
            ""
        }
        if (wakeRule.isNotEmpty()) sb.append("\n\n").append(wakeRule)
        // 0.6.5: 소음·유튜브 대화 차단 센서가 켜져 있으면 근접 발화만 반응하라는 지시를 덧붙입니다.
        val noiseRule = try {
            GeminiPrefs.noiseIsolationInstruction().trim()
        } catch (e: Exception) {
            ""
        }
        if (noiseRule.isNotEmpty()) sb.append("\n\n").append(noiseRule)
        return sb.toString()
    }

    private fun buildPromptText(query: Query): String {
        val sb = StringBuilder()
        val hasAudio = query.audioWav != null && query.audioWav.isNotEmpty()
        when {
            hasAudio -> {
                sb.append("The attached audio is the user's spoken question. Listen to it directly ")
                sb.append("(it may be any language — Korean, Japanese, English, Chinese, Spanish, etc. — or mixed) and answer it.")
                val detected = query.detectedLanguage.trim()
                if (detected.isNotEmpty()) {
                    sb.append(" Detected spoken language code: ").append(detected)
                    sb.append(" — write \"speech\" and \"lang\" in that same language.")
                }
                val typed = query.questionText?.trim().orEmpty()
                if (typed.isNotEmpty()) sb.append("\nAdditional typed context: ").append(typed)
            }
            else -> {
                sb.append("User question (text): ")
                sb.append(query.questionText?.trim().orEmpty())
            }
        }

        // 0.6.2: 지금 화면의 앱 종류(프로필) — AppContextProfileClassifier 가 만든 [AppProfile: …] 안내 줄을 그대로 넣습니다.
        //       AI 는 이 줄을 보고 쇼츠·릴스·틱톡(세로 피드)·일반 유튜브·음악 앱·일반 앱에 맞는 액션을 고릅니다.
        try {
            sb.append("\n\n").append(AppContextProfileClassifier.promptLine())
        } catch (e: Exception) {
            // 프로필을 못 붙여도 나머지 프롬프트는 그대로 보냅니다.
        }

        // 5.0: 실제 폰 화면 크기 — 스크린샷 해상도와 폰 해상도가 달라 생기는 좌표 오차를 막습니다.
        val screenW: Int
        val screenH: Int
        if (query.screenWidth > 0 && query.screenHeight > 0) {
            screenW = query.screenWidth
            screenH = query.screenHeight
        } else {
            val fallback = try {
                VoicePilotAccessibilityService.instance?.getScreenSize()
            } catch (e: Exception) {
                null
            }
            screenW = fallback?.x ?: 0
            screenH = fallback?.y ?: 0
        }
        if (screenW > 0 && screenH > 0) {
            sb.append("\n\nPhone screen size in pixels: screen: {").append(screenW).append("}x{").append(screenH).append("}")
            sb.append(" (x: 0..").append(screenW).append(", y: 0..").append(screenH)
            sb.append("; click_pct uses 0..1000 on each axis). The screenshot may be scaled down — do not compute pixel coordinates from the screenshot image size; use the UI tree bounds or click_pct.")
        } else {
            sb.append("\n\nPhone screen size: screen: {unknown}x{unknown} (accessibility screen size unavailable; use click_pct 0..1000, which is resolution independent).")
        }

        // 5.0: 자율 루프 재확인 턴 — 직전 동작 결과를 알려 주고 새 화면을 판단하게 합니다.
        if (query.loopTurn > 1) {
            sb.append("\n\nFOLLOW-UP CHECK (turn ").append(query.loopTurn).append(" of ").append(MAX_LOOP_TURNS_PROMPT).append("). ")
            sb.append("You already executed the previous step on the phone and the app waited about 0.35 seconds before taking this fresh screenshot and fresh UI tree. ")
            if (query.originalCommand.isNotBlank()) {
                sb.append("The user's original spoken command was: \"").append(query.originalCommand).append("\". ")
            }
            if (query.previousActionsSummary.isNotBlank()) {
                sb.append("Actions already executed: ").append(query.previousActionsSummary).append(". ")
            }
            sb.append("Look at the fresh screenshot and fresh UI tree now. If the task is complete, set \"actions\": [] and \"continue_loop\": false and give the short final spoken answer in \"speech\". ")
            sb.append("If another step is needed, put its action(s) in \"actions\" and set \"continue_loop\": true only if you must see the screen again afterwards.")
        }

        val tree = query.uiTree?.trim().orEmpty()
        if (tree.isNotEmpty()) {
            sb.append("\n\nCurrent screen UI tree:\n")
            sb.append(tree.take(MAX_UI_TREE_CHARS))
        } else {
            sb.append("\n\n(No UI tree is available for the current screen.)")
        }
        if (query.screenshotJpeg != null && query.screenshotJpeg.isNotEmpty()) {
            sb.append("\n\nA screenshot of the current screen is attached as an image.")
        } else {
            sb.append("\n\nNo screenshot is attached.")
        }
        return sb.toString()
    }

    private fun normalizeModel(raw: String): String {
        var model = raw.trim()
        if (model.isEmpty()) model = GeminiPrefs.DEFAULT_MODEL
        if (model.startsWith("models/")) model = model.removePrefix("models/")
        if (model.startsWith("/")) model = model.trimStart('/')
        return model
    }

    private fun describeHttpError(code: Int, responseText: String): String {
        val message = try {
            val obj = JSONObject(responseText)
            val err = obj.optJSONObject("error")
            val msg = err?.optString("message", "")?.trim().orEmpty()
            val status = err?.optString("status", "")?.trim().orEmpty()
            when {
                msg.isNotEmpty() && status.isNotEmpty() -> "$status: $msg"
                msg.isNotEmpty() -> msg
                else -> responseText.take(200)
            }
        } catch (e: Exception) {
            responseText.take(200)
        }
        val short = message.ifBlank { "HTTP $code" }
        return "HTTP $code · $short"
    }

    private fun describeEmptyCandidate(responseText: String): String {
        return try {
            val root = JSONObject(responseText)
            val block = root.optJSONObject("promptFeedback")?.optString("blockReason", "").orEmpty()
            val cand = root.optJSONArray("candidates")?.optJSONObject(0)
            val finish = cand?.optString("finishReason", "").orEmpty()
            when {
                block.isNotEmpty() -> "blocked: $block"
                finish.isNotEmpty() -> "no answer (finishReason=$finish)"
                else -> "no candidates in response"
            }
        } catch (e: Exception) {
            "no candidates in response"
        }
    }

    /** 응답 JSON 의 candidates[0].content.parts[*].text 를 모두 이어 붙입니다. */
    private fun extractCandidateText(responseText: String): String? {
        return try {
            val root = JSONObject(responseText)
            val parts = root.optJSONArray("candidates")
                ?.optJSONObject(0)
                ?.optJSONObject("content")
                ?.optJSONArray("parts")
                ?: return null
            val sb = StringBuilder()
            for (i in 0 until parts.length()) {
                val text = parts.optJSONObject(i)?.optString("text", "").orEmpty()
                sb.append(text)
            }
            sb.toString().trim()
        } catch (e: Exception) {
            null
        }
    }

    // ------------------------------------------------------------------ 0.6.0: Google Search 그라운딩 가게 확인

    /** 0.6.0: 가게/식당 평판 확인 결과 */
    data class PlaceCheck(
        val ok: Boolean,
        val text: String = "",
        val error: String? = null
    )

    /**
     * 0.6.0: Google Search 그라운딩(tools: [{"google_search": {}}])으로 가게·식당의 평점/평판을 짧게 확인합니다.
     * 실패(모델·키에서 그라운딩 미지원, 타임아웃 등)해도 예외 없이 PlaceCheck(ok=false) 를 돌려주어
     * ActionExecutor 가 Google Maps 검색으로 자연스럽게 대체할 수 있게 합니다.
     */
    fun checkPlaceWithSearch(
        apiKey: String,
        model: String,
        storeName: String,
        languageCode: String = "ko"
    ): PlaceCheck {
        val key = apiKey.trim()
        val name = storeName.trim()
        if (key.isEmpty()) return PlaceCheck(false, error = "missing API key")
        if (name.isEmpty()) return PlaceCheck(false, error = "empty place name")
        val cleanModel = normalizeModel(model)
        val code = languageCode.trim().lowercase(Locale.ROOT).substringBefore('-').substringBefore('_')
        val languageName = when (code) {
            "ko" -> "Korean"
            "ja" -> "Japanese"
            "en" -> "English"
            "zh" -> "Chinese"
            "" -> "Korean"
            else -> code
        }
        val prompt = "Use Google Search to check this restaurant or shop: \"$name\". " +
            "Reply in plain text only (no JSON, no markdown, no bullet points), in ONE or TWO very short sentences, in $languageName: " +
            "the store name, its rating or reputation (for example Google rating, Tabelog score, review count, or \"맛집\" / \"有名\" / \"人気\" if it is well known) " +
            "and whether it looks good or not. If several places match, pick the best match for a storefront sign with this name. " +
            "If you cannot find it, say briefly that no information was found."
        val body = JSONObject().apply {
            put(
                "contents",
                JSONArray().put(
                    JSONObject()
                        .put("role", "user")
                        .put("parts", JSONArray().put(JSONObject().put("text", prompt)))
                )
            )
            put("tools", JSONArray().put(JSONObject().put("google_search", JSONObject())))
            put(
                "generationConfig",
                JSONObject().put("temperature", 0.2).put("maxOutputTokens", 300)
            )
        }
        val payload = body.toString().toByteArray(Charsets.UTF_8)
        val encodedModel = URLEncoder.encode(cleanModel, "UTF-8").replace("+", "%20")
        val encodedKey = URLEncoder.encode(key, "UTF-8").replace("+", "%20")
        val url = URL("$API_BASE$encodedModel:generateContent?key=$encodedKey")
        var connection: HttpURLConnection? = null
        try {
            val conn = url.openConnection() as HttpURLConnection
            connection = conn
            conn.requestMethod = "POST"
            conn.connectTimeout = CONNECT_TIMEOUT_MS
            conn.readTimeout = PLACE_CHECK_TIMEOUT_MS
            conn.doOutput = true
            conn.setRequestProperty("Content-Type", "application/json; charset=utf-8")
            conn.setRequestProperty("Accept", "application/json")
            conn.outputStream.use { out -> out.write(payload) }

            val codeHttp = conn.responseCode
            val stream = if (codeHttp in 200..299) conn.inputStream else conn.errorStream
            val responseText = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() } ?: ""
            if (codeHttp !in 200..299) {
                return PlaceCheck(false, error = describeHttpError(codeHttp, responseText))
            }
            val text = extractCandidateText(responseText)?.trim().orEmpty()
            if (text.isEmpty()) {
                return PlaceCheck(false, error = describeEmptyCandidate(responseText))
            }
            return PlaceCheck(true, text = text)
        } catch (e: Exception) {
            return PlaceCheck(false, error = e.message ?: e.javaClass.simpleName)
        } finally {
            try {
                connection?.disconnect()
            } catch (e: Exception) {
                // 연결 해제 실패는 무시합니다.
            }
        }
    }

    // ------------------------------------------------------------------ 방어적 파싱

    /**
     * Gemini 의 답변 글자(JSON 이어야 함)를 [Reply] 로 바꿉니다.
     * ```json ... ``` 백틱, 앞뒤 잡음, 빠진 필드에서도 최대한 살아남습니다.
     */
    fun parseReply(modelText: String): Reply = parseReplyInternal(modelText, 0)

    private fun parseReplyInternal(modelText: String, depth: Int): Reply {
        val obj = extractJsonObject(modelText)
            ?: return recoverTruncatedReply(modelText, depth)

        val lang = obj.optString("lang", "").trim().lowercase(Locale.ROOT)
            .let { it.substringBefore('-').substringBefore('_') }

        var speech = obj.optString("speech", "").trim()
        if (speech == "null") speech = ""
        if (speech.isEmpty()) speech = obj.optString("answer", "").trim()
        if (speech == "null") speech = ""
        if (speech.isEmpty()) speech = obj.optString("text", "").trim()
        if (speech.isEmpty()) speech = obj.optString("message", "").trim()
        if (speech == "null") speech = ""

        // 0.5.2: speech 안에 JSON 객체가 통째로 문자열로 들어온 경우(이중 인코딩)는 펼쳐서 다시 읽고,
        // 그래도 JSON 원문이면 말하지 않도록 비웁니다.
        if (isJsonLikeSpeech(speech)) {
            if (depth < 2) {
                val nested = parseReplyInternal(speech, depth + 1)
                if (nested.speech.isNotEmpty() || nested.actionsJson.isNotEmpty()) {
                    return nested
                }
            }
            speech = ""
        }

        val actionsJson = extractActions(obj)
        val actionJson = actionsJson.firstOrNull()
        val continueLoop = obj.optBoolean("continue_loop", false) ||
            obj.optString("continue_loop", "").trim().equals("true", ignoreCase = true) ||
            obj.optBoolean("continueLoop", false)
        var heard = obj.optString("heard", "").trim()
        if (heard == "null") heard = ""
        val stop = obj.optBoolean("stop", false) || obj.optString("stop", "").trim().equals("true", ignoreCase = true)
        return Reply(
            ok = true,
            lang = lang,
            speech = speech,
            actionJson = actionJson,
            heard = heard,
            stop = stop,
            actionsJson = actionsJson,
            continueLoop = continueLoop
        )
    }

    /**
     * 0.5.2: 응답이 MAX_OUTPUT_TOKENS 등으로 중간에 잘려 JSONObject 파싱이 실패했을 때의 방어 파싱입니다.
     * - 정규식으로 speech · heard · lang · stop · continue_loop · actions 를 최대한 복구하고
     *   \uXXXX 이스케이프도 실제 글자로 풀어 줍니다.
     * - 절대 잘린 JSON 원문을 speech 로 반환하지 않습니다.
     * - 복구된 speech 도 없고 actions 도 없으면 조용히 빈 응답(speech="", actions=[])으로 처리합니다.
     */
    private fun recoverTruncatedReply(raw: String, depth: Int): Reply {
        val text = stripFences(raw)
        if (text.isEmpty()) return Reply(ok = true)

        val looksLikeJson = text.startsWith("{") || text.startsWith("[") ||
            text.contains("\"speech\"") || text.contains("\"heard\"") || text.contains("\"actions\"")

        // JSON 형태가 전혀 아닌 평범한 문장이면(모델이 형식을 어겼을 때) 그 문장만 읽습니다.
        if (!looksLikeJson) {
            return Reply(ok = true, speech = text)
        }

        val lang = extractJsonStringField(text, "lang")?.trim()?.lowercase(Locale.ROOT)
            ?.substringBefore('-')?.substringBefore('_').orEmpty()

        var speech = extractJsonStringField(text, "speech")?.trim().orEmpty()
        if (speech == "null") speech = ""
        if (speech.isEmpty()) speech = extractJsonStringField(text, "answer")?.trim().orEmpty()
        if (speech == "null") speech = ""
        if (speech.isEmpty()) speech = extractJsonStringField(text, "text")?.trim().orEmpty()
        if (speech.isEmpty()) speech = extractJsonStringField(text, "message")?.trim().orEmpty()
        if (speech == "null") speech = ""

        // 0.5.2: 복구한 speech 가 다시 JSON 원문이면 화면에 내보내지 않습니다.
        if (isJsonLikeSpeech(speech)) {
            if (depth < 2) {
                val nested = parseReplyInternal(speech, depth + 1)
                if (nested.speech.isNotEmpty() || nested.actionsJson.isNotEmpty()) return nested
            }
            speech = ""
        }

        var heard = extractJsonStringField(text, "heard")?.trim().orEmpty()
        if (heard == "null") heard = ""
        val stop = extractJsonBooleanField(text, "stop") ?: false
        val continueLoop = extractJsonBooleanField(text, "continue_loop")
            ?: extractJsonBooleanField(text, "continueLoop")
            ?: false
        val actionsJson = recoverActions(text)

        return Reply(
            ok = true,
            lang = lang,
            speech = speech,
            actionJson = actionsJson.firstOrNull(),
            heard = heard,
            stop = stop,
            actionsJson = actionsJson,
            continueLoop = continueLoop
        )
    }

    /** 0.5.2: 글자 그대로 JSON 객체 원문처럼 보이는지 (화면에 말로 읽어 주면 안 되는 값) */
    private fun isJsonLikeSpeech(speech: String): Boolean {
        val t = speech.trim()
        return t.startsWith("{") && (t.contains("\":") || t.endsWith("}"))
    }

    /**
     * 0.5.2: 깨진/잘린 JSON 텍스트에서 "name": "value" 문자열 값을 정규식으로 찾아 꺼냅니다.
     * JSON 이스케이프(\" \\ \n \t \uXXXX 등)를 실제 글자로 풀어 주며,
     * 닫는 따옴표가 없을 만큼 중간에 잘렸으면 남은 부분까지를 값으로 봅니다.
     */
    private fun extractJsonStringField(text: String, name: String): String? {
        val match = Regex("\"" + name + "\"\\s*:\\s*\"").find(text) ?: return null
        val sb = StringBuilder()
        var i = match.range.last + 1
        while (i < text.length) {
            val c = text[i]
            when {
                c == '"' -> break
                c == '\\' && i + 1 < text.length -> {
                    val next = text[i + 1]
                    when (next) {
                        '"' -> { sb.append('"'); i += 2 }
                        '\\' -> { sb.append('\\'); i += 2 }
                        '/' -> { sb.append('/'); i += 2 }
                        'n' -> { sb.append('\n'); i += 2 }
                        'r' -> { sb.append('\r'); i += 2 }
                        't' -> { sb.append('\t'); i += 2 }
                        'b' -> { sb.append('\b'); i += 2 }
                        'f' -> { sb.append('\u000C'); i += 2 }
                        'u' -> {
                            val hex = if (i + 6 <= text.length) text.substring(i + 2, i + 6) else ""
                            val valid = hex.length == 4 && hex.all {
                                it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F'
                            }
                            if (valid) {
                                sb.append(hex.toInt(16).toChar())
                                i += 6
                            } else {
                                // 중간에 잘린 \uXXXX 는 해석할 수 없으므로 거기서 멈춥니다.
                                i = text.length
                            }
                        }
                        else -> { sb.append(next); i += 2 }
                    }
                }
                else -> { sb.append(c); i++ }
            }
        }
        return sb.toString()
    }

    /** 0.5.2: 잘린 JSON 텍스트에서 "name": true|false 불리언 값을 찾습니다. ("true"/"false" 문자열도 허용) */
    private fun extractJsonBooleanField(text: String, name: String): Boolean? {
        val match = Regex("\"" + name + "\"\\s*:\\s*\"?(true|false)\"?").find(text) ?: return null
        return match.groupValues[1].equals("true", ignoreCase = true)
    }

    /**
     * 0.5.2: 잘린 JSON 텍스트에서 "actions":[...] 배열이 닫혀 있으면 그대로 꺼내
     * 실행 가능한 액션 목록으로 돌려줍니다. 배열이 잘려 닫히지 않았으면 빈 목록을 돌려줍니다.
     */
    private fun recoverActions(text: String): List<String> {
        val match = Regex("\"actions\"\\s*:\\s*\\[").find(text) ?: return emptyList()
        val start = match.range.last
        var depth = 0
        var inString = false
        var escaped = false
        var end = -1
        var i = start
        while (i < text.length) {
            val c = text[i]
            if (inString) {
                when {
                    escaped -> escaped = false
                    c == '\\' -> escaped = true
                    c == '"' -> inString = false
                }
            } else {
                when (c) {
                    '"' -> inString = true
                    '[' -> depth++
                    ']' -> {
                        depth--
                        if (depth == 0) {
                            end = i
                            break
                        }
                    }
                }
            }
            i++
        }
        if (end < 0) return emptyList()
        val array = tryParseArray(text.substring(start, end + 1)) ?: return emptyList()
        return parseActionsArray(array)
    }

    /** 응답 문자열에서 첫 JSON 객체를 안전하게 꺼냅니다. (백틱·앞뒤 글자 제거) */
    private fun extractJsonObject(raw: String): JSONObject? {
        val text = raw.trim()
        if (text.isEmpty()) return null

        // 1) 그대로 JSON 인 경우
        tryParseObject(text)?.let { return it }

        // 2) ```json ... ``` 코드 펜스 안의 내용
        val fenced = Regex("```(?:json|JSON)?\\s*([\\s\\S]*?)```").find(text)?.groupValues?.getOrNull(1)
        if (!fenced.isNullOrBlank()) {
            tryParseObject(fenced.trim())?.let { return it }
            extractBraceSubstring(fenced)?.let { return it }
        }

        // 3) 앞뒤에 설명 글이 섞인 경우 첫 '{' 부터 마지막 '}' 까지
        return extractBraceSubstring(text)
    }

    private fun extractBraceSubstring(text: String): JSONObject? {
        val start = text.indexOf('{')
        val end = text.lastIndexOf('}')
        if (start < 0 || end <= start) return null
        return tryParseObject(text.substring(start, end + 1))
    }

    private fun tryParseObject(text: String): JSONObject? {
        return try {
            JSONObject(text)
        } catch (e: Exception) {
            null
        }
    }

    /** "action" 이 null / 빈 객체 / 문자열이어도 안전하게 JSON 문자열(또는 null)로 바꿉니다. */
    private fun extractAction(obj: JSONObject): String? {
        val raw = obj.opt("action") ?: return null
        val candidate = when (raw) {
            is JSONObject -> raw
            is String -> {
                val trimmed = raw.trim()
                if (trimmed.isEmpty() || trimmed.equals("null", ignoreCase = true)) return null
                tryParseObject(trimmed) ?: extractBraceSubstring(trimmed) ?: return null
            }
            else -> return null
        }
        if (candidate.length() == 0) return null
        val name = candidate.optString("action", "").ifEmpty { candidate.optString("type", "") }
            .trim().lowercase(Locale.ROOT)
        if (name.isEmpty() || name == "null" || name == "none") return null
        return candidate.toString()
    }

    /**
     * 5.0: "actions" 배열(최대 5개)을 읽습니다. 배열이 없거나 비어 있으면
     * 예전 단일 "action" 필드도 하위 호환으로 받아들입니다.
     */
    private fun extractActions(obj: JSONObject): List<String> {
        val out = ArrayList<String>()
        val rawArray: JSONArray? = when (val raw = obj.opt("actions")) {
            is JSONArray -> raw
            is String -> {
                val trimmed = raw.trim()
                if (trimmed.startsWith("[")) tryParseArray(trimmed) else null
            }
            else -> null
        }
        if (rawArray != null) {
            out.addAll(parseActionsArray(rawArray))
        }
        if (out.isEmpty()) {
            extractAction(obj)?.let { out.add(it) }
        }
        return out
    }

    /** 0.5.2: actions 배열(JSONArray)을 실행 가능한 액션 JSON 문자열 목록으로 바꿉니다. (최대 5개) */
    private fun parseActionsArray(rawArray: JSONArray): List<String> {
        val out = ArrayList<String>()
        for (i in 0 until rawArray.length()) {
            val item = rawArray.opt(i) ?: continue
            val candidate = when (item) {
                is JSONObject -> item
                is String -> parseActionItem(item)
                else -> null
            } ?: continue
            if (isRealAction(candidate)) out.add(candidate.toString())
            if (out.size >= MAX_ACTIONS) break
        }
        return out
    }

    private fun tryParseArray(text: String): JSONArray? =
        try {
            JSONArray(text)
        } catch (e: Exception) {
            null
        }

    private fun parseActionItem(raw: String): JSONObject? {
        val trimmed = raw.trim()
        if (trimmed.isEmpty() || trimmed.equals("null", ignoreCase = true)) return null
        if (trimmed.startsWith("{")) tryParseObject(trimmed)?.let { return it }
        return null
    }

    private fun isRealAction(candidate: JSONObject): Boolean {
        if (candidate.length() == 0) return false
        val name = candidate.optString("action", "").ifEmpty { candidate.optString("type", "") }
            .trim().lowercase(Locale.ROOT)
        return name.isNotEmpty() && name != "null" && name != "none"
    }

    /** 백틱 울타리만 벗겨 냅니다. */
    private fun stripFences(raw: String): String {
        val text = raw.trim()
        val fenced = Regex("```(?:json|JSON)?\\s*([\\s\\S]*?)```").find(text)?.groupValues?.getOrNull(1)
        return (fenced ?: text).replace("```", "").trim()
    }

    /**
     * 4.1: 자막·답변란에 표시할 글을 만듭니다.
     * Gemini 가 들은 내 말([heard])이 있으면 맨 위에 `🗣️ "..."` 를 붙여,
     * 사용자가 음성 인식이 잘 됐는지 바로 확인할 수 있게 합니다.
     */
    fun formatWithHeard(heard: String?, answer: String?): String = formatWithHeard(heard, answer, "")

    /**
     * 0.5.4: 답을 만든 제공자를 [Gemini] / [Groq] 로 표시해 붙입니다.
     * provider 가 비어 있으면 예전과 똑같이 표시합니다.
     */
    fun formatWithHeard(heard: String?, answer: String?, provider: String?): String {
        val said = heard?.trim().orEmpty()
        val rawBody = answer?.trim().orEmpty()
        val tag = when (provider?.trim()?.lowercase(Locale.ROOT)) {
            "gemini" -> "[Gemini] "
            "groq" -> "[Groq] "
            else -> ""
        }
        val body = if (tag.isNotEmpty() && rawBody.isNotEmpty()) tag + rawBody else rawBody
        return when {
            said.isEmpty() -> body
            rawBody.isEmpty() -> "🗣️ \"$said\""
            else -> "🗣️ \"$said\"\n$body"
        }
    }
}
