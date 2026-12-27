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
    val appFilter: String = "none"
)

data class QrFilterConfig(
    val allowBankCreditAlerts: Boolean = true,
    val accountKeyword: String = "",
    val strictMatch: Boolean = false,
    val qr1: QrSlot = QrSlot(appFilter = "all_upi"),
    val qr2: QrSlot = QrSlot(appFilter = "none")
)

class SoundboxPrefs(context: Context) {
    private val prefs = context.getSharedPreferences("shop_soundbox_prefs", Context.MODE_PRIVATE)

    val deviceId: String
        get() {
            var id = prefs.getString("device_id", null)
            if (id.isNullOrBlank()) {
                id = java.util.UUID.randomUUID().toString().take(12)
                prefs.edit().putString("device_id", id).apply()
            }
            return id
        }

    var userStopped: Boolean
        get() = prefs.getBoolean("user_stopped", false)
        set(v) = prefs.edit().putBoolean("user_stopped", v).apply()

    val role: String
        get() = if (BuildConfig.IS_COUNTER_APP) "sender" else "receiver"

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

    var cachedTodayTotal: Double
        get() = if (cachedTodayDate == todayIstKey()) prefs.getFloat("cached_today_total", 0f).toDouble() else 0.0
        set(v) {
            prefs.edit()
                .putString("cached_today_date", todayIstKey())
                .putFloat("cached_today_total", v.toFloat())
                .apply()
        }

    var cachedTodayCount: Int
        get() = if (cachedTodayDate == todayIstKey()) prefs.getInt("cached_today_count", 0) else 0
        set(v) {
            prefs.edit()
                .putString("cached_today_date", todayIstKey())
                .putInt("cached_today_count", v)
                .apply()
        }

    private val cachedTodayDate: String
        get() = prefs.getString("cached_today_date", "") ?: ""

    fun todayIstKey(): String {
        val fmt = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US)
        fmt.timeZone = java.util.TimeZone.getTimeZone("Asia/Kolkata")
        return fmt.format(java.util.Date())
    }

    private fun parseUtcIso(isoTimestamp: String): java.util.Date? {
        val formats = listOf(
            "yyyy-MM-dd'T'HH:mm:ss.SSS'Z'",
            "yyyy-MM-dd'T'HH:mm:ss'Z'",
            "yyyy-MM-dd'T'HH:mm:ss"
        )
        val clean = isoTimestamp.trim()
        for (pattern in formats) {
            try {
                val fmt = java.text.SimpleDateFormat(pattern, java.util.Locale.US)
                fmt.timeZone = java.util.TimeZone.getTimeZone("UTC")
                val parsed = fmt.parse(clean)
                if (parsed != null) return parsed
            } catch (_: Exception) {
            }
        }
        return null
    }

    fun istDateKey(isoTimestamp: String?): String {
        if (isoTimestamp.isNullOrBlank()) return todayIstKey()
        val date = parseUtcIso(isoTimestamp) ?: return todayIstKey()
        val fmt = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US)
        fmt.timeZone = java.util.TimeZone.getTimeZone("Asia/Kolkata")
        return fmt.format(date)
    }

    fun formatIstDayLabel(dateKey: String): String {
        return try {
            val inFmt = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US)
            val outFmt = java.text.SimpleDateFormat("EEE, dd MMM yyyy", java.util.Locale.US)
            val d = inFmt.parse(dateKey) ?: return dateKey
            outFmt.format(d)
        } catch (_: Exception) {
            dateKey
        }
    }

    fun formatIstTimeOnly(isoTimestamp: String?): String {
        if (isoTimestamp.isNullOrBlank()) return ""
        val date = parseUtcIso(isoTimestamp) ?: return ""
        val fmt = java.text.SimpleDateFormat("hh:mm a", java.util.Locale.US)
        fmt.timeZone = java.util.TimeZone.getTimeZone("Asia/Kolkata")
        return fmt.format(date)
    }

    fun getQrFilter(): QrFilterConfig = QrFilterConfig(
        allowBankCreditAlerts = prefs.getBoolean("qr_allow_bank_credit", true),
        accountKeyword = prefs.getString("qr_account_keyword", "") ?: "",
        strictMatch = prefs.getBoolean("qr_strict", false),
        qr1 = QrSlot(
            rawInput = prefs.getString("qr1_raw", "") ?: "",
            vpa = prefs.getString("qr1_vpa", "") ?: "",
            merchantName = prefs.getString("qr1_merchant", "") ?: "",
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
        allowBankCreditAlerts: Boolean,
        accountKeyword: String,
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
            .putBoolean("qr_allow_bank_credit", allowBankCreditAlerts)
            .putString("qr_account_keyword", accountKeyword.trim())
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
        for (item in list.take(500)) {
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
            .remove("pending_payments")
            .apply()
    }

    data class PendingUpload(
        val id: String,
        val amount: Double,
        val sender: String,
        val app: String,
        val utr: String?
    )

    @Synchronized
    fun enqueuePendingPayment(amount: Double, sender: String, app: String, utr: String?) {
        val list = getPendingPayments().toMutableList()
        val id = java.util.UUID.randomUUID().toString().take(10)
        list.add(PendingUpload(id, amount, sender, app, utr))
        savePendingPayments(list.takeLast(50))
    }

    @Synchronized
    fun getPendingPayments(): List<PendingUpload> {
        val raw = prefs.getString("pending_payments", null) ?: return emptyList()
        val out = mutableListOf<PendingUpload>()
        try {
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                out.add(
                    PendingUpload(
                        id = o.optString("id"),
                        amount = o.optDouble("amount", 0.0),
                        sender = o.optString("sender", "Customer"),
                        app = o.optString("app", "UPI"),
                        utr = if (o.isNull("utr")) null else o.optString("utr")
                    )
                )
            }
        } catch (_: Exception) {
            // ignore
        }
        return out
    }

    @Synchronized
    fun removePendingPayment(id: String) {
        val filtered = getPendingPayments().filter { it.id != id }
        savePendingPayments(filtered)
    }

    private fun savePendingPayments(list: List<PendingUpload>) {
        val arr = JSONArray()
        for (item in list) {
            arr.put(JSONObject().apply {
                put("id", item.id)
                put("amount", item.amount)
                put("sender", item.sender)
                put("app", item.app)
                put("utr", item.utr ?: JSONObject.NULL)
            })
        }
        prefs.edit().putString("pending_payments", arr.toString()).apply()
    }
}
