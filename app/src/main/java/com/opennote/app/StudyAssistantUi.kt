package com.opennote.app

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties

@Composable
fun AIStudyDialog(notes: NoteViewModel, onDismiss: () -> Unit) {
    var tab by remember { mutableStateOf(if (notes.activeGuidedAudio != null && !notes.guidedMiniPlayer) "Guided audio" else "Sources") }
    var settings by remember { mutableStateOf(false) }
    var title by remember { mutableStateOf(notes.library.selected?.name.orEmpty().take(120)) }
    var language by remember { mutableStateOf("tr-TR") }
    var instructions by remember { mutableStateOf("") }
    var count by remember { mutableIntStateOf(5) }
    var difficulty by remember { mutableStateOf("Medium") }
    var quizType by remember { mutableStateOf(StudyQuizType.MIXED) }
    var minutes by remember { mutableIntStateOf(5) }
    var quizId by remember { mutableStateOf<String?>(null) }
    var audioId by remember { mutableStateOf(notes.activeGuidedAudio?.id.takeIf { !notes.guidedMiniPlayer }) }
    var documentId by remember { mutableStateOf<String?>(null) }
    var deleting by remember { mutableStateOf<Pair<String, String>?>(null) }
    var clearChat by remember { mutableStateOf(false) }
    var useCurrentChatSource by remember { mutableStateOf(false) }
    var customEditor by remember { mutableStateOf(false) }
    var editingCustom by remember { mutableStateOf<CustomStudyTab?>(null) }
    val work = notes.currentStudyWorkspace ?: return
    val busy = notes.operationBusy
    var question by remember(work.bookId) { mutableStateOf("") }
    LaunchedEffect(work.bookId, work.turns.size) { question = "" }
    val generationUnavailable = when {
        !notes.claudeConfigured -> "Add an Anthropic API key in Claude settings."
        notes.studySource.isBlank() -> "Add readable material in Sources."
        language.isBlank() -> "Enter a language in Sources."
        else -> null
    }
    val enabled = notes.studyAssistantReady && !busy && generationUnavailable == null
    fun openTab(name: String) {
        if (name == tab) return
        if (audioId != null) notes.minimizeGuidedAudio()
        tab = name
        quizId = null
        audioId = null
        documentId = null
    }
    val file = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { it?.let(notes::importStudyMaterial) }
    val imageSource = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { it?.let(notes::importStudyImage) }
    Dialog(onDismissRequest = { if (!busy) onDismiss() }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize().systemBarsPadding()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Study with Claude Haiku", Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
                    TextButton(onClick = { settings = true }, enabled = !busy) { Text("Claude settings") }
                    TextButton(onClick = onDismiss, enabled = !busy) { Text("Close") }
                }
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("Sources", "Summary", "Study guide", "Chat", "Quiz", "Guided audio", "Custom tabs").forEach { name -> FilterChip(tab == name,
                        { openTab(name) }, label = { Text(name) }) }
                    work.customTabs.forEach { custom ->
                        val destination = "custom:${custom.id}"
                        FilterChip(tab == destination, { openTab(destination) }, label = { Text(custom.title) })
                    }
                }
                if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                notes.operationMessage?.takeUnless { it == "Completed" }?.let {
                    Text(it, color = if (busy) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.error)
                }
                if (!busy && notes.studyAssistantReady && tab in listOf("Summary", "Study guide", "Quiz", "Guided audio") &&
                    quizId == null && audioId == null && documentId == null) {
                    generationUnavailable?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                }
                if (!notes.studyAssistantReady) Text("Loading saved study sessions…")
                else when (tab) {
                    "Sources" -> Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            OutlinedButton(onClick = { notes.useStudyPageText() }, enabled = !busy) { Text("Page text") }
                            OutlinedButton(onClick = { notes.useStudyPageText(true) }, enabled = !busy) { Text("Notebook text") }
                            OutlinedButton(onClick = notes::readStudyPage, enabled = !busy) { Text("Read page (OCR)") }
                            OutlinedButton(onClick = { file.launch(arrayOf("text/plain", "text/markdown", "text/csv", "application/pdf",
                                "application/vnd.openxmlformats-officedocument.presentationml.presentation")) }, enabled = !busy) { Text("PDF / PPTX / Text") }
                        }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Switch(notes.appendStudyImports, { notes.appendStudyImports = it }, enabled = !busy)
                            Text("Add to current sources", Modifier.padding(start = 8.dp))
                        }
                        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            OutlinedButton(onClick = { notes.addNotebookStudyMaterial() }, enabled = !busy) { Text("Keep page source") }
                            OutlinedButton(onClick = { notes.addNotebookStudyMaterial(true) }, enabled = !busy) { Text("Keep notebook sources") }
                            OutlinedButton(onClick = { imageSource.launch(arrayOf("image/*")) }, enabled = !busy) { Text("Image / scan OCR") }
                        }
                        StudyMaterialsPanel(work.materials, busy, notes.studySource, notes::saveStudyMaterial, notes::deleteStudyMaterial, notes::useSavedStudyMaterials)
                        OutlinedButton(onClick = { notes.openTranscription(notes.document.strokes.indexOfLast { it.tool == InkTool.AUDIO }.takeIf { it >= 0 }) },enabled = !busy && !notes.recordingAudio) { Text("Transcribe audio recording") }
                        OutlinedTextField(notes.studySource, notes::updateStudySource, Modifier.fillMaxWidth().height(260.dp),
                            label = { Text("Editable source text / transcript") }, enabled = !busy,
                            supportingText = { Text("${notes.studySource.length}/40000 characters") })
                        Text(if (notes.studySourcePages.isEmpty()) "No notebook page links. Imported or edited text stays unlinked."
                            else "Linked source pages: ${notes.studySourcePages.joinToString { (it.pageIndex + 1).toString() }}", style = MaterialTheme.typography.bodySmall)
                        OutlinedTextField(title, { title = it.take(120) }, label = { Text("Title") }, singleLine = true)
                        OutlinedTextField(language, { language = it.trim().take(60) }, label = { Text("Language tag (tr-TR, en-US…)") }, singleLine = true)
                        OutlinedTextField(instructions, { instructions = it.take(2000) }, Modifier.fillMaxWidth(), label = { Text("Instructions (optional)") })
                        Text("When adding to current sources is off, a new included source replaces the active text. Earlier sources stay saved in the library.",
                            style = MaterialTheme.typography.bodySmall)
                        Text("Send and Generate share source text with Anthropic. Open custom tabs can also send it when their auto-update is enabled.",
                            style = MaterialTheme.typography.bodySmall)
                        if (!notes.claudeConfigured) Text("Add your API key in Claude settings.")
                        TextButton(enabled = !busy && notes.studySource.isNotBlank(), onClick = {
                            if (work.turns.isNotEmpty() && work.chatSource != notes.studySource) {
                                useCurrentChatSource = true
                                clearChat = true
                            } else openTab("Chat")
                        }) { Text("Ask about this source") }
                    }
                    "Summary", "Study guide" -> {
                        val kind = if (tab == "Summary") StudyDocumentKind.SUMMARY else StudyDocumentKind.STUDY_GUIDE
                        val selected = work.documents.find { it.id == documentId && it.kind == kind }
                        if (selected != null) StudyDocumentView(selected) { documentId = null }
                        else {
                            if (kind == StudyDocumentKind.SUMMARY) OutlinedButton(enabled = !busy && (work.customTabs.size < MAX_CUSTOM_STUDY_TABS || work.customTabs.any { it.title == "Study notes" }), onClick = {
                                val live = work.customTabs.find { it.title == "Study notes" } ?: customStudyTabPresets().first { it.title == "Study notes" }
                                notes.saveCustomStudyTab(live); tab = "custom:${live.id}"
                            }) { Text("Open living study notes") }
                            Text("Uses the text, language and instructions in Sources.")
                            Button(enabled = enabled && work.documents.size < 40,
                                onClick = { notes.generateStudyDocument(title, kind, language, instructions) }) { Text("Generate ${kind.label.lowercase()}") }
                            LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                items(work.documents.filter { it.kind == kind }, key = { it.id }) { item -> OutlinedCard(onClick = { documentId = item.id }) {
                                    Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                                        Text(item.title, Modifier.weight(1f))
                                        TextButton(onClick = { deleting = "document" to item.id }) { Text("Delete") }
                                    }
                                } }
                            }
                        }
                    }
                    "Chat" -> {
                        val list = rememberLazyListState()
                        LaunchedEffect(work.turns.size) {
                            if (work.turns.isNotEmpty()) list.animateScrollToItem(work.turns.lastIndex)
                        }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(if (work.turns.isEmpty()) "Uses the source in Sources." else "Uses the saved source for this conversation.", Modifier.weight(1f))
                            TextButton(onClick = { useCurrentChatSource = false; clearChat = true }, enabled = work.turns.isNotEmpty() && !busy) { Text("New conversation") }
                        }
                        LazyColumn(state = list, modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            items(work.turns) { turn -> OutlinedCard(Modifier.fillMaxWidth()) {
                                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Text(turn.question, style = MaterialTheme.typography.titleMedium)
                                    SelectionContainer { Text(turn.answer) }
                                }
                            } }
                        }
                        OutlinedTextField(question, { question = it.take(2000) }, Modifier.fillMaxWidth(), label = { Text("Question about your notes") }, enabled = !busy)
                        // Drawing requests go to "Draw with Claude"; chat answers only in text from the sources.
                        val drawing = Regex("^\\s*(draw\\b|sketch\\b|çiz)", RegexOption.IGNORE_CASE).containsMatchIn(question)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(enabled = notes.claudeConfigured && !busy && work.turns.size < 40 && language.isNotBlank() && question.isNotBlank() &&
                                (work.turns.isNotEmpty() || notes.studySource.isNotBlank()), onClick = { notes.askStudyQuestion(question, language) }) { Text("Send") }
                            if (drawing) OutlinedButton(enabled = !busy, onClick = { notes.closeAIStudy(); notes.openClaudeDrawing(question.trim()) }) { Text("Draw instead") }
                        }
                        // Say why Send is unavailable instead of leaving a silently disabled button.
                        when {
                            !notes.claudeConfigured -> Text("Add your Anthropic API key in Claude settings to chat.", color = MaterialTheme.colorScheme.error)
                            drawing -> Text("Chat answers in text about your sources. Use Draw instead for a picture.")
                            work.turns.isEmpty() && notes.studySource.isBlank() -> Text("Add a source in the Sources tab first (for example, read the current page).", color = MaterialTheme.colorScheme.error)
                            language.isBlank() -> Text("Enter a language in Sources.")
                            work.turns.size >= 40 -> Text("Start a new conversation to continue.")
                        }
                    }
                    "Quiz" -> {
                        val quiz = work.quizzes.find { it.id == quizId }
                        if (quiz != null) QuizStudy(quiz, notes::updateStudyQuiz) { quizId = null }
                        else {
                            Text("Generate questions using the source and instructions in Sources.")
                            StudyQuizTypePicker(quizType) { quizType = it }
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) { listOf(5, 10, 20).forEach { n ->
                                FilterChip(count == n, { count = n }, label = { Text("$n questions") })
                            } }
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) { listOf("Easy", "Medium", "Hard").forEach { d ->
                                FilterChip(difficulty == d, { difficulty = d }, label = { Text(d) })
                            } }
                            Button(enabled = enabled && work.quizzes.size < 20, onClick = {
                                notes.generateStudyQuiz(title, FlashcardOptions(count, difficulty, language, instructions),quizType)
                            }) { Text("Generate quiz") }
                            LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                items(work.quizzes, key = { it.id }) { item -> OutlinedCard(onClick = { quizId = item.id }) {
                                    Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                                        Text("${item.title} · ${item.questions.size} questions", Modifier.weight(1f))
                                        TextButton(onClick = { deleting = "quiz" to item.id }) { Text("Delete") }
                                    }
                                } }
                            }
                        }
                    }
                    "Guided audio" -> {
                        val audio = work.audio.find { it.id == audioId }
                        if (audio != null) GuidedAudioPlayer(notes, audio, onClose = { notes.minimizeGuidedAudio(); audioId = null },
                            onMinimize = { notes.minimizeGuidedAudio(); onDismiss() })
                        else {
                            Text("Claude writes the guide; an installed device voice reads it aloud.")
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) { listOf(2, 5, 10).forEach { n ->
                                FilterChip(minutes == n, { minutes = n }, label = { Text("About $n min") })
                            } }
                            Button(enabled = enabled && work.audio.size < 20, onClick = { notes.generateGuidedAudio(title, language, minutes, instructions) }) { Text("Generate guided audio") }
                            LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                items(work.audio, key = { it.id }) { item -> OutlinedCard(onClick = { notes.openGuidedAudio(item); audioId = item.id }) {
                                    Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                                        Text("${item.title} · ${item.language}", Modifier.weight(1f))
                                        TextButton(onClick = { deleting = "audio" to item.id }) { Text("Delete") }
                                    }
                                } }
                            }
                        }
                    }
                    "Custom tabs" -> Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text("Build tabs for action items, follow-ups, or changing figures. Each notebook keeps its own tabs and previous source snapshots.")
                        Button(enabled = !busy && work.customTabs.size < MAX_CUSTOM_STUDY_TABS, onClick = { editingCustom = null; customEditor = true }) { Text("Create custom tab") }
                        Text("Start from a template", style = MaterialTheme.typography.titleSmall)
                        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            customStudyTabPresets().forEach { preset -> OutlinedButton(enabled = !busy && work.customTabs.size < MAX_CUSTOM_STUDY_TABS,
                                onClick = { editingCustom = preset; customEditor = true }) { Text(preset.title) } }
                        }
                        if (work.customTabs.isEmpty()) Text("No custom tabs yet.")
                        work.customTabs.forEach { custom -> OutlinedCard(onClick = { tab = "custom:${custom.id}" }, modifier = Modifier.fillMaxWidth()) {
                            Column(Modifier.padding(12.dp)) { Text(custom.title, style = MaterialTheme.typography.titleMedium); Text(custom.description) }
                        } }
                    }
                    else -> {
                        val custom = work.customTabs.find { "custom:${it.id}" == tab }
                        if (custom == null) TextButton(onClick = { tab = "Custom tabs" }) { Text("Open custom tabs") }
                        else Column(Modifier.weight(1f)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Checkbox(work.tabsFollowNotebook, notes::followNotebookForCustomTabs, enabled = !busy)
                                Text("Use notebook text + available OCR (otherwise use Sources)")
                            }
                            val source = if (work.tabsFollowNotebook) notes.notebook.customTabSource(notes::indexedText) else notes.studySource
                            CustomStudyTabView(custom, source, language, busy, notes.claudeConfigured,
                                onGenerate = { notes.generateCustomStudyTab(custom.id, language) },
                                onEdit = { editingCustom = custom; customEditor = true },
                                onDelete = { deleting = "custom tab" to custom.id }, onSave = notes::saveCustomStudyTab,
                                modifier = Modifier.fillMaxSize())
                        }
                    }
                }
            }
        }
    }
    if (settings) ClaudeSettingsDialog(notes) { settings = false }
    if (customEditor) CustomStudyTabEditor(editingCustom, { customEditor = false }) { custom ->
        notes.saveCustomStudyTab(custom); tab = "custom:${custom.id}"; customEditor = false
    }
    if (clearChat) AlertDialog(onDismissRequest = { clearChat = false }, title = { Text("Start a new conversation?") },
        text = { Text(if (useCurrentChatSource)
            "This conversation uses an earlier source. Starting a new one clears the saved chat and uses the text currently in Sources."
            else "This clears the saved chat and uses the current source for the next question.") },
        confirmButton = { TextButton(enabled = !busy, onClick = {
            notes.clearStudyChat()
            clearChat = false
            if (useCurrentChatSource) openTab("Chat")
        }) { Text("Start new") } },
        dismissButton = { TextButton(onClick = { clearChat = false }) { Text("Cancel") } })
    deleting?.let { (type, id) -> AlertDialog(onDismissRequest = { deleting = null }, title = { Text("Delete saved $type?") },
        confirmButton = { TextButton(onClick = { when (type) { "quiz" -> notes.deleteStudyQuiz(id); "audio" -> notes.deleteGuidedAudio(id);
            "custom tab" -> { notes.deleteCustomStudyTab(id); tab = "Custom tabs" }; else -> notes.deleteStudyDocument(id) }; deleting = null }) { Text("Delete") } },
        dismissButton = { TextButton(onClick = { deleting = null }) { Text("Cancel") } }) }
}

