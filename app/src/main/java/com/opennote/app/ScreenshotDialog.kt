package com.opennote.app

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.Canvas
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp

/** Screenshot preview stays separate from page content and undo history. */
@Composable
fun ScreenshotDialog(notes: NoteViewModel) {
    val preview = notes.screenshotPreview
    AlertDialog(onDismissRequest = notes::closeScreenshot, title = { Text("Screenshot") }, text = {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(!notes.screenshotRectangle, { notes.selectScreenshotRectangle(false) },
                    enabled = !notes.operationBusy && notes.screenshotRequest?.freeformRegion != null,
                    label = { Text("Freeform") })
                FilterChip(notes.screenshotRectangle, { notes.selectScreenshotRectangle(true) }, enabled = !notes.operationBusy,
                    label = { Text("Rectangle") })
            }
            Box(Modifier.fillMaxWidth().height(280.dp).background(Color(0xFFF5F6F8)), contentAlignment = Alignment.Center) {
                Canvas(Modifier.fillMaxSize()) {
                    val tile = 12.dp.toPx()
                    for (r in 0..(size.height / tile).toInt()) for (c in 0..(size.width / tile).toInt()) {
                        if ((r + c) % 2 == 0) drawRect(Color(0xFFE5E7EB), Offset(c * tile, r * tile), Size(tile, tile))
                    }
                }
                if (preview != null) Image(preview.bitmap.asImageBitmap(), "Screenshot preview", Modifier.fillMaxSize().padding(8.dp),
                    contentScale = ContentScale.Fit)
                else if (notes.operationBusy) CircularProgressIndicator(Modifier.size(28.dp))
                else Text(notes.operationMessage ?: "Could not render screenshot", Modifier.padding(16.dp))
            }
            Row(Modifier.fillMaxWidth().clickable(enabled = !notes.operationBusy, role = Role.Checkbox) {
                notes.selectScreenshotBackground(!notes.screenshotBackground)
            }, verticalAlignment = Alignment.CenterVertically) {
                Checkbox(notes.screenshotBackground, onCheckedChange = null, enabled = !notes.operationBusy)
                Text("Include background", style = MaterialTheme.typography.bodyMedium)
            }
            if (notes.operationMessage == "Screenshot copied") Text("Copied to clipboard", style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.primary)
        }
    }, confirmButton = {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = notes::copyScreenshot, modifier = Modifier.weight(1f), enabled = preview != null && !notes.operationBusy) {
                AppActionLabel(AppIcon.COPY, "Copy")
            }
            Button(onClick = notes::shareScreenshot, modifier = Modifier.weight(1f), enabled = preview != null && !notes.operationBusy) {
                AppActionLabel(AppIcon.SHARE, "Share")
            }
        }
    }, dismissButton = { TextButton(onClick = notes::closeScreenshot) { Text("Close") } })
}
