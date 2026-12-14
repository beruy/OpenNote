package com.opennote.app

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

@Composable
fun QuickSwitchButton(notes: NoteViewModel, size: Dp) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        ToolbarButton(ToolbarIcon.QUICK_SWITCH, "Quick switch", size = size,
            selected = expanded, enabled = notes.ready && !notes.operationBusy) { expanded = !expanded }
        if (expanded) QuickSwitchMenu(notes.library.quickSwitchNotes(notes.recentNotebookIds, notes.quickPinnedIds),
            notes.library.selectedId, !notes.operationBusy,
            onDismiss = { expanded = false },
            onOpen = { expanded = false; notes.openNotebook(it) },
            onPin = notes::toggleQuickPin,
            onSplit = { expanded = false; notes.openSplit(it) })
    }
}

@Composable
fun QuickSwitchMenu(notes: QuickSwitchNotes, currentId: String?, enabled: Boolean = true,
    onDismiss: () -> Unit, onOpen: (String) -> Unit, onPin: (String) -> Unit, onSplit: (String) -> Unit) {
    DropdownMenu(expanded = true, onDismissRequest = onDismiss, modifier = Modifier.width(340.dp).heightIn(max = 520.dp)) {
        Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Quick switch", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
            IconButton(onClick = onDismiss) { AppGlyph(AppIcon.CLOSE, Modifier.semantics { contentDescription = "Close quick switch" }) }
        }
        if (notes.pinned.isEmpty()) Text("Pin your notes for quick access", Modifier.padding(20.dp),
            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        else {
            Text("Pinned", Modifier.padding(horizontal = 20.dp, vertical = 8.dp), style = MaterialTheme.typography.labelLarge)
            notes.pinned.forEach { QuickSwitchRow(it, it.id == currentId, true, enabled, onOpen, onPin, onSplit) }
        }
        Text("Recents", Modifier.padding(horizontal = 20.dp, vertical = 8.dp), style = MaterialTheme.typography.labelLarge)
        if (notes.recent.isEmpty()) Text("No recent notes", Modifier.padding(20.dp), style = MaterialTheme.typography.bodyMedium)
        notes.recent.forEach { QuickSwitchRow(it, it.id == currentId, false, enabled, onOpen, onPin, onSplit) }
    }
}

@Composable
private fun QuickSwitchRow(book: NamedNotebook, current: Boolean, pinned: Boolean, enabled: Boolean,
    onOpen: (String) -> Unit, onPin: (String) -> Unit, onSplit: (String) -> Unit) {
    var options by remember(book.id) { mutableStateOf(false) }
    Row(Modifier.padding(horizontal = 12.dp, vertical = 4.dp).fillMaxWidth().clip(RoundedCornerShape(16.dp))
        .background(if (current) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceContainerLow)
        .clickable(enabled = enabled) { onOpen(book.id) }.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(42.dp, 54.dp).clip(RoundedCornerShape(4.dp))) {
            NotebookThumbnail(book, Modifier.fillMaxSize())
        }
        Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
            Text(book.name, maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyLarge)
            if (current) Text("Current note", style = MaterialTheme.typography.labelSmall)
        }
        Box {
            IconButton(onClick = { options = true }, enabled = enabled) {
                AppGlyph(AppIcon.MORE, Modifier.semantics { contentDescription = "Quick switch options for ${book.name}" })
            }
            DropdownMenu(options, onDismissRequest = { options = false }) {
                DropdownMenuItem(text = { Text(if (pinned) "Unpin note" else "Pin note") },
                    onClick = { options = false; onPin(book.id) })
                DropdownMenuItem(text = { Text("Open in split view") },
                    onClick = { options = false; onSplit(book.id) })
            }
        }
    }
}
