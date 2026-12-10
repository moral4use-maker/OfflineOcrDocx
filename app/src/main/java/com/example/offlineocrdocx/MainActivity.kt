package com.example.offlineocrdocx

import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Bundle
import android.widget.Button
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.FileProvider
import androidx.lifecycle.lifecycleScope
import com.example.offlineocrdocx.export.DocxExporter
import com.example.offlineocrdocx.pdf.PdfToBitmaps
import com.example.offlineocrdocx.pipeline.PageProcessor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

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

    private var inputImage: Bitmap? = null
    private var inputPdf: Uri? = null

    private val pickImage = registerForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
        if (uri != null) {
            lifecycleScope.launch {
                inputImage = withContext(Dispatchers.IO) {
                    contentResolver.openInputStream(uri)?.use { ins ->
                        android.graphics.BitmapFactory.decodeStream(ins)
                    }
                }
                inputPdf = null
                tvStatus.text = "تم تحديد صورة"
            }
        }
    }

    private val pickPdf = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) {
            contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            inputPdf = uri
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

        btnPickImage.setOnClickListener { pickImage.launch("image/*") }
        btnPickPdf.setOnClickListener { pickPdf.launch(arrayOf("application/pdf")) }
        btnProcess.setOnClickListener { startProcessing() }
        btnOpenImport.setOnClickListener { startImport() }
    }

    private fun startProcessing() {
        lifecycleScope.launch {
            tvStatus.text = "جارٍ التحضير…"
            val bitmaps: List<Bitmap> = withContext(Dispatchers.IO) {
                when {
                    inputImage != null -> listOfNotNull(inputImage)
                    inputPdf != null -> PdfToBitmaps.renderAllPages(this@MainActivity, inputPdf!!, AppConfig.PDF_RENDER_DPI)
                    else -> emptyList()
                }
            }

            if (bitmaps.isEmpty()) {
                tvStatus.text = "لم يتم اختيار مصدر"
                return@launch
            }

            tvStatus.text = "جارٍ المعالجة (قد يستغرق وقتًا حسب عدد الصفحات)…"

            val processor = PageProcessor(this@MainActivity)
            val allBlocks = mutableListOf<com.example.offlineocrdocx.model.PageBlocks>()

            withContext(Dispatchers.Default) {
                bitmaps.forEachIndexed { index, bmp ->
                    val blocks = processor.processPage(bmp)
                    allBlocks += com.example.offlineocrdocx.model.PageBlocks(index, blocks)
                }
            }

            tvStatus.text = "جارٍ توليد ملف DOCX…"

            val fileUri = withContext(Dispatchers.IO) { DocxExporter.export(this@MainActivity, allBlocks) }

            if (fileUri != null) {
                tvStatus.text = "تم إنشاء الملف: $fileUri\nيمكنك المشاركة الآن."
                shareFile(fileUri)
            } else {
                tvStatus.text = "فشل إنشاء الملف"
            }
        }
    }

    private fun shareFile(uri: Uri) {
        val share = Intent(Intent.ACTION_SEND).apply {
            type = "application/vnd.openxmlformats-officedocument.wordprocessingml.document"
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        startActivity(Intent.createChooser(share, "مشاركة ملف DOCX"))
    }
}
