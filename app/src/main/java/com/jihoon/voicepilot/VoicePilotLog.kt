package com.jihoon.voicepilot

import android.util.Log
import java.text.SimpleDateFormat
import java.util.ArrayDeque
import java.util.Date
import java.util.Locale

/**
 * 앱 안에서 일어난 일을 최근 순으로 잠깐 들고 있는 간단한 로그입니다.
 * 메인 화면의 "실행 로그" 칸과 Android Studio 의 Logcat(VoicePilot 태그)에서 볼 수 있습니다.
 */
object VoicePilotLog {

    private const val TAG = "VoicePilot"
    private const val MAX_LINES = 80

    private val lines = ArrayDeque<String>()
    private val timeFormat = SimpleDateFormat("HH:mm:ss", Locale.US)

    /** 새 기록을 맨 앞에 추가합니다. (오래된 기록은 MAX_LINES 개를 넘으면 지워집니다) */
    @Synchronized
    fun add(message: String) {
        val line = timeFormat.format(Date()) + "  " + message
        lines.addFirst(line)
        while (lines.size > MAX_LINES) {
            lines.removeLast()
        }
        Log.d(TAG, message)
    }

    /** 지금까지 쌓인 기록을 최신 순으로 이어 붙인 문자열. 기록이 없으면 빈 문자열. */
    @Synchronized
    fun snapshot(): String = lines.joinToString("\n")
}
