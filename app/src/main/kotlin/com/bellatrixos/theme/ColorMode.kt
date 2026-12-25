package com.bellatrixos.theme

import androidx.appcompat.app.AppCompatDelegate
import com.bellatrixos.database.SharedPrefs
import kotlin.math.pow

/**
 * The color mode chosen in Settings > Personalize > Colors. Light, Dark and System use
 * the fixed RunaForma colors; only Custom paints surfaces with the picked color.
 */
object ColorMode {
    const val LIGHT = 0
    const val DARK = 1
    const val SYSTEM = 2
    const val CUSTOM = 3

    private const val PREF_MODE = "system_color_scheme"
    private const val PREF_MIGRATED = "system_custom_mode_migrated"
    private const val PREF_CUSTOM_COLOR = "system_custom_accent_color"

    fun current(): Int {
        val prefs = SharedPrefs.f4755a ?: return SYSTEM
        // Before Custom was a mode, a saved color applied on top of Light/Dark/System.
        if (!prefs.getBoolean(PREF_MIGRATED, false)) {
            val edit = prefs.edit().putBoolean(PREF_MIGRATED, true)
            if (prefs.contains(PREF_CUSTOM_COLOR)) edit.putInt(PREF_MODE, CUSTOM)
            edit.apply()
        }
        return prefs.getInt(PREF_MODE, SYSTEM)
    }

    fun isCustom(): Boolean = current() == CUSTOM

    fun select(mode: Int) {
        current() // migrate first, so it can't overwrite this choice later
        SharedPrefs.f4755a?.edit()?.putInt(PREF_MODE, mode)?.apply()
    }

    /** Sets which text and icon resources are used. For Custom it follows the picked color. */
    fun applyNightMode() {
        val night = when (current()) {
            LIGHT -> AppCompatDelegate.MODE_NIGHT_NO
            DARK -> AppCompatDelegate.MODE_NIGHT_YES
            CUSTOM -> CustomAccent.get()?.let {
                if (isDarkColor(it)) AppCompatDelegate.MODE_NIGHT_YES else AppCompatDelegate.MODE_NIGHT_NO
            } ?: AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM
            else -> AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM
        }
        AppCompatDelegate.setDefaultNightMode(night)
    }

    /** True when white text contrasts better than black on [color] (WCAG luminance). */
    fun isDarkColor(color: Int): Boolean {
        fun channel(shift: Int): Double {
            val c = ((color shr shift) and 0xFF) / 255.0
            return if (c <= 0.04045) c / 12.92 else ((c + 0.055) / 1.055).pow(2.4)
        }
        return 0.2126 * channel(16) + 0.7152 * channel(8) + 0.0722 * channel(0) < 0.179
    }
}
