package com.opennote.app

/** Shared presets keep the template picker and paper settings consistent. */
val PAGE_SIZE_PRESETS = listOf(
    "A3" to PageSize.millimeters(297f, 420f),
    "A4" to PageSize(),
    "A5" to PageSize.millimeters(148f, 210f),
    "A6" to PageSize.millimeters(105f, 148f),
    "A7" to PageSize.millimeters(74f, 105f),
    "Letter" to PageSize.millimeters(215.9f, 279.4f),
    "Legal" to PageSize.millimeters(215.9f, 355.6f),
    "Square" to PageSize(1000f, 1000f)
)

/** Invalid or oversized dimensions never reach the document. */
fun resizedPageDimension(size: PageSize, millimeters: Float, width: Boolean, keepRatio: Boolean): PageSize? =
    runCatching {
        val ratio = size.width / size.height
        if (width) PageSize.millimeters(millimeters, if (keepRatio) millimeters / ratio else size.heightMm)
        else PageSize.millimeters(if (keepRatio) millimeters * ratio else size.widthMm, millimeters)
    }.getOrNull()

/** Physical page geometry in drawing units; 1000 units represent 210 mm. */
data class PageSize(val width: Float = PAGE_WIDTH, val height: Float = PAGE_HEIGHT) {
    init {
        require(width.isFinite() && height.isFinite() && width in 100f..10000f && height in 100f..10000f)
    }
    val widthMm: Float get() = width * 210f / 1000f
    val heightMm: Float get() = height * 210f / 1000f
    fun landscape() = if (width >= height) this else PageSize(height,width)
    fun portrait() = if (height >= width) this else PageSize(height,width)
    fun normalized(point: InkPoint) = point.copy(x = (point.x/width).coerceIn(0f,1f),y = (point.y/height).coerceIn(0f,1f))
    fun control(point: InkPoint) = point.copy(x = (point.x/width).coerceIn(CONTROL_MIN,CONTROL_MAX),y = (point.y/height).coerceIn(CONTROL_MIN,CONTROL_MAX))
    companion object {
        fun millimeters(width: Float,height: Float) = PageSize(width*1000f/210f,height*1000f/210f)
    }
}

/** Reframe visible ink and both histories uniformly; no points are cropped or stretched. */
fun NoteDocument.withPageSize(next: PageSize): NoteDocument {
    if (next == pageSize) return this
    val scale = minOf(next.width/pageSize.width,next.height/pageSize.height)
    val dx = (next.width-pageSize.width*scale)/2/next.width
    val dy = (next.height-pageSize.height*scale)/2/next.height
    fun move(point: InkPoint) = point.copy(x = point.x*pageSize.width*scale/next.width+dx,
        y = point.y*pageSize.height*scale/next.height+dy)
    val transformed = HashMap<Ink,Ink>()
    fun ink(value: Ink): Ink = transformed.getOrPut(value) {
        value.withMappedStickyFrame(value.copy(points = value.points.map(::move),width = value.width*scale,
            shape = value.shape?.let { it.copy(controls = it.controls.map(::move)) }), ::move)
    }
    fun history(edits: List<InkEdit>) = edits.map { edit ->
        edit.copy(added = edit.added.map { it.copy(ink = ink(it.ink)) },removed = edit.removed.map { it.copy(ink = ink(it.ink)) })
    }
    return copy(strokes = strokes.map(::ink),undo = history(undo),redo = history(redo),pageSize = next)
}

/** Bounded bitmap export keeps each orientation's aspect ratio without oversized allocations. */
fun rasterDimensions(size: PageSize, longestSide: Int = 2262): Pair<Int,Int> {
    require(longestSide in 1..4096)
    val scale = longestSide/maxOf(size.width,size.height)
    return kotlin.math.round(size.width*scale).toInt().coerceAtLeast(1) to
        kotlin.math.round(size.height*scale).toInt().coerceAtLeast(1)
}
