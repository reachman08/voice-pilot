package com.jihoon.voicepilot

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.sqrt

/**
 * VoicePilot 2단계: 마이크로 주변 소리를 실시간으로 감지하는 엔진입니다.
 *
 * - 16kHz / 16-bit PCM / 모노 [AudioRecord] 를 백그라운드 스레드에서 계속 읽습니다.
 * - 박수(Clap) 감지: 단순히 큰 소리가 아니라
 *     (1) 아주 짧은 순간(10ms 프레임)에 에너지가 급격히 올라가고(Rise)
 *     (2) 곧바로 빠르게 떨어지는(Decay) 모양
 *   을 확인한 뒤에만 박수로 인정합니다. 게다가 600ms 쿨다운을 두어 한 번의 박수가
 *   여러 번으로 세어지지 않게 합니다.
 * - 감지된 박수는 [Listener.onClapDetected] 로 알려 주고, 이 앱에서는 아래로 스크롤하는 데 씁니다.
 * - 소리 레벨(0~100%)과 소리 감지 여부(간단한 VAD)를 [Listener.onLevelChanged] 로도 알려 주어
 *   메인 화면과 플로팅 버블의 상태 점에 표시합니다. (4단계 Barge-in 준비)
 * - RECORD_AUDIO 권한이 없으면 예외 없이 오류 메시지만 돌려주고 시작하지 않습니다.
 * - 소리는 실시간으로 분석만 하며 어디에도 녹음·저장하지 않습니다.
 *
 * 콜백([Listener])은 모두 메인 스레드에서 호출됩니다.
 */
