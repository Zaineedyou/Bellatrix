package com.bellatrixos.app_browser.widgets

import android.app.AlertDialog
import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.InputType
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.GridLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.bellatrixos.R
import com.bellatrixos.app_browser.files.TrackerStats

/**
 * The page a new tab starts on, in the manner of Firefox for Android's home: a dark blue gradient, the Firefox name
 * and logo, and the person's top sites as round tiles, ending in a tile to add one. It covers the page while the tab
 * is on a blank address and goes away as soon as the tab loads something.
 */
class NewTabHome(
    context: Context,
    private val open: (String) -> Unit,
) : FrameLayout(context) {
    private class Site(
        val title: String,
        val url: String,
    )

    private val prefs = context.getSharedPreferences("browser_home", Context.MODE_PRIVATE)
    private val tiles = GridLayout(context)
    private val blocked = TextView(context)

    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()

    init {
        background =
            GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(context.getColor(R.color.ff_tray_home_top), context.getColor(R.color.ff_tray_home_bottom)),
            )
        isClickable = true
        val column =
            LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
                setPadding(dp(16), dp(48), dp(16), dp(24))
            }
        val brand =
            LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
        brand.addView(
            ImageView(context).apply { setImageResource(R.drawable.img_app_chrome) },
            LinearLayout.LayoutParams(dp(44), dp(44)).apply { marginEnd = dp(10) },
        )
        brand.addView(
            TextView(context).apply {
                text = "Firefox"
                setTextColor(context.getColor(R.color.ff_tray_text))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 26f)
                setTypeface(typeface, Typeface.BOLD)
            },
        )
        column.addView(brand, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        tiles.columnCount = 4
        column.addView(
            tiles,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(36) },
        )
        blocked.apply {
            setTextColor(context.getColor(R.color.ff_tray_text))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            gravity = Gravity.CENTER_VERTICAL
            compoundDrawablePadding = dp(8)
            setPadding(dp(12), dp(8), dp(16), dp(8))
            setCompoundDrawablesWithIntrinsicBounds(R.drawable.ff_ic_shield, 0, 0, 0)
            background =
                GradientDrawable().apply {
                    setColor(context.getColor(R.color.ff_tray_header))
                    cornerRadius = dp(20).toFloat()
                }
        }
        column.addView(
            blocked,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(28) },
        )
        addView(ScrollView(context).apply { addView(column, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)) })
        rebuild()
        updateBlocked()
    }

    /** The count of blocked trackers is read each time the home comes into view. */
    override fun onVisibilityChanged(
        changedView: View,
        visibility: Int,
    ) {
        super.onVisibilityChanged(changedView, visibility)
        if (visibility == VISIBLE) updateBlocked()
    }

    private fun updateBlocked() {
        val total = TrackerStats.total()
        blocked.visibility = if (total > 0) VISIBLE else GONE
        blocked.text = context.getString(R.string.ff_trackers_blocked, total.toInt())
    }

    private fun sites(): MutableList<Site> {
        val saved = prefs.getString("sites", null)
        if (saved == null) {
            return mutableListOf(Site("Google", "https://www.google.com/"), Site("Wikipedia", "https://www.wikipedia.org/"))
        }
        return saved.split('\n').mapNotNull { line ->
            val parts = line.split('\t')
            if (parts.size == 2 && parts[1].isNotBlank()) Site(parts[0], parts[1]) else null
        }.toMutableList()
    }

    private fun save(list: List<Site>) {
        prefs.edit().putString("sites", list.joinToString("\n") { "${it.title.replace('\t', ' ').replace('\n', ' ')}\t${it.url}" }).apply()
    }

    private fun rebuild() {
        tiles.removeAllViews()
        val list = sites()
        for (site in list) {
            tiles.addView(
                tile(site.title, site.url == "https://www.google.com/", false) { open(site.url) },
            ).also {
                tiles.getChildAt(tiles.childCount - 1).setOnLongClickListener {
                    AlertDialog.Builder(context, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                        .setTitle(site.title)
                        .setItems(arrayOf(context.getString(R.string.ff_home_remove))) { _, _ ->
                            val current = sites()
                            current.removeAll { it.url == site.url }
                            save(current)
                            rebuild()
                        }
                        .show()
                    true
                }
            }
        }
        tiles.addView(tile(context.getString(R.string.ff_home_add_shortcut), false, true) { askForSite() })
    }

    private fun tile(
        label: String,
        google: Boolean,
        plus: Boolean,
        click: () -> Unit,
    ): View {
        val box =
            LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
                setPadding(dp(4), dp(4), dp(4), dp(8))
                setOnClickListener { click() }
                layoutParams = GridLayout.LayoutParams().apply { width = dp(80) }
            }
        val circle =
            FrameLayout(context).apply {
                background =
                    GradientDrawable().apply {
                        shape = GradientDrawable.OVAL
                        setColor(if (google) Color.WHITE else context.getColor(R.color.ff_tray_header))
                    }
            }
        if (google) {
            circle.addView(
                ImageView(context).apply { setImageResource(R.drawable.ui_browser_ic_google) },
                FrameLayout.LayoutParams(dp(30), dp(30), Gravity.CENTER),
            )
        } else {
            circle.addView(
                TextView(context).apply {
                    text = if (plus) "+" else label.take(1).uppercase()
                    setTextColor(context.getColor(R.color.ff_tray_text))
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, if (plus) 26f else 22f)
                    gravity = Gravity.CENTER
                },
                FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT),
            )
        }
        box.addView(circle, LinearLayout.LayoutParams(dp(52), dp(52)))
        box.addView(
            TextView(context).apply {
                text = label
                setTextColor(context.getColor(R.color.ff_tray_text))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                gravity = Gravity.CENTER
                maxLines = 2
                ellipsize = android.text.TextUtils.TruncateAt.END
            },
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(6) },
        )
        return box
    }

    private fun askForSite() {
        val field =
            EditText(context).apply {
                hint = context.getString(R.string.ff_home_add_hint)
                inputType = InputType.TYPE_TEXT_VARIATION_URI
                setSingleLine()
            }
        AlertDialog.Builder(context, android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setTitle(R.string.ff_home_add_title)
            .setView(field)
            .setPositiveButton(R.string.ff_home_add_ok) { _, _ ->
                val typed = field.text.toString().trim()
                if (typed.isNotEmpty() && !typed.contains(' ')) {
                    val url = if (typed.contains("://")) typed else "https://$typed"
                    val host = runCatching { android.net.Uri.parse(url).host }.getOrNull()?.removePrefix("www.") ?: typed
                    val current = sites()
                    current.add(Site(host.substringBefore('.').replaceFirstChar { it.uppercase() }.ifEmpty { host }, url))
                    save(current)
                    rebuild()
                }
            }
            .setNegativeButton(R.string.ff_home_cancel, null)
            .show()
    }
}
