package com.example.offlineocrdocx.ocr

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.graphics.Bitmap
import com.example.offlineocrdocx.model.Block
import com.example.offlineocrdocx.model.Cell
import java.nio.FloatBuffer

class TableStructureExtractor(private val session: OrtSession?, private val dict: List<String>) {
    // Very simplified: run model, take argmax over sequence, parse tokens to a basic grid.
    fun extract(bitmap: Bitmap): Block.TableBlock? {
        val s = session ?: return null
        if (dict.isEmpty()) return null
        val shape = (s.inputInfo.entries.first().value.info as ai.onnxruntime.TensorInfo).shape
        val h = if (shape[2] > 0) shape[2].toInt() else 480
        val w = if (shape[3] > 0) shape[3].toInt() else 480
        val resized = Bitmap.createScaledBitmap(bitmap, w, h, true)
        val c = 3
        val fb = FloatArray(c * h * w)
        var idx = 0
        val mean = floatArrayOf(0.5f,0.5f,0.5f)
        val std = floatArrayOf(0.5f,0.5f,0.5f)
        val pixels = IntArray(h*w)
        resized.getPixels(pixels,0,w,0,0,w,h)
        for (ch in 0 until c) {
            for (yy in 0 until h) {
                for (xx in 0 until w) {
                    val p = pixels[yy*w+xx]
                    val v = when(ch){0->((p ushr 16) and 0xFF)/255f;1->((p ushr 8) and 0xFF)/255f;else->(p and 0xFF)/255f}
                    fb[idx++] = (v - mean[ch]) / std[ch]
                }
            }
        }
        val tensor = OnnxTensor.createTensor(OrtEnvironment.getEnvironment(), FloatBuffer.wrap(fb), longArrayOf(1,3,h.toLong(),w.toLong()))
        val out = s.run(mapOf(s.inputInfo.keys.first() to tensor))
        tensor.close()
        val o0 = out[0] as OnnxTensor
        val oShape = o0.info.shape // expect [1, T, V] or [1, V, T]
        val buf = TensorUtils.toFloatArray(o0)
        val tDim: Int
        val vDim: Int
        val channelLast: Boolean
        if (oShape.size == 3 && oShape[2] > 0) { tDim = oShape[1].toInt(); vDim = oShape[2].toInt(); channelLast = true }
        else if (oShape.size == 3 && oShape[1] > 0) { vDim = oShape[1].toInt(); tDim = oShape[2].toInt(); channelLast = false }
        else { o0.close(); out.close(); return null }

        // Argmax per time
        val ids = IntArray(tDim)
        if (channelLast) {
            for (t in 0 until tDim) {
                var maxI = 0; var maxV = Float.NEGATIVE_INFINITY
                val base = t * vDim
                for (v in 0 until vDim) {
                    val valV = buf[base + v]
                    if (valV > maxV) { maxV = valV; maxI = v }
                }
                ids[t] = maxI
            }
        } else {
            for (t in 0 until tDim) {
                var maxI = 0; var maxV = Float.NEGATIVE_INFINITY
                for (v in 0 until vDim) {
                    val valV = buf[v * tDim + t]
                    if (valV > maxV) { maxV = valV; maxI = v }
                }
                ids[t] = maxI
            }
        }
        o0.close(); out.close()

        // Decode simple TD tokens into a small grid as a fallback
        val tokens = ids.map { if (it in 0 until dict.size) dict[it] else "" }
        // Very naive: count occurrences of <tr> and <td colspan=X rowspan=Y>
        var rows = 0; var cols = 0
        for (tk in tokens) {
            if (tk.contains("<tr>")) rows++
            if (tk.contains("<td")) cols = maxOf(cols, 1)
        }
        rows = if (rows == 0) 1 else rows
        cols = if (cols == 0) 1 else cols
        val cells = mutableListOf<Cell>()
        for (r in 0 until rows) {
            for (cIdx in 0 until cols) {
                cells += Cell(r, cIdx, 1, 1, "")
            }
        }
        return Block.TableBlock(rows, cols, cells, floatArrayOf(0f,0f,bitmap.width.toFloat(), bitmap.height.toFloat()))
    }
}
