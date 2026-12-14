package com.opennote.app

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.unit.dp

/** Preferences use names, so new tools are appended without changing saved meanings. */
enum class ToolboxItem(val label: String) {
    PEN("Pen"), HIGHLIGHTER("Highlighter"), ERASER("Eraser"), LASSO("Lasso"), SHAPES("Shapes"),
    TEXT("Text"), IMAGE("Image"), TABLE("Table"), STICKY("Sticky note"), LIBRARY("Library"),
    RULER("Ruler and protractor"), SPLIT("Split screen"), LASER("Laser pointer"), HAND("Read only"), AUDIO("Audio"), TAPE("Study tape"), BRUSH("Brush"),
    READ_ALOUD("Read aloud (reader voices)")
}

enum class ToolbarPosition(val label: String) { TOP("Top"), BOTTOM("Bottom"), LEFT("Left"), RIGHT("Right") }
fun decodeToolbarPosition(value: String?): ToolbarPosition = ToolbarPosition.entries.firstOrNull { it.name == value } ?: ToolbarPosition.TOP

private val defaultToolboxOrder = listOf(ToolboxItem.LASSO, ToolboxItem.PEN, ToolboxItem.BRUSH,
    ToolboxItem.HIGHLIGHTER, ToolboxItem.ERASER, ToolboxItem.TAPE, ToolboxItem.SHAPES, ToolboxItem.IMAGE, ToolboxItem.TEXT)
    .let { first -> first + ToolboxItem.entries.filterNot { it in first } }

fun decodeToolboxOrder(encoded: String): List<ToolboxItem> {
    val known = ToolboxItem.entries.associateBy { it.name }
    val saved = encoded.split(',').mapNotNull { known[it] }.distinct()
    // Orders saved before a tool existed are compared without it.
    val beforeReadAloud = ToolboxItem.entries.filterNot { it == ToolboxItem.READ_ALOUD }
    val legacyDefault = beforeReadAloud.filterNot { it == ToolboxItem.TAPE || it == ToolboxItem.BRUSH }
    if (saved == legacyDefault || saved == beforeReadAloud || saved == ToolboxItem.entries.toList()) return defaultToolboxOrder
    return saved + defaultToolboxOrder.filter { it !in saved }
}

fun decodeHiddenTools(encoded: String): Set<ToolboxItem> = encoded.split(',')
    .mapNotNull { name -> ToolboxItem.entries.firstOrNull { it.name == name } }.filterNot { it == ToolboxItem.HAND }.toSet()

/** The hand tool is always in the pinned group, independent of saved order and visibility. */
fun scrollingToolboxItems(order: List<ToolboxItem>, hidden: Set<ToolboxItem>): List<ToolboxItem> =
    order.filter { it != ToolboxItem.HAND && it !in hidden }

fun movedToolboxItem(order: List<ToolboxItem>, item: ToolboxItem, delta: Int): List<ToolboxItem> {
    val index = order.indexOf(item)
    if (item == ToolboxItem.HAND || index < 0 || index + delta !in order.indices) return order
    return order.toMutableList().apply { removeAt(index); add(index + delta, item) }
}

@Composable
fun ToolboxSettingsDialog(notes: NoteViewModel, onDismiss: () -> Unit) {
    AlertDialog(onDismissRequest = onDismiss, title = { Text("Customize toolbar") }, text = {
        Column(Modifier.heightIn(max = 560.dp).verticalScroll(rememberScrollState())) {
            Text("Choose which tools appear and change their order.", style = MaterialTheme.typography.bodySmall)
            Text("Position", style = MaterialTheme.typography.titleSmall)
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                ToolbarPosition.entries.forEach { position ->
                    FilterChip(notes.toolbarPosition == position, { notes.selectToolbarPosition(position) }, label = { Text(position.label) })
                }
            }
            notes.toolboxOrder.forEachIndexed { index, item ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(item == ToolboxItem.HAND || item !in notes.hiddenTools, { visible -> notes.setToolVisible(item, visible) }, enabled = item != ToolboxItem.HAND)
                    Text(if (item == ToolboxItem.HAND) "${item.label} (fixed)" else item.label, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                    IconButton(enabled = item != ToolboxItem.HAND && index > 0, onClick = { notes.moveTool(item, -1) }) {
                        AppGlyph(AppIcon.CHEVRON_DOWN, Modifier.size(18.dp).rotate(180f), description = "Move ${item.label} up")
                    }
                    IconButton(enabled = item != ToolboxItem.HAND && index < notes.toolboxOrder.lastIndex, onClick = { notes.moveTool(item, 1) }) {
                        AppGlyph(AppIcon.CHEVRON_DOWN, Modifier.size(18.dp), description = "Move ${item.label} down")
                    }
                }
            }
        }
    }, confirmButton = { TextButton(onClick = onDismiss) { Text("Done") } },
        dismissButton = { TextButton(onClick = notes::resetToolbox) { Text("Reset") } })
}
