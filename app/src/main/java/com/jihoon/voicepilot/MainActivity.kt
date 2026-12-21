package com.jihoon.voicepilot

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.util.Log
import android.widget.Button
import android.widget.EditText
import android.widget.TextView
import android.widget.Toast

/**
 * VoicePilot 2단계 메인 화면.
 *
 * 1단계의 권한 4가지(다른 앱 위에 표시 / 접근성 서비스 / 마이크·알림 / 화면 캡처) 카드에 더해,
 * 2단계 로컬 동작(스크롤 ↓/↑, 박수 스크롤 ON/OFF, 앱 열기, 글자 입력)을 바로 시험해 볼 수 있는
 * 테스트 카드를 제공합니다.
 * 화면의 모든 글자는 res/values-언어/strings.xml 에서 가져오므로 기기 언어에 맞춰 자동으로 바뀝니다.
 */
class MainActivity : Activity() {

    private lateinit var tvOverlayStatus: TextView
    private lateinit var tvAccessibilityStatus: TextView
    private lateinit var tvPermissionStatus: TextView
    private lateinit var tvFloatingStatus: TextView
    private lateinit var tvScanResult: TextView
    private lateinit var tvLog: TextView
    private lateinit var tvAudioStatus: TextView

    private lateinit var btnClapToggle: Button
    private lateinit var etLaunchApp: EditText
    private lateinit var etTypeSource: EditText
    private lateinit var etTypeTarget: EditText

    private var lastUiScan: String? = null
    private var pendingEnableClapAfterGrant = false
    private val mainHandler = Handler(Looper.getMainLooper())

