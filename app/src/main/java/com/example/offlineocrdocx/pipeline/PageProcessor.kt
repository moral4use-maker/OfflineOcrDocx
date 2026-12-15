package com.example.offlineocrdocx.pipeline

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Matrix
import java.io.File
import com.example.offlineocrdocx.model.Block
import com.example.offlineocrdocx.model.Line
import com.example.offlineocrdocx.model.ModelRegistry
import com.example.offlineocrdocx.model.DictRegistry
import com.example.offlineocrdocx.ocr.*

class PageProcessor(private val context: Context) {
    private val ort = OrtSessionManager(context)
    private val isOcrV5 = context.getSharedPreferences("model_profile", Context.MODE_PRIVATE)
        .getString("generation", "v6") == "v5"

    private val layoutSession = ort.getSession(ModelRegistry.DOCLAYOUT, threads = 2)
    private val detSession = ort.getSession(if (isOcrV5) ModelRegistry.DET_V5 else ModelRegistry.DET, threads = 2)
    private val recSession = if (isOcrV5) null else ort.getSession(ModelRegistry.REC_MULTILINGUAL, threads = 2)
    private val recArabicSession = if (isOcrV5) ort.getSession(ModelRegistry.REC_ARABIC, threads = 2) else null
    private val recEnglishSession = if (isOcrV5) ort.getSession(ModelRegistry.REC_ENGLISH, threads = 2) else null
    private val docOriSession = optionalSession(ModelRegistry.DOC_ORI, threads = 1)
    private val lineOriSession = optionalSession(ModelRegistry.TEXTLINE_ORI, threads = 1)
    private val tableSession = optionalSession(ModelRegistry.TABLE_STRUCT, threads = 1)

    private val analyzer = LayoutAnalyzer(layoutSession)
    private val detector = TextDetector(detSession)
    private val orient = OrientationClassifier(docOriSession, lineOriSession)

    private val dictV6 = DictLoader.load(context, DictRegistry.PPOCRV6)
    private val dictArabic = DictLoader.load(context, DictRegistry.ARABIC_V5)
    private val dictEnglish = DictLoader.load(context, DictRegistry.EN_V5)
    private val recognizer = TextRecognizer(recSession, dictV6, blankAtZero = true)
    private val arabicRecognizer = TextRecognizer(recArabicSession, dictArabic, blankAtZero = true)
    private val englishRecognizer = TextRecognizer(recEnglishSession, dictEnglish, blankAtZero = true)

    private val slanetDict = DictLoader.load(context, DictRegistry.SLANET_PLUS).ifEmpty { DictLoader.load(context, DictRegistry.SLANET) }
    private val tableExtractor = TableStructureExtractor(tableSession, slanetDict)

    private fun optionalSession(fileName: String, threads: Int) =
        if (File(context.filesDir, "models/$fileName").isFile) ort.getSession(fileName, threads)
        else null

    private fun containsArabic(text: String): Boolean {
        for (ch in text) {
            val code = ch.code
            if ((code in 0x0600..0x06FF) || (code in 0x0750..0x077F) || (code in 0x08A0..0x08FF) || (code in 0xFB50..0xFDFF) || (code in 0xFE70..0xFEFF)) return true
        }
        return false
    }

    private fun recognizeLine(crop: Bitmap): String {
        if (!isOcrV5) return recognizer.recognize(listOf(crop), isRtl = true).firstOrNull().orEmpty()
        val arabic = arabicRecognizer.recognize(listOf(crop), isRtl = true).firstOrNull().orEmpty()
        val english = englishRecognizer.recognize(listOf(crop), isRtl = false).firstOrNull().orEmpty()
        val arabicCount = arabic.count { containsArabic(it.toString()) }
        val englishCount = english.count { it.isLetter() && !containsArabic(it.toString()) }
        return when {
            arabicCount > englishCount -> arabic
            englishCount > arabicCount -> english
            arabic.length >= english.length -> arabic
            else -> english
        }
    }

    private fun rotateIfNeeded(src: Bitmap, angle: Int): Bitmap {
        if (angle % 360 == 0) return src
        val m = Matrix(); m.postRotate(angle.toFloat())
        return Bitmap.createBitmap(src, 0, 0, src.width, src.height, m, true)
    }

