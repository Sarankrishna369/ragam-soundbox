package com.shopsoundbox.app

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.content.ContextCompat

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED) return
        val prefs = SoundboxPrefs(context.applicationContext)
        if (!prefs.userStopped && prefs.isConfigured()) {
            val svcIntent = Intent(context.applicationContext, SoundboxForegroundService::class.java)
            try {
                ContextCompat.startForegroundService(context.applicationContext, svcIntent)
            } catch (_: Exception) {
                // ignore background start restriction on some OS builds
            }
        }
    }
}
