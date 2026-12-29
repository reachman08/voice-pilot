package com.jihoon.voicepilot

import android.content.Context
import java.util.Locale

/**
 * NoahVoice 0.5.7: 받아쓴 말(한국어·일본어·영어)이 **단순한 명령 한 개**와 정확히 맞으면
 * AI 채팅 호출을 건너뛰고 바로 실행할 수 있게 짝지어 주는 로컬 빠른 길(fast-path) 도우미입니다.
 *
 * 사용자 요청: "유튜브 열어서 아래로 내려, 위로 올려, 영상 재생, 일시정지 등등 언어 인식 개선시켜 만들어"
 *
 * - Groq Whisper 받아쓰기 결과가 들어오면 [AiRouter] 가 가장 먼저 이 도우미로 단순 명령인지 확인합니다.
 *   (메인 화면·플로팅 패널에서 글자로 입력한 명령도 [AiRouter] 를 거치므로 함께 빨라집니다.)
 * - 맞으면 채팅 완성 호출 없이 즉시 액션 JSON + 짧은 안내 문구를 돌려줍니다. (약 0.4초대)
 * - 문장 전체가 아래 표의 한 항목과 (공백·문장부호·흔한 받아쓰기 오류를 정리한 뒤) **정확히 같을 때만**
 *   맞는 것으로 봅니다. 그래서 "유튜브 열어서 아래로 내려" 같은 복합 명령이나
 *   "오른쪽 두 번째 영상 클릭" 처럼 AI 의 판단이 필요한 말은 null 을 돌려주어 Gemini/Groq 로 그대로 넘어갑니다.
 *
 * 지원하는 단순 명령
 * - 앱 열기: "유튜브 열어", "카톡 켜줘", "설정 열어", "open youtube", "ユーチューブ開いて" …
 * - 스크롤(내용 기준 방향): "아래로 내려(줘)" → scroll_down, "위로 올려(줘)" → scroll_up
 * - 0.5.8 조금만 스크롤: "조금만 내려"/"살짝 내려"/"조금 아래로" → scroll_down_small, "조금만 올려"/"살짝 올려"/"조금 위로" → scroll_up_small
 * - 영상·음악: 재생/일시정지/다음/이전, 볼륨 올리기/줄이기/음소거
 * - 내비게이션: 뒤로, 홈, 최근 앱, 알림창, 빠른 설정
 * - 0.6.0 미세 조작: 분할 화면(split_screen), 화면 캡처(screen_capture), 카메라 열어(open_camera),
 *   구글 맵 열어(open_map), 복사해(clipboard_copy), 붙여넣어(clipboard_paste),
 *   줌인/확대(pinch_zoom in), 줌아웃/축소(pinch_zoom out)
 */
object LocalCommandMatcher {

    /** 로컬 빠른 길로 처리한 단순 명령 하나. */
    data class Match(
        /** 실행할 액션 JSON (예: {"type":"scroll_down"}) */
        val actionJson: String,
        /** 액션 종류 (예: scroll_down, media_pause, launch_app) */
        val actionType: String,
        /** 말풍선·TTS 로 보여 줄 짧은 안내 문구 */
        val speech: String,
        /** 사용자가 말한 언어 코드 (ko / ja / en) */
        val lang: String,
        /** 로그용 짧은 이름 (예: launch_app:youtube) */
        val label: String = actionType
    )

    /** 이보다 긴 문장은 단순 명령 한 개가 아니라고 보고 AI 에게 맡깁니다. */
    private const val MAX_NORMALIZED_LENGTH = 28

    /**
     * 0.6.0: exactJson 이 있으면 그 JSON 을 그대로 쓰고(방향 같은 추가 값 포함), label 은 로그용 이름입니다.
     */
    private data class Spec(
        val type: String,
        val speechRes: Int,
        val exactJson: String? = null,
        val label: String? = null
    )

    private val SCROLL_DOWN = Spec("scroll_down", R.string.fp_speech_scroll_down)
    private val SCROLL_UP = Spec("scroll_up", R.string.fp_speech_scroll_up)
    private val SCROLL_DOWN_SMALL = Spec("scroll_down_small", R.string.fp_speech_scroll_down_small)
    private val SCROLL_UP_SMALL = Spec("scroll_up_small", R.string.fp_speech_scroll_up_small)
    private val MEDIA_PLAY = Spec("media_play", R.string.fp_speech_media_play)
    private val MEDIA_PAUSE = Spec("media_pause", R.string.fp_speech_media_pause)
    private val MEDIA_NEXT = Spec("media_next", R.string.fp_speech_media_next)
    private val MEDIA_PREV = Spec("media_previous", R.string.fp_speech_media_prev)
    // 0.6.2: 광고 건너뛰기 — AppContextProfile 이 화면의 Skip 버튼/프로필별 대체 동작을 처리합니다.
    private val SKIP_AD = Spec("skip_ad", R.string.fp_speech_skip_ad)
    private val VOLUME_UP = Spec("volume_up", R.string.fp_speech_volume_up)
    private val VOLUME_DOWN = Spec("volume_down", R.string.fp_speech_volume_down)
    private val VOLUME_MUTE = Spec("volume_mute", R.string.fp_speech_volume_mute)
    private val BACK = Spec("back", R.string.fp_speech_back)
    private val HOME = Spec("home", R.string.fp_speech_home)
    private val RECENTS = Spec("recents", R.string.fp_speech_recents)
    private val NOTIFICATIONS = Spec("notifications", R.string.fp_speech_notifications)
    private val QUICK_SETTINGS = Spec("quick_settings", R.string.fp_speech_quick_settings)
    private val LAUNCH_APP = Spec("launch_app", R.string.fp_speech_launch_app)
    // 0.7.1: "유튜브 홈으로" 같은 '<앱> 홈으로' 명령 — 앱 안의 홈 탭을 누르거나 앱을 엽니다.
    private val APP_HOME = Spec("app_home", R.string.fp_speech_app_home_fmt)
    // 0.6.0: Joyride 미세 조작 단축 명령
    private val SPLIT_SCREEN = Spec("split_screen", R.string.fp_speech_split_screen)
    private val SCREEN_CAPTURE = Spec("screen_capture", R.string.fp_speech_screen_capture)
    private val OPEN_CAMERA = Spec("open_camera", R.string.fp_speech_open_camera)
    private val OPEN_MAP = Spec("open_map", R.string.fp_speech_open_map)
    private val CLIPBOARD_COPY = Spec("clipboard_copy", R.string.fp_speech_copy)
    private val CLIPBOARD_PASTE = Spec("clipboard_paste", R.string.fp_speech_paste)
    private val ZOOM_IN = Spec(
        "pinch_zoom", R.string.fp_speech_zoom_in,
        "{\"type\":\"pinch_zoom\",\"direction\":\"in\"}", "pinch_zoom:in"
    )
    private val ZOOM_OUT = Spec(
        "pinch_zoom", R.string.fp_speech_zoom_out,
        "{\"type\":\"pinch_zoom\",\"direction\":\"out\"}", "pinch_zoom:out"
    )

