package com.bellatrixos.app_browser

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.drawable.Drawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.widget.ImageButton
import android.widget.TextView
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.FileProvider
import androidx.core.util.Consumer
import androidx.fragment.app.Fragment
import com.bellatrixos.R
import com.bellatrixos.app_browser.files.Downloader
import com.bellatrixos.app_browser.files.Files
import com.bellatrixos.app_browser.files.TrackerStats
import com.bellatrixos.app_browser.widgets.NewTabHome
import com.bellatrixos.app_browser.widgets.dialogs.ImagePreviewSheet
import com.bumptech.glide.Glide
import com.bumptech.glide.request.target.CustomTarget
import com.bumptech.glide.request.transition.Transition
import org.mozilla.geckoview.GeckoResult
import org.mozilla.geckoview.GeckoSession
import java.io.File
import java.io.FileOutputStream
import java.io.IOException

/** What a press-and-hold on a page landed on: [kind] 7 is a link, 5 an image; [extra] is its address. */
class ContextHit(
    @JvmField val kind: Int,
    @JvmField val extra: String,
    /** The target's own title or description, if the page gave one: the menu's header and a better file name. */
    @JvmField val title: String? = null,
)

/** Satu tab pada browser, ditampilkan oleh mesin Firefox (GeckoView). */
class UIBrowserTab : Fragment() {
    @JvmField var B0: Boolean = false
    @JvmField var D0: ContextHit? = null
    @JvmField var s0: Context? = null
    @JvmField var t0: View? = null
    @JvmField var u0: String? = null
    @JvmField var v0: Runnable? = null
    @JvmField var w0: UIBrowser? = null
    @JvmField var x0: TextView? = null
    @JvmField var y0: GeckoTabView? = null
    @JvmField var z0: android.widget.ProgressBar? = null

    private var home: NewTabHome? = null

    /** A small picture of the page as it last looked, for the tab tray; null until one was taken. */
    @JvmField var thumbnail: Bitmap? = null

    /** Takes the picture of the page, if it is showing, and runs [then] either way. */
    fun captureThumbnail(then: (() -> Unit)? = null) {
        val tab = y0
        if (tab == null || home?.visibility == View.VISIBLE) {
            then?.invoke()
            return
        }
        tab.captureThumbnail { bitmap ->
            if (bitmap != null && bitmap.width > 0 && bitmap.height > 0) {
                thumbnail =
                    if (bitmap.width > 480) {
                        Bitmap.createScaledBitmap(bitmap, 480, (bitmap.height * 480f / bitmap.width).toInt().coerceAtLeast(1), true)
                    } else {
                        bitmap
                    }
            }
            then?.invoke()
        }
    }

    /** The home covers the page on a blank address; any other address uncovers it. */
    private fun updateHome(url: String?) {
        val blank = url.isNullOrBlank() || url == "about:blank"
        home?.visibility = if (blank) View.VISIBLE else View.GONE
        if (blank) s0?.let { x0?.text = it.getString(R.string.ff_home_new_tab) }
    }

    /** Whether the page is full screen (a video, say); Back and F11 leave it. */
    @JvmField var fullScreen: Boolean = false

    /** The file chooser the page opened, answered when the picker closes. */
    private var filePrompt: Pair<GeckoSession.PromptDelegate.FilePrompt, GeckoResult<GeckoSession.PromptDelegate.PromptResponse>>? = null

    private var androidPermissions: GeckoSession.PermissionDelegate.Callback? = null

