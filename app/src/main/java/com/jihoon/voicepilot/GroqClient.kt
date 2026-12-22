package com.jihoon.voicepilot

import android.os.Handler
import android.os.Looper
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale

/**
 * NoahVoice 0.5.4: Groq REST 클라이언트 (OpenAI 호환 API, 외부 라이브러리 없이 HttpURLConnection 만 사용).
 *
 * - 채팅: POST https://api.groq.com/openai/v1/chat/completions
 *   - GeminiClient 와 같은 시스템 지시문·질문 글자를 그대로 보내고, 응답 JSON 도 GeminiClient.parseReply 로 읽습니다.
 *   - Groq 채팅 모델은 글자 전용이라 스크린샷은 보내지 않고 화면 UI 트리 글자로만 판단합니다.
 * - 받아쓰기: POST https://api.groq.com/openai/v1/audio/transcriptions (멀티파트, whisper-large-v3-turbo)
 *   - Groq 차례에 들어온 음성(WAV)을 글이나 음성으로 바꾼 뒤 채팅으로 넘깁니다.
 * - API 키는 이 기기의 SharedPreferences 에만 저장되고, 여기서는 인자로만 받습니다. (코드에 하드코딩하지 않음)
 */
object GroqClient {

    private const val API_BASE = "https://api.groq.com/openai/v1"
    private const val TEST_TIMEOUT_MS = 12_000
    private const val CONNECT_TIMEOUT_MS = 15_000
    private const val READ_TIMEOUT_MS = 60_000
    private const val TRANSCRIBE_READ_TIMEOUT_MS = 30_000
    // 0.5.5: gpt-oss 같은 추론 모델은 답을 쓰기 전에 reasoning 토큰을 먼저 씁니다.
    // 테스트 핑은 "OK" 한 마디를 받는 데 충분하도록 256, 실제 명령 답변은 여유 있게 4096 토큰을 줍니다.
    private const val TEST_MAX_TOKENS = 256
    private const val MAX_OUTPUT_TOKENS = 4096
    private const val MAX_AUDIO_BYTES = 8 * 1024 * 1024

    /**
     * 0.5.7: Whisper 받아쓰기 힌트(prompt). 자주 쓰는 한국어 앱·명령 단어를 미리 알려 주어
     * 낮은 목소리·배경 소음 속에서도 "유튜브, 일시정지, 아래로 내려, 위로 올려" 같은 말을 정확히 받아쓰게 합니다.
     */
    private const val WHISPER_PROMPT =
        "유튜브, 유튜브 열어, 영상 재생, 재생, 일시정지, 일시 정지, 멈춰, 정지, 계속 재생, 다시 틀어, " +
            "조금만 내려, 조금만 올려, 살짝 내려, 살짝 올려, 광고 빼고, " +
            "아래로 내려, 위로 올려, 스크롤, 전체화면, 다음 영상, 이전 영상, 볼륨 올려, 볼륨 내려, 음소거, " +
            "뒤로, 홈, 알림창, 설정, 카카오톡, 라인. YouTube, play, pause, scroll down, scroll up, " +
            "scroll down a little, scroll up a little, skip the ad."

    private val mainHandler = Handler(Looper.getMainLooper())

    /** 받아쓰기 결과 */
    data class Transcription(
        val ok: Boolean,
        val text: String = "",
        val error: String? = null
    )

    // ------------------------------------------------------------------ 연결 테스트 (비동기)

    /**
     * Groq 연결을 아주 짧은 채팅 요청("Reply with exactly: OK", max_tokens 256)으로 확인합니다.
     * gpt-oss 같은 추론 모델은 reasoning 토큰을 먼저 쓰므로 reasoning_effort low 를 함께 보내고,
     * HTTP 200 과 정상 choices[0].message 가 오면 content 가 비어 있어도 연결 성공으로 봅니다.
     * 왕복 시간(ms)을 재고, 성공/실패를 메인 스레드의 [callback] 으로 돌려줍니다.
     */
    fun testConnection(apiKey: String, model: String, callback: (AiRouter.TestResult) -> Unit) {
        val key = apiKey.trim()
        val cleanModel = model.trim().ifEmpty { GeminiPrefs.DEFAULT_GROQ_MODEL }
        val thread = Thread({
            val result = if (key.isEmpty()) {
                AiRouter.TestResult(false, cleanModel, 0L, error = "missing API key")
            } else {
                ping(key, cleanModel)
            }
            mainHandler.post { callback(result) }
        }, "NoahVoiceGroqTest")
        thread.isDaemon = true
        thread.start()
    }

