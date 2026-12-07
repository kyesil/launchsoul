package dev.yesil.launchsoul.data

import dev.yesil.launchsoul.R
import dev.yesil.launchsoul.tx

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import kotlin.properties.ReadWriteProperty
import kotlin.reflect.KProperty

class Prefs(ctx: Context) {
    val sp: SharedPreferences = ctx.getSharedPreferences("prefs", Context.MODE_PRIVATE)

    init {
        // Before 0.6.0 the edge had one handle: a length in dp and a position in % of the whole screen.
        if (!sp.contains("edgeTopFrom") && (sp.contains("edgeHeight") || sp.contains("edgePosition") || sp.contains("edgeUp") || sp.contains("edgeDown"))) {
            val dm = ctx.resources.displayMetrics
            val screen = dm.heightPixels / dm.density
            val h = sp.getInt("edgeHeight", 160).toFloat()
            val y = (screen - h) * sp.getInt("edgePosition", 35) / 100f
            val top = sp.getInt("tTop", 44)
            val span = (screen - top - sp.getInt("tBottom", 32)).coerceAtLeast(100f)
            var from = if (h >= 900) 0 else ((y - top) / span * 100).toInt().coerceIn(0, 80)
            var to = if (h >= 900) 100 else ((y + h - top) / span * 100).toInt().coerceIn(from + 5, 100)
            if (to > 90) to = 90
            if (from > to - 5) from = to - 5
            sp.edit {
                putInt("edgeTopFrom", from)
                putInt("edgeTopTo", to)
                putString("edgeTopUp", sp.getString("edgeUp", ACT_SEARCH))
                putString("edgeTopDown", sp.getString("edgeDown", ACT_LOCK))
                // The old handle had no lower part: it stays off until turned on.
                putBoolean("edgeBotOn", false)
                putInt("edgeBotFrom", to)
                putInt("edgeBotTo", 100)
                remove("edgeHeight")
                remove("edgePosition")
                remove("edgeUp")
                remove("edgeDown")
            }
        }
        // Before 0.6.1 both sides shared the actions of a part and each side had its own switch; a side that was off gets "nothing".
        if (!sp.contains("edgeSides")) sp.edit {
            for (part in listOf("Top", "Bot")) for (dir in listOf("Up", "Down")) {
                val old = sp.getString("edge$part$dir", null) ?: edgeDefault(part, dir)
                val toast = sp.getBoolean("edge$part${dir}Toast", false)
                for (side in listOf("Left", "Right")) {
                    putString("edge$part$side$dir", if (sp.getBoolean("edge$side", true)) old else ACT_NONE)
                    if (toast) putBoolean("edge$part$side${dir}Toast", true)
                }
                remove("edge$part$dir")
                remove("edge$part${dir}Toast")
            }
            remove("edgeLeft")
            remove("edgeRight")
            putBoolean("edgeSides", true)
        }
    }

    /** The action of an edge gesture: [slot] is "edge" + Top/Bot + Left/Right + Up/Down. */
    fun edgeAct(slot: String): String = sp.getString(slot, null)
        ?: edgeDefault(slot.substring(4, 7), slot.takeLast(if (slot.endsWith("Up")) 2 else 4))

    fun setEdgeAct(slot: String, act: String) = sp.edit { putString(slot, act) }

    private fun edgeDefault(part: String, dir: String) =
        if (part == "Top") (if (dir == "Up") ACT_TORCH else ACT_SILENT) else if (dir == "Up") ACT_SEARCH else ACT_LOCK

    // Search icons
    /** Superellipse exponent ×10: 20 circle, 35 rounder, 50 iOS-like, 80 nearly square. */
    var iconCurve by int(50)

    // Gestures on the home screen: values are ACT_* names
    var gestureDownLeft by str(ACT_NOTIFICATIONS)
    var gestureDownRight by str(ACT_QUICK)
    var gestureUp by str(ACT_SEARCH)
    var gestureDoubleTap by str(ACT_LOCK)

