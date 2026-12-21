package com.jihoon.voicepilot

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import androidx.core.content.FileProvider
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL

/**
 * VoicePilot 4.2: 앱 안에서 새 버전을 확인하고, APK 를 내려받아 설치 화면을 여는 도우미.
 *
 *  - [installedVersionCode] / [installedVersionName]: 이 폰에 설치된 VoicePilot 버전
 *  - [hasUpdate]: 원격 설정(config.json)의 latestVersionCode 와 비교
 *  - [downloadApk]: HttpURLConnection 으로 APK 를 앱 전용 저장소(filesDir/apk)에 내려받음
 *  - [installApk]: FileProvider(content://…/fileprovider/apk/…) URI 로 시스템 설치 화면을 엶
 *    '출처를 알 수 없는 앱 설치' 권한이 없으면 설정 화면을 열고, 돌아왔을 때 이어서 설치할 수 있게
 *    경로를 SharedPreferences 에 기억해 둡니다.
 */
object AppUpdater {

    private const val PREFS_NAME = "voicepilot_updater"
    private const val KEY_PENDING_APK = "pending_apk_path"
    private const val APK_DIR_NAME = "apk"
    private const val APK_FILE_NAME = "VoicePilot-update.apk"

    private const val CONNECT_TIMEOUT_MS = 15_000
    private const val READ_TIMEOUT_MS = 30_000
    private const val MAX_REDIRECTS = 5
    private const val MIN_APK_BYTES = 100_000L

    enum class InstallResult { STARTED, NEED_PERMISSION, FAILED }

    data class DownloadResult(val ok: Boolean, val file: File? = null, val error: String? = null)

    private val mainHandler = Handler(Looper.getMainLooper())

