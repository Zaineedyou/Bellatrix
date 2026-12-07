package com.bellatrixos.app_browser

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.widget.FrameLayout
import com.bellatrixos.MainActivity
import com.bellatrixos.R
import com.bellatrixos.UIFragment
import com.bellatrixos.interfaces.MainActivityIn
import com.bellatrixos.widgets.FloatingLayout
import com.bellatrixos.widgets.UITitleBar
import com.bellatrixos.windows.Window
import com.bellatrixos.windows.WindowManager
import com.bellatrixos.windows.WindowSize
import com.bellatrixos.windows.Windows
import com.bellatrixos.windows.installed_apps.models.InstalledApp
import org.mozilla.fenix.BrowserDirection

/**
 * Firefox for Android, Mozilla's own code (Fenix), in a normal Bellatrix window: draggable, resizable, minimisable and
 * in the taskbar like the rest. The window only gives it a frame and a place; everything inside is Fenix.
 *
 * Fenix expects to be an activity, so [MainActivity] is the base class's `HomeActivity` and starts it here, in
 * [MainActivity.startFenixInWindow], with the content handed to this window instead of becoming the screen.
 */
class UIBrowser : UIFragment() {
    companion object {
        const val TAG = "UIBrowser"
    }

    private val state = Window(1)
    private var installed: InstalledApp? = null
    private var floating: FloatingLayout? = null
    private var titleBar: UITitleBar? = null
    private var activityIn: MainActivityIn? = null
    private var content: FrameLayout? = null
    private var restoreBounds: FloatArray? = null

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?,
    ): View {
        val view = inflater.inflate(R.layout.app_firefox, container, false)
        contentView = view
        val f = view.findViewById<FloatingLayout>(R.id.firefox_floating_root)
        floating = f
        titleBar = view.findViewById(R.id.titleBar)
        content = view.findViewById(R.id.firefox_content)
        WindowSize.a(f, state.c)
        WindowSize.b(view, f)
        return view
    }

    override fun onViewCreated(
        view: View,
        savedInstanceState: Bundle?,
    ) {
        super.onViewCreated(view, savedInstanceState)
        activityIn = requireContext() as? MainActivityIn
        installed = Windows.d(state, TAG)
        state.a(1)

        val f = floating ?: return
        val t = titleBar
        val dragHandle: View = t ?: f
        WindowSize.e(view, f, state, dragHandle, activityIn ?: return, this)
        WindowSize.d(view, f, state)
        WindowSize.f(f, t, state.c)
        t?.setTitle(getString(R.string.app_chrome))

        val focusResize =
            object : Window.OnResizeStateChangeListener, FloatingLayout.OnAppFocusListener {
                override fun a() {
                    view.bringToFront()
                    setWindowFocused(true)
                    activityIn?.d(this@UIBrowser)
                }

                override fun b(i2: Int) {
                    applyMaximized(i2 == 0)
                    WindowSize.g(i2, TAG, installed)
                }
            }
        state.f4870e = focusResize
        f.setOnFocusListener(focusResize)
        f.setOnWindowTapListener {
            if (!f0()) {
                setWindowFocused(true)
                activityIn?.d(this@UIBrowser)
            }
        }
        t?.setResizeBtnListener { state.a(if (state.c == 0) 1 else 0) }
        t?.setMinimizeBtnListener { activityIn?.A(tag ?: TAG) }
        t?.setCloseBtnListener { activityIn?.closeWindow(this) }

        val host = requireActivity() as? MainActivity ?: return
        host.fenixRestart = { rebuildFenix(host) }
        attachFenix(host)
        // An address given with the window (a link opened from a file, the start menu or another app).
        val address = arguments?.getString("path")
        if (address != null && (address.startsWith("http://") || address.startsWith("https://"))) openAddress(host, address)
    }

    /** Puts Fenix in the window: started the first time, and afterwards the same running Fenix is moved back in. */
    private fun attachFenix(host: MainActivity) {
        val container = content ?: return
        val running = host.fenixContent()
        if (running != null) {
            (running.parent as? ViewGroup)?.removeView(running)
            container.addView(running, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
            host.fenixInWindow = true
        } else {
            host.startFenixInWindow(null) { root ->
                container.addView(root, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
            }
        }
        host.setFenixActive(f0())
    }

    /** What Fenix's own `recreate()` asks for (a theme or language change): its content built again, in this window. */
    private fun rebuildFenix(host: MainActivity) {
        val container = content ?: return
        val navHost = host.supportFragmentManager.findFragmentById(org.mozilla.fenix.R.id.container)
        if (navHost != null) host.supportFragmentManager.beginTransaction().remove(navHost).commitNowAllowingStateLoss()
        container.removeAllViews()
        host.fenixStarted = false
        host.startFenixInWindow(null) { root ->
            container.addView(root, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        }
        host.setFenixActive(f0())
    }

    private fun openAddress(
        host: MainActivity,
        address: String,
    ) {
        contentView?.post {
            if (isAdded) host.openToBrowserAndLoad(address, true, BrowserDirection.FromGlobal)
        }
    }

    /** The same call the taskbar and other windows use to open an address in the Browser. */
    override fun k0(str: String?) {
        super.k0(str)
        val host = activity as? MainActivity ?: return
        if (str != null && (str.startsWith("http://") || str.startsWith("https://"))) openAddress(host, str)
    }

    override fun onDestroyView() {
        state.f4870e = null
        val host = activity as? MainActivity
        if (host != null) {
            host.setFenixActive(false)
            host.fenixRestart = null
            // Fenix keeps running; only its place in the window goes.
            (host.fenixContent()?.parent as? ViewGroup)?.removeView(host.fenixContent())
        }
        super.onDestroyView()
    }

    /**
     * Maximises the window to the whole window layer, or restores it to where it was. The title bar's button, a drag
     * on the title bar and the window rules all end up here.
     */
    private fun applyMaximized(maximize: Boolean) {
        val view = contentView ?: return
        val f = floating ?: return
        val params = view.layoutParams ?: return
        if (maximize) {
            if (params.width > 0 && params.height > 0) {
                restoreBounds = floatArrayOf(view.x, view.y, params.width.toFloat(), params.height.toFloat())
            }
            params.width = MATCH_PARENT
            params.height = MATCH_PARENT
            view.layoutParams = params
            view.x = 0f
            view.y = 0f
            f.y = 0f
            f.z = 0f
            f.invalidate()
            WindowSize.f(f, titleBar, 0)
        } else {
            val saved = restoreBounds
            val parent = view.parent as? ViewGroup
            if (saved != null && parent != null && parent.width > 0 && parent.height > 0) {
                params.width = saved[2].toInt().coerceIn(1, parent.width)
                params.height = saved[3].toInt().coerceIn(1, parent.height)
                view.layoutParams = params
                view.x = saved[0].coerceIn(0f, (parent.width - params.width).coerceAtLeast(0).toFloat())
                view.y = saved[1].coerceIn(0f, (parent.height - params.height).coerceAtLeast(0).toFloat())
                f.y = view.x
                f.z = view.y
                f.invalidate()
                WindowSize.f(f, titleBar, state.c)
            } else {
                WindowSize.d(view, f, state)
                WindowSize.f(f, titleBar, state.c)
            }
        }
        WindowManager.a(view, !maximize)
    }

    override fun f0(): Boolean = floating?.B ?: t0

    override fun j0(z: Boolean) {
        super.j0(z)
        floating?.setFocusState(z)
        (activity as? MainActivity)?.setFenixActive(z)
    }

    override fun o0() {
        floating?.invalidate()
    }

    override fun a0(): FrameLayout? = content

    override fun b0(): InstalledApp? = installed

    override fun e0(): Int = state.c
}
