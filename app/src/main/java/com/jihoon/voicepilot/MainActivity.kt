package com.jihoon.voicepilot

import android.Manifest
import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.provider.Settings
import android.util.Log
import android.view.View
import android.widget.Button
import android.widget.CheckBox
import android.widget.CompoundButton
import android.widget.EditText
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import org.json.JSONObject
import java.io.File

/**
 * VoicePilot 3단계 메인 화면.
 *
 * 1단계 권한 카드, 2단계 로컬 동작 카드에 더해,
 * 3단계의 Gemini API 키·모델 저장 / API 연결 테스트 / 텍스트 질문 / 화면 캡처 세션 시작을
 * 바로 시험해 볼 수 있는 카드를 제공합니다.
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

    // 3단계: Gemini API 설정 · 테스트
    private lateinit var etGeminiKey: EditText
    private lateinit var etGeminiModel: EditText
    private lateinit var tvGeminiStatus: TextView
    private lateinit var btnGeminiTest: Button
    // 0.5.4: Groq API 설정 · 테스트 · AI 제공자 번갈아 쓰기
    private lateinit var etGroqKey: EditText
    private lateinit var etGroqModel: EditText
    private lateinit var tvGroqStatus: TextView
    private lateinit var btnGroqTest: Button
    private lateinit var cbShowApiKeys: CheckBox
    private lateinit var btnModeAlternate: Button
    private lateinit var btnModeFailover: Button
    private lateinit var btnModeGeminiOnly: Button
    private lateinit var btnModeGroqOnly: Button
    private lateinit var tvProviderModeStatus: TextView
    private var groqStatusOverride: String? = null
    private var groqStatusOk: Boolean? = null
    private var geminiTesting = false
    private var groqTesting = false
    private lateinit var tvCaptureSessionStatus: TextView
    private lateinit var etGeminiQuestion: EditText
    private lateinit var btnGeminiAskText: Button
    private lateinit var tvGeminiAnswer: TextView

    // 4단계: 버튼 없는 핸즈프리 모드
    private lateinit var etGeminiLiveModel: EditText
    private lateinit var tvHandsFreeStatus: TextView
    private lateinit var btnHandsFreeStart: Button
    private var pendingHandsFreeAfterGrant = false

    // 4.2: 앱 버전 & 업데이트 · 원격 규칙
    private lateinit var tvCurrentVersion: TextView
    private lateinit var tvUpdateStatus: TextView
    private lateinit var tvReleaseNotes: TextView
    private lateinit var tvRuleStatus: TextView
    private lateinit var btnUpdateCheck: Button
    private lateinit var btnUpdateInstall: Button
    private var updateDownloading = false
    private var remoteChecking = false

    // 4.2: 음성 민감도 (낮음 / 보통 / 높음)
    private lateinit var btnSensLow: Button
    private lateinit var btnSensNormal: Button
    private lateinit var btnSensHigh: Button
    private lateinit var tvSensitivityStatus: TextView

    // 4.2: 내 명령 언어 (자동 / 한국어 / 日本語 / English)
    private lateinit var btnLangAuto: Button
    private lateinit var btnLangKo: Button
    private lateinit var btnLangJa: Button
    private lateinit var btnLangEn: Button
    private lateinit var tvCommandLanguageStatus: TextView

    // 4.3: 호출어 모드 ("노아") · 화면 꺼짐 유지 (배터리 제한 없음)
    private lateinit var swWakeWordMode: Switch
    private lateinit var tvWakeWordStatus: TextView
    private lateinit var tvBatteryOptimizationStatus: TextView
    private val wakeWordListener = CompoundButton.OnCheckedChangeListener { _, isChecked ->
        onWakeWordModeChanged(isChecked)
    }

    // 0.5.6: 음성으로 대답하기 (기본 꺼짐) — 소리 대신 카메라 말풍선으로만 대답
    private lateinit var swVoiceReply: Switch
    private lateinit var tvVoiceReplyStatus: TextView
    private val voiceReplyListener = CompoundButton.OnCheckedChangeListener { _, isChecked ->
        onVoiceReplyChanged(isChecked)
    }

    // 0.7.1: 메인 화면 맨 위 큰 음성 출력 ON/OFF 1탭 버튼 (>=48dp 터치)
    private lateinit var btnVoiceOutputToggle: Button
    // 0.7.2: 메인 화면 호출어 모드 ON/OFF 1탭 버튼 — 설정 스위치와 양방향 동기화
    private lateinit var btnWakeWordOnlyToggle: Button

    // 0.6.5: 주변 소음 · 유튜브 대화 차단 (기본 켜짐) · 호출어("노아")로만 실행 (기본 꺼짐)
    private lateinit var swNoiseIsolation: Switch
    private lateinit var tvNoiseIsolationStatus: TextView
    private val noiseIsolationListener = CompoundButton.OnCheckedChangeListener { _, isChecked ->
        onNoiseIsolationChanged(isChecked)
    }
    private lateinit var swWakeWordOnly: Switch
    private lateinit var tvWakeWordOnlyStatus: TextView
    private val wakeWordOnlyListener = CompoundButton.OnCheckedChangeListener { _, isChecked ->
        onWakeWordOnlyChanged(isChecked)
    }

    // 0.7.0: 로컬 오류 기록 (최근 1건) — 복사 · 공유/내보내기
    private lateinit var tvCrashStatus: TextView
    private lateinit var btnCrashCopy: Button
    private lateinit var btnCrashShare: Button

    private var aiBusy = false
    private var geminiStatusOverride: String? = null
    private var geminiStatusOk: Boolean? = null

    private var lastUiScan: String? = null
    private var pendingEnableClapAfterGrant = false
    private var lastShownOverlayAnswer = ""
    private val mainHandler = Handler(Looper.getMainLooper())

    private val audioStatusTicker = object : Runnable {
        override fun run() {
            refreshAudioStatus()
            refreshHandsFreeStatus()
            refreshHandsFreeAnswer()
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

        // 3단계: TTS 를 앱 시작 시 미리 준비
        TtsSpeaker.init(this)

        etGeminiKey = findViewById(R.id.etGeminiKey)
        etGeminiModel = findViewById(R.id.etGeminiModel)
        tvGeminiStatus = findViewById(R.id.tvGeminiStatus)
        btnGeminiTest = findViewById(R.id.btnGeminiTest)
        tvCaptureSessionStatus = findViewById(R.id.tvCaptureSessionStatus)
        etGeminiQuestion = findViewById(R.id.etGeminiQuestion)
        btnGeminiAskText = findViewById(R.id.btnGeminiAskText)
        tvGeminiAnswer = findViewById(R.id.tvGeminiAnswer)

        // 저장된 API 키와 모델을 채워 둡니다. (마스킹된 비밀번호 입력칸)
        etGeminiKey.setText(GeminiPrefs.getApiKey(this))
        etGeminiModel.setText(GeminiPrefs.getModel(this))

        // 0.5.4: Groq API 설정 · AI 제공자 모드
        etGroqKey = findViewById(R.id.etGroqKey)
        etGroqModel = findViewById(R.id.etGroqModel)
        tvGroqStatus = findViewById(R.id.tvGroqStatus)
        btnGroqTest = findViewById(R.id.btnGroqTest)
        cbShowApiKeys = findViewById(R.id.cbShowApiKeys)
        btnModeAlternate = findViewById(R.id.btnModeAlternate)
        btnModeFailover = findViewById(R.id.btnModeFailover)
        btnModeGeminiOnly = findViewById(R.id.btnModeGeminiOnly)
        btnModeGroqOnly = findViewById(R.id.btnModeGroqOnly)
        tvProviderModeStatus = findViewById(R.id.tvProviderModeStatus)
        etGroqKey.setText(GeminiPrefs.getGroqApiKey(this))
        etGroqModel.setText(GeminiPrefs.getGroqModel(this))
        findViewById<Button>(R.id.btnGroqSave).setOnClickListener { saveGroqFromFields() }
        btnGroqTest.setOnClickListener { testGroqConnection() }
        cbShowApiKeys.setOnCheckedChangeListener { _, checked -> applyKeyVisibility(checked) }
        btnModeAlternate.setOnClickListener { onProviderModeClicked(GeminiPrefs.MODE_AUTO_ALTERNATE) }
        btnModeFailover.setOnClickListener { onProviderModeClicked(GeminiPrefs.MODE_FAILOVER_GEMINI_FIRST) }
        btnModeGeminiOnly.setOnClickListener { onProviderModeClicked(GeminiPrefs.MODE_GEMINI_ONLY) }
        btnModeGroqOnly.setOnClickListener { onProviderModeClicked(GeminiPrefs.MODE_GROQ_ONLY) }

        // 4단계: Live 모델 선택칸 + 핸즈프리 바로 시작 버튼
        etGeminiLiveModel = findViewById(R.id.etGeminiLiveModel)
        tvHandsFreeStatus = findViewById(R.id.tvHandsFreeStatus)
        btnHandsFreeStart = findViewById(R.id.btnHandsFreeStart)
        etGeminiLiveModel.setText(GeminiPrefs.getLiveModel(this))
        btnHandsFreeStart.setOnClickListener {
            onHandsFreeButtonClicked()
        }

        findViewById<Button>(R.id.btnGeminiSave).setOnClickListener {
            saveGeminiFromFields()
        }
        btnGeminiTest.setOnClickListener {
            testGeminiConnection()
        }
        findViewById<Button>(R.id.btnCaptureSession).setOnClickListener {
            startCaptureSession()
        }
        btnGeminiAskText.setOnClickListener {
            askGeminiByText()
        }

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

        // 0.7.0: 로컬 오류 기록 카드 (복사 · 공유/내보내기)
        tvCrashStatus = findViewById(R.id.tvCrashStatus)
        btnCrashCopy = findViewById(R.id.btnCrashCopy)
        btnCrashShare = findViewById(R.id.btnCrashShare)
        btnCrashCopy.setOnClickListener { copyCrashLog() }
        btnCrashShare.setOnClickListener { shareCrashLog() }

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

        // 4.2: 원격 규칙·설정 캐시 초기화 (GeminiClient·ActionExecutor·HandsFreeSessionManager 가 읽음)
        RemoteConfigManager.init(this)
        GeminiPrefs.init(this)

        // 4.2: 앱 버전 & 업데이트 카드
        tvCurrentVersion = findViewById(R.id.tvCurrentVersion)
        tvUpdateStatus = findViewById(R.id.tvUpdateStatus)
        tvReleaseNotes = findViewById(R.id.tvReleaseNotes)
        tvRuleStatus = findViewById(R.id.tvRuleStatus)
        btnUpdateCheck = findViewById(R.id.btnUpdateCheck)
        btnUpdateInstall = findViewById(R.id.btnUpdateInstall)
        btnUpdateCheck.setOnClickListener { checkRemoteAndUpdate(manual = true) }
        btnUpdateInstall.setOnClickListener { startUpdateDownload() }

        // 4.2: 음성 민감도 버튼
        btnSensLow = findViewById(R.id.btnSensLow)
        btnSensNormal = findViewById(R.id.btnSensNormal)
        btnSensHigh = findViewById(R.id.btnSensHigh)
        tvSensitivityStatus = findViewById(R.id.tvSensitivityStatus)
        btnSensLow.setOnClickListener { onSensitivityClicked(RemoteConfigManager.SENSITIVITY_LOW) }
        btnSensNormal.setOnClickListener { onSensitivityClicked(RemoteConfigManager.SENSITIVITY_NORMAL) }
        btnSensHigh.setOnClickListener { onSensitivityClicked(RemoteConfigManager.SENSITIVITY_HIGH) }

        // 4.2: 내 명령 언어 버튼
        btnLangAuto = findViewById(R.id.btnLangAuto)
        btnLangKo = findViewById(R.id.btnLangKo)
        btnLangJa = findViewById(R.id.btnLangJa)
        btnLangEn = findViewById(R.id.btnLangEn)
        tvCommandLanguageStatus = findViewById(R.id.tvCommandLanguageStatus)
        btnLangAuto.setOnClickListener { onCommandLanguageClicked(GeminiPrefs.LANG_AUTO) }
        btnLangKo.setOnClickListener { onCommandLanguageClicked(GeminiPrefs.LANG_KO) }
        btnLangJa.setOnClickListener { onCommandLanguageClicked(GeminiPrefs.LANG_JA) }
        btnLangEn.setOnClickListener { onCommandLanguageClicked(GeminiPrefs.LANG_EN) }

        // 4.3: 호출어 모드 스위치 · 배터리 제한 없음 설정 버튼
        swWakeWordMode = findViewById(R.id.swWakeWordMode)
        tvWakeWordStatus = findViewById(R.id.tvWakeWordStatus)
        tvBatteryOptimizationStatus = findViewById(R.id.tvBatteryOptimizationStatus)
        swWakeWordMode.isChecked = GeminiPrefs.isWakeWordMode(this)
        swWakeWordMode.setOnCheckedChangeListener(wakeWordListener)
        // 0.5.6: 음성으로 대답하기 스위치 (기본 꺼짐)
        swVoiceReply = findViewById(R.id.swVoiceReply)
        tvVoiceReplyStatus = findViewById(R.id.tvVoiceReplyStatus)
        swVoiceReply.isChecked = GeminiPrefs.isVoiceReplyEnabled(this)
        swVoiceReply.setOnCheckedChangeListener(voiceReplyListener)
        // 0.7.1: 맨 위 음성 출력 ON/OFF 1탭 버튼 — 스위치·플로팅 패널 버튼과 같은 설정을 양방향으로 공유
        btnVoiceOutputToggle = findViewById(R.id.btnVoiceOutputToggle)
        btnVoiceOutputToggle.setOnClickListener { onVoiceOutputButtonClicked() }
        // 0.7.2: 맨 위 호출어 모드("다온" 부를 때만 듣기) 1탭 버튼 — 설정 스위치와 같은 설정을 양방향으로 공유
        btnWakeWordOnlyToggle = findViewById(R.id.btnWakeWordOnlyToggle)
        btnWakeWordOnlyToggle.setOnClickListener { onWakeWordOnlyButtonClicked() }
        // 0.6.5: 주변 소음·유튜브 대화 차단 (기본 켜짐) · 호출어("노아")로만 실행 (기본 꺼짐)
        swNoiseIsolation = findViewById(R.id.swNoiseIsolation)
        tvNoiseIsolationStatus = findViewById(R.id.tvNoiseIsolationStatus)
        swNoiseIsolation.isChecked = GeminiPrefs.isNoiseIsolationEnabled(this)
        swNoiseIsolation.setOnCheckedChangeListener(noiseIsolationListener)
        swWakeWordOnly = findViewById(R.id.swWakeWordOnly)
        tvWakeWordOnlyStatus = findViewById(R.id.tvWakeWordOnlyStatus)
        swWakeWordOnly.isChecked = GeminiPrefs.isWakeWordOnlyEnabled(this)
        swWakeWordOnly.setOnCheckedChangeListener(wakeWordOnlyListener)
        findViewById<Button>(R.id.btnBatteryOptimization).setOnClickListener {
            openBatteryOptimizationSettings()
        }

        // 저장된 캐시로 먼저 표시한 뒤, 앱 시작 시 원격 설정을 조용히 다시 받아옵니다.
        refreshUpdateCard()
        refreshRuleStatus()
        refreshSensitivityUi()
        refreshCommandLanguageUi()
        refreshWakeWordUi()
        refreshVoiceReplyUi()
        refreshNoiseIsolationUi()
        refreshWakeWordOnlyUi()
        refreshCrashUi()
        refreshBatteryOptimizationUi()
        refreshProviderModeUi()
        checkRemoteAndUpdate(manual = false)
    }

    override fun onResume() {
        super.onResume()
        refreshStatus()
        refreshUpdateCard()
        refreshRuleStatus()
        refreshSensitivityUi()
        refreshCommandLanguageUi()
        refreshWakeWordUi()
        refreshVoiceReplyUi()
        refreshNoiseIsolationUi()
        refreshWakeWordOnlyUi()
        refreshCrashUi()
        refreshBatteryOptimizationUi()
        refreshProviderModeUi()
        continuePendingInstall()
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

        // 3단계: Gemini·Groq 설정 상태 · AI 제공자 모드 · 화면 캡처 세션 상태
        updateGeminiStatus()
        updateGroqStatus()
        refreshProviderModeUi()
        updateCaptureSessionStatus()
        // 4단계: 핸즈프리 현재 엔진 상태
        refreshHandsFreeStatus()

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

    // ---------------------------------------------------------------- 3단계: Gemini API 설정

    private fun updateGeminiStatus() {
        val override = geminiStatusOverride
        if (override != null) {
            tvGeminiStatus.text = override
            tvGeminiStatus.setTextColor(
                getColor(
                    when (geminiStatusOk) {
                        true -> R.color.ok
                        false -> R.color.bad
                        else -> R.color.text_secondary
                    }
                )
            )
            return
        }
        if (GeminiPrefs.hasApiKey(this)) {
            tvGeminiStatus.text = getString(
                R.string.gemini_status_saved_fmt,
                GeminiPrefs.maskedKey(this),
                GeminiPrefs.getModel(this)
            )
            tvGeminiStatus.setTextColor(getColor(R.color.ok))
        } else {
            tvGeminiStatus.text = getString(R.string.gemini_status_empty)
            tvGeminiStatus.setTextColor(getColor(R.color.text_secondary))
        }
    }

    private fun updateCaptureSessionStatus() {
        val active = ScreenCaptureService.isSessionActive()
        tvCaptureSessionStatus.text = getString(
            if (active) R.string.capture_session_status_on else R.string.capture_session_status_off
        )
        tvCaptureSessionStatus.setTextColor(getColor(if (active) R.color.ok else R.color.text_secondary))
    }

    /** API 키 입력칸과 모델 칸의 내용을 이 기기의 SharedPreferences 에 저장합니다. */
    private fun saveGeminiFromFields(): Boolean {
        val key = etGeminiKey.text.toString().trim()
        if (key.isEmpty()) {
            Toast.makeText(this, R.string.toast_gemini_key_empty, Toast.LENGTH_SHORT).show()
            VoicePilotLog.add(getString(R.string.log_gemini_key_empty))
            return false
        }
        val model = etGeminiModel.text.toString().trim().ifEmpty { GeminiPrefs.DEFAULT_MODEL }
        GeminiPrefs.save(this, key, model)
        etGeminiModel.setText(model)
        // 4단계: Live 모델도 함께 저장합니다.
        GeminiPrefs.saveLiveModel(this, etGeminiLiveModel.text.toString())
        etGeminiLiveModel.setText(GeminiPrefs.getLiveModel(this))
        geminiStatusOverride = null
        geminiStatusOk = null
        VoicePilotLog.add(getString(R.string.log_gemini_key_saved, model))
        Toast.makeText(this, R.string.toast_gemini_key_saved, Toast.LENGTH_SHORT).show()
        updateGeminiStatus()
        refreshProviderModeUi()
        return true
    }

    /**
     * 0.5.4: 입력칸에 적힌 키·모델을 먼저 저장한 뒤, Gemini 에 "OK" 만 묻는 경량 핑으로
     * 연결과 왕복 시간(ms)을 확인합니다. 버튼은 테스트 중 비활성화되고, 결과는 초록/빨강으로 표시됩니다.
     */
    private fun testGeminiConnection() {
        val key = etGeminiKey.text.toString().trim()
        if (key.isEmpty()) {
            Toast.makeText(this, R.string.toast_gemini_key_empty, Toast.LENGTH_SHORT).show()
            VoicePilotLog.add(getString(R.string.log_gemini_key_empty))
            return
        }
        if (geminiTesting) return
        val model = etGeminiModel.text.toString().trim().ifEmpty { GeminiPrefs.DEFAULT_MODEL }
        // 저장을 잊어도 바로 테스트되도록 입력칸 값을 자동으로 저장합니다.
        GeminiPrefs.save(this, key, model)
        etGeminiModel.setText(model)
        GeminiPrefs.saveLiveModel(this, etGeminiLiveModel.text.toString())
        etGeminiLiveModel.setText(GeminiPrefs.getLiveModel(this))
        geminiTesting = true
        btnGeminiTest.isEnabled = false
        btnGeminiTest.text = getString(R.string.gemini_status_testing)
        geminiStatusOverride = getString(R.string.gemini_status_testing)
        geminiStatusOk = null
        updateGeminiStatus()
        VoicePilotLog.add(getString(R.string.log_gemini_test_start, model))

        GeminiClient.testPing(key, model) { result ->
            geminiTesting = false
            btnGeminiTest.isEnabled = true
            btnGeminiTest.text = getString(R.string.btn_gemini_test)
            if (result.ok) {
                geminiStatusOverride = getString(R.string.ai_test_ok_fmt, result.model, result.latencyMs)
                geminiStatusOk = true
                Toast.makeText(this, geminiStatusOverride, Toast.LENGTH_LONG).show()
                VoicePilotLog.add(
                    getString(R.string.log_gemini_test_ok_fmt, result.model, result.replyText.ifEmpty { "OK" })
                )
            } else {
                val err = result.error ?: "unknown"
                geminiStatusOverride = getString(R.string.gemini_status_fail_fmt, err)
                geminiStatusOk = false
                Toast.makeText(this, R.string.toast_gemini_test_fail, Toast.LENGTH_LONG).show()
                VoicePilotLog.add(getString(R.string.log_gemini_test_fail_fmt, err))
            }
            updateGeminiStatus()
            refreshProviderModeUi()
        }
    }

    // ---------------------------------------------------------------- 0.5.4: Groq API · 제공자 모드

    /** Groq 상태 문구를 그리거나(테스트 결과), 저장된 키·모델을 보여 줍니다. */
    private fun updateGroqStatus() {
        val override = groqStatusOverride
        if (override != null) {
            tvGroqStatus.text = override
            tvGroqStatus.setTextColor(
                getColor(
                    when (groqStatusOk) {
                        true -> R.color.ok
                        false -> R.color.bad
                        else -> R.color.text_secondary
                    }
                )
            )
            return
        }
        if (GeminiPrefs.hasGroqApiKey(this)) {
            tvGroqStatus.text = getString(
                R.string.groq_status_saved_fmt,
                GeminiPrefs.maskedGroqKey(this),
                GeminiPrefs.getGroqModel(this)
            )
            tvGroqStatus.setTextColor(getColor(R.color.ok))
        } else {
            tvGroqStatus.text = getString(R.string.groq_status_empty)
            tvGroqStatus.setTextColor(getColor(R.color.text_secondary))
        }
    }

    /** Groq API 키 입력칸과 모델 칸의 내용을 이 기기의 SharedPreferences 에 저장합니다. */
    private fun saveGroqFromFields(): Boolean {
        val key = etGroqKey.text.toString().trim()
        if (key.isEmpty()) {
            Toast.makeText(this, R.string.toast_groq_key_empty, Toast.LENGTH_SHORT).show()
            VoicePilotLog.add(getString(R.string.toast_groq_key_empty))
            return false
        }
        val model = etGroqModel.text.toString().trim().ifEmpty { GeminiPrefs.DEFAULT_GROQ_MODEL }
        GeminiPrefs.saveGroq(this, key, model)
        etGroqModel.setText(model)
        groqStatusOverride = null
        groqStatusOk = null
        VoicePilotLog.add(getString(R.string.log_groq_key_saved, model))
        Toast.makeText(this, R.string.toast_groq_key_saved, Toast.LENGTH_SHORT).show()
        updateGroqStatus()
        refreshProviderModeUi()
        return true
    }

    /**
     * 0.5.4: 입력칸에 적힌 Groq 키·모델을 먼저 저장한 뒤, "Reply with exactly: OK" 로
     * 연결과 왕복 시간(ms)을 확인합니다.
     */
    private fun testGroqConnection() {
        val key = etGroqKey.text.toString().trim()
        if (key.isEmpty()) {
            Toast.makeText(this, R.string.toast_groq_key_empty, Toast.LENGTH_SHORT).show()
            VoicePilotLog.add(getString(R.string.toast_groq_key_empty))
            return
        }
        if (groqTesting) return
        val model = etGroqModel.text.toString().trim().ifEmpty { GeminiPrefs.DEFAULT_GROQ_MODEL }
        // 저장을 잊어도 바로 테스트되도록 입력칸 값을 자동으로 저장합니다.
        GeminiPrefs.saveGroq(this, key, model)
        etGroqModel.setText(model)
        groqTesting = true
        btnGroqTest.isEnabled = false
        btnGroqTest.text = getString(R.string.groq_status_testing)
        groqStatusOverride = getString(R.string.groq_status_testing)
        groqStatusOk = null
        updateGroqStatus()
        VoicePilotLog.add(getString(R.string.log_groq_test_start, model))

        GroqClient.testConnection(key, model) { result ->
            groqTesting = false
            btnGroqTest.isEnabled = true
            btnGroqTest.text = getString(R.string.btn_groq_test)
            if (result.ok) {
                groqStatusOverride = getString(R.string.ai_test_ok_fmt, result.model, result.latencyMs)
                groqStatusOk = true
                Toast.makeText(this, groqStatusOverride, Toast.LENGTH_LONG).show()
                VoicePilotLog.add(
                    getString(R.string.log_groq_test_ok_fmt, result.model, result.replyText.ifEmpty { "OK" })
                )
            } else {
                val err = result.error ?: "unknown"
                groqStatusOverride = getString(R.string.gemini_status_fail_fmt, err)
                groqStatusOk = false
                Toast.makeText(this, R.string.toast_groq_test_fail, Toast.LENGTH_LONG).show()
                VoicePilotLog.add(getString(R.string.log_groq_test_fail_fmt, err))
            }
            updateGroqStatus()
            refreshProviderModeUi()
        }
    }

    /** 0.5.4: API 키 입력칸 두 개를 평문(보기) ↔ 비밀번호(가림)로 바꿉니다. */
    private fun applyKeyVisibility(show: Boolean) {
        val masked = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD
        val plain = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
        etGeminiKey.inputType = if (show) plain else masked
        etGroqKey.inputType = if (show) plain else masked
        try {
            etGeminiKey.setSelection(etGeminiKey.text.length)
            etGroqKey.setSelection(etGroqKey.text.length)
        } catch (e: Exception) {
            // 커서 위치 조정 실패는 무시합니다.
        }
    }

    private fun onProviderModeClicked(mode: String) {
        GeminiPrefs.setProviderMode(this, mode)
        refreshProviderModeUi()
        val message = getString(R.string.log_provider_mode_set_fmt, providerModeLabel(mode))
        VoicePilotLog.add(message)
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
        refreshStatus()
    }

    private fun providerModeLabel(mode: String): String = when (mode) {
        GeminiPrefs.MODE_FAILOVER_GEMINI_FIRST -> getString(R.string.provider_mode_failover)
        GeminiPrefs.MODE_GEMINI_ONLY -> getString(R.string.provider_mode_gemini_only)
        GeminiPrefs.MODE_GROQ_ONLY -> getString(R.string.provider_mode_groq_only)
        else -> getString(R.string.provider_mode_alternate)
    }

    private fun refreshProviderModeUi() {
        val current = GeminiPrefs.getProviderMode(this)
        val selectedId = when (current) {
            GeminiPrefs.MODE_FAILOVER_GEMINI_FIRST -> R.id.btnModeFailover
            GeminiPrefs.MODE_GEMINI_ONLY -> R.id.btnModeGeminiOnly
            GeminiPrefs.MODE_GROQ_ONLY -> R.id.btnModeGroqOnly
            else -> R.id.btnModeAlternate
        }
        for ((id, button) in listOf(
            R.id.btnModeAlternate to btnModeAlternate,
            R.id.btnModeFailover to btnModeFailover,
            R.id.btnModeGeminiOnly to btnModeGeminiOnly,
            R.id.btnModeGroqOnly to btnModeGroqOnly
        )) {
            button.backgroundTintList = ColorStateList.valueOf(
                getColor(if (id == selectedId) R.color.ok else R.color.primary)
            )
        }
        val geminiKey = getString(if (GeminiPrefs.hasApiKey(this)) R.string.key_set else R.string.key_missing)
        val groqKey = getString(if (GeminiPrefs.hasGroqApiKey(this)) R.string.key_set else R.string.key_missing)
        tvProviderModeStatus.text = getString(
            R.string.provider_mode_status_fmt,
            providerModeLabel(current),
            geminiKey,
            groqKey
        )
        tvProviderModeStatus.setTextColor(
            getColor(if (GeminiPrefs.hasAnyKey(this)) R.color.ok else R.color.text_secondary)
        )
        updateGeminiStatus()
        updateGroqStatus()
    }

    /** 화면 캡처 세션(세션 유지) 시작: 동의를 받은 뒤 ScreenCaptureService 를 세션 모드로 시작합니다. */
    @Suppress("DEPRECATION")
    private fun startCaptureSession() {
        val manager = getSystemService(MediaProjectionManager::class.java)
        startActivityForResult(manager.createScreenCaptureIntent(), REQUEST_CODE_CAPTURE_SESSION)
        VoicePilotLog.add(getString(R.string.log_capture_consent_opened))
        refreshStatus()
    }

    /** 3단계: 텍스트로 Gemini 에 질문합니다. (화면 캡처 세션이 켜져 있으면 스크린샷도 함께 보냄) */
    private fun askGeminiByText() {
        val question = etGeminiQuestion.text.toString().trim()
        if (question.isEmpty()) {
            Toast.makeText(this, R.string.toast_gemini_question_empty, Toast.LENGTH_SHORT).show()
            VoicePilotLog.add(getString(R.string.log_gemini_question_empty))
            return
        }
        if (!AiRouter.hasAnyKey(this)) {
            Toast.makeText(this, R.string.toast_gemini_no_key, Toast.LENGTH_LONG).show()
            VoicePilotLog.add(getString(R.string.log_gemini_no_key))
            return
        }
        if (aiBusy) {
            Toast.makeText(this, R.string.toast_gemini_busy, Toast.LENGTH_SHORT).show()
            return
        }

        aiBusy = true
        btnGeminiAskText.isEnabled = false
        tvGeminiAnswer.text = getString(R.string.gemini_answer_thinking)

        val uiTree = VoicePilotAccessibilityService.dumpCurrentUi(this)
        val captureActive = ScreenCaptureService.isSessionActive()
        VoicePilotLog.add(
            getString(
                R.string.log_ai_request_fmt,
                getString(R.string.common_off),
                getString(if (captureActive) R.string.common_on else R.string.common_off),
                uiTree.length
            )
        )

        val thread = Thread({
            val shot = if (captureActive) ScreenCaptureService.captureJpeg() else null
            if (captureActive && shot == null) {
                VoicePilotLog.add(getString(R.string.log_capture_frame_missing))
            }
            if (shot != null) {
                VoicePilotLog.add(getString(R.string.log_gemini_screenshot_fmt, shot.size / 1024))
            }
            val size = try {
                ActionExecutor(this).screenSize()
            } catch (e: Exception) {
                null
            }
            // 0.5.4: 선택한 제공자 모드(번갈아 쓰기·폴백·전용)에 따라 Gemini 또는 Groq 로 보냅니다.
            AiRouter.ask(
                this,
                GeminiClient.Query(
                    questionText = question,
                    screenshotJpeg = shot,
                    uiTree = uiTree,
                    screenWidth = size?.x ?: 0,
                    screenHeight = size?.y ?: 0
                )
            ) { reply ->
                handleTextAiReply(reply)
            }
        }, "VoicePilotAskText")
        thread.isDaemon = true
        thread.start()
    }

    private fun handleTextAiReply(reply: GeminiClient.Reply) {
        aiBusy = false
        btnGeminiAskText.isEnabled = true

        if (!reply.ok) {
            val err = reply.error ?: "unknown"
            tvGeminiAnswer.text = getString(R.string.overlay_ai_error_fmt, err)
            VoicePilotLog.add(getString(R.string.log_gemini_error_fmt, err))
            refreshStatus()
            return
        }

        val speech = reply.speech.trim()
        val heard = reply.heard.trim()
        if (heard.isNotEmpty()) VoicePilotLog.add(getString(R.string.log_hf_heard_fmt, heard))
        VoicePilotLog.add(getString(R.string.log_gemini_reply_fmt, reply.lang.ifEmpty { "?" }, speech))
        if (speech.isNotEmpty() && GeminiPrefs.isVoiceReplyEnabled(this)) {
            TtsSpeaker.speak(speech, reply.lang)
        }

        val sb = StringBuilder(
            GeminiClient.formatWithHeard(heard, speech.ifEmpty { getString(R.string.overlay_ai_empty_reply) }, reply.provider)
        )
        val actions = reply.actionsJson
        if (actions.isNotEmpty()) {
            // 5.0: 응답의 actions 배열(최대 5개)을 백그라운드 스레드에서 순서대로 실행합니다.
            val baseText = sb.toString()
            val executor = ActionExecutor(this)
            val thread = Thread({
                val lines = ArrayList<String>()
                for (actionJson in actions.take(5)) {
                    val ok = try {
                        executor.executeAction(actionJson)
                    } catch (e: Exception) {
                        false
                    }
                    VoicePilotLog.add(getString(R.string.log_gemini_action_fmt, actionJson, ok.toString()))
                    val actionName = actionLabel(actionJson)
                    val msg = if (ok) {
                        getString(R.string.overlay_ai_action_ok_fmt, actionName)
                    } else {
                        getString(R.string.overlay_ai_action_fail_fmt, actionName)
                    }
                    lines.add(msg)
                    val shown = baseText + "\n" + lines.joinToString("\n")
                    runOnUiThread {
                        if (!isFinishing && !isDestroyed) tvGeminiAnswer.text = shown
                    }
                }
                runOnUiThread {
                    if (!isFinishing && !isDestroyed) refreshStatus()
                }
            }, "VoicePilotAskTextActions")
            thread.isDaemon = true
            thread.start()
        }
        tvGeminiAnswer.text = sb.toString()
        lastShownOverlayAnswer = FloatingOverlayService.lastAiAnswer
        refreshStatus()
    }

    private fun actionLabel(actionJson: String): String {
        return try {
            val obj = JSONObject(actionJson)
            obj.optString("type", "").ifEmpty { obj.optString("action", "") }.ifEmpty { actionJson }
        } catch (e: Exception) {
            actionJson
        }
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
            if (pendingHandsFreeAfterGrant) {
                pendingHandsFreeAfterGrant = false
                if (micOk) {
                    startHandsFreeFromMain()
                } else {
                    Toast.makeText(this, R.string.toast_mic_required_for_handsfree, Toast.LENGTH_LONG).show()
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
        if (requestCode != REQUEST_CODE_CAPTURE &&
            requestCode != REQUEST_CODE_CAPTURE_SESSION &&
            requestCode != REQUEST_CODE_HANDSFREE_CAPTURE
        ) return

        if (resultCode == RESULT_OK && data != null) {
            VoicePilotLog.add(getString(R.string.log_capture_approved))
            when (requestCode) {
                REQUEST_CODE_CAPTURE_SESSION -> ScreenCaptureService.startSession(this, resultCode, data)
                REQUEST_CODE_HANDSFREE_CAPTURE -> {
                    ScreenCaptureService.startSession(this, resultCode, data)
                    VoicePilotLog.add(getString(R.string.log_hf_capture_started))
                }
                else -> ScreenCaptureService.start(this, resultCode, data)
            }
        } else {
            VoicePilotLog.add(getString(R.string.log_capture_cancelled))
            if (requestCode == REQUEST_CODE_HANDSFREE_CAPTURE) {
                // 화면 없이(UI 글자만으로) 핸즈프리를 바로 시작합니다.
                VoicePilotLog.add(getString(R.string.log_hf_start_without_screen))
            }
        }
        refreshStatus()
        // 서비스가 실제로 세션을 연 뒤 상태를 다시 읽습니다.
        if (resultCode == RESULT_OK &&
            (requestCode == REQUEST_CODE_CAPTURE_SESSION || requestCode == REQUEST_CODE_HANDSFREE_CAPTURE)
        ) {
            mainHandler.postDelayed({ refreshStatus() }, 800L)
        }
        if (requestCode == REQUEST_CODE_HANDSFREE_CAPTURE) {
            val delay = if (resultCode == RESULT_OK && data != null) 900L else 100L
            mainHandler.postDelayed({ launchHandsFreeService() }, delay)
        }
    }

    // ---------------------------------------------------------------- 4단계: 버튼 없는 핸즈프리

    private fun refreshHandsFreeStatus() {
        val active = HandsFreeSessionManager.isActive
        btnHandsFreeStart.text = getString(if (active) R.string.btn_handsfree_stop else R.string.btn_handsfree_start)
        btnHandsFreeStart.backgroundTintList =
            ColorStateList.valueOf(getColor(if (active) R.color.bad else R.color.handsfree_teal))
        val engineLabel = when {
            !active -> null
            HandsFreeSessionManager.currentEngine == HandsFreeSessionManager.Engine.LIVE ->
                getString(R.string.hf_engine_live)
            HandsFreeSessionManager.currentEngine == HandsFreeSessionManager.Engine.VAD ->
                getString(R.string.hf_engine_vad)
            else -> getString(R.string.hf_engine_connecting)
        }
        tvHandsFreeStatus.text = when {
            !active -> getString(R.string.hf_main_status_idle)
            HandsFreeSessionManager.sensitivePaused ->
                getString(R.string.hf_main_status_paused_fmt, engineLabel ?: "")
            else -> getString(R.string.hf_main_status_fmt, engineLabel ?: "")
        }
        tvHandsFreeStatus.setTextColor(getColor(if (active) R.color.ok else R.color.text_secondary))
    }

    /**
     * 4.1: 핸즈프리·플로팅 AI 자막(들린 내 말 🗣️ 포함)을 메인 화면 답변란에도 함께 보여 줍니다.
     * 플로팅 패널 자막과 같은 글을 0.3초마다 확인해 새 내용이 있을 때만 바꿉니다.
     */
    private fun refreshHandsFreeAnswer() {
        val latest = FloatingOverlayService.lastAiAnswer.ifEmpty { HandsFreeSessionManager.lastSubtitle }
        if (latest.isNotEmpty() && latest != lastShownOverlayAnswer) {
            lastShownOverlayAnswer = latest
            tvGeminiAnswer.text = latest
        }
    }

    private fun onHandsFreeButtonClicked() {
        if (HandsFreeSessionManager.isActive) {
            stopHandsFreeFromMain()
        } else {
            startHandsFreeFromMain()
        }
    }

    private fun startHandsFreeFromMain() {
        // Live 모델 칸의 내용을 먼저 저장합니다.
        GeminiPrefs.saveLiveModel(this, etGeminiLiveModel.text.toString())
        etGeminiLiveModel.setText(GeminiPrefs.getLiveModel(this))
        if (!AiRouter.hasAnyKey(this)) {
            Toast.makeText(this, R.string.toast_gemini_no_key, Toast.LENGTH_LONG).show()
            VoicePilotLog.add(getString(R.string.log_gemini_no_key))
            return
        }
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            pendingHandsFreeAfterGrant = true
            Toast.makeText(this, R.string.toast_mic_required_for_handsfree, Toast.LENGTH_LONG).show()
            requestMicAndNotification()
            return
        }
        if (!Settings.canDrawOverlays(this)) {
            Toast.makeText(this, R.string.toast_overlay_first, Toast.LENGTH_LONG).show()
            VoicePilotLog.add(getString(R.string.log_floating_start_failed_no_overlay))
            return
        }
        if (ScreenCaptureService.isSessionActive()) {
            launchHandsFreeService()
        } else {
            // 화면도 함께 보려면 캡처 세션 동의를 먼저 받습니다. (취소해도 UI 글자만으로 시작합니다)
            val manager = getSystemService(MediaProjectionManager::class.java)
            startActivityForResult(manager.createScreenCaptureIntent(), REQUEST_CODE_HANDSFREE_CAPTURE)
            VoicePilotLog.add(getString(R.string.log_hf_capture_consent_opened))
        }
    }

    private fun launchHandsFreeService() {
        val intent = Intent(this, FloatingOverlayService::class.java)
            .setAction(FloatingOverlayService.ACTION_START_HANDSFREE)
        if (FloatingOverlayService.isRunning) {
            startService(intent)
        } else {
            startForegroundService(intent)
        }
        VoicePilotLog.add(getString(R.string.log_hf_start_requested))
        tvHandsFreeStatus.text = getString(R.string.hf_main_status_starting)
        mainHandler.postDelayed({ refreshStatus() }, 800L)
    }

    private fun stopHandsFreeFromMain() {
        if (FloatingOverlayService.isRunning) {
            startService(
                Intent(this, FloatingOverlayService::class.java)
                    .setAction(FloatingOverlayService.ACTION_STOP_HANDSFREE)
            )
        }
        VoicePilotLog.add(getString(R.string.log_hf_stop_requested))
        mainHandler.postDelayed({ refreshStatus() }, 400L)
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

    // ---------------------------------------------------------------- 4.2: 앱 버전 & 업데이트 · 원격 규칙

    /** 저장된(캐시) 원격 설정을 버전 표시에 반영합니다. */
    private fun refreshUpdateCard() {
        val installedCode = AppUpdater.installedVersionCode(this)
        val installedName = AppUpdater.installedVersionName(this)
        tvCurrentVersion.text = getString(
            R.string.update_current_version_fmt,
            installedName.ifEmpty { "?" },
            installedCode.toInt()
        )
        if (updateDownloading) return

        val config = RemoteConfigManager.get(this)
        if (AppUpdater.hasUpdate(this, config)) {
            tvUpdateStatus.text = getString(
                R.string.update_status_available_fmt,
                config.latestVersionName.ifEmpty { "?" },
                config.latestVersionCode
            )
            tvUpdateStatus.setTextColor(getColor(R.color.accent))
            btnUpdateInstall.visibility = View.VISIBLE
            if (config.releaseNotes.isNotEmpty()) {
                tvReleaseNotes.text = getString(R.string.update_release_notes_fmt, config.releaseNotes)
                tvReleaseNotes.visibility = View.VISIBLE
            } else {
                tvReleaseNotes.visibility = View.GONE
            }
        } else if (config.latestVersionCode > 0) {
            tvUpdateStatus.text = getString(R.string.update_status_latest)
            tvUpdateStatus.setTextColor(getColor(R.color.ok))
            btnUpdateInstall.visibility = View.GONE
            tvReleaseNotes.visibility = View.GONE
        } else {
            tvUpdateStatus.text = getString(R.string.update_status_unknown)
            tvUpdateStatus.setTextColor(getColor(R.color.text_secondary))
            btnUpdateInstall.visibility = View.GONE
            tvReleaseNotes.visibility = View.GONE
        }
    }

    /** 원격 규칙(추가 프롬프트 규칙·앱 별칭)이 몇 개 캐시돼 있는지 보여 줍니다. */
    private fun refreshRuleStatus() {
        val config = RemoteConfigManager.get(this)
        val hasRules = config.extraPromptRules.isNotEmpty() || config.extraAppAliases.isNotEmpty()
        if (hasRules) {
            tvRuleStatus.text = getString(
                R.string.update_rules_fmt,
                config.extraAppAliases.size,
                config.extraPromptRules.length
            )
        } else {
            tvRuleStatus.text = getString(R.string.update_rules_none)
        }
        tvRuleStatus.setTextColor(getColor(if (hasRules) R.color.ok else R.color.text_secondary))
    }

    /**
     * 원격 설정(config.json)을 다시 받아 버전·규칙 표시를 갱신합니다.
     * 앱 시작 시에는 조용히(manual=false), 버튼을 누르면 상태 문구·토스트와 함께 확인합니다.
     */
    private fun checkRemoteAndUpdate(manual: Boolean) {
        if (remoteChecking) return
        remoteChecking = true
        btnUpdateCheck.isEnabled = false
        if (manual) {
            tvUpdateStatus.text = getString(R.string.update_status_checking)
            tvUpdateStatus.setTextColor(getColor(R.color.text_secondary))
            VoicePilotLog.add(getString(R.string.log_update_check_started))
        }
        RemoteConfigManager.refreshAsync(this) { result ->
            remoteChecking = false
            btnUpdateCheck.isEnabled = true
            val config = result.config
            if (result.ok) {
                VoicePilotLog.add(
                    getString(
                        R.string.log_update_config_ok_fmt,
                        config.latestVersionName.ifEmpty { "?" },
                        config.latestVersionCode,
                        config.extraAppAliases.size,
                        config.extraPromptRules.length
                    )
                )
                refreshRuleStatus()
            } else {
                val err = result.error ?: "unknown"
                VoicePilotLog.add(getString(R.string.log_update_config_fail_fmt, err))
                tvRuleStatus.text = getString(R.string.update_rules_offline_fmt, err)
                tvRuleStatus.setTextColor(getColor(R.color.text_secondary))
            }
            refreshUpdateCard()
            if (manual) {
                when {
                    result.ok && AppUpdater.hasUpdate(this, config) -> Toast.makeText(
                        this,
                        getString(R.string.toast_update_available_fmt, config.latestVersionName.ifEmpty { "?" }),
                        Toast.LENGTH_LONG
                    ).show()
                    result.ok && config.latestVersionCode > 0 -> Toast.makeText(
                        this,
                        R.string.toast_update_latest,
                        Toast.LENGTH_SHORT
                    ).show()
                    !result.ok -> Toast.makeText(
                        this,
                        getString(R.string.toast_update_check_failed_fmt, result.error ?: "unknown"),
                        Toast.LENGTH_LONG
                    ).show()
                }
            }
            refreshStatus()
        }
    }

    /** "새 버전 내려받아 설치" 버튼: APK 를 내려받은 뒤 시스템 설치 화면을 엽니다. */
    private fun startUpdateDownload() {
        if (updateDownloading) return
        val config = RemoteConfigManager.get(this)
        val url = AppUpdater.apkUrl(config)
        updateDownloading = true
        btnUpdateInstall.isEnabled = false
        btnUpdateCheck.isEnabled = false
        tvUpdateStatus.text = getString(R.string.update_status_downloading_unknown)
        tvUpdateStatus.setTextColor(getColor(R.color.text_secondary))
        VoicePilotLog.add(getString(R.string.log_update_download_started_fmt, url))

        AppUpdater.downloadApk(
            this,
            url,
            onProgress = { percent ->
                if (updateDownloading) {
                    tvUpdateStatus.text = if (percent >= 0) {
                        getString(R.string.update_status_downloading_fmt, percent)
                    } else {
                        getString(R.string.update_status_downloading_unknown)
                    }
                }
            },
            onDone = { result ->
                updateDownloading = false
                btnUpdateInstall.isEnabled = true
                btnUpdateCheck.isEnabled = true
                val file = result.file
                if (result.ok && file != null) {
                    VoicePilotLog.add(
                        getString(
                            R.string.log_update_download_ok_fmt,
                            file.name,
                            (file.length() / 1024L).toInt()
                        )
                    )
                    tvUpdateStatus.text = getString(R.string.update_status_downloaded)
                    tvUpdateStatus.setTextColor(getColor(R.color.ok))
                    continueInstall(file)
                } else {
                    val err = result.error ?: "unknown"
                    VoicePilotLog.add(getString(R.string.log_update_download_fail_fmt, err))
                    tvUpdateStatus.text = getString(R.string.update_status_download_failed_fmt, err)
                    tvUpdateStatus.setTextColor(getColor(R.color.bad))
                }
                refreshStatus()
            }
        )
    }

    /** 내려받은 APK 의 설치 화면을 엽니다. (권한이 없으면 설정 화면을 열고 다음에 이어서 설치) */
    private fun continueInstall(file: File) {
        when (AppUpdater.installApk(this, file)) {
            AppUpdater.InstallResult.STARTED -> {
                VoicePilotLog.add(getString(R.string.log_update_install_open))
            }
            AppUpdater.InstallResult.NEED_PERMISSION -> {
                VoicePilotLog.add(getString(R.string.log_update_install_need_permission))
                tvUpdateStatus.text = getString(R.string.update_status_need_install_permission)
                tvUpdateStatus.setTextColor(getColor(R.color.accent))
            }
            AppUpdater.InstallResult.FAILED -> {
                tvUpdateStatus.text = getString(R.string.update_status_install_failed)
                tvUpdateStatus.setTextColor(getColor(R.color.bad))
            }
        }
        refreshStatus()
    }

    /** '출처를 알 수 없는 앱 설치' 설정에서 돌아왔을 때, 허용됐으면 설치 화면을 이어서 엽니다. */
    private fun continuePendingInstall() {
        if (updateDownloading) return
        val path = AppUpdater.pendingInstallPath(this) ?: return
        if (!AppUpdater.canInstallPackages(this)) return
        AppUpdater.clearPendingInstall(this)
        val file = File(path)
        if (!file.exists()) {
            tvUpdateStatus.text = getString(R.string.update_status_install_failed)
            tvUpdateStatus.setTextColor(getColor(R.color.bad))
            return
        }
        tvUpdateStatus.text = getString(R.string.update_status_downloaded)
        tvUpdateStatus.setTextColor(getColor(R.color.ok))
        continueInstall(file)
    }

    // ---------------------------------------------------------------- 4.2: 음성 민감도

    private fun onSensitivityClicked(value: String) {
        RemoteConfigManager.setUserSensitivity(this, value)
        refreshSensitivityUi()
        val label = when (value) {
            RemoteConfigManager.SENSITIVITY_LOW -> getString(R.string.sens_low)
            RemoteConfigManager.SENSITIVITY_HIGH -> getString(R.string.sens_high)
            else -> getString(R.string.sens_normal)
        }
        val message = getString(R.string.log_sensitivity_set_fmt, label)
        VoicePilotLog.add(message)
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
        refreshStatus()
    }

    private fun refreshSensitivityUi() {
        val current = RemoteConfigManager.userSensitivity(this)
        val params = RemoteConfigManager.effectiveVadParams(this)
        val selectedId = when (current) {
            RemoteConfigManager.SENSITIVITY_LOW -> R.id.btnSensLow
            RemoteConfigManager.SENSITIVITY_HIGH -> R.id.btnSensHigh
            else -> R.id.btnSensNormal
        }
        for ((id, button) in listOf(
            R.id.btnSensLow to btnSensLow,
            R.id.btnSensNormal to btnSensNormal,
            R.id.btnSensHigh to btnSensHigh
        )) {
            button.backgroundTintList = ColorStateList.valueOf(
                getColor(if (id == selectedId) R.color.ok else R.color.primary)
            )
        }
        val label = when (current) {
            RemoteConfigManager.SENSITIVITY_LOW -> getString(R.string.sens_low)
            RemoteConfigManager.SENSITIVITY_HIGH -> getString(R.string.sens_high)
            else -> getString(R.string.sens_normal)
        }
        tvSensitivityStatus.text = if (params.manual) {
            getString(
                R.string.sens_status_user_fmt,
                label,
                params.minRms.toInt(),
                params.endSilenceMs / 1000.0
            )
        } else {
            getString(
                R.string.sens_status_remote_fmt,
                label,
                params.minRms.toInt(),
                params.endSilenceMs / 1000.0
            )
        }
    }

    // ---------------------------------------------------------------- 4.2: 내 명령 언어

    private fun onCommandLanguageClicked(language: String) {
        GeminiPrefs.setCommandLanguage(this, language)
        refreshCommandLanguageUi()
        val message = getString(R.string.log_command_language_set_fmt, commandLanguageLabel(language))
        VoicePilotLog.add(message)
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
        refreshStatus()
    }

    private fun commandLanguageLabel(language: String): String = when (language) {
        GeminiPrefs.LANG_KO -> getString(R.string.lang_ko)
        GeminiPrefs.LANG_JA -> getString(R.string.lang_ja)
        GeminiPrefs.LANG_EN -> getString(R.string.lang_en)
        else -> getString(R.string.lang_auto)
    }

    private fun refreshCommandLanguageUi() {
        val current = GeminiPrefs.getCommandLanguage(this)
        val selectedId = when (current) {
            GeminiPrefs.LANG_KO -> R.id.btnLangKo
            GeminiPrefs.LANG_JA -> R.id.btnLangJa
            GeminiPrefs.LANG_EN -> R.id.btnLangEn
            else -> R.id.btnLangAuto
        }
        for ((id, button) in listOf(
            R.id.btnLangAuto to btnLangAuto,
            R.id.btnLangKo to btnLangKo,
            R.id.btnLangJa to btnLangJa,
            R.id.btnLangEn to btnLangEn
        )) {
            button.backgroundTintList = ColorStateList.valueOf(
                getColor(if (id == selectedId) R.color.ok else R.color.primary)
            )
        }
        tvCommandLanguageStatus.text = getString(
            R.string.log_command_language_set_fmt,
            commandLanguageLabel(current)
        )
    }

    // ---------------------------------------------------------------- 0.7.0: 로컬 오류 기록 (최근 1건)

    private fun refreshCrashUi() {
        val text = CrashLogger.read(this)
        if (text == null) {
            tvCrashStatus.text = getString(R.string.crash_status_none)
            tvCrashStatus.setTextColor(getColor(R.color.text_secondary))
            btnCrashCopy.isEnabled = false
            btnCrashShare.isEnabled = false
            return
        }
        tvCrashStatus.text = getString(
            R.string.crash_status_found_fmt,
            CrashLogger.recordedAtLabel(text),
            text.length
        )
        tvCrashStatus.setTextColor(getColor(R.color.bad))
        btnCrashCopy.isEnabled = true
        btnCrashShare.isEnabled = true
    }

    private fun copyCrashLog() {
        val text = CrashLogger.read(this)
        if (text == null) {
            Toast.makeText(this, R.string.crash_toast_none, Toast.LENGTH_SHORT).show()
            return
        }
        try {
            val clipboard = getSystemService(ClipboardManager::class.java)
            clipboard?.setPrimaryClip(
                ClipData.newPlainText(getString(R.string.crash_share_subject), CrashLogger.shareText(text))
            )
            Toast.makeText(this, R.string.crash_toast_copied, Toast.LENGTH_SHORT).show()
            VoicePilotLog.add(getString(R.string.crash_toast_copied))
        } catch (e: Exception) {
            Toast.makeText(this, e.message ?: getString(R.string.crash_toast_none), Toast.LENGTH_SHORT).show()
        }
        refreshStatus()
    }

    private fun shareCrashLog() {
        val text = CrashLogger.read(this)
        if (text == null) {
            Toast.makeText(this, R.string.crash_toast_none, Toast.LENGTH_SHORT).show()
            return
        }
        try {
            val send = Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_SUBJECT, getString(R.string.crash_share_subject))
                putExtra(Intent.EXTRA_TEXT, CrashLogger.shareText(text))
            }
            startActivity(Intent.createChooser(send, getString(R.string.crash_share_chooser_title)))
        } catch (e: Exception) {
            Toast.makeText(this, e.message ?: getString(R.string.crash_toast_none), Toast.LENGTH_SHORT).show()
        }
    }

    // ---------------------------------------------------------------- 4.3: 호출어 모드 ("다온")

    private fun onWakeWordModeChanged(enabled: Boolean) {
        GeminiPrefs.setWakeWordMode(this, enabled)
        refreshWakeWordUi()
        val message = getString(
            R.string.log_wake_word_set_fmt,
            getString(if (enabled) R.string.wake_word_on else R.string.wake_word_off)
        )
        VoicePilotLog.add(message)
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
        refreshStatus()
    }

    private fun refreshWakeWordUi() {
        val on = GeminiPrefs.isWakeWordMode(this)
        if (swWakeWordMode.isChecked != on) {
            // 리스너가 다시 호출되지 않게 잠시 떼어 놓고 상태만 맞춥니다.
            swWakeWordMode.setOnCheckedChangeListener(null)
            swWakeWordMode.isChecked = on
            swWakeWordMode.setOnCheckedChangeListener(wakeWordListener)
        }
        tvWakeWordStatus.text =
            getString(if (on) R.string.wake_word_status_on else R.string.wake_word_status_off)
        tvWakeWordStatus.setTextColor(getColor(if (on) R.color.ok else R.color.text_secondary))
    }

    // ---------------------------------------------------------------- 0.5.6: 음성으로 대답하기 (기본 OFF)

    private fun onVoiceReplyChanged(enabled: Boolean) {
        // 0.7.1: 끄는 순간 읽고 있던 소리까지 즉시 멈춥니다. (TtsSpeaker.stop)
        TtsSpeaker.setVoiceOutputEnabled(this, enabled)
        refreshVoiceReplyUi()
        val message = getString(
            R.string.log_voice_reply_set_fmt,
            getString(if (enabled) R.string.wake_word_on else R.string.wake_word_off)
        )
        VoicePilotLog.add(message)
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
        refreshStatus()
    }

    /** 0.7.1: 메인 화면 맨 위의 큰 음성 출력 ON/OFF 1탭 버튼 */
    private fun onVoiceOutputButtonClicked() {
        val newValue = !GeminiPrefs.isVoiceReplyEnabled(this)
        TtsSpeaker.setVoiceOutputEnabled(this, newValue)
        VoicePilotLog.add(getString(if (newValue) R.string.log_voice_output_on else R.string.log_voice_output_off))
        Toast.makeText(
            this,
            getString(if (newValue) R.string.voice_output_btn_on else R.string.voice_output_btn_off),
            Toast.LENGTH_SHORT
        ).show()
        refreshVoiceReplyUi()
        refreshStatus()
    }

    private fun refreshVoiceReplyUi() {
        val on = GeminiPrefs.isVoiceReplyEnabled(this)
        if (swVoiceReply.isChecked != on) {
            // 리스너가 다시 호출되지 않게 잠시 떼어 놓고 상태만 맞춥니다.
            swVoiceReply.setOnCheckedChangeListener(null)
            swVoiceReply.isChecked = on
            swVoiceReply.setOnCheckedChangeListener(voiceReplyListener)
        }
        tvVoiceReplyStatus.text =
            getString(if (on) R.string.voice_reply_status_on else R.string.voice_reply_status_off)
        tvVoiceReplyStatus.setTextColor(getColor(if (on) R.color.ok else R.color.text_secondary))
        // 0.7.1: 맨 위 1탭 버튼도 같은 설정을 양방향으로 따라갑니다.
        val label = getString(if (on) R.string.voice_output_btn_on else R.string.voice_output_btn_off)
        btnVoiceOutputToggle.text = label
        btnVoiceOutputToggle.contentDescription = label
        btnVoiceOutputToggle.backgroundTintList =
            ColorStateList.valueOf(getColor(if (on) R.color.ok else R.color.voice_off))
        btnVoiceOutputToggle.setTextColor(getColor(R.color.card))
    }

    // ---------------------------------------------------------------- 0.6.5: 주변 소음 · 유튜브 대화 차단

    private fun onNoiseIsolationChanged(enabled: Boolean) {
        GeminiPrefs.setNoiseIsolationEnabled(this, enabled)
        refreshNoiseIsolationUi()
        val message = getString(
            R.string.log_noise_isolation_set_fmt,
            getString(if (enabled) R.string.wake_word_on else R.string.wake_word_off)
        )
        VoicePilotLog.add(message)
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
        refreshStatus()
    }

    private fun refreshNoiseIsolationUi() {
        val on = GeminiPrefs.isNoiseIsolationEnabled(this)
        if (swNoiseIsolation.isChecked != on) {
            swNoiseIsolation.setOnCheckedChangeListener(null)
            swNoiseIsolation.isChecked = on
            swNoiseIsolation.setOnCheckedChangeListener(noiseIsolationListener)
        }
        tvNoiseIsolationStatus.text =
            getString(if (on) R.string.noise_isolation_status_on else R.string.noise_isolation_status_off)
        tvNoiseIsolationStatus.setTextColor(getColor(if (on) R.color.ok else R.color.text_secondary))
    }

    // ---------------------------------------------------------------- 0.6.5: 호출어("다온")로만 실행

    private fun onWakeWordOnlyChanged(enabled: Boolean) {
        GeminiPrefs.setWakeWordOnlyEnabled(this, enabled)
        refreshWakeWordOnlyUi()
        val message = getString(
            R.string.log_wake_word_only_set_fmt,
            getString(if (enabled) R.string.wake_word_on else R.string.wake_word_off)
        )
        VoicePilotLog.add(message)
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
        refreshStatus()
    }

    private fun refreshWakeWordOnlyUi() {
        val on = GeminiPrefs.isWakeWordOnlyEnabled(this)
        if (swWakeWordOnly.isChecked != on) {
            swWakeWordOnly.setOnCheckedChangeListener(null)
            swWakeWordOnly.isChecked = on
            swWakeWordOnly.setOnCheckedChangeListener(wakeWordOnlyListener)
        }
        tvWakeWordOnlyStatus.text =
            getString(if (on) R.string.wake_word_only_status_on else R.string.wake_word_only_status_off)
        tvWakeWordOnlyStatus.setTextColor(getColor(if (on) R.color.ok else R.color.text_secondary))
        // 0.7.2: 맨 위 1탭 버튼도 같은 설정을 양방향으로 따라갑니다. (현재 모드를 보여 주고, 누르면 반대로 바뀝니다)
        val label = getString(if (on) R.string.wake_only_btn_on else R.string.wake_only_btn_off)
        btnWakeWordOnlyToggle.text = label
        btnWakeWordOnlyToggle.contentDescription = label
        btnWakeWordOnlyToggle.backgroundTintList =
            ColorStateList.valueOf(getColor(if (on) R.color.accent else R.color.ok))
        btnWakeWordOnlyToggle.setTextColor(getColor(R.color.card))
    }

    /** 0.7.2: 메인 화면 맨 위 호출어 모드 ON/OFF 1탭 버튼 */
    private fun onWakeWordOnlyButtonClicked() {
        val newValue = !GeminiPrefs.isWakeWordOnlyEnabled(this)
        GeminiPrefs.setWakeWordOnlyEnabled(this, newValue)
        if (!newValue) WakeWordArm.clear()
        VoicePilotLog.add(
            getString(if (newValue) R.string.log_wake_only_btn_on else R.string.log_wake_only_btn_off)
        )
        Toast.makeText(
            this,
            getString(if (newValue) R.string.wake_only_btn_on else R.string.wake_only_btn_off),
            Toast.LENGTH_SHORT
        ).show()
        refreshWakeWordOnlyUi()
        refreshStatus()
    }

    // ---------------------------------------------------------------- 4.3: 화면 꺼짐 중에도 유지 (배터리 제한 없음)

    private fun isIgnoringBatteryOptimizations(): Boolean = try {
        val pm = getSystemService(PowerManager::class.java)
        pm?.isIgnoringBatteryOptimizations(packageName) ?: false
    } catch (e: Exception) {
        false
    }

    private fun refreshBatteryOptimizationUi() {
        val ignoring = isIgnoringBatteryOptimizations()
        tvBatteryOptimizationStatus.text =
            getString(if (ignoring) R.string.battery_opt_status_on else R.string.battery_opt_status_off)
        tvBatteryOptimizationStatus.setTextColor(getColor(if (ignoring) R.color.ok else R.color.bad))
    }

    /** 시스템의 "배터리 최적화 제외" 목록 설정 화면을 바로 엽니다. */
    private fun openBatteryOptimizationSettings() {
        VoicePilotLog.add(getString(R.string.log_battery_settings_opened))
        try {
            startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
        } catch (e: Exception) {
            try {
                @Suppress("DEPRECATION")
                val fallback = Intent(
                    Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.parse("package:$packageName")
                )
                startActivity(fallback)
            } catch (e2: Exception) {
                Toast.makeText(this, R.string.battery_settings_open_failed, Toast.LENGTH_SHORT).show()
            }
        }
        refreshStatus()
    }

    companion object {
        private const val REQUEST_CODE_CAPTURE = 2001
        private const val REQUEST_CODE_PERMISSIONS = 2002
        private const val REQUEST_CODE_CAPTURE_SESSION = 2003
        private const val REQUEST_CODE_HANDSFREE_CAPTURE = 2004
        private const val SCROLL_TEST_DELAY_MS = 3000L
        private const val AUDIO_STATUS_INTERVAL_MS = 300L
    }
}
