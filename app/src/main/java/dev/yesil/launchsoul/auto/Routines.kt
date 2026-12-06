package dev.yesil.launchsoul.auto

import android.Manifest
import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.BatteryManager
import android.os.Build
import android.os.SystemClock
import android.provider.Settings
import android.text.Html
import android.text.TextUtils
import androidx.core.net.toUri
import android.telephony.PhoneStateListener
import android.telephony.TelephonyCallback
import android.telephony.TelephonyManager
import dev.yesil.launchsoul.App
import dev.yesil.launchsoul.R
import dev.yesil.launchsoul.core.fold
import dev.yesil.launchsoul.data.Prefs
import dev.yesil.launchsoul.system.Actions
import dev.yesil.launchsoul.system.DebugLog
import dev.yesil.launchsoul.system.SoulAccessibility
import dev.yesil.launchsoul.tx
import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

/**
 * One condition of a routine. [type] says which, the other fields what of it:
 * - manual: only when started by hand, by a gesture or by the Run button
 * - time: at [n] (minute of the day) on [days]
 * - period: from [n] to [m] (minutes of the day) on [days]; the end may be on the next day
 * - bt: the device [a] (address, named [b]) is connected ([n] 1) or not (0)
 * - wifi: connected ([n] 1) or not (0) to the network named [a] or with the print [b]; both empty means any Wi-Fi
 * - charging: charging ([n] 1) or not (0)
 * - battery: the level is at most [n] %
 * - headset: wired headphones in ([n] 1) or out (0)
 * - app: the app [a] (named [b]) is in front
 * - call: the phone rings ([n] 0) or a call is going on (1)
 * - notif: a notification comes from the app [a] (named [b]; empty is any app) with the words [c] in it (empty is any)
 * [days] has a bit for each day, Monday first.
 */
data class Trigger(
    val type: String, val a: String = "", val b: String = "", val n: Int = 0, val m: Int = 0, val days: Int = ALL_DAYS, val c: String = "",
) {
    /** Happens at a moment, rather than holding for a while. */
    val moment get() = type == T_MANUAL || type == T_TIME || type == T_NOTIF

    fun json(): JSONObject = JSONObject().put("type", type).put("a", a).put("b", b).put("n", n).put("m", m).put("days", days).put("c", c)

    companion object {
        fun of(o: JSONObject) = Trigger(
            o.getString("type"), o.optString("a"), o.optString("b"), o.optInt("n"), o.optInt("m"), o.optInt("days", ALL_DAYS), o.optString("c"),
        )
    }
}

/**
 * Steps are the gesture actions (Prefs.ACT_*, apps, contacts…) or these: "wait:<seconds>", "dnd:off|priority|alarms|total",
 * "ringer:normal|vibrate|silent", "volume:media|ring:<percent>", "rotate:1|0", "notify:<Note.json>", Bluetooth.ACT_PLAY/PAUSE.
 * With [restore], what the steps changed of Do Not Disturb, the sound and the rotation goes back when the conditions end.
 */
data class Routine(
    val id: Long, val name: String, val on: Boolean = true, val triggers: List<Trigger> = emptyList(),
    val steps: List<String> = emptyList(), val restore: Boolean = true,
) {
    val manual get() = triggers.isEmpty() || triggers.any { it.type == T_MANUAL }

    /** Runs at a moment (a time, or by hand) rather than for as long as its conditions hold. */
    val moment get() = triggers.isEmpty() || triggers.any { it.moment }
}

const val ALL_DAYS = 127
const val T_MANUAL = "manual"
const val T_TIME = "time"
const val T_PERIOD = "period"
const val T_BT = "bt"
const val T_WIFI = "wifi"
const val T_CHARGING = "charging"
const val T_BATTERY = "battery"
const val T_HEADSET = "headset"
const val T_APP = "app"
const val T_CALL = "call"
const val T_NOTIF = "notif"

/**
 * What a "notify:" step shows. [style]: sound, silent, sticky (stays until the routine ends) or toast.
 * [title] and [text] may hold {routine}, {why}, {time}, {date}, {battery}, {app}, {title}, {text}; **bold**, _italic_.
 * An old step held only the text.
 */
data class Note(val style: String = N_SOUND, val title: String = "{routine}", val text: String = "") {
    fun step() = "notify:" + JSONObject().put("s", style).put("t", title).put("x", text)

