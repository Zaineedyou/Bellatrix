package com.bellatrixos.app_browser.files

import android.view.View

/** Runnable kecil untuk mengubah status View pada browser. */
class c(@JvmField val u: Int, @JvmField val v: View) : Runnable {
    override fun run() {
        when (u) {
            0 -> {
                v.visibility = View.INVISIBLE
                v.alpha = 1.0f
            }
            1 -> {
                v.isFocusableInTouchMode = true
                v.requestFocus()
                v.isFocusableInTouchMode = false
            }
            2 -> v.visibility = View.GONE
            3 -> v.visibility = View.VISIBLE
            4 -> {
                v.isPressed = false
                v.refreshDrawableState()
            }
            else -> v.isActivated = true
        }
    }
}
