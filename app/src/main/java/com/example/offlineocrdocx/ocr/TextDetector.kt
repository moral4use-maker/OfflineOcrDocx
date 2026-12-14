package com.example.offlineocrdocx.ocr

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.graphics.Bitmap
import com.example.offlineocrdocx.AppConfig
import java.nio.FloatBuffer

class TextDetector(private val session: OrtSession?) {
    data class Quad(val pts: FloatArray) // [x1,y1,x2,y2,x3,y3,x4,y4]

    fun detect(bitmap: Bitmap): List<Quad> {
        if (session == null) return emptyList()
        val input = session.inputInfo.entries.first()
        val inputName = input.key
        val shape = (input.value.info as ai.onnxruntime.TensorInfo).shape // N,C,H,W
        val n = if (shape[0] > 0) shape[0].toInt() else 1
        val c = if (shape[1] > 0) shape[1].toInt() else 3
        val h = if (shape[2] > 0) shape[2].toInt() else 640
        val w = if (shape[3] > 0) shape[3].toInt() else 640

        val resized = Bitmap.createScaledBitmap(bitmap, w, h, true)
        val fb = FloatArray(n * c * h * w)
        var idx = 0
        val mean = floatArrayOf(0.5f, 0.5f, 0.5f)
        val std = floatArrayOf(0.5f, 0.5f, 0.5f)
        val pixels = IntArray(w * h)
        resized.getPixels(pixels, 0, w, 0, 0, w, h)
        for (ch in 0 until c) {
            for (yy in 0 until h) {
                for (xx in 0 until w) {
                    val p = pixels[yy * w + xx]
                    val v = when (ch) {
                        0 -> ((p shr 16) and 0xFF) / 255f
                        1 -> ((p shr 8) and 0xFF) / 255f
                        else -> (p and 0xFF) / 255f
                    }
                    fb[idx++] = (v - mean[ch]) / std[ch]
                }
            }
        }
        val tensor = OnnxTensor.createTensor(OrtEnvironment.getEnvironment(), FloatBuffer.wrap(fb), longArrayOf(n.toLong(), c.toLong(), h.toLong(), w.toLong()))
        val results = session.run(mapOf(inputName to tensor))
        tensor.close()

        val o0 = results[0] as OnnxTensor
        val oShape = o0.info.shape
        val (outH, outW) = when {
            oShape.size == 4 && oShape[0] == 1L && oShape[1] == 1L -> oShape[2].toInt() to oShape[3].toInt()
            oShape.size == 3 && oShape[0] == 1L -> oShape[1].toInt() to oShape[2].toInt()
            else -> error("Unsupported text detector output shape: ${oShape.contentToString()}")
        }
        val arr = TensorUtils.toFloatArray(o0)
        require(outH > 0 && outW > 0 && arr.size >= outH * outW) {
            "Text detector output does not match its declared shape."
        }
        val quads = DbPostprocessor.extractQuads(arr, outH, outW, AppConfig.DB_THRESH, AppConfig.DB_MIN_AREA, AppConfig.DB_UNCLIP)
        o0.close(); results.close()

        val scaleX = bitmap.width.toFloat() / outW
        val scaleY = bitmap.height.toFloat() / outH
        return quads.map { q ->
            val p = q.pts
            TextDetector.Quad(floatArrayOf(
                p[0]*scaleX, p[1]*scaleY,
                p[2]*scaleX, p[3]*scaleY,
                p[4]*scaleX, p[5]*scaleY,
                p[6]*scaleX, p[7]*scaleY
            ))
        }
    }
}
