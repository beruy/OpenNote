package com.opennote.app

import android.content.ClipData
import android.content.ClipboardManager
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp

@Composable
fun PdfTextCaptureDialog(capture: PdfTextCapture, onDismiss: () -> Unit, onInsert: () -> Unit, onHighlight: () -> Unit,
    onCopy: ((String) -> Unit)? = null) {
    val context = LocalContext.current
    AlertDialog(onDismissRequest = onDismiss, title = { Text("Selected PDF text") }, text = {
        Column(Modifier.heightIn(max = 480.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(if (capture.blocks.isEmpty()) "Read from the selected image with on-device OCR."
                else "Native PDF text blocks · Page ${capture.pageIndex + 1}", style = MaterialTheme.typography.labelMedium)
            SelectionContainer { Text(capture.text) }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = {
                    if (onCopy != null) onCopy(capture.text)
                    else context.getSystemService(ClipboardManager::class.java)?.setPrimaryClip(ClipData.newPlainText("PDF text", capture.text))
                }) { Text("Copy") }
                OutlinedButton(onClick = onInsert) { Text("Add to note") }
            }
            if (capture.blocks.isNotEmpty()) TextButton(onClick = onHighlight) { Text("Highlight selected blocks") }
        }
    }, confirmButton = { TextButton(onClick = onDismiss) { Text("Close") } })
}
