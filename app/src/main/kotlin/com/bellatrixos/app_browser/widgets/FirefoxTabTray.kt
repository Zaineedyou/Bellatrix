package com.bellatrixos.app_browser.widgets

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.GridLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.bellatrixos.R
import com.bellatrixos.app_browser.UIBrowser
import com.bellatrixos.app_browser.UIBrowserTab

/**
 * Firefox for Android's tab tray, over the page area: the tray's tab row on top (the open tabs, with their count,
 * selected), a grid of tab cards with a close button each, and a round-cornered "+" button for a new tab. The private
 * and synced-tabs buttons are drawn as Firefox has them but this browser has no such tabs, so they are dimmed.
 */
class FirefoxTabTray(
    context: Context,
    private val browser: UIBrowser,
) : FrameLayout(context) {
    private val grid = GridLayout(context)
    private val count = TextView(context)
    private val empty = TextView(context)
    private val scroll = ScrollView(context)
    private var columns = 0

    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()

    init {
        setBackgroundColor(Color.parseColor("#1C1B22"))
        isClickable = true
        val column = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        column.addView(tabRow(), LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(48)))
        scroll.addView(grid, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        scroll.setPadding(dp(8), dp(8), dp(8), dp(88))
        scroll.clipToPadding = false
        column.addView(scroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        addView(column, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))

        empty.apply {
            text = context.getString(R.string.ff_tray_empty)
            setTextColor(Color.parseColor("#FBFBFE"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
            gravity = Gravity.CENTER
            setPadding(dp(48), 0, dp(48), 0)
        }
        addView(empty, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER))

        val plus =
            ImageButton(context).apply {
                setImageResource(R.drawable.ff_tray_ic_add)
                scaleType = ImageView.ScaleType.CENTER_INSIDE
                background =
                    GradientDrawable().apply {
                        setColor(Color.parseColor("#6B47D6"))
                        cornerRadius = dp(16).toFloat()
                    }
                elevation = dp(6).toFloat()
                contentDescription = context.getString(R.string.browser_tab_new)
                setOnClickListener { browser.w0?.a("about:blank") }
            }
        addView(
            plus,
            LayoutParams(dp(56), dp(56), Gravity.BOTTOM or Gravity.END).apply { setMargins(0, 0, dp(16), dp(16)) },
        )
        rebuild()
    }

    private fun tabRow(): View {
        val row = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }

        fun cell(
            icon: Int,
            selected: Boolean,
            label: Boolean,
        ): View {
            val box = FrameLayout(context)
            box.addView(
                ImageView(context).apply {
                    setImageResource(icon)
                    alpha = if (selected) 1f else 0.4f
                },
                LayoutParams(dp(24), dp(24), Gravity.CENTER),
            )
            if (label) {
                box.addView(
                    count.apply {
                        setTextColor(Color.WHITE)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 9f)
                        gravity = Gravity.CENTER
                    },
                    LayoutParams(dp(24), dp(24), Gravity.CENTER),
                )
            }
            if (selected) {
                box.addView(
                    View(context).apply { setBackgroundColor(Color.parseColor("#9059FF")) },
                    LayoutParams(dp(24), dp(3), Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL),
                )
            }
            return box
        }
        row.addView(cell(R.drawable.ff_tray_ic_private, false, false), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f))
        row.addView(cell(R.drawable.ff_tray_ic_tabs, true, true), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f))
        row.addView(cell(R.drawable.ff_tray_ic_grid, false, false), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f))
        row.addView(cell(R.drawable.ff_tray_ic_devices, false, false), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f))
        return row
    }

    override fun onSizeChanged(
        w: Int,
        h: Int,
        oldw: Int,
        oldh: Int,
    ) {
        super.onSizeChanged(w, h, oldw, oldh)
        val wanted = (w / dp(190)).coerceAtLeast(2)
        if (wanted != columns) rebuild()
    }

    private fun rebuild() {
        val tabs = browser.c1.filterIsInstance<UIBrowserTab>()
        count.text = tabs.size.toString()
        empty.visibility = if (tabs.isEmpty()) View.VISIBLE else View.GONE
        columns = (width / dp(190)).coerceAtLeast(2)
        grid.removeAllViews()
        grid.columnCount = columns
        val cardWidth = if (width > 0) (width - dp(16)) / columns - dp(8) else dp(160)
        for (tab in tabs) grid.addView(card(tab, tab === browser.z0, cardWidth))
    }

    private fun card(
        tab: UIBrowserTab,
        selected: Boolean,
        cardWidth: Int,
    ): View {
        val title = tab.x0?.text?.toString().orEmpty().ifBlank { context.getString(R.string.browser_tab_new) }
        val url = tab.y0?.url.orEmpty()
        val host = runCatching { android.net.Uri.parse(url).host }.getOrNull()?.removePrefix("www.").orEmpty()
        val box =
            LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(2), dp(2), dp(2), dp(2))
                background =
                    GradientDrawable().apply {
                        setColor(Color.parseColor("#2B2A33"))
                        cornerRadius = dp(12).toFloat()
                        if (selected) setStroke(dp(2), Color.parseColor("#9059FF"))
                    }
                layoutParams = GridLayout.LayoutParams().apply {
                    width = cardWidth
                    setMargins(dp(4), dp(4), dp(4), dp(4))
                }
                setOnClickListener { browser.w0?.b(tab, tab.t0) }
            }
        val header = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(10), dp(4), dp(2), dp(4))
        }
        header.addView(
            TextView(context).apply {
                text = title
                setTextColor(Color.parseColor("#FBFBFE"))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.END
            },
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f),
        )
        header.addView(
            ImageButton(context).apply {
                setImageResource(R.drawable.ui_browser_ic_close)
                setBackgroundColor(0)
                setPadding(dp(8), dp(8), dp(8), dp(8))
                setOnClickListener {
                    tab.t0?.findViewById<ImageButton>(R.id.btn_close_tab)?.performClick()
                    rebuild()
                }
            },
            LinearLayout.LayoutParams(dp(34), dp(34)),
        )
        box.addView(header)
        val body = FrameLayout(context).apply {
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#1C1B22"))
                cornerRadius = dp(10).toFloat()
            }
        }
        body.addView(
            TextView(context).apply {
                text = host.ifEmpty { "Firefox" }
                setTextColor(Color.parseColor("#A0A0AA"))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                gravity = Gravity.CENTER
            },
            LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT),
        )
        box.addView(body, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(120)))
        return box
    }
}