    private val audioStatusTicker = object : Runnable {
        override fun run() {
            refreshAudioStatus()
            mainHandler.postDelayed(this, AUDIO_STATUS_INTERVAL_MS)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        tvOverlayStatus = findViewById(R.id.tvOverlayStatus)
        tvAccessibilityStatus = findViewById(R.id.tvAccessibilityStatus)
        tvPermissionStatus = findViewById(R.id.tvPermissionStatus)
        tvFloatingStatus = findViewById(R.id.tvFloatingStatus)
        tvScanResult = findViewById(R.id.tvScanResult)
        tvLog = findViewById(R.id.tvLog)
        tvAudioStatus = findViewById(R.id.tvAudioStatus)

        btnClapToggle = findViewById(R.id.btnClapToggle)
        etLaunchApp = findViewById(R.id.etLaunchApp)
        etTypeSource = findViewById(R.id.etTypeSource)
        etTypeTarget = findViewById(R.id.etTypeTarget)

        findViewById<Button>(R.id.btnOverlaySettings).setOnClickListener {
            openOverlaySettings()
        }
        findViewById<Button>(R.id.btnAccessibilitySettings).setOnClickListener {
            openAccessibilitySettings()
        }
        findViewById<Button>(R.id.btnRequestPermissions).setOnClickListener {
            requestMicAndNotification()
        }
        findViewById<Button>(R.id.btnCaptureTest).setOnClickListener {
            startCaptureTest()
        }
        findViewById<Button>(R.id.btnFloatingStart).setOnClickListener {
            startFloatingController()
        }
        findViewById<Button>(R.id.btnFloatingStop).setOnClickListener {
            stopFloatingController()
        }
        findViewById<Button>(R.id.btnUiScanTest).setOnClickListener {
            runUiScanTest()
        }
        findViewById<Button>(R.id.btnRefresh).setOnClickListener {
            refreshStatus()
        }

        // 2단계 로컬 동작 테스트
        findViewById<Button>(R.id.btnScrollTestDelayed).setOnClickListener {
            scrollDelayed()
        }
        findViewById<Button>(R.id.btnScrollTestNow).setOnClickListener {
            scrollNow(down = true)
        }
        findViewById<Button>(R.id.btnScrollUpTest).setOnClickListener {
            scrollNow(down = false)
        }
        btnClapToggle.setOnClickListener {
            onClapToggleClicked()
        }
        findViewById<Button>(R.id.btnLaunchApp).setOnClickListener {
            launchAppFromInput()
        }
        findViewById<Button>(R.id.btnTypeTest).setOnClickListener {
            runTypeTest()
        }
    }

    override fun onResume() {
        super.onResume()
        refreshStatus()
        mainHandler.removeCallbacks(audioStatusTicker)
        mainHandler.post(audioStatusTicker)
    }

    override fun onPause() {
        mainHandler.removeCallbacks(audioStatusTicker)
        super.onPause()
    }

    override fun onDestroy() {
        mainHandler.removeCallbacksAndMessages(null)
        super.onDestroy()
    }

    // ---------------------------------------------------------------- 권한 상태

    private fun refreshStatus() {
        // 1. 다른 앱 위에 표시
        val overlayOk = Settings.canDrawOverlays(this)
        tvOverlayStatus.text = textOnOff(overlayOk)
        tvOverlayStatus.setTextColor(getColor(if (overlayOk) R.color.ok else R.color.bad))

        // 2. 접근성 서비스
        val accessibilityOk = isAccessibilityEnabled()
        tvAccessibilityStatus.text = textOnOff(accessibilityOk)
        tvAccessibilityStatus.setTextColor(getColor(if (accessibilityOk) R.color.ok else R.color.bad))

        // 3. 마이크 · 알림
        val micOk = checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        val notifOk = checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        val micText = getString(if (micOk) R.string.permission_granted else R.string.permission_denied)
        val notifText = getString(if (notifOk) R.string.permission_granted else R.string.permission_denied)
        tvPermissionStatus.text = getString(R.string.status_permissions_fmt, micText, notifText)
        tvPermissionStatus.setTextColor(getColor(if (micOk && notifOk) R.color.ok else R.color.bad))

        // 플로팅 컨트롤러
        val floatingOk = FloatingOverlayService.isRunning
        tvFloatingStatus.text = getString(if (floatingOk) R.string.status_floating_on else R.string.status_floating_off)
        tvFloatingStatus.setTextColor(getColor(if (floatingOk) R.color.ok else R.color.text_secondary))

        // 2단계: 마이크 감지 상태 · 박수 토글 버튼
        refreshAudioStatus()

        // UI 트리 테스트 결과 · 로그
        tvScanResult.text = lastUiScan ?: getString(R.string.placeholder_no_scan)
        val logText = VoicePilotLog.snapshot()
        tvLog.text = logText.ifEmpty { getString(R.string.placeholder_no_log) }
    }

    private fun refreshAudioStatus() {
        val micOk = checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        val clapOn = AudioTriggerEngine.isClapScrollEnabled(this)
        btnClapToggle.text = getString(if (clapOn) R.string.btn_clap_toggle_on else R.string.btn_clap_toggle_off)
        btnClapToggle.backgroundTintList =
            ColorStateList.valueOf(getColor(if (clapOn) R.color.ok else R.color.primary))

        val listening = AudioTriggerEngine.engineRunning
        val level = AudioTriggerEngine.soundLevelPercent
        val active = AudioTriggerEngine.soundActive
        tvAudioStatus.text = when {
            !micOk -> getString(R.string.audio_status_no_permission)
            listening && active -> getString(R.string.audio_status_sound_fmt, level)
            listening -> getString(R.string.audio_status_listening_fmt, level)
            else -> getString(R.string.audio_status_idle)
        }
        tvAudioStatus.setTextColor(getColor(if (listening) R.color.ok else R.color.text_secondary))
    }

    private fun textOnOff(on: Boolean): String =
        getString(if (on) R.string.status_on else R.string.status_off)

    private fun isAccessibilityEnabled(): Boolean {
        if (VoicePilotAccessibilityService.isRunning()) return true
        val enabled = Settings.Secure.getString(
            contentResolver,
            Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
        ) ?: return false
        val target = packageName + "/" + VoicePilotAccessibilityService::class.java.name
        return enabled.split(':').any { it.equals(target, ignoreCase = true) }
    }

    // ---------------------------------------------------------------- 설정 화면 이동

    private fun openOverlaySettings() {
        try {
            startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
        } catch (e: Exception) {
            try {
                startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION))
            } catch (e2: Exception) {
                Log.w("VoicePilot", "overlay settings not available", e2)
                Toast.makeText(this, R.string.toast_overlay_first, Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun openAccessibilitySettings() {
        try {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        } catch (e: Exception) {
            Log.w("VoicePilot", "accessibility settings not available", e)
        }
        Toast.makeText(this, R.string.toast_accessibility_hint, Toast.LENGTH_LONG).show()
    }

    // ---------------------------------------------------------------- 마이크 · 알림 권한

    private fun requestMicAndNotification() {
        val needed = ArrayList<String>()
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            needed.add(Manifest.permission.RECORD_AUDIO)
        }
        if (checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            needed.add(Manifest.permission.POST_NOTIFICATIONS)
        }
        if (needed.isEmpty()) {
            Toast.makeText(this, R.string.toast_permissions_already, Toast.LENGTH_SHORT).show()
            refreshStatus()
            return
        }
        requestPermissions(needed.toTypedArray(), REQUEST_CODE_PERMISSIONS)
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQUEST_CODE_PERMISSIONS) {
            val micOk = checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
            val notifOk = checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
            val micText = getString(if (micOk) R.string.log_permission_allowed else R.string.log_permission_denied)
            val notifText = getString(if (notifOk) R.string.log_permission_allowed else R.string.log_permission_denied)
            VoicePilotLog.add(getString(R.string.log_permission_result, micText, notifText))
            if (pendingEnableClapAfterGrant) {
                pendingEnableClapAfterGrant = false
                if (micOk) {
                    enableClapScroll()
                } else {
                    Toast.makeText(this, R.string.toast_mic_required_for_clap, Toast.LENGTH_LONG).show()
                }
            }
            refreshStatus()
        }
    }

    // ---------------------------------------------------------------- 화면 캡처 테스트

    @Suppress("DEPRECATION")
    private fun startCaptureTest() {
        val manager = getSystemService(MediaProjectionManager::class.java)
        startActivityForResult(manager.createScreenCaptureIntent(), REQUEST_CODE_CAPTURE)
        VoicePilotLog.add(getString(R.string.log_capture_consent_opened))
        refreshStatus()
    }

    @Deprecated("외부 라이브러리(AndroidX) 없이 기본 startActivityForResult 를 사용합니다.")
    @Suppress("DEPRECATION")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != REQUEST_CODE_CAPTURE) return