    /**
     * 받아쓴 문장 전체가 단순한 명령 하나와 정확히 맞으면 [Match] 를, 아니면 null 을 돌려줍니다.
     *
     * @param rawText Whisper 받아쓰기 결과 또는 사용자가 입력한 글자 명령
     * @param context 안내 문구를 앱 언어 문자열에서 꺼내는 데 씁니다. (null 이면 액션 종류를 그대로 씀)
     */
    fun match(rawText: String, context: Context? = null): Match? {
        val text = rawText.trim()
        if (text.isEmpty()) return null
        val normalized = normalize(text)
        if (normalized.isEmpty() || normalized.length > MAX_NORMALIZED_LENGTH) return null
        val lang = detectLang(text)
        val cores = coreVariants(normalized)

        // 1) 표에 정확히 있는 명령 — 스크롤 · 재생/일시정지 · 음량 · 내비게이션
        for (core in cores) {
            val spec = EXACT_INDEX[core] ?: continue
            return buildMatch(spec, context, lang, app = null, appLabel = null)
        }

        // 2) 앱 열기 — "<앱 이름> 열어/켜/실행", "open <app>" …
        // 0.7.1: '<앱 이름> 홈으로/홈/홈 화면' → app_home (예: "유튜브 홈으로")
        val homeAlias = matchAppHome(cores)
        if (homeAlias != null) {
            return buildMatch(APP_HOME, context, lang, app = homeAlias.app, appLabel = homeAlias.label)
        }
        val alias = matchLaunchApp(cores)
        if (alias != null) {
            return buildMatch(LAUNCH_APP, context, lang, app = alias.app, appLabel = alias.label)
        }
        return null
    }

    // ------------------------------------------------------------------ 0.6.5: 호출어(웨이크 워드) 떼어 내기

    /**
     * 0.6.5: 말 앞에 붙은 호출어("노아", "노아야", "노아님", "노아보이스", "헤이 노아", "오케이 노아",
     * "Noah", "Hey Noah", "OK Noah", "NoahVoice", "ノア", "ねえノア", "ノアボイス" …)를 떼어 내고
     * **나머지 명령 문장**을 돌려줍니다. 호출어가 없으면 null, 호출어만 있으면 "" 를 돌려줍니다.
     *
     * 앞뒤 공백・문장부호(, . ! ? 、 。 등)는 건너뛰고, 대소문자·띄어쓰기는 무시하며 비교합니다.
     * 예) "노아야 일시정지" → "일시정지" · "헤이 노아 뒤로 가" → "뒤로 가" · "Noah pause" → "pause"
     */
    fun stripWakeWord(rawText: String): String? {
        val text = rawText.trim()
        if (text.isEmpty()) return null
        val idxs = ArrayList<Int>(text.length)
        val compact = StringBuilder(text.length)
        for (i in text.indices) {
            val ch = text[i]
            if (ch.isLetterOrDigit()) {
                idxs.add(i)
                compact.append(ch.lowercaseChar())
            }
        }
        if (idxs.isEmpty()) return null
        val c = compact.toString()
        for (prefix in WAKE_PREFIX_COMPACT) {
            if (!c.startsWith(prefix)) continue
            if (prefix.length > idxs.size) continue
            val endIdx = idxs[prefix.length - 1]
            var start = endIdx + 1
            while (start < text.length && isWakeSeparator(text[start])) start++
            return text.substring(start).trim()
        }
        // 0.7.1: Whisper 가 '다온'을 '다운·다원·타온·단온·당온'처럼 잘못 받아쓴 경우.
        //        첫 낱말이 그 변형이고 바로 뒤에 구분(공백·문장부호)이 있으며, 나머지가 알려진 단일 명령일 때만 호출어로 인정합니다.
        //        ("다운로드 열어"·"다운 아무말"처럼 '다운'으로 시작하는 다른 낱말·문장은 건드리지 않습니다)
        val sepIdx = text.indexOfFirst { isWakeSeparator(it) }
        if (sepIdx > 0) {
            val firstTok = text.substring(0, sepIdx).filter { it.isLetterOrDigit() }.lowercase(Locale.ROOT)
            if (firstTok in WAKE_TOKEN_FUZZY_KO) {
                var start = sepIdx
                while (start < text.length && isWakeSeparator(text[start])) start++
                val rest = text.substring(start).trim()
                if (rest.isNotEmpty() && match(rest, null) != null) return rest
            }
        }
        return null
    }

    /** 0.7.1: '다온'의 흔한 Whisper 오인식 첫 낱말 (구분 뒤에 알려진 명령이 올 때만 호출어로 인정) */
    private val WAKE_TOKEN_FUZZY_KO = setOf(
        "다운", "다운아", "다운님", "다원", "다원아", "타온", "타온아", "단온", "당온"
    )

    /** 말 앞에 호출어가 있는지 */
    fun hasWakeWord(rawText: String): Boolean = stripWakeWord(rawText) != null

    private fun isWakeSeparator(ch: Char): Boolean {
        if (ch.isWhitespace()) return true
        return ch in ".,!?:;~·…-—–'\"“”‘’「」『』、。，！？・"
    }

    /** 호출어 목록을 글자·숫자만 남기고 소문자로 바꿔 긴 것부터 정렬한 것 (0.7.0: '다온' 기본 + 예전 '노아' 보조) */
    private val WAKE_PREFIX_COMPACT: List<String> by lazy {
        val raw = listOf(
            // 한국어 — 0.7.0 기본 호출어 '다온' (+ 0.7.1: Whisper 오인식 '다운' 계열의 명확한 변형)
            "헤이 다온", "헤이다온", "오케이 다온", "오케이다온", "다온보이스", "다온 보이스",
            "다온님", "다온아", "다온",
            "헤이 다운", "오케이 다운", "다운보이스", "다운 보이스",
            // 영어 — 0.7.0 기본 호출어 'Daon'
            "hey daon", "hey, daon", "ok daon", "okay daon", "ok, daon", "daon voice",
            "daonvoice", "daon",
            // 일본어 — 0.7.0 기본 호출어 'ダオン'
            "ヘイダオン", "ねえダオン", "ねえ ダオン", "だおんぼいす", "ダオンボイス", "ダオンさん",
            "だおんや", "ダオンや", "だおん", "ダオン",
            // 예전 호출어 '노아' — 근육 기억이 끊기지 않게 보조로 계속 인정 (0.6.5)
            "헤이 노아", "헤이노아", "오케이 노아", "오케이노아", "노아보이스", "노아 보이스",
            "노아님", "노아야", "노아",
            "hey noah", "hey, noah", "ok noah", "okay noah", "ok, noah", "noah voice",
            "noahvoice", "noah",
            "ヘイノア", "ねえノア", "ねえ ノア", "のあぼいす", "ノアボイス", "ノアさん",
            "のあや", "ノアや", "のあ", "ノア"
        )
        raw.map { p -> p.filter { it.isLetterOrDigit() }.lowercase(Locale.ROOT) }
            .filter { it.isNotEmpty() }
            .distinct()
            .sortedByDescending { it.length }
    }

    // ------------------------------------------------------------------ 0.6.5: 소음·유튜브 대화 차단 게이트

    /** 0.6.5: 받아쓴 말 한 건을 소음 차단·호출어 규칙에 따라 분류한 결과 */
    sealed class VoiceDecision {
        /** 알려진 단일 명령 → 로컬 즉답 (AI 호출 없음) */
        data class Command(val match: Match, val hadWakeWord: Boolean) : VoiceDecision()

        /** 자유 발화·복합 명령 → AI 에게 그대로 전달 (호출어를 뗀 문장) */
        data class Freeform(val text: String, val hadWakeWord: Boolean) : VoiceDecision()

