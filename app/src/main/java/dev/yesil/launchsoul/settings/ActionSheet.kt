package dev.yesil.launchsoul.settings

import android.content.ComponentName
import android.Manifest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material.icons.automirrored.outlined.Chat
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Tab
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.produceState
import dev.yesil.launchsoul.auto.hasPermission
import dev.yesil.launchsoul.search.Face
import dev.yesil.launchsoul.search.Person
import dev.yesil.launchsoul.search.pickPeople
import dev.yesil.launchsoul.system.Actions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ManageSearch
import androidx.compose.material.icons.outlined.Block
import androidx.compose.material.icons.outlined.ScreenRotation
import androidx.compose.material.icons.outlined.VolumeUp
import androidx.compose.material.icons.outlined.Vibration
import androidx.compose.material.icons.outlined.DoNotDisturbOn
import androidx.compose.material.icons.outlined.HourglassEmpty
import androidx.compose.material.icons.outlined.AutoMode
import androidx.compose.material.icons.outlined.Call
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Code
import androidx.compose.material.icons.outlined.ContentPaste
import androidx.compose.material.icons.outlined.FlashlightOn
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material.icons.outlined.NotificationsActive
import androidx.compose.material.icons.outlined.Pause
import androidx.compose.material.icons.outlined.PhotoCamera
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Public
import androidx.compose.material.icons.outlined.Screenshot
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Timer3
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.outlined.Videocam
import androidx.compose.material.icons.outlined.ViewCarousel
import androidx.compose.material.icons.outlined.VolumeOff
import androidx.compose.material.icons.outlined.Widgets
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.yesil.launchsoul.R
import dev.yesil.launchsoul.app
import dev.yesil.launchsoul.auto.Bluetooth
import dev.yesil.launchsoul.core.fold
import dev.yesil.launchsoul.data.Prefs
import dev.yesil.launchsoul.tx
import dev.yesil.launchsoul.ui.AppIcon

/** The icon of a built-in action; apps show their own icon instead. */
private fun actIcon(a: String): ImageVector = when {
    a == Prefs.ACT_NONE -> Icons.Outlined.Block
    a == Prefs.ACT_NOTIFICATIONS -> Icons.Outlined.Notifications
    a == Prefs.ACT_QUICK -> Icons.Outlined.Tune
    a == Prefs.ACT_SEARCH -> Icons.Outlined.Search
    a == Prefs.ACT_PHONE_SEARCH -> Icons.AutoMirrored.Outlined.ManageSearch
    a == Prefs.ACT_GOOGLE -> Icons.Outlined.Public
    a == Prefs.ACT_DIALER -> Icons.Outlined.Call
    a == Prefs.ACT_LOCK -> Icons.Outlined.Lock
    a == Prefs.ACT_RECENTS -> Icons.Outlined.ViewCarousel
    a == Prefs.ACT_TORCH -> Icons.Outlined.FlashlightOn
    a == Prefs.ACT_CAMERA -> Icons.Outlined.PhotoCamera
    a == Prefs.ACT_SILENT -> Icons.Outlined.VolumeOff
    a == Prefs.ACT_SCREENSHOT -> Icons.Outlined.Screenshot
    a == Prefs.ACT_CLIPSHOT -> Icons.Outlined.ContentPaste
    a == Prefs.ACT_RECORD -> Icons.Outlined.Videocam
    a == Prefs.ACT_RECORD_LATER -> Icons.Outlined.Timer3
    a == Prefs.ACT_AUDIO -> Icons.Outlined.Mic
    a == Prefs.ACT_AUDIO_LATER -> Icons.Outlined.Timer3
    a == Bluetooth.ACT_PLAY -> Icons.Outlined.PlayArrow
    a == Bluetooth.ACT_PAUSE -> Icons.Outlined.Pause
    a.startsWith(Prefs.ACT_ACTIVITY) -> Icons.Outlined.Code
    a.startsWith(Prefs.ACT_PERSON + "call:") -> Icons.Outlined.Call
    a.startsWith(Prefs.ACT_PERSON + "wa:") -> Icons.AutoMirrored.Outlined.Chat
    a.startsWith(Prefs.ACT_PERSON) -> Icons.Outlined.Person
    a.startsWith("routine:") -> Icons.Outlined.AutoMode
    a.startsWith("wait") -> Icons.Outlined.HourglassEmpty
    a.startsWith("dnd:") -> Icons.Outlined.DoNotDisturbOn
    a.startsWith("ringer:vibrate") -> Icons.Outlined.Vibration
    a.startsWith("ringer:silent") -> Icons.Outlined.VolumeOff
    a.startsWith("ringer:") -> Icons.Outlined.VolumeUp
    a.startsWith("volume:") -> Icons.Outlined.VolumeUp
    a.startsWith("rotate:") -> Icons.Outlined.ScreenRotation
    a.startsWith("notify") -> Icons.Outlined.Notifications
    else -> Icons.Outlined.Widgets
}

