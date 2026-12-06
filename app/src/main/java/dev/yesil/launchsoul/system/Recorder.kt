package dev.yesil.launchsoul.system

import android.Manifest
import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.MediaCodecList
import android.media.MediaFormat
import android.media.MediaRecorder
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.IBinder
import android.os.ParcelFileDescriptor
import android.provider.MediaStore
import android.view.WindowManager
import android.widget.Toast
import dev.yesil.launchsoul.R
import dev.yesil.launchsoul.app
import dev.yesil.launchsoul.tx

/**
 * The screen and sound recording actions. For the screen Android asks every time, in its own dialog; the sound needs
 * the microphone permission once. The recording runs in [RecService] until the same action is run again (during the
 * countdown this cancels it), Stop is tapped in its notification, or the system ends the sharing.
 * The video, without sound, goes to Movies/Screen recordings, the sound to Recordings. Without the accessibility
 * service a still screen gives a video shorter than the real time, see [SoulAccessibility.frames].
 */
object Recorder {
    /** Starts a recording after [delay] seconds, or stops the one that is running. [say]: count the seconds down in toasts. */
    fun toggle(ctx: Context, delay: Int, say: Boolean, audio: Boolean) {
        if (RecService.running) {
            ctx.startService(Intent(ctx, RecService::class.java).setAction(RecService.STOP))
            return
        }
        // Also for the sound: a recording with the microphone may only start while the app is in front.
        Actions.start(ctx, Intent(ctx, RecAsk::class.java).putExtra("delay", delay).putExtra("say", say).putExtra("audio", audio))
    }
}

/** An invisible screen that only asks the system (to record the screen, or for the microphone) and starts [RecService]. */
class RecAsk : Activity() {
    private val audio get() = intent.getBooleanExtra("audio", false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState != null) return
        if (!audio) {
            @Suppress("DEPRECATION")
            startActivityForResult(getSystemService(MediaProjectionManager::class.java).createScreenCaptureIntent(), 1)
        } else if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            go(null, 0)
            finish()
        } else requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 2)
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED) go(null, 0)
        else Toast.makeText(this, tx(R.string.no_mic), Toast.LENGTH_LONG).show()
        finish()
    }

    private fun go(data: Intent?, code: Int) = startForegroundService(
        Intent(this, RecService::class.java).putExtra("code", code).putExtra("data", data).putExtra("audio", audio)
            .putExtra("delay", intent.getIntExtra("delay", 0)).putExtra("say", intent.getBooleanExtra("say", false)),
    )

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        @Suppress("DEPRECATION")
        super.onActivityResult(requestCode, resultCode, data)
        if (resultCode == RESULT_OK && data != null) go(data, resultCode)
        finish()
    }
}

