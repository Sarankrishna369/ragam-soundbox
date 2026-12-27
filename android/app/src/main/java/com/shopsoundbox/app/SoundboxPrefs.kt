package com.shopsoundbox.app

import android.content.Context
import android.net.Uri
import org.json.JSONArray
import org.json.JSONObject

data class PaymentEvent(
    val id: String,
    val amount: Double,
    val sender: String,
    val app: String,
    val utr: String?,
    val verified: Boolean,
    val source: String,
    val timestamp: String
)

data class QrSlot(
    val rawInput: String = "",
    val vpa: String = "",
    val merchantName: String = "",
    val appFilter: String = "none" // none, business_only, gpay_business, phonepe_business, paytm_business, gpay, phonepe, paytm, bhim
)

data class QrFilterConfig(
    val ignoreBankSms: Boolean = true,
    val strictMatch: Boolean = false,
    val qr1: QrSlot = QrSlot(appFilter = "all_upi"),
    val qr2: QrSlot = QrSlot(appFilter = "none")
)

class SoundboxPrefs(context: Context) {
    private val prefs = context.getSharedPreferences("shop_soundbox_prefs", Context.MODE_PRIVATE)

    var role: String
        get() = if (BuildConfig.IS_COUNTER_APP) "sender" else "receiver"
        set(_) {}

    var serverUrl: String
        get() = prefs.getString("server_url", "https://ragam-soundbox.onrender.com") ?: "https://ragam-soundbox.onrender.com"
        set(v) = prefs.edit().putString("server_url", v.trim().trimEnd('/')).apply()

    var shopId: String
        get() = prefs.getString("shop_id", "") ?: ""
        set(v) = prefs.edit().putString("shop_id", v.trim().uppercase()).apply()

    var shopPin: String
        get() = prefs.getString("shop_pin", "") ?: ""
        set(v) = prefs.edit().putString("shop_pin", v.trim()).apply()

    var shopName: String
        get() = prefs.getString("shop_name", "RAGAM") ?: "RAGAM"
        set(v) = prefs.edit().putString("shop_name", v.trim().ifBlank { "RAGAM" }).apply()

    var bridgeKey: String
        get() = prefs.getString("bridge_key", "") ?: ""
        set(v) = prefs.edit().putString("bridge_key", v.trim()).apply()

    var deviceName: String
        get() = prefs.getString(
            "device_name",
            if (BuildConfig.IS_COUNTER_APP) "Counter Phone" else "Owner Soundbox"
        ) ?: if (BuildConfig.IS_COUNTER_APP) "Counter Phone" else "Owner Soundbox"
        set(v) = prefs.edit().putString("device_name", v.trim()).apply()

    var language: String
        get() = prefs.getString("voice_lang", "en-IN") ?: "en-IN"
        set(v) = prefs.edit().putString("voice_lang", v).apply()

    var voicePreset: String
        get() = prefs.getString("voice_preset", "phonepe_female") ?: "phonepe_female"
        set(v) = prefs.edit().putString("voice_preset", v).apply()

    var shortPhrase: Boolean
        get() = prefs.getBoolean("voice_short_phrase", false)
        set(v) = prefs.edit().putBoolean("voice_short_phrase", v).apply()

    var speakLocally: Boolean
        get() = prefs.getBoolean("speak_locally", false)
        set(v) = prefs.edit().putBoolean("speak_locally", v).apply()

    var smsBackupEnabled: Boolean
        get() = prefs.getBoolean("sms_backup_enabled", false)
        set(v) = prefs.edit().putBoolean("sms_backup_enabled", v).apply()

    var smsTargetPhone: String
        get() = prefs.getString("sms_target_phone", "") ?: ""
        set(v) = prefs.edit().putString("sms_target_phone", v.trim()).apply()

    fun getQrFilter(): QrFilterConfig = QrFilterConfig(
        ignoreBankSms = prefs.getBoolean("qr_ignore_sms", true),
        strictMatch = prefs.getBoolean("qr_strict", false),
        qr1 = QrSlot(
            rawInput = prefs.getString("qr1_raw", prefs.getString("qr_raw", "") ?: "") ?: "",
            vpa = prefs.getString("qr1_vpa", prefs.getString("qr_vpa", "") ?: "") ?: "",
            merchantName = prefs.getString("qr1_merchant", prefs.getString("qr_merchant", "") ?: "") ?: "",
            appFilter = prefs.getString("qr1_app", "all_upi") ?: "all_upi"
        ),
        qr2 = QrSlot(
            rawInput = prefs.getString("qr2_raw", "") ?: "",
            vpa = prefs.getString("qr2_vpa", "") ?: "",
            merchantName = prefs.getString("qr2_merchant", "") ?: "",
            appFilter = prefs.getString("qr2_app", "none") ?: "none"
        )
    )

