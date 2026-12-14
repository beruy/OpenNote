package com.opennote.app

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp

@Composable
fun StudyMaterialEditor(initial: StudyMaterial?, onDismiss: () -> Unit, onSave: (StudyMaterial) -> Boolean) {
    var title by remember(initial?.id) { mutableStateOf(initial?.title.orEmpty()) }
    var text by remember(initial?.id) { mutableStateOf(initial?.text.orEmpty()) }
    var kind by remember(initial?.id) { mutableStateOf(initial?.kind ?: StudyMaterialKind.TEXT) }
    var included by remember(initial?.id) { mutableStateOf(initial?.included ?: true) }
    var failed by remember { mutableStateOf(false) }
    AlertDialog(onDismissRequest = onDismiss, title = { Text(if (initial == null) "Add source" else "Edit source") }, text = {
        Column(Modifier.heightIn(max = 540.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(title, { title = it.take(120) }, label = { Text("Source title") }, singleLine = true)
            if (initial == null) Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(StudyMaterialKind.TEXT, StudyMaterialKind.AUDIO_TRANSCRIPT).forEach { choice ->
                    FilterChip(kind == choice, { kind = choice }, label = { Text(choice.label) })
                }
            }
            if (kind == StudyMaterialKind.AUDIO_TRANSCRIPT) Text("Paste the transcript or notes from your recording. This does not transcribe audio automatically.", style = MaterialTheme.typography.bodySmall)
            if (initial?.sourceUrl?.isNotBlank() == true) Text(initial.sourceUrl,style = MaterialTheme.typography.bodySmall)
            OutlinedTextField(text, { text = it.take(40000) }, Modifier.heightIn(min = 200.dp),
                label = { Text("Source text / transcript") }, supportingText = { Text("${text.length}/40000 characters") })
            Row(verticalAlignment = Alignment.CenterVertically) { Checkbox(included, { included = it }); Text("Include in AI source") }
            if (failed) Text("Not saved. Check the source limits; exclude or shorten this source if needed. Your text is kept here.", color = MaterialTheme.colorScheme.error)
        }
    }, confirmButton = { TextButton(enabled = title.isNotBlank() && text.isNotBlank(), onClick = {
        failed = !onSave(initial?.copy(title = title.trim(), text = text, included = included) ?: StudyMaterial(title.trim(), kind, text, included = included))
    }) { Text("Save source") } }, dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } })
}

@Composable
fun StudyMaterialsPanel(materials: List<StudyMaterial>, busy: Boolean, currentSource: String,
    onSave: (StudyMaterial) -> Boolean, onDelete: (String) -> Unit, onUseSources: () -> Unit) {
    var editing by remember { mutableStateOf<StudyMaterial?>(null) }
    var editor by remember { mutableStateOf(false) }
    var websiteEditor by remember { mutableStateOf(false) }
    val uriHandler = androidx.compose.ui.platform.LocalUriHandler.current
    var deleting by remember { mutableStateOf<StudyMaterial?>(null) }
    Text("Source library · ${materials.count { it.included }} / ${materials.size} included", style = MaterialTheme.typography.titleMedium)
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton(onClick = { editing = null; editor = true }, enabled = !busy && materials.size < MAX_STUDY_MATERIALS) { Text("Add text / transcript") }
        OutlinedButton(onClick = { websiteEditor = true }, enabled = !busy && materials.size < MAX_STUDY_MATERIALS) { Text("Add website") }
        if (currentSource.isNotBlank() && currentSource != studyMaterialsText(materials)) OutlinedButton(onClick = {
            onSave(StudyMaterial("Current notes", StudyMaterialKind.TEXT, currentSource))
        }, enabled = !busy) { Text("Keep current text") }
        if (materials.isNotEmpty()) OutlinedButton(onClick = onUseSources, enabled = !busy) { Text("Use included sources") }
    }
    Text("Included sources feed Summary, Study guide, Chat and custom tabs. You can edit the combined text below separately.", style = MaterialTheme.typography.bodySmall)
    materials.forEach { item ->
        OutlinedCard(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(item.included, { onSave(item.copy(included = it)) }, enabled = !busy,
                        modifier = Modifier.semantics { contentDescription = "Include source ${item.title}" })
                    Column(Modifier.weight(1f)) {
                        Text(item.title, style = MaterialTheme.typography.titleSmall)
                        Text("${item.kind.label} · ${item.text.length} characters", style = MaterialTheme.typography.labelSmall)
                    }
                    TextButton(onClick = { editing = item; editor = true }, enabled = !busy,
                        modifier = Modifier.semantics { contentDescription = "Edit source ${item.title}" }) { Text("Edit") }
                    TextButton(onClick = { deleting = item }, enabled = !busy,
                        modifier = Modifier.semantics { contentDescription = "Delete source ${item.title}" }) { Text("Delete") }
                }
                Text(item.text.take(180), maxLines = 3, style = MaterialTheme.typography.bodySmall)
                if (item.sourceUrl.isNotBlank()) TextButton(onClick = { uriHandler.openUri(item.sourceUrl) }) { Text(item.sourceUrl,maxLines = 1) }
            }
        }
    }
    if (editor) StudyMaterialEditor(editing, { editor = false }) { val saved = onSave(it); if (saved) editor = false; saved }
    if (websiteEditor) StudyWebsiteEditor({ websiteEditor = false }, { val saved = onSave(it); if (saved) websiteEditor = false; saved })
    deleting?.let { item -> AlertDialog(onDismissRequest = { deleting = null }, title = { Text("Delete source ${item.title}?") },
        text = { Text("This removes the saved extracted text from this study workspace. Notebook pages are kept.") },
        confirmButton = { TextButton(onClick = { onDelete(item.id); deleting = null }) { Text("Delete source") } },
        dismissButton = { TextButton(onClick = { deleting = null }) { Text("Cancel") } }) }
}
