package dev.yesil.launchsoul.system

import dev.yesil.launchsoul.auto.Routines
import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityServiceInfo
import android.annotation.SuppressLint
import android.app.KeyguardManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.Rect
import android.os.SystemClock
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityWindowInfo
import dev.yesil.launchsoul.app
import dev.yesil.launchsoul.data.Prefs
import dev.yesil.launchsoul.core.looksLikeDrawer
import dev.yesil.launchsoul.core.looksLikeRecents
import kotlin.math.abs

/** Global actions (lock, panels, back), the edge handles and the swipe areas on the phone's own home screen.
 * Of other windows only the package, class, title, type and focus are looked at; never their content, but for Finder on request. */
class SoulAccessibility : AccessibilityService(), SharedPreferences.OnSharedPreferenceChangeListener {
    private val wm by lazy { getSystemService(WindowManager::class.java) }
    private val handles = mutableListOf<View>()

    private val screen = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            // The default launcher may have been changed meanwhile.
            if (i.action == Intent.ACTION_USER_PRESENT) listen()
            rebuild()
            check()
            // Unlocked with a finger the lock screen is still leaving when this comes: the handles are tried again after it.
            if (i.action == Intent.ACTION_USER_PRESENT) for (t in longArrayOf(400, 1000, 2500)) app.main.postDelayed(afterLock, t)
        }
    }

    /** Called when the service is turned off, not when the process is ended. */
    override fun onUnbind(intent: Intent?): Boolean {
        app.prefs.a11yWanted = false
        return super.onUnbind(intent)
    }

    override fun onServiceConnected() {
        app.prefs.a11yWanted = true
        instance = this
        DebugLog.log("a11y", "connected")
        KeepAlive.apply(this)
        androidx.core.content.ContextCompat.registerReceiver(this, screen, IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_USER_PRESENT)
        }, androidx.core.content.ContextCompat.RECEIVER_NOT_EXPORTED)
        app.prefs.sp.registerOnSharedPreferenceChangeListener(this)
        listen()
        rebuild()
    }

    private var launchers = emptySet<String>()

    /** The launcher shows its recent apps, its app list or one of its other screens instead of the home screen. */
    private var covered = false
    private var recentsOpen = false
    private var recentsGoneAt = 0L
    private var homes = emptySet<String>()

    /** Until then the home screen counts as reached although it has no focus yet, so a quick second swipe is ours. */
    private var comingHome = 0L
    private val settled = Runnable { evaluate.run() }

    /** Entering and leaving the launcher's edit mode is not told by an event, so it is looked for now and then. */
    private val lookForEdit = Runnable { if (last == "home" || last == "edit") evaluate.run() }
    private val others = HashMap<String, Boolean>()

    /** A screen of the launcher app that is not the home screen, such as its settings. */
    private fun otherScreen(pkg: String, cls: String): Boolean = others.getOrPut("$pkg/$cls") {
        // Samsung names a class that is not an activity; such names and other launcher variants count as home.
        cls !in homes && !cls.endsWith("Launcher") &&
            runCatching { packageManager.getActivityInfo(android.content.ComponentName(pkg, cls), 0) }.isSuccess
    }

    /** Where the keyboard begins; the handles must not lie on its keys. */
    private var imeTop = Int.MAX_VALUE

    private fun keyboardTop(): Int = if (!app.prefs.edgeEnabled) Int.MAX_VALUE else runCatching {
        val w = windows.firstOrNull { it.type == AccessibilityWindowInfo.TYPE_INPUT_METHOD } ?: return Int.MAX_VALUE
        val r = android.graphics.Region()
        val b = Rect()
        if (android.os.Build.VERSION.SDK_INT >= 33) w.getRegionInScreen(r)
        if (r.isEmpty) w.getBoundsInScreen(b) else b.set(r.bounds)
        if (b.isEmpty) Int.MAX_VALUE else b.top
    }.getOrDefault(Int.MAX_VALUE)

    /** A tap on a handle belongs to what is under it. */
    private fun passTap(x: Float, y: Float) {
        clear()
        zones.clear()
        // Some phones lose the gesture's answer: the handles come back in any case.
        var once = false
        val back = Runnable {
            if (once) return@Runnable
            once = true
            rebuild()
            check()
        }
        app.main.postDelayed(back, 1000)
        val path = android.graphics.Path().apply {
            moveTo(x, y)
            lineTo(x, y + 0.5f)
        }
        app.main.postDelayed({
            val ok = dispatchGesture(
                android.accessibilityservice.GestureDescription.Builder()
                    .addStroke(android.accessibilityservice.GestureDescription.StrokeDescription(path, 0, 50)).build(),
                object : GestureResultCallback() {
                    override fun onCompleted(g: android.accessibilityservice.GestureDescription?) = back.run()
                    override fun onCancelled(g: android.accessibilityservice.GestureDescription?) = back.run()
                },
                null,
            )
            if (!ok) back.run()
        }, 40)
    }
    /** The handles were left out because the phone was locked; they go up at the first look once it is not. */
    private var lockedOut = false
    private val afterLock = Runnable { if (lockedOut) rebuild() }
    private var last = ""
    private val zones by lazy { HomeZones(this) }
    private val evaluate = Runnable {
        // The edge handles must lie above the strips, so they are put up again after them.
        val top = keyboardTop()
        if (zones.show(onHome()) || top != imeTop || lockedOut) {
            imeTop = top
            rebuild()
        }
    }

    /** Windows come and go in bursts, so the state is read once they have settled. */
    private fun check() {
        app.main.removeCallbacks(evaluate)
        app.main.postDelayed(evaluate, app.prefs.tSettle.toLong())
    }

    /**
     * The front window as it is now. The system keeps a copy that is renewed by events, and this service asks for few of
     * them: after a page turn the copy can still show the page before.
     */
    fun freshRoot(): android.view.accessibility.AccessibilityNodeInfo? {
        if (android.os.Build.VERSION.SDK_INT >= 33) clearCache()
        val r = rootInActiveWindow ?: return null
        if (android.os.Build.VERSION.SDK_INT < 33) r.refresh()
        return r
    }

    private val finder by lazy { Finder(this) }

    fun find(label: String) {
        finder.find(label, launchers) { check() }
        check()
    }

    /** The phone is on its way home: a search opened now may be closed by the end of that way. */
    fun comingHome() = comingHome > SystemClock.uptimeMillis()

    /** Is a picture-in-picture window, such as a video, at this point? A touch there belongs to it. */
    fun pictureAt(x: Int, y: Int): Boolean = runCatching {
        val r = android.graphics.Rect()
        windows.any { w -> w.isInPictureInPictureMode && r.also { w.getBoundsInScreen(it) }.contains(x, y) }
    }.getOrDefault(false)

    fun recheck() {
        app.main.post(evaluate)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        val e = event ?: return
        if (app.prefs.clipHide && (e.eventType == AccessibilityEvent.TYPE_WINDOWS_CHANGED || e.packageName == "com.android.systemui")) {
            app.main.removeCallbacks(clipboard)
            app.main.postDelayed(clipboard, 40)
        }
        if (e.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) e.packageName?.toString()
            ?.takeIf { it != "com.android.systemui" && it.isNotEmpty() }?.let { Routines.window(app, it) }
        if (!app.prefs.zoneOn && !app.prefs.edgeEnabled) return
        if (e.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
            val pkg = e.packageName?.toString() ?: ""
            val cls = e.className?.toString() ?: ""
            if (pkg in launchers) {
                val title = e.text.joinToString(" ")
                val recents = looksLikeRecents(cls, title)
                val r = recents || looksLikeDrawer(title) || otherScreen(pkg, cls)
                val gone = e.contentChangeTypes and AccessibilityEvent.CONTENT_CHANGE_TYPE_PANE_DISAPPEARED != 0
                // The list says its name when it closes, too. Until it has closed, the launcher's own window may come
                // to the front again (Honor does when recent apps are opened with a swipe), and that is not home.
                if (recents) {
                    // Swiping home from an app, Honor reports the list appearing and disappearing at once, sometimes the
                    // other way round: an appearance right after a disappearance is not taken as open.
                    val now = SystemClock.uptimeMillis()
                    if (gone) recentsGoneAt = now
                    recentsOpen = !gone && now - recentsGoneAt > app.prefs.tRecentsGap
                }
                if (r || !cls.startsWith("android.")) covered = r && !gone || recentsOpen
                // This comes while the way home is still being swiped; focus follows up to half a second later.
                if (cls in homes && !covered) {
                    comingHome = SystemClock.uptimeMillis() + app.prefs.tComing
                    app.main.removeCallbacks(settled)
                    app.main.postDelayed(settled, app.prefs.tComing + 50L)
                    evaluate.run()
                }
                DebugLog.log("zone", "class=$cls title=${title.take(40)} covered=$r gone=$gone")
            } else if (pkg != "com.android.systemui" && pkg != "android" && pkg != packageName && !cls.startsWith("android.")) {
                // Another app's window says nothing about the launcher: Honor sends one while its recent apps are shown.
                // Coming back home clears [covered] with the launcher's own event.
                comingHome = 0
            }
        }
        check()
    }

    /** Closes the bar the system shows after something is copied, with its edit and share buttons. */
    private val clipboard = Runnable {
        for (w in runCatching { windows }.getOrNull().orEmpty()) {
            val title = w.title?.toString().orEmpty()
            val root = w.root ?: continue
            if (root.packageName != "com.android.systemui") continue
            val close = CLIP_CLOSE.firstNotNullOfOrNull { root.findAccessibilityNodeInfosByViewId(it).firstOrNull() }
            // Honor: a snack bar with the text, Edit, Share and a close button; Android: its own ids.
            val clip = title.contains("clipboard", true) || CLIP_SIGNS.any { root.findAccessibilityNodeInfosByViewId(it).isNotEmpty() } ||
                HONOR_SIGNS.all { root.findAccessibilityNodeInfosByViewId(it).isNotEmpty() }
            if (!clip) continue
            if (close == null) {
                DebugLog.log("clip", "no close in title=$title ids=" + ids(root).joinToString())
                continue
            }
            val ok = close.performAction(android.view.accessibility.AccessibilityNodeInfo.ACTION_CLICK)
            DebugLog.log("clip", "closed=$ok title=$title")
        }
    }

    private fun ids(n: android.view.accessibility.AccessibilityNodeInfo, out: MutableList<String> = mutableListOf(), depth: Int = 0): List<String> {
        n.viewIdResourceName?.let { out += it.substringAfter(":id/") + if (n.isClickable) "*" else "" }
        if (depth < 8) for (i in 0 until n.childCount) n.getChild(i)?.let { ids(it, out, depth + 1) }
        return out
    }

    /** Is the phone's own home screen in front, with no panel, keyboard, lock or recent apps screen over it? */
    private fun editing(root: android.view.accessibility.AccessibilityNodeInfo?): Boolean = shows(root, EDITABLE)

    /** Does the launcher's window hold one of these views, visible? */
    private fun shows(root: android.view.accessibility.AccessibilityNodeInfo?, ids: Map<String, List<String>>): Boolean {
        val pkg = root?.packageName?.toString() ?: return false
        return ids[pkg].orEmpty().any { id -> root.findAccessibilityNodeInfosByViewId("$pkg:id/$id").any { it.isVisibleToUser } }
    }

    private fun onHome(): Boolean {
        val why = when {
            !app.prefs.zoneOn -> "off"
            finder.busy -> "finding"
            getSystemService(KeyguardManager::class.java).isKeyguardLocked -> "locked"
            resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE -> "landscape"
            else -> runCatching {
                val w = windows
                val f = w.firstOrNull { it.isFocused }
                when {
                    comingHome > SystemClock.uptimeMillis() && !covered && (f == null || f.type == AccessibilityWindowInfo.TYPE_APPLICATION) &&
                        w.none { it.type == AccessibilityWindowInfo.TYPE_INPUT_METHOD } && f?.root?.packageName?.toString() !in launchers -> "home"
                    f == null -> "no focus"
                    f.type != AccessibilityWindowInfo.TYPE_APPLICATION -> "focus type ${f.type}"
                    w.any { it.type == AccessibilityWindowInfo.TYPE_INPUT_METHOD } -> "keyboard"
                    f.root?.packageName?.toString() !in launchers -> {
                        // Left for an app: whatever the launcher showed is gone.
                        recentsOpen = false
                        "other app"
                    }
                    covered || looksLikeRecents("", f.title?.toString() ?: "") -> "covered"
                    // Honor's events about its recent apps come in a jumble when they are opened from an app; their
                    // buttons in the window say for sure. Otherwise the strips would lie over the list.
                    shows(f.root, RECENTS) -> "recents"
                    editing(f.root) -> "edit"
                    else -> "home"
                }
            }.getOrElse { "error $it" }
        }
        if (why != last) DebugLog.log("zone", why)
        last = why
        app.main.removeCallbacks(lookForEdit)
        if ((why == "home" || why == "edit") && launchers.any { it in EDITABLE } &&
            getSystemService(android.os.PowerManager::class.java).isInteractive
        ) app.main.postDelayed(lookForEdit, app.prefs.tEditPoll.toLong())
        return why == "home"
    }

    /** The events and the window list are requested only while they are needed. */
    /** The routines changed: an app in front may matter now, or no longer. */
    fun relisten() = app.main.post { listen() }

    private fun listen() {
        launchers = packageManager.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), 0)
            .map { it.activityInfo.packageName }.filter { it != packageName && it != "com.android.settings" }.toSet()
        homes = packageManager.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), 0)
            .map { it.activityInfo.name }.toSet()
        others.clear()
        val info = serviceInfo ?: return
        val on = app.prefs.zoneOn || app.prefs.edgeEnabled
        info.eventTypes = if (on) AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED or AccessibilityEvent.TYPE_WINDOWS_CHANGED
        else if (Routines.wantsWindows(app)) AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED else 0
        // Finder needs the view ids.
        info.flags = info.flags or AccessibilityServiceInfo.FLAG_REPORT_VIEW_IDS
        val f = AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS
        info.flags = if (on) info.flags or f else info.flags and f.inv()
        serviceInfo = info
        DebugLog.log("zone", "on=$on launchers=$launchers side=${app.prefs.zoneSide} bottom=${app.prefs.zoneBottom}")
        zones.clear()
        check()
    }

    override fun onInterrupt() {}

    override fun onSharedPreferenceChanged(sp: SharedPreferences?, key: String?) {
        if (key == null || key.startsWith("zone")) app.main.post { listen() }
        if (key == null || key.startsWith("edge")) app.main.post {
            if (key == null || key == "edgeEnabled") listen()
            rebuild()
        }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        rebuild()
        zones.clear()
        check()
    }

    override fun onDestroy() {
        instance = null
        app.main.removeCallbacks(evaluate)
        app.main.removeCallbacks(afterLock)
        app.main.removeCallbacks(settled)
        app.main.removeCallbacks(lookForEdit)
        zones.clear()
        zones.show(false)
        finder.stop()
        DebugLog.log("a11y", "destroyed")
        clear()
        runCatching { unregisterReceiver(screen) }
        app.prefs.sp.unregisterOnSharedPreferenceChangeListener(this)
        super.onDestroy()
    }

    private fun clear() {
        for (h in handles) runCatching { wm.removeView(h) }
        handles.clear()
    }

    private fun rebuild() {
        clear()
        lockedOut = false
        if (instance == null) return
        val p = app.prefs
        if (!p.edgeEnabled) return
        lockedOut = getSystemService(KeyguardManager::class.java).isKeyguardLocked
        if (lockedOut) {
            DebugLog.log("edge", "locked: no handles")
            return
        }
        // In landscape only the lower part, and only when it is allowed there.
        val land = resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
        if (land && !(p.edgeBotOn && p.edgeBotLandscape)) return
        val d = resources.displayMetrics.density
        val screenH = wm.currentBounds().height()
        // The status bar and the bottom gesture area stay free; the parts are placed in the height between them.
        val top = (p.tTop * d).toInt()
        val span = screenH - (p.tBottom * d).toInt() - top
        if (span <= 0) return
        val min = (40 * d).toInt()
        val t = over[true] ?: (p.edgeTopFrom to p.edgeTopTo)
        val b = over[false] ?: (p.edgeBotFrom to p.edgeBotTo)
        val parts = listOf(
            Part(p.edgeTopOn && !land, t.first, t.second, upper = true),
            Part(p.edgeBotOn, b.first, b.second, upper = false),
        ).filter { it.on }
        if (parts.isEmpty()) return
        var y = parts.map { (top + span * it.from.coerceIn(0, 100) / 100) to (top + span * it.to.coerceIn(0, 100) / 100) }
        // With the keyboard open the keys stay free: the parts move up together while they fit above it at full size,
        // otherwise they shrink in proportion into the room above it.
        val low = y.maxOf { it.second }
        if (low > imeTop) {
            val high = y.minOf { it.first }
            val room = imeTop - top
            if (room < min) return
            y = if (low - high <= imeTop - top) y.map { (a, b) -> (a - (low - imeTop)) to (b - (low - imeTop)) }
            else y.map { (a, b) -> (top + (a - top).toLong() * room / span).toInt() to (top + (b - top).toLong() * room / span).toInt() }
        }
        for ((n, part) in parts.withIndex()) {
            val (y0, y1) = y[n]
            if (y1 - y0 < min) continue
            for (left in listOf(true, false)) {
                // A side whose two gestures do nothing has no handle there.
                val side = "edge" + (if (part.upper) "Top" else "Bot") + if (left) "Left" else "Right"
                if (p.edgeAct(side + "Up") == Prefs.ACT_NONE && p.edgeAct(side + "Down") == Prefs.ACT_NONE) continue
                val lp = WindowManager.LayoutParams(
                    (p.edgeWidth * d).toInt(), y1 - y0,
                    WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
                        WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                    PixelFormat.TRANSLUCENT,
                )
                lp.gravity = Gravity.TOP or if (left) Gravity.LEFT else Gravity.RIGHT
                lp.y = y0
                val v = Handle(this, left, part.upper)
                runCatching {
                    wm.addView(v, lp)
                    handles += v
                }
            }
        }
        DebugLog.log("edge", "handles=${handles.size} ime=${if (imeTop == Int.MAX_VALUE) "-" else imeTop} screen=$screenH")
    }

    private class Part(val on: Boolean, val from: Int, val to: Int, val upper: Boolean)

    /** While a part's place is being set, the handles follow it and are drawn for a moment even when hidden. */
    private val over = HashMap<Boolean, Pair<Int, Int>>()
    @Volatile private var previewUntil = 0L
    private val previewBuild = Runnable { rebuild() }
    private val previewEnd = Runnable {
        over.clear()
        for (h in handles) h.invalidate()
    }

    private var dot: View? = null
    private val dotTick = object : Runnable {
        var odd = false
        override fun run() {
            val v = dot ?: return
            odd = !odd
            v.setBackgroundColor(if (odd) 0x03000000 else 0x02000000)
            app.main.postDelayed(this, 100)
        }
    }

    /**
     * While a screen recording runs: a dot no one can see that changes ten times a second. A still screen sends no frames,
     * and the phone's encoder then shortens the pauses; with the dot the video keeps the real time.
     */
    fun frames(on: Boolean) {
        app.main.removeCallbacks(dotTick)
        dot?.let { runCatching { wm.removeView(it) } }
        dot = null
        if (!on) return
        val v = View(this).apply { setBackgroundColor(0x02000000) }
        val lp = WindowManager.LayoutParams(
            2, 2, WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE, PixelFormat.TRANSLUCENT,
        )
        lp.gravity = Gravity.TOP or Gravity.LEFT
        if (runCatching { wm.addView(v, lp) }.isSuccess) {
            dot = v
            app.main.post(dotTick)
        }
    }

    fun preview(upper: Boolean, from: Int, to: Int) {
        over[upper] = from to to
        previewUntil = SystemClock.uptimeMillis() + 2500
        app.main.removeCallbacks(previewBuild)
        app.main.post(previewBuild)
        app.main.removeCallbacks(previewEnd)
        app.main.postDelayed(previewEnd, 2600)
    }

    private fun WindowManager.currentBounds(): Rect =
        if (android.os.Build.VERSION.SDK_INT >= 30) maximumWindowMetrics.bounds
        else resources.displayMetrics.let { Rect(0, 0, it.widthPixels, it.heightPixels) }

    private inner class Handle(ctx: Context, val left: Boolean, val upper: Boolean) : View(ctx) {
        private val d = resources.displayMetrics.density
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x66FFFFFF }
        private var sx = 0f
        private var sy = 0f
        private var done = false

        override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
            systemGestureExclusionRects = listOf(Rect(0, 0, w, h))
        }

        override fun onDraw(c: Canvas) {
            val preview = SystemClock.uptimeMillis() < previewUntil
            if (!app.prefs.edgeVisible && !preview) return
            paint.color = if (preview) 0xDDFFFFFF.toInt() else 0x66FFFFFF
            val w = 3 * d
            val x = if (left) 0f else width - w
            c.drawRoundRect(x, 0f, x + w, height.toFloat(), w, w, paint)
        }

        /** With the arc on: -1 or 1 once the finger went far enough up or down; [ax] is where it was then. */
        private var armed = 0
        private var ax = 0f

        private fun fire(down: Boolean) {
            done = true
            performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
            val slot = "edge" + (if (upper) "Top" else "Bot") + (if (left) "Left" else "Right") + if (down) "Down" else "Up"
            Actions.run(this@SoulAccessibility, app.prefs.edgeAct(slot), slot)
        }

        @SuppressLint("ClickableViewAccessibility")
        override fun onTouchEvent(e: MotionEvent): Boolean {
            when (e.actionMasked) {
                MotionEvent.ACTION_CANCEL -> done = true
                MotionEvent.ACTION_UP -> if (!done && abs(e.rawX - sx) < 8 * d && abs(e.rawY - sy) < 8 * d) passTap(sx, sy)
                MotionEvent.ACTION_DOWN -> {
                    sx = e.rawX
                    sy = e.rawY
                    done = false
                    armed = 0
                }
                MotionEvent.ACTION_MOVE -> if (!done) {
                    val dx = e.rawX - sx
                    val dy = e.rawY - sy
                    val p = app.prefs
                    if (armed != 0) {
                        // With the arc, the swipe counts only once the finger curves into the screen after it.
                        val inward = if (left) e.rawX - ax else ax - e.rawX
                        if (inward >= ARC_IN * d) fire(armed > 0)
                    } else if (abs(dy) >= p.tEdgeSwipe * d && abs(dy) > 1.5f * abs(dx)) {
                        if (p.edgeArc) {
                            armed = if (dy > 0) 1 else -1
                            ax = e.rawX
                            performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                        } else fire(dy > 0)
                    } else if (abs(dx) >= 32 * d && abs(dx) > abs(dy) && (dx > 0) == left) {
                        // The handle covers the system's back area, so it gives "back" itself.
                        done = true
                        performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                        performGlobalAction(GLOBAL_ACTION_BACK)
                    }
                }
            }
            return true
        }
    }

    companion object {
        /** How far, in dp, the arc goes into the screen. */
        private const val ARC_IN = 28
        private val CLIP_CLOSE = listOf(
            "com.android.systemui:id/btn_close_behind_actions", "com.android.systemui:id/dismiss_button", "com.android.systemui:id/clipboard_dismiss",
        )
        private val HONOR_SIGNS = listOf(
            "com.android.systemui:id/snackbar_text", "com.android.systemui:id/snackbar_action_first",
            "com.android.systemui:id/snackbar_action_second", "com.android.systemui:id/btn_close_behind_actions",
        )
        private val CLIP_SIGNS = listOf(
            "com.android.systemui:id/clipboard_preview", "com.android.systemui:id/share_chip", "com.android.systemui:id/clipboard_ui",
        )

        /** What is only seen in the edit mode of a launcher. */
        private val EDITABLE = mapOf("com.hihonor.android.launcher" to listOf("hat_manage_text", "cellbutton_container"))

        /** What is only seen while a launcher shows its recent apps. */
        private val RECENTS = mapOf("com.hihonor.android.launcher" to listOf("clear_all_recents_image_button", "recents_bottom_area"))

        @Volatile var instance: SoulAccessibility? = null
            private set
    }
}
