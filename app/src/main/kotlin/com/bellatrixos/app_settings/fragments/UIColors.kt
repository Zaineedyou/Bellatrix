package com.bellatrixos.app_settings.fragments

import android.app.Activity
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.animation.Animation
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.fragment.app.Fragment
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.bellatrixos.R
import com.bellatrixos.app_settings.adapters.ColorPickerAdapter
import com.bellatrixos.app_settings.views.HueSliderView
import com.bellatrixos.app_settings.views.SatValPickerView
import com.bellatrixos.interfaces.MainActivityIn
import com.bellatrixos.theme.AccentTheme
import com.bellatrixos.theme.ColorMode
import com.bellatrixos.theme.CustomAccent
import com.bellatrixos.widgets.cards.UISettingsCardSpinner
import com.bellatrixos.widgets.cards.UISettingsCardSwitch
import com.bellatrixos.widgets.cards.UISettingsCardSwitchCompact

/** Halaman warna aksen dengan pemilih warna bebas (HSV + hex + recent swatches). */
class UIColors : Fragment() {
    @JvmField var A0: GridLayoutManager? = null
    @JvmField var B0: UISettingsCardSpinner? = null
    @JvmField var C0: UISettingsCardSwitch? = null
    @JvmField var D0: UISettingsCardSwitchCompact? = null
    @JvmField var s0: Context? = null
    @JvmField var t0: Int = 0
    @JvmField var u0: Animation? = null
    @JvmField var v0: List<String>? = null
    @JvmField var w0: RecyclerView? = null
    @JvmField var x0: MainActivityIn? = null
    @JvmField var y0: ColorPickerAdapter? = null
    @JvmField var z0: ImageView? = null

    private var colorPreview: View? = null
    private var hexInput: EditText? = null
    private var applyButton: TextView? = null
    private var recentRow: LinearLayout? = null
    private var satValPicker: SatValPickerView? = null
    private var hueSlider: HueSliderView? = null

    private val hsv = FloatArray(3)
    private var selectedColor: Int = 0xFF0078D4.toInt()
    private var syncingHex: Boolean = false

    override fun onDestroyView() {
        super.onDestroyView()
        x0 = null
        y0?.A = null
        y0 = null
        colorPreview = null
        hexInput = null
        applyButton = null
        recentRow = null
        satValPicker = null
        hueSlider = null
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        z0?.clipToOutline = true
        z0?.setImageBitmap(x0?.G())
        AccentTheme.applyCardTree(view)
        showPickerFor(view, ColorMode.current())

        val context = s0 ?: view.context
        selectedColor = AccentTheme.resolveAccent(context)
        Color.colorToHSV(selectedColor, hsv)
        bindPicker(context)
        renderRecentSwatches(context)
        syncControlsFromColor(selectedColor, updateHex = true)

        view.postDelayed(l(this, 0), 380L)
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?,
    ): View {
        val view = inflater.inflate(R.layout.settings_colors, container, false)
        val context = view.context
        s0 = context
        x0 = context as? MainActivityIn
        t0 = (container ?: view).resources.configuration.orientation
        D0 = view.findViewById(R.id.switch_ui_accent)
        C0 = view.findViewById(R.id.switch_ui_blur)
        B0 = view.findViewById(R.id.spinner_app_scheme)
        z0 = view.findViewById(R.id.desktop_wallpaper)
        colorPreview = view.findViewById(R.id.color_default)
        hexInput = view.findViewById(R.id.color_hex_input)
        applyButton = view.findViewById(R.id.color_apply_btn)
        recentRow = view.findViewById(R.id.color_recent_row)
        satValPicker = view.findViewById(R.id.color_sv_picker)
        hueSlider = view.findViewById(R.id.color_hue_slider)
        return view
    }

    /** The picker and its switch only exist in Custom mode; the other modes have fixed colors. */
    private fun showPickerFor(view: View, mode: Int) {
        val visibility = if (mode == ColorMode.CUSTOM) View.VISIBLE else View.GONE
        val root = view as? ViewGroup ?: return
        for (i in 0 until root.childCount) {
            val child = root.getChildAt(i)
            if (child.tag == "accent_card" || child.id == R.id.switch_ui_accent) child.visibility = visibility
        }
    }

    fun selectMode(mode: Int) {
        if (mode == ColorMode.current()) return
        val context = s0 ?: return
        ColorMode.select(mode)
        if (mode == ColorMode.CUSTOM && CustomAccent.get() == null) {
            CustomAccent.save(AccentTheme.resolveAccent(context))
        }
        view?.let { showPickerFor(it, mode) }
        ColorMode.applyNightMode()
        x0?.n()
    }

