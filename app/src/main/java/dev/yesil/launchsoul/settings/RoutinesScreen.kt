package dev.yesil.launchsoul.settings

import android.Manifest
import android.app.NotificationManager
import android.app.TimePickerDialog
import android.content.Context
import android.content.Intent
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.material3.FilterChip
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ArrowUpward
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.sp
import androidx.core.net.toUri
import dev.yesil.launchsoul.R
import dev.yesil.launchsoul.app
import dev.yesil.launchsoul.auto.ALL_DAYS
import dev.yesil.launchsoul.auto.Bluetooth
import dev.yesil.launchsoul.auto.HomeDnd
import dev.yesil.launchsoul.auto.Routine
import dev.yesil.launchsoul.auto.Routines
import dev.yesil.launchsoul.auto.T_APP
import dev.yesil.launchsoul.auto.T_BATTERY
import dev.yesil.launchsoul.auto.T_BT
import dev.yesil.launchsoul.auto.T_CALL
import dev.yesil.launchsoul.auto.T_CHARGING
import dev.yesil.launchsoul.auto.T_HEADSET
import dev.yesil.launchsoul.auto.T_MANUAL
import dev.yesil.launchsoul.auto.T_NOTIF
import dev.yesil.launchsoul.auto.N_SILENT
import dev.yesil.launchsoul.auto.N_SOUND
import dev.yesil.launchsoul.auto.N_STICKY
import dev.yesil.launchsoul.auto.N_TOAST
import dev.yesil.launchsoul.auto.Note as RNote
import dev.yesil.launchsoul.notif.Listener
import dev.yesil.launchsoul.auto.T_PERIOD
import dev.yesil.launchsoul.auto.T_TIME
import dev.yesil.launchsoul.auto.T_WIFI
import dev.yesil.launchsoul.auto.Trigger
import dev.yesil.launchsoul.auto.hasPermission
import dev.yesil.launchsoul.data.Prefs
import dev.yesil.launchsoul.tx
import kotlinx.coroutines.delay

/** The list of routines: each with its switch, the manual ones with a Run button. */
@Composable
fun RoutinesScreen(tick: Int, go: (String) -> Unit) {
    val ctx = LocalContext.current
    val app = ctx.app
    var list by remember(tick) { mutableStateOf(Routines.all(app)) }
    // A routine may start or end while the list is open.
    var beat by remember { mutableIntStateOf(0) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(1000)
            beat++
        }
    }
    Page(tx(R.string.routines)) {
        if (list.isEmpty()) Note(tx(R.string.routines_empty))
        for (r in list) key(r.id) {
            Card {
                val state = when {
                    !r.on -> tx(R.string.off)
                    beat >= 0 && Routines.isActive(app, r.id) -> tx(R.string.routine_running)
                    else -> ""
                }
                Line(r.name, listOf(Routines.summary(ctx, r), state).filter { it.isNotEmpty() }.joinToString("\n"), {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (r.manual) Small(tx(R.string.routine_run)) { Routines.runNow(app, r.id) }
                        Switch(r.on, { b ->
                            Routines.put(app, r.copy(on = b))
                            list = Routines.all(app)
                        })
                    }
                }) { go("routine:" + r.id) }
            }
        }
        Big(tx(R.string.routine_new)) {
            val id = System.currentTimeMillis()
            // A new routine starts off, so it does not run while its conditions are half written.
            Routines.put(app, Routine(id, tx(R.string.routine_n, list.size + 1), on = false))
            go("routine:$id")
        }
        Note(tx(R.string.routines_note))
    }
}

private val TRIGGERS = listOf(
    T_MANUAL to R.string.tr_manual, T_TIME to R.string.tr_time, T_PERIOD to R.string.tr_period, T_BT to R.string.tr_bt,
    T_WIFI to R.string.tr_wifi, T_CHARGING to R.string.tr_charging_word, T_BATTERY to R.string.tr_battery, T_HEADSET to R.string.tr_headset,
    T_APP to R.string.tr_app, T_CALL to R.string.tr_call, T_NOTIF to R.string.tr_notif,
)

private fun pickTime(ctx: Context, m: Int, set: (Int) -> Unit) =
    TimePickerDialog(ctx, { _, h, n -> set(h * 60 + n) }, m / 60, m % 60, true).show()

/** A step that asks for a number or a text before it is added. */
private class Ask(val step: String, val index: Int)

