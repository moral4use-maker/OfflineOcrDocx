package com.example.offlineocrdocx.ocr

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.graphics.Bitmap
import java.nio.FloatBuffer

class OrientationClassifier(private val docSession: OrtSession?, private val lineSession: OrtSession?) {
    private fun preprocess(bmp: Bitmap, h: Int, w: Int): FloatArray {
        val resized = Bitmap.createScaledBitmap(bmp, w, h, true)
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
        return fb
    }

    fun classifyDoc(bitmap: Bitmap): Int { // return rotation: 0 or 180 degrees
        val s = docSession ?: return 0
        val shape = (s.inputInfo.entries.first().value.info as ai.onnxruntime.TensorInfo).shape
        val h = if (shape[2] > 0) shape[2].toInt() else 48
        val w = if (shape[3] > 0) shape[3].toInt() else 48
        val fb = preprocess(bitmap, h, w)
        val tensor = OnnxTensor.createTensor(OrtEnvironment.getEnvironment(), FloatBuffer.wrap(fb), longArrayOf(1,3,h.toLong(),w.toLong()))
        val out = s.run(mapOf(s.inputInfo.keys.first() to tensor))
        tensor.close()
        val o0 = out[0] as OnnxTensor
        val logits = o0.floatBuffer
        var maxI = 0; var maxV = Float.NEGATIVE_INFINITY
        for (i in 0 until logits.capacity()) {
            val v = logits.get(i)
            if (v > maxV) { maxV = v; maxI = i }
        }
        o0.close(); out.close()
        return if (maxI == 1) 180 else 0
    }

    fun classifyLine(bitmap: Bitmap): Int { // 0 or 180
        val s = lineSession ?: return 0
        val shape = (s.inputInfo.entries.first().value.info as ai.onnxruntime.TensorInfo).shape
        val h = if (shape[2] > 0) shape[2].toInt() else 32
        val w = if (shape[3] > 0) shape[3].toInt() else 100
        val fb = preprocess(bitmap, h, w)
        val tensor = OnnxTensor.createTensor(OrtEnvironment.getEnvironment(), FloatBuffer.wrap(fb), longArrayOf(1,3,h.toLong(),w.toLong()))
        val out = s.run(mapOf(s.inputInfo.keys.first() to tensor))
        tensor.close()
        val o0 = out[0] as OnnxTensor
        val logits = o0.floatBuffer
        var maxI = 0; var maxV = Float.NEGATIVE_INFINITY
        for (i in 0 until logits.capacity()) {
            val v = logits.get(i)
            if (v > maxV) { maxV = v; maxI = i }
        }
        o0.close(); out.close()
        return if (maxI == 1) 180 else 0
    }
}
