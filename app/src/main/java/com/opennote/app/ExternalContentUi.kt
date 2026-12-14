package com.opennote.app

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

/** Android Open with / Share and the file picker use the same destination choices for documents. */
@Composable
fun IncomingImportHost(notes: NoteViewModel, incoming: IncomingExternalContent) {
    val context = androidx.compose.ui.platform.LocalContext.current
    var fileName by remember(incoming) { mutableStateOf("Shared document") }
    var kind by remember(incoming) { mutableStateOf(externalContentKind(incoming.mime)) }
    LaunchedEffect(incoming) {
        if (incoming.uris.size == 1) kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            val uri = incoming.uris.single()
            val name = runCatching { context.contentResolver.query(uri,
                arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
                if (it.moveToFirst()) it.getString(0) else null
            } }.getOrNull() ?: "Shared document"
            name to externalContentKind(runCatching { context.contentResolver.getType(uri) }.getOrNull() ?: incoming.mime, name)
        }.let { fileName = it.first; kind = it.second }
    }
    if (incoming.uris.size == 1 && kind in setOf(ExternalContentKind.PDF, ExternalContentKind.OFFICE)) {
        DocumentImportDestination(fileName, kind, notes.library, null, notes::dismissSharedImport,
            enabled = notes.ready && !notes.operationBusy) { destination, folder ->
            notes.dismissSharedImport()
            val uri = incoming.uris.single()
            if (kind == ExternalContentKind.PDF) {
                val position = notes.library.books.firstOrNull { it.id == destination }?.notebook?.current?.plus(1)
                notes.inspectPdf(uri, destination, position, folder)
            } else notes.importOffice(uri, destination, folder)
        }
    } else IncomingContentDialog(incoming, notes.ready && !notes.operationBusy,
        notes.library.selected != null && !notes.showingLibrary, notes::confirmSharedImport, notes::dismissSharedImport)
}

@Composable
fun IncomingContentDialog(incoming: IncomingExternalContent, enabled: Boolean, hasCurrentNotebook: Boolean,
    onImport: (Boolean) -> Unit, onDismiss: () -> Unit) {
    var newNotebook by remember(incoming) { mutableStateOf(true) }
    val kind = if (incoming.uris.isEmpty()) ExternalContentKind.TEXT else externalContentKind(incoming.mime)
    AlertDialog(onDismissRequest = onDismiss, title = { Text("Import shared content") }, text = {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(if (incoming.uris.isEmpty()) "Shared text or link" else "${incoming.uris.size} shared file(s)")
            incoming.text?.let { Text(it.take(400), maxLines = 5) }
            Text(when (kind) {
                ExternalContentKind.TEXT -> "Text is added as an editable text box."
                ExternalContentKind.OFFICE -> "Office text and cell values become editable pages. Images, charts and complex formatting require importing a PDF export."
                ExternalContentKind.PDF -> if (newNotebook) "PDF pages form a new notebook and can be annotated." else "PDF pages are inserted after the current page."
                ExternalContentKind.IMAGE -> if (newNotebook) "Each image becomes a page you can write on." else "Images are added as movable objects on the current page."
                else -> "Supported files are PDFs, images and text. The file type will be checked before importing."
            }, style = MaterialTheme.typography.bodySmall)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(newNotebook, { newNotebook = true }, label = { Text("New notebook") }, enabled = enabled)
                FilterChip(!newNotebook, { newNotebook = false }, label = { Text("Current notebook") }, enabled = enabled && hasCurrentNotebook)
            }
            if (!enabled) Text("Waiting for OpenNote to be ready…")
        }
    }, confirmButton = { TextButton(enabled = enabled && (newNotebook || hasCurrentNotebook), onClick = { onImport(newNotebook) }) { Text("Import") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } })
}
