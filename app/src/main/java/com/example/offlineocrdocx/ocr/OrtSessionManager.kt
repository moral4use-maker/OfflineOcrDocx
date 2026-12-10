package com.example.offlineocrdocx.ocr

import android.content.Context
import android.os.Build
import ai.onnxruntime.*
import com.example.offlineocrdocx.AppConfig
import java.io.File
import java.util.concurrent.ConcurrentHashMap

class OrtSessionManager(private val context: Context) {
    private val env: OrtEnvironment = OrtEnvironment.getEnvironment()
    private val cache = ConcurrentHashMap<String, OrtSession>()

    private fun ensureModel(assetNameOrFileName: String): File {
        // 1) Prefer user-imported file in filesDir/models
        val userFile = File(context.filesDir, "models/$assetNameOrFileName")
        if (userFile.exists()) return userFile
        // 2) If exists in assets/models, copy once to filesDir/models
        return try {
            val outFile = File(context.filesDir, "models/$assetNameOrFileName")
            outFile.parentFile?.mkdirs()
            context.assets.open("models/$assetNameOrFileName").use { input ->
                outFile.outputStream().use { output -> input.copyTo(output) }
            }
            outFile
        } catch (e: Exception) {
            throw IllegalStateException("Model not found: $assetNameOrFileName. Please import it via the Import screen.")
        }
    }

    fun getSession(assetModelName: String, threads: Int = AppConfig.ORT_THREADS, useNnapiIfAvailable: Boolean = AppConfig.USE_NNAPI): OrtSession? {
        return try {
            cache.getOrPut(assetModelName) {
                val modelFile = ensureModel(assetModelName)
                val so = OrtSession.SessionOptions().apply {
                    setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
                    setIntraOpNumThreads(threads)
                    setInterOpNumThreads(threads)
                    setCPUArenaAllocator(true)
                    setMemoryPatternOptimization(true)
                    if (useNnapiIfAvailable && Build.VERSION.SDK_INT >= 27) {
                        try { addNnapi() } catch (_: Exception) { }
                    }
                }
                env.createSession(modelFile.absolutePath, so)
            }
        } catch (_: Exception) {
            null
        }
    }
}
