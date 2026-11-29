package com.bellatrixos.app_browser.files

import android.Manifest
import android.app.DownloadManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.util.Base64
import android.util.Log
import android.view.View
import android.webkit.MimeTypeMap
import android.webkit.URLUtil
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import com.bellatrixos.R
import com.bellatrixos.app_browser.widgets.dialogs.UIDownloads
import com.bellatrixos.app_browser.widgets.dialogs.ChromeDownloadCard
import org.mozilla.geckoview.WebResponse
import java.io.File
import java.io.FileInputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/**
 * Unduhan berkas dari halaman: respons yang diserahkan mesin Firefox ([handle]) dan alamat dari menu tekan-tahan ([saveUrl]).
 *
 * Every download is written to a temporary file first, then moved into the public Downloads folder through MediaStore
 * (no storage permission needed, works under scoped storage) with the plain File API as a second try and Android's
 * DownloadManager as the last one. Whatever happens, the person is told: the browser's popup, a toast and a system
 * notification. Errors are logged under the tag "Downloader" instead of being swallowed.
 */
object Downloader {
    private const val TAG = "Downloader"
    private const val CHANNEL = "browser_downloads"
    private const val LOADING = 0
    private const val FAILED = 1
    private const val DONE = 2
    private val main = Handler(Looper.getMainLooper())

    /** A file that is in Downloads: the name it ended up with, where it can be opened from (null for a plain file) and its size. */
    private class Saved(
        val name: String,
        val uri: Uri?,
        val size: Long,
    )

    /** A download Firefox's engine handed over. Its [WebResponse] body is saved as it is, whatever the address. */
    @JvmStatic
    fun handle(
        context: Context,
        response: WebResponse,
        downloads: UIDownloads?,
        view: View?,
        owner: LifecycleOwner,
    ) {
        val disposition = response.headers.entries.firstOrNull { it.key.equals("Content-Disposition", true) }?.value
        val mime = response.headers.entries.firstOrNull { it.key.equals("Content-Type", true) }?.value
        val guessed = try {
            URLUtil.guessFileName(response.uri, disposition, mime)
        } catch (_: Exception) {
            ""
        }
        val name = withMimeExtension(FileManager.a(context, "", guessed), mime)
        val web = response.uri.startsWith("http://") || response.uri.startsWith("https://")
        val body = response.body
        if (body == null) {
            if (web) enqueue(context, response.uri, mime, name, downloads, view, owner) else report(context, downloads, view, name, FAILED)
            return
        }
        val host = hostOf(response.uri)
        report(context, downloads, view, name, LOADING, host)
        Thread {
            var temp: File? = null
            try {
                val file = File.createTempFile("dl", ".tmp", context.applicationContext.cacheDir)
                temp = file
                body.use { input -> file.outputStream().use { input.copyTo(it) } }
                val saved = store(context.applicationContext, file, nameByContent(file, name), mime)
                if (saved != null) {
                    report(context, downloads, view, saved.name, DONE, host, saved)
                } else {
                    Log.e(TAG, "Could not store $name")
                    main.post { fallback(context, web, response.uri, mime, name, downloads, view, owner) }
                }
            } catch (e: Exception) {
                Log.e(TAG, "Download of $name failed", e)
                main.post { fallback(context, web, response.uri, mime, name, downloads, view, owner) }
            } finally {
                temp?.delete()
            }
        }.start()
    }

