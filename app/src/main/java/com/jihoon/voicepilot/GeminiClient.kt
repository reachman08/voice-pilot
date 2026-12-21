package com.jihoon.voicepilot

import android.os.Handler
import android.os.Looper
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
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
    private const val MAX_OUTPUT_TOKENS = 800
    private const val MAX_AUDIO_BYTES = 8 * 1024 * 1024

    /** Gemini 에 보낼 질문 한 건 */
    data class Query(
        val apiKey: String,
        val model: String,
        val questionText: String? = null,
        val audioWav: ByteArray? = null,
        val screenshotJpeg: ByteArray? = null,
        val uiTree: String? = null
    )

    /** Gemini 가 돌려준 (정제된) 대답 */
    data class Reply(
        val ok: Boolean,
        val lang: String = "",
        val speech: String = "",
        val actionJson: String? = null,
        val error: String? = null,
        /** 4단계: 사용자가 한 말의 받아쓰기 (핸즈프리 정지 명령 감지용) */
        val heard: String = "",
        /** 4단계: 사용자가 핸즈프리를 그만하라고 말했는지 */
        val stop: Boolean = false
    )

    private val mainHandler = Handler(Looper.getMainLooper())

    /** 시스템 프롬프트: 짧고 친절하게, 질문과 같은 언어로, 반드시 JSON 하나로 답하게 합니다. */
    private const val SYSTEM_PROMPT =
        "You are VoicePilot, a friendly voice assistant that helps the user operate their Android phone.\n" +
            "You receive: (1) the user's question — either an audio recording or typed text — which may be Korean, " +
            "Japanese, English, or a mix of languages; understand the audio directly in whatever language is spoken, " +
            "(2) optionally a screenshot of the phone's current screen, and (3) a text dump of the current screen's " +
            "accessibility UI tree (buttons, text, clickable elements and their pixel bounds).\n\n" +
            "Answer in the SAME language as the user's question, briefly (1 to 3 short sentences), kindly, and in " +
            "simple words. Use the screenshot and the UI tree to understand what is on the screen and where things are. " +
            "The user hears your answer through text-to-speech, so write natural spoken language without markdown, " +
            "lists, emoji or URLs.\n\n" +
            "Respond with ONLY one JSON object, exactly in this shape:\n" +
            "{\"lang\":\"ko|ja|en|...\",\"speech\":\"short answer to read aloud\",\"action\":null," +
            "\"heard\":\"the user's words transcribed verbatim\",\"stop\":false}\n\n" +
            "When the user clearly asks you to do ONE thing on the phone right now, put that action in \"action\". " +
            "Otherwise \"action\" must be null. Allowed action objects (at most one):\n" +
            "- {\"type\":\"click\",\"x\":<pixel x>,\"y\":<pixel y>}  (tap at the center of a UI element from the UI tree)\n" +
            "- {\"type\":\"scroll_down\"}  = show the content FURTHER DOWN the page (scroll towards the bottom of the page; " +
            "e.g. \"아래로 내려줘\", \"밑으로 내려\", \"다음 내용\", \"scroll down\", \"下にスクロール\").\n" +
            "- {\"type\":\"scroll_up\"}  = show the content FURTHER UP the page (scroll towards the top of the page; " +
            "e.g. \"위로 올려줘\", \"위쪽으로 올라가\", \"이전 내용\", \"scroll up\", \"上にスクロール\").\n" +
            "- {\"type\":\"type\",\"text\":\"<text to type into the focused text field>\"}\n" +
            "- {\"type\":\"back\"}  or  {\"type\":\"home\"}\n" +
            "- {\"type\":\"launch_app\",\"app\":\"<app name or package name>\"}\n" +
            "- {\"type\":\"swipe\",\"x1\":..,\"y1\":..,\"x2\":..,\"y2\":..,\"duration_ms\":300}\n" +
            // 4.3: 화면이 꺼져 있거나 잠금 상태에서도 OS 수준(미디어 키·음량 API)으로 바로 동작하는 액션들
            "- Media playback controls (these use OS-level media keys, so they work even while the screen is off or " +
            "locked — never try to tap a play button for these):\n" +
            "  {\"type\":\"media_play\"}  = start or resume playback of the current video/music (e.g. \"재생해\", \"다시 틀어\", " +
            "\"이어서 재생\", \"틀어줘\", \"play\", \"resume\", \"再生して\", \"続きを再生\").\n" +
            "  {\"type\":\"media_pause\"}  = pause playback (e.g. \"일시정지\", \"일시 정지\", \"멈춰\", \"pause\", \"一時停止\"). " +
            "\"일시정지\" / \"멈춰\" / \"pause\" mean media_pause, NOT stopping hands-free mode.\n" +
            "  {\"type\":\"media_toggle\"}  = toggle play/pause when the user says \"재생\", \"재생 멈춰\" ambiguously or " +
            "\"play or pause\", \"再生／一時停止\".\n" +
            "  {\"type\":\"media_next\"}  = next track / next video (e.g. \"다음 곡\", \"다음 영상\", \"다음 거\", \"넥스트\", " +
            "\"next\", \"skip\", \"次の曲\", \"次の動画\").\n" +
            "  {\"type\":\"media_previous\"}  = previous track / previous video (e.g. \"이전 곡\", \"이전 영상\", \"previous\", " +
            "\"前の曲\", \"前の動画\").\n" +
            "- Media volume controls (STREAM_MUSIC, also work while the screen is off or locked):\n" +
            "  {\"type\":\"volume_up\"}  = raise media volume (e.g. \"소리 키워\", \"소리 올려\", \"볼륨 올려\", \"더 크게\", " +
            "\"louder\", \"volume up\", \"音量を上げて\").\n" +
            "  {\"type\":\"volume_down\"}  = lower media volume (e.g. \"소리 줄여\", \"소리 내려\", \"볼륨 내려\", \"더 작게\", " +
            "\"quieter\", \"volume down\", \"音量を下げて\").\n" +
            "  {\"type\":\"volume_mute\"}  = mute or unmute media sound (e.g. \"음소거\", \"무음\", \"소리 꺼\", \"mute\", " +
            "\"ミュート\").\n" +
            "Scroll direction always means the part of the CONTENT the user wants to see, NOT the direction the finger " +
            "moves. In Korean and Japanese, \"화면 위로 올려줘\" / \"위로 올려줘\" / \"위쪽으로 올라가\" / \"이전 내용\" and " +
            "\"上にスクロール\" / \"上を見せて\" mean show the content FURTHER UP the page → {\"type\":\"scroll_up\"}. " +
            "Never interpret \"위로 올려줘\" as pushing the finger up (which would scroll down). Likewise \"아래로 내려줘\" / " +
            "\"밑으로 내려\" / \"다음 내용\" and \"下にスクロール\" / \"下を見せて\" → {\"type\":\"scroll_down\"}.\n" +
            "Only include an action when the user explicitly wants it done (e.g. \"tap it\", \"scroll down\", " +
            "\"open YouTube\", \"type hello\", \"go back\"). Never invent an action. If you cannot tell the answer, " +
            "say so briefly in \"speech\" with \"action\": null.\n" +
            "\"lang\" is the ISO language code of your answer (for example ko, ja, en).\n" +
            "\"heard\" is a verbatim transcription of what the user actually said in the audio, in its original language " +
            "(empty string if there is no audio). \"stop\" must be true ONLY when the user is telling the assistant to " +
            "stop or quit hands-free mode (for example: 그만, 스톱, 중지, 종료, stop, ストップ, やめて, 止めて). " +
            "Do NOT set \"stop\" to true for media playback commands such as 일시정지, 멈춰, pause, 一時停止 — " +
            "use media_pause or media_toggle for those. Otherwise \"stop\" must be false. When \"stop\" is true, " +
            "set \"action\" to null and give a very short goodbye in \"speech\"."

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
        val model = normalizeModel(query.model)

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
                JSONObject().put("parts", JSONArray().put(JSONObject().put("text", buildSystemInstruction())))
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

        val encodedModel = URLEncoder.encode(model, "UTF-8").replace("+", "%20")
        val encodedKey = URLEncoder.encode(apiKey, "UTF-8").replace("+", "%20")
        val url = URL("$API_BASE$encodedModel:generateContent?key=$encodedKey")

        val connection = url.openConnection() as HttpURLConnection
        try {
            connection.requestMethod = "POST"
            connection.connectTimeout = CONNECT_TIMEOUT_MS
            connection.readTimeout = READ_TIMEOUT_MS
            connection.doOutput = true
            connection.setRequestProperty("Content-Type", "application/json; charset=utf-8")
            connection.setRequestProperty("Accept", "application/json")

            val payload = body.toString().toByteArray(Charsets.UTF_8)
            connection.outputStream.use { out -> out.write(payload) }

            val code = connection.responseCode
            val stream = if (code in 200..299) connection.inputStream else connection.errorStream
            val responseText = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() } ?: ""

            if (code !in 200..299) {
                return Reply(false, error = describeHttpError(code, responseText))
            }
            if (responseText.isBlank()) {
                return Reply(false, error = "empty response (HTTP $code)")
            }

            val modelText = extractCandidateText(responseText)
                ?: return Reply(false, error = describeEmptyCandidate(responseText))
            if (modelText.isBlank()) {
                return Reply(false, error = "empty model reply")
            }
            return parseReply(modelText)
        } finally {
            try {
                connection.disconnect()
            } catch (e: Exception) {
                // 연결 해제 실패는 무시합니다.
            }
        }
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
    private fun buildSystemInstruction(): String {
        val sb = StringBuilder(SYSTEM_PROMPT)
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
        return sb.toString()
    }

    private fun buildPromptText(query: Query): String {
        val sb = StringBuilder()
        val hasAudio = query.audioWav != null && query.audioWav.isNotEmpty()
        when {
            hasAudio -> {
                sb.append("The attached audio is the user's spoken question. Listen to it directly ")
                sb.append("(it may be Korean, Japanese, English, or mixed) and answer it.")
                val typed = query.questionText?.trim().orEmpty()
                if (typed.isNotEmpty()) sb.append("\nAdditional typed context: ").append(typed)
            }
            else -> {
                sb.append("User question (text): ")
                sb.append(query.questionText?.trim().orEmpty())
            }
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

    // ------------------------------------------------------------------ 방어적 파싱

    /**
     * Gemini 의 답변 글자(JSON 이어야 함)를 [Reply] 로 바꿉니다.
     * ```json ... ``` 백틱, 앞뒤 잡음, 빠진 필드에서도 최대한 살아남습니다.
     */
    fun parseReply(modelText: String): Reply {
        val obj = extractJsonObject(modelText)
            ?: return Reply(
                ok = true,
                lang = "",
                speech = stripFences(modelText).ifEmpty { modelText.trim() },
                actionJson = null
            )

        val lang = obj.optString("lang", "").trim().lowercase(Locale.ROOT)
            .let { it.substringBefore('-').substringBefore('_') }

        var speech = obj.optString("speech", "").trim()
        if (speech == "null") speech = ""
        if (speech.isEmpty()) speech = obj.optString("answer", "").trim()
        if (speech == "null") speech = ""
        if (speech.isEmpty()) speech = obj.optString("text", "").trim()
        if (speech.isEmpty()) speech = obj.optString("message", "").trim()
        if (speech == "null") speech = ""

        val actionJson = extractAction(obj)
        var heard = obj.optString("heard", "").trim()
        if (heard == "null") heard = ""
        val stop = obj.optBoolean("stop", false) || obj.optString("stop", "").trim().equals("true", ignoreCase = true)
        return Reply(
            ok = true,
            lang = lang,
            speech = speech,
            actionJson = actionJson,
            heard = heard,
            stop = stop
        )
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
    fun formatWithHeard(heard: String?, answer: String?): String {
        val said = heard?.trim().orEmpty()
        val body = answer?.trim().orEmpty()
        return when {
            said.isEmpty() -> body
            body.isEmpty() -> "🗣️ \"$said\""
            else -> "🗣️ \"$said\"\n$body"
        }
    }
}
