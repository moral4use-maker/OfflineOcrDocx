package com.example.offlineocrdocx.ocr

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.graphics.Bitmap
import com.example.offlineocrdocx.AppConfig
import com.example.offlineocrdocx.model.Block
import java.nio.FloatBuffer
import kotlin.math.max
import kotlin.math.min

class LayoutAnalyzer(private val session: OrtSession?) {
    private val labels = arrayOf("text", "title", "list", "table", "figure", "formula")

    fun analyze(bitmap: Bitmap): List<Block> {
        if (session == null) {
            val w = bitmap.width.toFloat(); val h = bitmap.height.toFloat()
            return listOf(Block.TextBlock(lines = emptyList(), isRtl = true, bbox = floatArrayOf(0f,0f,w,h)))
        }
        val imageInput = session.inputInfo.entries.firstOrNull {
            val info = it.value.info
            info is ai.onnxruntime.TensorInfo && info.shape.size == 4
        } ?: error("Layout model has no NCHW image input.")
        val imageShape = (imageInput.value.info as ai.onnxruntime.TensorInfo).shape
        val hIn = if (imageShape[2] > 0) imageShape[2].toInt() else 640
        val wIn = if (imageShape[3] > 0) imageShape[3].toInt() else 640

        val resized = Bitmap.createScaledBitmap(bitmap, wIn, hIn, true)
        val fb = FloatArray(3 * hIn * wIn)
        var idx = 0
        val mean = floatArrayOf(0.5f, 0.5f, 0.5f)
        val std = floatArrayOf(0.5f, 0.5f, 0.5f)
        val pixels = IntArray(wIn * hIn)
        resized.getPixels(pixels, 0, wIn, 0, 0, wIn, hIn)
        for (ch in 0 until 3) {
            for (yy in 0 until hIn) {
                for (xx in 0 until wIn) {
                    val p = pixels[yy * wIn + xx]
                    val v = when (ch) { 0 -> ((p shr 16) and 0xFF) / 255f; 1 -> ((p shr 8) and 0xFF) / 255f; else -> (p and 0xFF) / 255f }
                    fb[idx++] = (v - mean[ch]) / std[ch]
                }
            }
        }
        val environment = OrtEnvironment.getEnvironment()
        val tensors = linkedMapOf<String, OnnxTensor>()
        tensors[imageInput.key] = OnnxTensor.createTensor(
            environment,
            FloatBuffer.wrap(fb),
            longArrayOf(1, imageShape[1].takeIf { it > 0 } ?: 3, hIn.toLong(), wIn.toLong())
        )
        val scaleY = hIn.toFloat() / bitmap.height
        val scaleX = wIn.toFloat() / bitmap.width
        for ((name, node) in session.inputInfo) {
            if (name == imageInput.key) continue
            val info = node.info as? ai.onnxruntime.TensorInfo
                ?: error("Unsupported layout model input '$name'.")
            val inputShape = info.shape.map { if (it > 0) it else 1L }.toLongArray()
            val elementCount = inputShape.fold(1L) { total, dimension -> total * dimension }.toInt()
            val values = when (name.lowercase()) {
                "scale_factor" -> FloatArray(elementCount).also {
                    require(it.size >= 2) { "Layout model input 'scale_factor' must contain two values." }
                    it[0] = scaleY
                    it[1] = scaleX
                }
                "im_shape", "image_shape" -> FloatArray(elementCount).also {
                    require(it.size >= 2) { "Layout model input '$name' must contain height and width." }
                    it[0] = hIn.toFloat()
                    it[1] = wIn.toFloat()
                }
                else -> error("Unsupported required layout model input '$name'.")
            }
            tensors[name] = OnnxTensor.createTensor(environment, FloatBuffer.wrap(values), inputShape)
        }

        // Try to find a tensor like [N,6] -> x1,y1,x2,y2,score,label
        var boxes = mutableListOf<Block>()
        try {
            session.run(tensors).use { out ->
                for (o in out) {
                    if (o is OnnxTensor) {
                        val sh = o.info.shape
                        if (sh.size == 3 && sh[0] == 1L && sh[2] == 6L) {
                            // [1, num, 6]
                            val num = sh[1].toInt()
                            val arr = TensorUtils.toFloatArray(o)
                            require(arr.size >= num * 6) { "Layout model output is smaller than its declared shape." }
                            for (i in 0 until num) {
                                val offset = i * 6
                                val x1 = arr[offset] * bitmap.width / wIn
                                val y1 = arr[offset + 1] * bitmap.height / hIn
                                val x2 = arr[offset + 2] * bitmap.width / wIn
                                val y2 = arr[offset + 3] * bitmap.height / hIn
                                val score = arr[offset + 4]
                                val lab = arr[offset + 5].toInt().coerceIn(0, labels.size - 1)
                                if (score < AppConfig.LAYOUT_SCORE_THRESH) continue
                                val bbox = floatArrayOf(
                                    max(0f, min(x1, x2)), max(0f, min(y1, y2)),
                                    min(bitmap.width - 1f, max(x1, x2)), min(bitmap.height - 1f, max(y1, y2))
                                )
                                when (labels[lab]) {
                                    "text", "title", "list" -> boxes.add(Block.TextBlock(lines = emptyList(), isRtl = true, bbox = bbox))
                                    "table" -> boxes.add(Block.TableBlock(rows = 0, cols = 0, cells = emptyList(), bbox = bbox))
                                    "figure" -> {
                                        val crop = Bitmap.createBitmap(bitmap, bbox[0].toInt(), bbox[1].toInt(), (bbox[2]-bbox[0]).toInt().coerceAtLeast(1), (bbox[3]-bbox[1]).toInt().coerceAtLeast(1))
                                        boxes.add(Block.ImageBlock(image = crop, bbox = bbox))
                                    }
                                    "formula" -> {
                                        val crop = Bitmap.createBitmap(bitmap, bbox[0].toInt(), bbox[1].toInt(), (bbox[2]-bbox[0]).toInt().coerceAtLeast(1), (bbox[3]-bbox[1]).toInt().coerceAtLeast(1))
                                        boxes.add(Block.EquationBlock(image = crop, bbox = bbox))
                                    }
                                }
                            }
                        }
                    }
                }
            }
        } finally {
            tensors.values.forEach { it.close() }
        }
        if (boxes.isEmpty()) {
            val w = bitmap.width.toFloat(); val h = bitmap.height.toFloat()
            boxes.add(Block.TextBlock(lines = emptyList(), isRtl = true, bbox = floatArrayOf(0f,0f,w,h)))
        }
        return boxes
    }
}
