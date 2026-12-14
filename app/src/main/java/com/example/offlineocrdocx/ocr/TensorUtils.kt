package com.example.offlineocrdocx.ocr

import ai.onnxruntime.OnnxTensor

internal object TensorUtils {
    fun toFloatArray(tensor: OnnxTensor): FloatArray {
        val buffer = tensor.floatBuffer
        return FloatArray(buffer.remaining()).also(buffer::get)
    }
}
