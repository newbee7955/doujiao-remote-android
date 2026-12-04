package com.doujiao.remote.signal

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import com.doujiao.remote.MainActivity
import com.doujiao.remote.R

/**
 * Keeps the user-started signaling worker schedulable while its Activity is stopped.
 * The existing SignalClient owns the socket and heartbeat. Never reconnect on service restart.
 */
class SignalService : Service() {
    override fun onBind(intent: Intent) = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val notifications = getSystemService(NotificationManager::class.java)
        notifications.createNotificationChannel(
            NotificationChannel(CHANNEL, "远程协助信令", NotificationManager.IMPORTANCE_LOW)
        )
        val openApp = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            }, PendingIntent.FLAG_IMMUTABLE
        )
        val notification = Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_signal)
            .setContentTitle("豆角远程协助 · 信令服务")
            .setContentText("正在保持信令连接，点按返回应用管理连接")
            .setContentIntent(openApp)
            .setCategory(Notification.CATEGORY_SERVICE)
            .setVisibility(Notification.VISIBILITY_PRIVATE)
            .setOnlyAlertOnce(true)
            .setOngoing(true)
            .build()
        startForeground(NOTIFICATION_ID, notification)
        return START_NOT_STICKY
    }

    companion object {
        private const val CHANNEL = "signaling"
        private const val NOTIFICATION_ID = 1

        fun start(context: Context): Boolean = try {
            context.startForegroundService(Intent(context, SignalService::class.java)) != null
        } catch (_: IllegalStateException) {
            false // A system background-start restriction must not prevent foreground use.
        } catch (_: SecurityException) {
            false
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, SignalService::class.java))
        }
    }
}
