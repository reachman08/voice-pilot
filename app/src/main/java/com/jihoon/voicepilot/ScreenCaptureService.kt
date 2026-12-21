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
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.Image
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.Looper
import android.view.WindowManager
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.util.concurrent.TimeUnit
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

/**
 * 화면 캡처(MediaProjection) 포그라운드 서비스입니다.
 *
 * 두 가지 모드를 지원합니다.
 *  1) 1회성 테스트 ([start]): 첫 프레임 1장의 크기(px, KB)만 로그에 남기고 스스로 종료합니다.
 *  2) 세션 유지(Keep-alive) 캡처 ([startSession]): MediaProjection · VirtualDisplay · ImageReader 를
 *     서비스 안에 계속 살려 두고, [captureJpeg] 를 부를 때마다 최신 프레임 1장을
 *     JPEG(품질 70, 긴 변 maxDim 이하로 리사이즈)로 즉시 돌려줍니다. (3단계 Gemini 화면 보고용)
 *
 * - Android 14(API 34)+ 규칙: startForeground(..., FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION) 를
 *   먼저 호출하고, createVirtualDisplay 전에 MediaProjection.Callback 을 등록합니다.
 * - Android 14+ 에서 공유 토큰이 만료되거나 권한이 취소되면 onStop 콜백이 불립니다.
 *   이때 크래시 없이 세션을 정리하고, [captureJpeg] 는 null 을 돌려줍니다.
 *   (UI 는 화면 캡처 없이 UI 트리 텍스트만으로 Gemini 에 질문하도록 폴백합니다.)
 */
class ScreenCaptureService : Service() {

    private var mediaProjection: MediaProjection? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var imageReader: ImageReader? = null
    private var captureThread: HandlerThread? = null
    private var captureHandler: Handler? = null

    /** 세션 유지 모드인지 (true 면 캡처 요청을 기다리며 서비스를 살려 둡니다) */
    @Volatile
    private var keepAliveSession = false

    /** 지금 화면 캡처 세션이 살아 있는지 (captureJpeg 를 쓸 수 있는 상태인지) */
    @Volatile
    private var captureReady = false

    private val serviceLock = Any()

    /** 아직 처리 중인 캡처 요청 1건. ImageReader 콜백이 최신 프레임을 JPEG 로 만들어 돌려줍니다. */
    private class PendingRequest(val maxDim: Int, val quality: Int) {
        val lock = ReentrantLock()
        val condition = lock.newCondition()
        var done = false
        var result: ByteArray? = null
    }

    @Volatile
    private var pendingRequest: PendingRequest? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        instance = this
        createChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        startForeground(
            NOTIFICATION_ID,
            buildNotification(getString(R.string.capture_notification_preparing)),
            ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
        )

        val resultCode = intent?.getIntExtra(EXTRA_RESULT_CODE, Activity.RESULT_CANCELED)
            ?: Activity.RESULT_CANCELED
        val resultData = intent?.getParcelableExtra(EXTRA_RESULT_DATA, Intent::class.java)
        val keepAlive = intent?.getBooleanExtra(EXTRA_KEEP_ALIVE, false) ?: false

        if (resultCode != Activity.RESULT_OK || resultData == null) {
            VoicePilotLog.add(getString(R.string.log_capture_failed_no_result))
            stopSelf()
            return START_NOT_STICKY
        }

        // 이전 캡처가 남아 있으면(새 동의 토큰으로 다시 시작한 경우) 안전하게 정리합니다.
        releaseCapture()

