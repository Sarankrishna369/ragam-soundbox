package com.shopsoundbox.app

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.provider.Telephony
import android.telephony.SmsManager
import java.time.Instant
import java.util.UUID

class SmsBackupReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Telephony.Sms.Intents.SMS_RECEIVED_ACTION) return
        val prefs = SoundboxPrefs(context.applicationContext)
        if (!prefs.smsBackupEnabled) return

        val messages = Telephony.Sms.Intents.getMessagesFromIntent(intent)
        for (sms in messages) {
            val senderAddress = sms.originatingAddress.orEmpty()
            val body = sms.messageBody.orEmpty().trim()
            if (body.isEmpty()) continue

            if (prefs.role == "receiver" && body.startsWith("SBX|")) {
                handleIncomingBackupSms(context, prefs, body)
            } else if (prefs.role == "sender" && prefs.isConfigured() && !prefs.getQrFilter().ignoreBankSms) {
                handleBankCreditSms(context, prefs, senderAddress, body)
            }
        }
    }

    private fun handleIncomingBackupSms(context: Context, prefs: SoundboxPrefs, body: String) {
        val parts = body.split("|")
        if (parts.size < 4) return
        val amount = parts[1].toDoubleOrNull() ?: return
        val sender = parts[2].ifBlank { "Customer" }
        val app = parts[3].ifBlank { "SMS Backup" }
        val utr = parts.getOrNull(4)?.takeIf { it.isNotBlank() }

        val event = PaymentEvent(
            id = "sms_${UUID.randomUUID().toString().take(8)}",
            amount = amount,
            sender = sender,
            app = "$app (SMS)",
            utr = utr,
            verified = true,
            source = "sms_backup",
            timestamp = Instant.now().toString()
        )
        val cached = prefs.loadCachedPayments()
        cached.add(0, event)
        prefs.saveCachedPayments(cached)

        val updateIntent = Intent(ACTION_SMS_PAYMENT_RECEIVED).apply {
            setPackage(context.packageName)
            putExtra("id", event.id)
            putExtra("amount", event.amount)
            putExtra("sender", event.sender)
            putExtra("app", event.app)
            putExtra("utr", event.utr ?: "")
            putExtra("timestamp", event.timestamp)
        }
        context.sendBroadcast(updateIntent)
    }

    private fun handleBankCreditSms(context: Context, prefs: SoundboxPrefs, address: String, body: String) {
        val parsed = PaymentParser.parse("sms", address, body)
        if (parsed.ignored) return

        val (matchesQr, _) = PaymentParser.matchesQrFilter("sms", address, body, prefs.getQrFilter())
        if (!matchesQr) return

        val syncClient = ShopSyncClient(prefs)
        syncClient.sendVerifiedPayment(parsed.amount, parsed.sender, parsed.app, parsed.utr) { result ->
            result.onFailure {
                if (prefs.smsTargetPhone.isNotBlank()) {
                    try {
                        val safeSender = parsed.sender.replace("|", " ").take(24)
                        val msg = "SBX|${parsed.amount}|$safeSender|Bank SMS|${parsed.utr ?: ""}"
                        @Suppress("DEPRECATION")
                        SmsManager.getDefault().sendTextMessage(prefs.smsTargetPhone, null, msg, null, null)
                    } catch (_: Exception) {
                    }
                }
            }
        }
    }

    companion object {
        const val ACTION_SMS_PAYMENT_RECEIVED = "com.shopsoundbox.app.SMS_PAYMENT_RECEIVED"
    }
}
