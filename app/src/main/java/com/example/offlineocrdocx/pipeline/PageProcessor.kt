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
import kotlin.math.max
import kotlin.math.min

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

    private fun recognizeFallback(bitmap: Bitmap): List<Block> {
        val detectedLines = detector.detect(bitmap).mapNotNull { quad ->
            val xs = floatArrayOf(quad.pts[0], quad.pts[2], quad.pts[4], quad.pts[6])
            val ys = floatArrayOf(quad.pts[1], quad.pts[3], quad.pts[5], quad.pts[7])
            val left = xs.minOrNull()!!.toInt().coerceIn(0, bitmap.width - 1)
            val right = xs.maxOrNull()!!.toInt().coerceIn(left + 1, bitmap.width)
            val top = ys.minOrNull()!!.toInt().coerceIn(0, bitmap.height - 1)
            val bottom = ys.maxOrNull()!!.toInt().coerceIn(top + 1, bitmap.height)
            val crop = Bitmap.createBitmap(bitmap, left, top, right - left, bottom - top)
            val normalized = rotateIfNeeded(crop, orient.classifyLine(crop))
            val text = recognizeLine(normalized).trim()
            if (text.isBlank()) null else Line(text, floatArrayOf(left.toFloat(), top.toFloat(), right.toFloat(), bottom.toFloat()))
        }
        val lines = if (detectedLines.isNotEmpty()) detectedLines else recognizeByProjection(bitmap)
        if (lines.isEmpty()) return emptyList()

        val isArabic = lines.count { containsArabic(it.text) } * 2 >= lines.size
        val ordered = lines.sortedWith(
            compareBy<Line> { it.bbox[1] }
                .thenBy { if (isArabic) -it.bbox[0] else it.bbox[0] }
        )
        return listOf(
            Block.TextBlock(
                lines = ordered,
                isRtl = isArabic,
                bbox = floatArrayOf(0f, 0f, bitmap.width.toFloat(), bitmap.height.toFloat())
            )
        )
    }

    private fun recognizeByProjection(bitmap: Bitmap): List<Line> {
        val width = bitmap.width
        val height = bitmap.height
        val pixels = IntArray(width * height)
        bitmap.getPixels(pixels, 0, width, 0, 0, width, height)

        val rowInk = IntArray(height)
        val rowThreshold = max(3, width / 400)
        for (y in 0 until height) {
            var count = 0
            val rowStart = y * width
            for (x in 0 until width) {
                val color = pixels[rowStart + x]
                val luminance = (((color shr 16) and 0xff) * 299 +
                    ((color shr 8) and 0xff) * 587 +
                    (color and 0xff) * 114) / 1000
                if (luminance < 190) count++
            }
            rowInk[y] = count
        }

        val activeRows = BooleanArray(height) { y ->
            val start = max(0, y - 1)
            val end = min(height, y + 2)
            (start until end).sumOf { rowInk[it] } >= rowThreshold * (end - start)
        }
        val bands = mutableListOf<IntRange>()
        var y = 0
        while (y < height) {
            if (!activeRows[y]) {
                y++
                continue
            }
            val top = y
            var lastInk = y
            y++
            while (y < height) {
                if (activeRows[y]) lastInk = y
                if (y - lastInk > 2) break
                y++
            }
            val bottom = lastInk + 1
            if (bottom - top >= max(3, height / 1000)) bands += top until bottom
        }

        val results = mutableListOf<Line>()
        for (band in bands) {
            val bandHeight = band.last - band.first + 1
            val columnThreshold = max(1, bandHeight / 10)
            val activeColumns = BooleanArray(width) { x ->
                var count = 0
                for (lineY in band) {
                    val color = pixels[lineY * width + x]
                    val luminance = (((color shr 16) and 0xff) * 299 +
                        ((color shr 8) and 0xff) * 587 +
                        (color and 0xff) * 114) / 1000
                    if (luminance < 190) count++
                }
                count >= columnThreshold
            }
            val maxGap = max(3, bandHeight * 3 / 4)
            val spans = mutableListOf<IntRange>()
            var x = 0
            while (x < width) {
                if (!activeColumns[x]) {
                    x++
                    continue
                }
                val left = x
                var lastInk = x
                x++
                while (x < width) {
                    if (activeColumns[x]) lastInk = x
                    if (x - lastInk > maxGap) break
                    x++
                }
                spans += left..lastInk
            }

            val maxSpanWidth = max(96, bandHeight * 6)
            for (span in spans) {
                var left = span.first
                while (left <= span.last) {
                    val right = min(span.last + 1, left + maxSpanWidth)
                    val padX = max(1, bandHeight / 12)
                    val cropLeft = max(0, left - padX)
                    val cropRight = min(width, right + padX)
                    val padY = max(1, bandHeight / 10)
                    val cropTop = max(0, band.first - padY)
                    val cropBottom = min(height, band.last + 1 + padY)
                    val crop = Bitmap.createBitmap(
                        bitmap, cropLeft, cropTop,
                        cropRight - cropLeft, cropBottom - cropTop
                    )
                    val normalized = rotateIfNeeded(crop, orient.classifyLine(crop))
                    val text = recognizeLine(normalized).trim()
                    if (text.isNotBlank()) {
                        results += Line(
                            text,
                            floatArrayOf(cropLeft.toFloat(), cropTop.toFloat(), cropRight.toFloat(), cropBottom.toFloat())
                        )
                    }
                    left = right
                }
            }
        }
        return results
    }

    fun processPage(input: Bitmap): List<Block> {
        // 0) Document orientation
        val rot = orient.classifyDoc(input)
        val bitmap = rotateIfNeeded(input, rot)

        // 1) Layout blocks
        val blocks = analyzer.analyze(bitmap).toMutableList()
        if (blocks.isEmpty()) {
            return recognizeFallback(bitmap)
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
                        val crop = Bitmap.createBitmap(region, rx0, ry0, rw, rh)
                        val lineRot = orient.classifyLine(crop)
                        val cropN = rotateIfNeeded(crop, lineRot)
                        val style = StyleEstimator.estimate(cropN)
                        val txt = recognizeLine(cropN)
                        Triple(txt, floatArrayOf(x0+rx0.toFloat(), y0+ry0.toFloat(), x0+rx1.toFloat(), y0+ry1.toFloat()), style)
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
        val hasRecognizedText = sortedBlocks.any { block ->
            block is Block.TextBlock && block.lines.any { it.text.isNotBlank() }
        }
        if (!hasRecognizedText) return recognizeFallback(bitmap)
        return sortedBlocks
    }
}
