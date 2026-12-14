package com.opennote.app

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat

/**
 * Keeps a Google Drive transfer alive while it runs. Without a foreground service Android may cut the app's
 * network when the screen turns off or another app is opened, and uploads end with "connection abort" or
 * "unable to resolve host". The service holds a partial wake lock and a Wi-Fi lock and stops when sync ends.
 */
class CloudSyncService : Service() {
    private var wakeLock: PowerManager.WakeLock? = null
    private var wifiLock: WifiManager.WifiLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel(CHANNEL, "Google Drive sync", NotificationManager.IMPORTANCE_LOW))
        val notification = NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.stat_notify_sync)
            .setContentTitle("Syncing with Google Drive")
            .setContentText("OpenNote keeps the connection open until sync finishes.")
            .setOngoing(true)
            .setSilent(true)
            .setProgress(0, 0, true)
            .build()
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
            } else startForeground(NOTIFICATION_ID, notification)
        } catch (error: Exception) {
            // Starting from the background is not allowed on newer Android versions; sync continues without it.
            android.util.Log.w("OpenNoteSync", "Could not keep sync in the foreground", error)
            stopSelf()
            return START_NOT_STICKY
        }
        if (wakeLock == null) wakeLock = getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "OpenNote:DriveSync").apply {
                setReferenceCounted(false); acquire(MAX_HOLD_MS)
            }
        if (wifiLock == null) wifiLock = applicationContext.getSystemService(WifiManager::class.java)
            ?.createWifiLock(if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) WifiManager.WIFI_MODE_FULL_LOW_LATENCY
                else @Suppress("DEPRECATION") WifiManager.WIFI_MODE_FULL_HIGH_PERF, "OpenNote:DriveSync")
            ?.apply { setReferenceCounted(false); acquire() }
        return START_NOT_STICKY
    }

    /** Android limits data-sync services to a few hours a day; stop cleanly when that time is used up. */
    override fun onTimeout(startId: Int, fgsType: Int) { stopSelf() }

    override fun onDestroy() {
        wakeLock?.takeIf { it.isHeld }?.release()
        wifiLock?.takeIf { it.isHeld }?.release()
        super.onDestroy()
    }

    companion object {
        private const val CHANNEL = "drive-sync"
        private const val NOTIFICATION_ID = 4107
        private const val MAX_HOLD_MS = 3L * 60 * 60 * 1000

        /** Starts the service when a Drive transfer begins and stops it when the transfer ends. */
        fun setActive(context: Context, active: Boolean) {
            val intent = Intent(context, CloudSyncService::class.java)
            runCatching { if (active) ContextCompat.startForegroundService(context, intent) else context.stopService(intent) }
                .onFailure { android.util.Log.w("OpenNoteSync", "Could not change the sync service", it) }
        }
    }
}
