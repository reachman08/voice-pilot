package com.jihoon.voicepilot

import android.content.Context
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import android.os.SystemClock

/**
 * NoahVoice 0.5.4: Gemini 와 Groq 를 번갈아 쓰거나 자동으로 대체하는 라우터.
 *
 * 모드 (GeminiPrefs.getProviderMode):
 *  - AUTO_ALTERNATE (기본): 턴마다 Gemini → Groq → Gemini … 번갈아 쓰고,
 *    키가 없거나 실패하면 다른 제공자로 자동 대체합니다.
 *  - FAILOVER_GEMINI_FIRST: Gemini 를 먼저 쓰고 오류(503·429·시간초과 등)면 Groq 로 넘어갑니다.
 *  - GEMINI_ONLY: Gemini 만 사용합니다.
 *  - GROQ_ONLY: Groq 만 사용합니다. (음성은 Groq Whisper 로 먼저 받아쓰기)
 *
 * Groq 차례에 음성이 들어오면 Groq Whisper(whisper-large-v3-turbo)로 받아쓴 뒤
 * 받아쓴 글자 + UI 트리를 Groq 채팅으로 보냅니다. 받아쓰기에 실패하면 다음 제공자(Gemini)로 넘어갑니다.
 */
object AiRouter {

    const val PROVIDER_GEMINI = "gemini"
    const val PROVIDER_GROQ = "groq"

    /** 연결 테스트 결과 (Gemini · Groq 공통) */
    data class TestResult(
        val ok: Boolean,
        val model: String,
        val latencyMs: Long,
        val replyText: String = "",
        val error: String? = null
    )

    private val mainHandler = Handler(Looper.getMainLooper())

    /** 0.5.7: 로컬 빠른 길(LocalCommandMatcher)로 즉답했을 때 로그·말풍선에 붙는 모델 이름 */
    private const val FAST_PATH_MODEL = "로컬 즉답"

    /** 0.6.5: 소음·유튜브 대화 차단 센서가 조용히 버린 응답의 모델 이름 (로그용) */
    private const val SILENT_IGNORE_MODEL = "소음 차단"

    /** 0.7.2: 호출어("다온아")만 말해 8초 명령 대기 창을 연 응답의 모델 이름 (로그용) */
    private const val WAKE_ARM_MODEL = "호출어 대기"

    /** Gemini 또는 Groq API 키가 하나라도 저장되어 있는지 */
    fun hasAnyKey(context: Context): Boolean = GeminiPrefs.hasAnyKey(context)

    /**
     * 핸즈프리 시작 때 Gemini Live WebSocket(엔진 A)을 시도할지 결정합니다.
     * - Groq 전용 모드이거나 Gemini 키가 없으면 VAD 경로에서 라우터를 씁니다.
     * - 자동 번갈아 모드에서 Groq 키까지 있으면 턴마다 번갈아 쓰기 위해 VAD 경로를 씁니다.
     */
    fun shouldUseGeminiLive(context: Context): Boolean {
        if (!GeminiPrefs.hasApiKey(context)) return false
        val mode = GeminiPrefs.getProviderMode(context)
        if (mode == GeminiPrefs.MODE_GROQ_ONLY) return false
        if (mode == GeminiPrefs.MODE_AUTO_ALTERNATE && GeminiPrefs.hasGroqApiKey(context)) return false
        return true
    }

    /** 이번 턴에 시도할 제공자 순서. 첫 번째가 주 제공자이고 나머지는 실패 시 폴백입니다. */
    fun providersForTurn(context: Context): List<String> {
        val hasGemini = GeminiPrefs.hasApiKey(context)
        val hasGroq = GeminiPrefs.hasGroqApiKey(context)
        return when (GeminiPrefs.getProviderMode(context)) {
            GeminiPrefs.MODE_GEMINI_ONLY -> listOf(PROVIDER_GEMINI)
            GeminiPrefs.MODE_GROQ_ONLY -> listOf(PROVIDER_GROQ)
            GeminiPrefs.MODE_FAILOVER_GEMINI_FIRST -> when {
                hasGemini && hasGroq -> listOf(PROVIDER_GEMINI, PROVIDER_GROQ)
                hasGemini -> listOf(PROVIDER_GEMINI)
                hasGroq -> listOf(PROVIDER_GROQ)
                else -> listOf(PROVIDER_GEMINI)
            }
            else -> { // MODE_AUTO_ALTERNATE
                when {
                    hasGemini && hasGroq -> {
                        // 첫 턴은 Gemini, 다음 턴은 Groq … (턴마다 카운터를 하나씩 올립니다)
                        if (GeminiPrefs.consumeAlternateStartsGroq(context)) {
                            listOf(PROVIDER_GROQ, PROVIDER_GEMINI)
                        } else {
                            listOf(PROVIDER_GEMINI, PROVIDER_GROQ)
                        }
                    }
                    hasGemini -> listOf(PROVIDER_GEMINI)
                    hasGroq -> listOf(PROVIDER_GROQ)
                    else -> listOf(PROVIDER_GEMINI)
                }
            }
        }
    }

