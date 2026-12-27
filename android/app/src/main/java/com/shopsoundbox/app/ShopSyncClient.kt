package com.shopsoundbox.app

import android.os.Handler
import android.os.Looper
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

class ShopSyncClient(private val prefs: SoundboxPrefs) {

    interface EventsListener {
        fun onConnectionState(connected: Boolean, label: String)
        fun onSnapshot(todayTotal: Double, todayCount: Int, listenerNames: List<String>, payments: List<PaymentEvent>)
        fun onNewPayment(payment: PaymentEvent, todayTotal: Double, todayCount: Int)
        fun onListenersUpdated(listenerNames: List<String>)
        fun onCleared()
    }

    private val client = OkHttpClient.Builder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(0, TimeUnit.SECONDS)
        .pingInterval(20, TimeUnit.SECONDS)
        .build()

    private val jsonMedia = "application/json; charset=utf-8".toMediaType()
    private val mainHandler = Handler(Looper.getMainLooper())
    @Volatile
    private var webSocket: WebSocket? = null
    private var listener: EventsListener? = null
    @Volatile
    private var shouldReconnect = false
    private var reconnectAttempt = 0
    @Volatile
    private var flushingQueue = false
    private val reconnectRunnable = Runnable {
        if (shouldReconnect) openSocket()
    }

    fun setListener(l: EventsListener?) {
        listener = l
    }

    fun createShop(name: String, pin: String, callback: (Result<Unit>) -> Unit) {
        val bodyJson = JSONObject().apply {
            put("name", name)
            put("pin", pin)
        }.toString()

        val req = Request.Builder()
            .url("${prefs.serverUrl}/api/shops")
            .post(bodyJson.toRequestBody(jsonMedia))
            .build()

        Thread {
            try {
                client.newCall(req).execute().use { res ->
                    val raw = res.body?.string().orEmpty()
                    val obj = JSONObject(raw)
                    if (!res.isSuccessful) {
                        throw Exception(obj.optString("error", "Create failed (${res.code})"))
                    }
                    val shop = obj.getJSONObject("shop")
                    prefs.shopId = shop.getString("id")
                    prefs.shopName = shop.getString("name")
                    prefs.shopPin = pin
                    prefs.bridgeKey = obj.getString("bridgeKey")
                    mainHandler.post { callback(Result.success(Unit)) }
                }
            } catch (e: Exception) {
                mainHandler.post { callback(Result.failure(e)) }
            }
        }.start()
    }

    fun joinShop(shopId: String, pin: String, callback: (Result<List<PaymentEvent>>) -> Unit) {
        val cleanId = shopId.trim().uppercase()
        val bodyJson = JSONObject().put("pin", pin).toString()
        val req = Request.Builder()
            .url("${prefs.serverUrl}/api/shops/$cleanId/join")
            .post(bodyJson.toRequestBody(jsonMedia))
            .build()

        Thread {
            try {
                client.newCall(req).execute().use { res ->
                    val raw = res.body?.string().orEmpty()
                    val obj = JSONObject(raw)
                    if (!res.isSuccessful) {
                        throw Exception(obj.optString("error", "Join failed (${res.code})"))
                    }
                    val shop = obj.getJSONObject("shop")
                    prefs.shopId = shop.getString("id")
                    prefs.shopName = shop.getString("name")
                    prefs.shopPin = pin

                    // Also fetch bridgeKey if empty so this device can act as Shop Sender too
                    if (prefs.bridgeKey.isBlank()) {
                        fetchBridgeKeySync(cleanId, pin)?.let { prefs.bridgeKey = it }
                    }

                    val payments = parseTxArray(obj.optJSONArray("transactions"))
                    prefs.saveCachedPayments(payments)
                    val total = shop.optDouble("todayTotal", 0.0)
                    val count = shop.optInt("todayCount", 0)
                    val names = parseListeners(obj.optJSONArray("listeners"))

                    mainHandler.post {
                        listener?.onSnapshot(total, count, names, payments)
                        callback(Result.success(payments))
                    }
                }
            } catch (e: Exception) {
                mainHandler.post { callback(Result.failure(e)) }
            }
        }.start()
    }

    private fun fetchBridgeKeySync(shopId: String, pin: String): String? {
        return try {
            val req = Request.Builder()
                .url("${prefs.serverUrl}/api/shops/$shopId/bridge-info")
                .post(JSONObject().put("pin", pin).toString().toRequestBody(jsonMedia))
                .build()
            client.newCall(req).execute().use { res ->
                if (!res.isSuccessful) return null
                val obj = JSONObject(res.body?.string().orEmpty())
                obj.optString("bridgeKey").takeIf { it.isNotBlank() }
            }
        } catch (_: Exception) {
            null
        }
    }

