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
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.os.Bundle
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.system.Os
import android.system.OsConstants
import android.util.Log
import com.bellatrixos.R
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.concurrent.thread

/**
 * Holds the MediaProjection the user agreed to and mirrors the phone's screen
 * through a hardware H.264 encoder (MediaCodec) into a FIFO in the guest's
 * runtime dir (`screen.fifo`), one packet per output buffer: a 20-byte
 * little-endian header (width, height, sequence, byte count), then the
 * Annex B bytes. A guest (Altair's Go Live) reads it as its screen capture
 * source and sends its bitrate/keyframe requests back through
 * `screen-ctrl.txt`. Started by [ScreenPermissionActivity] once the user
 * says yes; stopped when the guest removes `screen-share.request`
 * (the bridge in AudioBridge watches for that) or from the notification.
 *
 * Privacy, stated plainly because screen capture rightly worries people:
 * capture exists only between the user's grant of Android's recording
 * prompt and the guest withdrawing its request (or the user stopping the
 * projection from the system UI or the notification's Stop action);
 * packets go to the local FIFO in the shared guest runtime dir — readable
 * by any Linux process there (mode 0666), so "that guest" means the guest
 * side as a whole, not one verified app; Bellatrix cannot tell which
 * guest wrote the request. Bellatrix itself keeps no copy and has no
 * network path for the packets; it writes only the FIFO (if mkfifo fails,
 * the writer falls back to a regular file at the same path) and text
 * status files. Screen capture needs API 29+; below that this service
 * stops itself immediately. System audio (with the microphone permission)
 * travels the same way in `screen-audio.fifo`.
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

    /**
     * Mirrors the screen into a hardware H.264 encoder (MediaCodec) and
     * writes its Annex B packets to `screen.fifo`, one packet per header:
     * the same 20-byte little-endian header as the raw frames had (the
     * encoder's width/height now), then the compressed bytes. The guest
     * forwards them as its Go Live video; bitrate changes and keyframe
     * requests come back through `screen-ctrl.txt` ("bitrate=<bps>" /
     * "keyframe=<seq>" lines), polled here between output buffers.
     * The request file's content is "<bitrate>@<fps>" from the guest.
     */
    private fun capture(projection: MediaProjection) {
        val metrics = resources.displayMetrics
        val width = metrics.widthPixels
        val height = metrics.heightPixels
        val fifo = File(filesDir, "xdg/screen.fifo")
        val requestFile = File(filesDir, "xdg/screen-share.request")
        val ctrlFile = File(filesDir, "xdg/screen-ctrl.txt")
        var bitrate = 2_500_000
        var fps = 30
        var cpuMode = false
        var reqW = 0
        var reqH = 0
        try {
            val parts = requestFile.readText().trim().split("@")
            parts.getOrNull(0)?.toIntOrNull()?.let { if (it in 250_000..20_000_000) bitrate = it }
            parts.getOrNull(1)?.toIntOrNull()?.let { if (it in 1..240) fps = it }
            cpuMode = parts.getOrNull(2)?.trim() == "cpu"
            parts.getOrNull(3)?.trim()?.split("x")?.let { dims ->
                if (dims.size == 2) {
                    reqW = dims[0].trim().toIntOrNull() ?: 0
                    reqH = dims[1].trim().toIntOrNull() ?: 0
                }
            }
        } catch (_: Exception) {
        }
        if (cpuMode) {
            captureRaw(projection, reqW, reqH)
            return
        }
        var codec: MediaCodec? = null
        var surface: android.view.Surface? = null
        var failure: String? = null
        try {
            // Encode at the guest's announced (scaled) size with
            // AUTO_MIRROR — the combination the official Discord mobile
            // client uses: its ScreenCapturer scales the panel size down
            // to the requested max dimension (mod-16) and WebRTC creates
            // the mirrored virtual display at that scaled size. Panel-size
            // encoding (the previous release) fails outright on encoders
            // that top out below a tall phone panel, before a single
            // packet is written; guest size without AUTO_MIRROR (the
            // release before that) captures a private black display on
            // Android 14+. The guest's bitrate was computed for this size,
            // so it is used as-is.
            fun closestMod16(n: Int): Int {
                var v = n
                val r = v % 16
                if (r >= 8) v += 16
                return (v - v % 16).coerceAtLeast(16)
            }
            val encW: Int
            val encH: Int
            if (reqW >= 32 && reqH >= 32) {
                encW = closestMod16(reqW)
                encH = closestMod16(reqH)
            } else {
                val scale = minOf(1f, 1920f / maxOf(width, height))
                encW = closestMod16((width * scale).toInt())
                encH = closestMod16((height * scale).toInt())
            }
            status("configuring ${encW}x${encH}@$fps")
            val encoder = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
            codec = encoder
            fun makeFormat(profile: Int?, level: Int?): MediaFormat =
                MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, encW, encH).apply {
                    setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
                    setInteger(MediaFormat.KEY_BIT_RATE, bitrate)
                    setInteger(MediaFormat.KEY_FRAME_RATE, fps)
                    setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 5)
                    if (profile != null) setInteger(MediaFormat.KEY_PROFILE, profile)
                    if (level != null) setInteger(MediaFormat.KEY_LEVEL, level)
                }
            val attempts =
                listOf<Pair<Int?, Int?>>(
                    MediaCodecInfo.CodecProfileLevel.AVCProfileHigh to MediaCodecInfo.CodecProfileLevel.AVCLevel5,
                    MediaCodecInfo.CodecProfileLevel.AVCProfileBaseline to null,
                    null to null,
                )
            var configured = false
            var lastError: Exception? = null
            for ((profile, level) in attempts) {
                try {
                    encoder.configure(makeFormat(profile, level), null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
                    configured = true
                    break
                } catch (e: Exception) {
                    lastError = e
                    Log.w(TAG, "configure profile=$profile level=$level failed: $e")
                    runCatching { encoder.reset() }
                }
            }
            if (!configured) throw lastError ?: IllegalStateException("no encoder configuration worked")
            surface = encoder.createInputSurface()
            encoder.start()
            display =
                projection.createVirtualDisplay(
                    "bellatrix-screen-share",
                    encW,
                    encH,
                    metrics.densityDpi,
                    DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                    surface,
                    null,
                    null,
                )
            status("display ok ${encW}x${encH}@$fps, opening fifo")
            ensureFifo(fifo)
            // Opening the FIFO blocks until the guest starts reading.
            FileOutputStream(fifo).use { out ->
                val header = ByteBuffer.allocate(20).order(ByteOrder.LITTLE_ENDIAN)
                val info = MediaCodec.BufferInfo()
                var seq = 0L
                var announced = false
                var lastKey = -1L
                var lastBitrate = bitrate
                while (capturing) {
                    if (!requestFile.exists()) break
                    try {
                        for (line in ctrlFile.readText().lines()) {
                            val (key, value) = line.split("=", limit = 2)
                            when (key.trim()) {
                                "keyframe" -> {
                                    val n = value.trim().toLongOrNull() ?: continue
                                    if (n != lastKey) {
                                        lastKey = n
                                        encoder.setParameters(Bundle().apply { putInt(MediaCodec.PARAMETER_KEY_REQUEST_SYNC_FRAME, 0) })
                                    }
                                }
                                "bitrate" -> {
                                    val b = value.trim().toIntOrNull() ?: continue
                                    if (b in 250_000..20_000_000 && kotlin.math.abs(b - lastBitrate) > lastBitrate / 10) {
                                        lastBitrate = b
                                        encoder.setParameters(Bundle().apply { putInt("video-bitrate", b) })
                                    }
                                }
                            }
                        }
                    } catch (_: Exception) {
                    }
                    val index = encoder.dequeueOutputBuffer(info, 10_000)
                    if (index < 0) continue
                    val buffer = encoder.getOutputBuffer(index)
                    if (buffer == null) {
                        encoder.releaseOutputBuffer(index, false)
                        continue
                    }
                    try {
                        val bytes = ByteArray(info.size)
                        buffer.position(info.offset)
                        buffer.get(bytes)
                        header.clear()
                        header.putInt(encW)
                        header.putInt(encH)
                        header.putLong(++seq)
                        header.putInt(bytes.size)
                        out.write(header.array())
                        out.write(bytes)
                        out.flush()
                        if (!announced) {
                            announced = true
                            status("recording ${encW}x${encH}@$fps")
                        }
                    } finally {
                        encoder.releaseOutputBuffer(index, false)
                    }
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "screen capture failed", e)
            failure = e.message
        } finally {
            display?.release()
            display = null
            runCatching { codec?.stop() }
            codec?.release()
            codec = null
            surface?.release()
            surface = null
            status(failure?.let { "failed: $it" } ?: "idle")
            stopSelf()
        }
    }

    /**
     * The CPU-encode variant of [capture]: mirrors into an ImageReader and
     * writes packed RGBA packets (the same 20-byte header, scaled to the
     * guest's requested size) for the guest to encode itself. Used when the
     * guest asks for the CPU encoder in its request ("<bitrate>@<fps>@cpu@<w>x<h>").
     */
    private fun captureRaw(projection: MediaProjection, reqW: Int, reqH: Int) {
        val metrics = resources.displayMetrics
        val width = metrics.widthPixels
        val height = metrics.heightPixels
        val fifo = File(filesDir, "xdg/screen.fifo")
        val requestFile = File(filesDir, "xdg/screen-share.request")
        var failure: String? = null
        try {
            val scale = minOf(1f, 1920f / width, 1080f / height)
            val wantW = if (reqW in 2..4096) reqW else (width * scale).toInt() and 1.inv()
            val wantH = if (reqH in 2..4096) reqH else (height * scale).toInt() and 1.inv()
            val r = ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, 2)
            reader = r
            // AUTO_MIRROR, like the encoder path: without it the virtual
            // display is private on Android 14+ and captures black instead
            // of mirroring the default display into the ImageReader.
            display =
                projection.createVirtualDisplay(
                    "bellatrix-screen-share-raw",
                    width,
                    height,
                    metrics.densityDpi,
                    DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                    r.surface,
                    null,
                    null,
                )
            ensureFifo(fifo)
            FileOutputStream(fifo).use { out ->
                val header = ByteBuffer.allocate(20).order(ByteOrder.LITTLE_ENDIAN)
                var seq = 0L
                var lastWrite = 0L
                var source: Bitmap? = null
                var scaled: Bitmap? = null
                while (capturing) {
                    if (!requestFile.exists()) break
                    val image = r.acquireLatestImage()
                    if (image == null) {
                        Thread.sleep(5)
                        continue
                    }
                    try {
                        val now = System.currentTimeMillis()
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
                        val outW: Int
                        val outH: Int
                        val outBytes: ByteArray
                        if (wantW != width || wantH != height) {
                            var src = source
                            if (src == null || src.width != width || src.height != height) {
                                src?.recycle()
                                src = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
                                source = src
                            }
                            src.copyPixelsFromBuffer(ByteBuffer.wrap(packedFull))
                            val next =
                                if (scaled == null || scaled.width != wantW || scaled.height != wantH) {
                                    Bitmap.createScaledBitmap(src, wantW, wantH, true)
                                } else {
                                    scaled
                                }
                            if (next !== scaled) {
                                scaled?.recycle()
                                scaled = next
                            }
                            outBytes = ByteArray(wantW * wantH * 4)
                            next.copyPixelsToBuffer(ByteBuffer.wrap(outBytes))
                            outW = wantW
                            outH = wantH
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
            Log.w(TAG, "raw screen capture failed", e)
            failure = e.message
        } finally {
            display?.release()
            display = null
            status(failure?.let { "failed: $it" } ?: "idle")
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
            val audioFifo = File(filesDir, "xdg/screen-audio.fifo")
            ensureFifo(audioFifo)
            // Opening the FIFO blocks until the guest starts reading.
            FileOutputStream(audioFifo).use { out ->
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

    /**
     * Makes sure [file] is a FIFO: FileOutputStream on a missing path creates
     * a regular file, which the guest reader sees as instant EOF. A stale
     * regular file from an older run is replaced.
     */
    private fun ensureFifo(file: File) {
        try {
            if (file.exists()) {
                val mode = Os.stat(file.path).st_mode
                if (mode and OsConstants.S_IFMT == OsConstants.S_IFIFO) return
                file.delete()
            }
            Os.mkfifo(file.path, 438) // 0666
        } catch (e: Exception) {
            Log.w(TAG, "couldn't create ${file.name}: $e")
        }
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