    /**
     * 질문 한 건을 백그라운드 스레드에서 처리하고 메인 스레드의 [callback] 으로 돌려줍니다.
     * query.apiKey / query.model 은 무시하고 지금 설정된 제공자 키·모델을 사용합니다.
     */
    fun ask(context: Context, query: GeminiClient.Query, callback: (GeminiClient.Reply) -> Unit) {
        val appContext = context.applicationContext
        val thread = Thread({
            val reply = try {
                routeBlocking(appContext, query)
            } catch (e: Exception) {
                GeminiClient.Reply(false, error = e.message ?: e.javaClass.simpleName)
            }
            mainHandler.post { callback(reply) }
        }, "DaonVoiceAiRouter")
        thread.isDaemon = true
        thread.start()
    }

    private fun routeBlocking(context: Context, query: GeminiClient.Query): GeminiClient.Reply {
        val order = providersForTurn(context)

        // 0.5.7: 글로 입력한 명령이 단순한 한 동작과 정확히 맞으면 AI 호출 없이 바로 실행합니다.
        //       ("유튜브 열어서 아래로 내려" 같은 복합 명령은 null 이라 그대로 AI 를 거칩니다.)
        // 0.6.5: 글 앞에 호출어("노아 …")가 붙어 있어도 떼어 내고 단일 명령이면 즉답합니다.
        if (query.audioWav == null && query.loopTurn <= 1) {
            val typedRaw = query.questionText?.trim().orEmpty()
            if (typedRaw.isNotEmpty()) {
                val typed = LocalCommandMatcher.stripWakeWord(typedRaw) ?: typedRaw
                val fast = if (typed.isNotBlank()) LocalCommandMatcher.match(typed, context) else null
                if (fast != null) {
                    val provider = order.firstOrNull() ?: PROVIDER_GEMINI
                    val started = System.nanoTime()
                    val reply = fastPathReply(fast, typedRaw, provider)
                    val elapsedMs = (System.nanoTime() - started) / 1_000_000L
                    VoicePilotLog.add(context.getString(R.string.log_local_fastpath_fmt, fast.label, elapsedMs))
                    return reply.copy(latencyMs = elapsedMs)
                }
            }
        }

        // 0.6.2: 음성 입력이면 선택한 모드(AUTO_ALTERNATE · FAILOVER_GEMINI_FIRST · GEMINI_ONLY · GROQ_ONLY)와
        //        상관없이 Groq 키가 있을 때 Whisper 로 먼저 받아씁니다. (약 0.25~0.4초)
        //        받아쓴 말이 "일시정지"·"쇼츠 멈춰"·"스킵" 같은 단일 명령이면 AI 채팅을 건너뛰고 즉시 실행하고,
        //        아니면 그 받아쓴 글자를 선택된 제공자(Gemini 또는 Groq)에게 그대로 넘깁니다.
        // 0.6.5: 소음·유튜브 대화 차단 센서 — 받아쓴 말을 (1) 호출어로 시작하면 떼어 내고 통과,
        //        (2) 알려진 단일 명령이면 즉답, (3) 미디어 재생 중·호출어 전용인데 둘 다 아니면 조용히 무시(LLM 호출 없음).
        var preTranscript: GroqClient.Transcription? = null
        var transcriptChecked = false
        val audio = query.audioWav
        if (audio != null && audio.isNotEmpty() && query.loopTurn <= 1 && GeminiPrefs.hasGroqApiKey(context)) {
            val groqKey = GeminiPrefs.getGroqApiKey(context)
            val commandLang = GeminiPrefs.getCommandLanguage(context)
            val languageHint = if (commandLang == GeminiPrefs.LANG_AUTO) "" else commandLang
            val started = System.nanoTime()
            val tr = try {
                GroqClient.transcribe(groqKey, audio, GeminiPrefs.GROQ_WHISPER_MODEL, languageHint)
            } catch (e: Exception) {
                GroqClient.Transcription(false, error = e.message ?: e.javaClass.simpleName)
            }
            val preMs = (System.nanoTime() - started) / 1_000_000L
            if (tr.ok && tr.text.isNotBlank()) {
                val transcript = tr.text.trim()
                VoicePilotLog.add(context.getString(R.string.log_groq_transcribe_fmt, transcript.length, preMs))
                // 0.7.1: 받아쓴 말을 로그에 바로 보여 줍니다. (인식 실패·오인식·필터 제거를 눈으로 구분)
                VoicePilotLog.add(context.getString(R.string.log_groq_heard_fmt, transcript))
                when (val decision = classifyTranscript(context, transcript)) {
                    is LocalCommandMatcher.VoiceDecision.Command -> {
                        WakeWordArm.clear()
                        VoicePilotLog.add(context.getString(R.string.log_local_fastpath_fmt, decision.match.label, preMs))
                        return fastPathReply(decision.match, transcript, PROVIDER_GROQ).copy(latencyMs = preMs)
                    }
                    is LocalCommandMatcher.VoiceDecision.ArmWake -> {
                        // 0.7.2: 호출어만 말하고 멈춤 → 8초 명령 대기 창을 엽니다. (AI 호출·소리 없음)
                        return wakeArmReply(transcript, PROVIDER_GROQ).copy(latencyMs = preMs)
                    }
                    is LocalCommandMatcher.VoiceDecision.Ignore -> {
                        val reason = LocalCommandMatcher.ignoreReasonLabel(decision.reason)
                        VoicePilotLog.add(context.getString(R.string.log_hf_media_ignored_reason_fmt, reason, transcript))
                        return silentIgnoreReply(transcript, PROVIDER_GROQ, decision.reason).copy(latencyMs = preMs)
                    }
                    is LocalCommandMatcher.VoiceDecision.Freeform -> {
                        // 호출어 무장 창 안에서 받은 다음 말은 명령으로 처리했으므로 창을 닫습니다.
                        WakeWordArm.clear()
                        transcriptChecked = true
                        // 호출어를 떼어 낸 문장이면 AI 에게는 그 문장만 넘깁니다.
                        preTranscript = if (decision.text != transcript) tr.copy(text = decision.text) else tr
                    }
                }
            } else {
                // 받아쓰기를 못 해도 계속 진행합니다. (Gemini 는 오디오를 직접 들을 수 있고, Groq 차례면 아래에서 한 번 더 시도합니다.)
                VoicePilotLog.add(
                    context.getString(
                        R.string.log_groq_transcribe_fail_fmt,
                        tr.error ?: context.getString(R.string.ai_error_unknown)
                    )
                )
            }
        }

        var lastError = context.getString(R.string.ai_error_unknown)
        var lastProvider = order.firstOrNull() ?: PROVIDER_GEMINI
        var lastModel = ""
        for ((index, provider) in order.withIndex()) {
            val started = System.nanoTime()
            val result = when (provider) {
                PROVIDER_GROQ -> askGroq(context, query, preTranscript)
                else -> askGemini(context, queryWithTranscript(query, preTranscript))
            }
            val elapsedMs = (System.nanoTime() - started) / 1_000_000L
            if (result.ok) {
                var tagged = result.copy(provider = provider, latencyMs = elapsedMs)
                // 0.6.5: Whisper 받아쓰기를 거치지 않은 응답(예: Groq 키가 없어 Gemini 가 소리를 직접 들은 경우)도
                //       소음·유튜브 대화 차단 / 호출어 게이트로 한 번 더 거릅니다.
                if (audio != null && audio.isNotEmpty() && query.loopTurn <= 1 && !transcriptChecked && !tagged.gateChecked) {
                    val heard = tagged.heard.trim()
                    if (heard.isNotEmpty()) {
                        when (val decision = classifyTranscript(context, heard)) {
                            is LocalCommandMatcher.VoiceDecision.Ignore -> {
                                val reason = LocalCommandMatcher.ignoreReasonLabel(decision.reason)
                                VoicePilotLog.add(context.getString(R.string.log_hf_media_ignored_reason_fmt, reason, heard))
                                return silentIgnoreReply(heard, provider, decision.reason).copy(latencyMs = elapsedMs)
                            }
                            is LocalCommandMatcher.VoiceDecision.ArmWake -> {
                                return wakeArmReply(heard, provider).copy(latencyMs = elapsedMs)
                            }
                            is LocalCommandMatcher.VoiceDecision.Freeform -> {
                                WakeWordArm.clear()
                                if (decision.hadWakeWord && decision.text.isNotBlank()) {
                                    tagged = tagged.copy(heard = decision.text.take(200))
                                }
                            }
                            else -> { /* Command → 그대로 실행 */ }
                        }
                    }
                }
                VoicePilotLog.add(
                    context.getString(
                        R.string.log_ai_turn_fmt,
                        providerLabel(provider),
                        tagged.model.ifEmpty { providerLabel(provider) },
                        elapsedMs
                    )
                )
                return tagged
            }
            lastError = result.error ?: context.getString(R.string.ai_error_unknown)
            lastProvider = provider
            lastModel = result.model
            val next = order.getOrNull(index + 1)
            if (next != null) {
                VoicePilotLog.add(
                    context.getString(
                        R.string.log_ai_failover_fmt,
                        providerLabel(provider),
                        lastError,
                        providerLabel(next)
                    )
                )
            }
        }
        return GeminiClient.Reply(false, error = lastError, provider = lastProvider, model = lastModel)
    }

