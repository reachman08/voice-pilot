package com.jihoon.voicepilot

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Handler
import android.os.Looper

/**
 * VoicePilot 4.2: 유튜브·음악 등 다른 앱의 미디어 소리를 잠깐 줄이거나 멈추는 오디오 포커스 도우미.
 *
 * - [MODE_DUCK]  `AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK` — 미디어 소리를 잠깐 줄입니다(음성 인식용).
 * - [MODE_PAUSE] `AUDIOFOCUS_GAIN_TRANSIENT` — 미디어를 잠깐 멈춥니다(더블탭 즉시 듣기).
 * - [abandon] 하면 다른 앱이 원래 소리로 자연스럽게 돌아옵니다.
 *
 * 대기(캘리브레이션) 중에는 절대 포커스를 잡지 않고, 사용자 발화가 감지되거나 강제 듣기를
 * 시작한 순간에만 [request] 를 부릅니다.
 */
class MediaAudioFocus(context: Context) {

    companion object {
        const val MODE_NONE = 0
        const val MODE_DUCK = 1
        const val MODE_PAUSE = 2
    }

    private val audioManager: AudioManager? =
        context.applicationContext.getSystemService(Context.AUDIO_SERVICE) as? AudioManager

    private val mainHandler = Handler(Looper.getMainLooper())
    private val focusListener = AudioManager.OnAudioFocusChangeListener { /* 외부 변화는 무시하고 유지 */ }

    private var focusRequest: AudioFocusRequest? = null
    private var mode: Int = MODE_NONE

    val currentMode: Int
        get() = synchronized(this) { mode }

    /**
     * 미디어 포커스를 요청합니다. 이미 같은(또는 더 강한) 모드로 잡고 있으면 그대로 유지합니다.
     * 실제로 새로 요청이 들어갔거나 모드가 바뀐 경우 true 를 돌려줍니다.
     */
    @Synchronized
    fun request(newMode: Int): Boolean {
        if (newMode != MODE_DUCK && newMode != MODE_PAUSE) return false
        if (mode == newMode) return false
        if (mode == MODE_PAUSE && newMode == MODE_DUCK) return false
        val am = audioManager ?: return false

        releaseInternal(am)

        val gain = if (newMode == MODE_PAUSE) {
            AudioManager.AUDIOFOCUS_GAIN_TRANSIENT
        } else {
            AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK
        }
        val attrs = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_MEDIA)
            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
            .build()
        return try {
            val req = AudioFocusRequest.Builder(gain)
                .setAudioAttributes(attrs)
                .setAcceptsDelayedFocusGain(false)
                .setOnAudioFocusChangeListener(focusListener, mainHandler)
                .build()
            val result = am.requestAudioFocus(req)
            if (result == AudioManager.AUDIOFOCUS_REQUEST_GRANTED) {
                focusRequest = req
                mode = newMode
                true
            } else {
                focusRequest = null
                mode = MODE_NONE
                false
            }
        } catch (e: Exception) {
            focusRequest = null
            mode = MODE_NONE
            false
        }
    }

    /** 포커스를 해제해 다른 앱(유튜브 등) 소리가 원래대로 돌아오게 합니다. */
    @Synchronized
    fun abandon() {
        val am = audioManager ?: run {
            focusRequest = null
            mode = MODE_NONE
            return
        }
        releaseInternal(am)
    }

    private fun releaseInternal(am: AudioManager) {
        val req = focusRequest
        focusRequest = null
        mode = MODE_NONE
        if (req != null) {
            try {
                am.abandonAudioFocusRequest(req)
            } catch (e: Exception) {
                // 무시합니다.
            }
        }
    }
}
