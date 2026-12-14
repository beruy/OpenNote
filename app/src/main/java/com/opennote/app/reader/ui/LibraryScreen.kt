@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)

package com.opennote.app.reader.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.opennote.app.reader.core.BookEntry
import com.opennote.app.reader.core.BookFormat
import com.opennote.app.reader.core.Strings
import java.text.DateFormat
import java.util.Date

@Composable
fun LibraryScreen(state: AppState, onPickLocal: () -> Unit) {
    var toRemove by remember { mutableStateOf<BookEntry?>(null) }
    Scaffold(
        topBar = {
            TopAppBar(
                navigationIcon = { IconButton(onClick = { state.visible = false }) { Icon(AppIcons.Back, Strings.backToNotes) } },
                title = { Text(Strings.appName, fontWeight = FontWeight.SemiBold) },
                actions = { IconButton(onClick = { state.screen = Screen.Settings }) { Icon(AppIcons.Settings, Strings.settings) } },
            )
        },
    ) { padding ->
        LazyVerticalGrid(
            columns = GridCells.Adaptive(340.dp),
            modifier = Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(16.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item(span = { GridItemSpan(maxLineSpan) }) {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Button(onClick = onPickLocal, modifier = Modifier.height(52.dp)) {
                        Icon(AppIcons.Folder, null, Modifier.size(20.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(Strings.openLocal)
                    }
                    FilledTonalButton(onClick = { state.screen = Screen.Drive }, modifier = Modifier.height(52.dp)) {
                        Icon(AppIcons.Cloud, null, Modifier.size(20.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(Strings.openDrive)
                    }
                }
            }
            item(span = { GridItemSpan(maxLineSpan) }) {
                Text(Strings.recent, style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 12.dp))
            }
            if (state.books.isEmpty()) {
                item(span = { GridItemSpan(maxLineSpan) }) {
                    Text(Strings.emptyLibrary, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            items(state.books, key = { it.id }) { book ->
                BookCard(book, onOpen = { state.open(book) }, onRemove = { toRemove = book })
            }
        }
    }
    toRemove?.let { book ->
        AlertDialog(
            onDismissRequest = { toRemove = null },
            title = { Text(Strings.remove) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("“${book.title}” ${Strings.removeQuestion}")
                    if (book.ownCopy) Text(Strings.removeCopyNote, style = MaterialTheme.typography.bodySmall)
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    state.remove(book)
                    toRemove = null
                }) { Text(Strings.remove) }
            },
            dismissButton = { TextButton(onClick = { toRemove = null }) { Text(Strings.cancel) } },
        )
    }
}

@Composable
private fun BookCard(book: BookEntry, onOpen: () -> Unit, onRemove: () -> Unit) {
    Card(
        modifier = Modifier.fillMaxWidth().combinedClickable(onClick = onOpen, onLongClick = onRemove),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
    ) {
        Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
            FormatBadge(book.format)
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(book.title, style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                if (book.author.isNotBlank()) {
                    Text(book.author, style = MaterialTheme.typography.bodySmall, maxLines = 1,
                        overflow = TextOverflow.Ellipsis, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    LinearProgressIndicator(progress = { book.progress }, modifier = Modifier.weight(1f))
                    Spacer(Modifier.width(8.dp))
                    Text(Strings.percent((book.progress * 100).toInt()), style = MaterialTheme.typography.labelSmall)
                }
                Text(
                    DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date(book.lastOpened)) +
                        if (book.driveId != null) " · Google Drive" else "",
                    style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            IconButton(onClick = onRemove) { Icon(AppIcons.Delete, Strings.remove) }
        }
    }
}

@Composable
fun FormatBadge(format: BookFormat) {
    val color = if (format == BookFormat.PDF) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.tertiaryContainer
    Surface(color = color, shape = RoundedCornerShape(8.dp)) {
        Box(Modifier.size(width = 52.dp, height = 64.dp), contentAlignment = Alignment.Center) {
            Text(format.name, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
        }
    }
}