    // ------------------------------------------------------------------ 0.6.5: 소음·유튜브 대화 차단 게이트

    /** 0.6.5: 지금 폰에서 음악·영상(유튜브 등)이 재생 중인지 (AudioManager.isMusicActive) */
    private fun isMediaActive(context: Context): Boolean = try {
        val am = context.applicationContext.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
        am?.isMusicActive == true
    } catch (e: Exception) {
        false
    }

    /** 0.6.5: 받아쓴 말을 소음·유튜브 대화 차단 / 호출어 규칙으로 분류합니다. */
    private fun classifyTranscript(context: Context, transcript: String): LocalCommandMatcher.VoiceDecision {
        val noiseOn = try {
            GeminiPrefs.isNoiseIsolationEnabled(context)
        } catch (e: Exception) {
            true
        }
        val wakeOnly = try {
            GeminiPrefs.isWakeWordOnlyEnabled(context)
        } catch (e: Exception) {
            false
        }
        return LocalCommandMatcher.classifyVoice(
            rawText = transcript,
            context = context,
            mediaActive = isMediaActive(context),
            noiseIsolationOn = noiseOn,
            wakeWordOnlyOn = wakeOnly,
            wakeArmed = WakeWordArm.isArmed(SystemClock.uptimeMillis())
        )
    }