        if (!startProjection(resultCode, resultData, keepAlive)) {
            stopSelf()
            return START_NOT_STICKY
        }
        return START_NOT_STICKY
    }

    private fun startProjection(resultCode: Int, resultData: Intent, keepAlive: Boolean): Boolean {
        val manager = getSystemService(MediaProjectionManager::class.java)
        val projection = try {
            manager.getMediaProjection(resultCode, resultData)
        } catch (e: Exception) {
            VoicePilotLog.add(
                getString(R.string.log_capture_session_failed, e.message ?: e.javaClass.simpleName)
            )
            null
        }
        if (projection == null) {
            VoicePilotLog.add(getString(R.string.log_capture_failed_no_projection))
            return false
        }

        val thread = captureThread ?: HandlerThread("VoicePilotCapture").also {
            it.start()
            captureThread = it
            captureHandler = Handler(it.looper)
        }
        val handler = captureHandler ?: Handler(thread.looper)

        val metrics = getSystemService(WindowManager::class.java).currentWindowMetrics
        val width = metrics.bounds.width()
        val height = metrics.bounds.height()
        val densityDpi = resources.displayMetrics.densityDpi
        if (width <= 0 || height <= 0) {
            VoicePilotLog.add(getString(R.string.log_capture_session_failed, "invalid screen size"))
            try {
                projection.stop()
            } catch (e: Exception) {
                // 무시합니다.
            }
            return false
        }

        // Android 14+ 에서는 createVirtualDisplay 전에 콜백을 반드시 등록해야 합니다.
        projection.registerCallback(object : MediaProjection.Callback() {
            override fun onStop() {
                // 이전 캡처를 정리하려고 우리가 멈춘 경우(이미 새 projection 으로 교체됨)는 무시합니다.
                if (mediaProjection !== projection) return
                // 공유 토큰 만료·사용자의 화면 공유 중지 등
                VoicePilotLog.add(getString(R.string.log_capture_projection_stopped))
                stopSelf()
            }
        }, Handler(Looper.getMainLooper()))

        val reader = try {
            ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, 2)
        } catch (e: Exception) {
            VoicePilotLog.add(
                getString(R.string.log_capture_session_failed, e.message ?: e.javaClass.simpleName)
            )
            try {
                projection.stop()
            } catch (e2: Exception) {
                // 무시합니다.
            }
            return false
        }

        mediaProjection = projection
        imageReader = reader
        keepAliveSession = keepAlive

        reader.setOnImageAvailableListener({ r ->
            handleImageAvailable(r)
        }, handler)

        val display = try {
            projection.createVirtualDisplay(
                "VoicePilotVirtualDisplay",
                width,
                height,
                densityDpi,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                reader.surface,
                null,
                handler
            )
        } catch (e: Exception) {
            VoicePilotLog.add(
                getString(R.string.log_capture_session_failed, e.message ?: e.javaClass.simpleName)
            )
            null
        }
        if (display == null) {
            releaseCapture()
            return false
        }
        virtualDisplay = display
        captureReady = true

        if (keepAlive) {
            VoicePilotLog.add(getString(R.string.log_capture_session_started, width, height))
            updateNotification(getString(R.string.capture_notification_session))
        } else {
            VoicePilotLog.add(getString(R.string.log_capture_started, width, height, densityDpi))
            updateNotification(getString(R.string.capture_notification_waiting))
        }
        return true
    }

    /** ImageReader 에 새 프레임이 들어올 때마다 호출됩니다. (캡처 스레드) */
    private fun handleImageAvailable(reader: ImageReader) {
        val image = try {
            reader.acquireLatestImage()
        } catch (e: Exception) {
            null
        } ?: return
        try {
            if (keepAliveSession) {
                // 평소에는 프레임을 바로 버려 메모리를 쓰지 않고, 요청이 있을 때만 JPEG 로 만듭니다.
                val request = pendingRequest
                if (request != null && pendingRequest === request) {
                    pendingRequest = null
                    val jpeg = try {
                        imageToJpeg(image, request.maxDim, request.quality)
                    } catch (e: Exception) {
                        null
                    }
                    deliver(request, jpeg)
                }
            } else {
                // 1회성 테스트: 크기만 로그로 남기고 서비스를 끝냅니다.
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
                } catch (e: Exception) {
                    VoicePilotLog.add(getString(R.string.log_capture_session_failed, e.message ?: e.javaClass.simpleName))
                }
                reader.setOnImageAvailableListener(null, null)
                Handler(Looper.getMainLooper()).post { stopSelf() }
            }
        } finally {
            try {
                image.close()
            } catch (e: Exception) {
                // 무시합니다.
            }
        }
    }

    /**
     * 최신 화면 프레임 1장을 JPEG(품질 [quality], 긴 변 [maxDim] px 이하)로 돌려줍니다.
     * 세션이 꺼져 있거나 토큰이 만료됐거나 프레임이 오지 않으면 null 을 돌려줍니다. (절대 예외를 던지지 않음)
     * 반드시 백그라운드 스레드에서 부르세요. (최대 약 1.2초 기다립니다)
     */
    private fun captureLatestJpeg(maxDim: Int, quality: Int): ByteArray? {
        if (!keepAliveSession || !captureReady) return null
        imageReader ?: return null

        val request = PendingRequest(maxDim, quality)
        pendingRequest = request
        val lock = request.lock
        lock.lock()
        try {
            var waitedMs = 0L
            while (!request.done && waitedMs < CAPTURE_TIMEOUT_MS) {
                try {
                    if (!request.condition.await(POLL_STEP_MS, TimeUnit.MILLISECONDS)) {
                        waitedMs += POLL_STEP_MS
                    } else {
                        waitedMs = CAPTURE_TIMEOUT_MS
                    }
                } catch (e: InterruptedException) {
                    Thread.currentThread().interrupt()
                    break
                }
            }
            if (pendingRequest === request) pendingRequest = null
            return if (request.done) request.result else null
        } finally {
            lock.unlock()
        }
    }

    private fun deliver(request: PendingRequest, bytes: ByteArray?) {
        request.lock.withLock {
            request.result = bytes
            request.done = true
            request.condition.signalAll()
        }
    }

    /** Image(RGBA_8888) → 리사이즈 → JPEG 바이트 */
    private fun imageToJpeg(image: Image, maxDimRaw: Int, qualityRaw: Int): ByteArray? {
        val width = image.width
        val height = image.height
        if (width <= 0 || height <= 0) return null
        val plane = image.planes[0]
        val buffer = plane.buffer
        val pixelStride = plane.pixelStride
        val rowStride = plane.rowStride

        val bitmap: Bitmap = if (pixelStride == 4 && rowStride == width * 4) {
            val bmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
            buffer.rewind()
            bmp.copyPixelsFromBuffer(buffer)
            bmp
        } else {
            val packed = ByteArray(width * height * 4)
            val rowBytes = ByteArray(width * 4)
            val rowStrideBytes = width * pixelStride
            for (row in 0 until height) {
                val rowStart = row * rowStride
                if (rowStart + rowStrideBytes > buffer.limit()) break
                buffer.position(rowStart)
                buffer.get(rowBytes, 0, rowStrideBytes)
                System.arraycopy(rowBytes, 0, packed, row * width * 4, rowStrideBytes)
            }
            val bmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
            bmp.copyPixelsFromBuffer(ByteBuffer.wrap(packed))
            bmp
        }

        val maxDim = maxDimRaw.coerceIn(256, 4096)
        val quality = qualityRaw.coerceIn(10, 100)
        val longSide = maxOf(bitmap.width, bitmap.height)
        val target: Bitmap = if (longSide > maxDim) {
            val scale = maxDim.toFloat() / longSide.toFloat()
            val newW = (bitmap.width * scale).toInt().coerceAtLeast(1)
            val newH = (bitmap.height * scale).toInt().coerceAtLeast(1)
            val scaled = Bitmap.createScaledBitmap(bitmap, newW, newH, true)
            if (scaled !== bitmap) bitmap.recycle()
            scaled
        } else {
            bitmap
        }

        val out = ByteArrayOutputStream()
        target.compress(Bitmap.CompressFormat.JPEG, quality, out)
        target.recycle()
        return out.toByteArray()
    }

    override fun onDestroy() {
        instance = null
        releaseCapture()
        captureThread?.quitSafely()
        captureThread = null
        captureHandler = null
        VoicePilotLog.add(getString(R.string.log_capture_service_ended))
        try {
            stopForeground(STOP_FOREGROUND_REMOVE)
        } catch (e: Exception) {
            // 무시합니다.
        }
        super.onDestroy()
    }

    /** MediaProjection · VirtualDisplay · ImageReader 를 안전하게 정리합니다. (여러 번 불러도 안전) */
    private fun releaseCapture() {
        captureReady = false
        keepAliveSession = false
        val pending = pendingRequest
        pendingRequest = null
        if (pending != null) deliver(pending, null)

        synchronized(serviceLock) {
            val reader = imageReader
            imageReader = null
            try {
                reader?.setOnImageAvailableListener(null, null)
            } catch (e: Exception) {
                // 무시합니다.
            }
            val display = virtualDisplay
            virtualDisplay = null
            try {
                display?.release()
            } catch (e: Exception) {
                // 무시합니다.
            }
            try {
                reader?.close()
            } catch (e: Exception) {
                // 무시합니다.
            }
            val projection = mediaProjection
            mediaProjection = null
            try {
                projection?.stop()
            } catch (e: Exception) {
                // 무시합니다.
            }
        }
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
        try {
            val manager = getSystemService(NotificationManager::class.java)
            manager.notify(NOTIFICATION_ID, buildNotification(text))
        } catch (e: Exception) {
            // 알림 갱신 실패는 무시합니다.
        }
    }

    companion object {
        const val EXTRA_RESULT_CODE = "capture_result_code"
        const val EXTRA_RESULT_DATA = "capture_result_data"
        const val EXTRA_KEEP_ALIVE = "capture_keep_alive"
        private const val CHANNEL_ID = "voicepilot_capture"
        private const val NOTIFICATION_ID = 1002
        private const val CAPTURE_TIMEOUT_MS = 1_200L
        private const val POLL_STEP_MS = 100L

        /** 화면 캡처 세션 기본 리사이즈(긴 변 px)와 JPEG 품질 */
        const val DEFAULT_MAX_DIM = 1024
        const val DEFAULT_JPEG_QUALITY = 70

        @Volatile
        private var instance: ScreenCaptureService? = null

        /** 메인 화면에서 화면 공유 동의를 받은 뒤 1회성 테스트로 시작합니다. */
        fun start(context: Context, resultCode: Int, data: Intent) {
            val intent = Intent(context, ScreenCaptureService::class.java)
                .putExtra(EXTRA_RESULT_CODE, resultCode)
                .putExtra(EXTRA_RESULT_DATA, data)
                .putExtra(EXTRA_KEEP_ALIVE, false)
            context.startForegroundService(intent)
        }

        /** 메인 화면에서 화면 공유 동의를 받은 뒤 세션 유지(Keep-alive) 캡처로 시작합니다. */
        fun startSession(context: Context, resultCode: Int, data: Intent) {
            val intent = Intent(context, ScreenCaptureService::class.java)
                .putExtra(EXTRA_RESULT_CODE, resultCode)
                .putExtra(EXTRA_RESULT_DATA, data)
                .putExtra(EXTRA_KEEP_ALIVE, true)
            context.startForegroundService(intent)
        }

        /** 세션 유지 캡처가 지금 살아 있는지 */
        fun isSessionActive(): Boolean = instance?.let { it.keepAliveSession && it.captureReady } == true

        /**
         * 최신 화면 프레임 1장을 JPEG 바이트로 돌려줍니다. (반드시 백그라운드 스레드에서 호출)
         * 세션 꺼짐·토큰 만료·권한 없음·실패 시 null.
         */
        fun captureJpeg(
            maxDim: Int = DEFAULT_MAX_DIM,
            quality: Int = DEFAULT_JPEG_QUALITY
        ): ByteArray? {
            val svc = instance ?: return null
            return try {
                svc.captureLatestJpeg(maxDim, quality)
            } catch (e: Exception) {
                null
            }
        }
    }
}
