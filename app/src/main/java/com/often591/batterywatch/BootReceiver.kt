package com.often591.batterywatch

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (Prefs.running(context)) {
            try { WatchService.start(context) } catch (e: Throwable) { }
        }
    }
}