@Composable
fun ActIcon(a: String, size: Dp) {
    if (a.startsWith(Prefs.ACT_APP)) AppIcon(a.removePrefix(Prefs.ACT_APP), size)
    else Box(Modifier.size(size).clip(RoundedCornerShape(size * 0.3f)).background(Color(0x22FFFFFF)), contentAlignment = Alignment.Center) {
        Icon(actIcon(a), null, Modifier.size(size * 0.6f), tint = MaterialTheme.colorScheme.onSurface)
    }
}

/**
 * A gesture's action: a row that opens a sheet from the bottom with the actions and the apps, each with its icon,
 * and a search box. With [toastSlot], the sheet also has the switch for the toast that says what was done.
 */
@Composable
fun ActionPick(title: String, names: Map<String, String>, get: () -> String, toastSlot: String? = null, set: (String) -> Unit) {
    val app = LocalContext.current.app
    val sp = app.prefs.sp
    var v by remember { mutableStateOf(get()) }
    var open by remember { mutableStateOf(false) }
    var say by remember { mutableStateOf(toastSlot != null && sp.getBoolean(toastSlot + "Toast", false)) }
    val label = names[v] ?: Actions.label(app, v)
    Line(title, label, {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (say) Icon(Icons.Outlined.NotificationsActive, tx(R.string.say_it), Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.width(10.dp))
            ActIcon(v, 30.dp)
        }
    }) { open = true }
    if (open) ActionSheet(title, names, v, toastSlot = toastSlot, onSay = { say = it }, close = { open = false }) {
        set(it)
        v = it
    }
}

