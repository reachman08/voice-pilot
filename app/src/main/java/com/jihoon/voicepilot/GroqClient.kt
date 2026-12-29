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
    // 0.6.4: 응답속도 ↑ — 연결은 8초, 받아쓰기는 연결 5초·읽기 15초로 짧게 끊어 빠르게 실패/폴백합니다.
    private const val CONNECT_TIMEOUT_MS = 8_000
    private const val READ_TIMEOUT_MS = 60_000
    private const val TRANSCRIBE_CONNECT_TIMEOUT_MS = 5_000
    private const val TRANSCRIBE_READ_TIMEOUT_MS = 15_000
    // 0.5.5: gpt-oss 같은 추론 모델은 답을 쓰기 전에 reasoning 토큰을 먼저 씁니다.
    // 테스트 핑은 "OK" 한 마디를 받는 데 충분하도록 256, 실제 명령 답변은 여유 있게 4096 토큰을 줍니다.
    private const val TEST_MAX_TOKENS = 256
    private const val MAX_OUTPUT_TOKENS = 4096
    private const val MAX_AUDIO_BYTES = 8 * 1024 * 1024

    /**
     * 0.5.7: Whisper 받아쓰기 힌트(prompt). 자주 쓰는 한국어 앱·명령 단어를 미리 알려 주어
     * 낮은 목소리·배경 소음 속에서도 "유튜브, 일시정지, 아래로 내려, 위로 올려" 같은 말을 정확히 받아쓰게 합니다.
     * 0.6.0: 명령 언어가 auto 면 어떤 언어로 말해도 그 언어 그대로 받아쓰도록 중립 다국어 힌트를 씁니다.
     *        (한국어 힌트를 늘 보내면 Whisper 가 일본어·영어·중국어 발화까지 한국어로 바꿔 적는 경향이 있었습니다.)
     *        ko/ja/en 을 고른 경우에는 그 언어에 맞는 힌트를 보강합니다.
     */
    private const val WHISPER_PROMPT_KO =
        // 0.7.1: 호출어 '다온' 계열과 짧은 한국어 명령을 힌트에 넣어 "다온/다온아/다온보이스" 오인식을 줄입니다.
        "다온, 다온아, 다온보이스, 다온님, 헤이 다온, 오케이 다온, " +
            "유튜브, 유튜브 열어, 유튜브 열어줘, 유튜브 홈으로, 홈으로, 영상 재생, 재생, 일시정지, 일시 정지, 멈춰, 정지, 계속 재생, 다시 틀어, " +
            "다음, 이전, 다음 곡, 다음 영상, 이전 곡, 이전 영상, 열기, 꺼, 끄기, 켜기, " +
            "조금만 내려, 조금만 올려, 살짝 내려, 살짝 올려, 광고 빼고, " +
            "아래로 내려, 위로 올려, 위로, 아래로, 스크롤, 전체화면, 다음 노래, 이전 노래, 넘겨, " +
            "볼륨 올려, 볼륨 내려, 음소거, " +
            "뒤로, 뒤로 가, 뒤로가, 뒤로가기, 뒤로 가기, 뒤로 돌아가, 이전 화면, 전 화면, " +
            "홈, 알림창, 설정, 카카오톡, 라인, " +
            "카메라 열어, 사진 찍어, 분할 화면, 화면 캡처, 복사해, 붙여넣어, " +
            "맛집이야, 맛집인지 확인해줘, 간판 무슨 뜻이야, 보정해줘, 필름 느낌, 자막 추가, 여기 잘라줘."

    private const val WHISPER_PROMPT_JA =
        "ダオン、ダオンさん、ダオンボイス、다온, ユーチューブ, ホームに戻って, 再生, 一時停止, 止めて, 少し下に, 少し上に, スクロール, 全画面, " +
            "次の動画, 前の動画, 次の曲, 前の曲, 音量を上げて, 音量を下げて, ミュート, " +
            "戻って, 戻る, 前の画面, ひとつ戻る, ホーム, 通知, 設定, " +
            "カメラ開いて, 写真を撮って, 画面分割, スクリーンショット, コピーして, 貼り付けて, " +
            "この店は人気, 看板, 補正して, フィルム風, 字幕を追加, ここで切って."

    private const val WHISPER_PROMPT_EN =
        "YouTube, play, pause, scroll down, scroll up, scroll down a little, scroll up a little, skip the ad, " +
            "fullscreen, next video, next song, previous video, previous song, " +
            "volume up, volume down, mute, back, go back, home, notifications, " +
            "settings, open camera, take a photo, split screen, screenshot, copy, paste, " +
            "is this restaurant good, read the sign, edit photo, film look, add caption, cut here."

    private const val WHISPER_PROMPT_AUTO =
        "Transcribe exactly what is spoken, word for word, in whatever language it is — Korean, Japanese, English, " +
            "Chinese, Spanish, French, German, etc. — and NEVER translate or change the language. " +
            "Wake words and common voice commands in any language: 다온, 다온아, 다온보이스, ダオン, ダオンボイス, Daon, DaonVoice, " +
            "YouTube, play, pause, scroll down, scroll up, back, go back, home, " +
            "next song, previous song, " +
            "일시정지, 재생, 멈춰, 다음, 이전, 꺼, 켜, 열기, 아래로 내려, 위로 올려, 뒤로 가, 뒤로가기, 이전 화면, 다음 곡, 이전 곡, 홈으로, 유튜브 홈으로, 유튜브 열어줘, " +
            "再生, 一時停止, 少し下に, 戻って, 前の曲, 次の曲, open camera, 카메라 열어, " +
            "split screen, 분할 화면, screenshot, 화면 캡처, 맛집, 人気, sign, 看板, edit photo, caption, subtitle."

    private fun whisperPrompt(languageHint: String): String = when (normalizeLanguageHint(languageHint)) {
        "ko" -> WHISPER_PROMPT_KO
        "ja" -> WHISPER_PROMPT_JA
        "en" -> WHISPER_PROMPT_EN
        else -> WHISPER_PROMPT_AUTO
    }

    /** "ko"/"ja"/"en" 처럼 명시 언어만 힌트로 인정합니다. 그 밖(빈값·auto)은 빈 문자열 → Whisper 자동 감지. */
    private fun normalizeLanguageHint(languageHint: String): String {
        val code = languageHint.trim().lowercase(Locale.ROOT).substringBefore('-').substringBefore('_')
        return when (code) {
            GeminiPrefs.LANG_KO, GeminiPrefs.LANG_JA, GeminiPrefs.LANG_EN -> code
            else -> ""
        }
    }

    private val mainHandler = Handler(Looper.getMainLooper())

    /** 받아쓰기 결과. 0.6.0: 감지된 발화 언어(language, ISO 코드)와 HTTP 코드(httpCode)를 함께 돌려줍니다. */
    data class Transcription(
        val ok: Boolean,
        val text: String = "",
        val error: String? = null,
        val language: String = "",
        val httpCode: Int = 0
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
        }, "DaonVoiceGroqTest")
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
     * 멀티파트(form-data)로 model·response_format·prompt·(명시 언어일 때만) language·file 을 보냅니다.
     * 0.6.0: languageHint 가 비어 있으면(명령 언어 auto) language 필드를 아예 보내지 않아
     *        Whisper 가 한국어·일본어·영어·중국어·스페인어 등 어떤 언어든 자동 감지해 그 언어 그대로 받아씁니다.
     *        response_format=verbose_json 으로 받아 감지된 언어(language)도 함께 돌려줍니다.
     *        (verbose_json 이 거부되면 HTTP 400 일 때만 기본 json 으로 한 번 더 시도합니다.)
     */
    fun transcribe(
        apiKey: String,
        wav: ByteArray,
        model: String = GeminiPrefs.GROQ_WHISPER_MODEL,
        languageHint: String = ""
    ): Transcription {
        val key = apiKey.trim()
        if (key.isEmpty()) return Transcription(false, error = "missing Groq API key")
        if (wav.isEmpty()) return Transcription(false, error = "empty audio")
        if (wav.size > MAX_AUDIO_BYTES) return Transcription(false, error = "audio too large (${wav.size / 1024} KB)")
        val hint = normalizeLanguageHint(languageHint)
        val verbose = transcribeOnce(key, wav, model, hint, verbose = true)
        if (verbose.ok || verbose.httpCode != 400) return verbose
        return transcribeOnce(key, wav, model, hint, verbose = false)
    }

    /** Whisper 요청 한 번 (verbose=true 면 verbose_json + 감지 언어 포함, false 면 json). */
    private fun transcribeOnce(
        key: String,
        wav: ByteArray,
        model: String,
        hint: String,
        verbose: Boolean
    ): Transcription {
        val boundary = "----DaonVoiceBoundary" + System.currentTimeMillis()
        val multipart = buildTranscriptionBody(
            boundary = boundary,
            model = model,
            wav = wav,
            prompt = whisperPrompt(hint),
            language = hint,
            responseFormat = if (verbose) "verbose_json" else "json"
        )

        var conn: HttpURLConnection? = null
        try {
            val c = URL("$API_BASE/audio/transcriptions").openConnection() as HttpURLConnection
            conn = c
            c.requestMethod = "POST"
            c.connectTimeout = TRANSCRIBE_CONNECT_TIMEOUT_MS
            c.readTimeout = TRANSCRIBE_READ_TIMEOUT_MS
            c.useCaches = false
            c.doOutput = true
            c.setRequestProperty("Authorization", "Bearer $key")
            c.setRequestProperty("Content-Type", "multipart/form-data; boundary=$boundary")
            c.setRequestProperty("Accept", "application/json")
            c.outputStream.use { out -> out.write(multipart) }

            val code = c.responseCode
            val stream = if (code in 200..299) c.inputStream else c.errorStream
            val text = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() } ?: ""
            if (code !in 200..299) {
                return Transcription(false, error = describeHttpError(code, text), httpCode = code)
            }
            var transcript = ""
            var language = ""
            try {
                val obj = JSONObject(text)
                transcript = obj.optString("text", "").trim()
                language = languageCodeFromResponse(obj.optString("language", ""))
            } catch (e: Exception) {
                transcript = ""
            }
            if (transcript.isEmpty()) return Transcription(false, error = "empty transcript", httpCode = code)
            if (language.isEmpty()) language = guessLanguageFromText(transcript)
            return Transcription(true, text = transcript, language = language, httpCode = code)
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

    private fun buildTranscriptionBody(
        boundary: String,
        model: String,
        wav: ByteArray,
        prompt: String,
        language: String,
        responseFormat: String
    ): ByteArray {
        val out = ByteArrayOutputStream()
        fun partHeader(name: String) {
            out.write("--$boundary\r\n".toByteArray(Charsets.UTF_8))
            out.write("Content-Disposition: form-data; name=\"$name\"\r\n\r\n".toByteArray(Charsets.UTF_8))
        }
        partHeader("model")
        out.write(model.toByteArray(Charsets.UTF_8))
        out.write("\r\n".toByteArray(Charsets.UTF_8))
        partHeader("response_format")
        out.write(responseFormat.toByteArray(Charsets.UTF_8))
        out.write("\r\n".toByteArray(Charsets.UTF_8))
        // 0.6.0: 명시 언어(ko/ja/en)를 고른 경우에만 language 를 고정합니다. auto 면 보내지 않아 자동 감지합니다.
        if (language.isNotEmpty()) {
            partHeader("language")
            out.write(language.toByteArray(Charsets.UTF_8))
            out.write("\r\n".toByteArray(Charsets.UTF_8))
        }
        // 0.5.7 · 0.6.0: 자주 쓰는 앱·명령 단어(또는 다국어 중립 힌트)를 미리 알려 주어 받아쓰기 정확도를 높입니다.
        partHeader("prompt")
        out.write(prompt.toByteArray(Charsets.UTF_8))
        out.write("\r\n".toByteArray(Charsets.UTF_8))
        out.write("--$boundary\r\n".toByteArray(Charsets.UTF_8))
        out.write("Content-Disposition: form-data; name=\"file\"; filename=\"audio.wav\"\r\n".toByteArray(Charsets.UTF_8))
        out.write("Content-Type: audio/wav\r\n\r\n".toByteArray(Charsets.UTF_8))
        out.write(wav)
        out.write("\r\n".toByteArray(Charsets.UTF_8))
        out.write("--$boundary--\r\n".toByteArray(Charsets.UTF_8))
        return out.toByteArray()
    }

    /** Whisper 응답의 language(예: "korean", "japanese", "en")를 두 글자 ISO 코드로 바꿉니다. */
    fun languageCodeFromResponse(raw: String): String {
        val name = raw.trim().lowercase(Locale.ROOT)
        if (name.isEmpty()) return ""
        val full = when (name) {
            "korean", "한국어", "ko" -> "ko"
            "japanese", "日本語", "ja" -> "ja"
            "english", "en" -> "en"
            "chinese", "zh", "mandarin", "中文" -> "zh"
            "spanish", "es", "español" -> "es"
            "french", "fr", "français" -> "fr"
            "german", "de", "deutsch" -> "de"
            "italian", "it" -> "it"
            "portuguese", "pt" -> "pt"
            "russian", "ru" -> "ru"
            "vietnamese", "vi" -> "vi"
            "thai", "th" -> "th"
            "indonesian", "id" -> "id"
            "arabic", "ar" -> "ar"
            "hindi", "hi" -> "hi"
            "turkish", "tr" -> "tr"
            "dutch", "nl" -> "nl"
            "polish", "pl" -> "pl"
            else -> name.take(2)
        }
        return full
    }

    /** 언어 코드가 비어 있을 때 글자 모양으로 대략 추정합니다. (한글 → ko, 가나 → ja, 한자만 → zh, 그 밖 → en) */
    fun guessLanguageFromText(text: String): String {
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
            hasKana -> "ja"
            hasHan -> "zh"
            else -> "en"
        }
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
            "- \"일시정지\", \"멈춰\", \"정지해\", \"pause\" must NEVER set \"stop\": true. \"stop\" is only for ending hands-free mode (\"핸즈프리 종료\", \"다온보이스 꺼\").\n" +
            "0.5.8 small scroll: \"조금만 아래로 내려\", \"조금만 내려\", \"살짝 내려\", \"조금 아래로\", \"조금 더 내려\", \"조금만 스크롤\", \"scroll down a little\", \"scroll down slightly\", \"少し下に\", \"ちょっと下\" → {\"type\":\"scroll_down_small\"}; " +
            "\"조금만 위로 올려\", \"조금만 올려\", \"살짝 올려\", \"조금 위로\", \"조금 더 올려\", \"scroll up a little\", \"scroll up slightly\", \"少し上に\", \"ちょっと上\" → {\"type\":\"scroll_up_small\"}. " +
            "Plain \"아래로 내려\"/\"위로 올려\" stay scroll_down/scroll_up. {\"type\":\"scroll_down\",\"amount\":\"small\"} is also accepted.\n" +
            "0.5.8 YouTube ads — ALWAYS SKIP ADS: when asked to click, play or open a video, NEVER click a sponsored item. In the UI tree every line ending with [AD-SKIP] is a YouTube sponsored ad. Also treat anything labeled \"광고\", \"스폰서\", \"Sponsored\", \"Ad\", \"AD\", \"PR\", \"プロモーション\", \"広告\", \"지금 설치\", \"더 알아보기\", \"Install\", \"Shop now\", \"Learn more\", \"구매하기\", \"Visit advertiser\", \"앱 설치\" or an ad-badge card (no view count, no duration) as an ad. " +
            "Pick the FIRST organic video (channel name + view count/upload time + duration badge like 12:34) and use click_pct or click_text on it (its title/bounds center). " +
            "If the top of the screen shows only ads before any organic video, run {\"actions\":[{\"type\":\"scroll_down_small\"}],\"continue_loop\":true} first, then on the fresh screen click the first organic video. " +
            "Only click an ad if the user explicitly asks for the ad/sponsor by name.\n" +
            "0.6.0 multilingual + camera check + editing rules:\n" +
            "- MULTILINGUAL: Understand and act on commands in ANY language (Korean, Japanese, English, Chinese, Spanish, French, German, ... or mixed). Write \"heard\" in the original language and answer (\"speech\", \"lang\") in the language the user actually spoke.\n" +
            "- CAMERA / STOREFRONT / SIGN: When the user asks \"이 가게 맛집이야?\" / \"맛집인지 확인해줘\" on the camera screen, identify the shop name from the UI tree (or ask the user to hold the camera closer if it cannot be read) and use {\"type\":\"check_place\",\"query\":\"<shop name>\"} (Google Search check shown in the top reply pill). For location/map questions use {\"type\":\"search_map\",\"query\":\"<shop name>\"}. For \"저 간판 무슨 뜻이야?\" explain/translate the sign text briefly in \"speech\".\n" +
            "- New 0.6.0 actions: drag_pct(x1_pct,y1_pct,x2_pct,y2_pct,duration_ms 350 default; tiny nudge = delta 60-80), pinch_zoom(direction in/out), clipboard_copy(text), clipboard_paste, split_screen, screen_capture, open_camera, take_photo, open_gallery, search_map(query), check_place(query).\n" +
            "- PHOTO / VIDEO EDITING: for \"인스타 감성으로 보정해줘\" / \"따뜻하게\" / \"필름 느낌\" guide step by step (click_text 편집/Edit → 필터/자동/보정 → drag_pct on 밝기/대비/따뜻함/채도 sliders → 저장/완료). For video editing (CapCut/Edits/InShot/Samsung Studio): 새 프로젝트, 최근 영상 불러오기, 자막 추가, 잘라줘/분할, 재생 — one step per turn with continue_loop true when the screen must change. For \"조금만 아래로/위로/오른쪽으로/왼쪽으로\" while a caption/sticker is selected use a short drag_pct nudge of 60-80.\n" +
            "- 0.6.2 APP PROFILES + SKIP_AD: the prompt contains an [AppProfile: …] line for the current app. For ad-skip requests (\"광고 건너뛰기\", \"광고 스킵\", \"스킵\", \"건너뛰기\", \"skip ad\", \"skip\", \"スキップ\", \"広告をスキップ\") always use {\"type\":\"skip_ad\"} — the app taps the visible Skip / 건너뛰기 button first, otherwise falls back by profile. On vertical feeds (YOUTUBE_SHORTS / INSTAGRAM_REELS / TIKTOK) pause/play is media_pause / media_play (app taps the video center), next is media_next (app swipes up), previous is media_previous (swipes down). On regular YouTube (YOUTUBE_VIDEO) use media_pause / media_play (OS media keys). On music apps (MUSIC_AUDIO) use media_pause / media_play / media_next / media_previous.\n" +
            "- 0.6.3 BACK vs PREVIOUS (strict): \"뒤로\", \"뒤로 가\", \"뒤로가\", \"뒤로가기\", \"뒤로 가기\", \"뒤로 돌아가\", \"이전 화면\", \"전 화면\", \"이전으로\", \"back\", \"go back\", \"戻って\", \"戻る\", \"前の画面\", \"ひとつ戻る\" → {\"type\":\"back\"} (go to the previous SCREEN). " +
            "\"이전 곡\", \"이전 노래\", \"이전 음악\", \"이전 영상\", \"전 곡\", \"전 영상\", \"previous\", \"previous song\", \"previous video\", \"prev\", \"前の曲\", \"前の動画\" → {\"type\":\"media_previous\"} (previous track/video — NEVER back). " +
            "\"다음 곡\", \"다음 노래\", \"다음 음악\", \"다음 영상\", \"넘겨\", \"next\", \"next song\", \"next video\" → {\"type\":\"media_next\"}. " +
            "While the screen is off or locked, media_play / media_pause / media_next / media_previous are always sent as OS media keys (never screen taps).\n" +
            "- Multi-step loop: up to 6 turns total (turn 1..6); on the final turn set continue_loop false and give the short final speech."
}
