package com.example.offlineocrdocx.ui

import android.content.Context
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.google.android.material.button.MaterialButton
import com.example.offlineocrdocx.model.DictRegistry
import com.example.offlineocrdocx.model.ModelRegistry
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale

class ImportActivity : AppCompatActivity() {
    private data class ImportSlot(
        val title: String,
        val fileName: String,
        val directory: String,
        val optional: Boolean = false
    )

    private lateinit var list: LinearLayout
    private lateinit var feedback: TextView
    private lateinit var selectedGenerationLabel: TextView
    private var selectedSlot: ImportSlot? = null
    private var generation = "v6"

    private val picker = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        val slot = selectedSlot
        if (uri != null && slot != null) importFile(uri, slot)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val background = Color.rgb(16, 25, 22)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(18), dp(18), dp(24))
            background = roundedBackground(background, dp(0), Color.TRANSPARENT)
        }
        val scroll = ScrollView(this).apply { setBackgroundColor(background) }
        scroll.addView(root)
        setContentView(scroll)

        root.addView(text("Model Generation", 24f, Color.WHITE, bold = true))
        generation = getSharedPreferences(PROFILE_PREFS, Context.MODE_PRIVATE)
            .getString("generation", "v6") ?: "v6"
        val generationChooser = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(8), 0, dp(4))
        }
        val v5Button = MaterialButton(this).apply {
            text = "PP-OCRv5 (~40 MB)"
            cornerRadius = dp(14)
            setOnClickListener { selectGeneration("v5") }
        }
        val v6Button = MaterialButton(this).apply {
            text = "PP-OCRv6 (~65 MB)"
            cornerRadius = dp(14)
            setOnClickListener { selectGeneration("v6") }
        }
        generationChooser.addView(v5Button, LinearLayout.LayoutParams(0, dp(52), 1f))
        generationChooser.addView(v6Button, LinearLayout.LayoutParams(0, dp(52), 1f))
        root.addView(generationChooser)
        selectedGenerationLabel = text("", 14f, Color.rgb(101, 218, 198), bold = true).apply {
            setPadding(0, dp(4), 0, 0)
        }
        root.addView(selectedGenerationLabel)
        root.addView(text("Import each file into its matching slot. Required files are marked; optional models can be skipped.", 14f, Color.LTGRAY).apply {
            setPadding(0, dp(8), 0, dp(12))
        })
        feedback = text("", 14f, Color.rgb(101, 218, 198)).apply {
            visibility = View.GONE
            setPadding(0, dp(4), 0, dp(10))
        }
        root.addView(feedback)
        list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        root.addView(list)
        this.v5Button = v5Button
        this.v6Button = v6Button
        updateGenerationButtons()
        renderSlots()
    }

    private lateinit var v5Button: Button
    private lateinit var v6Button: Button

    private fun selectGeneration(value: String) {
        generation = value
        getSharedPreferences(PROFILE_PREFS, Context.MODE_PRIVATE).edit()
            .putString("generation", value)
            .apply()
        feedback.text = "PP-OCR${value.uppercase(Locale.ROOT)} selected."
        feedback.visibility = View.VISIBLE
        updateGenerationButtons()
        renderSlots()
    }

    private fun updateGenerationButtons() {
        v5Button.isSelected = generation == "v5"
        v6Button.isSelected = generation == "v6"
        v5Button.alpha = if (generation == "v5") 1f else 0.72f
        v6Button.alpha = if (generation == "v6") 1f else 0.72f
        selectedGenerationLabel.text = "Selected profile: PP-OCR${generation.uppercase(Locale.ROOT)}"
    }

    private fun activeSlots(): List<ImportSlot> {
        val shared = listOf(
            ImportSlot("Document layout detector", ModelRegistry.DOCLAYOUT, "models"),
            ImportSlot("Document orientation", ModelRegistry.DOC_ORI, "models", optional = true),
            ImportSlot("Text-line orientation", ModelRegistry.TEXTLINE_ORI, "models", optional = true),
            ImportSlot("Table structure (SLANet)", ModelRegistry.TABLE_STRUCT, "models", optional = true),
            ImportSlot("SLANet table dictionary", DictRegistry.SLANET_PLUS, "dicts", optional = true)
        )
        val selected = if (generation == "v5") {
            listOf(
                ImportSlot("Text detection (DBNet)", ModelRegistry.DET_V5, "models"),
                ImportSlot("Arabic text recognizer", ModelRegistry.REC_ARABIC, "models"),
                ImportSlot("English text recognizer", ModelRegistry.REC_ENGLISH, "models"),
                ImportSlot("Arabic OCR character dictionary", DictRegistry.ARABIC_V5, "dicts"),
                ImportSlot("English OCR character dictionary", DictRegistry.EN_V5, "dicts")
            )
        } else {
            listOf(
                ImportSlot("Text detection (DBNet)", ModelRegistry.DET, "models"),
                ImportSlot("Text recognizer (multilingual)", ModelRegistry.REC_MULTILINGUAL, "models"),
                ImportSlot("OCR character dictionary", DictRegistry.PPOCRV6, "dicts")
            )
        }
        return shared.take(1) + selected + shared.drop(1)
    }

    private fun renderSlots() {
        list.removeAllViews()
        activeSlots().forEach { slot ->
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(14), dp(12), dp(14), dp(12))
                background = roundedBackground(Color.rgb(25, 38, 33), dp(16), Color.rgb(45, 68, 59))
            }
            val title = text(slot.title, 17f, Color.WHITE, bold = true)
            card.addView(title)
            card.addView(text("Required filename: ${slot.fileName}", 12f, Color.LTGRAY).apply {
                setPadding(0, dp(4), 0, 0)
            })
            val status = TextView(this).apply {
                textSize = 13f
                setTextColor(Color.LTGRAY)
                setPadding(0, dp(5), 0, dp(8))
                tag = "status"
            }
            card.addView(status)
            val actions = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.END
            }
            val importButton = MaterialButton(this).apply {
                text = "Import"
                cornerRadius = dp(14)
                setOnClickListener {
                    selectedSlot = slot
                    picker.launch(if (slot.directory == "models") arrayOf("application/octet-stream", "*/*") else arrayOf("text/plain", "*/*"))
                }
            }
            actions.addView(importButton)
            val removeButton = MaterialButton(this).apply {
                text = "Remove"
                cornerRadius = dp(14)
                setOnClickListener {
                    File(File(filesDir, slot.directory), slot.fileName).delete()
                    getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().remove(slot.fileName).apply()
                    feedback.text = "${slot.title} removed."
                    feedback.visibility = View.VISIBLE
                    renderSlots()
                }
            }
            actions.addView(removeButton)
            card.addView(actions)
            val margin = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(10) }
            list.addView(card, margin)
            updateSlotStatus(slot, status, importButton, removeButton)
        }
    }

    private fun updateSlotStatus(slot: ImportSlot, status: TextView, importButton: Button, removeButton: Button) {
        val file = File(File(filesDir, slot.directory), slot.fileName)
        val importedName = getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(slot.fileName, null)
        if (file.isFile && file.length() > 0) {
            status.text = "✓ Imported as ${slot.fileName} · ${formatSize(file.length())}\nSelected file: ${importedName ?: slot.fileName}"
            status.setTextColor(Color.rgb(91, 220, 167))
            importButton.text = "Replace"
            removeButton.visibility = View.VISIBLE
        } else {
            status.text = if (slot.optional) "Optional · Not imported" else "Required · Not imported"
            status.setTextColor(if (slot.optional) Color.LTGRAY else Color.rgb(255, 190, 100))
            importButton.text = "Import"
            removeButton.visibility = View.GONE
        }
    }

    private fun importFile(uri: Uri, slot: ImportSlot) {
        lifecycleScope.launch {
            feedback.visibility = View.VISIBLE
            feedback.text = "Importing ${slot.title}…"
            try {
                val originalName = queryDisplayName(uri) ?: slot.fileName
                require(originalName.endsWith(if (slot.directory == "models") ".onnx" else ".txt", ignoreCase = true)) {
                    "Choose an ${if (slot.directory == "models") "ONNX (.onnx)" else "TXT (.txt)"} file."
                }
                withContext(Dispatchers.IO) {
                    val directory = File(filesDir, slot.directory)
                    check(directory.exists() || directory.mkdirs()) { "Could not create the ${slot.directory} folder." }
                    val destination = File(directory, slot.fileName)
                    val temporary = File(directory, "${slot.fileName}.tmp")
                    try {
                        val input = contentResolver.openInputStream(uri)
                            ?: error("Could not open the selected file.")
                        input.use { source -> temporary.outputStream().use(source::copyTo) }
                        check(temporary.length() > 0) { "The selected file is empty." }
                        check(temporary.renameTo(destination)) { "Could not save the selected file." }
                    } finally {
                        temporary.delete()
                    }
                }
                getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                    .putString(slot.fileName, originalName)
                    .apply()
                feedback.text = "${slot.title} imported successfully."
                renderSlots()
            } catch (e: Exception) {
                feedback.text = "Import failed: ${e.message ?: e.javaClass.simpleName}"
                Toast.makeText(this@ImportActivity, feedback.text, Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun queryDisplayName(uri: Uri): String? =
        contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) cursor.getString(0) else null
        }

    private fun text(value: String, size: Float, color: Int, bold: Boolean = false) =
        TextView(this).apply {
            text = value
            textSize = size
            setTextColor(color)
            if (bold) setTypeface(typeface, android.graphics.Typeface.BOLD)
        }

    private fun formatSize(bytes: Long): String = when {
        bytes >= 1024L * 1024L -> String.format(Locale.getDefault(), "%.1f MB", bytes / (1024f * 1024f))
        bytes >= 1024L -> String.format(Locale.getDefault(), "%.1f KB", bytes / 1024f)
        else -> "$bytes B"
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private fun roundedBackground(color: Int, radius: Int, stroke: Int) =
        android.graphics.drawable.GradientDrawable().apply {
            setColor(color)
            cornerRadius = radius.toFloat()
            if (stroke != Color.TRANSPARENT) setStroke(dp(1), stroke)
        }

    companion object {
        private const val PREFS = "imported_files"
        private const val PROFILE_PREFS = "model_profile"
    }
}
