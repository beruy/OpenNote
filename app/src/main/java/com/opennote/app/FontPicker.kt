package com.opennote.app

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties

private fun TextFont.category(): String = when {
    family == "cursive" || family == "casual" -> "Handwriting"
    family.contains("mono") -> "Monospace"
    family.startsWith("sans") -> "Sans serif"
    else -> "Serif"
}

/** Local fonts previewed in their own face; selecting applies once, closing keeps the old font. */
@Composable
fun FontPicker(current: TextFont, onDismiss: () -> Unit, onSelect: (TextFont) -> Unit) {
    var query by remember { mutableStateOf("") }
    val matches = TextFont.entries.filter {
        val search = query.trim()
        it.label.contains(search, ignoreCase = true) || it.category().contains(search, ignoreCase = true)
    }
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.widthIn(max = 440.dp).fillMaxWidth(.92f).heightIn(max = 580.dp).fillMaxHeight(.8f),
            shape = RoundedCornerShape(24.dp), tonalElevation = 3.dp) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Fonts", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                    IconButton(onClick = onDismiss) { AppGlyph(AppIcon.CLOSE, description = "Close fonts") }
                }
                OutlinedTextField(query, { query = it.take(80) }, Modifier.fillMaxWidth(), singleLine = true,
                    label = { Text("Search fonts") }, trailingIcon = {
                        if (query.isNotEmpty()) IconButton(onClick = { query = "" }) {
                            AppGlyph(AppIcon.CLOSE, description = "Clear font search")
                        }
                    })
                if (matches.isEmpty()) Text("No matching fonts", style = MaterialTheme.typography.bodyMedium)
                LazyColumn(Modifier.weight(1f)) {
                    items(matches, key = { it.name }) { font ->
                        Row(Modifier.fillMaxWidth().clickable { onSelect(font) }
                            .semantics { contentDescription = "Choose font ${font.label}"; selected = font == current }
                            .padding(horizontal = 8.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(font.label, fontFamily = font.composeFamily(), style = MaterialTheme.typography.titleLarge)
                                Text(font.category(), style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            if (font == current) AppGlyph(AppIcon.CHECK, color = MaterialTheme.colorScheme.primary)
                        }
                    }
                }
            }
        }
    }
}