    fun saveQrFilter(
        ignoreBankSms: Boolean,
        strictMatch: Boolean,
        qr1Raw: String,
        qr1App: String,
        qr2Raw: String,
        qr2App: String
    ): QrFilterConfig {
        val p1 = parseQrInput(qr1Raw)
        val eff1 = if (qr1App == "auto") p1.suggestedAppFilter else qr1App
        val p2 = parseQrInput(qr2Raw)
        val eff2 = if (qr2App == "auto") p2.suggestedAppFilter else qr2App
        prefs.edit()
            .putBoolean("qr_ignore_sms", ignoreBankSms)
            .putBoolean("qr_strict", strictMatch)
            .putString("qr1_raw", qr1Raw.trim())
            .putString("qr1_vpa", p1.vpa)
            .putString("qr1_merchant", p1.merchantName)
            .putString("qr1_app", eff1)
            .putString("qr2_raw", qr2Raw.trim())
            .putString("qr2_vpa", p2.vpa)
            .putString("qr2_merchant", p2.merchantName)
            .putString("qr2_app", eff2)
            .apply()
        return getQrFilter()
    }

    data class ParsedQr(val vpa: String, val merchantName: String, val suggestedAppFilter: String)

    fun parseQrInput(raw: String): ParsedQr {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return ParsedQr("", "", "all_upi")

        var vpa = ""
        var merchant = ""
        if (trimmed.startsWith("upi://", ignoreCase = true)) {
            val uri = Uri.parse(trimmed)
            vpa = uri.getQueryParameter("pa")?.trim().orEmpty()
            merchant = uri.getQueryParameter("pn")?.trim().orEmpty()
        } else if (trimmed.contains("@")) {
            vpa = trimmed
        } else {
            merchant = trimmed
        }

        return ParsedQr(vpa, merchant, "all_upi")
    }

    fun appendDiagLog(line: String) {
        val existing = getDiagLogs().toMutableList()
        existing.add(0, line)
        val trimmed = existing.take(12)
        val arr = JSONArray()
        for (item in trimmed) arr.put(item)
        prefs.edit().putString("diag_logs", arr.toString()).apply()
    }

    fun getDiagLogs(): List<String> {
        val raw = prefs.getString("diag_logs", null) ?: return emptyList()
        return try {
            val arr = JSONArray(raw)
            (0 until arr.length()).map { arr.getString(it) }
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun buildPairingCode(): String {
        val obj = JSONObject().apply {
            put("serverUrl", serverUrl)
            put("shopId", shopId)
            put("pin", shopPin)
            put("shopName", shopName)
            put("bridgeKey", bridgeKey)
        }
        return "SOUNDBOX:${android.util.Base64.encodeToString(obj.toString().toByteArray(), android.util.Base64.NO_WRAP)}"
    }

    fun applyPairingCode(code: String): Boolean {
        val cleaned = code.trim()
        val payload = if (cleaned.startsWith("SOUNDBOX:")) {
            String(android.util.Base64.decode(cleaned.removePrefix("SOUNDBOX:"), android.util.Base64.DEFAULT))
        } else {
            cleaned
        }
        return try {
            val obj = JSONObject(payload)
            if (obj.has("serverUrl")) serverUrl = obj.getString("serverUrl")
            if (obj.has("shopId")) shopId = obj.getString("shopId")
            if (obj.has("pin")) shopPin = obj.optString("pin", "")
            if (obj.has("shopName")) shopName = obj.optString("shopName", "RAGAM")
            if (obj.has("bridgeKey")) bridgeKey = obj.optString("bridgeKey", "")
            shopId.isNotBlank()
        } catch (_: Exception) {
            false
        }
    }

    fun saveCachedPayments(list: List<PaymentEvent>) {
        val arr = JSONArray()
        for (item in list.take(100)) {
            arr.put(JSONObject().apply {
                put("id", item.id)
                put("amount", item.amount)
                put("sender", item.sender)
                put("app", item.app)
                put("utr", item.utr ?: JSONObject.NULL)
                put("verified", item.verified)
                put("source", item.source)
                put("timestamp", item.timestamp)
            })
        }
        prefs.edit().putString("cached_payments", arr.toString()).apply()
    }

    fun loadCachedPayments(): MutableList<PaymentEvent> {
        val raw = prefs.getString("cached_payments", null) ?: return mutableListOf()
        val out = mutableListOf<PaymentEvent>()
        try {
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                out.add(
                    PaymentEvent(
                        id = o.optString("id"),
                        amount = o.optDouble("amount", 0.0),
                        sender = o.optString("sender", "Customer"),
                        app = o.optString("app", "UPI"),
                        utr = if (o.isNull("utr")) null else o.optString("utr"),
                        verified = o.optBoolean("verified", false),
                        source = o.optString("source", "bridge"),
                        timestamp = o.optString("timestamp", "")
                    )
                )
            }
        } catch (_: Exception) {
            // ignore
        }
        return out
    }

    fun isConfigured(): Boolean = shopId.isNotBlank() && serverUrl.isNotBlank()

    fun clearShop() {
        prefs.edit()
            .remove("shop_id")
            .remove("shop_pin")
            .remove("shop_name")
            .remove("bridge_key")
            .remove("cached_payments")
            .apply()
    }
}