    /** "auto" (reflection, then accessibility) or "a11y". */
    var panelPath by str("auto")

    // Edge handles
    var edgeEnabled by bool(false)
    var edgeWidth by int(14)
    var edgeVisible by bool(true)
    /** A swipe up or down counts only when it then curves into the screen. */
    var edgeArc by bool(false)

    // The edge has two parts, upper and lower, on both sides; each of the four handles has its own actions, see edgeAct.
    // A handle whose two actions are both "nothing" is not there, so the system's back gesture works at that place.
    // Of the parts, from and to are % of the height between the status bar and the bottom gesture area.
    var edgeTopOn by bool(true)
    var edgeTopFrom by int(7)
    var edgeTopTo by int(40)
    var edgeBotOn by bool(true)
    var edgeBotFrom by int(44)
    var edgeBotTo by int(100)
    /** The lower part works in landscape too, for example while watching a video lying down. */
    var edgeBotLandscape by bool(true)

    /** Paired Bluetooth devices and what happens when they connect or disconnect, as JSON. */
    var btRules by str("[]")

    /** The routines as JSON, those running now, the Bluetooth devices connected, the time a routine last ran at. */
    var routines by str("[]")
    var routinesActive by set()
    var routinesBt by set()
    var routinesFired by str("")

    // Swipe strips on the phone's own home screen, dp
    var zoneOn by bool(false)
    var zoneSide by int(40)
    var zoneBottom by int(28)
    var zoneVisible by bool(false)
    var clipHide by bool(false)

    // Timing and position, adjustable under the home gestures
    var tSwipe by int(40)
    var tPage by int(24)
    var tHold by int(400)
    var tDouble by int(250)
    var tComing by int(1200)
    var tRescue by int(800)
    var tRecentsGap by int(400)
    var tSettle by int(80)
    var tEditPoll by int(500)
    var tTop by int(44)
    var tBottom by int(32)
    var tEdgeSwipe by int(48)

    /** Seconds without strips after a long press. */
    var zonePause by int(6)

    // Search
    var searchContacts by bool(false)
    var searchSettings by bool(true)
    var searchWeb by bool(true)
    var searchCall by str("phone")
    var searchMessage by str("whatsapp")
    var searchRecentOn by bool(true)
    var searchShowFrequent by bool(true)
    var searchShowPeople by bool(true)
    var searchPeopleCallLog by bool(false)

    /** The rows shown before typing, top to bottom: frequent, recent, searches, people. */
    var searchOrder by str("frequent,recent,searches,people")
    var searchNFrequent by int(15)
    /** The app rows count the phone's own use too, not only what was opened from the search. */
    var searchUsage by bool(false)
    var searchNRecent by int(15)
    var searchNPeople by int(8)
    var searchShowRecentApps by bool(true)

    /** Newest first, one per line. */
    var searchRecent by str("")

    // Notification history
    var historyOn by bool(false)
    var historyDays by int(365)
    var historyExcluded by set()
    var rulesOn by bool(false)

    // Night rule
    var dndOn by bool(false)
    var dndStart by int(23 * 60)
    var dndEnd by int(8 * 60)
    var dndCharging by bool(true)
    var dndHomes by set()
    var dndNames by set()

    /** "fingerprint<TAB>name" for saved networks whose name was known when they were saved. */
    var dndLabels by set()
    var dndRuleId by str("")
    var dndLostAt by long(0)

    var hidden by set()
    var debugLog by bool(false)

    /** The accessibility service was on last time: then it is turned on again after the process was ended. */
    var a11yWanted by bool(false)
    var keepAlive by bool(false)
    var timerEnd by long(0)
    var lastHeartbeat by long(0)

    private fun int(d: Int) = object : ReadWriteProperty<Any?, Int> {
        override fun getValue(thisRef: Any?, property: KProperty<*>) = sp.getInt(property.name, d)
        override fun setValue(thisRef: Any?, property: KProperty<*>, value: Int) = sp.edit { putInt(property.name, value) }
    }