    fun processPage(input: Bitmap): List<Block> {
        // 0) Document orientation
        val rot = orient.classifyDoc(input)
        val bitmap = rotateIfNeeded(input, rot)

        // 1) Layout blocks
        val blocks = analyzer.analyze(bitmap).toMutableList()
        if (blocks.isEmpty()) {
            // Fallback to full-page text
            val quads = detector.detect(bitmap)
            val items = quads.mapNotNull { q ->
                val xs = floatArrayOf(q.pts[0], q.pts[2], q.pts[4], q.pts[6])
                val ys = floatArrayOf(q.pts[1], q.pts[3], q.pts[5], q.pts[7])
                val minx = xs.minOrNull()!!.toInt().coerceAtLeast(0)
                val maxx = xs.maxOrNull()!!.toInt().coerceAtMost(bitmap.width - 1)
                val miny = ys.minOrNull()!!.toInt().coerceAtLeast(0)
                val maxy = ys.maxOrNull()!!.toInt().coerceAtMost(bitmap.height - 1)
                val w = (maxx - minx + 1).coerceAtLeast(1)
                val h = (maxy - miny + 1).coerceAtLeast(1)
                try {
                    val crop = Bitmap.createBitmap(bitmap, minx, miny, w, h)
                    val lineRot = orient.classifyLine(crop)
                    val cropN = rotateIfNeeded(crop, lineRot)
                    val style = StyleEstimator.estimate(cropN)
                    val txt = recognizeLine(cropN)
                    Triple(txt, floatArrayOf(minx.toFloat(), miny.toFloat(), maxx.toFloat(), maxy.toFloat()), style)
                } catch (_: Exception) { null }
            }.filter { it.first.isNotBlank() }
            val isArabicMajority = items.count { containsArabic(it.first) } >= (items.size + 1) / 2
            val sorted = if (isArabicMajority) items.sortedWith(compareBy({ it.second[1] }, { -it.second[0] })) else items.sortedWith(compareBy({ it.second[1] }, { it.second[0] }))
            val lines = sorted.map { (t, box, st) -> Line(text = t, bbox = box, bold = st.bold, italic = st.italic) }
            return listOf(Block.TextBlock(lines = lines, isRtl = isArabicMajority, bbox = floatArrayOf(0f,0f,bitmap.width.toFloat(), bitmap.height.toFloat())))
        }

        // 2) Process each block by type
        val result = mutableListOf<Block>()
        for (b in blocks) {
            when (b) {
                is Block.TextBlock -> {
                    val x0 = b.bbox[0].toInt(); val y0 = b.bbox[1].toInt();
                    val x1 = b.bbox[2].toInt(); val y1 = b.bbox[3].toInt()
                    val w = (x1 - x0).coerceAtLeast(1); val h = (y1 - y0).coerceAtLeast(1)
                    val region = try { Bitmap.createBitmap(bitmap, x0, y0, w, h) } catch (_: Exception) { bitmap }
                    val quads = detector.detect(region)
                    val items = quads.mapNotNull { q ->
                        val xs = floatArrayOf(q.pts[0], q.pts[2], q.pts[4], q.pts[6])
                        val ys = floatArrayOf(q.pts[1], q.pts[3], q.pts[5], q.pts[7])
                        val rx0 = xs.minOrNull()!!.toInt().coerceAtLeast(0)
                        val rx1 = xs.maxOrNull()!!.toInt().coerceAtMost(region.width - 1)
                        val ry0 = ys.minOrNull()!!.toInt().coerceAtLeast(0)
                        val ry1 = ys.maxOrNull()!!.toInt().coerceAtMost(region.height - 1)
                        val rw = (rx1 - rx0 + 1).coerceAtLeast(1)
                        val rh = (ry1 - ry0 + 1).coerceAtLeast(1)
                        try {
                            val crop = Bitmap.createBitmap(region, rx0, ry0, rw, rh)
                            val lineRot = orient.classifyLine(crop)
                            val cropN = rotateIfNeeded(crop, lineRot)
                            val style = StyleEstimator.estimate(cropN)
                            val txt = recognizeLine(cropN)
                            Triple(txt, floatArrayOf(x0+rx0.toFloat(), y0+ry0.toFloat(), x0+rx1.toFloat(), y0+ry1.toFloat()), style)
                        } catch (_: Exception) { null }
                    }.filter { it.first.isNotBlank() }
                    val isArabic = items.count { containsArabic(it.first) } >= (items.size + 1) / 2
                    val sorted = if (isArabic) items.sortedWith(compareBy({ it.second[1] }, { -it.second[0] })) else items.sortedWith(compareBy({ it.second[1] }, { it.second[0] }))
                    val lines = sorted.map { (t, box, st) -> Line(text = t, bbox = box, bold = st.bold, italic = st.italic) }
                    result += Block.TextBlock(lines = lines, isRtl = isArabic, bbox = b.bbox)
                }
                is Block.TableBlock -> {
                    val x0 = b.bbox[0].toInt(); val y0 = b.bbox[1].toInt();
                    val x1 = b.bbox[2].toInt(); val y1 = b.bbox[3].toInt()
                    val w = (x1 - x0).coerceAtLeast(1); val h = (y1 - y0).coerceAtLeast(1)
                    val region = try { Bitmap.createBitmap(bitmap, x0, y0, w, h) } catch (_: Exception) { null }
                    val table = region?.let { tableExtractor.extract(it) }
                    if (table != null) {
                        // map to original bbox and append
                        result += table.copy(bbox = b.bbox)
                    } else if (region != null) {
                        // Fallback: insert as image to preserve layout
                        result += Block.ImageBlock(region, b.bbox)
                    }
                }
                is Block.ImageBlock -> result += b
                is Block.EquationBlock -> result += b
            }
        }

        // 3) Sort blocks by reading order: top-to-bottom, and for RTL text invert x
        val sortedBlocks = result.sortedWith(compareBy({ it.bbox[1] }, { it.bbox[0] }))
        return sortedBlocks
    }
}