class AudioTriggerEngine(
    private val context: Context,
    private val listener: Listener
) {

    interface Listener {
        /** 박수 패턴이 확인되었을 때 (쿨다운은 엔진이 이미 지켜 줍니다) */
        fun onClapDetected()

        /** 소리 레벨과 소리 감지 상태 (약 100ms 마다) */
        fun onLevelChanged(levelPercent: Int, soundActive: Boolean)

        /** 엔진이 시작/중지되었을 때 */
        fun onEngineStateChanged(running: Boolean)

        /** 권한 없음·마이크 오류 같은 안내 문구 */
        fun onEngineError(message: String)
    }

    /** 박수 스크롤 ON/OFF. 켜져 있을 때만 [Listener.onClapDetected] 를 호출합니다. */
    @Volatile
    var clapEnabled: Boolean = false

    @Volatile
    private var running: Boolean = false

    private var worker: Thread? = null
    private var audioRecord: AudioRecord? = null
    private val mainHandler = Handler(Looper.getMainLooper())

    val isRunning: Boolean
        get() = running

    /**
     * 마이크 감지를 시작합니다.
     * 권한이 없거나 AudioRecord 를 만들지 못하면 예외 대신 false 를 돌려주고
     * [Listener.onEngineError] 로 안내 문구를 보냅니다.
     */
    fun start(): Boolean {
        if (running) return true

        if (context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            listener.onEngineError(context.getString(R.string.log_audio_no_permission))
            return false
        }

        val minBuffer = try {
            AudioRecord.getMinBufferSize(SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        } catch (e: Exception) {
            AudioRecord.ERROR
        }
        if (minBuffer <= 0) {
            listener.onEngineError(context.getString(R.string.log_audio_init_failed))
            return false
        }
        val bufferBytes = max(minBuffer, FRAME_SAMPLES * 4 * 2)

        val record = try {
            AudioRecord(
                MediaRecorder.AudioSource.MIC,
                SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                bufferBytes
            )
        } catch (e: Exception) {
            listener.onEngineError(context.getString(R.string.log_audio_init_failed))
            return false
        }

        if (record.state != AudioRecord.STATE_INITIALIZED) {
            try {
                record.release()
            } catch (e: Exception) {
                // 이미 해제된 경우는 무시합니다.
            }
            listener.onEngineError(context.getString(R.string.log_audio_init_failed))
            return false
        }

        audioRecord = record
        running = true
        engineRunning = true
        soundLevelPercent = 0
        soundActive = false
        listener.onEngineStateChanged(true)

        val thread = Thread(Runnable { processLoop(record) }, "VoicePilotAudio")
        thread.isDaemon = true
        worker = thread
        thread.start()
        return true
    }

    /** 마이크 감지를 멈추고 마이크 자원을 해제합니다. 여러 번 불러도 안전합니다. */
    fun stop() {
        val thread = worker
        if (!running && thread == null) return
        running = false
        worker = null
        if (thread != null) {
            try {
                thread.join(800L)
            } catch (e: InterruptedException) {
                Thread.currentThread().interrupt()
            }
            if (thread.isAlive) {
                try {
                    audioRecord?.stop()
                } catch (e: Exception) {
                    // 이미 멈춘 경우는 무시합니다.
                }
            }
        }
        try {
            audioRecord?.release()
        } catch (e: Exception) {
            // 워커 스레드가 먼저 해제했으면 무시합니다.
        }
        audioRecord = null
        engineRunning = false
        soundLevelPercent = 0
        soundActive = false
    }

    private fun processLoop(record: AudioRecord) {
        val buffer = ShortArray(FRAME_SAMPLES)
        val detector = ClapDetector()
        var soundActiveUntil = 0L
        var lastTriggerAt = -CLAP_COOLDOWN_MS
        var lastUiUpdate = 0L

        try {
            record.startRecording()
            if (record.recordingState != AudioRecord.RECORDSTATE_RECORDING) {
                postEngineError(context.getString(R.string.log_audio_start_failed))
                return
            }

            while (running) {
                val read = record.read(buffer, 0, FRAME_SAMPLES)
                if (read < 0) {
                    postEngineError(context.getString(R.string.log_audio_read_failed))
                    break
                }
                if (read != FRAME_SAMPLES) continue

                var sum = 0.0
                var peak = 0
                for (i in 0 until read) {
                    val s = buffer[i].toInt()
                    sum += s.toDouble() * s.toDouble()
                    val a = abs(s)
                    if (a > peak) peak = a
                }
                val rms = sqrt(sum / read)
                val now = SystemClock.elapsedRealtime()

                if (detector.onFrame(rms, peak, now)) {
                    if (clapEnabled && now - lastTriggerAt >= CLAP_COOLDOWN_MS) {
                        lastTriggerAt = now
                        lastClapDetectedAt = now
                        post { if (running) listener.onClapDetected() }
                    }
                }

                val active = rms > detector.voiceThreshold()
                if (active) {
                    soundActiveUntil = now + VAD_HOLD_MS
                }
                val activeNow = now < soundActiveUntil
                val levelPercent = rmsToPercent(rms)
                soundLevelPercent = levelPercent
                soundActive = activeNow

                if (now - lastUiUpdate >= UI_UPDATE_INTERVAL_MS) {
                    lastUiUpdate = now
                    post { if (running) listener.onLevelChanged(levelPercent, activeNow) }
                }
            }
        } catch (e: Exception) {
            if (running) {
                postEngineError(
                    context.getString(R.string.log_audio_read_failed_detail, e.message ?: e.javaClass.simpleName)
                )
            }
        } finally {
            running = false
            engineRunning = false
            soundLevelPercent = 0
            soundActive = false
            try {
                record.stop()
            } catch (e: Exception) {
                // 녹음이 이미 멈춘 경우는 무시합니다.
            }
            try {
                record.release()
            } catch (e: Exception) {
                // 이미 해제된 경우는 무시합니다.
            }
            post { listener.onEngineStateChanged(false) }
        }
    }

    private fun postEngineError(message: String) {
        post { if (running || engineRunning) listener.onEngineError(message) }
    }

    private fun post(action: () -> Unit) {
        mainHandler.post {
            try {
                action()
            } catch (e: Exception) {
                // 콜백 도중 화면이 사라진 경우 등은 무시합니다.
            }
        }
    }

    /**
     * 10ms 짜리 한 프레임(160 샘플)의 에너지를 보고 박수 모양인지 판단하는 상태 기계입니다.
     *
     * IDLE → (에너지 급상승 + 큰 피크) → TRACKING → (피크 대비 빠른 감쇠 2프레임) → 박수!
     * TRACKING 상태에서 320ms 넘게 에너지가 계속 높으면 말소리·소음으로 보고 버립니다.
     */
    private class ClapDetector {
        private var noiseFloor = 150.0
        private var prevRms = 0.0
        private var state = STATE_IDLE
        private var onsetTime = 0L
        private var peakRms = 0.0
        private var peakTime = 0L
        private var decayFrames = 0
        private var refractoryUntil = 0L

        /** 말소리 등 '소리 감지'로 표시할 최소 RMS */
        fun voiceThreshold(): Double = max(MIN_VOICE_RMS, noiseFloor * 3.0)

        /** 이번 프레임에서 박수 패턴이 확인되면 true */
        fun onFrame(rms: Double, peak: Int, nowMs: Long): Boolean {
            // 조용할 때는 빨리, 시끄러울 때는 아주 천천히 바닥 소음을 따라갑니다.
            noiseFloor = if (rms < noiseFloor) {
                (noiseFloor * 0.97 + rms * 0.03).coerceAtLeast(MIN_NOISE_FLOOR)
            } else {
                (noiseFloor * 0.998 + rms * 0.002).coerceAtMost(MAX_NOISE_FLOOR)
            }

            val threshold = max(MIN_CLAP_RMS, noiseFloor * CLAP_RISE_FACTOR)
            var detected = false

            when (state) {
                STATE_IDLE -> {
                    val sharpRise = rms >= threshold &&
                        (prevRms <= 0.0 || rms >= prevRms * RISE_RATIO || rms - prevRms >= MIN_RISE_ABS)
                    val strongPeak = peak >= MIN_CLAP_PEAK
                    if (nowMs >= refractoryUntil && sharpRise && strongPeak) {
                        state = STATE_TRACKING
                        onsetTime = nowMs
                        peakRms = rms
                        peakTime = nowMs
                        decayFrames = 0
                    }
                }
                STATE_TRACKING -> {
                    val elapsed = nowMs - onsetTime
                    if (rms > peakRms) {
                        peakRms = rms
                        peakTime = nowMs
                    }
                    if (rms <= peakRms * DECAY_RATIO) {
                        decayFrames++
                    } else {
                        decayFrames = 0
                    }
                    val fastDecay = decayFrames >= DECAY_FRAMES_REQUIRED &&
                        (nowMs - peakTime) <= MAX_DECAY_MS &&
                        elapsed <= MAX_CLAP_TOTAL_MS
                    if (fastDecay) {
                        detected = true
                        state = STATE_IDLE
                        refractoryUntil = nowMs + REFRACTORY_MS
                    } else if (elapsed > MAX_CLAP_TOTAL_MS) {
                        // 에너지가 오래 유지되면 말소리·음악·소음이므로 박수가 아닙니다.
                        state = STATE_IDLE
                    }
                }
            }
            prevRms = rms
            return detected
        }

        companion object {
            private const val STATE_IDLE = 0
            private const val STATE_TRACKING = 1
            private const val MIN_NOISE_FLOOR = 30.0
            private const val MAX_NOISE_FLOOR = 4000.0
            private const val MIN_CLAP_RMS = 1000.0
            private const val CLAP_RISE_FACTOR = 4.0
            private const val RISE_RATIO = 2.2
            private const val MIN_RISE_ABS = 500.0
            private const val MIN_CLAP_PEAK = 5000
            private const val DECAY_RATIO = 0.35
            private const val DECAY_FRAMES_REQUIRED = 2
            private const val MAX_DECAY_MS = 200L
            private const val MAX_CLAP_TOTAL_MS = 320L
            private const val REFRACTORY_MS = 120L
            private const val MIN_VOICE_RMS = 600.0
        }
    }

    companion object {
        const val SAMPLE_RATE = 16000
        const val CLAP_COOLDOWN_MS = 600L

        private const val FRAME_SAMPLES = 160 // 16kHz 에서 10ms
        private const val UI_UPDATE_INTERVAL_MS = 100L
        private const val VAD_HOLD_MS = 300L
        private const val PREFS_NAME = "voicepilot_prefs"
        private const val KEY_CLAP_SCROLL = "clap_scroll_enabled"

        /** 마이크 감지 엔진이 지금 돌고 있는지 (메인 화면 상태 표시용) */
        @Volatile
        var engineRunning: Boolean = false

        /** 0~100 소리 레벨 (메인 화면 상태 표시용) */
        @Volatile
        var soundLevelPercent: Int = 0

        /** 지금 소리(말소리 등)가 감지되고 있는지 (4단계 Barge-in 준비) */
        @Volatile
        var soundActive: Boolean = false

        /** 마지막으로 박수가 감지된 시각 (SystemClock.elapsedRealtime) */
        @Volatile
        var lastClapDetectedAt: Long = 0L

        /** 박수 스크롤 설정을 읽습니다. (기본값: 꺼짐) */
        fun isClapScrollEnabled(context: Context): Boolean =
            context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .getBoolean(KEY_CLAP_SCROLL, false)

        /** 박수 스크롤 설정을 저장합니다. */
        fun setClapScrollEnabled(context: Context, enabled: Boolean) {
            context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putBoolean(KEY_CLAP_SCROLL, enabled)
                .apply()
        }
    }
}

/** RMS(16-bit PCM)를 0~100 레벨로 바꿉니다. (-60dB ~ -5dB 구간) */
private fun rmsToPercent(rms: Double): Int {
    if (rms <= 1.0) return 0
    val db = 20.0 * log10(rms / 32767.0)
    val percent = ((db + 60.0) / 55.0 * 100.0).toInt()
    return percent.coerceIn(0, 100)
}
