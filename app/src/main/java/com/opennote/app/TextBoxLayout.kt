package com.opennote.app

import android.graphics.Path
import android.graphics.RectF
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import kotlin.math.roundToInt

/** Layout in physical page units: page drawing, exports, insertion, and scratching share this setup. */
fun textBoxLayout(ink: Ink, width: Int, height: Float = 0f): StaticLayout {
    val paint = TextPaint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
        color = ink.color; textSize = ink.width.coerceAtLeast(1f)
        typeface = TextFonts.resolve(ink.textStyle.font, ink.textStyle.bold, ink.textStyle.italic)
        isUnderlineText = ink.textStyle.underline; isStrikeThruText = ink.textStyle.strike
    }
    val contentWidth = (width - 2 * ink.textStyle.inset(width.toFloat(), height)).roundToInt().coerceAtLeast(1)
    return StaticLayout.Builder.obtain(ink.text, 0, ink.text.length, paint, contentWidth)
        .setAlignment(when (ink.textStyle.alignment) {
            TextAlignment.LEFT -> Layout.Alignment.ALIGN_NORMAL
            TextAlignment.CENTER -> Layout.Alignment.ALIGN_CENTER
            TextAlignment.RIGHT -> Layout.Alignment.ALIGN_OPPOSITE
        }).setIncludePad(false).build()
}

fun textWordLayout(ink: Ink, page: PageSize): TextWordLayout {
    val frame = TextBoxFrame.of(ink, page) ?: return TextWordLayout(emptyList(), emptyList())
    val layout = textBoxLayout(ink, frame.width.roundToInt().coerceAtLeast(1), frame.height)
    val inset = ink.textStyle.inset(frame.width, frame.height)
    val words = mutableListOf<LaidOutWord>(); val boundaries = mutableListOf<WordBoundary>()
    textWordSpans(ink.text).forEach { span ->
        val first = layout.getLineForOffset(span.start); val last = layout.getLineForOffset(span.end - 1)
        val rectangles = (first..last).mapNotNull { line ->
            val start = maxOf(span.start, layout.getLineStart(line)); val end = minOf(span.end, layout.getLineEnd(line))
            val path = Path(); val bounds = RectF()
            layout.getSelectionPath(start, end, path); path.computeBounds(bounds, true)
            bounds.offset(inset, inset)
            val clipped = TextBounds(bounds.left.coerceAtLeast(0f), bounds.top.coerceAtLeast(0f),
                bounds.right.coerceAtMost(frame.width), bounds.bottom.coerceAtMost(frame.height))
            clipped.takeIf { it.right > it.left && it.bottom > it.top }
        }
        words += LaidOutWord(span, rectangles)
        fun edge(offset: Int, line: Int, x: Float) {
            boundaries += WordBoundary(offset, x + inset, layout.getLineTop(line) + inset, layout.getLineBottom(line) + inset)
        }
        edge(span.start, first, layout.getPrimaryHorizontal(span.start))
        val endX = if (layout.getLineForOffset(span.end) == last) layout.getPrimaryHorizontal(span.end)
            else if (layout.getParagraphDirection(last) < 0) layout.getLineLeft(last) else layout.getLineRight(last)
        edge(span.end, last, endX)
    }
    if (boundaries.isEmpty()) boundaries += WordBoundary(0, layout.getPrimaryHorizontal(0) + inset, inset, layout.height + inset)
    return TextWordLayout(words, boundaries)
}

fun handwritingInsertionOffset(box: Ink, strokes: List<Ink>, page: PageSize): Int? {
    val anchor = handwritingAnchor(box, strokes, page) ?: return null
    return textWordLayout(box, page).nearestBoundary(anchor)
}
