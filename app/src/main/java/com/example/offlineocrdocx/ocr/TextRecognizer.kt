package com.example.offlineocrdocx.ocr

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.graphics.Bitmap
import java.nio.FloatBuffer
import kotlin.math.exp

class TextRecognizer(private val session: OrtSession?, private val dict: List<String>, private val blankAtZero: Boolean = true) {

    private fun argmaxPerTime(logits: FloatArray, timeSteps: Int, classes: Int, channelLast: Boolean): IntArray {
        val out = IntArray(timeSteps)
        if (channelLast) {
            // [T, C]
            for (t in 0 until timeSteps) {
                var maxV = Float.NEGATIVE_INFINITY; var maxI = 0
                val base = t * classes
                for (c in 0 until classes) {
                    val v = logits[base + c]
                    if (v > maxV) { maxV = v; maxI = c }
                }
                out[t] = maxI
            }
        } else {
            // [C, T]
            for (t in 0 until timeSteps) {
                var maxV = Float.NEGATIVE_INFINITY; var maxI = 0
                for (c in 0 until classes) {
                    val v = logits[c * timeSteps + t]
                    if (v > maxV) { maxV = v; maxI = c }
                }
                out[t] = maxI
            }
        }
        return out
    }

    private fun ctcDecode(indices: IntArray, classes: Int): String {
        val sb = StringBuilder()
        var prev = -1
        val blankIndex = if (blankAtZero) 0 else classes - 1
        for (i in indices) {
            if (i == blankIndex) { prev = -1; continue }
            if (i == prev) continue
            val dictIndex = if (blankAtZero) i - 1 else i
            if (dictIndex in 0 until dict.size) sb.append(dict[dictIndex])
            prev = i
        }
        return sb.toString()
    }

    fun recognize(crops: List<Bitmap>, isRtl: Boolean): List<String> {
        if (session == null || crops.isEmpty()) return List(crops.size) { "" }
        val input = session.inputInfo.entries.first()
        val inputName = input.key
        val shape = (input.value.info as ai.onnxruntime.TensorInfo).shape // N,C,H,W
        val c = if (shape[1] > 0) shape[1].toInt() else 3
        val h = if (shape[2] > 0) shape[2].toInt() else 48
        val w = if (shape[3] > 0) shape[3].toInt() else 320

        val texts = mutableListOf<String>()
        for (bmp in crops) {
            val targetW = w
            val scale = h.toFloat() / bmp.height
            val scaledW = (bmp.width * scale).toInt().coerceAtMost(targetW)
            val resized = Bitmap.createScaledBitmap(bmp, scaledW, h, true)
            val padded = Bitmap.createBitmap(targetW, h, Bitmap.Config.ARGB_8888)
            val canvas = android.graphics.Canvas(padded)
            canvas.drawColor(android.graphics.Color.WHITE)
            canvas.drawBitmap(resized, 0f, 0f, null)

            val fb = FloatArray(c * h * targetW)
            var idx = 0
            val mean = floatArrayOf(0.5f, 0.5f, 0.5f)
            val std = floatArrayOf(0.5f, 0.5f, 0.5f)
            val pixels = IntArray(h * targetW)
            padded.getPixels(pixels, 0, targetW, 0, 0, targetW, h)
            for (ch in 0 until c) {
                for (yy in 0 until h) {
                    for (xx in 0 until targetW) {
                        val p = pixels[yy * targetW + xx]
                        val v = when (ch) {
                            0 -> ((p shr 16) and 0xFF) / 255f
                            1 -> ((p shr 8) and 0xFF) / 255f
                            else -> (p and 0xFF) / 255f
                        }
                        fb[idx++] = (v - mean[ch]) / std[ch]
                    }
                }
            }
            val tensor = OnnxTensor.createTensor(OrtEnvironment.getEnvironment(), FloatBuffer.wrap(fb), longArrayOf(1, c.toLong(), h.toLong(), targetW.toLong()))
            val out = session.run(mapOf(inputName to tensor))
            tensor.close()
            val o0 = out[0] as OnnxTensor
            val oShape = o0.info.shape // expect [1, T, C] or [1, C, T]
            val arr = TensorUtils.toFloatArray(o0)
            val tDim: Int
            val cDim: Int
            val channelLast: Boolean
            if (oShape.size == 3 && oShape[2] > 0 && (oShape[2].toInt() == dict.size + 1 || oShape[2].toInt() == dict.size)) {
                // [1, T, C]
                tDim = oShape[1].toInt(); cDim = oShape[2].toInt(); channelLast = true
            } else if (oShape.size == 3 && oShape[1] > 0 && (oShape[1].toInt() == dict.size + 1 || oShape[1].toInt() == dict.size)) {
                // [1, C, T]
                cDim = oShape[1].toInt(); tDim = oShape[2].toInt(); channelLast = false
            } else {
                // Fallback guess
                tDim = oShape.last().toInt(); cDim = (dict.size + 1); channelLast = false
            }
            val indices = argmaxPerTime(arr, tDim, cDim, channelLast)
            val text = ctcDecode(indices, cDim)
            o0.close(); out.close()
            texts += text
        }
        return texts
    }
}
