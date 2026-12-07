package dev.yesil.launchsoul.system

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import dev.yesil.launchsoul.R
import dev.yesil.launchsoul.app
import dev.yesil.launchsoul.tx

/**
 * "Keep alive in the background": a foreground service that does nothing but hold the process, so phones that end
 * apps on their own (Honor, Huawei) leave the routines, the waits and the listeners alone. Its notification is hidden.
 */
class KeepAlive : Service() {
    override fun onBind(i: Intent?): IBinder? = null

    override fun onStartCommand(i: Intent?, flags: Int, id: Int): Int {
        val nm = getSystemService(NotificationManager::class.java)
        // A blocked channel: Android still lists the service under "Apps in use", but nothing shows in the shade.
        nm.deleteNotificationChannel(OLD_CH)
        nm.createNotificationChannel(NotificationChannel(CH, tx(R.string.ch_keep_alive), NotificationManager.IMPORTANCE_NONE))
        val n = Notification.Builder(this, CH).setSmallIcon(R.drawable.ic_moon)
            .setContentTitle(tx(R.string.keep_alive_running)).setOngoing(true).setShowWhen(false).build()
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
        const val CH = "keep_alive_hidden"
        private const val OLD_CH = "keep_alive"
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
