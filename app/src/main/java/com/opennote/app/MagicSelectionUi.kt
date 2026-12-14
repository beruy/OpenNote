package com.opennote.app

import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.dp

@Composable
fun MagicSelectionDialog(notes: NoteViewModel, anchor: IntRect? = null) {
    val selectionBytes = notes.magicSelectionImage ?: return
    val bytes = notes.magicCleanupBeforeImage ?: selectionBytes
    val bitmap = remember(bytes) { BitmapFactory.decodeByteArray(bytes, 0, bytes.size) }
    DisposableEffect(bitmap) { onDispose { bitmap?.recycle() } }
    val cleanedBytes = notes.magicCleanupImage
    val cleanedBitmap = remember(cleanedBytes) { cleanedBytes?.let { BitmapFactory.decodeByteArray(it, 0, it.size) } }
    DisposableEffect(cleanedBitmap) { onDispose { cleanedBitmap?.recycle() } }
    var question by remember(selectionBytes) { mutableStateOf("Explain the selected content.") }
    var settings by remember(selectionBytes) { mutableStateOf(false) }
    val window = LocalWindowInfo.current.containerSize
    val panelWidth = with(LocalDensity.current) { 356.dp.roundToPx() }
    val minHeight = with(LocalDensity.current) { 260.dp.roundToPx() }
    val side = if (anchor == null) ToolbarPosition.TOP else when {
        window.width - anchor.right >= panelWidth -> ToolbarPosition.LEFT
        anchor.left >= panelWidth -> ToolbarPosition.RIGHT
        maxOf(window.height - anchor.bottom, anchor.top) < minHeight ->
            if (window.width - anchor.right >= anchor.left) ToolbarPosition.LEFT else ToolbarPosition.RIGHT
        window.height - anchor.bottom >= anchor.top -> ToolbarPosition.TOP
        else -> ToolbarPosition.BOTTOM
    }
    CompositionLocalProvider(LocalToolPanelAnchor provides anchor, LocalToolPanelPosition provides side) {
    ToolSettingsPanel(onDismissRequest = { if (!notes.operationBusy) notes.closeMagicSelection() },
        title = { Text("Magic select") }, text = {
            Column(Modifier.heightIn(max = 480.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (cleanedBytes != null) Text("Before", style = MaterialTheme.typography.labelLarge)
                bitmap?.let { Image(it.asImageBitmap(), "Selected note content",
                    Modifier.fillMaxWidth().height(100.dp).background(Color.White), contentScale = ContentScale.Fit) }
                if (cleanedBytes != null) {
                    Text("Cleanup preview", style = MaterialTheme.typography.labelLarge)
                    cleanedBitmap?.let { Image(it.asImageBitmap(), "Cleaned area preview",
                        Modifier.fillMaxWidth().height(100.dp).background(Color.White), contentScale = ContentScale.Fit) }
                    Text("Apply saves this preview to the page. Undo restores the original.", style = MaterialTheme.typography.bodySmall)
                } else {
                    if (notes.magicSelectionHasBackground) {
                        Text("Clean area removes dark marks on light PDF paper and tries to restore straight ruling. It can also remove printed text inside the selection. Select only the scribble and check the preview.", style = MaterialTheme.typography.bodySmall)
                        OutlinedButton(onClick = { notes.previewMagicCleanup() }, enabled = !notes.operationBusy) { Text("Clean area") }
                        OutlinedButton(onClick = { notes.previewMagicCleanup(PdfCleanupMode.CLEAR_AREA) }, enabled = !notes.operationBusy) { Text("Clear PDF area") }
                        Text("Clear PDF area replaces all PDF content inside the selection with the paper color, including its background.", style = MaterialTheme.typography.bodySmall)
                    } else {
                        Text("Clean area removes editable pen and highlighter marks locally. Images, text and locked objects are preserved.", style = MaterialTheme.typography.bodySmall)
                        OutlinedButton(onClick = { notes.previewMagicCleanup() }, enabled = !notes.operationBusy) { Text("Clean area") }
                    }
                    Text("Send sends questions and the selected image to Anthropic. Cleanup commands stay on this device.", style = MaterialTheme.typography.bodySmall)
                    OutlinedTextField(question, { question = it.take(2000) }, Modifier.fillMaxWidth(), label = { Text("Question") },
                        minLines=2,maxLines=3,enabled = !notes.operationBusy)
                    if (!notes.claudeConfigured) TextButton(enabled = !notes.operationBusy, onClick = { settings = true }) { Text("Claude settings") }
                    if (notes.operationBusy) LinearProgressIndicator(Modifier.fillMaxWidth())
                    else notes.operationMessage?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                    if (notes.magicSelectionAnswer.isNotBlank()) SelectionContainer { Text(notes.magicSelectionAnswer) }
                }
            }
        }, confirmButton = {
            Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.End) {
                TextButton(onClick=notes::closeMagicSelection,enabled=!notes.operationBusy) {Text("Close")}
                if (cleanedBytes != null) {
                    TextButton(onClick = notes::cancelMagicCleanup, enabled = !notes.operationBusy) { Text("Back") }
                    TextButton(onClick = notes::applyMagicCleanup, enabled = !notes.operationBusy) { Text("Apply cleanup") }
                } else TextButton(onClick = { notes.askMagicSelection(question) },
                    enabled = (notes.claudeConfigured || isMagicCleanupRequest(question)) && !notes.operationBusy && question.isNotBlank()) { Text("Send") }
            }
        })
    }
    if (settings) ClaudeSettingsDialog(notes) { settings = false }
}
