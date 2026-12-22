package com.jihoon.voicepilot

import android.annotation.SuppressLint

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.media.audiofx.AutomaticGainControl
import android.os.Handler
import android.os.Looper
import java.io.ByteArrayOutputStream

/**
 * VoicePilot 3단계: "Ask AI" 버튼으로 짧은 음성 질문을 녹음하는 도우미입니다.
 *
 * - 16kHz / 16-bit PCM / 모노 [AudioRecord] 로 메모리에만 녹음합니다. (파일로 저장하지 않음)
 * - [start] 로 녹음을 시작하고, [stop] 을 다시 부르면(버튼을 다시 누르면) WAV 바이트로 인코딩해 돌려줍니다.
 * - 8초([MAX_DURATION_MS])가 지나면 스스로 녹음을 끝내고 [Listener.onAutoStopped] 로 WAV 를 넘깁니다.
 * - 녹음이 너무 짧으면(0.3초 미만) [stop] 은 null 을 돌려줍니다.
 * - 언어는 고정하지 않습니다. 오디오를 그대로 Gemini 에 보내면 Gemini 가 한국어·일본어·영어·혼용을
 *   직접 알아듣습니다.
 */
class VoiceQueryRecorder(
    context: Context,
    private val listener: Listener
) {

    interface Listener {
        /** 8초가 지나 자동으로 녹음이 끝났을 때 메인 스레드에서 호출됩니다. */
        fun onAutoStopped(wav: ByteArray)

        /** 권한 없음·마이크 오류 등 안내 문구 (메인 스레드) */
        fun onError(message: String)

        /** 녹음이 시작됐을 때 (메인 스레드) */
        fun onStarted() {}

        /** 0.0~1.0 진행 시간(초/최대 길이) (메인 스레드, 약 100ms 간격) */
        fun onProgress(fraction: Float) {}
    }

    private val appContext = context.applicationContext
    private val mainHandler = Handler(Looper.getMainLooper())

    @Volatile
    private var recording = false

    @Volatile
    private var stopRequested = false

    @Volatile
    private var autoStopped = false

    private var worker: Thread? = null
    private var audioRecord: AudioRecord? = null
    /** 0.5.1: 가능하면 하드웨어 AGC(자동 음량 조절)를 켜 둡니다. */
    private var gainControl: AutomaticGainControl? = null

    private val pcmOut = ByteArrayOutputStream()

    val isRecording: Boolean
        get() = recording

    /**
     * 녹음을 시작합니다. 권한이 없거나 마이크를 열지 못하면 예외 대신 false 를 돌려주고
     * [Listener.onError] 로 안내합니다.
     */
    fun start(): Boolean {
        if (recording) return true

        if (appContext.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            listener.onError(appContext.getString(R.string.log_audio_no_permission))
            return false
        }

        val minBuffer = try {
            AudioRecord.getMinBufferSize(SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        } catch (e: Exception) {
            AudioRecord.ERROR
        }
        if (minBuffer <= 0) {
            listener.onError(appContext.getString(R.string.log_voice_recorder_init_failed))
            return false
        }
        val bufferBytes = maxOf(minBuffer, SAMPLE_RATE * 2 / 5) // 약 0.2초 분량 이상

        val record = createAudioRecord(bufferBytes)
        if (record == null) {
            listener.onError(appContext.getString(R.string.log_voice_recorder_init_failed))
            return false
        }

        // 0.5.1: 가능하면 하드웨어 AGC(자동 음량 조절)도 함께 켭니다.
        try {
            if (AutomaticGainControl.isAvailable()) {
                val agc = AutomaticGainControl.create(record.audioSessionId)
                if (agc != null) {
                    agc.enabled = true
                    gainControl = agc
                }
            }
        } catch (e: Exception) {
            gainControl = null
        }

        synchronized(pcmOut) { pcmOut.reset() }
        stopRequested = false
        autoStopped = false
        recording = true
        audioRecord = record

        val thread = Thread({ recordLoop(record) }, "VoicePilotQueryRecorder")
        thread.isDaemon = true
        worker = thread
        thread.start()
        post { listener.onStarted() }
        return true
    }

    /**
     * 녹음을 멈추고 메모리의 소리를 WAV(16kHz 16-bit 모노) 바이트로 돌려줍니다.
     * 너무 짧거나 녹음 중이 아니면 null.
     */
    fun stop(): ByteArray? {
        if (!recording && worker == null) return null
        stopRequested = true
        val thread = worker
        if (thread != null && thread !== Thread.currentThread()) {
            try {
                thread.join(1200L)
            } catch (e: InterruptedException) {
                Thread.currentThread().interrupt()
            }
        }
        recording = false
        worker = null
        liveLevel = 0f
        val pcm = synchronized(pcmOut) { pcmOut.toByteArray() }
        val minBytes = (SAMPLE_RATE * 2 * MIN_DURATION_MS / 1000).toInt()
        if (pcm.size < minBytes) return null
        // 0.5.1: 작은 목소리는 WAV 로 묶기 전에 자동으로 키워 Gemini 인식률을 높입니다.
        return encodeWav(normalizePcm16(pcm), SAMPLE_RATE)
    }

    /** 녹음을 버리고 아무것도 보내지 않습니다. */
    fun cancel() {
        stopRequested = true
        recording = false
        val record = audioRecord
        try {
            record?.stop()
        } catch (e: Exception) {
            // 무시합니다.
        }
        val thread = worker
        worker = null
        if (thread != null && thread !== Thread.currentThread()) {
            try {
                thread.join(600L)
            } catch (e: InterruptedException) {
                Thread.currentThread().interrupt()
            }
        }
        synchronized(pcmOut) { pcmOut.reset() }
        liveLevel = 0f
    }

    private fun recordLoop(record: AudioRecord) {
        val chunk = ShortArray(CHUNK_SAMPLES) // 100ms
        val maxChunks = (MAX_DURATION_MS / (CHUNK_MS)).toInt()
        var chunks = 0
        var finishedNormally = false
        try {
            record.startRecording()
            if (record.recordingState != AudioRecord.RECORDSTATE_RECORDING) {
                post { listener.onError(appContext.getString(R.string.log_voice_recorder_start_failed)) }
                return
            }
            while (!stopRequested && chunks < maxChunks) {
                val read = record.read(chunk, 0, chunk.size)
                if (read < 0) break
                if (read == 0) continue
                val bytes = ByteArray(read * 2)
                var sumSquares = 0.0
                for (i in 0 until read) {
                    val s = chunk[i].toInt()
                    sumSquares += s.toDouble() * s.toDouble()
                    bytes[i * 2] = (s and 0xFF).toByte()
                    bytes[i * 2 + 1] = ((s shr 8) and 0xFF).toByte()
                }
                // 0.5.4: 녹음 중에도 이퀄라이저가 목소리에 맞춰 움직이도록 크기를 갱신합니다.
                if (read > 0) {
                    val rms = kotlin.math.sqrt(sumSquares / read)
                    val norm = kotlin.math.sqrt((rms / 6000.0).coerceIn(0.0, 1.0)).toFloat()
                    liveLevel = liveLevel * 0.4f + norm * 0.6f
                }
                synchronized(pcmOut) { pcmOut.write(bytes, 0, bytes.size) }
                chunks++
                val fraction = (chunks.toFloat() / maxChunks.toFloat()).coerceIn(0f, 1f)
                post { listener.onProgress(fraction) }
            }
            finishedNormally = !stopRequested && chunks >= maxChunks
        } catch (e: Exception) {
            if (recording) {
                post {
                    listener.onError(
                        appContext.getString(
                            R.string.log_audio_read_failed_detail,
                            e.message ?: e.javaClass.simpleName
                        )
                    )
                }
            }
        } finally {
            try {
                record.stop()
            } catch (e: Exception) {
                // 이미 멈춘 경우는 무시합니다.
            }
            try {
                record.release()
            } catch (e: Exception) {
                // 무시합니다.
            }
            try {
                gainControl?.release()
            } catch (e: Exception) {
                // 무시합니다.
            }
            gainControl = null
            if (audioRecord === record) audioRecord = null
            recording = false
            if (finishedNormally && !autoStopped) {
                autoStopped = true
                worker = null
                val pcm = synchronized(pcmOut) { pcmOut.toByteArray() }
                val minBytes = (SAMPLE_RATE * 2 * MIN_DURATION_MS / 1000).toInt()
                val wav = if (pcm.size >= minBytes) encodeWav(normalizePcm16(pcm), SAMPLE_RATE) else null
                post {
                    if (wav != null) {
                        listener.onAutoStopped(wav)
                    } else {
                        listener.onError(appContext.getString(R.string.overlay_recording_too_short))
                    }
                }
            }
        }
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
     * 0.5.3: 핸즈프리 VAD 와 같은 마이크 소스를 씁니다 — 음성 인식용 VOICE_RECOGNITION 을 1순위로 쓰고,
     * 초기화에 실패하면 일반 MIC 로 폴백합니다. (통화용 소스는 노이즈 억제가 강해 작은 목소리가 묻힘)
     */
    // 권한은 이 함수를 부르기 전(start())에 이미 확인합니다. (lint MissingPermission 오탐 방지)
    @SuppressLint("MissingPermission")
    private fun createAudioRecord(bufferBytes: Int): AudioRecord? {
        val sources = intArrayOf(
            MediaRecorder.AudioSource.VOICE_RECOGNITION,
            MediaRecorder.AudioSource.MIC
        )
        for (source in sources) {
            val record = try {
                AudioRecord(
                    source,
                    SAMPLE_RATE,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT,
                    bufferBytes
                )
            } catch (e: Exception) {
                null
            } ?: continue
            if (record.state == AudioRecord.STATE_INITIALIZED) {
                return record
            }
            try {
                record.release()
            } catch (e: Exception) {
                // 무시합니다.
            }
        }
        return null
    }

    companion object {
        /** 0.5.4: 지금 녹음 중인 목소리 크기 (0..1). 떠 있는 이퀄라이저가 실시간으로 읽습니다. */
        @Volatile
        var liveLevel: Float = 0f

        const val SAMPLE_RATE = 16000
        const val MAX_DURATION_MS = 8_000L
        const val MIN_DURATION_MS = 300L

        private const val CHUNK_MS = 100L
        private const val CHUNK_SAMPLES = 1600 // 16kHz 에서 100ms (1600 샘플)

        // 0.5.1: 작은 목소리 자동 음량 증폭 (Software Auto-Gain / Normalization)
        const val AUTO_GAIN_TARGET_PEAK = 20_000 // 목표 피크 진폭 (약 -4dBFS)
        const val AUTO_GAIN_MAX_MULTIPLIER = 6.0 // 최대 선형 증폭 배율
        const val AUTO_GAIN_MIN_PEAK = 120 // 이보다 작으면 완전 무음/초저잡음으로 보고 증폭하지 않음

        /**
         * 0.5.1: 16-bit PCM(리틀엔디언) 샘플의 피크 진폭을 측정해
         * 목표 피크(20000)까지 최대 6배로 선형 증폭합니다. [-32767, 32767] 로 클리핑해 안전합니다.
         * 피크가 이미 목표 이상이면 그대로 두고, 피크 < 120 인 완전 무음/초저잡음도 그대로 둡니다.
         */
        fun normalizePcm16(pcm: ByteArray): ByteArray {
            if (pcm.size < 2) return pcm
            var peak = 0
            var i = 0
            while (i + 1 < pcm.size) {
                val lo = pcm[i].toInt() and 0xFF
                val hi = pcm[i + 1].toInt()
                val v = (hi shl 8) or lo
                val a = if (v < 0) -v else v
                if (a > peak) peak = a
                i += 2
            }
            if (peak < AUTO_GAIN_MIN_PEAK) return pcm
            var gain = AUTO_GAIN_TARGET_PEAK.toDouble() / peak.toDouble()
            if (gain > AUTO_GAIN_MAX_MULTIPLIER) gain = AUTO_GAIN_MAX_MULTIPLIER
            if (gain <= 1.0) return pcm
            val out = ByteArray(pcm.size)
            i = 0
            while (i + 1 < pcm.size) {
                val lo = pcm[i].toInt() and 0xFF
                val hi = pcm[i + 1].toInt()
                val v = (hi shl 8) or lo
                var scaled = (v * gain).toInt()
                if (scaled > 32767) scaled = 32767
                if (scaled < -32767) scaled = -32767
                out[i] = (scaled and 0xFF).toByte()
                out[i + 1] = ((scaled shr 8) and 0xFF).toByte()
                i += 2
            }
            return out
        }

        /** 16-bit 모노 PCM 데이터를 WAV(RIFF) 파일 바이트로 감쌉니다. */
        fun encodeWav(pcm: ByteArray, sampleRate: Int): ByteArray {
            val channels = 1
            val bitsPerSample = 16
            val byteRate = sampleRate * channels * bitsPerSample / 8
            val blockAlign = channels * bitsPerSample / 8
            val dataSize = pcm.size
            val chunkSize = 36 + dataSize

            val out = ByteArrayOutputStream(44 + dataSize)
            fun writeAscii(text: String) {
                out.write(text.toByteArray(Charsets.US_ASCII))
            }
            fun writeIntLE(value: Int) {
                out.write(value and 0xFF)
                out.write((value shr 8) and 0xFF)
                out.write((value shr 16) and 0xFF)
                out.write((value shr 24) and 0xFF)
            }
            fun writeShortLE(value: Int) {
                out.write(value and 0xFF)
                out.write((value shr 8) and 0xFF)
            }

            writeAscii("RIFF")
            writeIntLE(chunkSize)
            writeAscii("WAVE")
            writeAscii("fmt ")
            writeIntLE(16)
            writeShortLE(1) // PCM
            writeShortLE(channels)
            writeIntLE(sampleRate)
            writeIntLE(byteRate)
            writeShortLE(blockAlign)
            writeShortLE(bitsPerSample)
            writeAscii("data")
            writeIntLE(dataSize)
            out.write(pcm, 0, pcm.size)
            return out.toByteArray()
        }
    }
}
