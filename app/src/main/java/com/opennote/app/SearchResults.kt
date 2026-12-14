package com.opennote.app

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString

data class NotebookSearchHit(val pageIndex: Int?, val excerpt: String)

/** Resolve the same content used by library filtering, keeping the matching page for navigation. */
fun notebookSearchHit(book: NamedNotebook, query: String, indexed: (NoteDocument) -> String? = { null }): NotebookSearchHit? =
    notebookSearchHit(book, query, indexed) {}

internal fun notebookSearchHit(book: NamedNotebook, query: String, indexed: (NoteDocument) -> String?, checkActive: () -> Unit): NotebookSearchHit? {
    val needle = query.trim().takeIf { it.isNotEmpty() } ?: return null
    book.notebook.pages.forEachIndexed { index, page ->
        checkActive()
        val candidates = page.outlineTitles() + page.strokes.filterNot { it.isBackground }.map { it.text } +
            listOf(page.nativePdfText()) + listOfNotNull(indexed(page))
        candidates.firstNotNullOfOrNull { excerptAround(it, needle) }?.let { return NotebookSearchHit(index, it) }
    }
    return listOf(book.name, book.tags).firstNotNullOfOrNull { excerptAround(it, needle) }?.let { NotebookSearchHit(null, it) }
}

fun highlightedSearchText(text: String, query: String): AnnotatedString = buildAnnotatedString {
    append(text)
    val needle = query.trim()
    if (needle.isNotEmpty()) {
        var start = text.indexOf(needle, ignoreCase = true)
        while (start >= 0) {
            addStyle(SpanStyle(background = Color(0xFFFFE082), color = Color(0xFF18243B)), start, start + needle.length)
            start = text.indexOf(needle, start + needle.length, ignoreCase = true)
        }
    }
}