    /** 이 폰에 설치된 앱의 versionCode (실패 시 0) */
    fun installedVersionCode(context: Context): Long {
        return try {
            val info = context.packageManager.getPackageInfo(context.packageName, 0)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                info.longVersionCode
            } else {
                @Suppress("DEPRECATION")
                info.versionCode.toLong()
            }
        } catch (e: Exception) {
            0L
        }
    }

    /** 이 폰에 설치된 앱의 versionName (실패 시 빈 문자열) */
    fun installedVersionName(context: Context): String {
        return try {
            val info = context.packageManager.getPackageInfo(context.packageName, 0)
            info.versionName ?: ""
        } catch (e: Exception) {
            ""
        }
    }

    /** 원격 설정의 최신 버전이 지금 설치된 버전보다 높은지 */
    fun hasUpdate(context: Context, config: RemoteConfigManager.Config): Boolean {
        return config.latestVersionCode > 0 &&
            config.latestVersionCode.toLong() > installedVersionCode(context)
    }

    fun apkUrl(config: RemoteConfigManager.Config): String =
        config.apkUrl.ifBlank { RemoteConfigManager.APK_FALLBACK_URL }

    /** 이전에 내려받아 둔 APK 파일 위치 */
    fun downloadedApkFile(context: Context): File =
        File(File(context.applicationContext.filesDir, APK_DIR_NAME), APK_FILE_NAME)

    // ------------------------------------------------------------------ 다운로드

    /**
     * APK 를 백그라운드 스레드로 내려받습니다.
     * [onProgress] 와 [onDone] 은 메인 스레드에서 불립니다. 진행률을 모르면 percent = -1.
     */
    fun downloadApk(
        context: Context,
        url: String,
        onProgress: (Int) -> Unit,
        onDone: (DownloadResult) -> Unit
    ) {
        val app = context.applicationContext
        val thread = Thread({
            val result = try {
                downloadToFile(app, url) { percent ->
                    mainHandler.post { onProgress(percent) }
                }
            } catch (e: Exception) {
                DownloadResult(false, null, e.message ?: e.javaClass.simpleName)
            }
            mainHandler.post { onDone(result) }
        }, "VoicePilotApkDownload")
        thread.isDaemon = true
        thread.start()
    }

    private fun downloadToFile(app: Context, url: String, onProgress: (Int) -> Unit): DownloadResult {
        val dir = File(app.filesDir, APK_DIR_NAME)
        if (!dir.exists()) dir.mkdirs()
        val target = File(dir, APK_FILE_NAME)
        val temp = File(dir, "$APK_FILE_NAME.tmp")
        try {
            if (temp.exists()) temp.delete()
        } catch (e: Exception) {
            // 무시합니다.
        }

        var currentUrl = url
        var connection: HttpURLConnection? = null
        try {
            var hops = 0
            while (true) {
                connection = (URL(currentUrl).openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"
                    connectTimeout = CONNECT_TIMEOUT_MS
                    readTimeout = READ_TIMEOUT_MS
                    instanceFollowRedirects = false
                    setRequestProperty(
                        "Accept",
                        "application/vnd.android.package-archive, application/octet-stream, */*"
                    )
                    setRequestProperty("User-Agent", "VoicePilot-Android")
                }
                val code = connection.responseCode
                if (code in 300..399 && hops < MAX_REDIRECTS) {
                    val location = connection.getHeaderField("Location")
                    connection.disconnect()
                    if (location.isNullOrBlank()) {
                        return DownloadResult(false, null, "HTTP $code (no redirect location)")
                    }
                    currentUrl = URL(URL(currentUrl), location).toString()
                    hops++
                    continue
                }
                if (code !in 200..299) {
                    connection.disconnect()
                    return DownloadResult(false, null, "HTTP $code")
                }

                val total = connection.contentLengthLong
                var written = 0L
                var lastPercent = -2
                connection.inputStream.use { input ->
                    FileOutputStream(temp).use { out ->
                        val buf = ByteArray(16 * 1024)
                        while (true) {
                            val n = input.read(buf)
                            if (n < 0) break
                            out.write(buf, 0, n)
                            written += n
                            val percent = if (total > 0) {
                                ((written * 100) / total).toInt().coerceIn(0, 100)
                            } else {
                                -1
                            }
                            if (percent != lastPercent) {
                                lastPercent = percent
                                onProgress(percent)
                            }
                        }
                        out.flush()
                    }
                }
                connection.disconnect()

                if (written < MIN_APK_BYTES) {
                    try {
                        temp.delete()
                    } catch (e: Exception) {
                        // 무시합니다.
                    }
                    return DownloadResult(false, null, "file too small ($written bytes)")
                }
                try {
                    if (target.exists()) target.delete()
                } catch (e: Exception) {
                    // 무시합니다.
                }
                if (!temp.renameTo(target)) {
                    try {
                        temp.delete()
                    } catch (e: Exception) {
                        // 무시합니다.
                    }
                    return DownloadResult(false, null, "could not save the downloaded file")
                }
                onProgress(100)
                return DownloadResult(true, target)
            }
        } catch (e: Exception) {
            try {
                temp.delete()
            } catch (e2: Exception) {
                // 무시합니다.
            }
            return DownloadResult(false, null, e.message ?: e.javaClass.simpleName)
        } finally {
            try {
                connection?.disconnect()
            } catch (e: Exception) {
                // 무시합니다.
            }
        }
    }

    // ------------------------------------------------------------------ 설치

    /** '출처를 알 수 없는 앱 설치' 권한이 있는지 (Android 8+) */
    fun canInstallPackages(context: Context): Boolean {
        return try {
            context.packageManager.canRequestPackageInstalls()
        } catch (e: Exception) {
            true
        }
    }

    /** 이 앱의 '출처를 알 수 없는 앱 설치' 설정 화면을 엶 */
    fun openInstallPermissionSettings(context: Context) {
        try {
            val intent = Intent(
                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:${context.packageName}")
            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
        } catch (e: Exception) {
            try {
                context.startActivity(
                    Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
            } catch (e2: Exception) {
                // 설정 화면도 열 수 없으면 무시합니다. (MainActivity 가 상태 문구로 알려 줌)
            }
        }
    }

    /**
     * 내려받은 APK 의 시스템 설치 화면을 엽니다.
     * 권한이 없으면 경로를 기억해 두고 설정 화면을 열며 [InstallResult.NEED_PERMISSION] 을 돌려줍니다.
     */
    fun installApk(context: Context, apkFile: File): InstallResult {
        if (!apkFile.exists()) return InstallResult.FAILED
        if (!canInstallPackages(context)) {
            savePendingInstall(context, apkFile.absolutePath)
            openInstallPermissionSettings(context)
            return InstallResult.NEED_PERMISSION
        }
        return try {
            val uri = FileProvider.getUriForFile(
                context,
                "${context.packageName}.fileprovider",
                apkFile
            )
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
            InstallResult.STARTED
        } catch (e: Exception) {
            InstallResult.FAILED
        }
    }

    fun savePendingInstall(context: Context, path: String) {
        prefs(context).edit().putString(KEY_PENDING_APK, path).apply()
    }

    fun pendingInstallPath(context: Context): String? =
        prefs(context).getString(KEY_PENDING_APK, null)

    fun clearPendingInstall(context: Context) {
        prefs(context).edit().remove(KEY_PENDING_APK).apply()
    }

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
}