        /** 유튜브 대사·주변 잡음 → 조용히 무시 (AI 호출·말풍선·소리 없음) */
        data class Ignore(val transcript: String, val reason: String) : VoiceDecision()

        /**
         * 0.7.2: 호출어("다온아"·"다온"·"Daon"·"다온님" …)만 말하고 멈춘 경우 →
         * 8초 동안 다음 명령을 기다리는 무장(arming) 창을 엽니다. (Siri/Alexa 스타일)
         * 조용히 버리지 않고 "🟢 듣는 중 — 말씀하세요 (8초)" 를 보여 줍니다.
         */
        data class ArmWake(val transcript: String) : VoiceDecision()
    }

    /**
     * 0.6.5: 받아쓴 말(Whisper 결과)을 다음 순서로 분류합니다.
     *
     *  1) 맨 앞에 호출어가 있으면 떼어 내고 → 단일 명령이면 [VoiceDecision.Command], 아니면 [VoiceDecision.Freeform]
     *     · 호출어만 있고 뒤에 명령이 없으면 [VoiceDecision.ArmWake] → 8초 명령 대기 창을 엽니다. (0.7.2)
     *  2) 호출어가 없어도 알려진 단일 명령(재생·일시정지·뒤로 가·스킵·다음 곡·이전 곡 …)이면 [VoiceDecision.Command]
     *  3) (noiseIsolationOn && mediaActive) 또는 wakeWordOnlyOn 이면 → 나머지는 유튜브 대사·주변 잡음으로 보고 [VoiceDecision.Ignore]
     *     · 단, wakeArmed=true(호출어 무장 창 8초 안)이면 두 게이트를 건너뛰고 다음 말을 그대로 받습니다. (0.7.2)
     *  4) 그 외(조용한 환경)에는 자유 발화·복합 명령을 [VoiceDecision.Freeform] 으로 AI 에게 그대로 넘깁니다.
     */
    fun classifyVoice(
        rawText: String,
        context: Context?,
        mediaActive: Boolean,
        noiseIsolationOn: Boolean,
        wakeWordOnlyOn: Boolean,
        wakeArmed: Boolean = false
    ): VoiceDecision {
        val text = rawText.trim()
        if (text.isEmpty()) return VoiceDecision.Ignore(text, "empty")

        // 1) 호출어 → 떼어 내고 통과
        val stripped = stripWakeWord(text)
        if (stripped != null) {
            val cmdText = cleanTranscript(stripped)
            // 0.7.2: "다온아"처럼 호출어만 말하고 멈추면 버리지 않고 8초 명령 대기 창을 엽니다.
            if (cmdText.isEmpty()) return VoiceDecision.ArmWake(text)
            val cmd = match(cmdText, context)
            if (cmd != null) return VoiceDecision.Command(cmd, hadWakeWord = true)
            return VoiceDecision.Freeform(cmdText, hadWakeWord = true)
        }

        // 2) 호출어 없이도 알려진 단일 명령이면 즉시 실행 (유튜브 소리 위에서도 즉답)
        //    0.7.1: 끝 문장부호(쉼표·마침표 등)를 떼어 낸 문장으로 먼저 확인합니다.
        //           예) "유튜브 홈으로," → "유튜브 홈으로" → app_home(youtube)
        val cleaned = cleanTranscript(text)
        val direct = match(cleaned, context) ?: match(text, context)
        if (direct != null) return VoiceDecision.Command(direct, hadWakeWord = false)

        // 2b) 0.7.1: 단일 명령 표에 없어도 '명령처럼 생긴 말'이면 미디어 재생 중에도 버리지 않고 AI 로 넘깁니다.
        //     (v0.7.0 실제 폰 버그: 미디어 재생 중 "유튜브 홈으로," 같은 진짜 명령을 배경 대사로 오인해 조용히 버림)
        val commandLike = isCommandLike(cleaned)

        // 3) 차단 게이트 — 호출어 전용이거나 미디어 재생 중이면 나머지는 조용히 무시 (이유 코드를 함께 남깁니다)
        //    0.7.2: 호출어 무장 창(8초) 안이면 두 게이트를 건너뛰고 사용자의 다음 말을 그대로 받습니다.
        if (!wakeArmed) {
            if (wakeWordOnlyOn) return VoiceDecision.Ignore(text, "wake-word-only")
            if (noiseIsolationOn && mediaActive && !commandLike) return VoiceDecision.Ignore(text, "media-dialogue")
        }

        // 4) 조용한 환경 또는 명령처럼 생긴 말 → 자유 발화·복합 명령을 AI 로
        return VoiceDecision.Freeform(cleaned.ifEmpty { text }, hadWakeWord = false)
    }

    // ------------------------------------------------------------------ 0.7.1: 명령형 문장 판별 · 진단

    /** 끝·앞의 문장부호와 빈칸을 정리합니다. 예) "유튜브 홈으로," → "유튜브 홈으로" */
    fun cleanTranscript(rawText: String): String {
        var s = rawText.trim()
        while (s.isNotEmpty() && isTrailingPunctuation(s.first())) s = s.substring(1).trim()
        while (s.isNotEmpty() && isTrailingPunctuation(s.last())) s = s.dropLast(1).trim()
        return s.replace(Regex("\\s+"), " ").trim()
    }

    private fun isTrailingPunctuation(ch: Char): Boolean =
        ch.isWhitespace() || ch in ".,!?:;~·…\"'“”‘’「」『』、。，！？・"

    /**
     * 0.7.1: 받아쓴 말이 '사용자가 시킨 명령'처럼 생겼는지 보수적으로 판단합니다.
     * 미디어(유튜브 등) 재생 중에만 차단 게이트를 통과시키는 데 쓰이며, 대화 문장은 false 가 되도록
     * 강한 명령 어미·목적지·앱 이름만 인정합니다.
     * 예) "유튜브 열어서 아래로 내려" · "카톡 열어줘" · "볼륨 올려줘" · "유튜브 홈으로 가줘" → true
     *     "오늘 정말 맛있네요" · "이제 다음 단계로 넘어가 볼게요" → false
     */
    fun isCommandLike(rawText: String): Boolean {
        val cleaned = cleanTranscript(rawText)
        if (cleaned.isEmpty()) return false
        val norm = normalize(cleaned)
        if (norm.isEmpty() || norm.length > MAX_COMMAND_LIKE_LENGTH) return false
        val cores = coreVariants(norm)
        for (c in cores) {
            if (EXACT_INDEX.containsKey(c)) return true
        }
        if (matchAppHome(cores) != null) return true
        if (matchLaunchApp(cores) != null) return true
        for (c in cores) {
            for (suffix in COMMAND_ENDINGS) {
                if (c.length > suffix.length && c.endsWith(suffix)) return true
            }
            for (dest in COMMAND_DESTINATIONS) {
                if (c == dest || (c.length > dest.length && c.endsWith(dest))) return true
            }
        }
        // 영어·일본어 짧은 명령문 (예: "open youtube", "go home", "turn it down", "一時停止して")
        val lower = cleaned.lowercase(Locale.ROOT)
        if (lower.length <= 40) {
            if (ENGLISH_COMMAND_PREFIXES.any { lower == it || lower.startsWith("$it ") }) return true
            if (JA_COMMAND_ENDINGS.any { lower.endsWith(it) }) return true
        }
        return false
    }

