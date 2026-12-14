package com.opennote.app

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

/** Retain source indices while filtering, so insert/rename/delete target the displayed item. */
fun findCustomStickers(elements: List<LibraryElement>, query: String): List<IndexedValue<LibraryElement>> =
    elements.withIndex().filter { query.trim().isBlank() || it.value.name.contains(query.trim(), ignoreCase = true) }

@Composable
fun CustomStickerGallery(elements: List<LibraryElement>, query: String, modifier: Modifier = Modifier,
    onInsert: (Int) -> Unit, onRename: (Int, String) -> Unit, onDelete: (Int) -> Unit) {
    val matches = remember(elements, query) { findCustomStickers(elements, query) }
    var renaming by remember { mutableStateOf<IndexedValue<LibraryElement>?>(null) }
    var deleting by remember { mutableStateOf<IndexedValue<LibraryElement>?>(null) }
    var name by remember { mutableStateOf("") }
    if (matches.isEmpty()) Text(if (elements.isEmpty()) "No custom stickers yet. Save a Lasso selection to start." else "No matching stickers")
    LazyVerticalGrid(GridCells.Fixed(2), modifier, horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        items(matches, key = { it.index }) { item ->
            val element = item.value
            OutlinedCard(onClick = { onInsert(item.index) }, modifier = Modifier.semantics { contentDescription = "Insert sticker ${element.name}" }) {
                Column(Modifier.padding(8.dp)) {
                    PageThumbnail(element.content, Modifier.fillMaxWidth().height(100.dp))
                    Text(element.name, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelMedium)
                    Row {
                        TextButton(onClick = { name = element.name; renaming = item }, modifier = Modifier.weight(1f)) { Text("Rename") }
                        TextButton(onClick = { deleting = item }, modifier = Modifier.weight(1f)) { Text("Delete") }
                    }
                }
            }
        }
    }
    renaming?.let { item ->
        AlertDialog(onDismissRequest = { renaming = null }, title = { Text("Rename sticker") }, text = {
            OutlinedTextField(name, { name = it.take(60) }, label = { Text("Sticker name") }, singleLine = true)
        }, confirmButton = { TextButton(onClick = { onRename(item.index, name); renaming = null }, enabled = name.isNotBlank()) { Text("Save") } },
            dismissButton = { TextButton(onClick = { renaming = null }) { Text("Cancel") } })
    }
    deleting?.let { item ->
        AlertDialog(onDismissRequest = { deleting = null }, title = { Text("Delete ${item.value.name}?") },
            text = { Text("Copies already placed in your notes are kept.") },
            confirmButton = { TextButton(onClick = { onDelete(item.index); deleting = null }) { Text("Delete") } },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text("Cancel") } })
    }
}
