package com.example.offlineocrdocx.pdf

import android.content.Context
import android.graphics.Bitmap
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.ParcelFileDescriptor

object PdfToBitmaps {
    fun renderAllPages(context: Context, uri: Uri, dpi: Int = 300): List<Bitmap> {
        val pfd: ParcelFileDescriptor = context.contentResolver.openFileDescriptor(uri, "r") ?: return emptyList()
        val renderer = PdfRenderer(pfd)
        val bitmaps = mutableListOf<Bitmap>()
        try {
            for (i in 0 until renderer.pageCount) {
                renderer.openPage(i).use { page ->
                    val width = (page.width * dpi / 72.0).toInt() // 72 dpi is PDF point
                    val height = (page.height * dpi / 72.0).toInt()
                    val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
                    page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                    bitmaps += bitmap
                }
            }
        } finally {
            renderer.close()
            pfd.close()
        }
        return bitmaps
    }
}