        if (resultCode == RESULT_OK && data != null) {
            VoicePilotLog.add(getString(R.string.log_capture_approved))
            ScreenCaptureService.start(this, resultCode, data)
        } else {
            VoicePilotLog.add(getString(R.string.log_capture_cancelled))
        }
        refreshStatus()
    }

    // ---------------------------------------------------------------- 플로팅 컨트롤러

    private fun startFloatingController() {
        if (!Settings.canDrawOverlays(this)) {
            Toast.makeText(this, R.string.toast_overlay_first, Toast.LENGTH_LONG).show()
            VoicePilotLog.add(getString(R.string.log_floating_start_failed_no_overlay))
            refreshStatus()
            return
        }
        if (FloatingOverlayService.isRunning) {
            Toast.makeText(this, R.string.toast_floating_already_running, Toast.LENGTH_SHORT).show()
            return
        }

        startForegroundService(Intent(this, FloatingOverlayService::class.java))
        VoicePilotLog.add(getString(R.string.log_floating_start_requested))
        tvFloatingStatus.text = getString(R.string.status_floating_starting)
        // 서비스가 실제로 창을 띄운 뒤 상태를 다시 읽습니다.
        mainHandler.postDelayed({ refreshStatus() }, 800L)
    }

    private fun stopFloatingController() {
        stopService(Intent(this, FloatingOverlayService::class.java))
        VoicePilotLog.add(getString(R.string.log_floating_stop_requested))
        mainHandler.postDelayed({ refreshStatus() }, 400L)
    }

    // ---------------------------------------------------------------- UI 트리 읽기 테스트

    private fun runUiScanTest() {
        val summary = VoicePilotAccessibilityService.dumpCurrentUi(this)
        lastUiScan = summary
        VoicePilotLog.add(getString(R.string.log_ui_tree_test_tag, summary))
        val firstLine = summary.lineSequence().firstOrNull() ?: getString(R.string.toast_ui_scan_none)
        Toast.makeText(this, firstLine, Toast.LENGTH_LONG).show()
        refreshStatus()
    }

    // ---------------------------------------------------------------- 2단계 로컬 테스트

    /** 3초 뒤에 현재 화면을 아래로 스크롤합니다. 그사이 다른 앱으로 이동해 볼 수 있습니다. */
    private fun scrollDelayed() {
        Toast.makeText(this, R.string.toast_scroll_test_scheduled, Toast.LENGTH_LONG).show()
        VoicePilotLog.add(getString(R.string.log_scroll_test_scheduled))
        val appContext = applicationContext
        mainHandler.postDelayed({
            val ok = ActionExecutor(appContext).scrollDown()
            Toast.makeText(
                appContext,
                if (ok) R.string.toast_scroll_test_done else R.string.toast_action_failed,
                Toast.LENGTH_SHORT
            ).show()
        }, SCROLL_TEST_DELAY_MS)
    }

    /** 지금 화면을 즉시 스크롤합니다. down=true 면 아래로, false 면 위로. */
    private fun scrollNow(down: Boolean) {
        val ok = if (down) ActionExecutor(this).scrollDown() else ActionExecutor(this).scrollUp()
        val messageRes = when {
            !ok -> R.string.toast_action_failed
            down -> R.string.toast_scroll_test_done
            else -> R.string.toast_scroll_up_done
        }
        Toast.makeText(this, messageRes, Toast.LENGTH_SHORT).show()
        refreshStatus()
    }

    private fun onClapToggleClicked() {
        val newValue = !AudioTriggerEngine.isClapScrollEnabled(this)
        if (!newValue) {
            AudioTriggerEngine.setClapScrollEnabled(this, false)
            if (FloatingOverlayService.isRunning) {
                val intent = Intent(this, FloatingOverlayService::class.java)
                    .setAction(FloatingOverlayService.ACTION_SET_CLAP)
                    .putExtra(FloatingOverlayService.EXTRA_CLAP_ENABLED, false)
                startService(intent)
            } else {
                VoicePilotLog.add(getString(R.string.log_clap_scroll_off))
            }
            refreshStatus()
            return
        }

        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            pendingEnableClapAfterGrant = true
            Toast.makeText(this, R.string.toast_mic_required_for_clap, Toast.LENGTH_LONG).show()
            requestMicAndNotification()
            return
        }
        enableClapScroll()
    }

    private fun enableClapScroll() {
        if (FloatingOverlayService.isRunning) {
            AudioTriggerEngine.setClapScrollEnabled(this, true)
            val intent = Intent(this, FloatingOverlayService::class.java)
                .setAction(FloatingOverlayService.ACTION_SET_CLAP)
                .putExtra(FloatingOverlayService.EXTRA_CLAP_ENABLED, true)
            startService(intent)
        } else if (Settings.canDrawOverlays(this)) {
            AudioTriggerEngine.setClapScrollEnabled(this, true)
            val intent = Intent(this, FloatingOverlayService::class.java)
                .putExtra(FloatingOverlayService.EXTRA_CLAP_ENABLED, true)
            startForegroundService(intent)
            VoicePilotLog.add(getString(R.string.log_clap_scroll_on))
            VoicePilotLog.add(getString(R.string.log_floating_start_requested))
            Toast.makeText(this, R.string.toast_clap_started_floating, Toast.LENGTH_LONG).show()
        } else {
            AudioTriggerEngine.setClapScrollEnabled(this, false)
            VoicePilotLog.add(getString(R.string.log_floating_start_failed_no_overlay))
            Toast.makeText(this, R.string.toast_overlay_first, Toast.LENGTH_LONG).show()
        }
        refreshStatus()
        mainHandler.postDelayed({ refreshStatus() }, 800L)
    }

    private fun launchAppFromInput() {
        val query = etLaunchApp.text.toString().trim()
        if (query.isEmpty()) {
            Toast.makeText(this, R.string.toast_launch_query_empty, Toast.LENGTH_SHORT).show()
            return
        }
        val result = ActionExecutor(this).launchAppByNameOrPackage(query)
        if (result.success) {
            Toast.makeText(
                this,
                getString(R.string.toast_launch_ok_fmt, result.label ?: result.packageName ?: query),
                Toast.LENGTH_SHORT
            ).show()
        } else {
            Toast.makeText(this, getString(R.string.toast_launch_failed_fmt, query), Toast.LENGTH_LONG).show()
        }
        refreshStatus()
    }

    private fun runTypeTest() {
        val text = etTypeSource.text.toString()
        if (text.isEmpty()) {
            Toast.makeText(this, R.string.toast_type_empty, Toast.LENGTH_SHORT).show()
            return
        }
        val ok = ActionExecutor(this).typeText(text)
        Toast.makeText(
            this,
            if (ok) R.string.toast_type_ok else R.string.toast_type_failed,
            Toast.LENGTH_SHORT
        ).show()
        refreshStatus()
    }

    companion object {
        private const val REQUEST_CODE_CAPTURE = 2001
        private const val REQUEST_CODE_PERMISSIONS = 2002
        private const val SCROLL_TEST_DELAY_MS = 3000L
        private const val AUDIO_STATUS_INTERVAL_MS = 300L
    }
}