    /** 로그·알약에 표시할 무시 이유 코드 (기존 문자열 값은 테스트 호환을 위해 그대로 유지) */
    fun ignoreReasonLabel(reason: String): String = when (reason.trim().lowercase(Locale.ROOT)) {
        "media-dialogue" -> "MEDIA_SPEECH"
        "wake-word-only" -> "NO_WAKE_WORD"
        "wake_only" -> "WAKE_WORD_ONLY"
        "empty" -> "EMPTY"
        else -> reason.trim().uppercase(Locale.ROOT).ifEmpty { "IGNORED" }
    }

    private const val MAX_COMMAND_LIKE_LENGTH = 36

    /** 강한 명령 어미 — 이 말로 끝나야만 명령처럼 봅니다. (대화 문장을 걸러 내기 위해 보수적으로)
     *  한 글자 어미("해", "줘")는 앞말에 붙어 자연스러움을 해치지 않는 경우만 포함합니다. */
    private val COMMAND_ENDINGS = listOf(
        "해줘", "해줘요", "해주세요", "해주라", "해줄래", "해줄래요", "해봐", "해라", "하자",
        "줘", "줘요", "줄래", "주세요",
        "열어", "열어줘", "열어봐", "열기", "열어줄래",
        "켜줘", "켜봐", "켜", "꺼줘", "꺼줘요", "꺼", "끄기", "꺼라",
        "틀어", "틀어줘", "재생해", "재생", "일시정지해", "일시정지", "멈춰줘", "멈춰", "정지해", "정지",
        "스킵해", "스킵", "건너뛰어", "건너뛰기", "넘겨", "넘겨줘",
        "내려줘", "내려봐", "내려", "올려줘", "올려봐", "올려", "스크롤해", "스크롤", "내리", "올리",
        "보여줘", "찾아줘", "읽어줘", "읽어", "줄여", "줄여줘", "늘려", "키워", "낮춰", "높여",
        "가줘", "갖다줘", "바꿔줘", "바꿔", "시켜줘", "시켜",
        "켜줘", "꺼줘", "데려다줘", "돌려줘"
    )

    /** 목적지 '~로' — 이 목적지로 끝나는 짧은 말만 명령처럼 봅니다. */
    private val COMMAND_DESTINATIONS = listOf(
        "홈으로", "홈화면으로", "홈화면", "뒤로", "앞으로", "위로", "아래로", "이전으로", "처음으로", "메인으로"
    )

    private val ENGLISH_COMMAND_PREFIXES = listOf(
        "play", "pause", "stop", "next", "previous", "prev", "back", "go back", "home", "go home",
        "open", "launch", "start", "scroll", "turn", "volume", "mute", "unmute", "skip",
        "screenshot", "split screen", "read", "translate", "summarize", "show", "find", "search"
    )

    private val JA_COMMAND_ENDINGS = listOf(
        "して", "して下さい", "してください", "開いて", "止めて", "戻って", "消して", "つけて",
        "再生して", "一時停止して", "スクロールして", "教えて", "見せて"
    )

    // ------------------------------------------------------------------ 정리(정규화)

    /** 소문자로 바꾸고 글자·숫자만 남깁니다. (공백·문장부호 제거) + Whisper 가 자주 틀리는 말 보정 */
    private fun normalize(raw: String): String {
        val sb = StringBuilder(raw.length)
        for (ch in raw.lowercase(Locale.ROOT)) {
            if (ch.isLetterOrDigit()) sb.append(ch)
        }
        if (sb.isEmpty()) return ""
        var s = sb.toString()
        // 흔한 받아쓰기 오류: 유투브 · 유튜부 · 유트브 → 유튜브
        s = s.replace("유투브", "유튜브")
        s = s.replace("유튜부", "유튜브")
        s = s.replace("유트브", "유튜브")
        // "유튜브"를 "유튜버"로 적는 경우가 있어 앱을 여는 문형에서만 고칩니다.
        s = s.replace("유튜버열", "유튜브열")
        s = s.replace("유튜버켜", "유튜브켜")
        s = s.replace("유튜버실행", "유튜브실행")
        s = s.replace("유튜버틀", "유튜브틀")
        s = s.replace("유튜버앱", "유튜브앱")
        // 0.7.2: Whisper 한국어 끝음절 오인식 보정 — 문장 맨 끝의 '안전한 명령 어미'에서만 바꿉니다.
        //        실제 폰 버그: "유튜브 열어줘" → "유튜브 열어중" (열어중/열어죠/열러줘…)
        for ((wrong, fixed) in KO_WHISPER_SUFFIX_FIXES) {
            if (s.endsWith(wrong)) {
                s = s.substring(0, s.length - wrong.length) + fixed
                break
            }
        }
        return s
    }

    /** 0.7.2: Whisper 가 한국어 명령 끝을 잘못 받아쓴 형태 → 바른 명령 어미. (문장 끝에서만 적용) */
    private val KO_WHISPER_SUFFIX_FIXES = listOf(
        "열어줘요" to "열어줘",
        "열어중" to "열어줘", "열어주" to "열어줘", "열어죠" to "열어줘",
        "열러줘" to "열어줘", "여려줘" to "열어줘", "여로줘" to "열어줘",
        "틀어중" to "틀어줘", "틀어죠" to "틀어줘",
        "꺼중" to "꺼줘", "꺼죠" to "꺼줘",
        "켜중" to "켜줘", "켜죠" to "켜줘",
        "해중" to "해줘", "해죠" to "해줘",
        "보여중" to "보여줘", "보여죠" to "보여줘"
    )

    /** "해줘 / 주세요 / 해 / 라 / して / ください / please" 같은 끝맺음 말을 떼어 본 변형들 */
    private fun coreVariants(normalized: String): List<String> {
        val out = LinkedHashSet<String>()
        out.add(normalized)
        var s = normalized
        var guard = 0
        while (s.length > 2 && guard < 4) {
            var stripped = false
            for (ending in ENDINGS) {
                if (s.length > ending.length + 1 && s.endsWith(ending)) {
                    s = s.substring(0, s.length - ending.length)
                    out.add(s)
                    stripped = true
                    break
                }
            }
            if (!stripped) break
            guard++
        }
        return out.toList()
    }

    /** 긴 것부터 차례대로 확인합니다. */
    private val ENDINGS = listOf(
        // 한국어
        "해주시겠어요", "해주세요", "해주십시오", "해줘요", "해줘", "해주라", "해주세용",
        "주세요", "주십시오", "주시겠어요", "줘요", "줘", "시켜줘", "시켜",
        "하세요", "하십시오", "합시다", "할래", "해봐", "해라", "해",
        "라", "다", "까", "봐", "요",
        // 일본어
        "してください", "して下さい", "してくれ", "してお願い", "して", "ください", "下さい", "お願い",
        // 영어
        "please", "now"
    )

    // ------------------------------------------------------------------ 언어 감지

    private fun detectLang(text: String): String {
        var hasHangul = false
        var hasKana = false
        var hasHan = false
        for (ch in text) {
            val code = ch.code
            when {
                code in 0xAC00..0xD7A3 || code in 0x1100..0x11FF || code in 0x3130..0x318F -> hasHangul = true
                code in 0x3040..0x30FF -> hasKana = true
                code in 0x4E00..0x9FFF -> hasHan = true
            }
        }
        return when {
            hasHangul -> "ko"
            hasKana || hasHan -> "ja"
            else -> "en"
        }
    }

    // ------------------------------------------------------------------ 결과 만들기

