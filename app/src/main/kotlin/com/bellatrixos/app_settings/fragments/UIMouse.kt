package com.bellatrixos.app_settings.fragments

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.widget.SeekBar
import androidx.fragment.app.Fragment
import com.bellatrixos.R
import com.bellatrixos.interfaces.MainActivityIn
import com.bellatrixos.variables.Global
import com.bellatrixos.widgets.cards.UISettingsCardSeekBar
import com.bellatrixos.widgets.cards.UISettingsCardSpinner

/** Halaman mouse. */
class UIMouse : Fragment() {
    @JvmField var s0: View? = null
    @JvmField var t0: Context? = null
    @JvmField var u0: MainActivityIn? = null
    @JvmField var v0: UISettingsCardSpinner? = null
    @JvmField var w0: UISettingsCardSeekBar? = null

    /** The slider was moved before WRITE_SETTINGS was granted; apply it once the user returns with the grant. */
    private var pendingSpeed: Int? = null

    override fun onDestroyView() {
        super.onDestroyView()
        u0 = null
    }

    override fun onResume() {
        super.onResume()
        val speed = pendingSpeed ?: return
        pendingSpeed = null
        val context = t0 ?: return
        if (Settings.System.canWrite(context)) {
            applySpeed(context, speed)
        }
    }

    private fun applySpeed(context: Context, speed: Int) {
        try {
            Settings.System.putInt(context.contentResolver, "pointer_speed", speed)
        } catch (_: Exception) {
            // The system refused the write; the slider keeps showing the current value.
        }
    }

    private fun readSpeed(context: Context): Int =
        try {
            Settings.System.getInt(context.contentResolver, "pointer_speed", 0)
        } catch (_: Settings.SettingNotFoundException) {
            0
        }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        val root = s0 ?: return
        root.viewTreeObserver.addOnGlobalLayoutListener(object : ViewTreeObserver.OnGlobalLayoutListener {
            override fun onGlobalLayout() {
                root.viewTreeObserver.removeOnGlobalLayoutListener(this)
                val context = t0 ?: return
                w0?.setProgressMax(14)
                w0?.setProgressValue(readSpeed(context) + 7)
                w0?.setItemSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                    override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                        w0?.setProgressTxt(progress)
                        if (!fromUser) return
                        val speed = progress - 7
                        if (Settings.System.canWrite(context)) {
                            applySpeed(context, speed)
                        } else {
                            pendingSpeed = speed
                        }
                    }

                    override fun onStartTrackingTouch(seekBar: SeekBar?) {}

                    override fun onStopTrackingTouch(seekBar: SeekBar?) {
                        if (Settings.System.canWrite(context)) return
                        // Ask once, when the drag ends: Android's "Modify system settings" screen
                        // for this app. onResume applies the pending speed if the user granted it.
                        val intent = Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS).apply {
                            data = Uri.parse("package:" + context.packageName)
                        }
                        try {
                            context.startActivity(intent)
                        } catch (_: Exception) {
                            pendingSpeed = null
                        }
                    }
                })
                v0?.setArray(
                    arrayOf(
                        context.getString(R.string.settings_mouse_click_single),
                        context.getString(R.string.settings_mouse_click_double)
                    )
                )
                v0?.setSelection(if (Global.p != 0) 1 else 0)
                v0?.setItemSelectListener(C0054c(6, this@UIMouse))
            }
        })
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        val view = inflater.inflate(R.layout.settings_mouse, container, false)
        s0 = view
        val context = view.context
        t0 = context
        u0 = context as? MainActivityIn
        v0 = view.findViewById(R.id.spinnerClickBehavior)
        w0 = view.findViewById(R.id.seekBarPointerSpeed)
        return view
    }
}
