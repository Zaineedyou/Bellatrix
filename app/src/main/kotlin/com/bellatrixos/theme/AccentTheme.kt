package com.bellatrixos.theme

import android.content.Context
import android.content.res.Configuration
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.graphics.drawable.StateListDrawable
import android.os.Build
import android.util.TypedValue
import android.view.View
import android.view.ViewGroup
import androidx.appcompat.widget.SwitchCompat
import androidx.core.content.ContextCompat
import androidx.core.graphics.ColorUtils
import com.bellatrixos.R
import com.bellatrixos.database.SharedPrefs
import com.bellatrixos.widgets.FloatingLayout

/**
 * Derives and applies a cohesive surface palette from the selected accent color
 * (Settings > Personalize > Colors) across the taskbar, app drawer, Settings,
 * popups, and floating windows.
 */
object AccentTheme {
    data class Palette(
        val accent: Int,
        val surface: Int,
        val drawer: Int,
        val drawerBar: Int,
        val taskbar: Int,
        val popup: Int,
        val card: Int,
        val border: Int,
        val navBg: Int,
    )

    @JvmStatic
    fun isEnabled(): Boolean = SharedPrefs.f4755a != null && SharedPrefs.b()

    @JvmStatic
    fun isDark(context: Context): Boolean =
        (context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES

    @JvmStatic
    fun resolveAccent(context: Context): Int {
        CustomAccent.get()?.let { return it }
        val typed = TypedValue()
        if (context.theme.resolveAttribute(androidx.appcompat.R.attr.colorPrimary, typed, true)) {
            if (typed.resourceId != 0) {
                return runCatching { ContextCompat.getColor(context, typed.resourceId) }
                    .getOrElse { typed.data }
            }
            if (typed.data != 0) return typed.data
        }
        return ContextCompat.getColor(context, R.color.color_primary_default)
    }

    @JvmStatic
    @JvmOverloads
    fun palette(context: Context, accentOverride: Int? = null): Palette {
        val accent = accentOverride ?: resolveAccent(context)
        return if (isDark(context)) {
            Palette(
                accent = accent,
                surface = ColorUtils.blendARGB(0xFF181818.toInt(), accent, 0.22f),
                drawer = ColorUtils.blendARGB(0xFF1A1A1A.toInt(), accent, 0.26f),
                drawerBar = ColorUtils.setAlphaComponent(
                    ColorUtils.blendARGB(0xFF121212.toInt(), accent, 0.24f),
                    0xCC,
                ),
                taskbar = ColorUtils.blendARGB(0xFF141414.toInt(), accent, 0.28f),
                popup = ColorUtils.blendARGB(0xFF1C1C1C.toInt(), accent, 0.26f),
                card = ColorUtils.setAlphaComponent(
                    ColorUtils.blendARGB(0xFF262626.toInt(), accent, 0.20f),
                    0xCC,
                ),
                border = ColorUtils.blendARGB(0xFF3A3A3A.toInt(), accent, 0.45f),
                navBg = ColorUtils.setAlphaComponent(
                    ColorUtils.blendARGB(0xFF121212.toInt(), accent, 0.20f),
                    0xE6,
                ),
            )
        } else {
            Palette(
                accent = accent,
                surface = ColorUtils.blendARGB(0xFFF6F6F6.toInt(), accent, 0.14f),
                drawer = ColorUtils.blendARGB(0xFFF3F3F3.toInt(), accent, 0.16f),
                drawerBar = ColorUtils.setAlphaComponent(
                    ColorUtils.blendARGB(0xFFECECEC.toInt(), accent, 0.18f),
                    0xCC,
                ),
                taskbar = ColorUtils.blendARGB(0xFFEEEEEE.toInt(), accent, 0.20f),
                popup = ColorUtils.blendARGB(0xFFF7F7F7.toInt(), accent, 0.16f),
                card = ColorUtils.setAlphaComponent(
                    ColorUtils.blendARGB(0xFFFFFFFF.toInt(), accent, 0.10f),
                    0xCC,
                ),
                border = ColorUtils.blendARGB(0xFFCFCFCF.toInt(), accent, 0.38f),
                navBg = ColorUtils.setAlphaComponent(
                    ColorUtils.blendARGB(0xFFEEEEEE.toInt(), accent, 0.15f),
                    0xE6,
                ),
            )
        }
    }

    /** Translucent tint for legacy `Global.c` consumers. */
    @JvmStatic
    fun tintValue(context: Context): Int =
        ColorUtils.setAlphaComponent(resolveAccent(context), if (isDark(context)) 52 else 36)

    @JvmStatic
    @JvmOverloads
    fun applyTaskbar(view: View?, enabled: Boolean = isEnabled(), accentOverride: Int? = null) {
        val bar = view ?: return
        bar.backgroundTintList = null
        if (!enabled) {
            bar.background = ContextCompat.getDrawable(bar.context, R.drawable.ui_taskbar_bg_portrait)
            return
        }
        val p = palette(bar.context, accentOverride)
        val bg = bar.background?.mutate() ?: ContextCompat.getDrawable(bar.context, R.drawable.ui_taskbar_bg_portrait)?.mutate()
        tintLayerFill(bg, 0, p.taskbar, null, 0)
        bar.background = bg
    }

    @JvmStatic
    @JvmOverloads
    fun applyDrawer(
        root: View?,
        header: View? = null,
        footer: View? = null,
        enabled: Boolean = isEnabled(),
        accentOverride: Int? = null,
    ) {
        val drawer = root ?: return
        val ctx = drawer.context
        drawer.backgroundTintList = null
        if (!enabled) {
            drawer.background = ContextCompat.getDrawable(ctx, R.drawable.app_startmenu_dialog_bg)
            drawer.foreground = ContextCompat.getDrawable(ctx, R.drawable.app_startmenu_dialog_border)
            header?.background = ContextCompat.getDrawable(ctx, R.drawable.app_startmenu_dialog_bg_header)
            footer?.background = ContextCompat.getDrawable(ctx, R.drawable.app_startmenu_dialog_bg_footer)
            return
        }
        val p = palette(ctx, accentOverride)
        val stroke = strokePx(ctx)
        val bg = drawer.background?.mutate() ?: ContextCompat.getDrawable(ctx, R.drawable.app_startmenu_dialog_bg)?.mutate()
        tintGradient(bg, p.drawer, p.border, stroke)
        drawer.background = bg

        val fg = drawer.foreground?.mutate() ?: ContextCompat.getDrawable(ctx, R.drawable.app_startmenu_dialog_border)?.mutate()
        if (fg is GradientDrawable) fg.setStroke(stroke, p.border)
        drawer.foreground = fg

        header?.let { view ->
            val hBg = view.background?.mutate() ?: ContextCompat.getDrawable(ctx, R.drawable.app_startmenu_dialog_bg_header)?.mutate()
            tintLayerFill(hBg, 0, p.drawerBar, null, 0)
            tintLayerFill(hBg, 1, p.border, null, 0)
            view.background = hBg
        }
        footer?.let { view ->
            val fBg = view.background?.mutate() ?: ContextCompat.getDrawable(ctx, R.drawable.app_startmenu_dialog_bg_footer)?.mutate()
            tintLayerFill(fBg, 0, p.border, null, 0)
            tintLayerFill(fBg, 1, p.drawerBar, null, 0)
            view.background = fBg
        }
    }

    @JvmStatic
    @JvmOverloads
    fun applyPopup(
        view: View?,
        enabled: Boolean = isEnabled(),
        bgRes: Int = R.drawable.widget_popup_bg,
        fgRes: Int = 0,
    ) {
        val target = view ?: return
        val ctx = target.context
        target.backgroundTintList = null
        if (!enabled) {
            target.background = ContextCompat.getDrawable(ctx, bgRes)
            if (fgRes != 0) target.foreground = ContextCompat.getDrawable(ctx, fgRes)
            return
        }
        val p = palette(ctx)
        val stroke = strokePx(ctx)
        val bg = target.background?.mutate() ?: ContextCompat.getDrawable(ctx, bgRes)?.mutate()
        tintGradient(bg, p.popup, p.border, stroke)
        target.background = bg
        if (fgRes != 0) {
            val fg = target.foreground?.mutate() ?: ContextCompat.getDrawable(ctx, fgRes)?.mutate()
            if (fg is GradientDrawable) fg.setStroke(stroke, p.border)
            target.foreground = fg
        }
    }

    @JvmStatic
    fun popupBackground(context: Context, enabled: Boolean = isEnabled()): Drawable? {
        val base = ContextCompat.getDrawable(context, R.drawable.widget_popup_bg)?.mutate() ?: return null
        if (enabled) {
            val p = palette(context)
            tintGradient(base, p.popup, p.border, strokePx(context))
        }
        return base
    }

    @JvmStatic
    @JvmOverloads
    fun applyWindow(layout: FloatingLayout, enabled: Boolean = isEnabled(), accentOverride: Int? = null) {
        val ctx = layout.context
        if (!enabled) {
            val fill = ContextCompat.getColor(ctx, R.color.app_dialog_bg)
            val border = ContextCompat.getColor(ctx, R.color.app_dialog_border_app)
            layout.applyThemeColors(fill, border)
            return
        }
        val p = palette(ctx, accentOverride)
        layout.applyThemeColors(p.surface, p.border)
    }

    @JvmStatic
    @JvmOverloads
    fun applySettingsNav(view: View?, enabled: Boolean = isEnabled(), accentOverride: Int? = null) {
        val nav = view ?: return
        val ctx = nav.context
        if (!enabled) {
            nav.background = ContextCompat.getDrawable(ctx, R.drawable.ui_settings_nav_dialog_bg)
            return
        }
        val p = palette(ctx, accentOverride)
        val bg = nav.background?.mutate() ?: ContextCompat.getDrawable(ctx, R.drawable.ui_settings_nav_dialog_bg)?.mutate()
        tintGradient(bg, p.navBg, null, 0)
        nav.background = bg
    }

    @JvmStatic
    @JvmOverloads
    fun applyCard(view: View?, enabled: Boolean = isEnabled(), accentOverride: Int? = null) {
        val card = view ?: return
        val bg = card.background?.mutate() ?: return
        if (!enabled) {
            val fill = ContextCompat.getColor(card.context, R.color.ui_card_bg)
            val border = ContextCompat.getColor(card.context, R.color.ui_card_border_alpha)
            tintCardDrawable(bg, fill, border, strokePx(card.context))
            card.background = bg
            return
        }
        val p = palette(card.context, accentOverride)
        tintCardDrawable(bg, p.card, p.border, strokePx(card.context))
        card.background = bg
    }

    @JvmStatic
    @JvmOverloads
    fun applyOpenWindows(container: ViewGroup?, enabled: Boolean = isEnabled(), accentOverride: Int? = null) {
        val root = container ?: return
        for (i in 0 until root.childCount) {
            val child = root.getChildAt(i)
            when (child) {
                is FloatingLayout -> {
                    applyWindow(child, enabled, accentOverride)
                    child.findViewById<View>(R.id.settings_navigation)?.let {
                        applySettingsNav(it, enabled, accentOverride)
                    }
                    applyCardTree(child, enabled, accentOverride)
                }
                is ViewGroup -> applyOpenWindows(child, enabled, accentOverride)
            }
        }
    }

    @JvmStatic
    @JvmOverloads
    fun applyCardTree(root: View?, enabled: Boolean = isEnabled(), accentOverride: Int? = null) {
        val view = root ?: return
        if (view is SwitchCompat && accentOverride != null) {
            CustomAccent.applySwitchTint(view, accentOverride)
            return
        }
        if (view.id == R.id.btn_ui_card || view.tag == "accent_card") {
            applyCard(view, enabled, accentOverride)
        }
        if (view is ViewGroup) {
            for (i in 0 until view.childCount) {
                applyCardTree(view.getChildAt(i), enabled, accentOverride)
            }
        }
    }

    private fun strokePx(context: Context): Int =
        (context.resources.displayMetrics.density).toInt().coerceAtLeast(1)

    private fun tintGradient(drawable: Drawable?, fill: Int, strokeColor: Int?, strokeWidth: Int) {
        if (drawable is GradientDrawable) {
            drawable.setColor(fill)
            if (strokeColor != null) drawable.setStroke(strokeWidth, strokeColor)
        }
    }

    private fun tintLayerFill(
        drawable: Drawable?,
        layerIndex: Int,
        fill: Int,
        strokeColor: Int?,
        strokeWidth: Int,
    ) {
        if (drawable is LayerDrawable && layerIndex in 0 until drawable.numberOfLayers) {
            val child = drawable.getDrawable(layerIndex)?.mutate() ?: return
            tintGradient(child, fill, strokeColor, strokeWidth)
            drawable.setDrawable(layerIndex, child)
        } else if (layerIndex == 0) {
            tintGradient(drawable, fill, strokeColor, strokeWidth)
        }
    }

    private fun tintCardDrawable(drawable: Drawable, fill: Int, strokeColor: Int, strokeWidth: Int) {
        when (drawable) {
            is GradientDrawable -> tintGradient(drawable, fill, strokeColor, strokeWidth)
            is LayerDrawable -> tintLayerFill(drawable, 0, fill, strokeColor, strokeWidth)
            is StateListDrawable -> {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && drawable.stateCount > 0) {
                    val base = drawable.getStateDrawable(drawable.stateCount - 1)?.mutate() ?: return
                    tintCardDrawable(base, fill, strokeColor, strokeWidth)
                }
            }
        }
    }
}
