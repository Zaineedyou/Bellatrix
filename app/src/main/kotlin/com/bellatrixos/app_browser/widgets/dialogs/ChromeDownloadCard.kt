package com.bellatrixos.app_browser.widgets.dialogs

import android.app.Activity
import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.PopupWindow
import android.widget.ProgressBar
import android.widget.TextView
import com.bellatrixos.R
import com.bellatrixos.widgets.FloatingLayout
import java.util.Locale

/**
 * The card that tells the person how a download went, in the manner of Chrome's: a rounded dark card under the
 * toolbar with "1 download complete", the size, the site it came from and an Open button. It is not modal, so the
 * page stays usable, and it goes away on its own.
 */
object ChromeDownloadCard {
    const val LOADING = 0
    const val FAILED = 1
    const val DONE = 2

    private val main = Handler(Looper.getMainLooper())
    private var popup: PopupWindow? = null
    private var hide: Runnable? = null

    /** "(69,79 KB)", with the person's own decimal separator; empty when the size is not known. */
    @JvmStatic
    fun sizeText(bytes: Long): String {
        if (bytes < 0) return ""
        val kb = bytes / 1024.0
        return if (kb < 1024.0) {
            String.format(Locale.getDefault(), "(%.2f KB)", kb)
        } else {
            String.format(Locale.getDefault(), "(%.2f MB)", kb / 1024.0)
        }
    }

    @JvmStatic
    fun show(
        context: Context,
        anchor: View?,
        state: Int,
        name: String,
        size: Long,
        host: String?,
        open: (() -> Unit)?,
    ) {
        dismiss()
        val density = context.resources.displayMetrics.density

        fun dp(value: Int) = (value * density).toInt()

        val card = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(14))
            minimumWidth = dp(300)
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#2B2D33"))
                cornerRadius = dp(14).toFloat()
            }
            elevation = dp(8).toFloat()
        }
        if (state == LOADING) {
            card.addView(
                ProgressBar(context).apply { isIndeterminate = true },
                LinearLayout.LayoutParams(dp(24), dp(24)).apply { marginEnd = dp(16) },
            )
        } else {
            card.addView(
                ImageView(context).apply {
                    setImageResource(if (state == DONE) R.drawable.ui_browser_ic_downloaded else R.drawable.ui_browser_ic_error)
                    setColorFilter(Color.parseColor("#A8C7FA"))
                },
                LinearLayout.LayoutParams(dp(24), dp(24)).apply { marginEnd = dp(16) },
            )
        }
        val texts = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }

        fun line(
            text: String,
            sizeSp: Float,
            color: String,
            bold: Boolean = false,
        ) {
            if (text.isEmpty()) return
            texts.addView(
                TextView(context).apply {
                    this.text = text
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, sizeSp)
                    setTextColor(Color.parseColor(color))
                    if (bold) setTypeface(typeface, Typeface.BOLD)
                    maxLines = 1
                    ellipsize = android.text.TextUtils.TruncateAt.MIDDLE
                },
            )
        }
        when (state) {
            LOADING -> {
                line(context.getString(R.string.cr_download_loading), 15f, "#E3E3E8", true)
                line(name, 12f, "#A9ABB3")
            }
            FAILED -> {
                line(context.getString(R.string.cr_download_failed), 15f, "#E3E3E8", true)
                line(name, 12f, "#A9ABB3")
            }
            else -> {
                line(context.getString(R.string.cr_download_done), 15f, "#E3E3E8", true)
                line(sizeText(size), 12f, "#A9ABB3")
                line(host.orEmpty(), 12f, "#A9ABB3")
            }
        }
        card.addView(texts, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        if (state == DONE && open != null) {
            card.addView(
                TextView(context).apply {
                    text = context.getString(R.string.cr_open)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                    setTextColor(Color.parseColor("#A8C7FA"))
                    setTypeface(typeface, Typeface.BOLD)
                    setPadding(dp(16), dp(8), dp(4), dp(8))
                    setOnClickListener {
                        dismiss()
                        runCatching { open() }
                    }
                },
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT),
            )
        }

        val window = (context as? Activity)?.window?.decorView
        val parent = if (anchor != null && anchor.isAttachedToWindow) anchor.rootView else window
        if (parent == null || parent.windowToken == null) return
        card.measure(
            View.MeasureSpec.makeMeasureSpec(dp(360), View.MeasureSpec.AT_MOST),
            View.MeasureSpec.UNSPECIFIED,
        )
        val width = card.measuredWidth

        // Under the browser window's toolbar, centred in the window. Without an anchor, near the top of the screen.
        var x = (parent.width - width) / 2
        var y = dp(96)
        if (anchor != null && anchor.isAttachedToWindow) {
            val where = IntArray(2)
            anchor.getLocationInWindow(where)
            y = where[1] + anchor.height + dp(6)
            var frame: View? = null
            var up: Any? = anchor.parent
            while (up is View) {
                if (up is FloatingLayout) {
                    frame = up
                    break
                }
                up = up.parent
            }
            frame?.let {
                val at = IntArray(2)
                it.getLocationInWindow(at)
                x = at[0] + (it.width - width) / 2
            }
        }
        x = x.coerceIn(dp(8), (parent.width - width - dp(8)).coerceAtLeast(dp(8)))

        val shown = PopupWindow(card, ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, false)
        shown.setBackgroundDrawable(ColorDrawable(0))
        shown.isOutsideTouchable = false
        shown.elevation = dp(8).toFloat()
        try {
            shown.showAtLocation(parent, Gravity.TOP or Gravity.START, x, y)
        } catch (_: Exception) {
            return
        }
        popup = shown
        if (state != LOADING) {
            val task = Runnable { dismiss() }
            hide = task
            main.postDelayed(task, 7000L)
        }
    }

    @JvmStatic
    fun dismiss() {
        hide?.let { main.removeCallbacks(it) }
        hide = null
        popup?.let { runCatching { it.dismiss() } }
        popup = null
    }
}
