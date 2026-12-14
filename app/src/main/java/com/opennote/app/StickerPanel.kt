package com.opennote.app

import androidx.core.graphics.createBitmap
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.util.Base64
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.io.ByteArrayOutputStream

/** Rasterize once on insertion, so saved notes and exports retain the same sticker artwork. */
internal fun BuiltInSticker.imageInk(pageSize: PageSize): Ink {
    val bitmap = createBitmap(256, 256, Bitmap.Config.ARGB_8888)
    try {
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = Typeface.create("sans-serif", Typeface.NORMAL)
            textSize = 190f
            textAlign = Paint.Align.CENTER
        }
        val baseline = 128f - (paint.fontMetrics.ascent + paint.fontMetrics.descent) / 2
        Canvas(bitmap).drawText(emoji, 128f, baseline, paint)
        val encoded = ByteArrayOutputStream().use { output ->
            check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, output))
            Base64.encodeToString(output.toByteArray(), Base64.NO_WRAP)
        }
        val side = minOf(150f, pageSize.width * .3f, pageSize.height * .3f)
        return Ink(objectPoints(0f, 0f, side / pageSize.width, side / pageSize.height), 0, 1f,
            InkTool.IMAGE, image = encoded)
    } finally { bitmap.recycle() }
}

@Composable
fun StickerPanel(notes: NoteViewModel, onDismiss: () -> Unit) {
    var query by remember { mutableStateOf("") }
    var custom by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    var name by remember { mutableStateOf("") }
    var category by remember { mutableStateOf("All") }
    val stickers = remember(query, category, notes.recentStickerIds) { findStickers(query, category, notes.recentStickerIds) }
    ToolSettingsPanel(onDismissRequest=onDismiss,title={Text("Stickers")},
        confirmButton={TextButton(onClick=onDismiss) {Text("Done")}},text={
            Column(Modifier.fillMaxWidth().heightIn(max=480.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(!custom, { custom = false }, label = { Text("Built-in") })
                    FilterChip(custom, { custom = true }, label = { Text("My stickers") })
                }
                OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth(), singleLine = true,
                    label = { Text(if (custom) "Search saved stickers" else "Search ${builtInStickers.size} stickers") })
                if (custom) {
                    OutlinedButton(onClick = { name = "Sticker ${notes.libraryElements.size + 1}"; saving = true },
                        enabled = notes.selection.isNotEmpty() && notes.libraryElements.size < MAX_LIBRARY_ELEMENTS,
                        modifier = Modifier.fillMaxWidth()) { Text("Save selection as sticker") }
                    Text("Draw with Brush, select with Lasso, then save. Saved library elements appear here too.", style = MaterialTheme.typography.bodySmall)
                    CustomStickerGallery(notes.libraryElements, query, Modifier.weight(1f),
                        onInsert = { notes.insertLibraryElement(it) }, onRename = notes::renameLibraryElement, onDelete = notes::deleteLibraryElement)
                } else {
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    (listOf("All", "Recent") + builtInStickers.map { it.category }.distinct()).forEach { item ->
                        FilterChip(selected = category == item, onClick = { category = item }, label = { Text(item) })
                    }
                }
                if (stickers.isEmpty()) Text(if (category == "Recent" && query.isBlank()) "No recent stickers" else "No stickers found")
                LazyVerticalGrid(GridCells.Fixed(4), Modifier.weight(1f),
                    horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(stickers, key = { it.id }) { sticker ->
                        OutlinedCard(onClick = { notes.insertSticker(sticker.id) }) {
                            Column(Modifier.fillMaxWidth().padding(6.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                                Text(sticker.emoji, fontSize = 34.sp)
                                Text(sticker.name, style = MaterialTheme.typography.labelSmall, maxLines = 1)
                            }
                        }
                    }
                }
                }
                Text("Tap to insert. Use Lasso to move, resize or rotate.", style = MaterialTheme.typography.bodySmall)
            }
        })
    if (saving) AlertDialog(onDismissRequest = { saving = false }, title = { Text("Save custom sticker") }, text = {
        OutlinedTextField(name, { name = it.take(60) }, label = { Text("Sticker name") }, singleLine = true)
    }, confirmButton = { TextButton(onClick = { notes.saveSelectionAsSticker(name); saving = false }, enabled = name.isNotBlank()) { Text("Save") } },
        dismissButton = { TextButton(onClick = { saving = false }) { Text("Cancel") } })
}