    private fun buildMatch(
        spec: Spec,
        context: Context?,
        lang: String,
        app: String?,
        appLabel: String?
    ): Match {
        val actionJson = when {
            app != null -> "{\"type\":\"${spec.type}\",\"app\":\"$app\"}"
            spec.exactJson != null -> spec.exactJson
            else -> "{\"type\":\"${spec.type}\"}"
        }
        val speech = try {
            when {
                context == null -> appLabel ?: spec.type
                appLabel != null -> context.getString(spec.speechRes, appLabel)
                else -> context.getString(spec.speechRes)
            }
        } catch (e: Exception) {
            appLabel ?: spec.type
        }
        return Match(
            actionJson = actionJson,
            actionType = spec.type,
            speech = speech,
            lang = lang,
            label = if (app != null) "${spec.type}:$app" else (spec.label ?: spec.type)
        )
    }

    // ------------------------------------------------------------------ 정확히 맞는 단순 명령 표

    private val EXACT_INDEX: Map<String, Spec> by lazy { buildExactIndex() }

    private fun buildExactIndex(): Map<String, Spec> {
        val map = HashMap<String, Spec>()
        fun add(spec: Spec, vararg phrases: String) {
            for (phrase in phrases) {
                val key = normalize(phrase)
                if (key.isNotEmpty()) map[key] = spec
            }
        }

        // 아래로 내려(내용이 아래쪽으로) — 손가락은 위로 쓸어 올림
        add(
            SCROLL_DOWN,
            "아래로 내려", "아래로 내려가", "아래로 내리", "아래로 내리기", "아래로 내려봐",
            "아래로 스크롤", "아래로 좀 내려", "아래쪽으로 내려", "아래쪽으로", "아래쪽",
            "아래로", "밑으로 내려", "밑으로 내려가", "밑으로", "더 아래", "더 아래로",
            "내려", "내려가", "화면 아래로", "화면 아래로 내려", "아래로 슬라이드",
            "스크롤 다운", "스크롤다운", "다음 내용",
            "下にスクロール", "下へスクロール", "下に", "下へ", "下げて", "下に下げて",
            "スクロールダウン", "下を見せて", "下まで", "下に移動",
            "scroll down", "scroll down please", "go down", "move down", "page down",
            "scroll toward bottom"
        )

        // 위로 올려(내용이 위쪽으로) — 손가락은 아래로 쓸어 내림
        add(
            SCROLL_UP,
            "위로 올려", "위로 올리", "위로 올라", "위로 올라가", "위로 올려봐",
            "위로 스크롤", "위로 좀 올려", "위쪽으로 올려", "위쪽으로 올라", "위쪽으로", "위쪽",
            "위로", "맨 위", "맨 위로", "맨 위로 올려", "화면 위로", "화면 위로 올려",
            "위로 슬라이드", "스크롤 업", "스크롤업", "이전 내용",
            "올려", "올라", "올라가",
            "上にスクロール", "上へスクロール", "上に", "上へ", "上げて", "上に上げて",
            "スクロールアップ", "上を見せて", "上まで", "上に移動",
            "scroll up", "scroll up please", "go up", "move up", "page up",
            "scroll toward top"
        )

        // 0.5.8: 조금만 아래로 내려 — 화면 높이의 약 30%만 천천히 내립니다.
        add(
            SCROLL_DOWN_SMALL,
            "조금만 아래로 내려", "조금만 아래로 내려가", "조금만 아래로", "조금만 아래로 내려봐",
            "조금만 내려", "조금만 내려가", "조금만 내려봐", "조금만 밑으로", "조금만 밑으로 내려",
            "조금 내려", "조금 내려가", "조금 아래로", "조금 아래", "조금 더 내려", "조금 더 아래로",
            "조금만 더 내려", "조금만 스크롤", "조금 스크롤", "살짝 내려", "살짝 내려가", "살짝 아래로",
            "살짝만 내려", "약간 내려", "약간 아래로", "조금만 내리", "조금 내리", "살짝 내리",
            "少し下に", "少し下にスクロール", "少し下へ", "少し下へスクロール", "少しだけ下に",
            "ちょっと下", "ちょっと下に", "ちょっと下にスクロール", "ちょっとだけ下に",
            "少し下げて", "ちょっと下げて", "少しだけ下げて", "少しスクロール",
            "scroll down a little", "scroll down slightly", "scroll down a bit", "scroll down short",
            "scroll down small", "small scroll down", "scroll down a tiny bit", "scroll down just a little"
        )

        // 0.5.8: 조금만 위로 올려 — 화면 높이의 약 30%만 천천히 올립니다.
        add(
            SCROLL_UP_SMALL,
            "조금만 위로 올려", "조금만 위로 올려봐", "조금만 위로", "조금만 위로 올라", "조금만 위로 올라가",
            "조금만 올려", "조금만 올려봐", "조금만 올라", "조금만 올라가",
            "조금 위로", "조금 위로 올려", "조금 올려", "조금 올려봐", "조금 더 올려", "조금 더 위로",
            "조금만 더 올려", "조금만 스크롤 업", "살짝 올려", "살짝 올려봐", "살짝 올라", "살짝 위로",
            "살짝만 올려", "약간 올려", "약간 위로", "조금만 올리", "조금 올리", "살짝 올리",
            "少し上に", "少し上にスクロール", "少し上へ", "少し上へスクロール", "少しだけ上に",
            "ちょっと上", "ちょっと上に", "ちょっと上にスクロール", "ちょっとだけ上に",
            "少し上げて", "ちょっと上げて", "少しだけ上げて", "少し上に戻して",
            "scroll up a little", "scroll up slightly", "scroll up a bit", "scroll up short",
            "scroll up small", "small scroll up", "scroll up a tiny bit", "scroll up just a little"
        )

        // 재생 / 계속 재생
        add(
            MEDIA_PLAY,
            "영상 재생", "재생", "재생 시작", "재생시작", "계속 재생", "계속", "이어서 재생",
            "이어서", "이어 재생", "틀어", "다시 틀어", "다시 재생", "플레이", "영상 틀어",
            "비디오 재생", "노래 재생", "음악 재생", "재생시켜", "계속 틀어", "이어서 틀어",
            "다시 시작", "돌려",
            // 0.6.2: 숏폼 피드(쇼츠·릴스·틱톡) 재생
            "쇼츠 재생", "쇼츠 플레이", "쇼츠 다시 틀어", "쇼츠 계속 재생", "쇼츠 이어서",
            "숏츠 재생", "유튜브 쇼츠 재생", "릴스 재생", "릴스 플레이", "릴스 다시 틀어",
            "틱톡 재생", "틱톡 플레이",
            "再生", "再生して", "続きを再生", "再生を開始", "プレイ", "再開",
            "ショート 再生", "ショート再生", "リール 再生", "リール再生",
            "play", "resume", "play video", "play it", "start playback", "continue", "resume video", "play again",
            "shorts play", "play shorts", "play the shorts", "resume shorts", "reels play", "play reels",
            "play reel", "tiktok play", "play tiktok"
        )

        // 일시정지 (핸즈프리 종료가 아닙니다!)
        add(
            MEDIA_PAUSE,
            "일시정지", "일시 정지", "잠깐 멈춰", "잠깐만 멈춰", "잠시 멈춰", "잠시만 멈춰", "영상 멈춰", "멈춰", "멈춤",
            "정지", "중지", "영상 정지", "재생 멈춰", "재생 정지", "스톱", "스탑",
            "일시 멈춤", "비디오 멈춰", "영상 일시정지", "잠깐 정지", "잠깐 스톱", "영상 정지해",
            // 0.6.2: 숏폼 피드(쇼츠·릴스·틱톡) 일시정지
            "쇼츠 일시정지", "쇼츠 일시 정지", "쇼츠 멈춰", "쇼츠 멈춰줘", "쇼츠 정지", "쇼츠 스톱", "쇼츠 스탑",
            "쇼츠 영상 멈춰", "쇼츠 영상 일시정지", "숏츠 일시정지", "숏츠 멈춰", "숏츠 정지",
            "유튜브 쇼츠 일시정지", "유튜브 쇼츠 멈춰", "유튜브 쇼츠 정지",
            "릴스 일시정지", "릴스 멈춰", "릴스 정지", "인스타 릴스 멈춰", "인스타 릴스 일시정지",
            "틱톡 일시정지", "틱톡 멈춰", "틱톡 정지",
            "一時停止", "一時停止して", "止めて", "とめて", "停止", "停止して", "ポーズ",
            "再生停止", "ストップ",
            "ショート 一時停止", "ショートを一時停止", "ショート停止", "ショートを止めて", "ショート ポーズ",
            "リール 一時停止", "リール停止", "リールを止めて",
            "pause", "pause video", "pause it", "stop video", "stop playback", "freeze",
            "shorts pause", "pause shorts", "pause the shorts", "pause this short", "stop shorts",
            "shorts stop", "pause short", "reels pause", "pause reels", "pause reel", "tiktok pause",
            "pause tiktok", "pause the reel"
        )

        // 0.6.2: 광고 건너뛰기 / 스킵 — 화면의 건너뛰기·Skip 버튼을 누르고, 없으면 프로필별 대체 동작
        add(
            SKIP_AD,
            "광고 건너뛰기", "광고 건너뛰어", "광고를 건너뛰어", "광고 건너뛰어줘", "광고 건너뛰기 해줘",
            "광고 스킵", "광고스킵", "광고 스킵해", "광고 스킵해줘", "광고 넘기기", "광고 넘어가", "광고 건너",
            "건너뛰기", "건너뛰어", "건너뛰어줘", "건너 뛰어", "스킵", "스킵해", "스킵해줘", "스킵 해줘",
            "広告をスキップ", "広告スキップ", "スキップ", "スキップして", "広告を飛ばして",
            "跳过广告", "跳過廣告", "跳过", "跳過",
            "skip", "skip ad", "skip ads", "skip ad please", "skip it", "skip this ad", "skip advertisement"
        )

        // 다음 영상 / 다음 곡 (0.6.2: "스킵·건너뛰기·skip·スキップ" 은 광고 건너뛰기(skip_ad)로 이동)
        // 0.6.3: "다음 음악"·"넘겨"·"다음 노래" 같은 말도 다음 곡/영상으로 잡습니다.
        add(
            MEDIA_NEXT,
            "다음 영상", "다음 곡", "다음 노래", "다음 음악", "다음 거", "다음 동영상", "다음 트랙",
            "다음 영상 틀어", "다음 곡 틀어", "다음 노래 틀어", "넥스트", "다음",
            "다음 곡으로", "다음 영상으로", "다음 노래로", "다음 음악으로", "다음 걸로",
            "넘겨", "넘겨줘", "넘겨 줘", "넘겨라",
            "次の曲", "次の動画", "次の映像", "次の歌", "次へ", "次", "次の",
            "next", "next video", "next track", "next song", "next music", "next one", "skip to next",
            "next song please", "next video please"
        )

        // 이전 영상 / 이전 곡 (0.6.3: "이전 곡/영상/노래/음악"·"전 곡"·"전 영상" → media_previous)
        add(
            MEDIA_PREV,
            "이전 영상", "이전 곡", "이전 노래", "이전 음악", "이전 거", "이전 동영상", "이전 트랙",
            "이전 곡으로", "이전 영상으로", "이전 노래로", "이전 음악으로", "이전 곡 틀어", "이전 영상 틀어",
            "전 곡", "전 영상", "전 노래", "전 음악", "전 동영상", "이전",
            "프리비어스",
            "前の曲", "前の動画", "前の映像", "前の歌", "前へ", "前の",
            "previous", "prev", "previous video", "previous track", "previous song", "previous music",
            "previous one", "last track", "go previous"
        )

        // 볼륨 올리기
        add(
            VOLUME_UP,
            "볼륨 올려", "볼륨 올리", "볼륨 키워", "볼륨 높여", "볼륨 높이", "볼륨 업", "볼륨업",
            "소리 올려", "소리 올리", "소리 키워", "소리 높여", "소리 높이", "소리 크게",
            "소리를 크게", "더 크게", "크게", "음량 올려", "음량 키워", "음량 높여",
            "소리 좀 올려", "볼륨 좀 올려", "소리 키워줘", "볼륨 올려줘",
            "音量上げて", "音量を上げて", "音量をあげて", "音を大きく", "音大きく", "大きく",
            "ボリューム上げて", "音量アップ", "音を上げて",
            "volume up", "louder", "turn it up", "increase volume", "turn volume up",
            "volume raise", "raise volume", "up volume"
        )

        // 볼륨 줄이기
        add(
            VOLUME_DOWN,
            "볼륨 내려", "볼륨 내리", "볼륨 줄여", "볼륨 낮춰", "볼륨 낮추", "볼륨 다운", "볼륨다운",
            "소리 내려", "소리 내리", "소리 줄여", "소리 낮춰", "소리 낮추", "소리 작게",
            "소리를 작게", "더 작게", "작게", "음량 내려", "음량 줄여", "음량 낮춰",
            "소리 좀 줄여", "볼륨 좀 줄여", "소리 줄여줘", "볼륨 줄여줘",
            "音量下げて", "音量を下げて", "音量をさげて", "音を小さく", "小さく",
            "ボリューム下げて", "音量ダウン", "音を下げて",
            "volume down", "quieter", "turn it down", "decrease volume", "turn volume down",
            "lower volume", "down volume"
        )

        // 음소거
        add(
            VOLUME_MUTE,
            "음소거", "음소거 모드", "무음", "무음으로", "소리 꺼", "소리 끄기", "음소거 켜",
            "ミュート", "ミュートして", "消音", "消音して", "音を消して",
            "mute", "unmute", "silence", "mute volume", "toggle mute"
        )

        // 뒤로 (0.6.3: "뒤로 가"·"뒤로가기"·"이전 화면"·"전 화면"·"go back"·"戻って" 등을 빠짐없이 잡습니다.
        //         "이전 곡·이전 영상·전 곡·전 영상" 은 위의 MEDIA_PREV(media_previous)로 가고, 화면 이동만 back 입니다.)
        add(
            BACK,
            "뒤로", "뒤로 가", "뒤로가", "뒤로 가줘", "뒤로가줘", "뒤로 가기", "뒤로가기",
            "뒤로 가 주세요", "뒤로가주세요", "뒤로 가세요", "뒤로가세요", "뒤로 가봐", "뒤로가봐", "뒤로 좀",
            "뒤로 돌아가", "뒤로 돌아가줘", "뒤로 돌아가기", "뒤로돌아가", "뒤로돌아가기", "뒤로 돌아가 주세요",
            "이전 화면", "이전화면", "이전 화면으로", "이전화면으로", "이전 화면으로 가", "이전화면으로가",
            "이전 화면으로 가줘", "이전화면으로가줘", "이전 화면으로 돌아가", "이전화면으로돌아가",
            "이전으로", "이전으로 가", "이전으로 돌아가", "이전으로 돌아가줘",
            "전 화면", "전화면",
            "백",
            "戻る", "戻って", "戻ってください", "前に戻る", "前の画面", "前の画面に戻る", "ひとつ戻る", "一個戻る", "バック",
            "back", "go back", "back please", "go back please", "back button", "previous screen"
        )

        // 홈
        add(
            HOME,
            "홈", "홈 화면", "홈 화면으로", "홈으로", "홈으로 가", "처음 화면", "처음 화면으로",
            "바탕 화면", "바탕 화면으로", "메인 화면", "메인 화면으로",
            "ホーム", "ホーム画面", "ホームに戻る", "ホームへ", "ホーム画面に戻る",
            "home", "go home", "home button", "home screen", "main screen"
        )

        // 최근 앱
        add(
            RECENTS,
            "최근 앱", "최근 앱 화면", "최근 앱 열어", "최근 앱 목록", "최근 목록", "앱 전환",
            "실행 중인 앱", "최근에 쓴 앱",
            "最近使ったアプリ", "最近のアプリ", "アプリ一覧", "アプリ切り替え",
            "recents", "recent apps", "recent apps list", "app switcher", "overview"
        )

        // 알림창
        add(
            NOTIFICATIONS,
            "알림창 열어", "알림창", "알림창 보여줘", "알림 열어", "알림 패널", "알림창 열기",
            "알림 내려", "알림창을 열어", "알림 보여줘",
            "通知を開いて", "通知パネル", "通知を出して", "通知", "通知バー",
            "notifications", "notification panel", "open the notifications", "show notifications", "notification"
        )

        // 빠른 설정
        add(
            QUICK_SETTINGS,
            "빠른 설정", "빠른 설정 열어", "빠른 설정 열기", "퀵 패널", "퀵 설정", "퀵 세팅", "상단바",
            "クイック設定", "クイックパネル",
            "quick settings", "quick settings panel", "open quick settings"
        )

        // 0.6.0: 분할 화면
        add(
            SPLIT_SCREEN,
            "분할 화면", "분할화면", "화면 분할", "화면분할", "화면 반으로 나눠", "화면을 반으로 나눠",
            "화면 반으로", "반으로 나눠", "화면 나눠", "화면을 나눠", "화면 둘로 나눠", "화면 두 개로",
            "画面分割", "画面を分割", "画面を半分に", "画面半分に", "分割画面", "画面を二つに",
            "split screen", "split the screen", "split screen mode", "split the screen in half", "screen split"
        )

        // 0.6.0: 화면 캡처(스크린샷)
        add(
            SCREEN_CAPTURE,
            "화면 캡처", "화면캡처", "스크린샷", "스크린 샷", "화면 찍어", "화면을 찍어", "스크린샷 찍어",
            "스크린샷 찍어줘", "화면 저장", "캡처해", "캡처", "스샷", "화면 스크린샷",
            "スクリーンショット", "画面を撮って", "画面キャプチャ", "キャプチャ", "画面保存",
            "screenshot", "screen shot", "screen capture", "take a screenshot", "take screenshot", "capture screen"
        )

        // 0.6.0: 카메라 열기 (앱 열기 문형보다 먼저 잡음)
        add(
            OPEN_CAMERA,
            "카메라 열어", "카메라 켜", "카메라 실행", "카메라", "카메라 켜줘", "카메라 열기",
            "カメラ開いて", "カメラを開いて", "カメラ起動", "カメラ", "カメラつけて",
            "open camera", "camera", "launch camera", "start camera"
        )

        // 0.6.0: 구글 맵(지도) 열기
        add(
            OPEN_MAP,
            "구글 맵 열어", "구글 맵", "구글 지도 열어", "구글 지도", "지도 열어", "지도 켜", "맵 열어",
            "지도", "맵", "구글맵", "구글맵 열어",
            "グーグルマップ開いて", "グーグルマップ", "マップ開いて", "マップを開いて", "地図開いて", "地図を開いて", "地図", "マップ",
            "open google maps", "google maps", "open maps", "open map", "maps", "map"
        )

        // 0.6.0: 클립보드 복사
        add(
            CLIPBOARD_COPY,
            "복사해", "복사", "복사하기", "복사해줘", "클립보드 복사", "복사해 줘",
            "コピーして", "コピー", "コピーする", "クリップボードにコピー",
            "copy", "copy this", "copy text", "copy that"
        )

        // 0.6.0: 클립보드 붙여넣기
        add(
            CLIPBOARD_PASTE,
            "붙여넣어", "붙여넣기", "붙여 넣어", "붙여넣어줘", "붙여넣기 해줘", "붙여", "페이스트",
            "ペーストして", "ペースト", "貼り付け", "貼り付けて", "はりつけ",
            "paste", "paste text", "paste it", "paste here"
        )

        // 0.6.0: 핀치 줌인(확대) — "더 크게" 는 볼륨이라 그대로 두고, 화면·카메라·사진·확대·줌인만 줌으로 보냅니다.
        add(
            ZOOM_IN,
            "줌인", "줌 인", "줌인해", "확대", "확대해", "화면 확대", "카메라 확대", "사진 확대",
            "화면 더 크게", "카메라 더 크게", "사진 더 크게", "화면 크게", "카메라 크게", "사진 크게",
            "ズームイン", "拡大", "拡大して", "画面を拡大", "カメラを大きく", "大きく映して", "大きくして",
            "zoom in", "zoom in please", "camera zoom in", "photo zoom in"
        )

        // 0.6.0: 핀치 줌아웃(축소) — "더 작게" 는 볼륨이라 그대로 둡니다.
        add(
            ZOOM_OUT,
            "줌아웃", "줌 아웃", "줌아웃해", "축소", "축소해", "화면 축소", "카메라 축소", "사진 축소",
            "화면 더 작게", "카메라 더 작게", "사진 더 작게", "화면 작게", "카메라 작게", "사진 작게",
            "ズームアウト", "縮小", "縮小して", "画面を縮小", "カメラを小さく", "小さく映して",
            "zoom out", "zoom out please", "camera zoom out", "photo zoom out"
        )

        return map
    }