@Composable
fun RoutineEditor(id: Long, tick: Int, back: () -> Unit) {
    val ctx = LocalContext.current
    val app = ctx.app
    var r by remember { mutableStateOf(Routines[app, id]) }
    val cur = r ?: return Page(tx(R.string.routines)) { Note(tx(R.string.routine_gone)) }
    val save = { n: Routine ->
        Routines.put(app, n)
        r = n
    }
    var again by remember { mutableIntStateOf(0) }
    val perm = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { again++ }
    var appPick by remember { mutableStateOf(-1) } // which trigger chooses its app; the size of the list for a new one
    var btPick by remember { mutableStateOf(false) }
    var stepPick by remember { mutableStateOf(false) }
    var ask by remember { mutableStateOf<Ask?>(null) }
    val nm = ctx.getSystemService(NotificationManager::class.java)
    val needDnd = remember(tick, again, cur.steps) {
        cur.steps.any { it.startsWith("dnd:") || it == "ringer:silent" } && !nm.isNotificationPolicyAccessGranted
    }
    val needWrite = remember(tick, again, cur.steps) { cur.steps.any { it.startsWith("rotate:") } && !Settings.System.canWrite(ctx) }
    val needPhone = remember(tick, again, cur.triggers) {
        cur.triggers.any { it.type == T_CALL } && !hasPermission(ctx, Manifest.permission.READ_PHONE_STATE)
    }
    val needListener = remember(tick, again, cur.triggers) { cur.triggers.any { it.type == T_NOTIF } && !Listener.allowed(ctx) }
    val setT = { i: Int, t: Trigger -> save(cur.copy(triggers = cur.triggers.toMutableList().also { it[i] = t })) }

    Page(cur.name.ifBlank { tx(R.string.routine_new) }) {
        Card {
            var name by remember { mutableStateOf(cur.name) }
            OutlinedTextField(
                name, {
                    name = it
                    save(cur.copy(name = it))
                },
                Modifier.fillMaxWidth().padding(12.dp, 8.dp), singleLine = true, label = { Text(tx(R.string.routine_name)) },
            )
            Toggle(tx(R.string.on), "", { r?.on == true }, { save(cur.copy(on = it)) })
        }

        if (needDnd) Card { Line(tx(R.string.routine_needs_dnd), tx(R.string.tap_to_allow)) { ctx.startActivity(Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS)) } }
        if (needWrite) Card {
            Line(tx(R.string.routine_needs_write), tx(R.string.tap_to_allow)) {
                ctx.startActivity(Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS, ("package:" + ctx.packageName).toUri()))
            }
        }
        if (needListener) Card { Line(tx(R.string.routine_needs_listener), tx(R.string.tap_to_allow)) { ctx.startActivity(Intent(Listener.settingsAction)) } }
        if (needPhone) Card { Line(tx(R.string.routine_needs_phone), tx(R.string.tap_to_allow)) { perm.launch(Manifest.permission.READ_PHONE_STATE) } }

        // ---- if
        Card(tx(R.string.routine_if)) {
            if (cur.triggers.isEmpty()) Note("  " + tx(R.string.routine_if_none))
            cur.triggers.forEachIndexed { i, t ->
                key(i, t.type) {
                    TriggerRow(t, { setT(i, it) }, { appPick = i }) {
                        save(cur.copy(triggers = cur.triggers.filterIndexed { n, _ -> n != i }))
                    }
                }
            }
            var add by remember { mutableStateOf(false) }
            Box {
                Small(tx(R.string.routine_add_if)) { add = true }
                DropdownMenu(add, { add = false }) {
                    for ((type, name) in TRIGGERS) DropdownMenuItem({ Text(tx(name)) }, {
                        add = false
                        when (type) {
                            T_TIME -> save(cur.copy(triggers = cur.triggers + Trigger(T_TIME, n = 7 * 60)))
                            T_PERIOD -> save(cur.copy(triggers = cur.triggers + Trigger(T_PERIOD, n = 22 * 60, m = 7 * 60)))
                            T_BT -> if (!Bluetooth.allowed(ctx) && Build.VERSION.SDK_INT >= 31) perm.launch(Manifest.permission.BLUETOOTH_CONNECT) else btPick = true
                            T_WIFI -> {
                                val print = HomeDnd.fingerprint()
                                val name = if (print != null) HomeDnd.ssid(app) ?: "" else ""
                                save(cur.copy(triggers = cur.triggers + Trigger(T_WIFI, a = name, b = print ?: "", n = 1)))
                            }
                            T_BATTERY -> save(cur.copy(triggers = cur.triggers + Trigger(T_BATTERY, n = 20)))
                            T_APP -> appPick = cur.triggers.size
                            T_CALL -> {
                                if (!hasPermission(ctx, Manifest.permission.READ_PHONE_STATE)) perm.launch(Manifest.permission.READ_PHONE_STATE)
                                save(cur.copy(triggers = cur.triggers + Trigger(T_CALL)))
                            }
                            T_MANUAL -> save(cur.copy(triggers = cur.triggers + Trigger(T_MANUAL)))
                            T_NOTIF -> save(cur.copy(triggers = cur.triggers + Trigger(T_NOTIF)))
                            else -> save(cur.copy(triggers = cur.triggers + Trigger(type, n = 1)))
                        }
                    })
                }
                DropdownMenu(btPick, { btPick = false }) {
                    val paired = remember(again, btPick) { Bluetooth.paired(ctx) }
                    if (paired.isEmpty()) DropdownMenuItem({ Text(tx(R.string.bt_none)) }, { btPick = false })
                    for ((addr, name) in paired) DropdownMenuItem({ Text(name) }, {
                        btPick = false
                        save(cur.copy(triggers = cur.triggers + Trigger(T_BT, a = addr, b = name, n = 1)))
                    })
                }
            }
            if (cur.triggers.size > 1) Note("  " + tx(R.string.routine_and_note))
        }

        // ---- then
        Card(tx(R.string.routine_then)) {
            if (cur.steps.isEmpty()) Note("  " + tx(R.string.routine_then_none))
            cur.steps.forEachIndexed { i, s ->
                key(i, s) {
                    Row(
                        Modifier.fillMaxWidth().clickable(enabled = editable(s)) { ask = Ask(askKey(s), i) }.padding(14.dp, 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        ActIcon(s, 30.dp)
                        Spacer(Modifier.width(14.dp))
                        Text(Routines.stepLabel(ctx, s), Modifier.weight(1f), fontSize = 16.sp, color = Color.White)
                        if (i > 0) IconButton({
                            save(cur.copy(steps = cur.steps.toMutableList().also { l -> l.add(i - 1, l.removeAt(i)) }))
                        }) { Icon(Icons.Outlined.ArrowUpward, tx(R.string.move_up), Modifier.size(20.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant) }
                        IconButton({ save(cur.copy(steps = cur.steps.filterIndexed { n, _ -> n != i })) }) {
                            Icon(Icons.Outlined.Close, tx(R.string.delete), Modifier.size(20.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
            Small(tx(R.string.routine_add_then)) { stepPick = true }
        }

        if (!cur.moment) Card {
            Toggle(tx(R.string.routine_restore), tx(R.string.routine_restore_sub), { r?.restore == true }, { save(cur.copy(restore = it)) })
        }
        Big(tx(R.string.routine_run)) { Routines.runNow(app, cur.id) }
        Small(tx(R.string.delete)) {
            Routines.delete(app, cur.id)
            back()
        }
    }

    if (appPick >= 0) {
        val at = appPick
        ActionSheet(tx(R.string.tr_app), emptyMap(), "", appsOnly = true, close = { appPick = -1 }) { a ->
        val info = a.takeIf { it.startsWith(Prefs.ACT_APP) }?.let { app.apps[it.removePrefix(Prefs.ACT_APP)] } ?: return@ActionSheet
        // A notification condition keeps its words; a new pick is an app condition.
        val t = cur.triggers.getOrNull(at)?.copy(a = info.component.packageName, b = info.label) ?: Trigger(T_APP, a = info.component.packageName, b = info.label)
        save(cur.copy(triggers = if (at < cur.triggers.size) cur.triggers.toMutableList().also { it[at] = t } else cur.triggers + t))
        }
    }

    if (stepPick) {
        val names = LinkedHashMap<String, String>().apply {
            putAll(Routines.extraNames())
            putAll(Prefs.actionNames.filterKeys { it != Prefs.ACT_NONE })
        }
        ActionSheet(tx(R.string.routine_add_then), names, "", full = true, close = { stepPick = false }) { s ->
            if (s == "wait" || s == "notify" || s.startsWith("volume:")) ask = Ask(s, -1)
            else save(cur.copy(steps = cur.steps + s))
        }
    }

    ask?.let { a ->
        val i = a.index
        val old = if (i >= 0) cur.steps[i] else null
        val put = { s: String ->
            ask = null
            save(cur.copy(steps = if (i >= 0) cur.steps.toMutableList().also { it[i] = s } else cur.steps + s))
        }
        when {
            a.step == "notify" -> NoteAsk(old?.let { RNote.of(it) } ?: RNote(), { n ->
                // Made-up values, so the template shows what a real notification would bring.
                Routines.show(app, cur, n, mapOf("why" to tx(R.string.why_hand), "app" to tx(R.string.note_eg_app), "title" to tx(R.string.note_eg_title), "text" to tx(R.string.note_eg_text)))
            }, { ask = null }) {
                put(it.step())
            }
            a.step == "wait" -> WaitAsk(old?.removePrefix("wait:")?.toIntOrNull() ?: 600, { ask = null }) { put("wait:$it") }
            else -> NumberAsk(Routines.stepLabel(ctx, a.step), 0..100, old?.substringAfterLast(':')?.toIntOrNull() ?: 50, { "$it %" }, { ask = null }) {
                put(a.step + ":" + it)
            }
        }
    }
}

private fun askKey(s: String) = when {
    s.startsWith("notify:") -> "notify"
    s.startsWith("wait:") -> "wait"
    else -> s.substringBeforeLast(':')
}

private fun editable(s: String) = s.startsWith("wait:") || s.startsWith("notify:") || s.startsWith("volume:")

@Composable
private fun TriggerRow(t: Trigger, set: (Trigger) -> Unit, chooseApp: () -> Unit, remove: () -> Unit) {
    val ctx = LocalContext.current
    Column {
        Row(Modifier.fillMaxWidth().padding(start = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f)) { Line(Routines.triggerLabel(t)) }
            IconButton(remove) { Icon(Icons.Outlined.Close, tx(R.string.delete), Modifier.size(20.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
        val days = @Composable {
            Chips(Routines.dayLetters().mapIndexed { i, d -> d to { set(t.copy(days = (t.days xor (1 shl i)).takeIf { it != 0 } ?: ALL_DAYS)) } }) {
                t.days and (1 shl it) != 0
            }
        }
        when (t.type) {
            T_TIME -> {
                Line(tx(R.string.tr_at), Routines.hhmm(t.n)) { pickTime(ctx, t.n) { set(t.copy(n = it)) } }
                days()
            }
            T_PERIOD -> {
                Line(tx(R.string.tr_from), Routines.hhmm(t.n)) { pickTime(ctx, t.n) { set(t.copy(n = it)) } }
                Line(tx(R.string.tr_to), Routines.hhmm(t.m)) { pickTime(ctx, t.m) { set(t.copy(m = it)) } }
                days()
            }
            T_BT, T_WIFI, T_CHARGING, T_HEADSET -> Chips(
                listOf(tx(R.string.tr_yes) to { set(t.copy(n = 1)) }, tx(R.string.tr_no) to { set(t.copy(n = 0)) }),
            ) { (it == 0) == (t.n == 1) }
            T_CALL -> Chips(
                listOf(tx(R.string.tr_ringing) to { set(t.copy(n = 0)) }, tx(R.string.tr_in_call) to { set(t.copy(n = 1)) }),
            ) { it == t.n }
            T_BATTERY -> Number(tx(R.string.tr_battery), 5..95, { t.n }, { set(t.copy(n = it)) }) { "≤ $it %" }
            T_APP -> Small(tx(R.string.tr_app_change)) { chooseApp() }
            T_NOTIF -> {
                Chips(listOf(tx(R.string.tr_any_app) to { set(t.copy(a = "", b = "")) }, t.b.ifEmpty { tx(R.string.tr_pick_app) } to chooseApp)) {
                    (it == 0) == t.a.isEmpty()
                }
                var words by remember { mutableStateOf(t.c) }
                OutlinedTextField(
                    words, {
                        words = it
                        set(t.copy(c = it))
                    },
                    Modifier.fillMaxWidth().padding(12.dp, 4.dp), singleLine = true, label = { Text(tx(R.string.tr_notif_words)) },
                )
            }
        }
        if (t.type == T_WIFI) Small(tx(R.string.tr_wifi_now)) {
            val print = HomeDnd.fingerprint()
            set(t.copy(a = if (print != null) HomeDnd.ssid(ctx.app) ?: "" else "", b = print ?: ""))
        }
    }
}

@Composable
private fun NumberAsk(title: String, range: IntRange, start: Int, show: (Int) -> String, close: () -> Unit, done: (Int) -> Unit) {
    var v by remember { mutableIntStateOf(start) }
    AlertDialog(
        onDismissRequest = close,
        confirmButton = { TextButton({ done(v) }) { Text(tx(R.string.ok)) } },
        dismissButton = { TextButton(close) { Text(tx(R.string.cancel_word)) } },
        title = { Text(title) },
        text = {
            Column {
                Text(show(v), color = MaterialTheme.colorScheme.primary, fontSize = 20.sp)
                Slider(v.toFloat(), { v = it.toInt() }, valueRange = range.first.toFloat()..range.last.toFloat())
            }
        },
    )
}

/** Hours, minutes and seconds typed in; [start] and the answer are seconds. */
@Composable
private fun WaitAsk(start: Int, close: () -> Unit, done: (Int) -> Unit) {
    var h by remember { mutableStateOf((start / 3600).toString()) }
    var m by remember { mutableStateOf((start / 60 % 60).toString()) }
    var s by remember { mutableStateOf((start % 60).toString()) }
    val total = (h.toIntOrNull() ?: 0) * 3600 + (m.toIntOrNull() ?: 0) * 60 + (s.toIntOrNull() ?: 0)
    val field = @Composable { v: String, set: (String) -> Unit, label: Int, mod: Modifier ->
        OutlinedTextField(
            v, { t -> set(t.filter(Char::isDigit).take(3)) }, mod, singleLine = true,
            label = { Text(tx(label)) }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
        )
    }
    AlertDialog(
        onDismissRequest = close,
        confirmButton = { TextButton({ done(total) }, enabled = total > 0) { Text(tx(R.string.ok)) } },
        dismissButton = { TextButton(close) { Text(tx(R.string.cancel_word)) } },
        title = { Text(tx(R.string.st_wait)) },
        text = {
            Column {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    field(h, { h = it }, R.string.wait_hours, Modifier.weight(1f))
                    field(m, { m = it }, R.string.wait_minutes, Modifier.weight(1f))
                    field(s, { s = it }, R.string.wait_seconds, Modifier.weight(1f))
                }
                Spacer(Modifier.size(8.dp))
                Text(if (total > 0) tx(R.string.st_wait_x, Routines.duration(total)) else "—", color = MaterialTheme.colorScheme.primary)
            }
        },
    )
}

@Composable
private fun TextAsk(title: String, start: String, close: () -> Unit, done: (String) -> Unit) {
    var v by remember { mutableStateOf(start) }
    AlertDialog(
        onDismissRequest = close,
        confirmButton = { TextButton({ done(v.trim()) }, enabled = v.isNotBlank()) { Text(tx(R.string.ok)) } },
        dismissButton = { TextButton(close) { Text(tx(R.string.cancel_word)) } },
        title = { Text(title) },
        text = { OutlinedTextField(v, { v = it }) },
    )
}

/** The notification step: how it shows, its title and its text, with a try button. */
@Composable
private fun NoteAsk(start: RNote, test: (RNote) -> Unit, close: () -> Unit, done: (RNote) -> Unit) {
    var style by remember { mutableStateOf(start.style) }
    var title by remember { mutableStateOf(start.title) }
    var text by remember { mutableStateOf(start.text) }
    val note = { RNote(style, title.trim(), text.trim()) }
    val styles = listOf(N_SOUND, N_SILENT, N_STICKY, N_TOAST)
    AlertDialog(
        onDismissRequest = close,
        confirmButton = { TextButton({ done(note()) }, enabled = text.isNotBlank() || title.isNotBlank()) { Text(tx(R.string.ok)) } },
        dismissButton = {
            Row {
                TextButton({ test(note()) }) { Text(tx(R.string.note_try)) }
                TextButton(close) { Text(tx(R.string.cancel_word)) }
            }
        },
        title = { Text(tx(R.string.st_notify)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                // All four in sight: they wrap instead of scrolling away.
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for (k in styles) FilterChip(style == k, { style = k }, { Text(Routines.noteStyle(k)) })
                }
                if (style != N_TOAST) OutlinedTextField(
                    title, { title = it }, Modifier.fillMaxWidth().padding(top = 8.dp), singleLine = true,
                    label = { Text(tx(R.string.note_title)) },
                )
                OutlinedTextField(text, { text = it }, Modifier.fillMaxWidth().padding(top = 8.dp), minLines = 3, label = { Text(tx(R.string.note_text)) })
                Text(
                    (if (style == N_STICKY) tx(R.string.note_sticky_help) + "\n\n" else "") + tx(R.string.note_help),
                    Modifier.padding(top = 8.dp), fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
    )
}
