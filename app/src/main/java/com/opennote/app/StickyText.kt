package com.opennote.app

import androidx.compose.runtime.Composable

@Composable
internal fun StickyNoteTextEditor(notes: NoteViewModel, paper: Ink, onDismiss: () -> Unit) {
    val strokes = notes.document.strokes
    val index = strokes.indexOfFirst { it === paper }
    if (index < 0 || paper.locked || paper.isFoldedSticky) return
    TextEditorDialog(editableStickyText(strokes, index)?.let(strokes::get),
        onDismiss = onDismiss, onApply = { text, size, color, style ->
            val current = notes.document.strokes.indexOfFirst { it === paper }
            if (current >= 0) notes.editStickyText(current, text, size, color, style)
            onDismiss()
        })
}

/** The uppermost editable text on the paper; handwriting remains independent pen ink. */
fun editableStickyText(strokes: List<Ink>, stickyIndex: Int): Int? =
    containedObjects(strokes, stickyIndex).lastOrNull { strokes[it].tool == InkTool.TEXT && !strokes[it].locked }

/** Notes can be edited through their own writing, while a separate object on top blocks the tap. */
internal fun stickyBodyAt(strokes: List<Ink>, point: InkPoint, pageSize: PageSize): Int? {
    val hidden = hiddenByFoldedStickies(strokes)
    val index = strokes.indices.lastOrNull { i -> i !in hidden && strokes[i].stickyLocal(point, pageSize) != null }
        ?: return null
    val sticky = strokes[index]
    if (sticky.isFoldedSticky || sticky.locked || sticky.stickyBarPart(point, pageSize) != null) return null
    val contained = containedObjects(strokes, index)
    val pagePoint = InkPoint(point.x * pageSize.width, point.y * pageSize.height)
    return index.takeUnless {
        (index + 1 until strokes.size).any { i -> i !in hidden && i !in contained &&
            strokes[i].hitByEraser(pagePoint, pagePoint, pageSize.width, pageSize.height, 0f) }
    }
}

/** Put typed text inside the paper, retaining its orientation and clear header/footer margins. */
fun NoteDocument.withStickyText(stickyIndex: Int, text: String, size: Float, color: Int, style: TextStyleSpec): NoteDocument {
    val sticky = strokes.getOrNull(stickyIndex)?.takeIf {
        it.tool == InkTool.STICKY && !it.locked && !it.isFoldedSticky && it.points.size >= 4
    } ?: return this
    if (text.isBlank() || text.length > 16000 || !size.isFinite()) return this
    val existing = editableStickyText(strokes, stickyIndex)
    if (existing != null) return replace(mapOf(existing to strokes[existing].copy(
        text = text, width = size.coerceIn(MIN_TEXT_SIZE, MAX_TEXT_SIZE), color = color, textStyle = style)))
    val a = sticky.points[0]; val b = sticky.points[1]; val d = sticky.points[3]
    fun point(u: Float, v: Float) = InkPoint(a.x + (b.x - a.x) * u + (d.x - a.x) * v,
        a.y + (b.y - a.y) * u + (d.y - a.y) * v)
    val frame = listOf(point(.08f, .18f), point(.92f, .18f), point(.92f, .86f), point(.08f, .86f))
    return add(Ink(frame, color, size.coerceIn(MIN_TEXT_SIZE, MAX_TEXT_SIZE), InkTool.TEXT, text = text, textStyle = style))
}