    private val permissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
            val callback = androidPermissions ?: return@registerForActivityResult
            androidPermissions = null
            // Gecko asked for them together; one refusal is a refusal.
            if (result.values.all { it }) callback.grant() else callback.reject()
        }

    private val fileLauncher =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            val (prompt, answer) = filePrompt ?: return@registerForActivityResult
            filePrompt = null
            val context = s0
            val uris = Files.uris(result)
            answer.complete(
                when {
                    context == null || uris == null -> prompt.dismiss()
                    uris.size == 1 -> prompt.confirm(context, uris[0])
                    else -> prompt.confirm(context, uris)
                },
            )
        }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?,
    ): View {
        val view = inflater.inflate(R.layout.app_browser_tab, container, false)
        s0 = view.context
        TrackerStats.init(view.context)
        y0 = view.findViewById(R.id.webView)
        // A new tab starts on the Firefox-style home; it covers the page until the tab loads something.
        val start =
            NewTabHome(view.context) { address -> w0?.navigate(address) ?: y0?.loadUrl(address) }
        (view as ViewGroup).addView(start, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        home = start
        return view
    }

    override fun onViewCreated(
        view: View,
        savedInstanceState: Bundle?,
    ) {
        w0 = parentFragment as? UIBrowser ?: activity as? UIBrowser
        val web = y0 ?: return
        w0?.b0()?.let { GeckoEngine.zoom(view.context, it.g()) }
        wire(web)

        view.viewTreeObserver.addOnGlobalLayoutListener(
            object : ViewTreeObserver.OnGlobalLayoutListener {
                override fun onGlobalLayout() {
                    view.viewTreeObserver.removeOnGlobalLayoutListener(this)
                    val url = savedInstanceState?.getString("lastUrl", "about:blank")
                    if (url != null) {
                        u0 = url
                        web.loadUrl(url)
                    }
                    v0?.run()
                }
            },
        )
    }

    /** Hooks the page's events to this tab: its progress, title and address, its dialogs, downloads and permissions. */
    private fun wire(web: GeckoTabView) {
        // An extension closing the tab is the person pressing its close button.
        web.onExtensionClose = { t0?.findViewById<ImageButton>(R.id.btn_close_tab)?.performClick() }
        web.onProgress = { progress -> z0?.visibility = if (progress < 100) View.VISIBLE else View.GONE }
        web.onTitle = { title -> x0?.text = title }
        web.onPageStart = {
            B0 = true
            w0?.s0(this, true)
        }
        web.onPageStop = {
            B0 = false
            u0 = web.url ?: u0
            w0?.s0(this, false)
            // Like Firefox, a picture of the page is kept for the tab tray once it has loaded.
            view?.postDelayed({ if (isAdded && w0?.z0 === this) captureThumbnail() }, 700L)
        }
        web.onLocation = { url ->
            u0 = url
            updateHome(url)
            if (w0?.z0 === this) w0?.C0?.setAddress(url)
        }
        web.onHistory = {
            if (w0?.z0 === this) {
                w0?.K0?.isEnabled = web.canGoBack()
                w0?.L0?.isEnabled = web.canGoForward()
            }
        }
        web.onContext = { element, x, y ->
            val context = s0
            val src = element.srcUri
            val link = element.linkUri
            val title = element.altText?.takeIf { it.isNotBlank() } ?: element.title?.takeIf { it.isNotBlank() }
            val hit =
                when {
                    src != null && element.type == GeckoSession.ContentDelegate.ContextElement.TYPE_IMAGE -> ContextHit(5, src, title)
                    src != null &&
                        (
                            element.type == GeckoSession.ContentDelegate.ContextElement.TYPE_VIDEO ||
                                element.type == GeckoSession.ContentDelegate.ContextElement.TYPE_AUDIO
                        ) -> ContextHit(9, src, title)
                    link != null -> ContextHit(7, link, title)
                    else -> null
                }
            if (context != null && hit != null) {
                D0 = hit
                ContextMenuBR.a(context, hit.kind, x, y, hit.title, hit.extra, Consumer<Any?> { value -> (value as? Int)?.let { a0(it, hit) } })
            }
        }
        web.onFullScreen = { on ->
            fullScreen = on
            // The window's title bar steps aside for a full-screen page and comes back after it.
            w0?.m0(!on)
        }
        // Sign-in popups (window.open) get a window of their own so they can answer the page; other links open in a new tab.
        web.onNewWindow = { uri ->
            val context = s0
            val browser = w0
            if (context != null && GeckoPopup.wantsPopup(uri)) {
                GeckoPopup.open(context)
            } else {
                if (browser != null) browser.k0(uri) else web.loadUrl(uri)
                null
            }
        }
        web.onCloseRequest = { w0?.navigate("about:blank") }
        web.onDownload = { response ->
            val context = s0
            // The browser's own download popup and button, as the web app passes its own: with null the popup never showed.
            if (context != null) Downloader.handle(context, response, w0?.a1, w0?.T0, viewLifecycleOwner)
        }
        GeckoPrompts.install(web.session, { s0 }) { prompt -> chooseFiles(prompt) }
        web.session.permissionDelegate =
            SitePermissionDelegate({ s0 }) { permissions, callback ->
                androidPermissions = callback
                permissionLauncher.launch(permissions)
            }
    }

    private fun chooseFiles(prompt: GeckoSession.PromptDelegate.FilePrompt): GeckoResult<GeckoSession.PromptDelegate.PromptResponse> {
        val context = s0 ?: return GeckoResult.fromValue(prompt.dismiss())
        // A second chooser replaces the first, which is answered with nothing.
        filePrompt?.let { (old, answer) -> answer.complete(old.dismiss()) }
        val answer = GeckoResult<GeckoSession.PromptDelegate.PromptResponse>()
        filePrompt = prompt to answer
        Files.c(
            context,
            prompt.type == GeckoSession.PromptDelegate.FilePrompt.Type.MULTIPLE,
            prompt.mimeTypes,
            fileLauncher,
        )
        return answer
    }

    override fun onSaveInstanceState(outState: Bundle) {
        u0?.let { outState.putString("lastUrl", it) }
        super.onSaveInstanceState(outState)
    }

    override fun onDestroy() {
        filePrompt?.let { (prompt, answer) -> answer.complete(prompt.dismiss()) }
        filePrompt = null
        y0?.destroy()
        t0?.isSelected = false
        t0 = null
        w0 = null
        super.onDestroy()
    }

    /** Jalankan aksi menu konteks pada hasil sentuhan tahan. */
    fun a0(
        num: Int?,
        hit: ContextHit,
    ) {
        val extra = hit.extra
        if (extra.isEmpty()) return
        when (num) {
            // A new tab, as the menu says: navigate() would load the address over the tab that is open.
            1, 5 -> w0?.k0(extra)
            2 -> copyImage(extra)
            3, 4 -> {
                val context = s0
                if (context != null) {
                    val manager = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                    manager?.setPrimaryClip(ClipData.newPlainText("text", extra))
                }
            }
            6 -> {
                // Save image / video / sound / link: fetched and written to Downloads, with the card and notification.
                val context = s0
                if (context != null) Downloader.saveUrl(context, extra, null, null, w0?.a1, w0?.T0, viewLifecycleOwner, hit.title)
            }
            // Search the image with Google Lens, in a new tab.
            10 -> w0?.k0("https://lens.google.com/uploadbyurl?url=" + android.net.Uri.encode(extra))
            11 -> shareImage(extra)
            13 -> previewImage(extra)
            12 -> {
                val context = s0
                if (context != null) {
                    val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, extra)
                    runCatching { context.startActivity(Intent.createChooser(send, null)) }
                }
            }
            else -> Unit
        }
    }

    /** Chrome's "Preview image": a panel from the bottom with the image and a button that opens it in a tab. */
    private fun previewImage(url: String) {
        val context = s0 ?: return
        ImagePreviewSheet.show(context, url) { w0?.k0(url) }
    }

    /** Shares the image itself, through the system's share sheet. */
    private fun shareImage(url: String) {
        val context = s0 ?: return
        Glide.with(context).asBitmap().load(url)
            .into(object : CustomTarget<Bitmap>() {
                override fun onResourceReady(resource: Bitmap, transition: Transition<in Bitmap>?) {
                    Thread {
                        try {
                            val dir = File(context.cacheDir, "clipboard")
                            if (!dir.exists()) dir.mkdirs()
                            val image = File(dir, "share_${System.currentTimeMillis()}.png")
                            FileOutputStream(image).use { out -> resource.compress(Bitmap.CompressFormat.PNG, 100, out) }
                            val uri = FileProvider.getUriForFile(context, "${context.packageName}.provider", image)
                            Handler(Looper.getMainLooper()).post {
                                try {
                                    val send = Intent(Intent.ACTION_SEND).apply {
                                        type = "image/png"
                                        putExtra(Intent.EXTRA_STREAM, uri)
                                        clipData = ClipData.newUri(context.contentResolver, "image", uri)
                                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                    }
                                    context.startActivity(Intent.createChooser(send, null))
                                } catch (e: Exception) {
                                    Log.e("ShareImage", "Could not share the image", e)
                                }
                            }
                        } catch (e: Exception) {
                            Log.e("ShareImage", "Could not prepare the image", e)
                        }
                    }.start()
                }

                override fun onLoadFailed(errorDrawable: Drawable?) {
                    Log.e("ShareImage", "Could not load $url")
                }

                override fun onLoadCleared(placeholder: Drawable?) = Unit
            })
    }

    private fun copyImage(url: String) {
        val context = s0 ?: return
        Glide.with(context).asBitmap().load(url)
            .into(object : CustomTarget<Bitmap>() {
                override fun onResourceReady(resource: Bitmap, transition: Transition<in Bitmap>?) {
                    // Written off the main thread; the clipboard is set back on it.
                    Thread {
                        try {
                            val dir = File(context.cacheDir, "clipboard")
                            if (!dir.exists()) dir.mkdirs()
                            // Older copies are cleared so the cache does not fill up.
                            dir.listFiles()?.forEach { if (it.name.startsWith("img_")) it.delete() }
                            val image = File(dir, "img_${System.currentTimeMillis()}.png")
                            FileOutputStream(image).use { out ->
                                resource.compress(Bitmap.CompressFormat.PNG, 100, out)
                            }
                            val uri = FileProvider.getUriForFile(context, "${context.packageName}.provider", image)
                            val clip = ClipData.newUri(context.contentResolver, "image", uri)
                            // A FileProvider URI is meaningless to the pasting app without a read grant. The clipboard
                            // grants the URIs of its items, and an Intent item's data too. That Intent must not carry
                            // this clip (it once did): the clip then contained itself and writing it to the clipboard
                            // recursed until the app died, with nothing in the log.
                            val grant = Intent(Intent.ACTION_VIEW).apply {
                                setData(uri)
                                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                            }
                            clip.addItem(ClipData.Item(grant))
                            Handler(Looper.getMainLooper()).post {
                                try {
                                    val manager = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                                    manager?.setPrimaryClip(clip)
                                } catch (e: Exception) {
                                    Log.e("CopyImage", "Clipboard refused the image", e)
                                }
                            }
                        } catch (e: Exception) {
                            Log.e("CopyImage", "Could not copy the image", e)
                        }
                    }.start()
                }

                override fun onLoadFailed(errorDrawable: Drawable?) {
                    Log.e("CopyImage", "Could not load $url")
                }

                override fun onLoadCleared(placeholder: Drawable?) = Unit
            })
    }
}
