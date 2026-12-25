package com.bellatrixos.theme

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import androidx.appcompat.widget.SwitchCompat
import androidx.core.content.ContextCompat
import androidx.core.graphics.ColorUtils
import com.bellatrixos.R
import com.bellatrixos.database.SharedPrefs
import java.util.Locale

/**
 * Storage and helpers for arbitrary hex accent colors chosen in
 * Settings > Personalize > Colors.
 */
object CustomAccent {
    private const val PREF_COLOR = "system_custom_accent_color"
    private const val PREF_RECENTS = "system_recent_accent_colors"
    private const val MAX_RECENTS = 6

    private val DEFAULT_PRESETS = listOf(
        "#b4bac1",
        "#8b696b",
        "#9ad2b6",
        "#d5d8a8",
        "#d3b0c4",
        "#34235b",
    )

    private val HEX_REGEX = Regex("^#?([0-9a-fA-F]{6})$")

    /** Representative built-in styles so XML `?colorPrimary` resources approximate any custom hex. */
    private val STYLE_ANCHORS = listOf(
        0xFFFFB900.toInt() to R.style.ThemeColorYellow0,
        0xFFFF8C00.toInt() to R.style.ThemeColorYellow1,
        0xFFF7630C.toInt() to R.style.ThemeColorOrange0,
        0xFFDA3B01.toInt() to R.style.ThemeColorBrown1,
        0xFFE81123.toInt() to R.style.ThemeColorRed4,
        0xFFFF4343.toInt() to R.style.ThemeColorRed2,
        0xFFEA005E.toInt() to R.style.ThemeColorPink0,
        0xFFE3008C.toInt() to R.style.ThemeColorPink2,
        0xFFC239B3.toInt() to R.style.ThemeColorPink4,
        0xFFB146C2.toInt() to R.style.ThemeColorPurple2,
        0xFF744DA9.toInt() to R.style.ThemeColorPurple1,
        0xFF6B69D6.toInt() to R.style.ThemeColorBlue3,
        0xFF0078D4.toInt() to R.style.ThemeColorDefault,
        0xFF00B7C3.toInt() to R.style.ThemeColorCyan2,
        0xFF00B294.toInt() to R.style.ThemeColorGreen0,
        0xFF00CC6A.toInt() to R.style.ThemeColorGreen2,
        0xFF107C10.toInt() to R.style.ThemeColorGreen5,
        0xFF68768A.toInt() to R.style.ThemeColorGrey2,
        0xFF7A7574.toInt() to R.style.ThemeColorGrey0,
    )

    @JvmStatic
    fun parseHex(raw: String?): Int? {
        val match = HEX_REGEX.matchEntire(raw?.trim().orEmpty()) ?: return null
        return runCatching { Color.parseColor("#${match.groupValues[1]}") }.getOrNull()
    }

    @JvmStatic
    fun formatHex(color: Int): String =
        String.format(Locale.US, "#%06x", color and 0x00FFFFFF)

    @JvmStatic
    fun get(): Int? =
        if (!ColorMode.isCustom()) null
        else SharedPrefs.f4755a?.getString(PREF_COLOR, null)?.let(::parseHex)

    @JvmStatic
    fun save(color: Int) {
        val prefs = SharedPrefs.f4755a ?: return
        val hex = formatHex(color)
        val updated = buildList {
            add(hex)
            for (entry in recentColors()) {
                if (!entry.equals(hex, ignoreCase = true) && size < MAX_RECENTS) add(entry)
            }
        }
        prefs.edit()
            .putString(PREF_COLOR, hex)
            .putString(PREF_RECENTS, updated.joinToString(","))
            .apply()
    }

    @JvmStatic
    fun clear() {
        SharedPrefs.f4755a?.edit()?.remove(PREF_COLOR)?.apply()
    }

    @JvmStatic
    fun recentColors(): List<String> {
        val saved = SharedPrefs.f4755a
            ?.getString(PREF_RECENTS, null)
            ?.split(",")
            ?.mapNotNull { parseHex(it)?.let(::formatHex) }
            .orEmpty()
        val result = ArrayList<String>(MAX_RECENTS)
        for (hex in saved) {
            if (result.size < MAX_RECENTS && result.none { it.equals(hex, ignoreCase = true) }) {
                result.add(hex)
            }
        }
        for (fallback in DEFAULT_PRESETS) {
            if (result.size < MAX_RECENTS && result.none { it.equals(fallback, ignoreCase = true) }) {
                result.add(fallback)
            }
        }
        return result
    }

    @JvmStatic
    fun nearestThemeStyle(color: Int): Int {
        val r = Color.red(color)
        val g = Color.green(color)
        val b = Color.blue(color)
        return STYLE_ANCHORS.minByOrNull { (anchor, _) ->
            val dr = r - Color.red(anchor)
            val dg = g - Color.green(anchor)
            val db = b - Color.blue(anchor)
            dr * dr + dg * dg + db * db
        }?.second ?: R.style.ThemeColorDefault
    }

    @JvmStatic
    fun contrastColor(bgColor: Int): Int =
        if (ColorUtils.calculateLuminance(bgColor) > 0.45) 0xFF141414.toInt() else Color.WHITE

    @JvmStatic
    fun switchTrack(context: Context, accent: Int = AccentTheme.resolveAccent(context)): Drawable {
        val density = context.resources.displayMetrics.density
        val radius = 26f * density
        val width = (46f * density).toInt()
        val height = (24f * density).toInt()
        val stroke = density.toInt().coerceAtLeast(1)

        val checked = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = radius
            setSize(width, height)
            setColor(accent)
        }
        val unchecked = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = radius
            setSize(width, height)
            setColor(0x1A888888)
            setStroke(stroke, ContextCompat.getColor(context, R.color.widget_switch_unchecked_border))
        }
        val activated = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = radius
            setSize(width, height)
            setStroke(stroke, accent)
        }
        return StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_activated), activated)
            addState(intArrayOf(android.R.attr.state_checked), checked)
            addState(intArrayOf(-android.R.attr.state_checked), unchecked)
            addState(IntArray(0), unchecked)
        }
    }

    @JvmStatic
    @JvmOverloads
    fun applySwitchTint(switch: SwitchCompat?, accent: Int? = null) {
        val target = switch ?: return
        val color = accent ?: AccentTheme.resolveAccent(target.context)
        target.trackDrawable = switchTrack(target.context, color)
    }
}