    fun sendVerifiedPayment(
        amount: Double,
        sender: String,
        app: String,
        utr: String?,
        isTest: Boolean = false,
        callback: (Result<String>) -> Unit
    ) {
        if (prefs.shopId.isBlank() || prefs.bridgeKey.isBlank()) {
            callback(Result.failure(IllegalStateException("Shop Bridge Key not configured")))
            return
        }
        val bodyJson = JSONObject().apply {
            put("amount", amount)
            put("sender", sender)
            put("app", app)
            if (utr != null) put("utr", utr)
            if (isTest) put("isTest", true)
        }.toString()

        val req = Request.Builder()
            .url("${prefs.serverUrl}/api/shops/${prefs.shopId}/webhook")
            .addHeader("x-bridge-key", prefs.bridgeKey)
            .post(bodyJson.toRequestBody(jsonMedia))
            .build()

        Thread {
            try {
                client.newCall(req).execute().use { res ->
                    val raw = res.body?.string().orEmpty()
                    val obj = JSONObject(raw)
                    if (!res.isSuccessful) {
                        throw Exception(obj.optString("error", "Webhook failed (${res.code})"))
                    }
                    val status = obj.optString("status", "recorded")
                    mainHandler.post { callback(Result.success(status)) }
                }
            } catch (e: Exception) {
                mainHandler.post { callback(Result.failure(e)) }
            }
        }.start()
    }

    fun sendSimulatedPayment(amount: Double, sender: String, app: String, callback: (Result<String>) -> Unit) {
        val bodyJson = JSONObject().apply {
            put("pin", prefs.shopPin)
            put("amount", amount)
            put("sender", sender)
            put("app", app)
        }.toString()

        val req = Request.Builder()
            .url("${prefs.serverUrl}/api/shops/${prefs.shopId}/simulate")
            .post(bodyJson.toRequestBody(jsonMedia))
            .build()

        Thread {
            try {
                client.newCall(req).execute().use { res ->
                    val raw = res.body?.string().orEmpty()
                    val obj = JSONObject(raw)
                    if (!res.isSuccessful) {
                        throw Exception(obj.optString("error", "Simulate failed (${res.code})"))
                    }
                    mainHandler.post { callback(Result.success(obj.optString("status", "recorded"))) }
                }
            } catch (e: Exception) {
                mainHandler.post { callback(Result.failure(e)) }
            }
        }.start()
    }

    fun connectWebSocket() {
        if (!prefs.isConfigured()) return
        shouldReconnect = true
        mainHandler.removeCallbacks(reconnectRunnable)
        // If already open/connecting, don't tear down unnecessarily unless called after offline
        openSocket()
    }

    fun disconnectWebSocket() {
        shouldReconnect = false
        mainHandler.removeCallbacks(reconnectRunnable)
        val old = webSocket
        webSocket = null
        old?.close(1000, "Closed")
    }

    fun flushPendingQueue(onSent: ((Int) -> Unit)? = null) {
        if (flushingQueue || !prefs.isConfigured() || prefs.bridgeKey.isBlank()) return
        val pending = prefs.getPendingPayments()
        if (pending.isEmpty()) return
        flushingQueue = true

        Thread {
            var flushed = 0
            for (item in pending) {
                val ok = sendVerifiedSync(item.amount, item.sender, item.app, item.utr)
                if (ok) {
                    prefs.removePendingPayment(item.id)
                    flushed += 1
                } else {
                    break // still offline; stop and retry on next trigger
                }
            }
            flushingQueue = false
            if (flushed > 0 && onSent != null) {
                mainHandler.post { onSent(flushed) }
            }
        }.start()
    }

    private fun sendVerifiedSync(amount: Double, sender: String, app: String, utr: String?): Boolean {
        val bodyJson = JSONObject().apply {
            put("amount", amount)
            put("sender", sender)
            put("app", app)
            if (utr != null) put("utr", utr)
        }.toString()

        val req = Request.Builder()
            .url("${prefs.serverUrl}/api/shops/${prefs.shopId}/webhook")
            .addHeader("x-bridge-key", prefs.bridgeKey)
            .post(bodyJson.toRequestBody(jsonMedia))
            .build()

        return try {
            client.newCall(req).execute().use { it.isSuccessful }
        } catch (_: Exception) {
            false
        }
    }

