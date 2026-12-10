package com.example.offlineocrdocx.model

import android.graphics.Bitmap

sealed class Block(open val bbox: FloatArray) {
    data class TextBlock(
        val lines: List<Line>,
        val isRtl: Boolean,
        override val bbox: FloatArray
    ) : Block(bbox)

    data class TableBlock(
        val rows: Int,
        val cols: Int,
        val cells: List<Cell>,
        override val bbox: FloatArray
    ) : Block(bbox)

    data class ImageBlock(
        val image: Bitmap,
        override val bbox: FloatArray
    ) : Block(bbox)

    data class EquationBlock(
        val image: Bitmap,
        override val bbox: FloatArray
    ) : Block(bbox)
}

data class Line(
    val text: String,
    val bbox: FloatArray,
    val bold: Boolean = false,
    val italic: Boolean = false
)

data class Cell(val r: Int, val c: Int, val rowSpan: Int, val colSpan: Int, val text: String)

data class PageBlocks(val pageIndex: Int, val blocks: List<Block>)
