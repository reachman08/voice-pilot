package com.jihoon.voicepilot

import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.Looper
import android.view.WindowManager

/**
 * 화면 캡처(MediaProjection) 1회 테스트용 포그라운드 서비스입니다.
 *
 * - Android 14(API 34)+ 규칙: startForeground(..., FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION) 를
 *   먼저 호출하고, createVirtualDisplay 전에 MediaProjection.Callback 을 등록합니다.
 * - 첫 프레임 1장을 받아 크기(px, KB)만 로그에 남기고 스스로 종료합니다.
 *   (2단계 이후에 이 ImageReader 를 계속 살려 두고 여러 장을 보내면 됩니다.)
 */
class ScreenCaptureService : Service() {

    private var mediaProjection: MediaProjection? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var imageReader: ImageReader? = null
    private var captureThread: HandlerThread? = null
    private var cleanedUp = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        createChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        startForeground(
            NOTIFICATION_ID,
            buildNotification(getString(R.string.capture_notification_preparing)),
            ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
        )

        val resultCode = intent?.getIntExtra(EXTRA_RESULT_CODE, Activity.RESULT_CANCELED) ?: Activity.RESULT_CANCELED
        val resultData = intent?.getParcelableExtra(EXTRA_RESULT_DATA, Intent::class.java)

        if (resultCode != Activity.RESULT_OK || resultData == null) {
            VoicePilotLog.add(getString(R.string.log_capture_failed_no_result))
            stopSelf()
            return START_NOT_STICKY
        }
        if (mediaProjection != null) {
            VoicePilotLog.add(getString(R.string.log_capture_already_running))
            return START_NOT_STICKY
        }

        val manager = getSystemService(MediaProjectionManager::class.java)
        val projection = manager.getMediaProjection(resultCode, resultData)
        if (projection == null) {
            VoicePilotLog.add(getString(R.string.log_capture_failed_no_projection))
            stopSelf()
            return START_NOT_STICKY
        }
        mediaProjection = projection

        // Android 14+ 에서는 createVirtualDisplay 전에 콜백을 반드시 등록해야 합니다.
        projection.registerCallback(object : MediaProjection.Callback() {
            override fun onStop() {
                VoicePilotLog.add(getString(R.string.log_capture_stopped))
                stopSelf()
            }
        }, Handler(Looper.getMainLooper()))

        val metrics = getSystemService(WindowManager::class.java).currentWindowMetrics
        val width = metrics.bounds.width()
        val height = metrics.bounds.height()
        val densityDpi = resources.displayMetrics.densityDpi

        val reader = ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, 2)
        imageReader = reader

        val thread = HandlerThread("VoicePilotCapture")
        thread.start()
        captureThread = thread
        val handler = Handler(thread.looper)

        reader.setOnImageAvailableListener({ r ->
            val image = r.acquireLatestImage()
            if (image != null) {
                try {
                    val plane = image.planes[0]
                    val buffer = plane.buffer
                    VoicePilotLog.add(
                        getString(
                            R.string.log_capture_success,
                            image.width,
                            image.height,
                            buffer.remaining() / 1024,
                            plane.rowStride,
                            plane.pixelStride
                        )
                    )
                } finally {
                    image.close()
                }
                r.setOnImageAvailableListener(null, null)
                Handler(Looper.getMainLooper()).post { stopSelf() }
            }
        }, handler)

        virtualDisplay = projection.createVirtualDisplay(
            "VoicePilotVirtualDisplay",
            width,
            height,
            densityDpi,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
            reader.surface,
            null,
            handler
        )

        VoicePilotLog.add(getString(R.string.log_capture_started, width, height, densityDpi))
        updateNotification(getString(R.string.capture_notification_waiting))
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        cleanup()
        VoicePilotLog.add(getString(R.string.log_capture_service_ended))
        super.onDestroy()
    }

    private fun cleanup() {
        if (cleanedUp) return
        cleanedUp = true
        imageReader?.setOnImageAvailableListener(null, null)
        virtualDisplay?.release()
        virtualDisplay = null
        imageReader?.close()
        imageReader = null
        captureThread?.quitSafely()
        captureThread = null
        val projection = mediaProjection
        mediaProjection = null
        projection?.stop()
    }

    private fun createChannel() {
        val channel = NotificationChannel(
            CHANNEL_ID,
            getString(R.string.capture_channel_name),
            NotificationManager.IMPORTANCE_LOW
        )
        channel.description = getString(R.string.capture_channel_desc)
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(channel)
    }

    private fun buildNotification(text: String): Notification {
        val openApp = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return Notification.Builder(this, CHANNEL_ID)
            .setContentTitle(getString(R.string.capture_notification_title))
            .setContentText(text)
            .setSmallIcon(R.drawable.ic_notification)
            .setOngoing(true)
            .setContentIntent(openApp)
            .build()
    }

    private fun updateNotification(text: String) {
        val manager = getSystemService(NotificationManager::class.java)
        manager.notify(NOTIFICATION_ID, buildNotification(text))
    }

    companion object {
        const val EXTRA_RESULT_CODE = "capture_result_code"
        const val EXTRA_RESULT_DATA = "capture_result_data"
        private const val CHANNEL_ID = "voicepilot_capture"
        private const val NOTIFICATION_ID = 1002

        /** 메인 화면에서 화면 공유 동의를 받은 뒤 이 함수로 서비스를 시작합니다. */
        fun start(context: Context, resultCode: Int, data: Intent) {
            val intent = Intent(context, ScreenCaptureService::class.java)
                .putExtra(EXTRA_RESULT_CODE, resultCode)
                .putExtra(EXTRA_RESULT_DATA, data)
            context.startForegroundService(intent)
        }
    }
}