    private fun openSocket() {
        mainHandler.removeCallbacks(reconnectRunnable)
        val previous = webSocket
        webSocket = null
        previous?.cancel()

        val httpBase = prefs.serverUrl
        val wsBase = when {
            httpBase.startsWith("https://") -> "wss://" + httpBase.removePrefix("https://")
            httpBase.startsWith("http://") -> "ws://" + httpBase.removePrefix("http://")
            else -> "ws://$httpBase"
        }
        val url = "$wsBase/ws?shopId=${enc(prefs.shopId)}&pin=${enc(prefs.shopPin)}&deviceName=${enc(prefs.deviceName)}&deviceId=${enc(prefs.deviceId)}"
        mainHandler.post { listener?.onConnectionState(false, "Connecting") }

        val req = Request.Builder().url(url).build()
        val newSocket = client.newWebSocket(req, object : WebSocketListener() {
            override fun onOpen(ws: WebSocket, response: Response) {
                if (ws !== webSocket) return
                reconnectAttempt = 0
                mainHandler.post { listener?.onConnectionState(true, "LIVE") }
                if (BuildConfig.IS_COUNTER_APP) {
                    flushPendingQueue()
                }
            }

            override fun onMessage(ws: WebSocket, text: String) {
                if (ws !== webSocket) return
                try {
                    val obj = JSONObject(text)
                    when (obj.optString("event")) {
                        "connected" -> {
                            val shop = obj.optJSONObject("shop")
                            val total = shop?.optDouble("todayTotal", 0.0) ?: 0.0
                            val count = shop?.optInt("todayCount", 0) ?: 0
                            val names = parseListeners(obj.optJSONArray("listeners"))
                            mainHandler.post {
                                listener?.onSnapshot(total, count, names, prefs.loadCachedPayments())
                            }
                        }
                        "listeners_updated" -> {
                            val names = parseListeners(obj.optJSONArray("listeners"))
                            mainHandler.post { listener?.onListenersUpdated(names) }
                        }
                        "payment_received" -> {
                            val tx = parseTx(obj.getJSONObject("transaction"))
                            val shop = obj.optJSONObject("shop")
                            val total = shop?.optDouble("todayTotal", 0.0) ?: 0.0
                            val count = shop?.optInt("todayCount", 0) ?: 0
                            val current = prefs.loadCachedPayments()
                            if (current.none { it.id == tx.id }) {
                                current.add(0, tx)
                                prefs.saveCachedPayments(current)
                            }
                            mainHandler.post { listener?.onNewPayment(tx, total, count) }
                        }
                        "transactions_cleared" -> {
                            prefs.saveCachedPayments(emptyList())
                            mainHandler.post { listener?.onCleared() }
                        }
                    }
                } catch (_: Exception) {
                    // ignore malformed packet
                }
            }

            override fun onFailure(ws: WebSocket, t: Throwable, response: Response?) {
                if (ws !== webSocket) return
                scheduleReconnect("Offline")
            }

            override fun onClosed(ws: WebSocket, code: Int, reason: String) {
                if (ws !== webSocket) return
                scheduleReconnect("Reconnecting")
            }
        })
        webSocket = newSocket
    }

    private fun scheduleReconnect(label: String) {
        mainHandler.post { listener?.onConnectionState(false, label) }
        if (!shouldReconnect) return
        mainHandler.removeCallbacks(reconnectRunnable)
        val delayMs = minOf(10000L, 1500L * (1L shl minOf(reconnectAttempt, 3)))
        reconnectAttempt += 1
        mainHandler.postDelayed(reconnectRunnable, delayMs)
    }

    private fun enc(value: String): String = URLEncoder.encode(value, "UTF-8")

    private fun parseListeners(arr: JSONArray?): List<String> {
        if (arr == null) return emptyList()
        val list = mutableListOf<String>()
        for (i in 0 until arr.length()) {
            list.add(arr.getJSONObject(i).optString("deviceName", "Phone"))
        }
        return list
    }

    private fun parseTxArray(arr: JSONArray?): List<PaymentEvent> {
        if (arr == null) return emptyList()
        val list = mutableListOf<PaymentEvent>()
        for (i in 0 until arr.length()) {
            list.add(parseTx(arr.getJSONObject(i)))
        }
        return list
    }

    private fun parseTx(o: JSONObject): PaymentEvent = PaymentEvent(
        id = o.optString("id"),
        amount = o.optDouble("amount", 0.0),
        sender = o.optString("sender", "Customer"),
        app = o.optString("app", "UPI"),
        utr = if (o.isNull("utr")) null else o.optString("utr"),
        verified = o.optBoolean("verified", false),
        source = o.optString("source", "bridge"),
        timestamp = o.optString("timestamp", "")
    )
}
