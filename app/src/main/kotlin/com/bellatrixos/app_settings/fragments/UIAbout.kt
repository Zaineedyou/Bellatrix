package com.bellatrixos.app_settings.fragments

import android.app.ActivityManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.InputDevice
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.widget.TextView
import androidx.fragment.app.Fragment
import com.bellatrixos.App
import com.bellatrixos.R
import com.bellatrixos.app_settings.UISettings
import com.bellatrixos.database.SharedPrefs
import com.bellatrixos.widgets.cards.UISettingsCard
import com.bellatrixos.widgets.cards.UISettingsCardSpinnerText
import com.bellatrixos.windows.drivers.Display
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Halaman "About" pengaturan, disusun seperti About di Windows 11: device name, Device specifications, lalu Bellatrix specifications. */
class UIAbout : Fragment() {
    @JvmField var A0: TextView? = null
    @JvmField var B0: TextView? = null
    @JvmField var s0: View? = null
    @JvmField var t0: Context? = null
    @JvmField var u0: UISettings? = null
    @JvmField var v0: UISettingsCardSpinnerText? = null
    @JvmField var w0: TextView? = null
    @JvmField var x0: TextView? = null
    @JvmField var y0: TextView? = null
    @JvmField var z0: TextView? = null
    @JvmField var licenses: UISettingsCard? = null
    @JvmField var deviceName: TextView? = null
    @JvmField var processor: TextView? = null
    @JvmField var productId: TextView? = null
    @JvmField var systemType: TextView? = null
    @JvmField var penTouch: TextView? = null
    @JvmField var version: TextView? = null
    @JvmField var build: TextView? = null

    override fun onDestroyView() {
        super.onDestroyView()
        u0 = null
        v0?.setOnCardClickListener(null)
        licenses?.setOnCardClickListener(null)
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        licenses?.setOnCardClickListener {
            (t0?.applicationContext as? App)?.runtime?.showLicenses()
        }
        s0?.viewTreeObserver?.addOnGlobalLayoutListener(object : ViewTreeObserver.OnGlobalLayoutListener {
            override fun onGlobalLayout() {
                val root = s0 ?: return
                root.viewTreeObserver.removeOnGlobalLayoutListener(this)
                B0?.width = A0?.width ?: 0
                val context = t0 ?: return
                // Live Android values, read the way a monitor like btop would: the name the
                // user gave this device in Android settings (a Bellatrix rename wins), the
                // CPU from /proc/cpuinfo with core count and top clock, ANDROID_ID, the
                // input devices actually present, and the package's first install time.
                val deviceNameText = SharedPrefs.f4755a?.getString("system_user_name", null)
                    ?: Settings.Global.getString(context.contentResolver, Settings.Global.DEVICE_NAME)
                    ?: Build.MODEL
                deviceName?.text = deviceNameText
                val abi = Build.SUPPORTED_ABIS.firstOrNull().orEmpty()
                processor?.text = processorText(abi)
                val memoryInfo = ActivityManager.MemoryInfo()
                (context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager)?.getMemoryInfo(memoryInfo)
                val total = memoryInfo.totalMem / 1.073741824E9
                x0?.text = context.getString(
                    R.string.settings_about_storage_summary,
                    Math.ceil(total).toLong().toString(),
                    String.format(Locale.US, "%.1f", total)
                )
                y0?.text = Settings.Secure.getString(context.contentResolver, Settings.Secure.ANDROID_ID) ?: Build.ID
                productId?.text = Build.ID
                val abiBase = abi.substringBefore('-').ifBlank { "arm64" }
                systemType?.text = context.getString(
                    if (Build.SUPPORTED_64_BIT_ABIS.isNotEmpty()) R.string.settings_about_system_type_64 else R.string.settings_about_system_type_32,
                    abiBase
                )
                penTouch?.text = context.getString(
                    if (hasTouchOrStylus()) R.string.settings_about_pen_touch_yes else R.string.settings_about_pen_touch_no
                )
                val info = try {
                    context.packageManager.getPackageInfo(context.packageName, 0)
                } catch (_: PackageManager.NameNotFoundException) {
                    null
                }
                // The real package version, not the static app_ui_version string (which went stale at 3.4.7).
                version?.text = info?.versionName ?: version?.text
                build?.text = info?.versionCode?.toString()
                z0?.text = info?.firstInstallTime?.let {
                    SimpleDateFormat("dd-MM-yyyy", Locale.getDefault()).format(Date(it))
                }
                v0?.setTitle(deviceNameText)
                v0?.setSubtitle(Display.a(context))
                v0?.setOnCardClickListener(ViewOnClickListenerC0052a(0, this@UIAbout))
            }
        })
    }

    /** "Snapdragon … (8 cores, up to 3.20 GHz)" from /proc/cpuinfo, with Build fields as fallback. */
    private fun processorText(abi: String): String {
        val cpuInfo = runCatching { File("/proc/cpuinfo").readLines() }.getOrDefault(emptyList())
        val model = cpuInfo.firstOrNull { it.startsWith("model name", ignoreCase = true) }
            ?.substringAfter(':')?.trim()
            ?: cpuInfo.firstOrNull { it.startsWith("Hardware", ignoreCase = true) }
                ?.substringAfter(':')?.trim()
            ?: Build.HARDWARE
        val cores = Runtime.getRuntime().availableProcessors()
        val maxFreqKHz = runCatching {
            File("/sys/devices/system/cpu/cpu0/cpufreq/cpuinfo_max_freq").readText().trim().toLong()
        }.getOrNull() ?: 0L
        val parts = mutableListOf<String>()
        if (model.isNotBlank()) parts.add(model)
        if (abi.isNotBlank()) parts.add(abi)
        val facts = mutableListOf<String>()
        if (cores > 0) facts.add("$cores cores")
        if (maxFreqKHz > 0) facts.add(String.format(Locale.US, "up to %.2f GHz", maxFreqKHz / 1_000_000.0))
        if (facts.isNotEmpty()) parts.add(facts.joinToString(", "))
        return parts.joinToString(" · ").ifBlank { "- -" }
    }

    /** True when a touchscreen or stylus input device is actually attached, like Windows reports. */
    private fun hasTouchOrStylus(): Boolean =
        InputDevice.getDeviceIds().any { id ->
            val device = InputDevice.getDevice(id) ?: return@any false
            (device.sources and InputDevice.SOURCE_TOUCHSCREEN) != 0 ||
                (device.sources and InputDevice.SOURCE_STYLUS) != 0
        }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        val view = inflater.inflate(R.layout.settings_about, container, false)
        s0 = view
        t0 = view.context
        u0 = parentFragment as? UISettings
        w0 = view.findViewById(R.id.about_brand)
        v0 = view.findViewById(R.id.about_name)
        x0 = view.findViewById(R.id.about_ram)
        A0 = view.findViewById(R.id.about_ram_title)
        y0 = view.findViewById(R.id.about_id)
        z0 = view.findViewById(R.id.about_installed_date)
        B0 = view.findViewById(R.id.about_installed_title)
        licenses = view.findViewById(R.id.about_licenses)
        deviceName = view.findViewById(R.id.about_device_name)
        processor = view.findViewById(R.id.about_processor)
        productId = view.findViewById(R.id.about_product_id)
        systemType = view.findViewById(R.id.about_system_type)
        penTouch = view.findViewById(R.id.about_pen_touch)
        version = view.findViewById(R.id.about_version)
        build = view.findViewById(R.id.about_build)
        return view
    }
}
