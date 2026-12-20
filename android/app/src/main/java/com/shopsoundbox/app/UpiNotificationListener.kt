package com.shopsoundbox.app

import android.app.Notification
import android.content.Intent
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.telephony.SmsManager
import android.util.Log
import java.util.concurrent.ConcurrentHashMap

class UpiNotificationListener : NotificationListenerService() {

    private lateinit var prefs: SoundboxPrefs
    private lateinit var syncClient: ShopSyncClient
    private val recentHashes = ConcurrentHashMap<String, Long>()

    override fun onCreate() {
        super.onCreate()
        prefs = SoundboxPrefs(applicationContext)
        syncClient = ShopSyncClient(prefs)
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        if (sbn == null) return
        if (prefs.role != "sender" || !prefs.isConfigured()) return

        val pkg = sbn.packageName ?: return
        if (pkg == applicationContext.packageName) return
        if (!PaymentParser.isKnownUpiOrSmsPackage(pkg)) return

        val extras = sbn.notification?.extras ?: return
        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()
        val bigText = extras.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString().orEmpty()
        val text = bigText.ifBlank {
            extras.getCharSequence(Notification.EXTRA_TEXT)?.toString().orEmpty()
        }

        // 1. Check QR / Business App filter
        val qrFilter = prefs.getQrFilter()
        val (matchesQr, filterReason) = PaymentParser.matchesQrFilter(pkg, title, text, qrFilter)
        if (!matchesQr) {
            Log.d("ShopSoundbox", filterReason)
            return
        }

        // 2. Parse payment & enforce anti-scam rules
        val parsed = PaymentParser.parse(pkg, title, text)
        if (parsed.ignored) {
            Log.d("ShopSoundbox", "Ignored: ${parsed.reason}")
            return
        }

        // 3. Local short-window deduplication (15s)
        val dedupeKey = "${parsed.amount}|${parsed.sender.lowercase()}|${parsed.utr ?: parsed.app}"
        val now = System.currentTimeMillis()
        val prev = recentHashes[dedupeKey]
        if (prev != null && now - prev < 15_000L) return
        recentHashes[dedupeKey] = now

        // 4. Push to Sync Server (or fallback to SMS if offline & enabled)
        syncClient.sendVerifiedPayment(
            amount = parsed.amount,
            sender = parsed.sender,
            app = parsed.app,
            utr = parsed.utr
        ) { result ->
            result.onFailure {
                if (prefs.smsBackupEnabled && prefs.smsTargetPhone.isNotBlank()) {
                    sendOfflineSmsBackup(parsed)
                }
            }
        }

        // Notify foreground service / UI if needed
        val intent = Intent(ACTION_LOCAL_PAYMENT_DETECTED).apply {
            setPackage(packageName)
            putExtra("amount", parsed.amount)
            putExtra("sender", parsed.sender)
            putExtra("app", parsed.app)
            putExtra("utr", parsed.utr ?: "")
        }
        sendBroadcast(intent)
    }

    private fun sendOfflineSmsBackup(parsed: ParsedNotification) {
        try {
            val safeSender = parsed.sender.replace("|", " ").take(24)
            val safeApp = parsed.app.replace("|", " ").take(18)
            val msg = "SBX|${parsed.amount}|$safeSender|$safeApp|${parsed.utr ?: ""}"
            @Suppress("DEPRECATION")
            val smsManager = SmsManager.getDefault()
            smsManager.sendTextMessage(prefs.smsTargetPhone, null, msg, null, null)
        } catch (e: Exception) {
            Log.e("ShopSoundbox", "Offline SMS backup failed: ${e.message}")
        }
    }

    companion object {
        const val ACTION_LOCAL_PAYMENT_DETECTED = "com.shopsoundbox.app.LOCAL_PAYMENT_DETECTED"
    }
}