    /**
     * 0.7.2: 호출어("다온아")만 말하고 멈춘 경우 — 8초 명령 대기 창을 엽니다.
     * AI 호출·소리·액션 없이 이 응답만 돌려주고, 핸즈프리가 "🟢 듣는 중 — 말씀하세요 (8초)" 를 표시합니다.
     */
    private fun wakeArmReply(said: String, provider: String): GeminiClient.Reply {
        WakeWordArm.arm(SystemClock.uptimeMillis())
        return GeminiClient.Reply(
            ok = true,
            lang = "",
            speech = "",
            actionJson = null,
            heard = said.take(200),
            stop = false,
            actionsJson = emptyList(),
            continueLoop = false,
            provider = provider,
            model = WAKE_ARM_MODEL,
            wakeArmed = true,
            gateChecked = true
        )
    }

    /**
     * 0.6.5: 유튜브 대사·주변 잡음으로 판단해 조용히 무시할 때의 빈 응답.
     * AI 채팅 호출 없이 즉시 돌려주고, 말풍선·소리·액션 없이 바로 다시 듣습니다.
     */
    private fun silentIgnoreReply(said: String, provider: String, reason: String = ""): GeminiClient.Reply = GeminiClient.Reply(
        ok = true,
        lang = "",
        speech = "",
        actionJson = null,
        heard = said.take(200),
        stop = false,
        actionsJson = emptyList(),
        continueLoop = false,
        provider = provider,
        model = SILENT_IGNORE_MODEL,
        silentIgnore = true,
        ignoreReason = LocalCommandMatcher.ignoreReasonLabel(reason),
        gateChecked = true
    )

