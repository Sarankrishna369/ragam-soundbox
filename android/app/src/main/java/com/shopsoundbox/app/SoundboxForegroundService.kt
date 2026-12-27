package com.shopsoundbox.app

import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.Binder
import android.os.Build
import android.os.IBinder
import android.os.SystemClock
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
    private var netCallback: ConnectivityManager.NetworkCallback? = null

    override fun onCreate() {
        super.onCreate()
        prefs = SoundboxPrefs(applicationContext)
        syncClient = ShopSyncClient(prefs)
        speaker = SoundboxSpeaker(applicationContext, prefs)
        syncClient.setListener(this)
        createChannel()
        registerNetworkWatcher()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_QUIT) {
            prefs.userStopped = true
            syncClient.disconnectWebSocket()
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            sendBroadcast(Intent(ACTION_FINISH_APP).setPackage(packageName))
            return START_NOT_STICKY
        }

        if (prefs.userStopped || !prefs.isConfigured()) {
            stopSelf()
            return START_NOT_STICKY
        }

        startForeground(101, buildNotification("Listening for ${prefs.shopName} payments..."))
        syncClient.connectWebSocket()
        if (BuildConfig.IS_COUNTER_APP) {
            syncClient.flushPendingQueue()
        }
        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder = binder

    override fun onTaskRemoved(rootIntent: Intent?) {
        super.onTaskRemoved(rootIntent)
        // If swiped away from Recents accidentally (NOT Quit), keep running in background!
        if (!prefs.userStopped && prefs.isConfigured()) {
            val restartIntent = Intent(applicationContext, SoundboxForegroundService::class.java)
            val pi = PendingIntent.getService(
                applicationContext,
                202,
                restartIntent,
                PendingIntent.FLAG_ONE_SHOT or PendingIntent.FLAG_IMMUTABLE
            )
            val am = getSystemService(Context.ALARM_SERVICE) as AlarmManager
            am.set(AlarmManager.ELAPSED_REALTIME, SystemClock.elapsedRealtime() + 1200, pi)
        }
    }

    override fun onDestroy() {
        try {
            val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
            netCallback?.let { cm.unregisterNetworkCallback(it) }
        } catch (_: Exception) {
        }
        syncClient.disconnectWebSocket()
        speaker.shutdown()
        super.onDestroy()
    }

    private fun registerNetworkWatcher() {
        try {
            val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
            val req = NetworkRequest.Builder()
                .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                .build()
            val cb = object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) {
                    if (!prefs.userStopped && prefs.isConfigured()) {
                        if (BuildConfig.IS_COUNTER_APP) {
                            syncClient.flushPendingQueue()
                        }
                        syncClient.connectWebSocket()
                    }
                }
            }
            netCallback = cb
            cm.registerNetworkCallback(req, cb)
        } catch (_: Exception) {
            // ignore on restricted OEMs
        }
    }

    fun setUiListener(listener: ShopSyncClient.EventsListener?) {
        uiListener = listener
    }

    override fun onConnectionState(connected: Boolean, label: String) {
        if (!prefs.userStopped) {
            val manager = getSystemService(NotificationManager::class.java)
            manager.notify(101, buildNotification("${prefs.shopName}: $label"))
        }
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
                "RAGAM Live Service",
                NotificationManager.IMPORTANCE_LOW
            )
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
    }

    private fun buildNotification(text: String): Notification {
        val openIntent = Intent(this, MainActivity::class.java)
        val openPi = PendingIntent.getActivity(
            this,
            0,
            openIntent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        val quitIntent = Intent(this, SoundboxForegroundService::class.java).apply {
            action = ACTION_QUIT
        }
        val quitPi = PendingIntent.getService(
            this,
            1,
            quitIntent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle(if (BuildConfig.IS_COUNTER_APP) "RAGAM Counter Active" else "RAGAM Soundbox Active")
            .setContentText(text)
            .setSmallIcon(R.drawable.ic_soundbox_launcher)
            .setContentIntent(openPi)
            .addAction(0, "Quit", quitPi)
            .setOngoing(true)
            .build()
    }

    companion object {
        private const val CHANNEL_ID = "shop_soundbox_live"
        const val ACTION_QUIT = "com.shopsoundbox.app.ACTION_QUIT"
        const val ACTION_FINISH_APP = "com.shopsoundbox.app.ACTION_FINISH_APP"
    }
}
