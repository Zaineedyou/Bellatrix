package com.bellatrixos.app_browser

import android.content.Context
import androidx.core.util.Consumer
import com.bellatrixos.R
import com.bellatrixos.app_browser.widgets.dialogs.ChromeContextMenu
import com.bellatrixos.interfaces.MainActivityIn

/** Menu tekan-tahan di halaman, bergaya Chrome: judul di atas, lalu baris teks polos. */
class ContextMenuBR {
    companion object {
        private var shown: ChromeContextMenu? = null

        /**
         * Opens the menu at ([x], [y]) for a [kind] of target: 7 is a link, 5 an image, 9 a video or sound. [title] is
         * the target's own title or description and [address] its address; the header shows the first it has.
         * [consumer] gets the id of the row that was tapped: 1 open in a new tab, 2 copy image, 4 copy address,
         * 5 open image in a new tab, 13 preview the image, 6 download, 10 search the image with Google Lens, 11 share the image, 12 share the address.
         */
        @JvmStatic
        fun a(
            context: Context,
            kind: Int,
            x: Int,
            y: Int,
            title: String?,
            address: String?,
            consumer: Consumer<Any?>,
        ) {
            val activity = context as? MainActivityIn ?: return
            val anchor = activity.a0() ?: return
            val rows =
                when (kind) {
                    7 ->
                        listOf(
                            ChromeContextMenu.Row(1, context.getString(R.string.cr_open_link_new_tab)),
                            ChromeContextMenu.Row(4, context.getString(R.string.cr_copy_link_address)),
                            ChromeContextMenu.Row(6, context.getString(R.string.cr_download_link)),
                            ChromeContextMenu.Row(12, context.getString(R.string.cr_share_link)),
                        )
                    5, 8 ->
                        listOf(
                            ChromeContextMenu.Row(5, context.getString(R.string.cr_open_image_new_tab)),
                            ChromeContextMenu.Row(13, context.getString(R.string.cr_preview_image)),
                            ChromeContextMenu.Row(2, context.getString(R.string.cr_copy_image)),
                            ChromeContextMenu.Row(6, context.getString(R.string.cr_download_image)),
                            ChromeContextMenu.Row(10, context.getString(R.string.cr_search_image_lens)),
                            ChromeContextMenu.Row(11, context.getString(R.string.cr_share_image)),
                        )
                    9 ->
                        listOf(
                            ChromeContextMenu.Row(1, context.getString(R.string.cr_open_link_new_tab)),
                            ChromeContextMenu.Row(6, context.getString(R.string.cr_download_media)),
                            ChromeContextMenu.Row(4, context.getString(R.string.cr_copy_media_address)),
                            ChromeContextMenu.Row(12, context.getString(R.string.cr_share_media)),
                        )
                    else -> return
                }
            anchor.x = x.toFloat()
            anchor.y = y.toFloat()
            shown?.dismiss()
            val menu = ChromeContextMenu(context)
            shown = menu
            val header = title?.takeIf { it.isNotBlank() } ?: address?.take(120)
            menu.show(anchor, header, rows) { id -> consumer.accept(id) }
        }
    }
}
