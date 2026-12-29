package com.jihoon.voicepilot

import android.content.Context
import android.os.Build
import android.util.Log
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * DaonVoice 0.7.0: 로컬 오류 기록 (최근 1건)
 *
 * - 처리되지 않은 예외로 앱이 죽기 직전에 `files/last_crash.txt` 에 시각·버전·기기·스레드·스택을 적고
 *   원래의 기본 처리기(Android 기본: 오류 대화상자·앱 종료)로 그대로 넘깁니다.
 * - **이 기기 안에만** 저장하고 어디로도 자동 전송하지 않습니다.
 * - 설정 화면의 "로컬 오류 기록" 카드에서 **복사**하거나 다른 앱으로 **공유·내보내기** 할 수 있습니다.
 * - 기록하다 실패해도 원래 오류 처리는 절대 막지 않습니다.
 */
object CrashLogger {

    const val FILE_NAME = "last_crash.txt"
    private const val TAG = "DaonVoiceCrash"
    private const val MAX_STORED_CHARS = 16_000
    private const val MAX_SHARED_CHARS = 8_000

    @Volatile
    private var installed = false

    /** 앱 시작 때 한 번 부르면 기본 예외 처리기를 감쌉니다. 여러 번 불러도 한 번만 겁니다. */
    fun install(context: Context) {
        if (installed) return
        synchronized(this) {
            if (installed) return
            val app = context.applicationContext
            val previous = Thread.getDefaultUncaughtExceptionHandler()
            Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
                try {
                    record(app, thread, throwable)
                } catch (_: Throwable) {
                    // 기록 실패가 원래 오류 처리를 막으면 안 됩니다.
                } finally {
                    if (previous != null) {
                        previous.uncaughtException(thread, throwable)
                    } else {
                        android.os.Process.killProcess(android.os.Process.myPid())
                    }
                }
            }
            installed = true
        }
    }

    private fun record(context: Context, thread: Thread, throwable: Throwable) {
        val text = buildReport(context, thread, throwable)
        val file = File(context.filesDir, FILE_NAME)
        file.writeText(text)
        Log.e(TAG, "uncaught exception recorded to $FILE_NAME", throwable)
    }

    /** 기록할 원문 문자열을 만듭니다. (테스트에서 기기 정보 없이 형식만 검사할 수 있게 분리) */
    internal fun buildReport(
        appLabel: String,
        versionName: String,
        versionCode: Long,
        device: String,
        threadName: String,
        throwable: Throwable,
        nowMs: Long = System.currentTimeMillis()
    ): String {
        val time = SimpleDateFormat("yyyy-MM-dd HH:mm:ss Z", Locale.US).format(Date(nowMs))
        val sw = StringWriter()
        val pw = PrintWriter(sw)
        pw.println("DaonVoice crash log")
        pw.println("time: $time")
        pw.println("app: $appLabel v$versionName ($versionCode)")
        pw.println("device: $device")
        pw.println("thread: $threadName")
        throwable.printStackTrace(pw)
        pw.flush()
        var text = sw.toString()
        if (text.length > MAX_STORED_CHARS) {
            text = text.substring(0, MAX_STORED_CHARS) + "\n…(truncated)"
        }
        return text
    }

    private fun buildReport(context: Context, thread: Thread, throwable: Throwable): String {
        var versionName = "?"
        var versionCode = 0L
        try {
            val info = context.packageManager.getPackageInfo(context.packageName, 0)
            versionName = info.versionName ?: "?"
            versionCode = info.longVersionCode
        } catch (_: Throwable) {
            // 버전을 못 읽어도 기록은 계속합니다.
        }
        val device = "${Build.MANUFACTURER} ${Build.MODEL} · Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})"
        return buildReport(
            appLabel = "DaonVoice (${context.packageName})",
            versionName = versionName,
            versionCode = versionCode,
            device = device,
            threadName = thread.name,
            throwable = throwable
        )
    }

    /** 저장된 오류 기록 파일 */
    fun crashFile(context: Context): File = File(context.applicationContext.filesDir, FILE_NAME)

    /** 저장된 오류 기록 원문. 파일이 없거나 비어 있으면 null. */
    fun read(context: Context): String? {
        return try {
            val file = crashFile(context)
            if (!file.exists() || file.length() == 0L) null else file.readText()
        } catch (_: Throwable) {
            null
        }
    }

    /** 헤더 한 줄(`time: ...` 등)의 값을 꺼냅니다. 없으면 null. */
    fun headerValue(text: String, key: String): String? =
        text.lineSequence()
            .firstOrNull { it.startsWith("$key: ") }
            ?.substringAfter(": ")
            ?.trim()
            ?.ifEmpty { null }

    /** 상태 줄에 보여 줄 시각 (헤더의 `time:` 값, 없으면 "?") */
    fun recordedAtLabel(text: String): String = headerValue(text, "time") ?: "?"

    /** 다른 앱으로 공유할 때 너무 길지 않게 자릅니다. */
    fun shareText(text: String): String =
        if (text.length > MAX_SHARED_CHARS) text.substring(0, MAX_SHARED_CHARS) + "\n…(truncated)" else text

    /** 저장된 오류 기록을 지웁니다. */
    fun clear(context: Context) {
        try {
            crashFile(context).delete()
        } catch (_: Throwable) {
            // 무시
        }
    }
}
