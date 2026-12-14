package com.opennote.app

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay

@Composable
fun CustomStudyTabEditor(initial: CustomStudyTab?, onDismiss: () -> Unit, onSave: (CustomStudyTab) -> Unit) {
    var title by remember(initial?.id) { mutableStateOf(initial?.title.orEmpty()) }
    var description by remember(initial?.id) { mutableStateOf(initial?.description.orEmpty()) }
    var instructions by remember(initial?.id) { mutableStateOf(initial?.instructions.orEmpty()) }
    AlertDialog(onDismissRequest = onDismiss, title = { Text(if (initial == null) "Create custom tab" else "Edit custom tab") }, text = {
        Column(Modifier.heightIn(max = 500.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            OutlinedTextField(title, { title = it.take(80) }, label = { Text("Title") }, singleLine = true)
            OutlinedTextField(description, { description = it.take(200) }, label = { Text("Short description (optional)") })
            OutlinedTextField(instructions, { instructions = it.take(6000) }, Modifier.heightIn(min = 160.dp),
                label = { Text("Instructions / Markdown structure") })
            Text("Describe what to extract, compare or turn into actions. Creating a tab does not send anything to Claude.", style = MaterialTheme.typography.bodySmall)
        }
    }, confirmButton = { TextButton(enabled = title.isNotBlank() && instructions.isNotBlank(), onClick = {
        onSave(initial?.copy(title = title.trim(), description = description.trim(), instructions = instructions.trim())
            ?: CustomStudyTab(title.trim(), description.trim(), instructions.trim()))
    }) { Text("Save tab") } }, dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } })
}

@Composable
fun CustomStudyTabView(tab: CustomStudyTab, source: String, language: String, busy: Boolean, configured: Boolean,
    onGenerate: () -> Unit, onEdit: () -> Unit, onDelete: () -> Unit, onSave: (CustomStudyTab) -> Unit,
    modifier: Modifier = Modifier) {
    val fingerprint = tab.fingerprint(source, language)
    val stale = tab.needsUpdate(source, language)
    var attempted by remember(tab.id) { mutableStateOf("") }
    val generate by rememberUpdatedState(onGenerate)
    val context = LocalContext.current
    val canGenerate = configured && !busy && source.isNotBlank() && source.length <= 40000 && language.isNotBlank()
    LaunchedEffect(fingerprint, tab.autoUpdate, canGenerate, stale, tab.result.isNotBlank()) {
        if (tab.autoUpdate && tab.result.isNotBlank() && stale && canGenerate && attempted != fingerprint) {
            delay(2000)
            attempted = fingerprint
            generate()
        }
    }
    Column(modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(tab.title, style = MaterialTheme.typography.headlineSmall)
        if (tab.description.isNotBlank()) Text(tab.description)
        Text(if (tab.result.isBlank()) "Not generated" else if (stale) "Waiting for update · Source or instructions changed" else "Up to date",
            color = if (stale) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(enabled = canGenerate, onClick = onGenerate) {
                Text(if (tab.result.isBlank()) "Generate tab" else "Update tab")
            }
            OutlinedButton(onClick = onEdit, enabled = !busy) { Text("Edit instructions") }
            OutlinedButton(enabled = !busy && tab.result.isNotBlank(), onClick = {
                context.getSystemService(android.content.ClipboardManager::class.java)?.setPrimaryClip(
                    android.content.ClipData.newPlainText(tab.title, tab.result))
            }) { Text("Copy result") }
            TextButton(onClick = onDelete, enabled = !busy) { Text("Delete tab") }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Switch(tab.autoUpdate, { onSave(tab.copy(autoUpdate = it)) }, enabled = !busy)
            Text("Auto-update this open tab after source changes", Modifier.padding(start = 8.dp))
        }
        Text("Generate sends the current and previous source to Anthropic. Auto-update does the same while this tab is open, after its first generation. Updates replace the output.", style = MaterialTheme.typography.bodySmall)
        if (!configured) Text("Add your API key in Claude settings to generate.")
        if (source.isBlank()) Text("Add notebook text, a transcript or imported documents in Sources.")
        if (source.length > 40000) Text("Source exceeds 40,000 characters. Use a smaller source in Sources.")
        if (language.isBlank()) Text("Enter a language in Sources.")
        if (tab.result.isNotBlank()) CustomStudyResult(tab.result, !busy) { onSave(tab.copy(result = it)) }
    }
}

/** Small, bounded Markdown view for the headings, checklists and comparison tables used by tabs. */
@Composable
fun CustomStudyResult(text: String, enabled: Boolean, onChange: (String) -> Unit) {
    val lines = remember(text) { text.lines() }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        var i = 0
        while (i < lines.size) {
            val line = lines[i]
            val index = i
            if (line.trim().startsWith("|") && i + 1 < lines.size && lines[i + 1].trim().matches(Regex("[| :\\-]+"))) {
                val rows = mutableListOf(line.trim().trim('|').split('|').map(String::trim))
                i += 2
                while (i < lines.size && lines[i].trim().startsWith("|")) {
                    rows += lines[i].trim().trim('|').split('|').map(String::trim); i++
                }
                Row(Modifier.horizontalScroll(rememberScrollState())) {
                    Column { rows.take(100).forEachIndexed { row, cells ->
                        Row { cells.take(6).forEach { cell ->
                            OutlinedCard(Modifier.width(180.dp).padding(2.dp)) {
                                SelectionContainer { Text(cell, Modifier.padding(8.dp), style = if (row == 0) MaterialTheme.typography.labelLarge else MaterialTheme.typography.bodyMedium) }
                            }
                        } }
                    } }
                }
                continue
            }
            val task = Regex("^\\s*[-*] \\[([ xX])] (.*)$").matchEntire(line)
            if (task != null) Row(verticalAlignment = Alignment.CenterVertically) {
                Checkbox(task.groupValues[1] != " ", { checked ->
                    onChange(lines.toMutableList().also { it[index] = "- [${if (checked) "x" else " "}] ${task.groupValues[2]}" }.joinToString("\n"))
                }, enabled = enabled)
                Text(task.groupValues[2], Modifier.weight(1f))
            } else if (line.startsWith("#")) Text(line.trimStart('#', ' '), style = MaterialTheme.typography.titleMedium)
            else SelectionContainer { Text(line) }
            i++
        }
    }
}
