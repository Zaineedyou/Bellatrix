package com.bellatrixos.app_explorer.drives

import android.view.View
import com.bellatrixos.widgets.FilesRecyclerView

/** Aksi tekan area kosong: fokuskan view-nya. */
class c(@JvmField val u: View) : FilesRecyclerView.OnEmptyPressListener {
    override fun a() {
        u.requestFocus()
    }
}