    private fun buildPingBody(model: String, withReasoningControls: Boolean): ByteArray {
        return JSONObject().apply {
            put("model", model)
            put(
                "messages",
                JSONArray().put(
                    JSONObject()
                        .put("role", "user")
                        .put("content", "Reply with exactly: OK")
                )
            )
            put("max_tokens", TEST_MAX_TOKENS)
            put("temperature", 0)
            // gpt-oss 계열 추론 모델: 추론 토큰을 조금만 쓰도록 낮추고 reasoning 필드는 빼고 받습니다.
            if (withReasoningControls && isGptOss(model)) {
                put("reasoning_effort", "low")
                put("include_reasoning", false)
            }
        }.toString().toByteArray(Charsets.UTF_8)
    }

    private fun isGptOss(model: String): Boolean =
        model.contains("gpt-oss", ignoreCase = true)

    private fun ping(apiKey: String, model: String): AiRouter.TestResult {
        // gpt-oss 모델은 reasoning_effort low 로 먼저 보내고, 혹시 400 이 나면 그 필드를 빼고 한 번 더 시도합니다.
        var withReasoningControls = isGptOss(model)
        var retried = false

        while (true) {
            val body = buildPingBody(model, withReasoningControls)
            val started = System.nanoTime()
            var conn: HttpURLConnection? = null
            try {
                val c = URL("$API_BASE/chat/completions").openConnection() as HttpURLConnection
                conn = c
                c.requestMethod = "POST"
                c.connectTimeout = TEST_TIMEOUT_MS
                c.readTimeout = TEST_TIMEOUT_MS
                c.doOutput = true
                c.setRequestProperty("Authorization", "Bearer $apiKey")
                c.setRequestProperty("Content-Type", "application/json; charset=utf-8")
                c.setRequestProperty("Accept", "application/json")
                c.outputStream.use { out -> out.write(body) }

                val code = c.responseCode
                val stream = if (code in 200..299) c.inputStream else c.errorStream
                val text = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() } ?: ""
                val ms = (System.nanoTime() - started) / 1_000_000L
                if (code !in 200..299) {
                    if (code == 400 && withReasoningControls && !retried) {
                        withReasoningControls = false
                        retried = true
                        continue
                    }
                    return AiRouter.TestResult(false, model, ms, error = describeHttpError(code, text))
                }
                val message = parseAssistantMessage(text)
                if (message == null) {
                    return AiRouter.TestResult(false, model, ms, error = "empty response (HTTP $code)")
                }
                val content = message.content.trim()
                if (content.isNotEmpty()) {
                    return AiRouter.TestResult(true, model, ms, replyText = content)
                }
                // HTTP 200 이고 choices[0].message 가 정상적으로 왔다면(추론 모델이 토큰을 reasoning 에 쓴 경우 등)
                // 내용이 비어 있어도 연결 자체는 성공으로 처리합니다.
                return AiRouter.TestResult(true, model, ms, replyText = "OK")
            } catch (e: IOException) {
                val ms = (System.nanoTime() - started) / 1_000_000L
                return AiRouter.TestResult(false, model, ms, error = describeIoError(e, TEST_TIMEOUT_MS))
            } catch (e: Exception) {
                val ms = (System.nanoTime() - started) / 1_000_000L
                return AiRouter.TestResult(false, model, ms, error = e.message ?: e.javaClass.simpleName)
            } finally {
                try {
                    conn?.disconnect()
                } catch (e: Exception) {
                    // 연결 해제 실패는 무시합니다.
                }
            }
        }
    }

    // ------------------------------------------------------------------ 채팅 (동기, 백그라운드 스레드에서 호출)

    /** GeminiClient.Query 를 Groq 채팅(OpenAI 호환)으로 보내고 GeminiClient.Reply 로 돌려줍니다. */
    fun chatSync(query: GeminiClient.Query, apiKey: String, model: String): GeminiClient.Reply {
        val key = apiKey.trim()
        if (key.isEmpty()) return GeminiClient.Reply(false, error = "missing Groq API key")
        val cleanModel = model.trim().ifEmpty { GeminiPrefs.DEFAULT_GROQ_MODEL }

        // Groq 채팅 모델은 글자 전용이라 스크린샷·오디오는 빼고 글자(UI 트리 + 질문/받아쓴 말)만 보냅니다.
        val textOnlyQuery = query.copy(audioWav = null, screenshotJpeg = null)
        val system = GeminiClient.buildSystemInstructionFor(textOnlyQuery) + GROQ_TEXT_ONLY_NOTE
        val user = GeminiClient.buildPromptTextFor(textOnlyQuery)

        val body = JSONObject().apply {
            put("model", cleanModel)
            put(
                "messages",
                JSONArray()
                    .put(JSONObject().put("role", "system").put("content", system))
                    .put(JSONObject().put("role", "user").put("content", user))
            )
            put("temperature", 0.2)
            put("max_tokens", MAX_OUTPUT_TOKENS)
            // gpt-oss 계열 추론 모델은 생각 토큰이 답을 잡아먹지 않도록 낮은 추론 강도로 요청합니다.
            if (isGptOss(cleanModel)) {
                put("reasoning_effort", "low")
                put("include_reasoning", false)
            }
        }.toString().toByteArray(Charsets.UTF_8)

        var conn: HttpURLConnection? = null
        try {
            val c = URL("$API_BASE/chat/completions").openConnection() as HttpURLConnection
            conn = c
            c.requestMethod = "POST"
            c.connectTimeout = CONNECT_TIMEOUT_MS
            c.readTimeout = READ_TIMEOUT_MS
            c.doOutput = true
            c.setRequestProperty("Authorization", "Bearer $key")
            c.setRequestProperty("Content-Type", "application/json; charset=utf-8")
            c.setRequestProperty("Accept", "application/json")
            c.outputStream.use { out -> out.write(body) }

            val code = c.responseCode
            val stream = if (code in 200..299) c.inputStream else c.errorStream
            val text = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() } ?: ""
            if (code !in 200..299) {
                return GeminiClient.Reply(false, error = describeHttpError(code, text))
            }
            if (text.isBlank()) {
                return GeminiClient.Reply(false, error = "empty response (HTTP $code)")
            }
            val message = parseAssistantMessage(text)
                ?: return GeminiClient.Reply(false, error = "empty response (HTTP $code)")
            val content = message.content.trim()
            if (content.isEmpty()) {
                val reason = when {
                    message.reasoning.isNotBlank() -> "reasoning only"
                    message.finishReason.isNotBlank() -> "finish=${message.finishReason}"
                    else -> "no content"
                }
                return GeminiClient.Reply(false, error = "empty Groq reply ($reason)")
            }
            return GeminiClient.parseReply(content)
        } catch (e: IOException) {
            return GeminiClient.Reply(false, error = describeIoError(e, READ_TIMEOUT_MS))
        } catch (e: Exception) {
            return GeminiClient.Reply(false, error = e.message ?: e.javaClass.simpleName)
        } finally {
            try {
                conn?.disconnect()
            } catch (e: Exception) {
                // 연결 해제 실패는 무시합니다.
            }
        }
    }

    // ------------------------------------------------------------------ 받아쓰기 (Whisper, 동기)

    /**
     * Groq Whisper 로 WAV 음성을 받아씁니다.
     * 멀티파트(form-data)로 model·response_format·file 을 보냅니다.
     */
    fun transcribe(apiKey: String, wav: ByteArray, model: String = GeminiPrefs.GROQ_WHISPER_MODEL): Transcription {
        val key = apiKey.trim()
        if (key.isEmpty()) return Transcription(false, error = "missing Groq API key")
        if (wav.isEmpty()) return Transcription(false, error = "empty audio")
        if (wav.size > MAX_AUDIO_BYTES) return Transcription(false, error = "audio too large (${wav.size / 1024} KB)")

        val boundary = "----NoahVoiceBoundary" + System.currentTimeMillis()
        val multipart = buildTranscriptionBody(boundary, model, wav)

        var conn: HttpURLConnection? = null
        try {
            val c = URL("$API_BASE/audio/transcriptions").openConnection() as HttpURLConnection
            conn = c
            c.requestMethod = "POST"
            c.connectTimeout = CONNECT_TIMEOUT_MS
            c.readTimeout = TRANSCRIBE_READ_TIMEOUT_MS
            c.doOutput = true
            c.setRequestProperty("Authorization", "Bearer $key")
            c.setRequestProperty("Content-Type", "multipart/form-data; boundary=$boundary")
            c.setRequestProperty("Accept", "application/json")
            c.outputStream.use { out -> out.write(multipart) }

            val code = c.responseCode
            val stream = if (code in 200..299) c.inputStream else c.errorStream
            val text = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() } ?: ""
            if (code !in 200..299) {
                return Transcription(false, error = describeHttpError(code, text))
            }
            val transcript = try {
                JSONObject(text).optString("text", "").trim()
            } catch (e: Exception) {
                ""
            }
            if (transcript.isEmpty()) return Transcription(false, error = "empty transcript")
            return Transcription(true, text = transcript)
        } catch (e: IOException) {
            return Transcription(false, error = describeIoError(e, TRANSCRIBE_READ_TIMEOUT_MS))
        } catch (e: Exception) {
            return Transcription(false, error = e.message ?: e.javaClass.simpleName)
        } finally {
            try {
                conn?.disconnect()
            } catch (e: Exception) {
                // 연결 해제 실패는 무시합니다.
            }
        }
    }

    private fun buildTranscriptionBody(boundary: String, model: String, wav: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        fun partHeader(name: String) {
            out.write("--$boundary\r\n".toByteArray(Charsets.UTF_8))
            out.write("Content-Disposition: form-data; name=\"$name\"\r\n\r\n".toByteArray(Charsets.UTF_8))
        }
        partHeader("model")
        out.write(model.toByteArray(Charsets.UTF_8))
        out.write("\r\n".toByteArray(Charsets.UTF_8))
        partHeader("response_format")
        out.write("json".toByteArray(Charsets.UTF_8))
        out.write("\r\n".toByteArray(Charsets.UTF_8))
        // 0.5.7: Whisper 에게 자주 쓰는 한국어 앱·명령 단어를 미리 알려 주어 작은 목소리에서도 받아쓰기 정확도를 높입니다.
        partHeader("prompt")
        out.write(WHISPER_PROMPT.toByteArray(Charsets.UTF_8))
        out.write("\r\n".toByteArray(Charsets.UTF_8))
        out.write("--$boundary\r\n".toByteArray(Charsets.UTF_8))
        out.write("Content-Disposition: form-data; name=\"file\"; filename=\"audio.wav\"\r\n".toByteArray(Charsets.UTF_8))
        out.write("Content-Type: audio/wav\r\n\r\n".toByteArray(Charsets.UTF_8))
        out.write(wav)
        out.write("\r\n".toByteArray(Charsets.UTF_8))
        out.write("--$boundary--\r\n".toByteArray(Charsets.UTF_8))
        return out.toByteArray()
    }

    // ------------------------------------------------------------------ 응답 도우미

    /** OpenAI 호환 응답의 choices[0] 에서 꺼낸 내용. */
    private data class GroqAssistantMessage(
        val content: String,
        val reasoning: String,
        val finishReason: String
    )

    /**
     * OpenAI 호환 응답 choices[0].message 를 꺼냅니다.
     * content 와 reasoning 은 추론 모델(gpt-oss)에서 content 가 비고 reasoning 만 오는 경우가 있어 함께 읽습니다.
     * choices 배열이나 message 객체가 없으면 null 을 돌려줍니다.
     */
    private fun parseAssistantMessage(responseText: String): GroqAssistantMessage? {
        return try {
            val root = JSONObject(responseText)
            val choice = root.optJSONArray("choices")?.optJSONObject(0) ?: return null
            val msg = choice.optJSONObject("message") ?: return null
            fun field(name: String): String {
                val value = msg.optString(name, "")
                return if (value == "null") "" else value
            }
            GroqAssistantMessage(
                content = field("content"),
                reasoning = field("reasoning"),
                finishReason = choice.optString("finish_reason", "").let { if (it == "null") "" else it }
            )
        } catch (e: Exception) {
            null
        }
    }

    private fun describeHttpError(code: Int, responseText: String): String {
        val message = try {
            val obj = JSONObject(responseText)
            val err = obj.optJSONObject("error")
            val msg = err?.optString("message", "")?.trim().orEmpty()
            when {
                msg.isNotEmpty() -> msg
                else -> responseText.take(200)
            }
        } catch (e: Exception) {
            responseText.take(200)
        }
        val short = message.ifBlank { "HTTP $code" }
        return "HTTP $code · $short"
    }

    private fun describeIoError(e: IOException, timeoutMs: Int): String {
        val name = e.javaClass.simpleName
        if (name.contains("Timeout", ignoreCase = true)) {
            return "timeout (${timeoutMs / 1000}s)"
        }
        val detail = e.message?.takeIf { it.isNotBlank() }
        return if (detail != null) "$name: $detail" else name
    }

    private val GROQ_TEXT_ONLY_NOTE =
        "\n\nYou are answering through Groq (text-only). No screenshot is attached; rely on the screen UI tree text above " +
            "and use click_pct (0..1000 normalized coordinates) or click_text when a label is listed in the UI tree.\n" +
            "0.5.7 Korean/English/Japanese command calibration (follow strictly):\n" +
            "- Korean scroll direction means the CONTENT the user wants to see. \"아래로 내려\", \"밑으로 내려\", \"아래로 스크롤\", \"내려줘\", \"더 아래\" → {\"type\":\"scroll_down\"}. " +
            "\"위로 올려\", \"위쪽으로 올려\", \"위로 스크롤\", \"올려줘\", \"맨 위로\", \"이전 내용\" → {\"type\":\"scroll_up\"}. " +
            "\"scroll down\" → scroll_down, \"scroll up\" → scroll_up, \"下にスクロール\" → scroll_down, \"上にスクロール\" → scroll_up.\n" +
            "- Compound YouTube commands need two turns: \"유튜브 열어서 아래로 내려\" → turn 1 {\"actions\":[{\"type\":\"launch_app\",\"app\":\"youtube\"}],\"continue_loop\":true}; " +
            "turn 2 (after the fresh screen) {\"actions\":[{\"type\":\"scroll_down\"}],\"continue_loop\":false,\"speech\":\"유튜브에서 아래로 내렸어요.\"}. " +
            "Always carry out every part of a compound command, never only the first part.\n" +
            "- YouTube play/pause: prefer {\"type\":\"media_pause\"} for \"일시정지\", \"일시 정지\", \"멈춰\", \"영상 멈춰\", \"정지해\", \"pause\" and {\"type\":\"media_play\"} for \"재생해\", \"틀어줘\", \"계속 재생\", \"play\" directly — they work whether YouTube is fullscreen, in the background, or the screen is off. " +
            "Only if the video keeps playing, tap the video center with {\"type\":\"click_pct\",\"x_pct\":500,\"y_pct\":400} and \"continue_loop\":true, then click the visible pause button (\"일시정지\" / \"Pause\") or the fullscreen button on the next turn.\n" +
            "- \"일시정지\", \"멈춰\", \"정지해\", \"pause\" must NEVER set \"stop\": true. \"stop\" is only for ending hands-free mode (\"핸즈프리 종료\", \"노아보이스 꺼\").\n" +
            "0.5.8 small scroll: \"조금만 아래로 내려\", \"조금만 내려\", \"살짝 내려\", \"조금 아래로\", \"조금 더 내려\", \"조금만 스크롤\", \"scroll down a little\", \"scroll down slightly\", \"少し下に\", \"ちょっと下\" → {\"type\":\"scroll_down_small\"}; " +
            "\"조금만 위로 올려\", \"조금만 올려\", \"살짝 올려\", \"조금 위로\", \"조금 더 올려\", \"scroll up a little\", \"scroll up slightly\", \"少し上に\", \"ちょっと上\" → {\"type\":\"scroll_up_small\"}. " +
            "Plain \"아래로 내려\"/\"위로 올려\" stay scroll_down/scroll_up. {\"type\":\"scroll_down\",\"amount\":\"small\"} is also accepted.\n" +
            "0.5.8 YouTube ads — ALWAYS SKIP ADS: when asked to click, play or open a video, NEVER click a sponsored item. In the UI tree every line ending with [AD-SKIP] is a YouTube sponsored ad. Also treat anything labeled \"광고\", \"스폰서\", \"Sponsored\", \"Ad\", \"AD\", \"PR\", \"プロモーション\", \"広告\", \"지금 설치\", \"더 알아보기\", \"Install\", \"Shop now\", \"Learn more\", \"구매하기\", \"Visit advertiser\", \"앱 설치\" or an ad-badge card (no view count, no duration) as an ad. " +
            "Pick the FIRST organic video (channel name + view count/upload time + duration badge like 12:34) and use click_pct or click_text on it (its title/bounds center). " +
            "If the top of the screen shows only ads before any organic video, run {\"actions\":[{\"type\":\"scroll_down_small\"}],\"continue_loop\":true} first, then on the fresh screen click the first organic video. " +
            "Only click an ad if the user explicitly asks for the ad/sponsor by name."
}
