package com.example.offlineocrdocx.ocr

import android.content.Context
import java.io.File

object DictLoader {
    fun load(context: Context, assetFile: String): List<String> {
        // Prefer user-imported dict under filesDir/dicts
        val user = File(context.filesDir, "dicts/$assetFile")
        if (user.exists()) {
            return try { user.bufferedReader(Charsets.UTF_8).use { br -> br.lineSequence().map { it.trimEnd('\r','\n') }.toList() } } catch (e: Exception) { emptyList() }
        }
        // Fallback to assets/dicts
        val path = "dicts/$assetFile"
        return try {
            context.assets.open(path).bufferedReader(Charsets.UTF_8).use { br ->
                br.lineSequence().map { it.trimEnd('\r','\n') }.toList()
            }
        } catch (e: Exception) {
            emptyList()
        }
    }
}
