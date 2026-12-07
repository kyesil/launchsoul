package dev.yesil.launchsoul.system

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.provider.Settings
import dev.yesil.launchsoul.R
import dev.yesil.launchsoul.app
import dev.yesil.launchsoul.tx

/**
 * "Keep alive in the background": a foreground service that does nothing but hold the process, so phones that end
 * apps on their own (Honor, Huawei) leave the routines, the waits and the listeners alone. It costs a quiet notification.
 */
class KeepAlive : Service() {
    override fun onBind(i: Intent?): IBinder? = null

    override fun onStartCommand(i: Intent?, flags: Int, id: Int): Int {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CH, tx(R.string.ch_keep_alive), NotificationManager.IMPORTANCE_MIN).apply {
                setShowBadge(false)
            },
        )
        // A tap opens the channel's settings, where the notification can be hidden; the service stays.
        val open = PendingIntent.getActivity(
            this, 0,
            Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, packageName)
                .putExtra(Settings.EXTRA_CHANNEL_ID, CH).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_IMMUTABLE,
        )
        val n = Notification.Builder(this, CH).setSmallIcon(R.drawable.ic_moon)
            .setContentTitle(tx(R.string.keep_alive_running)).setContentText(tx(R.string.keep_alive_tap))
            .setContentIntent(open).setOngoing(true).setShowWhen(false).build()
        runCatching {
            if (Build.VERSION.SDK_INT >= 34) startForeground(ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
            else startForeground(ID, n)
        }.onFailure {
            DebugLog.log("keepalive", "could not start", it)
            stopSelf()
        }
        return START_STICKY
    }

    companion object {
        const val CH = "keep_alive"
        private const val ID = 4711

        /** Starts or stops the service as the setting says; a start the system refuses now is tried again later. */
        fun apply(ctx: Context) {
            val app = ctx.app
            val i = Intent(app, KeepAlive::class.java)
            if (!app.prefs.keepAlive) {
                app.stopService(i)
                return
            }
            runCatching { app.startForegroundService(i) }.onFailure { DebugLog.log("keepalive", "start refused", it) }
        }
    }
}
