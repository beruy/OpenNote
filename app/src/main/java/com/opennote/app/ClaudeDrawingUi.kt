package com.opennote.app

import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp

/** "Draw with Claude": describe a picture, preview Claude Haiku's drawing, then place it on the page. */
@Composable
fun ClaudeDrawingDialog(notes: NoteViewModel) {
    var prompt by remember { mutableStateOf(notes.claudeDrawingPrompt) }
    var style by remember { mutableStateOf(DrawingStyle.LINE_ART) }
    var settings by remember { mutableStateOf(false) }
    val busy = notes.operationBusy
    val png = notes.claudeDrawingPng
    val preview = remember(png) { png?.let { BitmapFactory.decodeByteArray(it, 0, it.size) } }
    DisposableEffect(preview) { onDispose { preview?.recycle() } }
    AlertDialog(onDismissRequest = { if (!busy) notes.closeClaudeDrawing() },
        title = { Text("Draw with Claude") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(prompt, { prompt = it.take(MAX_DRAWING_PROMPT) }, Modifier.fillMaxWidth(),
                    label = { Text("What should Claude draw?") }, placeholder = { Text("A parachute with labelled parts") },
                    enabled = !busy, minLines = 2)
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    DrawingStyle.entries.forEach { option ->
                        FilterChip(selected = style == option, onClick = { style = option }, enabled = !busy, label = { Text(option.label) })
                    }
                }
                if (preview != null) Image(preview.asImageBitmap(), "Drawing preview",
                    Modifier.fillMaxWidth().heightIn(max = 360.dp), contentScale = ContentScale.Fit)
                if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                notes.operationMessage?.takeIf { !busy && it != "Completed" }?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                if (!notes.claudeConfigured) {
                    Text("Add your Anthropic API key in Claude settings.", color = MaterialTheme.colorScheme.error)
                }
                TextButton(enabled = !busy, onClick = { settings = true }) { Text("Claude settings") }
                Text("Only what you type here is sent to Anthropic.", style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = {
            Row {
                TextButton(onClick = { notes.drawWithClaude(prompt, style) },
                    enabled = notes.claudeConfigured && !busy && prompt.isNotBlank()) { Text(if (preview == null) "Generate" else "Try again") }
                if (preview != null) Button(onClick = notes::insertClaudeDrawing, enabled = !busy) { Text("Insert") }
            }
        },
        dismissButton = { TextButton(onClick = notes::closeClaudeDrawing, enabled = !busy) { Text("Cancel") } })
    if (settings) ClaudeSettingsDialog(notes) { settings = false }
}
