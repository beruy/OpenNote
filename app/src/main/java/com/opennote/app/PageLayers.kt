package com.opennote.app

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

// ---- Layers ----
// The page's objects (pictures, text, shapes, tables, sticky notes, audio, video) in drawing order,
// topmost first. Handwriting is not listed one stroke at a time; it keeps its place between them.
// Writing on a sticky note or table moves with it and is not listed separately.

internal data class LayerEntry(val index: Int, val label: String, val icon: AppIcon, val locked: Boolean)

private fun Ink.layerLabel(): Pair<String, AppIcon> {
    attachedFile?.let { return "File: ${it.name}" to AppIcon.LINK }
    formulaLatex?.let { return "Formula: ${it.take(30)}" to AppIcon.TEXT }
    PdfSource.parse(image)?.let { return "PDF page ${it.page + 1}" to AppIcon.IMAGE }
    return when (tool) {
        InkTool.IMAGE -> "Picture" to AppIcon.IMAGE
        InkTool.TEXT -> "Text: ${text.lineSequence().firstOrNull { it.isNotBlank() }?.trim()?.take(30).orEmpty()}" to AppIcon.TEXT
        InkTool.TABLE -> "Table" to AppIcon.TABLE
        InkTool.STICKY -> (if (isFoldedSticky) "Sticky note (folded)" else "Sticky note") to AppIcon.STICKY
        InkTool.AUDIO -> text.ifBlank { "Audio" }.take(40) to AppIcon.MIC
        InkTool.VIDEO -> "Video" to AppIcon.VIDEO
        else -> (shape?.kind?.label ?: "Shape") to AppIcon.SHAPE
    }
}

private val Ink.isLayerObject: Boolean get() = !isBackground && points.isNotEmpty() &&
    (tool != InkTool.PEN && tool != InkTool.HIGHLIGHTER || shape != null)

/** Objects of the page that can be reordered, topmost first. */
internal fun NoteDocument.layerEntries(): List<LayerEntry> {
    val hidden = hiddenByFoldedStickies(strokes)
    val carried = strokes.indices.filter { strokes[it].isContainer }.flatMap { containedObjects(strokes, it) }.toSet()
    return strokes.indices.reversed().filter { it !in hidden && it !in carried && strokes[it].isLayerObject }.map { i ->
        val (label, icon) = strokes[i].layerLabel()
        LayerEntry(i, label, icon, strokes[i].locked)
    }
}

/**
 * The object at [index] (with what lies on it) moved one place up or down among the listed
 * objects: just above or just below its neighbour. Unchanged at either end or when locked.
 */
internal fun NoteDocument.moveLayer(index: Int, up: Boolean): NoteDocument {
    val ink = strokes.getOrNull(index)?.takeIf { !it.locked } ?: return this
    val order = layerEntries().map { it.index }.reversed()
    val position = order.indexOf(index).takeIf { it >= 0 } ?: return this
    val neighbour = order.getOrNull(if (up) position + 1 else position - 1) ?: return this
    val moving = withContents(strokes, setOf(index), includeGroups = false).sorted()
    val around = withContents(strokes, setOf(neighbour), includeGroups = false).sorted()
    val rest = strokes.indices.filter { it !in moving }
    val at = if (up) rest.indexOf(around.last()) + 1 else rest.indexOf(around.first())
    if (at < 0) return this
    val next = (rest.subList(0, at) + moving + rest.subList(at, rest.size)).map { strokes[it] }
    if (next == strokes) return this
    check(next.contains(ink))
    return replace(next.mapIndexed { i, value -> i to value }.toMap())
}

/** The layers window: tap a layer to select it; arrows move it one place; the buttons send it to the front or back. */
@androidx.compose.runtime.Composable
internal fun LayersPanel(notes: NoteViewModel, grip: Modifier) {
    val entries = remember(notes.document.strokes) { notes.document.layerEntries() }
    Surface(Modifier.width(340.dp).heightIn(max = 520.dp), shape = RoundedCornerShape(14.dp), tonalElevation = 3.dp, shadowElevation = 6.dp) {
        Column(Modifier.padding(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Grip(grip, "Move the layers window")
                Text("Layers", Modifier.weight(1f), fontWeight = FontWeight.SemiBold)
                IconButton(onClick = notes::toggleLayers) { AppGlyph(AppIcon.CLOSE, description = "Close layers") }
            }
            if (entries.isEmpty()) Text("This page has no pictures, text boxes or other objects yet.",
                Modifier.padding(8.dp), style = MaterialTheme.typography.bodySmall)
            else Text("Top of the list is in front. Handwriting stays where it is.", Modifier.padding(horizontal = 8.dp),
                style = MaterialTheme.typography.bodySmall)
            LazyColumn(Modifier.fillMaxWidth()) {
                items(entries, key = { it.index }) { entry ->
                    val selected = entry.index in notes.selection
                    val first = entry == entries.first(); val last = entry == entries.last()
                    Row(Modifier.fillMaxWidth().padding(vertical = 2.dp).clip(RoundedCornerShape(8.dp))
                        .background(if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface)
                        .clickable { notes.selectLayer(entry.index) }.padding(start = 8.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        AppGlyph(entry.icon)
                        Text(entry.label, Modifier.weight(1f).padding(horizontal = 8.dp), maxLines = 1, overflow = TextOverflow.Ellipsis,
                            style = MaterialTheme.typography.bodyMedium)
                        val canMove = !entry.locked && !notes.operationBusy
                        IconButton(onClick = { notes.moveLayer(entry.index, up = true) }, enabled = canMove && !first, modifier = Modifier.size(36.dp)) {
                            Text("▲", color = if (canMove && !first) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.outline)
                        }
                        IconButton(onClick = { notes.moveLayer(entry.index, up = false) }, enabled = canMove && !last, modifier = Modifier.size(36.dp)) {
                            Text("▼", color = if (canMove && !last) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.outline)
                        }
                        var more by remember { mutableStateOf(false) }
                        Box {
                            IconButton(onClick = { more = true }, modifier = Modifier.size(36.dp)) { AppGlyph(AppIcon.MORE, description = "More for ${entry.label}") }
                            DropdownMenu(more, { more = false }) {
                                DropdownMenuItem(leadingIcon = { AppGlyph(AppIcon.FRONT) }, text = { Text("Bring to front") }, enabled = canMove && !first,
                                    onClick = { more = false; notes.layerToEnd(entry.index, front = true) })
                                DropdownMenuItem(leadingIcon = { AppGlyph(AppIcon.BACK_LAYER) }, text = { Text("Send to back") }, enabled = canMove && !last,
                                    onClick = { more = false; notes.layerToEnd(entry.index, front = false) })
                                DropdownMenuItem(leadingIcon = { AppGlyph(if (entry.locked) AppIcon.UNLOCK else AppIcon.LOCK) },
                                    text = { Text(if (entry.locked) "Unlock" else "Lock") }, enabled = !notes.operationBusy,
                                    onClick = { more = false; notes.lockLayer(entry.index) })
                            }
                        }
                    }
                }
            }
        }
    }
}