@Composable
internal fun QuizStudy(quiz: StudyQuiz, onChange: (StudyQuiz) -> Unit, onClose: () -> Unit) {
    val question = quiz.active
    var selected by remember(quiz.id, quiz.position) { mutableStateOf(emptySet<Int>()) }
    var showHint by remember(quiz.id, quiz.position) { mutableStateOf(false) }
    val answer = question?.let { quiz.answers[it.id] }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        TextButton(onClick = onClose) { Text("Back to quizzes") }
        if (question == null) {
            Text("Quiz results", style = MaterialTheme.typography.headlineMedium)
            Text("${quiz.correctCount} correct out of ${quiz.questions.size} · ${quiz.questions.size - quiz.answers.size} skipped")
            Button(onClick = { onChange(quiz.restart()) }) { Text("Retry quiz") }
            quiz.questions.forEachIndexed { i, q ->
                OutlinedCard(Modifier.fillMaxWidth()) { Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("${i + 1}. ${q.prompt}", style = MaterialTheme.typography.titleMedium)
                    Text("Your answer: ${quiz.answers[q.id]?.sorted()?.joinToString { q.choices[it] } ?: "Skipped"}")
                    Text("Correct: ${q.correct.sorted().joinToString { q.choices[it] }}")
                    Text(q.explanation)
                } }
            }
        } else {
            Text("Question ${quiz.position + 1} of ${quiz.questions.size}")
            Text(question.prompt, style = MaterialTheme.typography.headlineSmall)
            Text(if (question.correct.size > 1) "Select all that apply" else "Select one answer")
            question.choices.forEachIndexed { index, choice ->
                Row(Modifier.fillMaxWidth().clickable(enabled = answer == null) {
                    selected = if (question.correct.size == 1) setOf(index) else if (index in selected) selected - index else selected + index
                }.padding(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(index in (answer ?: selected), onCheckedChange = null)
                    Text(choice)
                }
            }
            if (answer == null) {
                Button(enabled = selected.isNotEmpty(), onClick = { onChange(quiz.check(selected)) }) { Text("Check answer") }
                TextButton(onClick = { onChange(quiz.next()) }) { Text("Skip") }
                if (question.hint.isNotBlank()) TextButton(onClick = { showHint = !showHint }) { Text("Hint") }
                if (showHint) Text(question.hint)
            } else {
                Text(if (answer == question.correct) "Correct" else "Incorrect", style = MaterialTheme.typography.titleMedium)
                Text("Correct: ${question.correct.sorted().joinToString { question.choices[it] }}")
                Text(question.explanation)
                Button(onClick = { onChange(quiz.next()) }) { Text("Next question") }
            }
        }
    }
}

