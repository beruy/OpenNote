package com.opennote.app

const val MAX_IMAGE_NOTEBOOK_PAGES = 20

/** Build all pages before publishing a notebook; a failed page never creates a partial import. */
fun <T> imageNotebook(sources: List<T>, read: (T) -> Ink): Notebook {
    require(sources.size in 1..MAX_IMAGE_NOTEBOOK_PAGES) { "Select 1–$MAX_IMAGE_NOTEBOOK_PAGES images" }
    var total = 0L
    return Notebook(sources.map { source ->
        val image = read(source)
        total += image.image.length
        require(total <= 40L * 1024 * 1024) { "Images are too large. Import fewer pages at a time." }
        imageNotebookPage(image)
    })
}

/** Keep the photograph's aspect ratio, with letterboxing only for extreme page dimensions. */
fun imageNotebookPage(image: Ink, sourceSize: PageSize = PageSize()): NoteDocument {
    require(image.tool == InkTool.IMAGE && image.image.isNotBlank() && image.points.size >= 4)
    val box = requireNotNull(selectionBounds(listOf(image), setOf(0)))
    val width = (box.maxX - box.minX) * sourceSize.width
    val height = (box.maxY - box.minY) * sourceSize.height
    require(width > 0 && height > 0)
    val ratio = height / width
    val size = PageSize(1000f, (1000f * ratio).coerceIn(100f, 10000f))
    val w = minOf(1f, size.height / (size.width * ratio))
    val h = w * size.width * ratio / size.height
    val background = image.copy(points = objectPoints((1-w)/2, (1-h)/2, (1+w)/2, (1+h)/2),
        locked = true, isBackground = true, groupId = null)
    return NoteDocument(strokes = listOf(background), undo = emptyList(), pageSize = size)
}
