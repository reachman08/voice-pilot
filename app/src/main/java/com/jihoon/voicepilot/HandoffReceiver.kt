package com.jihoon.voicepilot

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.util.Log

/**
 * DaonVoice 0.7.0: KaiVoice → DaonVoice 인계 수신기 (NOAHVOICE-2 계약 v1)
 *
 * - 받는 action: `com.jihoon.voicepilot.action.HANDOFF`
 * - 검사는 [HandoffContract]·[HandoffGuard] (순수 Kotlin) 가 하고, 여기서는 안드로이드 extras 를 꺼내
 *   넘기고, 통과하면 실행 로그·최근 인계 저장·알림을 남깁니다.
 *
 * **보낸 앱 확인의 한계를 솔직히 적어 둡니다.**
 * - Android 14(API 34)+ 에서만 시스템이 보낸 UID/패키지(`getSentFromUid()`/`getSentFromPackage()`)를
 *   알려 줍니다. 그래서 API 34+ 에서는 `com.kaivoice.app` 이 아닌 앱이 보낸 인계를 거부합니다.
 * - Android 13(API 33)에는 이 API 가 없습니다. 일반 브로드캐스트는 보낸 앱을 안드로이드가 알려 주지 않아
 *   API 33 에서는 extras 계약 검사(필수값·사유·길이·신선도·쿨다운·루프 가드)에만 기대야 합니다.
 *   (이 앱의 minSdk 는 33, 지훈님 폰은 Android 15+ 라 실제로는 보낸 앱 확인이 동작합니다.)
 * - `adb shell am broadcast` 로 시험하면 보낸 UID 가 shell(2000)이라 API 34+ 에서는 거부됩니다.
 */
class HandoffReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != HandoffContract.ACTION) return
        val app = context.applicationContext
        val nowMs = System.currentTimeMillis()

        // 1) 보낸 앱 allowlist 확인 — Android 14(API 34)+ 에서만 시스템이 알려 줍니다.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            val senderPackage = sentFromPackage
            val senderUid = sentFromUid
            if (!isAllowedSender(app, senderPackage, senderUid)) {
                reject(app, "sender_not_allowed", "sender package=${senderPackage ?: "?"} uid=$senderUid")
                return
            }
        }

        // 2) extras 꺼내기 (없거나 타입이 다르면 null → 계약 검사에서 거부)
        val appName = intent.getStringExtra(HandoffContract.EXTRA_APP_NAME)
        val reason = intent.getStringExtra(HandoffContract.EXTRA_REASON)
        val heardText = intent.getStringExtra(HandoffContract.EXTRA_HEARD_TEXT)
        val lang: String? = if (intent.hasExtra(HandoffContract.EXTRA_LANG)) {
            val value = intent.getStringExtra(HandoffContract.EXTRA_LANG)
            if (value == null) {
                reject(app, "invalid_lang", "lang extra is not a string")
                return
            }
            value
        } else {
            null
        }
        val handoffId: String? = if (intent.hasExtra(HandoffContract.EXTRA_HANDOFF_ID)) {
            intent.getStringExtra(HandoffContract.EXTRA_HANDOFF_ID)
        } else {
            null
        }
        val timestampMs: Long? = if (intent.hasExtra(HandoffContract.EXTRA_TIMESTAMP_MS)) {
            @Suppress("DEPRECATION")
            val raw = intent.extras?.get(HandoffContract.EXTRA_TIMESTAMP_MS)
            when (raw) {
                is Long -> raw
                is Int -> raw.toLong()
                is Short -> raw.toLong()
                else -> {
                    reject(app, "invalid_timestamp_ms", "timestamp_ms extra is not a whole number")
                    return
                }
            }
        } else {
            null
        }

        // 3) 계약 검사 + 5초 쿨다운 + LRU 64 루프 가드
        when (val result = guard.process(appName, reason, heardText, timestampMs, lang, handoffId, nowMs)) {
            is HandoffContract.Result.Rejected -> reject(app, result.code, result.detail)
            is HandoffContract.Result.Accepted -> accept(app, result.request, nowMs)
        }
    }

    private fun isAllowedSender(context: Context, senderPackage: String?, senderUid: Int): Boolean {
        if (HandoffContract.isAllowedSenderPackage(senderPackage)) return true
        if (senderUid < 0) return false
        val packages = try {
            context.packageManager.getPackagesForUid(senderUid)
        } catch (e: Exception) {
            null
        } ?: return false
        return packages.any { HandoffContract.isAllowedSenderPackage(it) }
    }

    private fun accept(context: Context, request: HandoffContract.Request, nowMs: Long) {
        val preview = previewText(request.heardText)
        VoicePilotLog.add(
            context.getString(
                R.string.log_handoff_accepted_fmt,
                request.appName,
                request.reason,
                preview
            )
        )
        Log.i(TAG, "accepted handoff: app=${request.appName} reason=${request.reason} lang=${request.lang} id=${request.handoffId ?: "-"}")

        // 최근 인계 1건을 이 기기에만 저장합니다.
        try {
            val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            prefs.edit()
                .putString(KEY_LAST_APP_NAME, request.appName)
                .putString(KEY_LAST_REASON, request.reason)
                .putString(KEY_LAST_HEARD_TEXT, request.heardText)
                .putLong(KEY_LAST_TIMESTAMP_MS, request.timestampMs ?: 0L)
                .putString(KEY_LAST_LANG, request.lang)
                .putString(KEY_LAST_HANDOFF_ID, request.handoffId ?: "")
                .putLong(KEY_LAST_RECEIVED_AT_MS, nowMs)
                .putInt(KEY_RECEIVED_COUNT, prefs.getInt(KEY_RECEIVED_COUNT, 0) + 1)
                .apply()
        } catch (e: Exception) {
            Log.w(TAG, "could not save last handoff", e)
        }

        notifyAccepted(context, request, preview)
    }

    private fun reject(context: Context, code: String, detail: String) {
        VoicePilotLog.add(context.getString(R.string.log_handoff_rejected_fmt, code, detail))
        Log.w(TAG, "rejected handoff ($code): $detail")
    }

    private fun previewText(text: String): String {
        val clean = text.replace('\n', ' ').trim()
        return if (clean.length > 60) clean.substring(0, 60) + "…" else clean.ifEmpty { "—" }
    }

    private fun notifyAccepted(context: Context, request: HandoffContract.Request, preview: String) {
        try {
            val granted = context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) ==
                PackageManager.PERMISSION_GRANTED
            if (!granted) return
            val manager = context.getSystemService(NotificationManager::class.java) ?: return
            manager.createNotificationChannel(
                NotificationChannel(
                    CHANNEL_ID,
                    context.getString(R.string.handoff_channel_name),
                    NotificationManager.IMPORTANCE_DEFAULT
                )
            )
            val text = context.getString(
                R.string.handoff_notif_text_fmt,
                request.appName,
                request.reason,
                preview
            )
            val tapIntent = Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            }
            val pending = PendingIntent.getActivity(
                context,
                REQUEST_CODE_TAP,
                tapIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            val notification = Notification.Builder(context, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_notification)
                .setContentTitle(context.getString(R.string.handoff_notif_title))
                .setContentText(text)
                .setStyle(Notification.BigTextStyle().bigText(text))
                .setAutoCancel(true)
                .setContentIntent(pending)
                .build()
            manager.notify(NOTIFICATION_ID, notification)
        } catch (e: Exception) {
            Log.w(TAG, "handoff notification failed", e)
        }
    }

    companion object {
        private const val TAG = "DaonVoiceHandoff"
        private const val CHANNEL_ID = "voicepilot_handoff"
        private const val NOTIFICATION_ID = 2001
        private const val REQUEST_CODE_TAP = 2001

        const val PREFS_NAME = "voicepilot_handoff"
        const val KEY_LAST_APP_NAME = "last_app_name"
        const val KEY_LAST_REASON = "last_reason"
        const val KEY_LAST_HEARD_TEXT = "last_heard_text"
        const val KEY_LAST_TIMESTAMP_MS = "last_timestamp_ms"
        const val KEY_LAST_LANG = "last_lang"
        const val KEY_LAST_HANDOFF_ID = "last_handoff_id"
        const val KEY_LAST_RECEIVED_AT_MS = "last_received_at_ms"
        const val KEY_RECEIVED_COUNT = "received_count"

        /** 브로드캐스트마다 새 인스턴스가 만들어지므로 가드는 프로세스 전체에서 하나를 씁니다. */
        private val guard = HandoffGuard()

        /** 테스트·디버그용 가드 초기화 (보통 부르지 않음) */
        fun resetGuardForTest() = guard.reset()
    }
}
