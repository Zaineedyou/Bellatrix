package com.bellatrixos.app_browser.files

import android.content.Context
import android.content.SharedPreferences
import android.os.Handler
import android.os.Looper
import java.util.concurrent.atomic.AtomicLong

/**
 * How many trackers and other content Firefox's engine has blocked for the Browser's tabs, as Firefox for Android's
 * "N trackers blocked". The count comes from the engine's own blocking events, is kept across restarts and is shown on
 * the new-tab home and in the tab tray.
 */
object TrackerStats {
    private val count = AtomicLong(0)
    private val pending = AtomicLong(0)
    private var prefs: SharedPreferences? = null
    private val main = Handler(Looper.getMainLooper())
    private var saving = false

    @JvmStatic
    fun init(context: Context) {
        if (prefs != null) return
        val saved = context.applicationContext.getSharedPreferences("browser_stats", Context.MODE_PRIVATE)
        prefs = saved
        count.set(saved.getLong("blocked", 0L) + pending.getAndSet(0L))
    }

    /** One more blocked element. May be called before [init]; those are added when it runs. */
    @JvmStatic
    fun add() {
        if (prefs == null) {
            pending.incrementAndGet()
            return
        }
        count.incrementAndGet()
        if (!saving) {
            saving = true
            main.postDelayed({
                saving = false
                prefs?.edit()?.putLong("blocked", count.get())?.apply()
            }, 3000L)
        }
    }

    @JvmStatic
    fun total(): Long = count.get() + pending.get()
}
