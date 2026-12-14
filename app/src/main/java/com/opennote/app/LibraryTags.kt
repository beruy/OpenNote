package com.opennote.app

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import java.util.Locale

fun notebookTagKey(tag: String): String = tag.trim().lowercase(Locale.ROOT)
fun notebookTags(value: String): List<String> = value.split(',').map(String::trim).filter(String::isNotEmpty)
    .distinctBy(::notebookTagKey)
fun NamedNotebook.hasTag(tag: String): Boolean = notebookTags(tags).any { notebookTagKey(it) == notebookTagKey(tag) }
data class LibraryTag(val name: String, val count: Int)
fun NotebookLibrary.tagCatalog(): List<LibraryTag> {
    val values = linkedMapOf<String, LibraryTag>()
    books.filterNot(::isNotebookTrashed).forEach { book -> notebookTags(book.tags).forEach { tag ->
        val key = notebookTagKey(tag)
        val previous = values[key]
        values[key] = LibraryTag(previous?.name ?: tag, (previous?.count ?: 0) + 1)
    } }
    return values.values.sortedBy { notebookTagKey(it.name) }
}
fun notebookTagColor(tag: String): Int = FOLDER_COLORS[Math.floorMod(notebookTagKey(tag).hashCode(), FOLDER_COLORS.size)]

@Composable
internal fun LibraryTagFilters(tags: List<LibraryTag>, selected: String?, onSelect: (String?) -> Unit) {
    if (tags.isEmpty()) return
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        FilterChip(selected == null, { onSelect(null) }, label = { Text("All tags") })
        tags.forEach { tag ->
            FilterChip(selected?.let(::notebookTagKey) == notebookTagKey(tag.name), { onSelect(tag.name) },
                modifier = Modifier.semantics { contentDescription = "Filter tag ${tag.name}" },
                label = { Text("${tag.name} (${tag.count})", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                leadingIcon = { Box(Modifier.size(10.dp).background(Color(notebookTagColor(tag.name)), CircleShape)) })
        }
    }
}
