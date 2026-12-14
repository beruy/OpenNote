package com.opennote.app

import java.net.URI
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

internal fun validPageAnchor(id: String): Boolean = runCatching { java.util.UUID.fromString(id).toString() == id }.getOrDefault(false)

internal fun notebookLinkAnchor(value: String): String? = value.substringAfter('#', "").takeIf(::validPageAnchor)

internal fun notebookLinkId(value: String): String? {
    val prefix = "opennote://notebook/"
    if (!value.startsWith(prefix)) return null
    val parts = value.removePrefix(prefix).split('#')
    if (parts.size > 2 || parts.size == 2 && !validPageAnchor(parts[1])) return null
    return parts[0].takeIf(::validPageAnchor)
}

internal val Ink.canCarryCanvasLink: Boolean
    get() = !isBackground && (tool == InkTool.IMAGE || tool == InkTool.TEXT || tool.isShape)

internal fun canvasLinkAddress(value: String): String? {
    val trimmed = value.trim()
    if (trimmed.length !in 1..2000 || trimmed.any(Char::isISOControl)) return null
    if (notebookLinkId(trimmed) != null) return trimmed
    val uri = runCatching { URI(trimmed) }.getOrNull() ?: return null
    val scheme = uri.scheme?.lowercase(java.util.Locale.ROOT)
    if ((scheme != "https" && scheme != "http") || uri.host == null || uri.userInfo != null || uri.port !in -1..65535) return null
    return "$scheme:${trimmed.substringAfter(':')}"
}

/** In reading mode, the uppermost object at the tap has priority over a PDF link underneath. */
internal fun NoteDocument.readingLinkAt(point: InkPoint): String? {
    val p = InkPoint(point.x * pageSize.width, point.y * pageSize.height)
    val hit = shownStrokes().lastOrNull { ink -> ink.canCarryCanvasLink &&
        ink.copy(locked = false).hitByEraser(p, p, pageSize.width, pageSize.height, 0f) }
    return if (hit != null) hit.linkUrl?.let(::canvasLinkAddress) else linkAt(point)
}

@Composable
internal fun CanvasLinkActions(notes: NoteViewModel, index: Int, close: () -> Unit, onOpenLink: (String) -> Unit) {
    val ink = notes.document.strokes.getOrNull(index)?.takeIf { it.canCarryCanvasLink } ?: return
    ink.linkUrl?.let { url ->
        DropdownMenuItem(text = { Text("Open link") }, leadingIcon = { AppGlyph(AppIcon.LINK) },
            onClick = { close(); onOpenLink(url) })
    }
    if (!ink.locked) DropdownMenuItem(text = { Text(if (ink.linkUrl == null) "Create a link…" else "Edit link…") },
        leadingIcon = { AppGlyph(AppIcon.LINK) }, enabled = !notes.operationBusy,
        onClick = { close(); notes.editCanvasLink(index) })
}

@Composable
internal fun CanvasLinkEditor(notes: NoteViewModel, edit: NoteViewModel.CanvasLinkEdit) {
    var address by remember(edit) { mutableStateOf(edit.ink.linkUrl.orEmpty()) }
    var notebookMode by remember(edit) { mutableStateOf(notebookLinkId(address) != null) }
    var selectedPage by remember(edit) { mutableStateOf<NoteDocument?>(null) }
    val target = notebookLinkId(address)
    LaunchedEffect(notebookMode, target) {
        if (notebookMode && target != null) notes.withLoadedBook(target) {}
    }
    val valid = canvasLinkAddress(address)
    AlertDialog(onDismissRequest = notes::dismissCanvasLinkEditor,
        title = { Text(if (edit.ink.linkUrl == null) "Create a link" else "Edit link") },
        text = {
            Column {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(!notebookMode, { notebookMode = false; address = ""; selectedPage = null }, label = { Text("Web") })
                    FilterChip(notebookMode, { notebookMode = true; address = ""; selectedPage = null }, label = { Text("Notebook") })
                }
                if (notebookMode) Column(Modifier.heightIn(max = 240.dp).verticalScroll(rememberScrollState())) {
                    notes.library.books.filterNot { notes.library.isNotebookTrashed(it) }.forEach { book ->
                        TextButton(onClick = { address = "opennote://notebook/${book.id}"; selectedPage = null }) {
                            if (notebookLinkId(address) == book.id) AppGlyph(AppIcon.CHECK)
                            Text(book.name)
                        }
                        if (notebookLinkId(address) == book.id && book.loaded) {
                            book.notebook.pages.forEachIndexed { index, page ->
                                TextButton(onClick = { selectedPage = page }) {
                                    if (selectedPage === page || selectedPage == null && page.linkAnchor != null && notebookLinkAnchor(address) == page.linkAnchor)
                                        AppGlyph(AppIcon.CHECK)
                                    Text("${index + 1}" + (page.heading?.title?.let { " · $it" } ?: ""))
                                }
                            }
                        }
                    }
                } else
            OutlinedTextField(address, { address = it.take(2001) }, label = { Text("Web address") },
                singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                isError = address.isNotBlank() && valid == null)
            }
        },
        confirmButton = { TextButton(enabled = valid != null, onClick = {
            val page = selectedPage
            if (page != null) notebookLinkId(address)?.let { notes.savePageLink(it, page) }
            else valid?.let(notes::saveCanvasLink)
        }) { Text("Save link") } },
        dismissButton = {
            if (edit.ink.linkUrl != null) TextButton(onClick = { notes.saveCanvasLink(null) }) { Text("Remove link") }
            TextButton(onClick = notes::dismissCanvasLinkEditor) { Text("Cancel") }
        })
}