    /**
     * Saves what [url] points to: a press-and-hold on an image, a video or a sound. [name] and [mime] may be null.
     * Web addresses are fetched here, data addresses decoded; if the fetch fails the DownloadManager gets it.
     */
    @JvmStatic
    fun saveUrl(
        context: Context,
        url: String,
        mime: String?,
        name: String?,
        downloads: UIDownloads?,
        view: View?,
        owner: LifecycleOwner,
        suggestion: String? = null,
    ) {
        val web = url.startsWith("http://") || url.startsWith("https://")
        val host = hostOf(url)
        val wanted = name?.takeIf { it.isNotBlank() }
            ?: try {
                withMimeExtension(FileManager.a(context, if (url.startsWith("data:")) url else "", URLUtil.guessFileName(url, null, mime)), mime)
            } catch (_: Exception) {
                FileManager.a(context, "", null)
            }
        report(context, downloads, view, wanted, LOADING, host)
        Thread {
            var temp: File? = null
            try {
                val file = File.createTempFile("dl", ".tmp", context.applicationContext.cacheDir)
                temp = file
                var type = mime
                var finalName = wanted
                if (url.startsWith("data:")) {
                    val header = url.substringBefore(',')
                    val payload = url.substringAfter(',', "")
                    val bytes = if (header.contains(";base64", true)) Base64.decode(payload, Base64.DEFAULT) else Uri.decode(payload).toByteArray()
                    file.writeBytes(bytes)
                    type = header.removePrefix("data:").substringBefore(';').ifBlank { null }
                    finalName = withMimeExtension(wanted, type)
                } else if (web) {
                    val connection = URL(url).openConnection() as HttpURLConnection
                    try {
                        connection.connectTimeout = 15000
                        connection.readTimeout = 30000
                        connection.instanceFollowRedirects = true
                        connection.setRequestProperty("User-Agent", "Mozilla/5.0 (Android; Mobile; rv:150.0) Gecko/150.0 Firefox/150.0")
                        runCatching { connection.setRequestProperty("Referer", URL(url).let { "${it.protocol}://${it.host}/" }) }
                        val code = connection.responseCode
                        if (code !in 200..299) throw IOException("HTTP $code")
                        type = connection.contentType ?: mime
                        val disposition = connection.getHeaderField("Content-Disposition")
                        if (name.isNullOrBlank()) {
                            val guessed = runCatching { URLUtil.guessFileName(url, disposition, type) }.getOrDefault("")
                            finalName = withMimeExtension(FileManager.a(context, "", guessed), type)
                        }
                        connection.inputStream.use { input -> file.outputStream().use { input.copyTo(it) } }
                    } finally {
                        connection.disconnect()
                    }
                } else {
                    throw IOException("Unsupported address: ${url.substringBefore(':')}")
                }
                if (file.length() == 0L) throw IOException("Empty response")
                finalName = betterName(nameByContent(file, finalName), suggestion)
                val saved = store(context.applicationContext, file, finalName, type)
                if (saved != null) report(context, downloads, view, saved.name, DONE, host, saved) else throw IOException("Could not store $finalName")
            } catch (e: Exception) {
                Log.e(TAG, "Download of $url failed", e)
                main.post { fallback(context, web, url, mime, wanted, downloads, view, owner) }
            } finally {
                temp?.delete()
            }
        }.start()
    }

    /** DownloadManager for web addresses; an error for anything else. Runs on the main thread. */
    private fun fallback(
        context: Context,
        web: Boolean,
        url: String,
        mime: String?,
        name: String,
        downloads: UIDownloads?,
        view: View?,
        owner: LifecycleOwner,
    ) {
        if (web) enqueue(context, url, mime, name, downloads, view, owner) else report(context, downloads, view, name, FAILED)
    }

