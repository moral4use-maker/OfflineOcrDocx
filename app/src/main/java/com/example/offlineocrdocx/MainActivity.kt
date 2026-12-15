package com.example.offlineocrdocx

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Bundle
import android.util.Log
import android.widget.Button
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.example.offlineocrdocx.export.DocxExporter
import com.example.offlineocrdocx.model.DictRegistry
import com.example.offlineocrdocx.model.Block
import com.example.offlineocrdocx.model.ModelRegistry
import com.example.offlineocrdocx.model.PageBlocks
import com.example.offlineocrdocx.pdf.PdfToBitmaps
import com.example.offlineocrdocx.pipeline.PageProcessor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.max

class MainActivity : AppCompatActivity() {

    private fun startImport() {
        val i = Intent(this, com.example.offlineocrdocx.ui.ImportActivity::class.java)
        startActivity(i)
    }

    private lateinit var btnPickImage: Button
    private lateinit var btnPickPdf: Button
    private lateinit var btnProcess: Button
    private lateinit var tvStatus: TextView
    private lateinit var btnOpenImport: Button
    private lateinit var progressExtraction: ProgressBar
    private lateinit var tvProgress: TextView
    private val maxImageSide = 2048

    private var inputImage: Bitmap? = null
    private var inputPdf: Uri? = null

