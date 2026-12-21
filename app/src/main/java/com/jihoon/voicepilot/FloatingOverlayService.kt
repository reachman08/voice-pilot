package com.jihoon.voicepilot

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.PixelFormat
import android.os.Build
import android.os.IBinder
import android.provider.Settings
import android.view.Gravity
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.TextView

/**
 * 다른 앱 위에 드래그 가능한 작은 플로팅 창을 띄우는 포그라운드 서비스입니다.
 *
 * 창 구성: 제목(⠿ 끌어서 이동) + 상태 글자 + "UI 스캔" 버튼 + 빨간 "정지" 버튼.
 * - UI 스캔: 접근성 서비스로 현재 화면(맨 위에 있는 다른 앱)의 UI 요소를 읽어 표시합니다.
 * - 정지: 화면 캡처 서비스와 플로팅 창을 모두 멈춥니다.
 */
class FloatingOverlayService : Service() {

    private lateinit var windowManager: WindowManager
    private var overlayView: View? = null
    private lateinit var layoutParams: WindowManager.LayoutParams

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        windowManager = getSystemService(WindowManager::class.java)
        createChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }

        val notification = buildNotification()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }

        if (overlayView == null) {
            if (!Settings.canDrawOverlays(this)) {
                VoicePilotLog.add(getString(R.string.log_floating_start_failed_no_overlay))
                stopSelf()
                return START_NOT_STICKY
            }
            showOverlay()
        }
        return START_NOT_STICKY
    }

    private fun showOverlay() {
        val view = LayoutInflater.from(this).inflate(R.layout.overlay_floating, null)

        layoutParams = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = 24
            y = 160
        }

        val status = view.findViewById<TextView>(R.id.overlayStatus)
        val dragHandle = view.findViewById<TextView>(R.id.overlayDragHandle)

        // 제목 부분을 끌면 창이 손가락을 따라 움직입니다.
        dragHandle.setOnTouchListener(object : View.OnTouchListener {
            private var startX = 0
            private var startY = 0
            private var downRawX = 0f
            private var downRawY = 0f

            override fun onTouch(v: View?, event: MotionEvent): Boolean {
                when (event.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        startX = layoutParams.x
                        startY = layoutParams.y
                        downRawX = event.rawX
                        downRawY = event.rawY
                        return true
                    }
                    MotionEvent.ACTION_MOVE -> {
                        layoutParams.x = startX + (event.rawX - downRawX).toInt()
                        layoutParams.y = startY + (event.rawY - downRawY).toInt()
                        try {
                            windowManager.updateViewLayout(view, layoutParams)
                        } catch (e: Exception) {
                            // 창이 이미 사라진 순간이면 무시합니다.
                        }
                        return true
                    }
                    MotionEvent.ACTION_UP -> return true
                }
                return false
            }
        })

        view.findViewById<Button>(R.id.btnOverlayScan).setOnClickListener {
            status.text = getString(R.string.overlay_scanning)
            val summary = VoicePilotAccessibilityService.dumpCurrentUi(this)
            VoicePilotLog.add(getString(R.string.log_ui_scan_tag, summary))
            val preview = summary.lineSequence().take(4).joinToString("\n")
            status.text = preview.ifEmpty { getString(R.string.toast_ui_scan_none) }
        }

        view.findViewById<Button>(R.id.btnOverlayStop).setOnClickListener {
            VoicePilotLog.add(getString(R.string.log_floating_stop_pressed))
            stopService(Intent(this, ScreenCaptureService::class.java))
            stopSelf()
        }

        try {
            windowManager.addView(view, layoutParams)
            overlayView = view
            isRunning = true
            VoicePilotLog.add(getString(R.string.log_floating_overlay_shown))
        } catch (e: Exception) {
            VoicePilotLog.add(getString(R.string.log_floating_overlay_add_failed, e.message ?: e.javaClass.simpleName))
            overlayView = null
            isRunning = false
            stopSelf()
        }
    }

    override fun onDestroy() {
        val view = overlayView
        if (view != null) {
            try {
                windowManager.removeView(view)
            } catch (e: Exception) {
                // 이미 화면에서 사라졌으면 무시합니다.
            }
        }
        overlayView = null
        isRunning = false
        VoicePilotLog.add(getString(R.string.log_floating_stopped))
        super.onDestroy()
    }

    private fun createChannel() {
        val channel = NotificationChannel(
            CHANNEL_ID,
            getString(R.string.overlay_channel_name),
            NotificationManager.IMPORTANCE_LOW
        )
        channel.description = getString(R.string.overlay_channel_desc)
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(channel)
    }

    private fun buildNotification(): Notification {
        val openApp = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return Notification.Builder(this, CHANNEL_ID)
            .setContentTitle(getString(R.string.overlay_notification_title))
            .setContentText(getString(R.string.overlay_notification_text))
            .setSmallIcon(R.drawable.ic_notification)
            .setOngoing(true)
            .setContentIntent(openApp)
            .build()
    }

    companion object {
        const val ACTION_STOP = "com.jihoon.voicepilot.action.STOP_OVERLAY"
        private const val CHANNEL_ID = "voicepilot_overlay"
        private const val NOTIFICATION_ID = 1001

        /** 플로팅 창이 화면에 떠 있는지 여부 (메인 화면 상태 표시에 사용) */
        @Volatile
        var isRunning: Boolean = false
            private set
    }
}
