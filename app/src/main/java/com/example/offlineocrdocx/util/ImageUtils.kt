package com.example.offlineocrdocx.util

import android.graphics.Bitmap

object ImageUtils {
    fun crop(bitmap: Bitmap, x: Int, y: Int, w: Int, h: Int): Bitmap {
        return Bitmap.createBitmap(bitmap, x.coerceAtLeast(0), y.coerceAtLeast(0),
            w.coerceAtMost(bitmap.width), h.coerceAtMost(bitmap.height))
    }
}
