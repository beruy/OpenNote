package com.opennote.app

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

/**
 * Review the filename, then either create a new notebook in a chosen folder or insert into any
 * live notebook (listed under its folder), before decoding pages.
 */
@Composable
fun DocumentImportDestination(name: String, kind: ExternalContentKind, library: NotebookLibrary,
    initialDestination: String?, onDismiss: () -> Unit, enabled: Boolean = true, initialFolder: String = "",
    onImport: (destination: String?, folder: String) -> Unit) {
    var destination by remember { mutableStateOf(initialDestination) }
    val folders = library.folderTree()
    var folder by remember { mutableStateOf(initialFolder.takeIf { id -> folders.any { it.id == id } }.orEmpty()) }
    var choosing by remember { mutableStateOf(false) }
    val books = library.books.filterNot(library::isNotebookTrashed)
    val selected = books.firstOrNull { it.id == destination }
    val supported = kind in setOf(ExternalContentKind.PDF, ExternalContentKind.OFFICE)
    fun place(id: String) = if (id.isEmpty()) "Home" else library.folderPath(id)
    AlertDialog(onDismissRequest = onDismiss, title = { Text("Import to OpenNote") }, text = {
        Column(Modifier.heightIn(max = 520.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Surface(color = MaterialTheme.colorScheme.secondaryContainer, shape = MaterialTheme.shapes.medium) {
                Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                    AppGlyph(AppIcon.IMPORT); Spacer(Modifier.width(12.dp)); Text(name, Modifier.weight(1f))
                }
            }
            Text(if (kind == ExternalContentKind.OFFICE)
                "Import text, slide text and spreadsheet cell values as editable pages. Images, charts, formulas without saved results and complex layouts may differ. For original layout, export as PDF first."
                else if (kind == ExternalContentKind.PDF) "Choose a destination, then select the PDF pages to import. Large documents use adaptive image quality to fit available memory."
                else "Checking file type. Supported: PDF, DOCX, XLSX, PPTX, ODT, ODS and ODP.",
                style = MaterialTheme.typography.bodySmall)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(destination == null && !choosing, { destination = null; choosing = false }, label = { Text("New note") })
                FilterChip(destination != null || choosing, { choosing = !choosing }, label = { Text("Add to a notebook") }, enabled = books.isNotEmpty())
            }
            if (destination == null && !choosing) {
                // A new notebook goes into the folder chosen here (the open folder by default).
                Text("Folder", style = MaterialTheme.typography.labelLarge)
                FolderChoice("Home", 0, folder.isEmpty()) { folder = "" }
                folders.forEach { info ->
                    FolderChoice(folderLabel(info.name), library.folderAncestors(info.id).size - 1, folder == info.id) { folder = info.id }
                }
            }
            selected?.takeIf { !choosing }?.let { Text("${place(it.folder)} / ${it.name} · after page ${it.notebook.current + 1}") }
            if (choosing) {
                // Notebooks grouped under their folders, Home first.
                val groups = books.groupBy { book -> book.folder.takeIf { id -> folders.any { it.id == id } }.orEmpty() }
                (listOf("") + folders.map { it.id }).forEach { id ->
                    val inFolder = groups[id].orEmpty()
                    if (inFolder.isEmpty()) return@forEach
                    Text(place(id), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                    inFolder.forEach { book ->
                        TextButton(onClick = { destination = book.id; choosing = false }, modifier = Modifier.fillMaxWidth()) {
                            Text(book.name, Modifier.weight(1f).padding(start = 12.dp))
                            if (book.id == destination) AppGlyph(AppIcon.CHECK)
                        }
                    }
                }
            }
        }
    }, confirmButton = { TextButton(enabled = enabled && supported && !choosing && (destination == null || selected != null), onClick = { onImport(destination, folder) }) {
        Text(if (destination == null) "Create in ${place(folder)}" else "Import here")
    } }, dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } })
}

@Composable
private fun FolderChoice(label: String, depth: Int, selected: Boolean, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(start = (depth.coerceIn(0, 6) * 16).dp), verticalAlignment = Alignment.CenterVertically) {
        RadioButton(selected, onClick)
        TextButton(onClick, Modifier.weight(1f)) { Text(label, Modifier.fillMaxWidth()) }
    }
}