    fun providerLabel(provider: String): String = when (provider) {
        PROVIDER_GROQ -> "Groq"
        else -> "Gemini"
    }

    /** 0.5.7: 로컬 빠른 길로 만든 답변 — AI 채팅 호출 없이 한 동작만 즉시 실행합니다. */
    private fun fastPathReply(
        match: LocalCommandMatcher.Match,
        said: String,
        provider: String
    ): GeminiClient.Reply = GeminiClient.Reply(
        ok = true,
        lang = match.lang,
        speech = match.speech,
        actionJson = match.actionJson,
        actionsJson = listOf(match.actionJson),
        heard = said.take(200),
        stop = false,
        continueLoop = false,
        provider = provider,
        model = FAST_PATH_MODEL
    )

    // ------------------------------------------------------------------ 제공자별 실행

    /** 0.6.2: Whisper 로 미리 받아쓴 말을 Gemini 질문 글에 참고용으로 붙여 줍니다. (오디오는 그대로 함께 보냅니다.) */
    private fun queryWithTranscript(query: GeminiClient.Query, tr: GroqClient.Transcription?): GeminiClient.Query {
        if (tr == null || !tr.ok || tr.text.isBlank()) return query
        val transcript = tr.text.trim()
        val detected = tr.language.trim()
        val spoken = "Speech-recognition transcript of the audio (for reference; it may contain small recognition errors): \"$transcript\""
        val qt = if (query.questionText.isNullOrBlank()) spoken else query.questionText.trim() + "\n" + spoken
        return query.copy(
            questionText = qt,
            detectedLanguage = detected.ifEmpty { query.detectedLanguage }
        )
    }

    private fun askGemini(context: Context, query: GeminiClient.Query): GeminiClient.Reply {
        val apiKey = GeminiPrefs.getApiKey(context)
        if (apiKey.isEmpty()) {
            return GeminiClient.Reply(false, error = context.getString(R.string.ai_error_missing_gemini_key))
        }
        val model = GeminiPrefs.getModel(context)
        val reply = GeminiClient.askSync(query.copy(apiKey = apiKey, model = model))
        return if (reply.ok) reply.copy(model = model) else reply.copy(model = model)
    }

