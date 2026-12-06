package dev.yesil.launchsoul.auto

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.os.Build
import android.os.SystemClock
import android.view.KeyEvent
import dev.yesil.launchsoul.App
import dev.yesil.launchsoul.R
import dev.yesil.launchsoul.app
import dev.yesil.launchsoul.data.Prefs
import dev.yesil.launchsoul.system.Actions
import dev.yesil.launchsoul.system.DebugLog
import dev.yesil.launchsoul.system.SoulAccessibility
import dev.yesil.launchsoul.tx
import org.json.JSONArray
import org.json.JSONObject

/** A paired device and what happens when it connects and when it disconnects; actions are Prefs.ACT_* or Bluetooth.ACT_*. */
data class BtRule(val addr: String, val name: String, val on: Boolean = true, val connect: String = Prefs.ACT_NONE, val disconnect: String = Prefs.ACT_NONE)

object Bluetooth {
    const val ACT_PLAY = "media_play"
    const val ACT_PAUSE = "media_pause"

    /** What a device can do besides the gesture actions; an app can be picked too. */
    val actionNames get() = linkedMapOf(
        Prefs.ACT_NONE to tx(R.string.act_none),
        ACT_PLAY to tx(R.string.bt_play),
        ACT_PAUSE to tx(R.string.bt_pause),
        Prefs.ACT_SEARCH to tx(R.string.act_search),
        Prefs.ACT_LOCK to tx(R.string.act_lock),
        Prefs.ACT_NOTIFICATIONS to tx(R.string.act_notifications),
        Prefs.ACT_TORCH to tx(R.string.act_torch),
        Prefs.ACT_SILENT to tx(R.string.act_silent),
    )

    fun allowed(ctx: Context) = Build.VERSION.SDK_INT < 31 || hasPermission(ctx, Manifest.permission.BLUETOOTH_CONNECT)

    fun rules(app: App): List<BtRule> = runCatching {
        val a = JSONArray(app.prefs.btRules)
        (0 until a.length()).map { i ->
            val o = a.getJSONObject(i)
            BtRule(o.getString("addr"), o.optString("name"), o.optBoolean("on", true), o.optString("connect", Prefs.ACT_NONE), o.optString("disconnect", Prefs.ACT_NONE))
        }
    }.getOrDefault(emptyList())

    fun save(app: App, list: List<BtRule>) {
        val a = JSONArray()
        for (r in list) a.put(JSONObject().put("addr", r.addr).put("name", r.name).put("on", r.on).put("connect", r.connect).put("disconnect", r.disconnect))
        app.prefs.btRules = a.toString()
    }

    /** Paired devices, by name; empty without the permission or with Bluetooth off. */
    @SuppressLint("MissingPermission")
    fun paired(ctx: Context): List<Pair<String, String>> = runCatching {
        if (!allowed(ctx)) return emptyList()
        ctx.getSystemService(BluetoothManager::class.java).adapter.bondedDevices
            .map { it.address to (it.alias ?: it.name ?: it.address) }.sortedBy { it.second.lowercase() }
    }.getOrDefault(emptyList())

    /** A device sends a connect and a disconnect for every link it opens; the same event within a few seconds is said once. */
    private val last = HashMap<String, Long>()

    @SuppressLint("MissingPermission")
    fun event(app: App, i: Intent) {
        val connected = when (i.action) {
            BluetoothDevice.ACTION_ACL_CONNECTED -> true
            BluetoothDevice.ACTION_ACL_DISCONNECTED -> false
            else -> return
        }
        val dev: BluetoothDevice = (if (Build.VERSION.SDK_INT >= 33) i.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java)
        else @Suppress("DEPRECATION") i.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE)) ?: return
        Routines.bluetooth(app, dev.address, connected)
        val r = rules(app).firstOrNull { it.addr.equals(dev.address, ignoreCase = true) && it.on } ?: return
        val key = "${r.addr}/$connected"
        val now = SystemClock.elapsedRealtime()
        synchronized(last) {
            if (now - (last[key] ?: -60_000L) < 5_000) return
            last[key] = now
        }
        val act = if (connected) r.connect else r.disconnect
        DebugLog.log("bt", "${if (connected) "connected" else "disconnected"} act=$act")
        if (act == Prefs.ACT_NONE) return
        app.history.log(tx(if (connected) R.string.log_bt_connected else R.string.log_bt_disconnected, r.name, name(app, act)))
        // Starting an app from the background is allowed to an app whose accessibility service is on.
        val ctx: Context = SoulAccessibility.instance ?: app
        app.main.postDelayed({ run(ctx, act) }, if (connected) 1500 else 0)
    }

    private fun name(app: App, act: String): String = actionNames[act] ?: Prefs.actionNames[act]
        ?: act.takeIf { it.startsWith(Prefs.ACT_APP) }?.let { a -> app.apps[a.removePrefix(Prefs.ACT_APP)]?.label } ?: act

    fun run(ctx: Context, act: String) {
        when (act) {
            ACT_PLAY, ACT_PAUSE -> {
                val am = ctx.getSystemService(AudioManager::class.java)
                val code = if (act == ACT_PLAY) KeyEvent.KEYCODE_MEDIA_PLAY else KeyEvent.KEYCODE_MEDIA_PAUSE
                for (a in listOf(KeyEvent.ACTION_DOWN, KeyEvent.ACTION_UP)) am.dispatchMediaKeyEvent(KeyEvent(a, code))
            }
            else -> Actions.run(ctx, act)
        }
    }
}

class BtReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, i: Intent) {
        runCatching { Bluetooth.event(ctx.app, i) }.onFailure { DebugLog.log("bt", "error", it) }
    }
}
