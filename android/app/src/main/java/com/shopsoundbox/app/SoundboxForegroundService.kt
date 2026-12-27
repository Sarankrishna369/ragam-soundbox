package com.shopsoundbox.app

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.os.Binder
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat

class SoundboxForegroundService : Service(), ShopSyncClient.EventsListener {

    inner class LocalBinder : Binder() {
        fun getService(): SoundboxForegroundService = this@SoundboxForegroundService
    }

    private val binder = LocalBinder()
    private lateinit var prefs: SoundboxPrefs
    private lateinit var syncClient: ShopSyncClient
    private lateinit var speaker: SoundboxSpeaker
    private var uiListener: ShopSyncClient.EventsListener? = null
    private val spokenIds = HashSet<String>()

    override fun onCreate() {
        super.onCreate()
        prefs = SoundboxPrefs(applicationContext)
        syncClient = ShopSyncClient(prefs)
        speaker = SoundboxSpeaker(applicationContext, prefs)
        syncClient.setListener(this)
        createChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        startForeground(101, buildNotification("Listening for ${prefs.shopName} payments..."))
        syncClient.connectWebSocket()
        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder = binder

    override fun onDestroy() {
        syncClient.disconnectWebSocket()
        speaker.shutdown()
        super.onDestroy()
    }

    fun setUiListener(listener: ShopSyncClient.EventsListener?) {
        uiListener = listener
    }

    fun testSpeak(payment: PaymentEvent) {
        speaker.speak(payment)
    }

    override fun onConnectionState(connected: Boolean, label: String) {
        val manager = getSystemService(NotificationManager::class.java)
        manager.notify(101, buildNotification("${prefs.shopName}: $label"))
        uiListener?.onConnectionState(connected, label)
    }

    override fun onSnapshot(
        todayTotal: Double,
        todayCount: Int,
        listenerNames: List<String>,
        payments: List<PaymentEvent>
    ) {
        uiListener?.onSnapshot(todayTotal, todayCount, listenerNames, payments)
    }

    override fun onNewPayment(payment: PaymentEvent, todayTotal: Double, todayCount: Int) {
        val shouldSpeak = prefs.role == "receiver" || prefs.speakLocally
        if (shouldSpeak && spokenIds.add(payment.id)) {
            speaker.speak(payment)
        }
        uiListener?.onNewPayment(payment, todayTotal, todayCount)
    }

    override fun onListenersUpdated(listenerNames: List<String>) {
        uiListener?.onListenersUpdated(listenerNames)
    }

    override fun onCleared() {
        uiListener?.onCleared()
    }

    private fun createChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "RAGAM Soundbox Live Service",
                NotificationManager.IMPORTANCE_LOW
            )
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
    }

    private fun buildNotification(text: String): Notification {
        val openIntent = Intent(this, MainActivity::class.java)
        val pi = PendingIntent.getActivity(
            this,
            0,
            openIntent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle(if (BuildConfig.IS_COUNTER_APP) "RAGAM Counter Active" else "RAGAM Soundbox Active")
            .setContentText(text)
            .setSmallIcon(R.drawable.ic_soundbox_launcher)
            .setContentIntent(pi)
            .setOngoing(true)
            .build()
    }

    companion object {
        private const val CHANNEL_ID = "shop_soundbox_live"
    }
}
