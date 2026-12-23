package io.a6.rowingbridge

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import android.os.PowerManager

/** Keeps a session going while the app is in the background or the screen is off. */
class BridgeService : Service() {
    private lateinit var wakeLock: PowerManager.WakeLock

    override fun onCreate() {
        val channel =
            NotificationChannel(CHANNEL, getString(R.string.notification_channel), NotificationManager.IMPORTANCE_LOW)
        getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        wakeLock =
            getSystemService(PowerManager::class.java)
                .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "rowing-bridge:session")
        wakeLock.acquire(MAX_SESSION_MS)
    }

    override fun onStartCommand(
        intent: Intent?,
        flags: Int,
        startId: Int,
    ): Int {
        val notification =
            Notification
                .Builder(this, CHANNEL)
                .setSmallIcon(R.drawable.ic_rower)
                .setContentTitle(getString(R.string.app_name))
                .setContentText(getString(R.string.notification_text))
                .setContentIntent(
                    PendingIntent.getActivity(
                        this,
                        0,
                        Intent(this, MainActivity::class.java),
                        PendingIntent.FLAG_IMMUTABLE,
                    ),
                ).build()
        startForeground(1, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE)
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        if (wakeLock.isHeld) wakeLock.release()
    }

    override fun onBind(intent: Intent): IBinder? = null

    companion object {
        private const val CHANNEL = "session"
        private const val MAX_SESSION_MS = 6 * 60 * 60 * 1000L

        fun setRunning(
            context: Context,
            running: Boolean,
        ) {
            val intent = Intent(context, BridgeService::class.java)
            if (running) context.startService(intent) else context.stopService(intent)
        }
    }
}
