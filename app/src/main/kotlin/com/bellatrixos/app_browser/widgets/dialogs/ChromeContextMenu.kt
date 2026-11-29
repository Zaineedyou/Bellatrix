package com.bellatrixos.app_browser.widgets.dialogs

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.content.res.ColorStateList
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.PopupWindow
import android.widget.TextView
import com.bellatrixos.R

/**
 * The press-and-hold menu of a page in the manner of Chrome's: a rounded dark card with the target's title (and an
 * icon) on top, a divider, then plain text rows with no icons.
 */
class ChromeContextMenu(private val context: Context) {
    class Row(
        val id: Int,
        val label: String,
    )

    private var popup: PopupWindow? = null

    private fun dp(value: Int) = (value * context.resources.displayMetrics.density).toInt()

    /** Shows the menu under [anchor]; [onPick] gets the id of the row that was tapped. */
    fun show(
        anchor: View,
        title: String?,
        rows: List<Row>,
        onPick: (Int) -> Unit,
    ) {
        dismiss()
        if (!anchor.isAttachedToWindow || anchor.windowToken == null) return
        val card = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            minimumWidth = dp(260)
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#2B2D33"))
                cornerRadius = dp(16).toFloat()
            }
            elevation = dp(8).toFloat()
        }
        if (!title.isNullOrBlank()) {
            val header = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(16), dp(14), dp(16), dp(14))
            }
            header.addView(
                ImageView(context).apply {
                    setImageResource(R.drawable.ff_ic_globe)
                    setColorFilter(Color.parseColor("#C4C7CF"))
                    setPadding(dp(5), dp(5), dp(5), dp(5))
                    background = GradientDrawable().apply {
                        setColor(Color.parseColor("#44474F"))
                        cornerRadius = dp(6).toFloat()
                    }
                },
                LinearLayout.LayoutParams(dp(28), dp(28)).apply { marginEnd = dp(12) },
            )
            header.addView(
                TextView(context).apply {
                    text = title
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                    setTextColor(Color.parseColor("#C4C7CF"))
                    maxLines = 2
                    ellipsize = TextUtils.TruncateAt.END
                },
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f),
            )
            card.addView(header)
            card.addView(
                View(context).apply { setBackgroundColor(Color.parseColor("#44474F")) },
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 1),
            )
        }
        val list = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(6), 0, dp(6))
        }
        for (row in rows) {
            list.addView(
                TextView(context).apply {
                    text = row.label
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                    setTextColor(Color.parseColor("#E3E3E8"))
                    setTypeface(typeface, Typeface.NORMAL)
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(dp(16), 0, dp(16), 0)
                    minHeight = dp(46)
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                    background = RippleDrawable(ColorStateList.valueOf(Color.parseColor("#33FFFFFF")), null, ColorDrawable(Color.WHITE))
                    setOnClickListener {
                        dismiss()
                        onPick(row.id)
                    }
                },
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT),
            )
        }
        card.addView(list)
        card.measure(
            View.MeasureSpec.makeMeasureSpec(dp(340), View.MeasureSpec.AT_MOST),
            View.MeasureSpec.UNSPECIFIED,
        )
        val shown = PopupWindow(card, card.measuredWidth, ViewGroup.LayoutParams.WRAP_CONTENT, true)
        shown.setBackgroundDrawable(ColorDrawable(0))
        shown.isOutsideTouchable = true
        shown.elevation = dp(8).toFloat()
        try {
            shown.showAsDropDown(anchor)
        } catch (_: Exception) {
            return
        }
        popup = shown
    }

    fun dismiss() {
        popup?.let { runCatching { it.dismiss() } }
        popup = null
    }
}
