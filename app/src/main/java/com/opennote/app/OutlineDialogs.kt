package com.opennote.app

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp

@Composable
fun PageHeadingEditor(initial: PageHeading?,onDismiss: () -> Unit,onApply: (PageHeading?) -> Unit) {
    var title by rememberSaveable { mutableStateOf(initial?.title.orEmpty()) }
    var level by rememberSaveable { mutableIntStateOf(initial?.level ?: 0) }
    AlertDialog(onDismissRequest = onDismiss,title = { Text("Page heading") },text = {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            OutlinedTextField(title,{ title = it.filterNot(Char::isISOControl).take(120) },singleLine = true,
                label = { Text("Heading title") },modifier = Modifier.fillMaxWidth())
            Text("Outline level",style = MaterialTheme.typography.labelLarge)
            Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf("Chapter","Section","Subsection","Level 4","Level 5","Level 6").forEachIndexed { index,label ->
                    FilterChip(level == index,{ level = index },label = { Text(label) }, leadingIcon = { AppGlyph(AppIcon.OUTLINE, Modifier.size(18.dp)) })
                }
            }
            Text("The heading stays with this page when pages are reordered.",style = MaterialTheme.typography.bodySmall)
            if (initial != null) TextButton(onClick = { onApply(null) }) { Text("Remove heading") }
        }
    },confirmButton = { TextButton(enabled = title.isNotBlank(),onClick = { onApply(PageHeading(title.trim(),level)) }) { Text("Save") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } })
}

@Composable
fun OutlineDialog(notes: NoteViewModel,onDismiss: () -> Unit) {
    var query by rememberSaveable { mutableStateOf("") }
    var editing by rememberSaveable { mutableStateOf<Int?>(null) }
    val notebook = notes.notebook
    val outline = remember(notebook.pages, decodedImageVersion.intValue) { notebook.outline() }
    // Page-index keys must never transfer a collapsed state to another heading after reordering.
    var collapsed by rememberSaveable(outline) { mutableStateOf(emptyList<String>()) }
    // Only the headings added in OpenNote; the bookmarks inside imported PDFs are left out.
    val entries = OutlineFilter.CUSTOM.apply(outline)
    val expandable = remember(entries) { entries.expandableKeys() }
    val visible = visibleOutline(entries,collapsed.toSet(),query)
    AlertDialog(onDismissRequest = onDismiss,title = { Text("Outline") },text = {
        Column(Modifier.fillMaxWidth()) {
            OutlinedTextField(query,{ query = it.take(120) },singleLine = true,label = { Text("Find in outline") },modifier = Modifier.fillMaxWidth())
            TextButton(onClick = { editing = notes.notebook.current }) { Text("Add current page") }
            if (visible.isEmpty()) Text(if (entries.isEmpty()) "The outline is empty. Use \"Add current page\" to add entries." else "No matching entries",
                style = MaterialTheme.typography.bodyMedium)
            LazyColumn(Modifier.heightIn(max = 380.dp),verticalArrangement = Arrangement.spacedBy(6.dp)) {
                items(visible,key = { it.key }) { entry ->
                    OutlinedCard(onClick = { notes.openPage(entry.pageIndex);onDismiss() },modifier = Modifier.fillMaxWidth()) {
                        Row(Modifier.padding(start = (8+entry.heading.level*12).dp,end = 6.dp,top = 6.dp,bottom = 6.dp),
                            verticalAlignment = Alignment.CenterVertically) {
                            if (entry.key in expandable && query.isBlank()) IconButton(onClick = {
                                collapsed = if (entry.key in collapsed) collapsed-entry.key else collapsed+entry.key
                            },modifier = Modifier.semantics {
                                contentDescription = (if (entry.key in collapsed) "Expand " else "Collapse ")+entry.heading.title
                            }) { Text(if (entry.key in collapsed) "+" else "−") }
                            Column(Modifier.weight(1f)) {
                                Text(entry.heading.title,style = MaterialTheme.typography.titleSmall,maxLines = 2)
                                Text("Page ${entry.pageIndex+1}",style = MaterialTheme.typography.bodySmall)
                            }
                            if (entry.pdfSource == null) TextButton(onClick = { editing = entry.pageIndex }) { Text("Edit") }
                        }
                    }
                }
            }
        }
    },confirmButton = { TextButton(onClick = onDismiss) { Text("Close") } })
    editing?.takeIf { it in notes.notebook.pages.indices }?.let { index ->
        key(index) { PageHeadingEditor(notes.notebook.pages[index].heading,{ editing = null }) { heading ->
            notes.setPageHeading(index,heading);editing = null
        } }
    }
}

@Composable
internal fun OutlineFilterPicker(selected: OutlineFilter, onSelect: (OutlineFilter) -> Unit) {
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        OutlineFilter.entries.forEach { filter ->
            FilterChip(selected = selected == filter, onClick = { onSelect(filter) },
                label = { Text(filter.label) })
        }
    }
}