    // ------------------------------------------------------------------ 앱 열기 문형

    private data class AppAlias(val app: String, val label: String, val names: List<String>)

    private val APP_ALIASES: List<AppAlias> = listOf(
        AppAlias("youtube", "YouTube", listOf("youtube", "유튜브", "ユーチューブ", "ユウチューブ")),
        AppAlias("youtube music", "YouTube Music", listOf("youtube music", "유튜브 뮤직", "유튜브 음악", "ユーチューブミュージック")),
        AppAlias("카카오톡", "카카오톡", listOf("카톡", "카카오톡", "카카오", "kakao", "kakaotalk")),
        AppAlias("라인", "라인", listOf("라인", "line", "ライン")),
        AppAlias("설정", "설정", listOf("설정", "셋팅", "settings", "setting", "設定", "せってい")),
        AppAlias("크롬", "크롬", listOf("크롬", "chrome", "クローム")),
        AppAlias("카메라", "카메라", listOf("카메라", "camera", "カメラ")),
        AppAlias("다온보이스", "다온보이스", listOf("다온보이스", "daonvoice", "다온", "daon", "ダオンボイス", "ノアボイス", "노아보이스", "noahvoice", "보이스파일럿", "voicepilot")),
        AppAlias("지도", "지도", listOf("지도", "구글 지도", "맵", "maps", "google maps", "マップ", "地図", "グーグルマップ")),
        AppAlias("갤러리", "갤러리", listOf("갤러리", "사진", "photos", "gallery", "ギャラリー", "フォト")),
        AppAlias("시계", "시계", listOf("시계", "clock", "時計")),
        AppAlias("계산기", "계산기", listOf("계산기", "calculator", "電卓")),
        AppAlias("캘린더", "캘린더", listOf("캘린더", "calendar", "カレンダー")),
        AppAlias("인스타그램", "인스타그램", listOf("인스타", "인스타그램", "instagram", "インスタ")),
        AppAlias("뮤직", "뮤직", listOf("뮤직", "음악", "music", "ミュージック")),
        AppAlias("전화", "전화", listOf("전화", "phone", "다이얼러", "電話")),
        AppAlias("메시지", "메시지", listOf("문자", "메시지", "messages", "sms", "メッセージ")),
        AppAlias("네이버", "네이버", listOf("네이버", "naver", "ネイバー")),
        AppAlias("아마존", "Amazon", listOf("아마존", "amazon", "アマゾン")),
        AppAlias("슬랙", "Slack", listOf("슬랙", "slack", "スラック")),
        AppAlias("노션", "Notion", listOf("노션", "notion", "ノーション")),
        AppAlias("텔레그램", "텔레그램", listOf("텔레그램", "telegram", "テレグラム")),
        AppAlias("왓츠앱", "WhatsApp", listOf("왓츠앱", "whatsapp", "ワッツアップ")),
        AppAlias("지메일", "Gmail", listOf("지메일", "gmail", "ジーメール")),
        AppAlias("브라우저", "브라우저", listOf("브라우저", "인터넷", "browser", "ブラウザ")),
        AppAlias("플레이 스토어", "플레이 스토어", listOf("플레이 스토어", "플레이스토어", "play store", "구글 플레이", "google play", "プレイストア")),
        AppAlias("내비게이션", "내비", listOf("내비", "네비", "내비게이션", "ナビ"))
    )

