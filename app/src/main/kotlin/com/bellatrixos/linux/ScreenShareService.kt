package com.bellatrixos.linux

import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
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
                while (capturing) {
                    if (!File(filesDir, "xdg/screen-share.request").exists()) break
                    val image = r.acquireLatestImage()
                    if (image == null) {
                        Thread.sleep(10)
                        continue
                    }
                    try {
                        val now = System.currentTimeMillis()
                        if (now - lastWrite < 50) continue
                        lastWrite = now
                        val plane = image.planes[0]
                        val buffer: ByteBuffer = plane.buffer
                        val rowStride = plane.rowStride
                        val pixelStride = plane.pixelStride
                        val rowBytes = width * pixelStride
                        val packed = ByteArray(rowBytes * height)
                        val clone = buffer.duplicate()
                        for (y in 0 until height) {
                            clone.position(y * rowStride)
                            clone.get(packed, y * rowBytes, rowBytes)
                        }
                        header.clear()
                        header.putInt(width)
                        header.putInt(height)
                        header.putLong(++seq)
                        header.putInt(packed.size)
                        out.write(header.array())
                        out.write(packed)
                        out.flush()
                    } finally {
                        image.close()
                    }
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "screen capture failed", e)
        } finally {
            status("idle")
            stopSelf()
        }
    }

    private fun status(text: String) {
        runCatching { File(filesDir, "xdg/screen-status.txt").writeText("screen: $text\n") }
    }

    private fun release() {
        capturing = false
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
