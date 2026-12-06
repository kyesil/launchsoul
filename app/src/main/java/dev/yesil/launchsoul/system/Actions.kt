package dev.yesil.launchsoul.system

import dev.yesil.launchsoul.auto.Routines
import dev.yesil.launchsoul.R
import dev.yesil.launchsoul.tx

import android.accessibilityservice.AccessibilityService
import android.annotation.SuppressLint
import android.app.ActivityOptions
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.provider.MediaStore
import android.util.Log
import android.widget.Toast
import dev.yesil.launchsoul.app
import dev.yesil.launchsoul.data.Prefs
import dev.yesil.launchsoul.search.SearchActivity
import dev.yesil.launchsoul.settings.SettingsActivity

/** Everything a gesture can do. */
object Actions {
    const val GOOGLE = "com.google.android.googlequicksearchbox"

    /** Whether the edge gesture at [slot] says in a toast what it did; off unless turned on. Home gestures say nothing. */
    fun says(ctx: Context, slot: String?) = slot != null && ctx.app.prefs.sp.getBoolean(slot + "Toast", false)

    /** The name of an action as the settings show it. */
    fun label(ctx: Context, action: String): String = Prefs.actionNames[action]
        ?: action.takeIf { it.startsWith(Prefs.ACT_APP) }?.let { ctx.app.apps[it.removePrefix(Prefs.ACT_APP)]?.label }
        ?: action.takeIf { it.startsWith(Prefs.ACT_ACTIVITY) }?.let { tx(R.string.an_activity_x, it.removePrefix(Prefs.ACT_ACTIVITY).substringAfterLast('.')) }
        ?: action.takeIf { it.startsWith(Prefs.ACT_PERSON) }?.let { personLabel(it) }
        ?: action.takeIf { it.startsWith(Routines.ACT_ROUTINE) }?.let { Routines.label(ctx.app, it) ?: tx(R.string.routine_gone) }
        ?: action

    /** "Name · Call" for a contact action. */
    fun personLabel(action: String): String {
        val kind = action.removePrefix(Prefs.ACT_PERSON).substringBefore(':')
        return tx(R.string.person_x, action.substringAfter('|'), tx(when (kind) {
            "call" -> R.string.person_call
            "wa" -> R.string.person_wa
            else -> R.string.person_view
        }))
    }

    /** [slot] is the setting the action came from, such as "edgeTopLeftUp"; its toast switch is read from it. */
    fun run(ctx: Context, action: String, slot: String? = null) {
        DebugLog.log("action", action.substringBefore(':'))
        val say = says(ctx, slot)
        // The torch and the sound say their new state themselves, the recording counts down instead.
        if (say && action !in QUIET) toast(ctx, label(ctx, action))
        when {
            action == Prefs.ACT_NONE -> {}
            action == Prefs.ACT_NOTIFICATIONS -> panel(ctx, quick = false)
            action == Prefs.ACT_QUICK -> panel(ctx, quick = true)
            action == Prefs.ACT_SEARCH -> start(ctx, Intent(ctx, SearchActivity::class.java))
            action == Prefs.ACT_PHONE_SEARCH -> if (!phoneSearch(ctx)) toast(ctx, tx(R.string.no_phone_search))
            action == Prefs.ACT_GOOGLE -> google(ctx)
            action == Prefs.ACT_DIALER -> start(ctx, Intent(Intent.ACTION_DIAL))
            action == Prefs.ACT_LOCK -> global(ctx, AccessibilityService.GLOBAL_ACTION_LOCK_SCREEN, tx(R.string.locking))
            action == Prefs.ACT_RECENTS -> global(ctx, AccessibilityService.GLOBAL_ACTION_RECENTS, tx(R.string.act_recents))
            action.startsWith(Prefs.ACT_APP) -> ctx.app.apps.launch(action.removePrefix(Prefs.ACT_APP))
            action == Prefs.ACT_TORCH -> torch(ctx, say)
            action == Prefs.ACT_CAMERA -> start(ctx, Intent(MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA))
            action == Prefs.ACT_SILENT -> silent(ctx, say)
            // A moment later, so the haptic and the edge line are not in the picture.
            action == Prefs.ACT_SCREENSHOT -> ctx.app.main.postDelayed({
                global(ctx, AccessibilityService.GLOBAL_ACTION_TAKE_SCREENSHOT, tx(R.string.act_screenshot))
            }, 250)
            action == Prefs.ACT_CLIPSHOT -> ctx.app.main.postDelayed({ clipShot(ctx, say) }, 250)
            action.startsWith(Prefs.ACT_ACTIVITY) -> activity(ctx, action.removePrefix(Prefs.ACT_ACTIVITY))
            action.startsWith(Prefs.ACT_PERSON) -> action.removePrefix(Prefs.ACT_PERSON).let {
                dev.yesil.launchsoul.search.runPerson(ctx, it.substringBefore(':'), it.substringAfter(':').substringBefore('|'))
            }
            action == Prefs.ACT_RECORD -> Recorder.toggle(ctx, 0, say, audio = false)
            action == Prefs.ACT_RECORD_LATER -> Recorder.toggle(ctx, 3, say, audio = false)
            action == Prefs.ACT_AUDIO -> Recorder.toggle(ctx, 0, say, audio = true)
            action == Prefs.ACT_AUDIO_LATER -> Recorder.toggle(ctx, 3, say, audio = true)
            action.startsWith(Routines.ACT_ROUTINE) -> action.removePrefix(Routines.ACT_ROUTINE).toLongOrNull()?.let { Routines.runNow(ctx.app, it) }
        }
    }

