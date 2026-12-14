package com.opennote.app

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp

/** A picture on its own little page, for showing it as a thumbnail. */
private fun imageThumbnail(ink: Ink, pageSize: PageSize): NoteDocument {
    val w = (ink.points.maxOf { it.x } - ink.points.minOf { it.x }) * pageSize.width
    val h = (ink.points.maxOf { it.y } - ink.points.minOf { it.y }) * pageSize.height
    val ratio = if (w > 1f && h > 1f) (h / w).coerceIn(0.1f, 10f) else 1f
    val size = if (ratio >= 1f) PageSize(1000f / ratio, 1000f) else PageSize(1000f, 1000f * ratio)
    return NoteDocument(strokes = listOf(ink.copy(points = objectPoints(0f, 0f, 1f, 1f), locked = false)), undo = emptyList(), pageSize = size)
}

/** The Image window (Notewise style): take a photo, pick from the gallery, or reuse a recent picture. */
@Composable
fun ImagePanel(notes: NoteViewModel, onGallery: () -> Unit, onStickers: () -> Unit, onDismiss: () -> Unit) {
    // Kept across the camera app's visit, in case Android recreates this screen meanwhile.
    var photo by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf<Uri?>(null) }
    val camera = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { saved ->
        photo?.takeIf { saved }?.let(notes::importImage)
        photo = null
        onDismiss()
    }
    val video = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        uri?.let(notes::importVideo)
        onDismiss()
    }
    val recent = remember(notes.notebook) { notes.recentImages }
    val pageSize = notes.document.pageSize
    ToolSettingsPanel(onDismissRequest = onDismiss, title = { Text("Image") },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Done") } }, text = {
            Column(Modifier.fillMaxWidth().heightIn(max = 480.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterHorizontally)) {
                    FilledTonalButton(onClick = {
                        val target = notes.cameraTarget()
                        photo = target
                        runCatching { camera.launch(target) }.onFailure { photo = null }
                    }) { AppActionLabel(AppIcon.CAMERA, "Camera") }
                    FilledTonalButton(onClick = { onDismiss(); onGallery() }) { AppActionLabel(AppIcon.IMAGE, "Gallery") }
                }
                FilledTonalButton(onClick = { video.launch("video/*") }, modifier = Modifier.fillMaxWidth()) {
                    AppActionLabel(AppIcon.VIDEO, "Insert video")
                }
                FilledTonalButton(onClick = { onDismiss(); onStickers() }, modifier = Modifier.fillMaxWidth()) {
                    AppActionLabel(AppIcon.LIBRARY, "Stickers (${builtInStickers.size})")
                }
                if (recent.isEmpty()) Text("Pictures you add to this notebook will appear here, ready to use again.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                else {
                    Text("Recent", style = MaterialTheme.typography.labelLarge)
                    LazyVerticalGrid(GridCells.Adaptive(96.dp), Modifier.height(240.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        items(recent) { ink ->
                            Box(Modifier.height(110.dp).clip(RoundedCornerShape(12.dp))
                                .border(1.dp, Color(0x22000000), RoundedCornerShape(12.dp))
                                .clickable { notes.insertImageAgain(ink); onDismiss() }
                                .semantics { contentDescription = "Add this picture again" }.padding(8.dp), contentAlignment = Alignment.Center) {
                                val thumbnail = remember(ink.image) { imageThumbnail(ink, pageSize) }
                                val ratio = thumbnail.pageSize.width / thumbnail.pageSize.height
                                PageThumbnail(thumbnail, Modifier.fillMaxHeight().aspectRatio(ratio, matchHeightConstraintsFirst = true))
                            }
                        }
                    }
                }
            }
        })
}
