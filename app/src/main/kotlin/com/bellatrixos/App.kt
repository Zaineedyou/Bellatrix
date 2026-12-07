package com.bellatrixos

import android.content.Context
import android.content.res.Configuration
import android.content.res.Resources
import com.bellatrixos.system.AppLanguage
import org.mozilla.fenix.FenixApplication

open class App : FenixApplication() {
    val runtime by lazy { Runtime(this) }

    override fun attachBaseContext(base: Context) {
        super.attachBaseContext(base)
        AppLanguage.load(this, base)
    }

    /** In the language picked in settings, if one is: what the app's context reads its text from. */
    override fun getResources(): Resources = AppLanguage.resources(baseContext, super.getResources())

    override fun onCreate() {
        super.onCreate()
        CrashLog.install(this)
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        // Android has set the default Locale back to the phone's; the widgets' callbacks below read it.
        AppLanguage.applyDefault()
        super.onConfigurationChanged(newConfig)
    }
}
