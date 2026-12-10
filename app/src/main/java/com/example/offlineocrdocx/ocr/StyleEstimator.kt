package com.example.offlineocrdocx.ocr

import android.graphics.Bitmap
import android.graphics.Color
import kotlin.math.abs

object StyleEstimator {
    data class Style(val bold: Boolean, val italic: Boolean)

    // Heuristics:
    // - Bold: ratio of dark pixels to total (after simple threshold) is high
    // - Italic: center-of-mass x shifts with y (approximate shear) exceeds threshold
    fun estimate(bmp: Bitmap): Style {
        val w = bmp.width; val h = bmp.height
        if (w <= 0 || h <= 0) return Style(false, false)
        val pixels = IntArray(w * h)
        bmp.getPixels(pixels, 0, w, 0, 0, w, h)
        var dark = 0
        val rowCx = FloatArray(h)
        val rowSum = IntArray(h)
        for (y in 0 until h) {
            var sumX = 0
            var cnt = 0
            for (x in 0 until w) {
                val p = pixels[y * w + x]
                val r = (p shr 16) and 0xFF
                val g = (p shr 8) and 0xFF
                val b = (p) and 0xFF
                val gray = (r + g + b) / 3
                if (gray < 160) { // threshold
                    dark++
                    sumX += x
                    cnt++
                }
            }
            rowCx[y] = if (cnt > 0) sumX.toFloat() / cnt else (w / 2f)
            rowSum[y] = cnt
        }
        val fillRatio = dark.toFloat() / (w * h).toFloat()
        val isBold = fillRatio > 0.18f // tuned threshold; adjust empirically

        // Linear trend of rowCx across y
        var num = 0f; var den = 0f
        val yMean = (h - 1) / 2f
        val xMean = rowCx.average().toFloat()
        for (y in 0 until h) {
            val wy = if (rowSum[y] > 0) 1f else 0f
            val dy = (y - yMean)
            num += wy * dy * (rowCx[y] - xMean)
            den += wy * dy * dy
        }
        val slope = if (den > 1e-5) num / den else 0f // pixels shift per row
        val isItalic = abs(slope) > 0.08f // tuned; larger -> more slant

        return Style(isBold, isItalic)
    }
}