    private fun askGroq(
        context: Context,
        query: GeminiClient.Query,
        pre: GroqClient.Transcription? = null
    ): GeminiClient.Reply {
        val apiKey = GeminiPrefs.getGroqApiKey(context)
        if (apiKey.isEmpty()) {
            return GeminiClient.Reply(false, error = context.getString(R.string.ai_error_missing_groq_key))
        }
        val model = GeminiPrefs.getGroqModel(context)
        var effectiveQuery = query
        var transcriptForHeard: String? = null
        var transcriptLanguage: String = ""
        var gateCheckedHere = false
        val audio = query.audioWav
        // 0.6.2: routeBlocking 이 Whisper 로 이미 받아쓴 결과(pre)가 있으면 다시 받아쓰지 않고 그대로 씁니다.
        val tr: GroqClient.Transcription? = if (pre != null && pre.ok && pre.text.isNotBlank()) {
            pre
        } else if (audio != null && audio.isNotEmpty()) {
            val started = System.nanoTime()
            // 0.6.0: 명령 언어가 auto 면 language 필드를 보내지 않아 Whisper 가 어떤 언어든 자동 감지합니다.
            //        ko/ja/en 을 고르면 그 언어 힌트를 보강합니다.
            val commandLang = GeminiPrefs.getCommandLanguage(context)
            val languageHint = if (commandLang == GeminiPrefs.LANG_AUTO) "" else commandLang
            val fresh = GroqClient.transcribe(apiKey, audio, GeminiPrefs.GROQ_WHISPER_MODEL, languageHint)
            val ms = (System.nanoTime() - started) / 1_000_000L
            if (!fresh.ok || fresh.text.isBlank()) {
                val err = fresh.error ?: context.getString(R.string.ai_error_unknown)
                VoicePilotLog.add(context.getString(R.string.log_groq_transcribe_fail_fmt, err))
                return GeminiClient.Reply(
                    false,
                    error = context.getString(R.string.ai_error_groq_transcribe_fmt, err),
                    model = model
                )
            }
            VoicePilotLog.add(context.getString(R.string.log_groq_transcribe_fmt, fresh.text.trim().length, ms))
            VoicePilotLog.add(context.getString(R.string.log_groq_heard_fmt, fresh.text.trim()))
            fresh
        } else {
            null
        }
        if (tr != null) {
            var transcript = tr.text.trim()
            transcriptLanguage = tr.language.trim()
            // 0.5.7: 받아쓴 말이 단순한 명령 하나와 정확히 맞으면 Groq 채팅 호출을 건너뛰고 즉시 실행합니다.
            //       (0.6.2: routeBlocking 에서 이미 확인한 pre 결과면 여기서는 다시 확인하지 않습니다.)
            // 0.6.5: pre 가 없으면 소음·유튜브 대화 차단 / 호출어 게이트로 분류합니다.
            if (pre == null) {
                gateCheckedHere = true
                when (val decision = classifyTranscript(context, transcript)) {
                    is LocalCommandMatcher.VoiceDecision.Command -> {
                        WakeWordArm.clear()
                        VoicePilotLog.add(context.getString(R.string.log_local_fastpath_fmt, decision.match.label, 0L))
                        return fastPathReply(decision.match, transcript, PROVIDER_GROQ)
                    }
                    is LocalCommandMatcher.VoiceDecision.ArmWake -> {
                        return wakeArmReply(transcript, PROVIDER_GROQ)
                    }
                    is LocalCommandMatcher.VoiceDecision.Ignore -> {
                        val reason = LocalCommandMatcher.ignoreReasonLabel(decision.reason)
                        VoicePilotLog.add(context.getString(R.string.log_hf_media_ignored_reason_fmt, reason, transcript))
                        return silentIgnoreReply(transcript, PROVIDER_GROQ, decision.reason)
                    }
                    is LocalCommandMatcher.VoiceDecision.Freeform -> {
                        WakeWordArm.clear()
                        transcript = decision.text
                    }
                }
            }
            transcriptForHeard = transcript
            // 오디오 대신 받아쓴 글자를 질문 텍스트로 넣고 Groq 채팅으로 보냅니다.
            // 0.6.0: Whisper 가 감지한 발화 언어를 함께 알려 주어 AI 가 그 언어로 답하게 합니다.
            val detected = tr.language.trim()
            val langLine = if (detected.isNotEmpty()) {
                "Detected spoken language: $detected — answer in that same language and put \"$detected\" in \"lang\".\n"
            } else {
                ""
            }
            val spokenPrompt = "The user's spoken words, transcribed from audio by speech recognition:\n\"$transcript\"\n" +
                langLine +
                "Use this as the user's question and put the transcribed words in \"heard\"."
            effectiveQuery = query.copy(
                audioWav = null,
                detectedLanguage = detected.ifEmpty { query.detectedLanguage },
                questionText = if (query.questionText.isNullOrBlank()) {
                    spokenPrompt
                } else {
                    query.questionText + "\n" + spokenPrompt
                }
            )
        }
        val reply = GroqClient.chatSync(effectiveQuery, apiKey, model)
        if (!reply.ok) return reply.copy(model = model)
        var out = reply.copy(model = model, gateChecked = gateCheckedHere)
        // 모델이 heard 를 비워 두었으면 받아쓴 말을 heard 로 채웁니다. (정지 명령 감지·자막 표시에 필요)
        if (out.heard.isBlank() && transcriptForHeard != null) {
            out = out.copy(heard = transcriptForHeard.take(200))
        }
        // 0.6.0: 모델이 lang 을 비워 두었으면 감지한 발화 언어로 채웁니다.
        if (out.lang.isBlank() && transcriptLanguage.isNotEmpty()) {
            out = out.copy(lang = transcriptLanguage)
        }
        return out
    }
}
