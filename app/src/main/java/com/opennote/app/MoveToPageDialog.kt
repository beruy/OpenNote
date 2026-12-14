package com.opennote.app

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

/** "Move to page…" for the current selection: a page number, or a new page after this one. */
@Composable
internal fun MoveToPageDialog(notes: NoteViewModel, onDismiss: () -> Unit) {
    val count = notes.notebook.pages.size
    val current = notes.notebook.current
    // Pages are shown 1-based; start on the next page (or the previous one on the last page).
    var page by remember { mutableIntStateOf(if (current + 1 < count) current + 2 else maxOf(1, current)) }
    AlertDialog(onDismissRequest = onDismiss, title = { Text("Move to page") }, text = {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("The selection is on page ${current + 1} of $count. It keeps its place on the page.",
                style = MaterialTheme.typography.bodySmall)
            if (count > 1) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = { page = (page - 1).coerceAtLeast(1) }, enabled = page > 1) {
                        AppGlyph(AppIcon.MINUS, description = "Previous page")
                    }
                    Text("Page $page", Modifier.weight(1f), textAlign = TextAlign.Center, style = MaterialTheme.typography.titleMedium)
                    IconButton(onClick = { page = (page + 1).coerceAtMost(count) }, enabled = page < count) {
                        AppGlyph(AppIcon.PLUS, description = "Next page")
                    }
                }
                StandardSlider(page.toFloat(), { page = it.roundToInt().coerceIn(1, count) },
                    Modifier.fillMaxWidth().semantics { contentDescription = "Target page" },
                    valueRange = 1f..count.toFloat(), steps = (count - 2).coerceAtLeast(0))
            }
            TextButton(onClick = { notes.moveSelectionToPageNumber(null); onDismiss() }) { Text("Move to a new page after this one") }
        }
    }, confirmButton = {
        TextButton(enabled = count > 1 && page - 1 != current, onClick = { notes.moveSelectionToPageNumber(page - 1); onDismiss() }) { Text("Move") }
    }, dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } })
}
