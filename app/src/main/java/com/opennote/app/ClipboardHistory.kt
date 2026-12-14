package com.opennote.app

const val MAX_CLIPBOARD_ITEMS = 8
private const val CLIPBOARD_BUDGET = 32L * 1024 * 1024
fun clipboardHistorySource(index: Int): Int = -2 - index
fun clipboardHistoryIndex(source: Int): Int? = if (source <= -2) -2 - source else null

/** Newest first, deduplicated and bounded; notebooks and the device clipboard are untouched. */
fun updatedClipboardHistory(history: List<LibraryElement>, element: LibraryElement): List<LibraryElement> {
    val clean = element.copy(content = element.content.copy(undo = emptyList(), redo = emptyList()))
    fun cost(item: LibraryElement) = item.content.strokes.sumOf {
        it.image.length.toLong() * 2 + it.text.length.toLong() * 2 + it.points.size * 16L + 256
    }
    if (cost(clean) > CLIPBOARD_BUDGET) return history
    var bytes = 0L
    return (listOf(clean) + history.filter { it.content != clean.content }).take(MAX_CLIPBOARD_ITEMS).takeWhile { item ->
        bytes += cost(item)
        bytes <= CLIPBOARD_BUDGET
    }
}

/** Long clipboard text keeps an editable, fully visible frame instead of being clipped to A4. */
fun clipboardTextElement(text: String): LibraryElement {
    val ink = Ink(objectPoints(.05f, .05f, .95f, .95f), 0xFF18243B.toInt(), 20f, InkTool.TEXT, text = externalText(text))
    val height = maxOf(500f, (textBoxLayout(ink, 900).height + 20) / .9f)
    require(height <= 10000f) { "This text is too tall for a clipboard item. Import it as a document instead." }
    return LibraryElement("Copied text", NoteDocument(strokes = listOf(ink), pageSize = PageSize(1000f, height)))
}
