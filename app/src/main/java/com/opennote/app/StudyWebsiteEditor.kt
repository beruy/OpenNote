package com.opennote.app

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun StudyWebsiteEditor(onDismiss: () -> Unit, onSave: (StudyMaterial) -> Boolean,
    reader: (String) -> StudyWebSource = { readStudyWebsite(it) }) {
    var url by remember { mutableStateOf("") }
    var source by remember { mutableStateOf<StudyWebSource?>(null) }
    var title by remember { mutableStateOf("") }
    var text by remember { mutableStateOf("") }
    var loading by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    AlertDialog(onDismissRequest = onDismiss,title = { Text("Add website source") },text = {
        Column(Modifier.heightIn(max = 540.dp).verticalScroll(rememberScrollState()),verticalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(url,{ url = it; source = null; error = null },label = { Text("Website URL") },singleLine = true,enabled = !loading)
            Text("Read a public HTTPS page, review its extracted text, then save it with your other sources.",style = MaterialTheme.typography.bodySmall)
            OutlinedButton(enabled = !loading && runCatching { studyWebsiteUrl(url) }.isSuccess,onClick = {
                loading = true; error = null
                scope.launch {
                    try {
                        val result = withContext(Dispatchers.IO) { reader(url) }
                        source = result;title = result.title;text = result.text
                    } catch (cancelled: kotlinx.coroutines.CancellationException) { throw cancelled }
                    catch (failure: Exception) { error = failure.message ?: "Could not read this website." }
                    finally { loading = false }
                }
            }) { Text(if (loading) "Reading website…" else "Read website") }
            if (source != null) {
                OutlinedTextField(title,{ title = it.take(120) },label = { Text("Source title") },singleLine = true)
                OutlinedTextField(text,{ text = it.take(40000) },Modifier.heightIn(min = 180.dp),
                    label = { Text("Extracted page text") },supportingText = { Text("${text.length}/40000 characters") })
                Text("The saved snapshot is included in study sources. Saving does not generate AI content.",style = MaterialTheme.typography.bodySmall)
            }
            error?.let { Text(it,color = MaterialTheme.colorScheme.error) }
        }
    },confirmButton = { TextButton(enabled = !loading && source != null && title.isNotBlank() && text.isNotBlank(),onClick = {
        val result = source ?: return@TextButton
        if (!onSave(StudyMaterial(title.trim(),StudyMaterialKind.WEBSITE,text,sourceUrl = result.url)))
            error = "Not saved. Exclude or shorten sources to fit the source limits."
    }) { Text("Save source") } },dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } })
}
