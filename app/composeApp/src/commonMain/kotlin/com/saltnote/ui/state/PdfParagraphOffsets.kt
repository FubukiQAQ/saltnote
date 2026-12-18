package com.saltnote.ui.state

import androidx.compose.ui.text.TextRange
import com.saltnote.bridge.PdfParagraph

private fun String.scalarWidthAt(index: Int): Int =
    if (this[index].isHighSurrogate() && getOrNull(index + 1)?.isLowSurrogate() == true) 2 else 1

internal fun String.scalarToUtf16(offset: Int): Int {
    if (offset < 0) return -1
    var index = 0
    repeat(offset) {
        if (index == length) return -1
        index += scalarWidthAt(index)
    }
    return index
}

internal fun String.utf16ToScalar(offset: Int): Int {
    if (offset !in 0..length) return -1
    var index = 0
    var scalars = 0
    while (index < offset) {
        index += scalarWidthAt(index)
        scalars++
    }
    return scalars.takeIf { index == offset } ?: -1
}

/** Rust inserts two newline scalars between extracted paragraph blocks. */
internal class PdfParagraphOffsets(paragraphs: List<PdfParagraph>) {
    private val text = paragraphs.joinToString("\n\n") { it.text }
    private val boundaries = buildList {
        add(0)
        var index = 0
        while (index < text.length) {
            index += text.scalarWidthAt(index)
            add(index)
        }
    }

    fun range(paragraph: PdfParagraph): TextRange? {
        val start = boundaries.getOrNull(paragraph.charStart) ?: return null
        val end = boundaries.getOrNull(paragraph.charEnd) ?: return null
        return if (end >= start && end - start == paragraph.text.length &&
            text.regionMatches(start, paragraph.text, 0, end - start)
        ) TextRange(start, end) else null
    }

    fun textAt(paragraph: PdfParagraph): String? = range(paragraph)?.let { text.substring(it.start, it.end) }
}
