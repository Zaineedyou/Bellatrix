package com.bellatrixos.windows.config

import android.content.Context
import android.graphics.Bitmap
import com.bellatrixos.theme.AccentTheme
import com.bellatrixos.variables.Global

/** Menghitung warna aksen dari preferensi warna tema pengguna. */
object Themes {
    @JvmField var f4891a: String? = null

    @JvmStatic
    fun a(context: Context, bitmap: Bitmap?) {
        Global.c = AccentTheme.tintValue(context)
    }
}