    private val QUIET = setOf(Prefs.ACT_NONE, Prefs.ACT_TORCH, Prefs.ACT_SILENT, Prefs.ACT_RECORD, Prefs.ACT_RECORD_LATER, Prefs.ACT_AUDIO, Prefs.ACT_AUDIO_LATER, Prefs.ACT_CLIPSHOT)

    /**
     * A screenshot that only goes to the clipboard, as a PNG in the app's cache: no file in the gallery.
     * Only the last one is kept. Needs the accessibility service and Android 11.
     */
    private fun clipShot(ctx: Context, say: Boolean) {
        val s = SoulAccessibility.instance
        if (s == null || android.os.Build.VERSION.SDK_INT < 30) {
            toast(ctx, tx(R.string.x_needs_a11y, tx(R.string.act_clipshot)))
            return
        }
        s.takeScreenshot(android.view.Display.DEFAULT_DISPLAY, ctx.mainExecutor, object : AccessibilityService.TakeScreenshotCallback {
            override fun onSuccess(shot: AccessibilityService.ScreenshotResult) {
                val hw = android.graphics.Bitmap.wrapHardwareBuffer(shot.hardwareBuffer, shot.colorSpace)
                shot.hardwareBuffer.close()
                if (hw == null) return onFailure(0)
                ctx.app.io.execute {
                    val ok = runCatching {
                        val bmp = hw.copy(android.graphics.Bitmap.Config.ARGB_8888, false)
                        val dir = java.io.File(ctx.cacheDir, "clip").apply { mkdirs() }
                        dir.listFiles()?.forEach { it.delete() }
                        // A new name each time, so an app that still holds the last one does not get the new picture.
                        val f = java.io.File(dir, "screenshot_${System.currentTimeMillis()}.png")
                        f.outputStream().use { bmp.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
                        val uri = androidx.core.content.FileProvider.getUriForFile(ctx, "${ctx.packageName}.files", f)
                        ctx.app.main.post {
                            ctx.getSystemService(android.content.ClipboardManager::class.java)
                                .setPrimaryClip(android.content.ClipData.newUri(ctx.contentResolver, tx(R.string.act_clipshot), uri))
                            if (say) toast(ctx, tx(R.string.clipshot_done))
                        }
                    }.isSuccess
                    if (!ok) toast(ctx, tx(R.string.clipshot_failed))
                }
            }

            override fun onFailure(errorCode: Int) {
                DebugLog.log("clipshot", "failed $errorCode")
                toast(ctx, tx(R.string.clipshot_failed))
            }
        })
    }

    /** Is the torch on? Kept from the system's callback, which also hears other apps and the quick settings tile. */
    @Volatile private var torchOn = false
    private var torchWatched = false

    private fun torch(ctx: Context, say: Boolean) {
        val cm = ctx.getSystemService(CameraManager::class.java)
        val id = runCatching {
            cm.cameraIdList.firstOrNull { cm.getCameraCharacteristics(it).get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true }
        }.getOrNull()
        if (id == null) {
            toast(ctx, tx(R.string.no_torch))
            return
        }
        if (!torchWatched) {
            torchWatched = true
            cm.registerTorchCallback(object : CameraManager.TorchCallback() {
                override fun onTorchModeChanged(cameraId: String, enabled: Boolean) {
                    if (cameraId == id) torchOn = enabled
                }
            }, ctx.app.main)
        }
        val on = !torchOn
        runCatching { cm.setTorchMode(id, on) }
            .onSuccess { if (say) toast(ctx, tx(if (on) R.string.torch_on else R.string.torch_off)) }
            .onFailure { toast(ctx, tx(R.string.no_torch)) }
    }

    /** Sound on, or silent: fully silent with Do Not Disturb access, otherwise vibrate. */
    private fun silent(ctx: Context, say: Boolean) {
        val am = ctx.getSystemService(AudioManager::class.java)
        val quiet = am.ringerMode != AudioManager.RINGER_MODE_NORMAL
        val nm = ctx.getSystemService(android.app.NotificationManager::class.java)
        val mode = when {
            quiet -> AudioManager.RINGER_MODE_NORMAL
            nm.isNotificationPolicyAccessGranted -> AudioManager.RINGER_MODE_SILENT
            else -> AudioManager.RINGER_MODE_VIBRATE
        }
        runCatching { am.ringerMode = mode }.onFailure {
            runCatching { am.ringerMode = AudioManager.RINGER_MODE_VIBRATE }
        }
        // Vibrating instead of silent is always said, as the user asked for silent.
        if (say || (!quiet && am.ringerMode == AudioManager.RINGER_MODE_VIBRATE)) toast(ctx, tx(when (am.ringerMode) {
            AudioManager.RINGER_MODE_NORMAL -> R.string.sound_on
            AudioManager.RINGER_MODE_SILENT -> R.string.sound_silent
            else -> R.string.sound_vibrate
        }))
    }

    /** "package/class" or "package/.Class"; only activities that other apps may open start. */
    fun activity(ctx: Context, name: String) {
        val cn = ComponentName.unflattenFromString(name.trim())
        if (cn == null || !start(ctx, Intent(Intent.ACTION_MAIN).setComponent(cn))) DebugLog.log("action", "activity failed")
    }

    /**
     * Opens the notification shade or quick settings. The no-argument StatusBarManager methods are not part of
     * the SDK but are not blocked for any target SDK; accessibility is the official fallback.
     */
    fun panel(ctx: Context, quick: Boolean): Boolean {
        val service = SoulAccessibility.instance
        if (ctx.app.prefs.panelPath != "a11y" && viaStatusBar(ctx, quick)) return true
        DebugLog.log("panel", "quick=$quick by accessibility, service=${service != null}")
        val act = if (quick) AccessibilityService.GLOBAL_ACTION_QUICK_SETTINGS
        else AccessibilityService.GLOBAL_ACTION_NOTIFICATIONS
        if (service != null && service.performGlobalAction(act)) return true
        toast(ctx, tx(R.string.panel_failed))
        return false
    }

    @SuppressLint("WrongConstant", "PrivateApi", "DiscouragedPrivateApi")
    private fun viaStatusBar(ctx: Context, quick: Boolean): Boolean = try {
        val bar = ctx.getSystemService("statusbar")
        Class.forName("android.app.StatusBarManager")
            .getMethod(if (quick) "expandSettingsPanel" else "expandNotificationsPanel").invoke(bar)
        true
    } catch (e: Throwable) {
        Log.w("LaunchSoul", "status bar panel failed", e)
        DebugLog.log("panel", "status bar failed", e)
        false
    }

    private fun global(ctx: Context, action: Int, what: String) {
        if (SoulAccessibility.instance?.performGlobalAction(action) == true) return
        toast(ctx, tx(R.string.x_needs_a11y, what))
        start(ctx, Intent(ctx, SettingsActivity::class.java).putExtra("screen", "permissions"))
    }

    fun google(ctx: Context) {
        // The package has a second launcher entry for voice search.
        val main = ctx.app.apps.list.filter { it.pkg == GOOGLE }.let { l ->
            l.firstOrNull { it.component.shortClassName == ".SearchActivity" }
                ?: l.firstOrNull { c -> listOf("Voice", "Opa").none { it in c.component.className } }
        }
        val i = if (main != null) Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setComponent(main.component)
        else ctx.packageManager.getLaunchIntentForPackage(GOOGLE)
        if (i == null) {
            toast(ctx, tx(R.string.no_google))
            return
        }
        val o = ActivityOptions.makeCustomAnimation(
            ctx, android.R.anim.slide_in_left, android.R.anim.fade_out,
        ).toBundle()
        runCatching { ctx.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED), o) }
    }

    /** Samsung's finder; other phones have no known public entry. */
    private fun phoneSearch(ctx: Context): Boolean {
        for (cn in listOf(
            ComponentName("com.sec.android.app.launcher", "com.sec.android.app.launcher.search.SearchActivity"),
            ComponentName("com.samsung.android.app.galaxyfinder", "com.samsung.android.app.galaxyfinder.GalaxyFinderActivity"),
        )) {
            if (runCatching {
                    ctx.startActivity(Intent().setComponent(cn).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                }.isSuccess
            ) return true
        }
        return false
    }

    fun start(ctx: Context, i: Intent): Boolean = try {
        ctx.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        true
    } catch (e: Exception) {
        toast(ctx, tx(R.string.could_not_open))
        false
    }

    fun toast(ctx: Context, s: String) = ctx.app.main.post {
        Toast.makeText(ctx.applicationContext, s, Toast.LENGTH_SHORT).show()
    }
}
