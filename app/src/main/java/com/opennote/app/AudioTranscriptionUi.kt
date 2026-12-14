package com.opennote.app

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * The transcription window: choose the recording, the engine (Whisper on the device, the Android
 * recognizer or OpenAI) and the language; then review the text and add it to the page.
 */
@Composable
fun TranscriptionWindow(notes: NoteViewModel) {
    val source = notes.transcriptionSource ?: return
    val running = notes.transcriptionProgress != null
    val result = notes.transcriptionText
    val chooser = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) notes.chooseTranscriptionFile(uri)
    }
    AlertDialog(onDismissRequest = { if (!running) notes.closeTranscription() },
        title = { Text(if (result == null) "Transcribe audio" else "Review transcript") },
        text = {
            Column(Modifier.heightIn(max = 600.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (result == null) TranscriptionSetup(notes, source, running) {
                    chooser.launch(arrayOf("audio/*", "video/mp4", "video/webm"))
                } else TranscriptReview(notes, source, result)
                (notes.transcriptionError ?: source.error)?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = {
            if (result == null) {
                if (running) TextButton(onClick = notes::cancelTranscription) { Text("Stop") }
                else {
                    val needsKey = notes.transcriptionEngine == TranscriptionEngine.OPENAI && notes.openAiTranscriptionKey.read().isBlank()
                    val download = notes.transcriptionEngine == TranscriptionEngine.WHISPER && !notes.whisperInstalled
                    Button(onClick = notes::startTranscription, enabled = source.audio != null && !needsKey &&
                        !(notes.transcriptionEngine == TranscriptionEngine.ANDROID && !notes.androidRecognizerAvailable)) {
                        Text(if (download) "Download (${WhisperTranscriber.DOWNLOAD_MB} MB) and transcribe" else "Transcribe")
                    }
                }
            }
        },
        dismissButton = { TextButton(onClick = notes::closeTranscription, enabled = !running) { Text(if (result == null) "Cancel" else "Discard") } })
}

@Composable
private fun TranscriptionSetup(notes: NoteViewModel, source: NoteViewModel.TranscriptionSource, running: Boolean, onChoose: () -> Unit) {
    // The recording.
    Text(source.audio?.let { "${source.title.ifBlank { it.name }} · ${fileSizeLabel(it.bytes.size.toLong())}" } ?: "No recording chosen",
        fontWeight = FontWeight.SemiBold)
    OutlinedButton(onClick = onChoose, enabled = !running) { Text(if (source.audio == null) "Choose an audio file" else "Choose another audio file") }

    // The engine.
    Text("Engine", style = MaterialTheme.typography.labelLarge)
    TranscriptionEngine.entries.forEach { engine ->
        val unavailable = engine == TranscriptionEngine.ANDROID && !notes.androidRecognizerAvailable
        Row(Modifier.fillMaxWidth().selectable(notes.transcriptionEngine == engine, enabled = !running && !unavailable, role = Role.RadioButton) {
            notes.selectTranscriptionEngine(engine)
        }, verticalAlignment = Alignment.Top) {
            RadioButton(notes.transcriptionEngine == engine, onClick = null, enabled = !running && !unavailable)
            Column(Modifier.padding(start = 8.dp)) {
                Text(engine.label)
                Text(if (unavailable) "This device has no speech recognizer that can read recordings (Android 13 or later is needed)."
                    else engine.detail, style = MaterialTheme.typography.bodySmall)
                if (engine == TranscriptionEngine.WHISPER && notes.whisperInstalled)
                    TextButton(onClick = notes::removeWhisperModel, enabled = !running) { Text("Remove the downloaded model") }
            }
        }
    }
    if (notes.transcriptionEngine == TranscriptionEngine.OPENAI) OpenAiSettings(notes, running)

    // The language.
    Text("Language", style = MaterialTheme.typography.labelLarge)
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        ReadingLanguage.entries.forEach { language ->
            FilterChip(notes.transcriptionLanguage == language, { notes.selectTranscriptionLanguage(language) },
                { Text(if (language == ReadingLanguage.AUTO) "Detect" else language.label) }, enabled = !running)
        }
    }
    if (notes.transcriptionEngine == TranscriptionEngine.ANDROID && notes.transcriptionLanguage == ReadingLanguage.AUTO)
        Text("The Android recognizer cannot detect the language; it will use ${if (AndroidSpeechTranscriber.languageTag(ReadingLanguage.AUTO) == "en-US") "English" else "Turkish"}.",
            style = MaterialTheme.typography.bodySmall)
    notes.transcriptionProgress?.let { progress ->
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
            Text(progress)
        }
        Text("Keep this window open; you can stop at any time.", style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
private fun OpenAiSettings(notes: NoteViewModel, running: Boolean) {
    var configured by remember { mutableStateOf(notes.openAiTranscriptionKey.read().isNotBlank()) }
    var key by remember { mutableStateOf("") }
    var editingKey by remember { mutableStateOf(!configured) }
    var models by remember { mutableStateOf<List<String>?>(null) }
    var modelError by remember { mutableStateOf<String?>(null) }
    var loading by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    fun loadModels() {
        loading = true; modelError = null
        scope.launch {
            runCatching { withContext(Dispatchers.IO) { listTranscriptionModels(notes.openAiTranscriptionKey.read()) } }
                .onSuccess { list ->
                    models = list
                    if (notes.openAiTranscriptionModel !in list) notes.selectOpenAiTranscriptionModel(list.first())
                }
                .onFailure { models = FALLBACK_TRANSCRIPTION_MODELS; modelError = it.message }
            loading = false
        }
    }
    LaunchedEffect(configured) { if (configured && models == null) loadModels() }
    if (editingKey) {
        OutlinedTextField(key, { key = it.trim().take(512) }, label = { Text("OpenAI API key") }, singleLine = true,
            visualTransformation = PasswordVisualTransformation(), enabled = !running, modifier = Modifier.fillMaxWidth())
        Row {
            TextButton(onClick = {
                runCatching { notes.openAiTranscriptionKey.write(key) }
                configured = notes.openAiTranscriptionKey.read().isNotBlank()
                if (configured) { key = ""; editingKey = false; models = null }
            }, enabled = key.isNotBlank() && !running) { Text("Save key") }
            if (configured) TextButton(onClick = { editingKey = false }) { Text("Cancel") }
        }
    } else Row(verticalAlignment = Alignment.CenterVertically) {
        Text("An OpenAI key is saved on this device.", Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
        TextButton(onClick = { editingKey = true }, enabled = !running) { Text("Change") }
        TextButton(onClick = { runCatching { notes.openAiTranscriptionKey.write("") }; configured = false; editingKey = true; models = null },
            enabled = !running) { Text("Remove") }
    }
    if (configured) {
        Text("Model", style = MaterialTheme.typography.labelLarge)
        if (loading) Text("Reading your account's models…", style = MaterialTheme.typography.bodySmall)
        (models ?: emptyList()).forEach { model ->
            Row(Modifier.fillMaxWidth().selectable(notes.openAiTranscriptionModel == model, enabled = !running, role = Role.RadioButton) {
                notes.selectOpenAiTranscriptionModel(model)
            }, verticalAlignment = Alignment.CenterVertically) {
                RadioButton(notes.openAiTranscriptionModel == model, onClick = null, enabled = !running)
                Text(model + when {
                    model == TRANSCRIPTION_MODEL -> "  (most accurate)"
                    model.contains("mini") -> "  (cheaper)"
                    model.startsWith("whisper") -> "  (original Whisper)"
                    else -> ""
                }, Modifier.padding(start = 8.dp))
            }
        }
        modelError?.let { Text("Could not read the model list: $it Showing the usual models.", style = MaterialTheme.typography.bodySmall) }
        TextButton(onClick = ::loadModels, enabled = !loading && !running) { Text("Refresh model list") }
    }
}

@Composable
private fun TranscriptReview(notes: NoteViewModel, source: NoteViewModel.TranscriptionSource, result: String) {
    var text by remember(result) { mutableStateOf(result) }
    var title by remember(result) { mutableStateOf("Transcript: ${source.title.ifBlank { "Recording" }}".take(120)) }
    var study by remember { mutableStateOf(false) }
    Text("Correct any mistakes before adding it. It goes below the recording, or onto new pages when it is long.",
        style = MaterialTheme.typography.bodySmall)
    OutlinedTextField(title, { title = it.take(120) }, label = { Text("Title") }, singleLine = true, modifier = Modifier.fillMaxWidth())
    OutlinedTextField(text, { text = it.take(40_000) }, Modifier.fillMaxWidth().heightIn(min = 180.dp), label = { Text("Transcript") })
    Row(Modifier.fillMaxWidth().selectable(study, role = Role.Checkbox) { study = !study }, verticalAlignment = Alignment.CenterVertically) {
        Checkbox(study, onCheckedChange = null)
        Text("Also save as an AI study source (summary, quiz, chat)", Modifier.padding(start = 8.dp))
    }
    Button(onClick = { notes.addTranscript(text, title, study) }, enabled = text.isNotBlank(), modifier = Modifier.fillMaxWidth()) {
        Text("Add to the page")
    }
}
