package com.bellatrixos.app_browser.widgets

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.Editable
import android.text.TextWatcher
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.GridLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.PopupMenu
import android.widget.ScrollView
import android.widget.TextView
import com.bellatrixos.R
import com.bellatrixos.app_browser.UIBrowser
import com.bellatrixos.app_browser.UIBrowserTab
import com.bellatrixos.app_browser.files.TrackerStats
import com.bumptech.glide.Glide

/**
 * Firefox for Android's tab tray, laid out as in Fenix's `TabGridItem`: each tab is a 202dp card with a 1dp outline
 * and 8dp corners, a header with the site's icon, the title (fading out at the end) and a close button, a divider and
 * the picture of the page underneath; the selected tab has a 4dp violet outline at 12dp. Under the grid is the count of
 * blocked trackers; at the bottom a search and menu pill and the round-cornered "+" button. The private and synced-tabs
 * buttons on top are drawn as Firefox has them but dimmed: this browser has neither.
 */
class FirefoxTabTray(
    context: Context,
    private val browser: UIBrowser,
) : FrameLayout(context) {
    private val grid = GridLayout(context)
    private val count = TextView(context)
    private val empty = TextView(context)
    private val scroll = ScrollView(context)
    private val trackers = TextView(context)
    private val pill = LinearLayout(context)
    private var search: EditText? = null
    private var columns = 0
    private var filter = ""
    private val cPage = context.getColor(R.color.ff_tray_page)
    private val cHeader = context.getColor(R.color.ff_tray_header)
    private val cBorder = context.getColor(R.color.ff_tray_border)
    private val cText = context.getColor(R.color.ff_tray_text)
    private val cText2 = context.getColor(R.color.ff_tray_text_secondary)
    private val cAccent = context.getColor(R.color.ff_tray_accent)
    private val cFab = context.getColor(R.color.ff_tray_fab)

    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()

    init {
        setBackgroundColor(cPage)
        isClickable = true
        val column = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        column.addView(tabRow(), LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(48)))

        val content = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        content.addView(grid, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        trackers.apply {
            setTextColor(cText)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            gravity = Gravity.CENTER_VERTICAL
            compoundDrawablePadding = dp(8)
            setPadding(dp(12), dp(8), dp(16), dp(8))
            setCompoundDrawablesWithIntrinsicBounds(R.drawable.ff_ic_shield, 0, 0, 0)
            background =
                GradientDrawable().apply {
                    setColor(cHeader)
                    cornerRadius = dp(20).toFloat()
                }
        }
        content.addView(
            trackers,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                gravity = Gravity.CENTER_HORIZONTAL
                topMargin = dp(16)
            },
        )
        scroll.addView(content, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        scroll.setPadding(dp(8), dp(12), dp(8), dp(96))
        scroll.clipToPadding = false
        column.addView(scroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        addView(column, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))

        empty.apply {
            text = context.getString(R.string.ff_tray_empty)
            setTextColor(cText)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
            gravity = Gravity.CENTER
            setPadding(dp(48), 0, dp(48), 0)
        }
        addView(empty, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER))

        buildPill()
        addView(
            pill,
            LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(48), Gravity.BOTTOM or Gravity.START).apply { setMargins(dp(16), 0, 0, dp(16)) },
        )

        val plus =
            ImageButton(context).apply {
                setImageResource(R.drawable.ff_tray_ic_add)
                scaleType = ImageView.ScaleType.CENTER_INSIDE
                background =
                    GradientDrawable().apply {
                        setColor(cFab)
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

    /** The cards drawn again, for a picture that has arrived or a tab that went. */
    fun refresh() = rebuild()

    private fun tabRow(): View {
        val row =
            LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                setBackgroundColor(cHeader)
            }

        fun cell(
            icon: Int,
            selected: Boolean,
            label: Boolean,
        ): View {
            val box = FrameLayout(context)
            box.addView(
                ImageView(context).apply {
                    setImageResource(icon)
                    setColorFilter(cText)
                    alpha = if (selected) 1f else 0.4f
                },
                LayoutParams(dp(24), dp(24), Gravity.CENTER),
            )
            if (label) {
                box.addView(
                    count.apply {
                        setTextColor(cText)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 9f)
                        setTypeface(typeface, Typeface.BOLD)
                        gravity = Gravity.CENTER
                    },
                    LayoutParams(dp(24), dp(24), Gravity.CENTER),
                )
            }
            if (selected) {
                box.addView(
                    View(context).apply { setBackgroundColor(cAccent) },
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

    /** The pill at the bottom left: search the open tabs, and a menu with "New tab" and "Close all tabs". */
    private fun buildPill() {
        pill.apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            elevation = dp(4).toFloat()
            background =
                GradientDrawable().apply {
                    setColor(cHeader)
                    cornerRadius = dp(24).toFloat()
                }
        }

        fun icon(
            res: Int,
            description: String,
            click: (View) -> Unit,
        ) = ImageButton(context).apply {
            setImageResource(res)
            setColorFilter(cText)
            setBackgroundColor(0)
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            setPadding(dp(14), dp(14), dp(14), dp(14))
            contentDescription = description
            setOnClickListener { click(it) }
        }
        pill.addView(
            icon(R.drawable.ff_ic_search, context.getString(R.string.ff_tray_search_hint)) { openSearch() },
            LinearLayout.LayoutParams(dp(48), dp(48)),
        )
        pill.addView(
            icon(R.drawable.abc_ic_menu_overflow_material, context.getString(R.string.ff_tray_close_all)) { anchor ->
                PopupMenu(context, anchor).apply {
                    menu.add(0, 1, 0, R.string.browser_tab_new)
                    menu.add(0, 2, 1, R.string.ff_tray_close_all)
                    setOnMenuItemClickListener { item ->
                        when (item.itemId) {
                            1 -> browser.w0?.a("about:blank")
                            2 -> {
                                for (tab in browser.c1.filterIsInstance<UIBrowserTab>().toList()) {
                                    tab.t0?.findViewById<ImageButton>(R.id.btn_close_tab)?.performClick()
                                }
                                rebuild()
                            }
                        }
                        true
                    }
                    show()
                }
            },
            LinearLayout.LayoutParams(dp(48), dp(48)),
        )
    }

    /** Turns the search button into a field that narrows the cards to the tabs whose title or address has the text. */
    private fun openSearch() {
        if (search != null) return
        val field =
            EditText(context).apply {
                hint = context.getString(R.string.ff_tray_search_hint)
                setHintTextColor(cText2)
                setTextColor(cText)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                setSingleLine()
                setBackgroundColor(0)
                addTextChangedListener(
                    object : TextWatcher {
                        override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit

                        override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit

                        override fun afterTextChanged(s: Editable?) {
                            filter = s?.toString().orEmpty().trim()
                            rebuild()
                        }
                    },
                )
            }
        search = field
        pill.addView(field, 1, LinearLayout.LayoutParams(dp(200), dp(48)))
        field.requestFocus()
        (context.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager)?.showSoftInput(field, 0)
    }

    override fun onSizeChanged(
        w: Int,
        h: Int,
        oldw: Int,
        oldh: Int,
    ) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (columnsFor(w) != columns) rebuild()
    }

    private fun columnsFor(width: Int) = (width / dp(180)).coerceAtLeast(2)

    private fun rebuild() {
        val all = browser.c1.filterIsInstance<UIBrowserTab>()
        val tabs =
            if (filter.isEmpty()) {
                all
            } else {
                all.filter {
                    (it.x0?.text?.toString().orEmpty() + " " + it.y0?.url.orEmpty()).contains(filter, ignoreCase = true)
                }
            }
        count.text = all.size.toString()
        empty.visibility = if (all.isEmpty()) View.VISIBLE else View.GONE
        val blocked = TrackerStats.total()
        trackers.visibility = if (blocked > 0) View.VISIBLE else View.GONE
        trackers.text = context.getString(R.string.ff_trackers_blocked, blocked.toInt())
        columns = columnsFor(width)
        grid.removeAllViews()
        grid.columnCount = columns
        val cell = if (width > 0) (width - dp(16)) / columns else dp(180)
        for (tab in tabs) grid.addView(card(tab, tab === browser.z0, cell))
    }

    private fun card(
        tab: UIBrowserTab,
        selected: Boolean,
        cellWidth: Int,
    ): View {
        val title = tab.x0?.text?.toString().orEmpty().ifBlank { context.getString(R.string.browser_tab_new) }
        val url = tab.y0?.url.orEmpty()
        val host = runCatching { android.net.Uri.parse(url).host }.getOrNull()?.removePrefix("www.").orEmpty()

        // 202dp tall with 4dp around it; the selected tab's 4dp outline sits inside that and the card inside it, as in Fenix.
        val outer =
            FrameLayout(context).apply {
                setPadding(dp(4), dp(4), dp(4), dp(4))
                layoutParams = GridLayout.LayoutParams().apply {
                    width = cellWidth
                    height = dp(202)
                }
                setOnClickListener { browser.w0?.b(tab, tab.t0) }
            }
        val middle =
            FrameLayout(context).apply {
                setPadding(dp(4), dp(4), dp(4), dp(4))
                if (selected) {
                    background =
                        GradientDrawable().apply {
                            setColor(0)
                            setStroke(dp(4), cAccent)
                            cornerRadius = dp(12).toFloat()
                        }
                }
            }
        val card =
            LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                background =
                    GradientDrawable().apply {
                        setColor(cPage)
                        setStroke(dp(1), cBorder)
                        cornerRadius = dp(8).toFloat()
                    }
                clipToOutline = true
            }
        val header =
            LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setBackgroundColor(cHeader)
            }
        val favicon = ImageView(context).apply { setImageResource(R.drawable.ff_ic_globe) }
        if (host.isNotEmpty() && url.startsWith("http")) {
            Glide.with(context).load("https://$host/favicon.ico")
                .placeholder(R.drawable.ff_ic_globe).error(R.drawable.ff_ic_globe)
                .into(favicon)
        }
        header.addView(favicon, LinearLayout.LayoutParams(dp(16), dp(16)).apply { marginStart = dp(8) })
        header.addView(
            TextView(context).apply {
                text = title
                setTextColor(cText)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                setSingleLine()
                ellipsize = null
                setHorizontallyScrolling(true)
                isHorizontalFadingEdgeEnabled = true
                setFadingEdgeLength(dp(25))
                setPadding(dp(7), dp(5), dp(7), dp(5))
            },
            LinearLayout.LayoutParams(0, dp(30), 1f),
        )
        header.addView(
            ImageButton(context).apply {
                setImageResource(R.drawable.ui_browser_ic_close)
                setColorFilter(cText)
                setBackgroundColor(0)
                scaleType = ImageView.ScaleType.CENTER_INSIDE
                setPadding(dp(5), dp(5), dp(5), dp(5))
                setOnClickListener {
                    tab.t0?.findViewById<ImageButton>(R.id.btn_close_tab)?.performClick()
                    rebuild()
                }
            },
            LinearLayout.LayoutParams(dp(24), dp(24)).apply { marginEnd = dp(2) },
        )
        card.addView(header, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        card.addView(
            View(context).apply { setBackgroundColor(cBorder) },
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1)),
        )
        card.addView(thumbnail(tab.thumbnail, host), LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        middle.addView(card, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        outer.addView(middle, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        return outer
    }

    /** The page's picture, as wide as the card and cut off at the bottom, or the site's name when there is none yet. */
    private fun thumbnail(
        picture: Bitmap?,
        host: String,
    ): View {
        val body = FrameLayout(context).apply { setBackgroundColor(cHeader) }
        if (picture == null) {
            body.addView(
                TextView(context).apply {
                    text = host.ifEmpty { "Firefox" }
                    setTextColor(cText2)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                    gravity = Gravity.CENTER
                },
                LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT),
            )
            return body
        }
        val image =
            ImageView(context).apply {
                scaleType = ImageView.ScaleType.MATRIX
                setImageBitmap(picture)
                addOnLayoutChangeListener { v, left, _, right, _, _, _, _, _ ->
                    val width = right - left
                    if (width > 0) {
                        val scale = width.toFloat() / picture.width
                        (v as ImageView).imageMatrix = Matrix().apply { setScale(scale, scale) }
                    }
                }
            }
        body.addView(image, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        return body
    }
}