    private fun bindPicker(context: Context) {
        satValPicker?.onSatValChanged = { s, v, finished ->
            hsv[1] = s
            hsv[2] = v
            val color = Color.HSVToColor(hsv)
            selectedColor = color
            syncControlsFromColor(color, updateHex = true)
            previewColor(color)
            if (finished) commitColor(context, color)
        }

        hueSlider?.onHueChanged = { h, finished ->
            hsv[0] = h
            satValPicker?.setHue(h)
            val color = Color.HSVToColor(hsv)
            selectedColor = color
            syncControlsFromColor(color, updateHex = true)
            previewColor(color)
            if (finished) commitColor(context, color)
        }

        hexInput?.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) {
                if (syncingHex) return
                val parsed = CustomAccent.parseHex(s?.toString()) ?: return
                selectedColor = parsed
                Color.colorToHSV(parsed, hsv)
                syncControlsFromColor(parsed, updateHex = false)
                previewColor(parsed)
            }
        })

        hexInput?.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_DONE) {
                applyCurrentHex(context)
                true
            } else {
                false
            }
        }

        applyButton?.setOnClickListener {
            applyCurrentHex(context)
        }
    }

    private fun applyCurrentHex(context: Context) {
        val parsed = CustomAccent.parseHex(hexInput?.text?.toString()) ?: selectedColor
        selectedColor = parsed
        Color.colorToHSV(parsed, hsv)
        syncControlsFromColor(parsed, updateHex = true)
        commitColor(context, parsed)
    }

    private fun syncControlsFromColor(color: Int, updateHex: Boolean) {
        colorPreview?.backgroundTintList = ColorStateList.valueOf(color)
        satValPicker?.setHue(hsv[0])
        satValPicker?.setSatVal(hsv[1], hsv[2])
        hueSlider?.setHue(hsv[0])

        applyButton?.let { btn ->
            val bg = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 8f * btn.resources.displayMetrics.density
                setColor(color)
            }
            btn.background = bg
            btn.setTextColor(CustomAccent.contrastColor(color))
        }

        if (updateHex) {
            val formatted = CustomAccent.formatHex(color)
            val input = hexInput ?: return
            if (input.text?.toString() != formatted) {
                syncingHex = true
                input.setText(formatted)
                input.setSelection(formatted.length)
                syncingHex = false
            }
        }
    }

    private fun renderRecentSwatches(context: Context) {
        val row = recentRow ?: return
        row.removeAllViews()
        val density = context.resources.displayMetrics.density
        val size = (34f * density).toInt()
        val corner = 6f * density
        val activeHex = CustomAccent.formatHex(selectedColor)
        val recents = CustomAccent.recentColors()

        recents.forEachIndexed { index, hex ->
            val swatchColor = CustomAccent.parseHex(hex) ?: return@forEachIndexed
            val isSelected = hex.equals(activeHex, ignoreCase = true)

            val container = FrameLayout(context).apply {
                layoutParams = LinearLayout.LayoutParams(size, size).apply {
                    if (index < recents.lastIndex) marginEnd = (13.6f * density).toInt()
                }
                background = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = corner
                    setColor(swatchColor)
                }
                isClickable = true
                isFocusable = true
                contentDescription = hex
                setOnClickListener {
                    selectedColor = swatchColor
                    Color.colorToHSV(swatchColor, hsv)
                    syncControlsFromColor(swatchColor, updateHex = true)
                    commitColor(context, swatchColor)
                }
            }

            if (isSelected) {
                val check = ImageView(context).apply {
                    layoutParams = FrameLayout.LayoutParams(
                        (20f * density).toInt(),
                        (20f * density).toInt(),
                        Gravity.CENTER,
                    )
                    setImageDrawable(ContextCompat.getDrawable(context, R.drawable.menu_ic_checkmark_20_filled)?.mutate())
                    imageTintList = ColorStateList.valueOf(CustomAccent.contrastColor(swatchColor))
                }
                container.addView(check)
            }
            row.addView(container)
        }
    }

    private fun previewColor(color: Int) {
        if (!AccentTheme.isEnabled()) return
        val act: Activity = activity ?: return
        AccentTheme.applyTaskbar(act.findViewById(R.id.taskBar), true, color)
        val drawer = act.findViewById<View>(R.id.startMenuBg)
        AccentTheme.applyDrawer(
            drawer,
            drawer?.findViewById(R.id.startMenuSearchBG),
            drawer?.findViewById(R.id.startMenuFooter),
            true,
            color,
        )
        AccentTheme.applyOpenWindows(act.findViewById(R.id.apps_window), true, color)
    }

    private fun commitColor(context: Context, color: Int) {
        CustomAccent.save(color)
        ColorMode.applyNightMode()
        renderRecentSwatches(context)
        x0?.n()
    }
}