    private val APP_ALIAS_MAP: Map<String, AppAlias> by lazy {
        val m = HashMap<String, AppAlias>()
        for (alias in APP_ALIASES) {
            val appKey = normalize(alias.app)
            if (appKey.isNotEmpty()) m[appKey] = alias
            for (name in alias.names) {
                val key = normalize(name)
                if (key.isNotEmpty()) m[key] = alias
            }
        }
        m
    }

    /** "유튜브 열어" · "카메라 켜" · "設定開いて" 처럼 앱 이름 뒤에 붙는 여는 동사 */
    private val LAUNCH_VERBS_POSTFIX = listOf(
        // 한국어
        "열어", "열기", "열어봐", "켜", "켜봐", "실행", "틀어", "시작", "오픈", "들어가", "런치",
        // 일본어
        "開いて", "ひらいて", "開く", "ひらく", "起動して", "起動", "たちあげて", "立ち上げて",
        "つけて", "オンにして", "スタート"
    )

    /** "open youtube" · "launch youtube" 처럼 앱 이름 앞에 오는 영어 동사 */
    private val LAUNCH_VERBS_PREFIX_EN = listOf("open", "launch", "start", "run")

    /** 앱 이름 뒤에 붙는 조사·꾸밈말 (차례대로 떼어 보며 앱 이름을 찾습니다) */
    private val APP_APPENDIXES = listOf("어플", "アプリ", "앱", "를", "을", "を", "に", "좀", "の")

