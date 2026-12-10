package com.example.offlineocrdocx.export

import android.content.Context
import android.net.Uri
import androidx.core.content.FileProvider
import com.example.offlineocrdocx.model.Block
import com.example.offlineocrdocx.model.PageBlocks
import org.apache.poi.xwpf.usermodel.ParagraphAlignment
import org.apache.poi.xwpf.usermodel.XWPFDocument
import org.apache.poi.xwpf.usermodel.XWPFRun
import org.apache.poi.xwpf.usermodel.XWPFTable
import org.openxmlformats.schemas.wordprocessingml.x2006.main.*
import java.io.File
import java.io.FileOutputStream

object DocxExporter {
    fun export(context: Context, pages: List<PageBlocks>): Uri? {
        return try {
            val doc = XWPFDocument()

            fun applyMerges(table: XWPFTable, block: Block.TableBlock) {
                // Horizontal: use gridSpan on the starting cell
                // Vertical: use vMerge (restart/continue)
                for (cell in block.cells) {
                    val xCell = table.getRow(cell.r).getCell(cell.c)
                    val tcPr = xCell.ctTc.addNewTcPr()
                    if (cell.colSpan > 1) {
                        val gridSpan = CTDecimalNumber.Factory.newInstance()
                        gridSpan.`val` = java.math.BigInteger.valueOf(cell.colSpan.toLong())
                        tcPr.gridSpan = gridSpan
                    }
                    if (cell.rowSpan > 1) {
                        val vMerge = CTVMerge.Factory.newInstance()
                        vMerge.`val` = STMerge.RESTART
                        tcPr.vMerge = vMerge
                        // subsequent rows mark CONTINUE
                        for (rr in cell.r + 1 until (cell.r + cell.rowSpan)) {
                            val cont = table.getRow(rr).getCell(cell.c)
                            val cpr = cont.ctTc.addNewTcPr()
                            val vm = CTVMerge.Factory.newInstance(); vm.`val` = STMerge.CONTINUE
                            cpr.vMerge = vm
                        }
                    }
                }
            }

            pages.sortedBy { it.pageIndex }.forEach { page ->
                page.blocks.forEach { block ->
                    when (block) {
                        is Block.TextBlock -> {
                            val p = doc.createParagraph()
                            if (block.isRtl) {
                                p.alignment = ParagraphAlignment.RIGHT
                                val ppr = p.ctP.apply { if (!isSetPPr) addNewPPr() }
                                val bidi = CTOnOff.Factory.newInstance(); bidi.`val` = STOnOff.ON
                                ppr.pPr.bidi = bidi
                            } else {
                                p.alignment = ParagraphAlignment.LEFT
                            }
                            if (block.lines.isEmpty()) {
                                p.createRun().setText("")
                            } else {
                                block.lines.forEachIndexed { i, line ->
                                    val r: XWPFRun = p.createRun()
                                    r.setFontFamily(if (block.isRtl) "Amiri" else "Calibri")
                                    r.isBold = line.bold
                                    r.isItalic = line.italic
                                    r.setText(line.text)
                                    if (i < block.lines.size - 1) r.addBreak()
                                }
                            }
                        }
                        is Block.ImageBlock -> {
                            val p = doc.createParagraph()
                            val run = p.createRun()
                            val imgFile = File(context.cacheDir, "img_${System.nanoTime()}.png")
                            FileOutputStream(imgFile).use { fos ->
                                block.image.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, fos)
                            }
                            imgFile.inputStream().use { ins ->
                                run.addPicture(
                                    ins,
                                    org.apache.poi.xwpf.usermodel.Document.PICTURE_TYPE_PNG,
                                    imgFile.name,
                                    org.apache.poi.util.Units.toEMU(block.image.width.toDouble()),
                                    org.apache.poi.util.Units.toEMU(block.image.height.toDouble())
                                )
                            }
                            imgFile.delete()
                        }
                        is Block.TableBlock -> {
                            val rows = if (block.rows > 0) block.rows else 1
                            val cols = if (block.cols > 0) block.cols else 1
                            val table = doc.createTable(rows, cols)
                            block.cells.forEach { cell ->
                                val c = table.getRow(cell.r).getCell(cell.c)
                                if (c.paragraphs.isNotEmpty()) c.removeParagraph(0)
                                c.addParagraph().createRun().apply {
                                    setFontFamily("Calibri")
                                    setText(cell.text)
                                }
                            }
                            applyMerges(table, block)
                        }
                        is Block.EquationBlock -> {
                            val p = doc.createParagraph()
                            val run = p.createRun()
                            val eqFile = File(context.cacheDir, "eq_${System.nanoTime()}.png")
                            FileOutputStream(eqFile).use { fos ->
                                block.image.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, fos)
                            }
                            eqFile.inputStream().use { ins ->
                                run.addPicture(
                                    ins,
                                    org.apache.poi.xwpf.usermodel.Document.PICTURE_TYPE_PNG,
                                    eqFile.name,
                                    org.apache.poi.util.Units.toEMU(block.image.width.toDouble()),
                                    org.apache.poi.util.Units.toEMU(block.image.height.toDouble())
                                )
                            }
                            eqFile.delete()
                        }
                    }
                }
                doc.createParagraph().createRun().addBreak(org.apache.poi.xwpf.usermodel.BreakType.PAGE)
            }

            val outDir = File(context.getExternalFilesDir(null), "exports").apply { mkdirs() }
            val outFile = File(outDir, "ocr_export_${System.currentTimeMillis()}.docx")
            FileOutputStream(outFile).use { doc.write(it) }
            doc.close()

            FileProvider.getUriForFile(context, context.packageName + ".fileprovider", outFile)
        } catch (e: Exception) {
            e.printStackTrace()
            null
        }
    }
}