@Composable
private fun GuidedAudioPlayer(notes: NoteViewModel, audio: GuidedStudyAudio, onClose: () -> Unit, onMinimize: () -> Unit) {
    val narrator = notes.guidedNarrator
    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row {
            TextButton(onClick = onClose) { Text("Back to guided audio") }
            TextButton(onClick = onMinimize) { Text("Minimize and read notes") }
        }
        Text(audio.title, style = MaterialTheme.typography.headlineSmall)
        Text(narrator.status)
        LinearProgressIndicator(progress = { if (narrator.segments.isEmpty()) 0f else narrator.index.toFloat() / narrator.segments.size }, modifier = Modifier.fillMaxWidth())
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { narrator.seek(narrator.index - 1) }) { Text("Previous paragraph") }
            Button(enabled = narrator.ready, onClick = { if (narrator.playing) narrator.pause() else narrator.play() }) { Text(if (narrator.playing) "Pause" else "Play") }
            OutlinedButton(onClick = { narrator.seek(narrator.index + 1) }) { Text("Next paragraph") }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { listOf(.75f, 1f, 1.25f, 1.5f).forEach { speed ->
            FilterChip(narrator.speed == speed, { narrator.changeSpeed(speed) }, label = { Text("${speed}×") })
        } }
        Text("Uses your installed device voice. Pause resumes from the current paragraph.", style = MaterialTheme.typography.bodySmall)
        GuidedFollowControl(audio, notes.guidedFollowPages, notes::selectGuidedFollowPages)
        SelectionContainer(Modifier.weight(1f).verticalScroll(rememberScrollState())) { Text(audio.script) }
    }
}