    /** 0.7.1: "<앱 이름> 홈으로/홈화면/홈" → 그 앱의 alias. (예: "유튜브 홈으로" → youtube) */
    private fun matchAppHome(cores: List<String>): AppAlias? {
        for (c in cores) {
            for (suffix in APP_HOME_SUFFIXES) {
                if (c.length > suffix.length && c.endsWith(suffix)) {
                    val head = c.substring(0, c.length - suffix.length)
                    val alias = lookupAlias(head)
                    if (alias != null) return alias
                }
            }
        }
        return null
    }

    /** 긴 접미사부터 차례로 확인합니다. */
    private val APP_HOME_SUFFIXES = listOf(
        "홈화면으로가", "홈화면으로", "홈으로가", "홈화면", "홈으로", "홈"
    )

    private fun matchLaunchApp(cores: List<String>): AppAlias? {
        for (c in cores) {
            for (verb in LAUNCH_VERBS_POSTFIX) {
                if (c.length > verb.length && c.endsWith(verb)) {
                    val head = c.substring(0, c.length - verb.length)
                    val alias = lookupAlias(head)
                    if (alias != null) return alias
                }
            }
            for (verb in LAUNCH_VERBS_PREFIX_EN) {
                if (c.length > verb.length && c.startsWith(verb)) {
                    val rest = c.substring(verb.length)
                    val alias = lookupAlias(rest)
                    if (alias != null) return alias
                }
            }
        }
        return null
    }

    private fun lookupAlias(rawHead: String): AppAlias? {
        var head = rawHead
        var guard = 0
        while (head.isNotEmpty() && guard < 5) {
            APP_ALIAS_MAP[head]?.let { return it }
            var stripped = false
            for (p in APP_APPENDIXES) {
                if (head.length > p.length && head.endsWith(p)) {
                    head = head.substring(0, head.length - p.length)
                    stripped = true
                    break
                }
            }
            if (!stripped) return null
            guard++
        }
        return null
    }
}

/**
 * 0.7.2: 호출어("다온아"·"다온"·"Daon"·"다온님" …)만 말하고 멈췄을 때 여는 8초 명령 대기 창(무장/arming).
 *
 * Siri/Alexa 처럼 "다온아" → (8초 안에) "유튜브 열어줘" 두 단계로 말해도 바로 실행되게 합니다.
 * 순수 Kotlin — 시간(nowMs)을 인자로 받아 JVM 단위 테스트에서 그대로 검증할 수 있습니다.
 * 실제 시계는 호출하는 쪽(AiRouter·HandsFreeSessionManager)이 SystemClock.uptimeMillis() 를 넘깁니다.
 */
object WakeWordArm {
    /** 호출어 뒤 다음 명령을 기다리는 시간 (ms) */
    const val WINDOW_MS = 8_000L

    @Volatile
    private var armedUntilMs: Long = 0L

    /** 지금부터 WINDOW_MS 동안 다음 말을 받도록 무장하고, 끝나는 시각을 돌려줍니다. */
    fun arm(nowMs: Long): Long {
        armedUntilMs = nowMs + WINDOW_MS
        return armedUntilMs
    }

    /** nowMs 가 무장 창 안인지 */
    fun isArmed(nowMs: Long): Boolean = armedUntilMs > 0L && nowMs < armedUntilMs

    /** 남은 시간(ms). 무장 창 밖이면 0 */
    fun remainingMs(nowMs: Long): Long = if (isArmed(nowMs)) armedUntilMs - nowMs else 0L

    /** 무장 창을 즉시 닫습니다. (명령을 처리했거나 세션이 끝났을 때) */
    fun clear() {
        armedUntilMs = 0L
    }

    /** 무장 창이 끝나는 시각(테스트·디버그용) */
    fun armedUntil(): Long = armedUntilMs
}