    private fun long(d: Long) = object : ReadWriteProperty<Any?, Long> {
        override fun getValue(thisRef: Any?, property: KProperty<*>) = sp.getLong(property.name, d)
        override fun setValue(thisRef: Any?, property: KProperty<*>, value: Long) = sp.edit { putLong(property.name, value) }
    }

    private fun bool(d: Boolean) = object : ReadWriteProperty<Any?, Boolean> {
        override fun getValue(thisRef: Any?, property: KProperty<*>) = sp.getBoolean(property.name, d)
        override fun setValue(thisRef: Any?, property: KProperty<*>, value: Boolean) =
            sp.edit { putBoolean(property.name, value) }
    }

    private fun str(d: String) = object : ReadWriteProperty<Any?, String> {
        override fun getValue(thisRef: Any?, property: KProperty<*>) = sp.getString(property.name, d) ?: d
        override fun setValue(thisRef: Any?, property: KProperty<*>, value: String) =
            sp.edit { putString(property.name, value) }
    }

    private fun set() = object : ReadWriteProperty<Any?, Set<String>> {
        override fun getValue(thisRef: Any?, property: KProperty<*>): Set<String> =
            sp.getStringSet(property.name, emptySet())!!.toSet()

        override fun setValue(thisRef: Any?, property: KProperty<*>, value: Set<String>) =
            sp.edit { putStringSet(property.name, value) }
    }

    companion object {
        const val ACT_NONE = "none"
        const val ACT_NOTIFICATIONS = "notifications"
        const val ACT_QUICK = "quick"
        const val ACT_SEARCH = "search"
        const val ACT_PHONE_SEARCH = "phone_search"
        const val ACT_GOOGLE = "google"
        const val ACT_DIALER = "dialer"
        const val ACT_LOCK = "lock"
        const val ACT_RECENTS = "recents"
        const val ACT_APP = "app:"
        const val ACT_TORCH = "torch"
        const val ACT_CAMERA = "camera"
        const val ACT_SILENT = "silent"
        const val ACT_SCREENSHOT = "screenshot"
        const val ACT_CLIPSHOT = "clipshot"
        const val ACT_RECORD = "record"
        const val ACT_RECORD_LATER = "record3"
        const val ACT_AUDIO = "audio"
        const val ACT_AUDIO_LATER = "audio3"

        /** Followed by kind ("view", "call" or "wa"), ":", the contact's lookup key, "|" and its name for the settings. */
        const val ACT_PERSON = "person:"

        /** Followed by an activity as "package/class", typed by the user. */
        const val ACT_ACTIVITY = "activity:"

        val actionNames get() = linkedMapOf(
            ACT_NONE to tx(R.string.act_none),
            ACT_NOTIFICATIONS to tx(R.string.act_notifications),
            ACT_QUICK to tx(R.string.act_quick),
            ACT_SEARCH to tx(R.string.act_search),
            ACT_PHONE_SEARCH to tx(R.string.act_phone_search),
            ACT_GOOGLE to tx(R.string.act_google),
            ACT_DIALER to tx(R.string.act_dialer),
            ACT_LOCK to tx(R.string.act_lock),
            ACT_RECENTS to tx(R.string.act_recents),
            ACT_TORCH to tx(R.string.act_torch),
            ACT_CAMERA to tx(R.string.act_camera),
            ACT_SILENT to tx(R.string.act_silent),
            ACT_SCREENSHOT to tx(R.string.act_screenshot),
            ACT_CLIPSHOT to tx(R.string.act_clipshot),
            ACT_RECORD to tx(R.string.act_record),
            ACT_RECORD_LATER to tx(R.string.act_record_later),
            ACT_AUDIO to tx(R.string.act_audio),
            ACT_AUDIO_LATER to tx(R.string.act_audio_later),
        )
    }
}
