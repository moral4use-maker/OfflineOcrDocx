package com.example.offlineocrdocx.ui

import android.net.Uri
import android.os.Bundle
import android.view.View
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.example.offlineocrdocx.R
import com.google.android.material.button.MaterialButton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException

class DocxPreviewActivity : AppCompatActivity() {
    private lateinit var docxUri: Uri
    private lateinit var downloadButton: MaterialButton
    private lateinit var status: TextView
    private lateinit var progress: ProgressBar

    private val createDocument = registerForActivityResult(
        ActivityResultContracts.CreateDocument(DOCX_MIME_TYPE)
    ) { destination ->
        if (destination != null) saveDocument(destination)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_docx_preview)

        val uriString = intent.getStringExtra(EXTRA_DOCX_URI)
        if (uriString.isNullOrBlank()) {
            finish()
            return
        }
        docxUri = Uri.parse(uriString)
        val previewPath = intent.getStringExtra(EXTRA_PREVIEW_PATH)
        val previewFile = previewPath?.let(::File)
        downloadButton = findViewById(R.id.btnDownloadDocx)
        status = findViewById(R.id.tvDownloadStatus)
        progress = findViewById(R.id.progressDownload)
        lifecycleScope.launch {
            val preview = withContext(Dispatchers.IO) {
                previewFile?.takeIf { it.isFile }?.readText(Charsets.UTF_8).orEmpty()
            }
            findViewById<TextView>(R.id.tvExtractedPreview).text =
                preview.ifBlank { "No readable text was extracted from this document." }
        }
        downloadButton.setOnClickListener {
            val name = "offline_ocr_${System.currentTimeMillis()}.docx"
            createDocument.launch(name)
        }
    }

    private fun saveDocument(destination: Uri) {
        lifecycleScope.launch {
            downloadButton.isEnabled = false
            progress.visibility = View.VISIBLE
            status.text = "Saving DOCX…"
            try {
                withContext(Dispatchers.IO) {
                    val source = contentResolver.openInputStream(docxUri)
                        ?: error("Could not open the generated DOCX.")
                    val output = contentResolver.openOutputStream(destination)
                        ?: throw IOException("Could not create the selected destination.")
                    source.use { input -> output.use { input.copyTo(it) } }
                }
                status.text = "DOCX saved successfully."
                Toast.makeText(this@DocxPreviewActivity, "DOCX saved", Toast.LENGTH_SHORT).show()
            } catch (e: Exception) {
                status.text = "Download failed: ${e.localizedMessage ?: e.javaClass.simpleName}"
                Toast.makeText(this@DocxPreviewActivity, status.text, Toast.LENGTH_LONG).show()
            } finally {
                downloadButton.isEnabled = true
                progress.visibility = View.GONE
            }
        }
    }

    companion object {
        const val EXTRA_DOCX_URI = "docx_uri"
        const val EXTRA_PREVIEW_PATH = "preview_path"
        private const val DOCX_MIME_TYPE = "application/vnd.openxmlformats-officedocument.wordprocessingml.document"
    }
}
