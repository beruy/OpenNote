package com.opennote.app

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.flow.distinctUntilChanged

/**
 * The second pane of split screen: another notebook (or another part of this one) to read, scroll
 * and zoom while writing. Double-tap a page, or tap "Write here", to edit it; the notebook you were
 * writing in moves to this pane.
 */
@Composable
fun SplitPane(notes: NoteViewModel, modifier: Modifier) {
    val book = notes.splitBook ?: run { LaunchedEffect(Unit) { notes.closeSplit() }; return }
    val pages = book.notebook.pages
    val list = rememberLazyListState(initialFirstVisibleItemIndex = notes.splitPage.coerceIn(0, pages.lastIndex))
    var zoom by remember { mutableFloatStateOf(1f) }
    var choosing by remember { mutableStateOf(false) }
    LaunchedEffect(list, book.id) {
        snapshotFlow { list.firstVisibleItemIndex }.distinctUntilChanged().collect { notes.splitPage = it }
    }
    Column(modifier.background(MaterialTheme.colorScheme.surfaceContainerLow)) {
        Surface(color = MaterialTheme.colorScheme.surface) {
            Row(Modifier.fillMaxWidth().height(48.dp).padding(horizontal = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f)) {
                    TextButton(onClick = { choosing = true }) {
                        Text(book.name, maxLines = 1, overflow = TextOverflow.Ellipsis); AppGlyph(AppIcon.CHEVRON_DOWN, Modifier.size(16.dp))
                    }
                    DropdownMenu(expanded = choosing, onDismissRequest = { choosing = false }) {
                        notes.library.books.filter { !notes.library.isNotebookTrashed(it) }.forEach { other ->
                            DropdownMenuItem(leadingIcon = { AppGlyph(AppIcon.NOTES) }, text = { Text(other.name + if (other.id == notes.library.selectedId) " (this notebook)" else "") },
                                trailingIcon = { if (other.id == book.id) AppGlyph(AppIcon.CHECK) },
                                onClick = { choosing = false; notes.openSplit(other.id) })
                        }
                    }
                }
                Text("${(notes.splitPage + 1).coerceAtMost(pages.size)} / ${pages.size}", style = MaterialTheme.typography.labelMedium)
                QuickText("−", icon = AppIcon.MINUS, enabled = zoom > 1f) { zoom = (zoom - 0.5f).coerceAtLeast(1f) }
                QuickText("${(zoom * 100).toInt()}%") { zoom = 1f }
                QuickText("+", icon = AppIcon.PLUS, enabled = zoom < 3f) { zoom = (zoom + 0.5f).coerceAtMost(3f) }
                FilledTonalButton(onClick = { notes.swapSplit(notes.splitPage) }, contentPadding = PaddingValues(horizontal = 12.dp)) {
                    Text("Write here")
                }
                ToolbarButton(ToolbarIcon.SPLIT, "Close split screen", size = 40.dp, onClick = notes::closeSplit)
            }
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        BoxWithConstraints(Modifier.fillMaxWidth().weight(1f)) {
            val width = maxWidth * zoom
            Box(Modifier.fillMaxSize().horizontalScroll(rememberScrollState())) {
                LazyColumn(Modifier.width(width).fillMaxHeight(), state = list,
                    contentPadding = PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    itemsIndexed(pages) { index, page ->
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            PageThumbnail(page, Modifier.fillMaxWidth()
                                .aspectRatio(page.pageSize.width / page.pageSize.height)
                                .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(4.dp))
                                .pointerInput(book.id, index) { detectTapGestures(onDoubleTap = { notes.swapSplit(index) }) })
                            Text("${index + 1}", style = MaterialTheme.typography.labelSmall)
                        }
                    }
                }
            }
        }
    }
}

/** Picks the notebook for the second pane. */
@Composable
fun SplitChooserDialog(notes: NoteViewModel, onDismiss: () -> Unit) {
    AlertDialog(onDismissRequest = onDismiss, title = { Text("Split screen") }, text = {
        Column(Modifier.heightIn(max = 460.dp)) {
            Text("Choose what to show beside this note. Double-tap a page there to write in it.",
                style = MaterialTheme.typography.bodySmall)
            LazyColumn {
                itemsIndexed(notes.library.books.filter { !notes.library.isNotebookTrashed(it) }) { _, book ->
                    ListItem(headlineContent = { Text(book.name) },
                        supportingContent = { Text(if (book.id == notes.library.selectedId) "This notebook, another page" else "${book.notebook.pages.size} pages") },
                        modifier = Modifier.pointerInput(book.id) { detectTapGestures { notes.openSplit(book.id); onDismiss() } })
                }
            }
        }
    }, confirmButton = { TextButton(onClick = onDismiss) { Text("Cancel") } })
}
