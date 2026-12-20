package com.often591.batterywatch

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import java.util.concurrent.Executors

class WatchService : Service() {
    private val worker = Executors.newSingleThreadExecutor()
    private val h = Handler(Looper.getMainLooper())
    private val tick = object : Runnable {
        override fun run() {
            post("tick")
            h.postDelayed(this, 10 * 60_000L)
        }
    }
    private val rcv = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            post(intent.action ?: "event")
        }
    }

    private fun post(reason: String) {
        worker.execute {
            try { Sampler.sample(applicationContext, reason) } catch (e: Throwable) { }
        }
    }

    override fun onCreate() {
        super.onCreate()
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel("bw", "耗電記錄", NotificationManager.IMPORTANCE_MIN)
        )
        val n = Notification.Builder(this, "bw")
            .setContentTitle("耗電記錄器執行中")
            .setContentText("在背景記錄電量，異常時自動存證據")
            .setSmallIcon(android.R.drawable.ic_lock_idle_charging)
            .build()
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(1, n)
        }
        val f = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_POWER_CONNECTED)
            addAction(Intent.ACTION_POWER_DISCONNECTED)
        }
        registerReceiver(rcv, f)
        h.post(tick)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int = START_STICKY

    override fun onDestroy() {
        h.removeCallbacksAndMessages(null)
        try { unregisterReceiver(rcv) } catch (e: Throwable) { }
        worker.shutdown()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        fun start(c: Context) {
            Prefs.setRunning(c, true)
            c.startForegroundService(Intent(c, WatchService::class.java))
        }
        fun stop(c: Context) {
            Prefs.setRunning(c, false)
            c.stopService(Intent(c, WatchService::class.java))
        }
    }
}