/**
 * The sheet itself: the actions, the apps and the contacts, each tab with its own search. Only the gestures (their
 * names have "none") and the routines ([full]) get the apps and the contacts; the Bluetooth rules have their own few actions.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ActionSheet(
    title: String, names: Map<String, String>, v: String, full: Boolean = Prefs.ACT_NONE in names, appsOnly: Boolean = false, toastSlot: String? = null,
    onSay: (Boolean) -> Unit = {}, close: () -> Unit, pick: (String) -> Unit,
) {
    val app = LocalContext.current.app
    val sp = app.prefs.sp
    var typing by remember { mutableStateOf(false) }
    var who by remember { mutableStateOf<Person?>(null) }
    val choose = { s: String ->
        typing = false
        who = null
        pick(s)
        close()
    }
    if (typing) {
        var text by remember { mutableStateOf(v.removePrefix(Prefs.ACT_ACTIVITY).takeIf { v.startsWith(Prefs.ACT_ACTIVITY) } ?: "") }
        val cn = ComponentName.unflattenFromString(text.trim())
        AlertDialog(
            onDismissRequest = { typing = false; close() },
            confirmButton = { TextButton({ if (cn != null) choose(Prefs.ACT_ACTIVITY + cn.flattenToShortString()) }, enabled = cn != null) { Text(tx(R.string.ok)) } },
            dismissButton = { TextButton({ typing = false; close() }) { Text(tx(R.string.cancel_word)) } },
            title = { Text(tx(R.string.an_activity)) },
            text = {
                Column {
                    OutlinedTextField(text, { text = it }, singleLine = true, placeholder = { Text("com.android.settings/.Settings") })
                    Text(tx(R.string.an_activity_note), fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 8.dp))
                }
            },
        )
        return
    }
    who?.let { p ->
        // A contact: what the gesture does with it.
        AlertDialog(
            onDismissRequest = { who = null },
            confirmButton = {},
            dismissButton = { TextButton({ who = null }) { Text(tx(R.string.cancel_word)) } },
            title = { Text(p.name) },
            text = {
                Column {
                    Text(tx(R.string.person_what), color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(bottom = 8.dp))
                    for ((kind, name) in listOf("view" to R.string.person_view, "call" to R.string.person_call, "wa" to R.string.person_wa)) {
                        val a = Prefs.ACT_PERSON + kind + ":" + p.lookup + "|" + p.name
                        Row1(a, tx(name), v.startsWith(Prefs.ACT_PERSON + kind + ":" + p.lookup + "|")) { choose(a) }
                    }
                }
            },
        )
    }
    // The gestures may run a routine, the routines not another one.
    val all = if (Prefs.ACT_NONE in names) names + dev.yesil.launchsoul.auto.Routines.actionNames(app) else names
    ModalBottomSheet(close, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        var tab by remember { mutableIntStateOf(if (appsOnly) 1 else if (!full) 0 else if (v.startsWith(Prefs.ACT_APP)) 1 else if (v.startsWith(Prefs.ACT_PERSON)) 2 else 0) }
        val qs = remember { mutableStateListOf("", "", "") }
        val q = qs[tab]
        val f = fold(q.trim())
        val ctx = LocalContext.current
        var canPeople by remember { mutableStateOf(hasPermission(ctx, Manifest.permission.READ_CONTACTS)) }
        val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { canPeople = it }
        Column(Modifier.fillMaxHeight(0.85f).imePadding()) {
            Text(title, Modifier.padding(24.dp, 0.dp, 24.dp, 8.dp), fontSize = 20.sp, color = Color.White)
            if (toastSlot != null) Toggle(tx(R.string.say_it), tx(R.string.say_it_sub), { sp.getBoolean(toastSlot + "Toast", false) }, {
                sp.edit().putBoolean(toastSlot + "Toast", it).apply()
                onSay(it)
            })
            if (full && !appsOnly) PrimaryTabRow(tab, containerColor = Color.Transparent) {
                for ((n, t) in listOf(R.string.tab_actions, R.string.apps_word, R.string.tab_people).withIndex()) {
                    Tab(tab == n, { tab = n }, text = { Text(tx(t)) })
                }
            }
            OutlinedTextField(
                q, { qs[tab] = it }, Modifier.fillMaxWidth().padding(16.dp, 8.dp, 16.dp, 4.dp), singleLine = true,
                leadingIcon = { Icon(Icons.Outlined.Search, null) },
                placeholder = { Text(tx(listOf(R.string.search_actions, R.string.search_apps, R.string.search_people)[tab])) },
                shape = RoundedCornerShape(28.dp),
            )
            val people by produceState(emptyList<Person>(), q, tab, canPeople) {
                value = if (tab == 2 && canPeople) withContext(Dispatchers.IO) { pickPeople(ctx, q.trim()) } else emptyList()
            }
            LazyColumn(Modifier.fillMaxWidth()) {
                when (tab) {
                    0 -> {
                        val acts = all.entries.filter { f.isEmpty() || fold(it.value).contains(f) }
                        val activity = full && (f.isEmpty() || fold(tx(R.string.an_activity)).contains(f))
                        items(acts, key = { it.key }) { (k, n) -> Row1(k, n, k == v) { choose(k) } }
                        if (activity) item(key = "activity") {
                            Row1(if (v.startsWith(Prefs.ACT_ACTIVITY)) v else Prefs.ACT_ACTIVITY, tx(R.string.an_activity), v.startsWith(Prefs.ACT_ACTIVITY)) {
                                typing = true
                            }
                        }
                        if (acts.isEmpty() && !activity) item(key = "none") { Nothing() }
                    }
                    1 -> {
                        val apps = app.apps.visible().filter { f.isEmpty() || it.folded.contains(f) }
                        items(apps, key = { "a:" + it.key }) { a -> Row1(Prefs.ACT_APP + a.key, a.label, v == Prefs.ACT_APP + a.key) { choose(Prefs.ACT_APP + a.key) } }
                        if (apps.isEmpty()) item(key = "none") { Nothing() }
                    }
                    else -> if (!canPeople) item(key = "allow") {
                        TextButton({ ask.launch(Manifest.permission.READ_CONTACTS) }, Modifier.padding(16.dp, 8.dp)) { Text(tx(R.string.contacts_allow)) }
                    } else {
                        items(people, key = { "p:" + it.lookup }) { p ->
                            val chosen = v.startsWith(Prefs.ACT_PERSON) && v.substringAfter(':').substringAfter(':').substringBefore('|') == p.lookup
                            Row(
                                Modifier.fillMaxWidth().clickable { who = p }.padding(24.dp, 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Face(p, 36.dp)
                                Spacer(Modifier.width(16.dp))
                                Text(p.name, Modifier.weight(1f), fontSize = 16.sp, color = if (chosen) MaterialTheme.colorScheme.primary else Color.White)
                                if (chosen) Icon(Icons.Outlined.Check, null, tint = MaterialTheme.colorScheme.primary)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun Nothing() = Text(tx(R.string.nothing_found), Modifier.padding(24.dp, 16.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)

@Composable
private fun Row1(act: String, name: String, chosen: Boolean, onClick: () -> Unit) = Row(
    Modifier.fillMaxWidth().clickable(onClick = onClick).padding(24.dp, 10.dp),
    verticalAlignment = Alignment.CenterVertically,
) {
    ActIcon(act, 36.dp)
    Spacer(Modifier.width(16.dp))
    Text(name, Modifier.weight(1f), fontSize = 16.sp, color = if (chosen) MaterialTheme.colorScheme.primary else Color.White)
    if (chosen) Icon(Icons.Outlined.Check, null, tint = MaterialTheme.colorScheme.primary)
}
