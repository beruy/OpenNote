package com.opennote.app

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import java.util.UUID

@Composable
internal fun PageMoveDialog(notes: NoteViewModel, indices: List<Int>, onDismiss: () -> Unit, onMoved: () -> Unit) {
    val source = notes.library.selected ?: return
    val chosen = indices.filter { it in source.notebook.pages.indices }.toSet()
    if (chosen.isEmpty()) return
    val books = notes.library.books.filterNot(notes.library::isNotebookTrashed)
    val newId = rememberSaveable(source.id, indices) { UUID.randomUUID().toString() }
    var targetId by rememberSaveable(source.id, indices) { mutableStateOf(
        if (chosen.size == source.notebook.pages.size) books.firstOrNull { it.id != source.id }?.id ?: newId else source.id) }
    var position by rememberSaveable(source.id, indices) { mutableStateOf(
        if (targetId == source.id) (chosen.min().coerceAtMost(source.notebook.pages.size - chosen.size) + 1).toString()
        else ((books.firstOrNull { it.id == targetId }?.notebook?.pages?.size ?: -1) + 1).toString()) }
    var name by rememberSaveable(source.id, indices) { mutableStateOf(source.name.take(60) + " pages") }
    var menu by remember { mutableStateOf(false) }
    val creating = targetId == newId
    val target = books.firstOrNull { it.id == targetId }
    val same = targetId == source.id
    val maximum = if (same) source.notebook.pages.size - chosen.size + 1 else (target?.notebook?.pages?.size ?: 0) + 1
    val at = if (creating) 0 else position.toIntOrNull()?.minus(1)
    val capacity = if (creating) notes.library.books.size < NotebookLibrary.MAX_BOOKS
        else same || target != null && target.notebook.pages.size + chosen.size <= NotebookCodec.MAX_PAGES
    val valid = notes.ready && !notes.operationBusy && capacity &&
        (if (creating) NotebookLibrary.validName(name.trim()) else target != null && at != null && at in 0 until maximum) &&
        (!same || at != null && source.notebook.movePages(chosen, at) !== source.notebook)
    AlertDialog(onDismissRequest = onDismiss, title = { Text("Move ${chosen.size} pages") }, text = {
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("Destination notebook", style = MaterialTheme.typography.labelMedium)
            Box {
                OutlinedButton(onClick = { menu = true }, modifier = Modifier.fillMaxWidth()) {
                    Text(if (creating) "New notebook…" else target?.let { if (same) "This notebook · ${it.name}" else it.name } ?: "Choose notebook")
                }
                DropdownMenu(menu, { menu = false }) {
                    books.forEach { book -> DropdownMenuItem(text = { Text(if (book.id == source.id) "This notebook · ${book.name}" else book.name) },
                        onClick = {
                            targetId = book.id; menu = false
                            position = if (book.id == source.id) "1" else (book.notebook.pages.size + 1).toString()
                        }) }
                    DropdownMenuItem(text = { Text("New notebook…") }, enabled = notes.library.books.size < NotebookLibrary.MAX_BOOKS,
                        onClick = { targetId = newId;menu = false;position = "1" })
                }
            }
            if (creating) OutlinedTextField(name, { name = it.take(80) }, label = { Text("Notebook name") }, singleLine = true)
            else OutlinedTextField(position, { if (it.length <= 4 && it.all(Char::isDigit)) position = it },
                label = { Text("New position") }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                supportingText = { Text("Enter the first position for the selected pages, from 1 to $maximum.") })
            if (!capacity) Text("The destination has reached its notebook or page limit.")
            Text("Pages keep their order. Moving every page leaves one blank page in the source notebook. Undo here restores the move.",
                style = MaterialTheme.typography.bodySmall)
        }
    }, confirmButton = { TextButton(enabled = valid, onClick = {
        if (at != null && notes.moveSelectedPages(chosen, targetId, at, if (creating) name.trim() else null)) onMoved()
    }) { Text("Move") } }, dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } })
}