    companion object {
        fun of(step: String): Note {
            val raw = step.removePrefix("notify:")
            if (!raw.startsWith("{")) return Note(text = raw)
            val o = runCatching { JSONObject(raw) }.getOrNull() ?: return Note(text = raw)
            return Note(o.optString("s", N_SOUND), o.optString("t"), o.optString("x"))
        }
    }
}

const val N_SOUND = "sound"
const val N_SILENT = "silent"
const val N_STICKY = "sticky"
const val N_TOAST = "toast"

object Routines {
    const val ACT_ROUTINE = "routine:"
    private const val CH_LOUD = "routine_loud"
    private const val CH_QUIET = "routine_quiet"
    const val A_ALARM = "dev.yesil.launchsoul.ROUTINE"
    const val A_RESUME = "dev.yesil.launchsoul.ROUTINE_RESUME"

    // ---- storage

    fun all(app: App): List<Routine> = runCatching {
        val a = JSONArray(app.prefs.routines)
        (0 until a.length()).map { i ->
            val o = a.getJSONObject(i)
            val t = o.optJSONArray("triggers") ?: JSONArray()
            val s = o.optJSONArray("steps") ?: JSONArray()
            Routine(
                o.getLong("id"), o.optString("name"), o.optBoolean("on", true),
                (0 until t.length()).map { Trigger.of(t.getJSONObject(it)) }, (0 until s.length()).map { s.getString(it) },
                o.optBoolean("restore", true),
            )
        }
    }.getOrDefault(emptyList())

    operator fun get(app: App, id: Long) = all(app).firstOrNull { it.id == id }

    fun save(app: App, list: List<Routine>) {
        val a = JSONArray()
        for (r in list) a.put(
            JSONObject().put("id", r.id).put("name", r.name).put("on", r.on).put("restore", r.restore)
                .put("triggers", JSONArray().apply { r.triggers.forEach { put(it.json()) } })
                .put("steps", JSONArray().apply { r.steps.forEach { put(it) } }),
        )
        app.prefs.routines = a.toString()
        // A routine turned off or deleted while it ran ends now.
        val ids = list.filter { it.on }.map { it.id }.toSet()
        for (id in active(app).filter { it !in ids }) stop(app, id, tx(R.string.why_changed))
        changed(app)
    }

    fun put(app: App, r: Routine) {
        val l = all(app)
        save(app, if (l.any { it.id == r.id }) l.map { if (it.id == r.id) r else it } else l + r)
    }

    fun delete(app: App, id: Long) = save(app, all(app).filter { it.id != id })

    private fun active(app: App): Set<Long> = app.prefs.routinesActive.mapNotNull { it.toLongOrNull() }.toSet()

    private fun setActive(app: App, s: Set<Long>) {
        app.prefs.routinesActive = s.map { it.toString() }.toSet()
    }

    fun isActive(app: App, id: Long) = id in active(app)

    // ---- what the phone is doing now

    /** The app in front, as the accessibility service saw it last. */
    @Volatile var front: String? = null
        private set

    @Volatile private var callState = TelephonyManager.CALL_STATE_IDLE

    private fun holds(app: App, t: Trigger): Boolean = when (t.type) {
        T_PERIOD -> inPeriod(t)
        T_BT -> (t.a.uppercase() in app.prefs.routinesBt) == (t.n == 1)
        T_WIFI -> {
            val print = HomeDnd.fingerprint()
            val on = print != null && (t.a.isEmpty() && t.b.isEmpty() || t.b.isNotEmpty() && t.b == print ||
                t.a.isNotEmpty() && t.a.equals(HomeDnd.ssid(app), ignoreCase = true))
            on == (t.n == 1)
        }
        T_CHARGING -> battery(app).first == (t.n == 1)
        T_BATTERY -> battery(app).second in 0..t.n
        T_HEADSET -> headset(app) == (t.n == 1)
        T_APP -> front == t.a
        T_CALL -> if (t.n == 0) callState == TelephonyManager.CALL_STATE_RINGING else callState == TelephonyManager.CALL_STATE_OFFHOOK
        else -> true // the moments are checked when they come
    }

    private fun dayOk(days: Int, d: LocalDateTime) = days and (1 shl (d.dayOfWeek.value - 1)) != 0