    private val pickImage = registerForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
        if (uri != null) {
            lifecycleScope.launch {
                val decoded = withContext(Dispatchers.IO) {
                    decodeSampledImage(uri)
                }
                inputImage?.recycle()
                inputImage = decoded
                inputPdf = null
                tvStatus.text = if (decoded != null) "تم تحديد صورة (${decoded.width}×${decoded.height})" else "تعذر فتح الصورة المحددة"
            }
        }
    }

    private val pickPdf = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) {
            contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            inputPdf = uri
            inputImage?.recycle()
            inputImage = null
            tvStatus.text = "تم تحديد ملف PDF"
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        btnPickImage = findViewById(R.id.btnPickImage)
        btnPickPdf = findViewById(R.id.btnPickPdf)
        btnProcess = findViewById(R.id.btnProcess)
        tvStatus = findViewById(R.id.tvStatus)
        btnOpenImport = findViewById(R.id.btnOpenImport)
        progressExtraction = findViewById(R.id.progressExtraction)
        tvProgress = findViewById(R.id.tvProgress)

        btnPickImage.setOnClickListener { pickImage.launch("image/*") }
        btnPickPdf.setOnClickListener { pickPdf.launch(arrayOf("application/pdf")) }
        btnProcess.setOnClickListener { startProcessing() }
        btnOpenImport.setOnClickListener { startImport() }
    }

    private fun startProcessing() {
        lifecycleScope.launch {
            var bitmapsToRecycle = emptyList<Bitmap>()
            btnProcess.isEnabled = false
            btnPickImage.isEnabled = false
            btnPickPdf.isEnabled = false
            progressExtraction.visibility = android.view.View.VISIBLE
            progressExtraction.isIndeterminate = true
            tvProgress.visibility = android.view.View.VISIBLE
            try {
                val missing = requiredFilesMissing()
                if (missing.isNotEmpty()) {
                    tvStatus.text = "Missing required models or dictionaries:\n${missing.joinToString("\n")}\nOpen Manage OCR models and import the listed files."
                    tvProgress.visibility = android.view.View.GONE
                    progressExtraction.visibility = android.view.View.GONE
                    return@launch
                }
                tvStatus.text = "Preparing document…"
                tvProgress.text = "Loading document"
                val bitmaps: List<Bitmap> = withContext(Dispatchers.IO) {
                    when {
                        inputImage != null -> listOfNotNull(inputImage)
                        inputPdf != null -> PdfToBitmaps.renderAllPages(this@MainActivity, inputPdf!!, AppConfig.PDF_RENDER_DPI)
                        else -> emptyList()
                    }
                }
                bitmapsToRecycle = bitmaps

                if (bitmaps.isEmpty()) {
                    tvStatus.text = "Choose an image or PDF to begin."
                    tvProgress.visibility = android.view.View.GONE
                    progressExtraction.visibility = android.view.View.GONE
                    return@launch
                }

                progressExtraction.isIndeterminate = false
                progressExtraction.max = bitmaps.size
                progressExtraction.progress = 0
                tvStatus.text = "Extracting text…"
                tvProgress.text = "Preparing OCR models"

                val allBlocks = withContext(Dispatchers.Default) {
                    val processor = PageProcessor(this@MainActivity)
                    bitmaps.mapIndexed { index, bitmap ->
                        withContext(Dispatchers.Main) {
                            tvProgress.text = "Extracting page ${index + 1} of ${bitmaps.size}"
                        }
                        val page = PageBlocks(index, processor.processPage(bitmap))
                        withContext(Dispatchers.Main) {
                            progressExtraction.progress = index + 1
                        }
                        page
                    }
                }
                bitmaps.forEach { if (!it.isRecycled) it.recycle() }
                bitmapsToRecycle = emptyList()
                inputImage = null
                tvStatus.text = "Preparing your Word document…"
                tvProgress.text = "Checking extracted content"
                val preview = buildPreview(allBlocks)
                if (preview.isBlank()) {
                    tvStatus.text = "No text was extracted. Check the selected OCR models and try a clearer image."
                    tvProgress.visibility = android.view.View.GONE
                    progressExtraction.visibility = android.view.View.GONE
                    return@launch
                }

                val fileUri = withContext(Dispatchers.IO) { DocxExporter.export(this@MainActivity, allBlocks) }

                if (fileUri != null) {
                    val previewFile = File(cacheDir, "preview_${System.currentTimeMillis()}.txt")
                    withContext(Dispatchers.IO) { previewFile.writeText(preview, Charsets.UTF_8) }
                    startActivity(Intent(this@MainActivity, com.example.offlineocrdocx.ui.DocxPreviewActivity::class.java).apply {
                        putExtra(com.example.offlineocrdocx.ui.DocxPreviewActivity.EXTRA_DOCX_URI, fileUri.toString())
                        putExtra(com.example.offlineocrdocx.ui.DocxPreviewActivity.EXTRA_PREVIEW_PATH, previewFile.absolutePath)
                    })
                    tvStatus.text = "Extraction complete. Review the result and download your DOCX."
                    tvProgress.text = "Completed"
                } else {
                    tvStatus.text = "Could not create the DOCX file."
                    tvProgress.visibility = android.view.View.GONE
                    progressExtraction.visibility = android.view.View.GONE
                }
            } catch (e: OutOfMemoryError) {
                Log.e("OfflineOcrDocx", "Out of memory during OCR processing", e)
                tvStatus.text = "Not enough memory. Try a smaller image or a PDF with fewer pages."
            } catch (e: Exception) {
                Log.e("OfflineOcrDocx", "OCR processing failed", e)
                tvStatus.text = "Extraction failed: ${e.localizedMessage ?: e.javaClass.simpleName}"
                Toast.makeText(this@MainActivity, tvStatus.text, Toast.LENGTH_LONG).show()
            } finally {
                bitmapsToRecycle.forEach { if (!it.isRecycled) it.recycle() }
                inputImage?.takeUnless { it.isRecycled }?.recycle()
                inputImage = null
                btnProcess.isEnabled = true
                btnPickImage.isEnabled = true
                btnPickPdf.isEnabled = true
                if (tvProgress.text != "Completed") {
                    tvProgress.visibility = android.view.View.GONE
                    progressExtraction.visibility = android.view.View.GONE
                }
            }
        }
    }

    private fun buildPreview(pages: List<PageBlocks>): String = buildString {
        pages.sortedBy { it.pageIndex }.forEach { page ->
            val pageText = page.blocks.mapNotNull { block ->
                when (block) {
                    is Block.TextBlock -> block.lines.map { it.text }.filter { it.isNotBlank() }.joinToString("\n").takeIf { it.isNotBlank() }
                    is Block.TableBlock -> block.cells.map { it.text }.filter { it.isNotBlank() }.joinToString(" | ").takeIf { it.isNotBlank() }
                    is Block.ImageBlock -> "[Image]"
                    is Block.EquationBlock -> "[Equation]"
                }
            }
            if (pageText.isNotEmpty()) {
                if (isNotEmpty()) append("\n\n")
                if (pages.size > 1) append("Page ${page.pageIndex + 1}\n\n")
                append(pageText.joinToString("\n\n"))
            }
        }
    }

    private fun decodeSampledImage(uri: Uri): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

        var sampleSize = 1
        while (max(bounds.outWidth / sampleSize, bounds.outHeight / sampleSize) > maxImageSide) {
            sampleSize *= 2
        }
        val options = BitmapFactory.Options().apply {
            inSampleSize = sampleSize
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        return contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, options) }
    }

    private fun requiredFilesMissing(): List<String> {
        val isOcrV5 = getSharedPreferences("model_profile", MODE_PRIVATE)
            .getString("generation", "v6") == "v5"
        val required = if (isOcrV5) {
            listOf(
                "models" to ModelRegistry.DOCLAYOUT,
                "models" to ModelRegistry.DET_V5,
                "models" to ModelRegistry.REC_ARABIC,
                "models" to ModelRegistry.REC_ENGLISH,
                "dicts" to DictRegistry.ARABIC_V5,
                "dicts" to DictRegistry.EN_V5
            )
        } else {
            listOf(
                "models" to ModelRegistry.DOCLAYOUT,
                "models" to ModelRegistry.DET,
                "models" to ModelRegistry.REC_MULTILINGUAL,
                "dicts" to DictRegistry.PPOCRV6
            )
        }
        return required.mapNotNull { (directory, name) ->
            val imported = File(filesDir, "$directory/$name").let { it.isFile && it.length() > 0 }
            val bundled = assets.list(directory)?.contains(name) == true
            name.takeUnless { imported || bundled }
        }
    }
}
