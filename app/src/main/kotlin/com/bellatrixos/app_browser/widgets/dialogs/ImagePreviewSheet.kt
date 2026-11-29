package com.bellatrixos.app_browser.widgets.dialogs

import android.app.Dialog
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.util.Log
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import com.bellatrixos.R
import com.bumptech.glide.Glide
import com.bumptech.glide.request.target.CustomTarget
import com.bumptech.glide.request.transition.Transition

/**
 * Chrome's "Preview image": a panel that rises from the bottom over a dimmed page. Its header has a drag handle, the
 * image's name with its size in pixels, the site it is from (with a lock for https), a button that opens the image in
 * a tab and a close button; below it the image on black. Dragging the header down, tapping the dimmed page or the
 * close button closes it.
 */
object ImagePreviewSheet {
    @JvmStatic
    fun show(
        context: Context,
        url: String,
        onOpen: () -> Unit,
    ) {
        val metrics = context.resources.displayMetrics

        fun dp(value: Int) = (value * metrics.density).toInt()

        val uri = runCatching { Uri.parse(url) }.getOrNull()
        val name = uri?.lastPathSegment?.takeIf { it.isNotBlank() && !url.startsWith("data:") } ?: "image"
        val host = uri?.host?.removePrefix("www.").orEmpty()
        val secure = uri?.scheme == "https"

        val dialog = Dialog(context, android.R.style.Theme_Translucent_NoTitleBar)
        val root =
            FrameLayout(context).apply {
                setBackgroundColor(Color.parseColor("#66000000"))
                setOnClickListener { dialog.dismiss() }
            }
        val panel =
            LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                isClickable = true
            }
        val radius = dp(16).toFloat()
        val header =
            LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                background =
                    GradientDrawable().apply {
                        setColor(Color.parseColor("#2B2D33"))
                        cornerRadii = floatArrayOf(radius, radius, radius, radius, 0f, 0f, 0f, 0f)
                    }
                setPadding(dp(16), dp(8), dp(8), dp(10))
            }
        header.addView(
            View(context).apply {
                background =
                    GradientDrawable().apply {
                        setColor(Color.parseColor("#6E7078"))
                        cornerRadius = dp(2).toFloat()
                    }
            },
            LinearLayout.LayoutParams(dp(36), dp(4)).apply {
                gravity = Gravity.CENTER_HORIZONTAL
                bottomMargin = dp(8)
                marginEnd = dp(8)
            },
        )
        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        row.addView(
            ImageView(context).apply {
                setImageResource(R.drawable.ff_ic_globe)
                setColorFilter(Color.parseColor("#E3E3E8"))
            },
            LinearLayout.LayoutParams(dp(22), dp(22)).apply { marginEnd = dp(14) },
        )
        val texts = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        val title =
            TextView(context).apply {
                text = name
                setTextColor(Color.parseColor("#E3E3E8"))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.MIDDLE
            }
        texts.addView(title)
        if (host.isNotEmpty()) {
            val line = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            if (secure) {
                line.addView(
                    ImageView(context).apply {
                        setImageResource(R.drawable.ff_ic_lock)
                        setColorFilter(Color.parseColor("#A9ABB3"))
                    },
                    LinearLayout.LayoutParams(dp(12), dp(12)).apply { marginEnd = dp(6) },
                )
            }
            line.addView(
                TextView(context).apply {
                    text = host
                    setTextColor(Color.parseColor("#A9ABB3"))
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                    maxLines = 1
                    ellipsize = android.text.TextUtils.TruncateAt.END
                },
            )
            texts.addView(line)
        }
        row.addView(texts, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))

        fun button(
            icon: Int,
            click: () -> Unit,
        ) = ImageButton(context).apply {
            setImageResource(icon)
            setColorFilter(Color.parseColor("#E3E3E8"))
            setBackgroundColor(0)
            setPadding(dp(10), dp(10), dp(10), dp(10))
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            setOnClickListener { click() }
        }
        row.addView(
            button(R.drawable.ui_browser_ic_open_lnk) {
                dialog.dismiss()
                onOpen()
            },
            LinearLayout.LayoutParams(dp(44), dp(44)),
        )
        row.addView(button(R.drawable.ui_browser_ic_close) { dialog.dismiss() }, LinearLayout.LayoutParams(dp(44), dp(44)))
        header.addView(row)
        panel.addView(header, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        val body = FrameLayout(context).apply { setBackgroundColor(Color.parseColor("#0F0F0F")) }
        val image = ImageView(context).apply { scaleType = ImageView.ScaleType.FIT_CENTER }
        val progress = ProgressBar(context).apply { isIndeterminate = true }
        body.addView(image, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        body.addView(progress, FrameLayout.LayoutParams(dp(32), dp(32), Gravity.CENTER))
        panel.addView(body, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))

        // Dragging the header down closes the sheet; letting go early puts it back.
        var startY = 0f
        header.setOnTouchListener { _, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    startY = event.rawY
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    panel.translationY = (event.rawY - startY).coerceAtLeast(0f)
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    if (panel.translationY > dp(80)) dialog.dismiss() else panel.animate().translationY(0f).setDuration(150).start()
                    true
                }
                else -> false
            }
        }

        val width = minOf(metrics.widthPixels, dp(540))
        root.addView(
            panel,
            FrameLayout.LayoutParams(width, (metrics.heightPixels * 0.8f).toInt(), Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL),
        )
        dialog.setContentView(root)
        try {
            dialog.show()
        } catch (e: Exception) {
            Log.e("ImagePreview", "Could not show the preview", e)
            return
        }
        Glide.with(context).asBitmap().load(url)
            .into(
                object : CustomTarget<Bitmap>() {
                    override fun onResourceReady(
                        resource: Bitmap,
                        transition: Transition<in Bitmap>?,
                    ) {
                        progress.visibility = View.GONE
                        image.setImageBitmap(resource)
                        title.text = "$name (${resource.width}×${resource.height})"
                    }

                    override fun onLoadFailed(errorDrawable: Drawable?) {
                        progress.visibility = View.GONE
                        Log.e("ImagePreview", "Could not load $url")
                    }

                    override fun onLoadCleared(placeholder: Drawable?) = Unit
                },
            )
    }
}
