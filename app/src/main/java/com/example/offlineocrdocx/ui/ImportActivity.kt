package com.example.offlineocrdocx.ui

import android.content.ClipData
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.widget.Button
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import com.example.offlineocrdocx.R
import com.example.offlineocrdocx.model.ModelRegistry
import java.io.File

class ImportActivity : AppCompatActivity() {

    private lateinit var tvStatus: TextView
    private lateinit var btnImportModels: Button
    private lateinit var btnImportDicts: Button
    private lateinit var btnImportAll: Button

    private val pickModels = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        uri?.let { importSingle(it, toModels = true) }
        refreshStatus()
    }

    private val pickDicts = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        uri?.let { importSingle(it, toModels = false) }
        refreshStatus()
    }

    private val pickMultiple = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode == RESULT_OK) {
            val data = result.data
            if (data != null) {
                val clip: ClipData? = data.clipData
                if (clip != null) {
                    for (i in 0 until clip.itemCount) {
                        importSingle(clip.getItemAt(i).uri, auto = true)
                    }
                } else {
                    data.data?.let { importSingle(it, auto = true) }
                }
            }
        }
        refreshStatus()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_import)
        tvStatus = findViewById(R.id.tvImportStatus)
        btnImportModels = findViewById(R.id.btnImportModels)
        btnImportDicts = findViewById(R.id.btnImportDicts)
        btnImportAll = findViewById(R.id.btnImportAll)

        btnImportModels.setOnClickListener {
            pickModels.launch(arrayOf("application/octet-stream", "application/zip", "*/*"))
        }
        btnImportDicts.setOnClickListener {
            pickDicts.launch(arrayOf("text/plain", "*/*"))
        }
        btnImportAll.setOnClickListener {
            val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                addCategory(Intent.CATEGORY_OPENABLE)
                type = "*/*"
                putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
            }
            pickMultiple.launch(intent)
        }
        refreshStatus()
    }

    private fun importSingle(uri: Uri, toModels: Boolean? = null, auto: Boolean = false) {
        val name = guessFileName(uri) ?: return
        val isModel = toModels ?: name.lowercase().endsWith(".onnx")
        val destDir = File(filesDir, if (isModel) "models" else "dicts").apply { mkdirs() }
        // If auto, keep original name; else try mapping to known registry names if similar
        val mapped = if (!isModel) name else mapToRegistry(name)
        val dest = File(destDir, mapped)
        try {
            contentResolver.openInputStream(uri)?.use { ins ->
                dest.outputStream().use { outs ->
                    ins.copyTo(outs)
                }
            }
        } catch (_: Exception) { }
    }

    private fun mapToRegistry(name: String): String {
        val candidates = listOf(
            ModelRegistry.DOCLAYOUT,
            ModelRegistry.DET,
            ModelRegistry.DOC_ORI,
            ModelRegistry.TEXTLINE_ORI,
            ModelRegistry.REC_MULTILINGUAL,
            ModelRegistry.REC_ARABIC,
            ModelRegistry.REC_ENGLISH,
            ModelRegistry.TABLE_STRUCT
        )
        val lower = name.lowercase()
        val hit = candidates.firstOrNull { lower.contains(it.lowercase().substringBefore('.').replace('_','-').replace("onnx","")) }
        return hit ?: name
    }

    private fun guessFileName(uri: Uri): String? {
        return try {
            var result: String? = null
            contentResolver.query(uri, null, null, null, null)?.use { cursor ->
                val nameIndex = cursor.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
                if (cursor.moveToFirst() && nameIndex >= 0) {
                    result = cursor.getString(nameIndex)
                }
            }
            if (result == null) {
                result = uri.lastPathSegment?.substringAfterLast('/')
            }
            result
        } catch (e: Exception) { null }
    }

    private fun refreshStatus() {
        val modelsDir = File(filesDir, "models")
        val dictsDir = File(filesDir, "dicts")
        val models = if (modelsDir.exists()) modelsDir.list()?.toList() ?: emptyList() else emptyList()
        val dicts = if (dictsDir.exists()) dictsDir.list()?.toList() ?: emptyList() else emptyList()
        val req = listOf(
            "Required/Recommended models:",
            "- ${ModelRegistry.DOCLAYOUT}",
            "- ${ModelRegistry.DET}",
            "- ${ModelRegistry.REC_MULTILINGUAL} (or ${ModelRegistry.REC_ARABIC}+${ModelRegistry.REC_ENGLISH})",
            "- ${ModelRegistry.DOC_ORI} (optional)",
            "- ${ModelRegistry.TEXTLINE_ORI} (optional)",
            "- ${ModelRegistry.TABLE_STRUCT} (optional for tables)",
            "",
            "Present models: ${models.joinToString()}",
            "Present dicts: ${dicts.joinToString()}"
        )
        tvStatus.text = req.joinToString("\n")
    }
}
