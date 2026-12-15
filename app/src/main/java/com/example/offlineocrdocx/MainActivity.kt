package com.example.offlineocrdocx

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Bundle
import android.util.Log
import android.widget.Button
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.FileProvider
import androidx.lifecycle.lifecycleScope
import com.example.offlineocrdocx.export.DocxExporter
import com.example.offlineocrdocx.model.DictRegistry
import com.example.offlineocrdocx.model.ModelRegistry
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

        btnPickImage.setOnClickListener { pickImage.launch("image/*") }
        btnPickPdf.setOnClickListener { pickPdf.launch(arrayOf("application/pdf")) }
        btnProcess.setOnClickListener { startProcessing() }
        btnOpenImport.setOnClickListener { startImport() }
    }

    private fun startProcessing() {
        lifecycleScope.launch {
            btnProcess.isEnabled = false
            btnPickImage.isEnabled = false
            btnPickPdf.isEnabled = false
            try {
                val missing = requiredFilesMissing()
                if (missing.isNotEmpty()) {
                    tvStatus.text = "النماذج أو القاموس التالي مطلوب قبل المعالجة:\n${missing.joinToString("\n")}\nافتح إدارة النماذج واستورد كل ملف في خانته."
                    return@launch
                }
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

                val allBlocks = withContext(Dispatchers.Default) {
                    val processor = PageProcessor(this@MainActivity)
                    bitmaps.mapIndexed { index, bitmap ->
                        com.example.offlineocrdocx.model.PageBlocks(index, processor.processPage(bitmap))
                    }
                }
                if (inputImage != null) {
                    inputImage?.recycle()
                    inputImage = null
                }

                tvStatus.text = "جارٍ توليد ملف DOCX…"

                val fileUri = withContext(Dispatchers.IO) { DocxExporter.export(this@MainActivity, allBlocks) }

                if (fileUri != null) {
                    tvStatus.text = "تم إنشاء الملف: $fileUri\nيمكنك المشاركة الآن."
                    shareFile(fileUri)
                } else {
                    tvStatus.text = "فشل إنشاء الملف. راجع ملفات النماذج وتأكد من اختيار ملفات متوافقة."
                }
            } catch (e: OutOfMemoryError) {
                Log.e("OfflineOcrDocx", "Out of memory during OCR processing", e)
                tvStatus.text = "نفدت ذاكرة الجهاز أثناء المعالجة. اختر صورة أصغر أو أغلق التطبيقات الأخرى، وتأكد من استيراد النماذج المطلوبة فقط."
            } catch (e: Exception) {
                Log.e("OfflineOcrDocx", "OCR processing failed", e)
                tvStatus.text = "فشلت المعالجة: ${e.localizedMessage ?: e.javaClass.simpleName}"
                Toast.makeText(this@MainActivity, tvStatus.text, Toast.LENGTH_LONG).show()
            } finally {
                btnProcess.isEnabled = true
                btnPickImage.isEnabled = true
                btnPickPdf.isEnabled = true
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

    private fun shareFile(uri: Uri) {
        val share = Intent(Intent.ACTION_SEND).apply {
            type = "application/vnd.openxmlformats-officedocument.wordprocessingml.document"
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        startActivity(Intent.createChooser(share, "مشاركة ملف DOCX"))
    }
}