@Composable
internal fun GuidedFollowControl(audio: GuidedStudyAudio, enabled: Boolean, onChange: (Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        val linked = audio.pageLinks.any { it != null }
        Switch(enabled && linked, onCheckedChange = onChange, enabled = linked)
        Text(if (linked) "Follow linked source pages automatically" else "No linked source pages for this narration", style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
internal fun StudyDocumentView(document: StudyDocument, onClose: () -> Unit) {
    val context = LocalContext.current
    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = onClose) { Text("Back") }
            Text(document.kind.label, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
            TextButton(onClick = {
                context.getSystemService(android.content.ClipboardManager::class.java)?.setPrimaryClip(
                    android.content.ClipData.newPlainText(document.title, document.text))
            }) { Text("Copy") }
        }
        Text(document.title, style = MaterialTheme.typography.headlineSmall)
        SelectionContainer(Modifier.weight(1f).verticalScroll(rememberScrollState())) { Text(document.text) }
    }
}

@Composable
fun GuidedMiniPlayer(notes: NoteViewModel) {
    val audio = notes.activeGuidedAudio ?: return
    val narrator = notes.guidedNarrator
    GuidedMiniPlayerControls(audio.title, narrator.status, narrator.playing, narrator.ready,
        { if (narrator.playing) narrator.pause() else narrator.play() }, notes::expandGuidedAudio, notes::stopGuidedAudio)
}

@Composable
internal fun GuidedMiniPlayerControls(title: String, status: String, playing: Boolean, ready: Boolean,
    onPlayPause: () -> Unit, onExpand: () -> Unit, onStop: () -> Unit) {
    Surface(color = MaterialTheme.colorScheme.secondaryContainer) {
        Row(Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 12.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(title, maxLines = 1, style = MaterialTheme.typography.titleSmall)
                Text(status, maxLines = 1, style = MaterialTheme.typography.bodySmall)
            }
            TextButton(onClick = onPlayPause, enabled = ready) { Text(if (playing) "Pause" else "Play") }
            TextButton(onClick = onExpand) { Text("Expand") }
            TextButton(onClick = onStop) { Text("Stop") }
        }
    }
}
