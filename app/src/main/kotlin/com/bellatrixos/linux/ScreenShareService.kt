package com.bellatrixos.linux

import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioPlaybackCaptureConfiguration
import android.media.AudioRecord
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.util.Log
import com.bellatrixos.R
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.concurrent.thread

/**
 * Holds the MediaProjection the user agreed to and mirrors the phone's screen
 * into a FIFO in the guest's runtime dir (`screen.fifo`), one packet per
 * frame: a 20-byte little-endian header (width, height, sequence, byte
 * count) then packed RGBA8888 rows. A guest (Altair's Go Live) reads it as
 * its screen capture source. Started by [ScreenPermissionActivity] once the
 * user says yes; stopped when the guest removes `screen-share.request`
 * (the bridge in AudioBridge watches for that) or from the notification.
 */
class ScreenShareService : Service() {
    private var projection: MediaProjection? = null
    private var callback: MediaProjection.Callback? = null
    private var display: VirtualDisplay? = null
    private var reader: ImageReader? = null
    @Volatile private var recorder: AudioRecord? = null
    @Volatile private var capturing = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        instance = this
    }

    override fun onStartCommand(
        intent: Intent?,
        flags: Int,
        startId: Int,
    ): Int {
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (Build.VERSION.SDK_INT < 29) {
            stopSelf()
            return START_NOT_STICKY
        }
        val code = intent?.getIntExtra(EXTRA_CODE, Activity.RESULT_CANCELED) ?: Activity.RESULT_CANCELED
        val data =
            if (Build.VERSION.SDK_INT >= 33) {
                intent?.getParcelableExtra(EXTRA_DATA, Intent::class.java)
            } else {
                @Suppress("DEPRECATION")
                intent?.getParcelableExtra(EXTRA_DATA)
            }
        if (code != Activity.RESULT_OK || data == null) {
            stopSelf()
            return START_NOT_STICKY
        }
        // The type goes first: getMediaProjection throws on Android 14+ unless the service already runs with it.
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(NOTIFICATION_ID, notification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
        } else {
            @Suppress("DEPRECATION")
            startForeground(NOTIFICATION_ID, notification())
        }
        release()
        val p =
            try {
                getSystemService(MediaProjectionManager::class.java).getMediaProjection(code, data)
            } catch (e: SecurityException) {
                Log.w(TAG, "no projection: ${e.message}")
                null
            }
        if (p == null) {
            stopSelf()
            return START_NOT_STICKY
        }
        projection = p
        callback =
            object : MediaProjection.Callback() {
                override fun onStop() {
                    stopSelf()
                }
            }.also { p.registerCallback(it, Handler(Looper.getMainLooper())) }
        capturing = true
        status("recording")
        thread(name = "screen-share", isDaemon = true) { capture(p) }
        if (checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) == android.content.pm.PackageManager.PERMISSION_GRANTED) {
            thread(name = "screen-share-audio", isDaemon = true) { captureAudio(p) }
        }
        return START_NOT_STICKY
    }

    private fun capture(projection: MediaProjection) {
        val metrics = resources.displayMetrics
        val width = metrics.widthPixels
        val height = metrics.heightPixels
        val fifo = File(filesDir, "xdg/screen.fifo")
        try {
            val r = ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, 2)
            reader = r
            display =
                projection.createVirtualDisplay(
                    "bellatrix-screen-share",
                    width,
                    height,
                    metrics.densityDpi,
                    DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                    r.surface,
                    null,
                    null,
                )
            // Opening the FIFO blocks until the guest starts reading.
            FileOutputStream(fifo).use { out ->
                val header = ByteBuffer.allocate(20).order(ByteOrder.LITTLE_ENDIAN)
                var seq = 0L
                var lastWrite = 0L
                var source: Bitmap? = null
                var scaled: Bitmap? = null
                while (capturing) {
                    if (!File(filesDir, "xdg/screen-share.request").exists()) break
                    val image = r.acquireLatestImage()
                    if (image == null) {
                        Thread.sleep(5)
                        continue
                    }
                    try {
                        val now = System.currentTimeMillis()
                        // At most 125 fps into the FIFO (the display's own refresh usually caps it first).
                        if (now - lastWrite < 8) continue
                        lastWrite = now
                        val plane = image.planes[0]
                        val buffer: ByteBuffer = plane.buffer
                        val rowStride = plane.rowStride
                        val pixelStride = plane.pixelStride
                        val rowBytes = width * pixelStride
                        val packedFull = ByteArray(rowBytes * height)
                        val clone = buffer.duplicate()
                        for (y in 0 until height) {
                            clone.position(y * rowStride)
                            clone.get(packedFull, y * rowBytes, rowBytes)
                        }
                        // A full-size screen at refresh rate is several hundred MB/s
                        // through a FIFO; scale to at most 1080p tall / 1920 wide first
                        // (the guest encodes to its chosen quality anyway).
                        val scale = minOf(1f, 1920f / width, 1080f / height)
                        val outW: Int
                        val outH: Int
                        val outBytes: ByteArray
                        if (scale < 1f) {
                            val tw = (width * scale).toInt().coerceAtLeast(2)
                            val th = (height * scale).toInt().coerceAtLeast(2)
                            var src = source
                            if (src == null || src.width != width || src.height != height) {
                                src?.recycle()
                                src = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
                                source = src
                            }
                            src.copyPixelsFromBuffer(ByteBuffer.wrap(packedFull))
                            val next =
                                if (scaled == null || scaled.width != tw || scaled.height != th) {
                                    Bitmap.createScaledBitmap(src, tw, th, true)
                                } else {
                                    scaled
                                }
                            if (next !== scaled) {
                                scaled?.recycle()
                                scaled = next
                            }
                            outBytes = ByteArray(tw * th * 4)
                            next.copyPixelsToBuffer(ByteBuffer.wrap(outBytes))
                            outW = tw
                            outH = th
                        } else {
                            outW = width
                            outH = height
                            outBytes = packedFull
                        }
                        header.clear()
                        header.putInt(outW)
                        header.putInt(outH)
                        header.putLong(++seq)
                        header.putInt(outBytes.size)
                        out.write(header.array())
                        out.write(outBytes)
                        out.flush()
                    } finally {
                        image.close()
                    }
                }
                scaled?.recycle()
                source?.recycle()
            }
        } catch (e: Exception) {
            Log.w(TAG, "screen capture failed", e)
        } finally {
            status("idle")
            stopSelf()
        }
    }

    /**
     * The screen's system audio (games, video players) as s16le stereo 48 kHz
     * into `screen-audio.fifo`, 20 ms a write. Playback capture off the same
     * projection, like the widgets' spectrum capture; without the microphone
     * permission (checked by the caller) there is no audio track at all.
     */
    @SuppressLint("MissingPermission")
    private fun captureAudio(projection: MediaProjection) {
        val rec = openAudio(projection) ?: return
        recorder = rec
        try {
            // Opening the FIFO blocks until the guest starts reading.
            FileOutputStream(File(filesDir, "xdg/screen-audio.fifo")).use { out ->
                rec.startRecording()
                val shorts = ShortArray(1920)
                val bytes = ByteArray(3840)
                while (capturing) {
                    if (!File(filesDir, "xdg/screen-share.request").exists()) break
                    val n = rec.read(shorts, 0, shorts.size)
                    if (n <= 0) break
                    val buffer = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
                    buffer.asShortBuffer().put(shorts, 0, n)
                    out.write(bytes, 0, n * 2)
                    out.flush()
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "screen audio capture failed", e)
        } finally {
            runCatching { rec.stop() }
            rec.release()
            if (recorder === rec) recorder = null
        }
    }

    @SuppressLint("MissingPermission")
    private fun openAudio(projection: MediaProjection): AudioRecord? {
        val config =
            AudioPlaybackCaptureConfiguration
                .Builder(projection)
                .addMatchingUsage(AudioAttributes.USAGE_MEDIA)
                .addMatchingUsage(AudioAttributes.USAGE_GAME)
                .addMatchingUsage(AudioAttributes.USAGE_UNKNOWN)
                .build()
        val rate = 48_000
        val min = AudioRecord.getMinBufferSize(rate, AudioFormat.CHANNEL_IN_STEREO, AudioFormat.ENCODING_PCM_16BIT)
        if (min <= 0) return null
        val rec =
            runCatching {
                AudioRecord
                    .Builder()
                    .setAudioPlaybackCaptureConfig(config)
                    .setAudioFormat(
                        AudioFormat
                            .Builder()
                            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                            .setSampleRate(rate)
                            .setChannelMask(AudioFormat.CHANNEL_IN_STEREO)
                            .build(),
                    ).setBufferSizeInBytes(maxOf(min, 16 * 1024) * 2)
                    .build()
            }.getOrNull() ?: return null
        if (rec.state == AudioRecord.STATE_INITIALIZED) return rec
        rec.release()
        return null
    }

    private fun status(text: String) {
        runCatching { File(filesDir, "xdg/screen-status.txt").writeText("screen: $text\n") }
    }

    private fun release() {
        capturing = false
        recorder?.let {
            runCatching { it.stop() }
            it.release()
        }
        recorder = null
        display?.release()
        display = null
        reader?.close()
        reader = null
        callback?.let { projection?.unregisterCallback(it) }
        callback = null
        projection?.stop()
        projection = null
    }

    override fun onDestroy() {
        if (instance === this) instance = null
        release()
        super.onDestroy()
    }

    private fun notification(): Notification {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL, "Screen sharing", NotificationManager.IMPORTANCE_LOW))
        val stop =
            PendingIntent.getService(
                this,
                0,
                Intent(this, ScreenShareService::class.java).setAction(ACTION_STOP),
                PendingIntent.FLAG_IMMUTABLE,
            )
        return Notification
            .Builder(this, CHANNEL)
            .setContentTitle("Sharing your screen with a guest app")
            .setSmallIcon(R.drawable.ic_notification)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .addAction(Notification.Action.Builder(null, "Stop", stop).build())
            .build()
    }

    companion object {
        private const val TAG = "screen-share"
        private const val CHANNEL = "screen-share"
        private const val NOTIFICATION_ID = 7
        const val EXTRA_CODE = "code"
        const val EXTRA_DATA = "data"
        const val ACTION_STOP = "com.bellatrixos.linux.STOP_SCREEN_SHARE"

        /** The running service, for stopping it when the guest ends the share. */
        @Volatile
        var instance: ScreenShareService? = null
    }
}