    private fun inPeriod(t: Trigger, now: LocalDateTime = LocalDateTime.now()): Boolean {
        val m = now.hour * 60 + now.minute
        return if (t.n <= t.m) m in t.n until t.m && dayOk(t.days, now)
        // Over midnight: the part after midnight belongs to the day before.
        else m >= t.n && dayOk(t.days, now) || m < t.m && dayOk(t.days, now.minusDays(1))
    }

    /** Charging, and the level in %. */
    private fun battery(app: App): Pair<Boolean, Int> {
        val i = app.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED)) ?: return false to -1
        val level = i.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
        val scale = i.getIntExtra(BatteryManager.EXTRA_SCALE, 100).coerceAtLeast(1)
        return (i.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0) to level * 100 / scale
    }

    private val WIRED = setOf(AudioDeviceInfo.TYPE_WIRED_HEADSET, AudioDeviceInfo.TYPE_WIRED_HEADPHONES, AudioDeviceInfo.TYPE_USB_HEADSET)

    private fun headset(app: App) = app.getSystemService(AudioManager::class.java)
        .getDevices(AudioManager.GET_DEVICES_OUTPUTS).any { it.type in WIRED }

    // ---- signals

    private var started = false
    private var lastBattery = -2
    private var lastPlugged: Boolean? = null
    private var phoneWatched = false

    /** Listens to what the conditions need; called at start and after every change of the routines. */
    fun init(app: App) {
        if (!started) {
            started = true
            val f = IntentFilter().apply {
                addAction(Intent.ACTION_POWER_CONNECTED)
                addAction(Intent.ACTION_POWER_DISCONNECTED)
                addAction(Intent.ACTION_BATTERY_CHANGED)
            }
            app.registerReceiver(object : BroadcastReceiver() {
                override fun onReceive(c: Context, i: Intent) {
                    if (i.action == Intent.ACTION_BATTERY_CHANGED) {
                        // Comes often; only a new level or a plug put in or pulled counts. Some phones send
                        // the power broadcasts late, or not at all after a test unplug.
                        val l = i.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
                        val plugged = i.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0
                        if (l == lastBattery && plugged == lastPlugged) return
                        val plug = plugged != lastPlugged
                        lastBattery = l
                        lastPlugged = plugged
                        if (!plug && all(app).none { r -> r.on && r.triggers.any { it.type == T_BATTERY } }) return
                    }
                    signal(app, tx(R.string.why_power))
                }
            }, f)
            app.getSystemService(AudioManager::class.java).registerAudioDeviceCallback(object : AudioDeviceCallback() {
                override fun onAudioDevicesAdded(d: Array<out AudioDeviceInfo>) {
                    if (d.any { it.type in WIRED }) signal(app, tx(R.string.why_headset))
                }

                override fun onAudioDevicesRemoved(d: Array<out AudioDeviceInfo>) {
                    if (d.any { it.type in WIRED }) signal(app, tx(R.string.why_headset))
                }
            }, app.main)
        }
        watchPhone(app)
        schedule(app)
        signal(app, tx(R.string.why_start))
    }

    private fun changed(app: App) {
        init(app)
        SoulAccessibility.instance?.relisten()
    }

    @Suppress("DEPRECATION")
    private fun watchPhone(app: App) {
        if (phoneWatched || !hasPermission(app, Manifest.permission.READ_PHONE_STATE)) return
        if (all(app).none { r -> r.triggers.any { it.type == T_CALL } }) return
        val tm = app.getSystemService(TelephonyManager::class.java) ?: return
        runCatching {
            if (Build.VERSION.SDK_INT >= 31) {
                tm.registerTelephonyCallback(app.mainExecutor, object : TelephonyCallback(), TelephonyCallback.CallStateListener {
                    override fun onCallStateChanged(state: Int) {
                        callState = state
                        signal(app, tx(R.string.why_call))
                    }
                })
            } else tm.listen(object : PhoneStateListener() {
                @Deprecated("Deprecated in Java")
                override fun onCallStateChanged(state: Int, phoneNumber: String?) {
                    callState = state
                    signal(app, tx(R.string.why_call))
                }
            }, PhoneStateListener.LISTEN_CALL_STATE)
            phoneWatched = true
        }.onFailure { DebugLog.log("routine", "phone ${it.javaClass.simpleName}") }
    }

    /** Is any routine waiting for an app to come to the front? Then the accessibility service reports windows. */
    fun wantsWindows(app: App) = all(app).any { r -> r.on && r.triggers.any { it.type == T_APP } }

    fun window(app: App, pkg: String) {
        if (pkg == front) return
        front = pkg
        DebugLog.log("routine", "front $pkg")
        if (wantsWindows(app)) signal(app, tx(R.string.why_app))
    }

    fun bluetooth(app: App, addr: String, connected: Boolean) {
        val s = app.prefs.routinesBt.toMutableSet()
        if (connected) s += addr.uppercase() else s -= addr.uppercase()
        app.prefs.routinesBt = s
        signal(app, tx(R.string.why_bt))
    }

    fun signal(app: App, why: String) = app.main.post { runCatching { check(app, why) }.onFailure { DebugLog.log("routine", "check", it) } }

    /** Starts the routines whose conditions have all come true, and ends those whose conditions no longer hold. */
    private fun check(app: App, why: String) {
        val now = active(app).toMutableSet()
        for (r in all(app)) {
            if (!r.on) continue
            // A routine whose conditions were taken away while it ran ends too.
            val ok = !r.moment && r.triggers.isNotEmpty() && r.triggers.all { holds(app, it) }
            val was = r.id in now
            DebugLog.log("routine", "check ${r.id} ok=$ok was=$was ($why)")
            if (ok && !was) {
                now += r.id
                setActive(app, now)
                app.history.log(tx(R.string.log_routine_start, r.name, why))
                run(app, r, record = r.restore, vars = mapOf("why" to why))
            } else if (!ok && was) {
                now -= r.id
                setActive(app, now)
                end(app, r, why)
            }
        }
    }

    private fun stop(app: App, id: Long, why: String) {
        setActive(app, active(app) - id)
        end(app, Routine(id, all(app).firstOrNull { it.id == id }?.name ?: "", restore = true), why)
    }

    private fun end(app: App, r: Routine, why: String) {
        app.main.removeCallbacksAndMessages(token(r.id))
        app.getSystemService(AlarmManager::class.java).cancel(resumeIntent(app, r.id, 0, false, emptyMap()))
        app.history.log(tx(R.string.log_routine_end, r.name, why))
        undo(app, r.id)
        // The notifications kept while the routine ran go with it.
        val nm = app.getSystemService(NotificationManager::class.java)
        runCatching { nm.activeNotifications.filter { it.tag == tag(r.id) && it.isOngoing }.forEach { nm.cancel(it.tag, it.id) } }
    }

    /** By hand, by a gesture or by the Run button: the steps run whatever the conditions say. */
    fun runNow(app: App, id: Long) {
        val r = get(app, id) ?: run {
            Actions.toast(app, tx(R.string.routine_gone))
            return
        }
        app.history.log(tx(R.string.log_routine_run, r.name))
        run(app, r, record = false, vars = mapOf("why" to tx(R.string.why_hand)))
    }

    /** Is any routine waiting for a notification? */
    fun wantsNotifications(app: App) = all(app).any { r -> r.on && r.triggers.any { it.type == T_NOTIF } }

    private val seen = HashMap<String, Long>()

    /** From the notification listener, on the main thread: the routines this notification starts run. */
    fun notification(app: App, key: String, pkg: String, title: String, text: String) {
        val list = all(app).filter { r -> r.on && r.triggers.any { it.type == T_NOTIF } }
        if (list.isEmpty()) return
        val words = fold("$title $text")
        val now = System.currentTimeMillis()
        for (r in list) {
            val t = r.triggers.firstOrNull {
                it.type == T_NOTIF && (it.a.isEmpty() || it.a == pkg) && (it.c.isBlank() || words.contains(fold(it.c.trim())))
            } ?: continue
            // An app that posts the same words again under the same key (an update, a progress) counts once.
            val k = "${r.id}|$key|${words.hashCode()}"
            if (now - (seen[k] ?: 0) < 10 * 60_000L) continue
            if (seen.size > 500) seen.clear()
            seen[k] = now
            if (!r.triggers.filter { it !== t && !it.moment }.all { holds(app, it) }) continue
            val label = app.apps.labelOf(pkg)
            DebugLog.log("routine", "notif ${r.id} $pkg")
            app.history.log(tx(R.string.log_routine_start, r.name, tx(R.string.why_notif_x, label)))
            run(app, r, record = false, vars = mapOf("why" to tx(R.string.why_notif_x, label), "app" to label, "title" to title, "text" to text))
        }
    }

    // ---- the clock

    private fun pending(app: App) = PendingIntent.getBroadcast(
        app, 7, Intent(app, AutoReceiver::class.java).setAction(A_ALARM),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    fun isAlarm(i: Intent) = i.action == A_ALARM

    /** The next minute a time or a period starts or ends. */
    private fun schedule(app: App) {
        val am = app.getSystemService(AlarmManager::class.java)
        val mins = all(app).filter { it.on }.flatMap { r ->
            r.triggers.flatMap { t ->
                when (t.type) {
                    T_TIME -> listOf(t.n)
                    T_PERIOD -> listOf(t.n, t.m)
                    else -> emptyList()
                }
            }
        }.distinct()
        if (mins.isEmpty()) return am.cancel(pending(app))
        val now = LocalDateTime.now()
        val next = mins.map { m ->
            var t = now.toLocalDate().atTime(m / 60, m % 60)
            if (!t.isAfter(now)) t = t.plusDays(1)
            t
        }.min()
        val at = next.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli() + 500
        if (canExact(app)) am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pending(app))
        else am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pending(app))
    }

    /** From the alarm: the routines set for this minute run, the periods start or end. */
    fun alarm(app: App) {
        val now = LocalDateTime.now()
        val m = now.hour * 60 + now.minute
        val stamp = now.toLocalDate().toString() + "/" + m
        for (r in all(app)) {
            if (!r.on) continue
            val t = r.triggers.firstOrNull { it.type == T_TIME && it.n == m && dayOk(it.days, now) } ?: continue
            val key = "${r.id}@$stamp"
            if (app.prefs.routinesFired == key) continue
            app.prefs.routinesFired = key
            // The other conditions must hold at this moment.
            if (r.triggers.filter { it !== t && !it.moment }.all { holds(app, it) }) {
                app.history.log(tx(R.string.log_routine_start, r.name, tx(R.string.why_time)))
                app.main.post { run(app, r, record = false, vars = mapOf("why" to tx(R.string.why_time))) }
            }
        }
        signal(app, tx(R.string.why_time))
        schedule(app)
    }

    // ---- the steps

    // The handler forgets its posts by the identity of the token, so each routine keeps one.
    private val tokens = HashMap<Long, Any>()

    private fun token(id: Long) = synchronized(tokens) { tokens.getOrPut(id) { Any() } }

    /**
     * Runs the steps one after the other; a wait holds the rest back. [record]: keep what is changed, to undo it later.
     * [vars]: what the notification steps may fill in, besides the clock and the battery.
     */
    private fun run(app: App, r: Routine, record: Boolean, vars: Map<String, String>, from: Int = 0) {
        val tok = token(r.id)
        app.main.removeCallbacksAndMessages(tok)
        if (from == 0) app.getSystemService(AlarmManager::class.java).cancel(resumeIntent(app, r.id, 0, record, vars))
        val start = SystemClock.uptimeMillis()
        var at = start
        for ((i, s) in r.steps.withIndex()) {
            if (i < from) continue
            if (s.startsWith("wait:")) {
                at += (s.removePrefix("wait:").toLongOrNull() ?: 0) * 1000
                // The handler's clock stops while the phone sleeps: a long wait goes to an alarm, which wakes it.
                if (at - start >= 60_000) {
                    val due = SystemClock.elapsedRealtime() + (at - start)
                    val am = app.getSystemService(AlarmManager::class.java)
                    val p = resumeIntent(app, r.id, i + 1, record, vars)
                    if (canExact(app)) am.setExactAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, due, p)
                    else am.setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, due, p)
                    return
                }
                continue
            }
            app.main.postAtTime({ runCatching { step(app, r, s, record, vars) }.onFailure { DebugLog.log("routine", "step", it) } }, tok, at)
            // A little room between steps, so an app that opens is not covered by the next one at once.
            at += 300
        }
    }

    // One alarm per routine: the data makes it its own, the extras say where to go on.
    private fun resumeIntent(app: App, id: Long, from: Int, record: Boolean, vars: Map<String, String>) = PendingIntent.getBroadcast(
        app, 8,
        Intent(app, AutoReceiver::class.java).setAction(A_RESUME).setData("routine:$id".toUri())
            .putExtra("id", id).putExtra("from", from).putExtra("record", record).putExtra("vars", HashMap(vars)),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    /** From the alarm of a long wait: the steps after it run. */
    @Suppress("UNCHECKED_CAST", "DEPRECATION")
    fun resume(app: App, i: Intent) {
        val r = get(app, i.getLongExtra("id", 0)) ?: return
        val vars = (i.getSerializableExtra("vars") as? HashMap<String, String>) ?: emptyMap()
        app.main.post { run(app, r, i.getBooleanExtra("record", false), vars, i.getIntExtra("from", 0)) }
    }

    private fun step(app: App, r: Routine, s: String, record: Boolean, vars: Map<String, String>) {
        val ctx: Context = SoulAccessibility.instance ?: app
        val am = app.getSystemService(AudioManager::class.java)
        val nm = app.getSystemService(NotificationManager::class.java)
        DebugLog.log("routine", "step ${s.substringBefore(':')}")
        when {
            s.startsWith("dnd:") -> {
                if (!nm.isNotificationPolicyAccessGranted) return log(app, r, R.string.routine_needs_dnd)
                if (record) keep(app, r.id, "dnd", nm.currentInterruptionFilter.toString())
                nm.setInterruptionFilter(
                    when (s.removePrefix("dnd:")) {
                        "priority" -> NotificationManager.INTERRUPTION_FILTER_PRIORITY
                        "alarms" -> NotificationManager.INTERRUPTION_FILTER_ALARMS
                        "total" -> NotificationManager.INTERRUPTION_FILTER_NONE
                        else -> NotificationManager.INTERRUPTION_FILTER_ALL
                    },
                )
            }
            s.startsWith("ringer:") -> {
                if (record) keep(app, r.id, "ringer", am.ringerMode.toString())
                val mode = when (s.removePrefix("ringer:")) {
                    "silent" -> AudioManager.RINGER_MODE_SILENT
                    "vibrate" -> AudioManager.RINGER_MODE_VIBRATE
                    else -> AudioManager.RINGER_MODE_NORMAL
                }
                runCatching { am.ringerMode = mode }.onFailure { log(app, r, R.string.routine_needs_dnd) }
            }
            s.startsWith("volume:") -> {
                val (which, pct) = s.removePrefix("volume:").split(':').let { it[0] to (it.getOrNull(1)?.toIntOrNull() ?: 50) }
                val stream = if (which == "ring") AudioManager.STREAM_RING else AudioManager.STREAM_MUSIC
                if (record) keep(app, r.id, "volume:$stream", am.getStreamVolume(stream).toString())
                runCatching { am.setStreamVolume(stream, (am.getStreamMaxVolume(stream) * pct + 50) / 100, 0) }
                    .onFailure { log(app, r, R.string.routine_needs_dnd) }
            }
            s.startsWith("rotate:") -> {
                if (!Settings.System.canWrite(app)) return log(app, r, R.string.routine_needs_write)
                if (record) keep(app, r.id, "rotate", Settings.System.getInt(app.contentResolver, Settings.System.ACCELEROMETER_ROTATION, 0).toString())
                Settings.System.putInt(app.contentResolver, Settings.System.ACCELEROMETER_ROTATION, if (s == "rotate:1") 1 else 0)
            }
            s.startsWith("notify:") -> show(app, r, Note.of(s), vars)
            s.startsWith(ACT_ROUTINE) -> {} // no routine starts another
            s == Bluetooth.ACT_PLAY || s == Bluetooth.ACT_PAUSE -> Bluetooth.run(ctx, s)
            else -> Actions.run(ctx, s)
        }
    }

    private fun log(app: App, r: Routine, msg: Int) = app.history.log(r.name + ": " + tx(msg))

    private fun tag(id: Long) = "routine$id"

    /** Puts the values in: {routine}, {why}, {time}, {date}, {battery}, and what a notification brought. */
    fun fill(app: App, r: Routine, s: String, vars: Map<String, String>): String {
        val now = LocalDateTime.now()
        return Regex("\\{(\\w+)\\}").replace(s) { m ->
            when (val k = m.groupValues[1]) {
                "routine" -> r.name
                "time" -> hhmm(now.hour * 60 + now.minute)
                "date" -> now.toLocalDate().format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM))
                "battery" -> "${battery(app).second} %"
                "app", "title", "text", "why" -> vars[k] ?: ""
                else -> m.value
            }
        }
    }

    /** **bold**, _italic_, and the lines kept. */
    fun styled(s: String): CharSequence {
        // A marker left empty by a missing value is dropped rather than shown.
        val h = TextUtils.htmlEncode(s.replace("****", "").replace(Regex("(?<!\\w)__(?!\\w)"), ""))
            .replace(Regex("\\*\\*(.+?)\\*\\*"), "<b>$1</b>")
            .replace(Regex("(?<!\\w)_(.+?)_(?!\\w)"), "<i>$1</i>")
            .replace("\n", "<br>")
        return Html.fromHtml(h, Html.FROM_HTML_MODE_LEGACY)
    }

    private fun plain(s: String) = styled(s).toString()

    fun show(app: App, r: Routine, n: Note, vars: Map<String, String>) {
        val title = fill(app, r, n.title, vars).trim()
        val text = fill(app, r, n.text, vars).trim()
        if (n.style == N_TOAST) {
            Actions.toast(app, plain(text.ifEmpty { title }))
            return
        }
        val nm = app.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CH_LOUD, tx(R.string.ch_routine_loud), NotificationManager.IMPORTANCE_HIGH))
        nm.createNotificationChannel(NotificationChannel(CH_QUIET, tx(R.string.ch_routine_quiet), NotificationManager.IMPORTANCE_LOW))
        // Kept while the routine runs; one that runs at a moment keeps it until it is swiped away.
        val sticky = n.style == N_STICKY
        val body = styled(text)
        val b = Notification.Builder(app, if (n.style == N_SOUND) CH_LOUD else CH_QUIET)
            .setSmallIcon(R.drawable.ic_bell)
            .setContentTitle(styled(title.ifEmpty { r.name }))
            .setContentText(body)
            .setStyle(Notification.BigTextStyle().bigText(body))
            .setShowWhen(true)
            .setAutoCancel(!sticky)
            .setOngoing(sticky && !r.moment)
        // Each notification that starts it gets its own; the same step run again by hand replaces its last one.
        nm.notify(tag(r.id), (n.style + n.title + n.text + vars["title"] + vars["text"]).hashCode(), b.build())
    }

    /** The value before the routine changed it; only the first one counts. */
    private fun keep(app: App, id: Long, key: String, value: String) {
        val o = runCatching { JSONObject(app.prefs.sp.getString("routineUndo$id", "{}")!!) }.getOrDefault(JSONObject())
        if (!o.has(key)) o.put(key, value)
        app.prefs.sp.edit().putString("routineUndo$id", o.toString()).apply()
    }

    private fun undo(app: App, id: Long) {
        val raw = app.prefs.sp.getString("routineUndo$id", null) ?: return
        app.prefs.sp.edit().remove("routineUndo$id").apply()
        val o = runCatching { JSONObject(raw) }.getOrNull() ?: return
        val am = app.getSystemService(AudioManager::class.java)
        val nm = app.getSystemService(NotificationManager::class.java)
        for (k in o.keys()) runCatching {
            val v = o.getString(k).toInt()
            when {
                k == "dnd" -> if (nm.isNotificationPolicyAccessGranted) nm.setInterruptionFilter(v)
                k == "ringer" -> am.ringerMode = v
                k.startsWith("volume:") -> am.setStreamVolume(k.removePrefix("volume:").toInt(), v, 0)
                k == "rotate" -> if (Settings.System.canWrite(app)) Settings.System.putInt(app.contentResolver, Settings.System.ACCELEROMETER_ROTATION, v)
            }
        }.onFailure { DebugLog.log("routine", "undo $k", it) }
    }

    // ---- words

    /** What a routine-only step is called; the gesture actions are named by [Actions.label]. */
    fun extraNames(): LinkedHashMap<String, String> = linkedMapOf(
        "wait" to tx(R.string.st_wait),
        "dnd:priority" to tx(R.string.st_dnd_priority),
        "dnd:alarms" to tx(R.string.st_dnd_alarms),
        "dnd:total" to tx(R.string.st_dnd_total),
        "dnd:off" to tx(R.string.st_dnd_off),
        "ringer:normal" to tx(R.string.st_ringer_normal),
        "ringer:vibrate" to tx(R.string.st_ringer_vibrate),
        "ringer:silent" to tx(R.string.st_ringer_silent),
        "volume:media" to tx(R.string.st_volume_media),
        "volume:ring" to tx(R.string.st_volume_ring),
        Bluetooth.ACT_PLAY to tx(R.string.bt_play),
        Bluetooth.ACT_PAUSE to tx(R.string.bt_pause),
        "rotate:1" to tx(R.string.st_rotate_on),
        "rotate:0" to tx(R.string.st_rotate_off),
        "notify" to tx(R.string.st_notify),
    )

    /** "1 h 5 min", "30 s": only the parts that are not zero. */
    fun duration(secs: Int): String = listOf(secs / 3600 to R.string.unit_h, secs / 60 % 60 to R.string.unit_min, secs % 60 to R.string.unit_s)
        .filter { it.first > 0 }.joinToString(" ") { tx(it.second, it.first) }.ifEmpty { tx(R.string.unit_s, 0) }

    fun stepLabel(ctx: Context, s: String): String = when {
        s.startsWith("wait:") -> tx(R.string.st_wait_x, duration(s.removePrefix("wait:").toIntOrNull() ?: 0))
        s.startsWith("volume:media:") -> tx(R.string.st_volume_media_x, s.substringAfterLast(':'))
        s.startsWith("volume:ring:") -> tx(R.string.st_volume_ring_x, s.substringAfterLast(':'))
        s.startsWith("notify:") -> Note.of(s).let { n ->
            tx(R.string.st_notify_x, noteStyle(n.style), plain(n.text.ifBlank { n.title }).replace('\n', ' ').take(60))
        }
        else -> extraNames()[s] ?: Actions.label(ctx, s)
    }

    fun noteStyle(s: String) = tx(
        when (s) {
            N_SILENT -> R.string.n_silent
            N_STICKY -> R.string.n_sticky
            N_TOAST -> R.string.n_toast
            else -> R.string.n_sound
        },
    )

    fun dayLetters() = tx(R.string.day_letters).split(',')

    fun days(d: Int): String = when (d) {
        ALL_DAYS -> tx(R.string.every_day)
        31 -> tx(R.string.weekdays)
        96 -> tx(R.string.weekend)
        else -> (0..6).filter { d and (1 shl it) != 0 }.joinToString(" ") { dayLetters()[it] }
    }

    fun hhmm(m: Int) = "%02d:%02d".format(m / 60, m % 60)

    fun triggerLabel(t: Trigger): String = when (t.type) {
        T_MANUAL -> tx(R.string.tr_manual)
        T_TIME -> tx(R.string.tr_time_x, hhmm(t.n), days(t.days))
        T_PERIOD -> tx(R.string.tr_period_x, hhmm(t.n), hhmm(t.m), days(t.days))
        T_BT -> tx(if (t.n == 1) R.string.tr_bt_on_x else R.string.tr_bt_off_x, t.b.ifEmpty { t.a })
        T_WIFI -> {
            val name = t.a.ifEmpty { if (t.b.isNotEmpty()) tx(R.string.tr_wifi_this) else tx(R.string.tr_wifi_any) }
            tx(if (t.n == 1) R.string.tr_wifi_on_x else R.string.tr_wifi_off_x, name)
        }
        T_CHARGING -> tx(if (t.n == 1) R.string.tr_charging else R.string.tr_not_charging)
        T_BATTERY -> tx(R.string.tr_battery_x, t.n)
        T_HEADSET -> tx(if (t.n == 1) R.string.tr_headset_in else R.string.tr_headset_out)
        T_APP -> tx(R.string.tr_app_x, t.b.ifEmpty { t.a })
        T_CALL -> tx(if (t.n == 0) R.string.tr_ringing else R.string.tr_in_call)
        T_NOTIF -> tx(R.string.tr_notif_x, t.b.ifEmpty { tx(R.string.every_app) }) + (if (t.c.isBlank()) "" else " · “${t.c.trim()}”")
        else -> t.type
    }

    fun summary(ctx: Context, r: Routine): String {
        val ifs = if (r.triggers.isEmpty()) tx(R.string.tr_manual) else r.triggers.joinToString(" + ") { triggerLabel(it) }
        val then = r.steps.filter { !it.startsWith("wait:") }.joinToString(", ") { stepLabel(ctx, it) }.ifEmpty { "—" }
        return "$ifs → $then"
    }

    /** The action that runs a routine from a gesture. */
    fun actionNames(app: App): Map<String, String> = all(app).associate { ACT_ROUTINE + it.id to tx(R.string.act_routine_x, it.name) }

    fun label(app: App, action: String): String? = action.removePrefix(ACT_ROUTINE).toLongOrNull()
        ?.let { get(app, it) }?.let { tx(R.string.act_routine_x, it.name) }
}