class RecService : Service() {
    private var projection: MediaProjection? = null
    private var display: VirtualDisplay? = null
    private var recorder: MediaRecorder? = null
    private var file: ParcelFileDescriptor? = null
    private var uri: Uri? = null
    private var toast: Toast? = null
    private var audio = false
    private var say = false
    private val steps = ArrayList<Runnable>()

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == STOP) {
            // Run again before the recording began: it is cancelled.
            if (running && recorder == null) Toast.makeText(this, tx(R.string.record_cancelled), Toast.LENGTH_SHORT).show()
            finish()
            return START_NOT_STICKY
        }
        if (running || intent == null) return START_NOT_STICKY
        audio = intent.getBooleanExtra("audio", false)
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CH, tx(R.string.ch_record), NotificationManager.IMPORTANCE_LOW))
        val stop = PendingIntent.getService(this, 0, Intent(this, RecService::class.java).setAction(STOP), PendingIntent.FLAG_IMMUTABLE)
        val n = Notification.Builder(this, CH).setSmallIcon(R.drawable.ic_rec).setContentTitle(tx(if (audio) R.string.recording_audio else R.string.recording))
            .setContentText(tx(R.string.recording_sub)).setOngoing(true).setContentIntent(stop)
            .addAction(Notification.Action.Builder(null, tx(R.string.stop_word), stop).build()).build()
        val type = when {
            !audio -> ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
            Build.VERSION.SDK_INT >= 30 -> ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
            else -> 0
        }
        try {
            startForeground(ID, n, type)
        } catch (e: Exception) {
            DebugLog.log("rec", "foreground failed ${e.javaClass.simpleName}")
            Toast.makeText(this, tx(R.string.record_failed), Toast.LENGTH_SHORT).show()
            stopSelf()
            return START_NOT_STICKY
        }
        running = true
        val delay = intent.getIntExtra("delay", 0)
        say = intent.getBooleanExtra("say", false)
        if (audio) {
            countdown(delay, say, 0) { beginAudio() }
            return START_NOT_STICKY
        }
        @Suppress("DEPRECATION")
        val data = intent.getParcelableExtra<Intent>("data")
        val p = data?.let { runCatching { getSystemService(MediaProjectionManager::class.java).getMediaProjection(intent.getIntExtra("code", 0), it) }.getOrNull() }
        if (p == null) {
            fail()
            return START_NOT_STICKY
        }
        projection = p
        p.registerCallback(object : MediaProjection.Callback() {
            override fun onStop() = finish()
        }, app.main)
        // The system's dialog closes first, so it is not in the video.
        countdown(delay, say, 400) { begin() }
        return START_NOT_STICKY
    }

    /** "Recording in 3 s…" each second when [say]; the same action run again meanwhile cancels. */
    private fun countdown(delay: Int, say: Boolean, wait: Long, go: () -> Unit) {
        if (delay == 0) return later(wait, go)
        for (i in delay downTo 1) later(wait + (delay - i) * 1000L) { if (say) show(tx(R.string.record_in, i)) }
        later(wait + delay * 1000L) {
            toast?.cancel()
            // The last note is gone before the first frame.
            later(150, go)
        }
    }

    private fun beginAudio() {
        try {
            val name = "Sound_" + java.text.SimpleDateFormat("yyyyMMdd_HHmmss", java.util.Locale.US).format(java.util.Date()) + ".m4a"
            val values = ContentValues().apply {
                put(MediaStore.Audio.Media.DISPLAY_NAME, name)
                put(MediaStore.Audio.Media.MIME_TYPE, "audio/mp4")
                put(MediaStore.Audio.Media.RELATIVE_PATH, if (Build.VERSION.SDK_INT >= 31) "Recordings" else "Music/Recordings")
                put(MediaStore.Audio.Media.IS_PENDING, 1)
            }
            val u = contentResolver.insert(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, values) ?: return fail()
            uri = u
            val fd = contentResolver.openFileDescriptor(u, "w") ?: return fail()
            file = fd
            @Suppress("DEPRECATION")
            val r = if (Build.VERSION.SDK_INT >= 31) MediaRecorder(this) else MediaRecorder()
            r.setAudioSource(MediaRecorder.AudioSource.MIC)
            r.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            r.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
            r.setAudioSamplingRate(44100)
            r.setAudioEncodingBitRate(128_000)
            r.setOutputFile(fd.fileDescriptor)
            r.prepare()
            recorder = r
            r.start()
            DebugLog.log("rec", "audio start")
            // The screen recording says nothing here, as the note would be in the video.
            if (say) Toast.makeText(this, tx(R.string.audio_started), Toast.LENGTH_SHORT).show()
        } catch (e: Exception) {
            DebugLog.log("rec", "audio failed ${e.javaClass.simpleName}")
            fail()
        }
    }

    private fun later(ms: Long, r: () -> Unit) {
        val run = Runnable(r)
        steps += run
        app.main.postDelayed(run, ms)
    }

    private fun show(s: String) {
        toast?.cancel()
        toast = Toast.makeText(this, s, Toast.LENGTH_SHORT).also { it.show() }
    }

    private fun begin() {
        val p = projection ?: return
        try {
            val dm = resources.displayMetrics
            val (w, h) = if (Build.VERSION.SDK_INT >= 30) getSystemService(WindowManager::class.java).maximumWindowMetrics.bounds.let { fit(it.width(), it.height()) }
            else android.util.DisplayMetrics().also {
                @Suppress("DEPRECATION")
                getSystemService(DisplayManager::class.java).getDisplay(android.view.Display.DEFAULT_DISPLAY).getRealMetrics(it)
            }.let { fit(it.widthPixels, it.heightPixels) }
            val values = ContentValues().apply {
                put(MediaStore.Video.Media.DISPLAY_NAME, "Screen_" + java.text.SimpleDateFormat("yyyyMMdd_HHmmss", java.util.Locale.US).format(java.util.Date()) + ".mp4")
                put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
                put(MediaStore.Video.Media.RELATIVE_PATH, "Movies/Screen recordings")
                put(MediaStore.Video.Media.IS_PENDING, 1)
            }
            val u = contentResolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values) ?: return fail()
            uri = u
            val fd = contentResolver.openFileDescriptor(u, "w") ?: return fail()
            file = fd
            @Suppress("DEPRECATION")
            val r = if (Build.VERSION.SDK_INT >= 31) MediaRecorder(this) else MediaRecorder()
            r.setVideoSource(MediaRecorder.VideoSource.SURFACE)
            r.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            r.setVideoEncoder(MediaRecorder.VideoEncoder.H264)
            r.setVideoSize(w, h)
            r.setVideoFrameRate(30)
            r.setVideoEncodingBitRate((w * h * 30 * 0.15).toInt().coerceIn(2_000_000, 16_000_000))
            r.setOutputFile(fd.fileDescriptor)
            r.prepare()
            recorder = r
            display = p.createVirtualDisplay("LaunchSoulRecording", w, h, dm.densityDpi, DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, r.surface, null, null)
            r.start()
            SoulAccessibility.instance?.frames(true)
            DebugLog.log("rec", "start ${w}x$h")
        } catch (e: Exception) {
            DebugLog.log("rec", "start failed ${e.javaClass.simpleName}")
            fail()
        }
    }

    /** The largest size the phone's H.264 encoder takes, with the screen's shape. */
    private fun fit(w0: Int, h0: Int): Pair<Int, Int> {
        val caps = MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos
            .firstOrNull { it.isEncoder && MediaFormat.MIMETYPE_VIDEO_AVC in it.supportedTypes }
            ?.getCapabilitiesForType(MediaFormat.MIMETYPE_VIDEO_AVC)?.videoCapabilities
        var scale = 1.0
        while (true) {
            // The screen's own size when it is taken, otherwise even multiples of 16 a little smaller.
            val w = if (scale == 1.0) w0 and 1.inv() else ((w0 * scale).toInt() / 16) * 16
            val h = if (scale == 1.0) h0 and 1.inv() else ((h0 * scale).toInt() / 16) * 16
            if (caps == null || caps.isSizeSupported(w, h) || scale < 0.3) return w to h
            scale -= 0.1
        }
    }

    private fun fail() {
        Toast.makeText(this, tx(R.string.record_failed), Toast.LENGTH_SHORT).show()
        uri?.let { runCatching { contentResolver.delete(it, null, null) } }
        uri = null
        finish()
    }

    private var ending = false

    /** A moment later, so the last frame is from the time the recording was stopped; see [SoulAccessibility.frames]. */
    private fun finish() {
        if (!running || ending) return
        if (recorder == null || audio) return end()
        ending = true
        app.main.postDelayed({ end() }, 150)
    }

    private fun end() {
        if (!running) return
        running = false
        ending = false
        SoulAccessibility.instance?.frames(false)
        for (s in steps) app.main.removeCallbacks(s)
        steps.clear()
        toast?.cancel()
        var ok = false
        recorder?.let { r -> ok = runCatching { r.stop() }.isSuccess; r.release() }
        recorder = null
        display?.release()
        display = null
        runCatching { file?.close() }
        file = null
        val p = projection
        projection = null
        runCatching { p?.stop() }
        val u = uri
        uri = null
        if (u != null) {
            if (ok) {
                contentResolver.update(u, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
                saved(u)
            } else runCatching { contentResolver.delete(u, null, null) }
        }
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    /** Says the recording was saved; the notification opens it. */
    private fun saved(u: Uri) {
        val title = tx(if (audio) R.string.audio_saved else R.string.record_saved)
        // The name the phone gave the file, which may differ from the one asked for.
        val name = runCatching {
            contentResolver.query(u, arrayOf(MediaStore.MediaColumns.DISPLAY_NAME), null, null, null)?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
        }.getOrNull() ?: ""
        Toast.makeText(this, if (name.isEmpty()) title else "$title\n$name", Toast.LENGTH_LONG).show()
        val open = PendingIntent.getActivity(
            this, 1, Intent(Intent.ACTION_VIEW).setDataAndType(u, if (audio) "audio/mp4" else "video/mp4").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION),
            PendingIntent.FLAG_IMMUTABLE,
        )
        getSystemService(NotificationManager::class.java).notify(
            ID + 1,
            Notification.Builder(this, CH).setSmallIcon(R.drawable.ic_rec).setContentTitle(title)
                .setContentText(tx(if (audio) R.string.audio_open else R.string.record_open, name)).setContentIntent(open).setAutoCancel(true).build(),
        )
    }

    override fun onDestroy() {
        end()
        super.onDestroy()
    }

    companion object {
        const val STOP = "stop"
        private const val CH = "record"
        private const val ID = 7301
        @Volatile var running = false
    }
}
