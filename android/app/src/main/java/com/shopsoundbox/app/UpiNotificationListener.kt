package com.shopsoundbox.app

import android.app.Notification
import android.content.Intent
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.util.Log
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

class UpiNotificationListener : NotificationListenerService() {

    private lateinit var prefs: SoundboxPrefs
    private lateinit var syncClient: ShopSyncClient
    private val recentHashes = ConcurrentHashMap<String, Long>()
    private val timeFmt = SimpleDateFormat("hh:mm a", Locale.US)

    override fun onCreate() {
        super.onCreate()
        prefs = SoundboxPrefs(applicationContext)
        syncClient = ShopSyncClient(prefs)
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        if (sbn == null) return
        if (!BuildConfig.IS_COUNTER_APP || !prefs.isConfigured() || prefs.userStopped) return

        val pkg = sbn.packageName ?: return
        if (pkg == applicationContext.packageName) return

        val extras = sbn.notification?.extras ?: return
        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()
        val bigText = extras.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString().orEmpty()
        val mainText = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString().orEmpty()
        val subText = extras.getCharSequence(Notification.EXTRA_SUB_TEXT)?.toString().orEmpty()
        val lines = extras.getCharSequenceArray(Notification.EXTRA_TEXT_LINES)
            ?.joinToString(" ") { it?.toString().orEmpty() }
            .orEmpty()

        val text = listOf(bigText, mainText, subText, lines)
            .filter { it.isNotBlank() }
            .distinct()
            .joinToString(" ")

        // 1. FIRST-LINE SECURITY: drop OTPs, logins, debits, Sent Rs, and requests instantly in memory
        if (PaymentParser.isSensitiveOrRejected(title, text) != null) {
            return
        }

        val qrFilter = prefs.getQrFilter()
        val lowerCombined = "$title $text".lowercase(Locale.ROOT)
        val isKnownApp = PaymentParser.isKnownUpiOrBankPackage(pkg)
        val hasMoneyWord = lowerCombined.contains("rs") || lowerCombined.contains("₹") || lowerCombined.contains("inr")
        val isExplicitBankCredit = qrFilter.allowBankCreditAlerts &&
            (lowerCombined.contains("credited") || lowerCombined.contains("kotak") || (lowerCombined.contains("received") && hasMoneyWord))

        if (!isKnownApp && !isExplicitBankCredit) return

        val appLabel = PaymentParser.detectApp(pkg, title, text)
        val ts = timeFmt.format(Date())

        // 2. Check Bank/Account keyword & QR slots
        val (matchesQr, filterReason) = PaymentParser.matchesQrFilter(pkg, title, text, qrFilter)
        if (!matchesQr) {
            recordDiag("$ts • $appLabel • $filterReason")
            return
        }

        // 3. Parse credit amount (never uploads raw text)
        val parsed = PaymentParser.parse(pkg, title, text)
        if (parsed.ignored) {
            recordDiag("$ts • $appLabel • Skipped (${parsed.reason})")
            return
        }

        // 4. Short-window deduplication (12s)
        val dedupeKey = "${parsed.amount}|${parsed.sender.lowercase()}|${parsed.utr ?: parsed.app}"
        val now = System.currentTimeMillis()
        val prev = recentHashes[dedupeKey]
        if (prev != null && now - prev < 12_000L) return
        recentHashes[dedupeKey] = now

        // 5. Send ONLY amount, sender, app, utr — queue locally if internet is off!
        syncClient.sendVerifiedPayment(
            amount = parsed.amount,
            sender = parsed.sender,
            app = parsed.app,
            utr = parsed.utr
        ) { result ->
            result.onSuccess { status ->
                recordDiag("$ts • ${parsed.app} • ₹${parsed.amount} -> $status ✓")
            }.onFailure {
                prefs.enqueuePendingPayment(parsed.amount, parsed.sender, parsed.app, parsed.utr)
                recordDiag("$ts • ${parsed.app} • ₹${parsed.amount} queued (offline, auto-sends when online)")
            }
        }
    }

    private fun recordDiag(msg: String) {
        Log.d("RAGAMCounter", msg)
        prefs.appendDiagLog(msg)
        val intent = Intent(ACTION_DIAG_UPDATED).apply {
            setPackage(packageName)
        }
        sendBroadcast(intent)
    }

    companion object {
        const val ACTION_DIAG_UPDATED = "com.shopsoundbox.app.DIAG_UPDATED"
    }
}