    /** [source] copied into the public Downloads folder; the name it ended up with, or null. */
    private fun store(
        app: Context,
        source: File,
        name: String,
        mime: String?,
    ): Saved? {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            storeInMediaStore(app, source, name, mime)?.let { return it }
        }
        return storeAsFile(app, source, name)
    }

    private fun storeInMediaStore(
        app: Context,
        source: File,
        name: String,
        mime: String?,
    ): Saved? {
        val resolver = app.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, name)
            put(MediaStore.Downloads.MIME_TYPE, mimeFor(name, mime))
            put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
            put(MediaStore.Downloads.IS_PENDING, 1)
        }
        var uri: Uri? = null
        return try {
            uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values) ?: return null
            val out = resolver.openOutputStream(uri) ?: throw IOException("No output stream for $uri")
            out.use { stream -> FileInputStream(source).use { it.copyTo(stream) } }
            resolver.update(uri, ContentValues().apply { put(MediaStore.Downloads.IS_PENDING, 0) }, null, null)
            var shown = name
            resolver.query(uri, arrayOf(MediaStore.Downloads.DISPLAY_NAME), null, null, null)?.use {
                if (it.moveToFirst()) it.getString(0)?.let { value -> shown = value }
            }
            Saved(shown, uri, source.length())
        } catch (e: Exception) {
            Log.e(TAG, "MediaStore could not save $name", e)
            uri?.let { runCatching { resolver.delete(it, null, null) } }
            null
        }
    }

    private fun storeAsFile(
        app: Context,
        source: File,
        name: String,
    ): Saved? {
        val target = freeTarget(name) ?: return null
        return try {
            target.parentFile?.mkdirs()
            FileInputStream(source).use { input -> target.outputStream().use { input.copyTo(it) } }
            runCatching { MediaScannerConnection.scanFile(app, arrayOf(target.absolutePath), null, null) }
            Saved(target.name, null, target.length())
        } catch (e: Exception) {
            Log.e(TAG, "File API could not save $name", e)
            target.delete()
            null
        }
    }

    /** Where [name] goes in Downloads without replacing a file already there: "name (1).ext", "name (2).ext"... */
    private fun freeTarget(name: String): File? {
        val first = FileManager.downloadsTarget(name) ?: return null
        if (!first.exists()) return first
        val stem = name.substringBeforeLast('.', name)
        val extension = name.substringAfterLast('.', "").let { if (it.isEmpty()) "" else ".$it" }
        for (i in 1..999) {
            val next = FileManager.downloadsTarget("$stem ($i)$extension") ?: return null
            if (!next.exists()) return next
        }
        return null
    }

    /** The type of [name] by its extension, else the response's own, else a generic one. */
    private fun mimeFor(
        name: String,
        mime: String?,
    ): String {
        val byExtension = MimeTypeMap.getSingleton().getMimeTypeFromExtension(name.substringAfterLast('.', "").lowercase())
        val given = mime?.substringBefore(';')?.trim()?.lowercase()?.takeIf { it.isNotEmpty() }
        return byExtension ?: given ?: "application/octet-stream"
    }

    /**
     * [name] with the extension of what the file really is. A name with no extension, or the ".bin" a guess ends in
     * when the server sent no usable type (Google's image thumbnails are called just "images"), is replaced by the
     * extension read from the file's first bytes. A name that already has a real extension is left alone.
     */
    private fun nameByContent(
        file: File,
        name: String,
    ): String {
        val extension = name.substringAfterLast('.', "")
        if (extension.isNotEmpty() && !extension.equals("bin", true)) return name
        val real = sniffExtension(file) ?: return name
        val stem = if (extension.isEmpty()) name else name.dropLast(extension.length + 1)
        return "$stem.$real"
    }

    private fun sniffExtension(file: File): String? {
        val head = ByteArray(32)
        val read = try {
            FileInputStream(file).use { it.read(head) }
        } catch (_: Exception) {
            return null
        }
        if (read < 4) return null
        fun at(
            offset: Int,
            text: String,
        ) = read >= offset + text.length && text.indices.all { head[offset + it] == text[it].code.toByte() }
        fun byte(i: Int) = head[i].toInt() and 0xFF
        return when {
            byte(0) == 0xFF && byte(1) == 0xD8 && byte(2) == 0xFF -> "jpg"
            byte(0) == 0x89 && at(1, "PNG") -> "png"
            at(0, "GIF8") -> "gif"
            at(0, "RIFF") && at(8, "WEBP") -> "webp"
            at(0, "RIFF") && at(8, "WAVE") -> "wav"
            at(4, "ftyp") -> when {
                at(8, "avif") || at(8, "avis") -> "avif"
                at(8, "heic") || at(8, "heix") || at(8, "mif1") -> "heic"
                at(8, "M4A ") -> "m4a"
                at(8, "qt  ") -> "mov"
                else -> "mp4"
            }
            byte(0) == 0x1A && byte(1) == 0x45 && byte(2) == 0xDF && byte(3) == 0xA3 -> "webm"
            at(0, "OggS") -> "ogg"
            at(0, "fLaC") -> "flac"
            at(0, "ID3") || (byte(0) == 0xFF && (byte(1) and 0xE0) == 0xE0) -> "mp3"
            at(0, "%PDF") -> "pdf"
            at(0, "PK") && byte(2) == 0x03 && byte(3) == 0x04 -> "zip"
            else -> null
        }
    }

    /** [name] with the extension of [mime] when it ends in .bin, which a name guessed with no type to go by gets. */
    private fun withMimeExtension(
        name: String,
        mime: String?,
    ): String {
        if (!name.endsWith(".bin", true)) return name
        val type = mime?.substringBefore(';')?.trim()?.lowercase()?.takeIf { it.isNotEmpty() && it != "application/octet-stream" } ?: return name
        val extension = MimeTypeMap.getSingleton().getExtensionFromMimeType(type) ?: return name
        return name.dropLast(3) + extension
    }

    /**
     * Tells the person how [name] is doing: the Chrome-style card under the toolbar, the download button's state and,
     * for a result, a system notification. [saved] says where a finished file is, so the card can open it.
     */
    private fun report(
        context: Context,
        downloads: UIDownloads?,
        view: View?,
        name: String,
        state: Int,
        host: String? = null,
        saved: Saved? = null,
    ) {
        main.post {
            downloads?.let { popup ->
                runCatching {
                    popup.c.text = name
                    popup.f4666d.text = context.getString(
                        when (state) {
                            LOADING -> R.string.downloader_file_downloading_wait
                            DONE -> R.string.downloader_file_download_success
                            else -> R.string.downloader_file_download_error
                        },
                    )
                    popup.f4667e.visibility = if (state == LOADING) View.VISIBLE else View.GONE
                    popup.f4665a?.b(state)
                }.onFailure { Log.e(TAG, "Download button failed", it) }
            }
            runCatching {
                ChromeDownloadCard.show(
                    context,
                    view,
                    state,
                    name,
                    saved?.size ?: -1L,
                    host,
                    if (state == DONE) ({ openSaved(context, saved) }) else null,
                )
            }.onFailure { Log.e(TAG, "Download card failed", it) }
            if (state != LOADING) notifyResult(context.applicationContext, name, state == DONE)
        }
    }

    /** Opens a finished download with whatever app handles its type; the system's Downloads list when there is no address. */
    private fun openSaved(
        context: Context,
        saved: Saved?,
    ) {
        val list = Intent(DownloadManager.ACTION_VIEW_DOWNLOADS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        try {
            if (saved?.uri != null) {
                val view = Intent(Intent.ACTION_VIEW)
                    .setDataAndType(saved.uri, mimeFor(saved.name, null))
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
                context.startActivity(view)
            } else {
                context.startActivity(list)
            }
        } catch (e: Exception) {
            Log.e(TAG, "Could not open ${saved?.name}", e)
            runCatching { context.startActivity(list) }
        }
    }

    private fun hostOf(url: String): String? =
        try {
            Uri.parse(url).host?.removePrefix("www.")
        } catch (_: Exception) {
            null
        }

    /**
     * A name that says nothing ("images", "download", a number) is replaced by [suggestion], the image's own title or
     * description, so a picture saved from a search is not called just "images".
     */
    private fun betterName(
        name: String,
        suggestion: String?,
    ): String {
        val text = suggestion?.trim().orEmpty()
        if (text.isEmpty()) return name
        val stem = name.substringBeforeLast('.', name).lowercase()
        val generic = stem in GENERIC_STEMS || stem.all { it.isDigit() } || stem.length < 3
        if (!generic) return name
        val clean = text.replace(Regex("[\\\\/:*?\"<>|\\p{Cntrl}]"), "_").replace(Regex("\\s+"), " ").trim().take(60).trim('.', ' ', '_')
        if (clean.isEmpty()) return name
        val extension = name.substringAfterLast('.', "")
        return if (extension.isEmpty()) clean else "$clean.$extension"
    }

    private val GENERIC_STEMS = setOf("images", "image", "img", "download", "downloadfile", "file", "photo", "picture", "pic", "thumb", "thumbnail", "media", "index", "get", "unnamed", "untitled")

    private fun notifyResult(
        app: Context,
        name: String,
        success: Boolean,
    ) {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                ContextCompat.checkSelfPermission(app, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
            ) return
            val manager = app.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            manager.createNotificationChannel(NotificationChannel(CHANNEL, "Downloads", NotificationManager.IMPORTANCE_DEFAULT))
            val open = Intent(DownloadManager.ACTION_VIEW_DOWNLOADS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            val pending = PendingIntent.getActivity(app, 0, open, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            val notification = NotificationCompat.Builder(app, CHANNEL)
                .setSmallIcon(if (success) android.R.drawable.stat_sys_download_done else android.R.drawable.stat_notify_error)
                .setContentTitle(name)
                .setContentText(app.getString(if (success) R.string.downloader_file_download_success else R.string.downloader_file_download_error))
                .setContentIntent(pending)
                .setAutoCancel(true)
                .build()
            manager.notify(name.hashCode(), notification)
        } catch (e: Exception) {
            Log.e(TAG, "Notification failed", e)
        }
    }

    private fun enqueue(
        context: Context,
        url: String,
        mimeType: String?,
        name: String,
        downloads: UIDownloads?,
        view: View?,
        owner: LifecycleOwner,
    ) {
        val appContext = context.applicationContext
        try {
            val request = DownloadManager.Request(Uri.parse(url)).apply {
                mimeType?.let { setMimeType(it) }
                setDescription(context.getString(R.string.downloader_file_downloading))
                setTitle(name)
                allowScanningByMediaScanner()
                setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, name)
            }
            val manager = context.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
            val id = manager.enqueue(request)
            val receiver = object : BroadcastReceiver() {
                override fun onReceive(c: Context, intent: Intent) {
                    if (intent.getLongExtra(DownloadManager.EXTRA_DOWNLOAD_ID, -1L) == id) {
                        report(context, downloads, view, name, DONE)
                        runCatching { appContext.unregisterReceiver(this) }
                    }
                }
            }
            // A system broadcast, so the receiver is exported as far as Android is concerned.
            ContextCompat.registerReceiver(
                appContext,
                receiver,
                IntentFilter(DownloadManager.ACTION_DOWNLOAD_COMPLETE),
                ContextCompat.RECEIVER_EXPORTED,
            )
            owner.lifecycle.addObserver(object : DefaultLifecycleObserver {
                override fun onDestroy(owner: LifecycleOwner) {
                    runCatching { appContext.unregisterReceiver(receiver) }
                }
            })
        } catch (e: Exception) {
            Log.e(TAG, "DownloadManager could not take $url", e)
            report(context, downloads, view, name, FAILED)
        }
    }
}
