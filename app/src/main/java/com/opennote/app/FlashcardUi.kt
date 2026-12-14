package com.opennote.app

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties

@Composable
fun FlashcardsDialog(notes: NoteViewModel, onDismiss: () -> Unit) {
    var creating by remember { mutableStateOf(false) }
    var settings by remember { mutableStateOf(false) }
    var selected by remember { mutableStateOf<String?>(null) }
    var editing by remember { mutableStateOf<Pair<String?, StudyCard>?>(null) }
    var deleting by remember { mutableStateOf<StudyDeck?>(null) }
    val decks = notes.flashcardDecks.filter { it.bookId == notes.library.selectedId }
    val deck = decks.find { it.id == selected }
    Dialog(onDismissRequest = { if (!notes.operationBusy) onDismiss() }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize().systemBarsPadding(), color = MaterialTheme.colorScheme.surface) {
            Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Flashcards", Modifier.weight(1f), style = MaterialTheme.typography.headlineSmall)
                    TextButton(onClick = { settings = true }, enabled = !notes.operationBusy) { Text("Claude settings") }
                    TextButton(onClick = onDismiss, enabled = !notes.operationBusy) { Text("Close") }
                }
                if (notes.operationBusy) LinearProgressIndicator(Modifier.fillMaxWidth())
                else notes.operationMessage?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                when {
                    !notes.flashcardsReady -> Text("Loading saved cards…")
                    deck != null -> FlashcardStudy(deck, notes::updateFlashcardDeck, { selected = null }, { editing = deck.id to it },
                        onGenerate = { notes.dismissOperation(); selected = null; creating = true }
                            .takeIf { notes.flashcardDecks.size < MAX_STUDY_DECKS && !notes.operationBusy })
                    creating -> key(notes.library.selectedId) { FlashcardCreation(notes, onBack = { creating = false },
                        onManual = { editing = null to StudyCard("Question", "Answer") },
                        onCreated = { creating = false }) }
                    else -> {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(onClick = { notes.dismissOperation(); creating = true },
                                enabled = notes.flashcardDecks.size < MAX_STUDY_DECKS) { Text("Create flashcards") }
                            OutlinedButton(onClick = { editing = null to StudyCard("Question", "Answer") },
                                enabled = notes.flashcardDecks.size < MAX_STUDY_DECKS) { Text("Add manually") }
                        }
                        if (decks.isEmpty()) Text("Create a deck from your notes with Claude Haiku, or add your own questions and answers.")
                        LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            items(decks, key = { it.id }) { item ->
                                OutlinedCard(onClick = { selected = item.id }) {
                                    Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                                        Column(Modifier.weight(1f)) {
                                            Text(item.title, style = MaterialTheme.typography.titleMedium)
                                            Text("${item.cards.size} cards · ${item.remembered.size} remembered · ${item.learning.size} still learning")
                                        }
                                        TextButton(enabled = item.cards.size < MAX_STUDY_CARDS,
                                            onClick = { editing = item.id to StudyCard("Question", "Answer") }) { Text("Add card") }
                                        TextButton(onClick = { deleting = item }) { Text("Delete") }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
    if (settings) ClaudeSettingsDialog(notes) { settings = false }
    editing?.let { (deckId, initial) ->
        val existing = decks.find { it.id == deckId }?.cards?.any { it.id == initial.id } == true
        var question by remember(initial.id) { mutableStateOf(if (existing) initial.question else "") }
        var answer by remember(initial.id) { mutableStateOf(if (existing) initial.answer else "") }
        AlertDialog(onDismissRequest = { editing = null }, title = { Text("Edit flashcard") }, text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(question, { question = it.take(2000) }, label = { Text("Question") }, minLines = 2)
                OutlinedTextField(answer, { answer = it.take(6000) }, label = { Text("Answer") }, minLines = 3)
            }
        }, confirmButton = { TextButton(enabled = question.isNotBlank() && answer.isNotBlank(), onClick = {
            val card = initial.copy(question = question.trim(), answer = answer.trim())
            val target = decks.find { it.id == deckId }
            if (target == null) notes.createFlashcardDeck("My flashcards", listOf(card))
            else notes.updateFlashcardDeck(target.withCard(card))
            editing = null
        }) { Text("Save") } }, dismissButton = { TextButton(onClick = { editing = null }) { Text("Cancel") } })
    }
    deleting?.let { item -> AlertDialog(onDismissRequest = { deleting = null }, title = { Text("Delete deck?") },
        text = { Text(item.title) }, confirmButton = { TextButton(onClick = { notes.deleteFlashcardDeck(item.id); deleting = null }) { Text("Delete") } },
        dismissButton = { TextButton(onClick = { deleting = null }) { Text("Cancel") } }) }
}

@Composable
private fun FlashcardCreation(notes: NoteViewModel, onBack: () -> Unit, onManual: () -> Unit, onCreated: () -> Unit) {
    var title by remember { mutableStateOf("${notes.library.selected?.name ?: "Notes"} flashcards".take(120)) }
    var count by remember { mutableIntStateOf(10) }
    var difficulty by remember { mutableStateOf("Medium") }
    var language by remember { mutableStateOf("Türkçe") }
    var instructions by remember { mutableStateOf("") }
    var source by remember { mutableStateOf(studyText(listOf(notes.document)).takeIf { it.length <= 40000 }.orEmpty()) }
    var append by remember { mutableStateOf(false) }
    val materials = notes.currentStudyWorkspace?.materials.orEmpty()
    val included = materials.count { it.included }
    fun useSource(read: () -> String) {
        runCatching { combineStudySources(source, read(), append) }
            .onSuccess { source = it; notes.dismissOperation() }
            .onFailure { notes.showMessage(it.message ?: "Could not add this source") }
    }
    val textFile = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) notes.readFlashcardFile(uri) { text -> useSource { text } }
    }
    val initialDeckCount = remember { notes.flashcardDecks.size }
    LaunchedEffect(notes.flashcardDecks.size) { if (notes.flashcardDecks.size > initialDeckCount) onCreated() }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        TextButton(onClick = onBack, enabled = !notes.operationBusy) { Text("Back to decks") }
        OutlinedTextField(title, { title = it.take(120) }, label = { Text("Deck name") }, singleLine = true)
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { useSource { studyText(listOf(notes.document)) } }, enabled = !notes.operationBusy) { Text("Page text") }
            OutlinedButton(onClick = { useSource { studyText(notes.notebook.pages) } }, enabled = !notes.operationBusy) { Text("Notebook text") }
            OutlinedButton(onClick = { notes.readFlashcardPage { text -> useSource { text } } }, enabled = !notes.operationBusy) { Text("Read page (OCR)") }
            OutlinedButton(onClick = { textFile.launch(arrayOf("text/plain", "text/markdown", "text/csv", "application/pdf",
                "application/vnd.openxmlformats-officedocument.presentationml.presentation")) }, enabled = !notes.operationBusy) { Text("PDF / PPTX / Text") }
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), itemVerticalAlignment = Alignment.CenterVertically) {
            OutlinedButton(onClick = { useSource { studyMaterialsText(materials) } }, enabled = !notes.operationBusy && included > 0) {
                Text("Use included sources ($included)")
            }
            FilterChip(append, { append = !append }, label = { Text("Append sources") }, enabled = !notes.operationBusy)
        }
        Text("Included sources can contain saved transcripts, websites and documents from AI study.", style = MaterialTheme.typography.bodySmall)
        OutlinedTextField(source, { source = it.take(40000) }, Modifier.fillMaxWidth().height(230.dp),
            label = { Text("Source text or pasted transcript") }, supportingText = { Text("${source.length}/40000 characters") }, enabled = !notes.operationBusy)
        Text("Number of flashcards")
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) { listOf(5, 10, 20, 50).forEach { number ->
            FilterChip(count == number, { count = number }, label = { Text(number.toString()) })
        } }
        Text("Difficulty")
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) { listOf("Easy", "Medium", "Hard").forEach { item ->
            FilterChip(difficulty == item, { difficulty = item }, label = { Text(item) })
        } }
        Text("Language")
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf("Türkçe", "English").forEach { item ->
                FilterChip(language == item, { language = item }, label = { Text(item) }, enabled = !notes.operationBusy)
            }
        }
        OutlinedTextField(instructions, { instructions = it.take(2000) }, Modifier.fillMaxWidth(), label = { Text("Instructions (optional)") })
        Text("Generate sends the source above to Anthropic. Review generated answers against your notes.", style = MaterialTheme.typography.bodySmall)
        Button(enabled = notes.claudeConfigured && !notes.operationBusy && source.isNotBlank(), onClick = {
            notes.generateFlashcards(title, source, FlashcardOptions(count, difficulty, language, instructions))
        }) { Text("Generate with Claude Haiku") }
        if (!notes.claudeConfigured) Text("Add an Anthropic API key in Claude settings to generate cards.")
        val pairs = remember(source, count) { flashcardsFromPairs(source, count) }
        OutlinedButton(enabled = pairs.isNotEmpty() && !notes.operationBusy, onClick = { notes.createFlashcardDeck(title, pairs) }) {
            Text("Create ${pairs.size} cards from term: definition pairs (offline)")
        }
        TextButton(onClick = onManual, enabled = !notes.operationBusy) { Text("Add a question and answer manually") }
    }
}

@Composable
internal fun FlashcardStudy(deck: StudyDeck, onChange: (StudyDeck) -> Unit, onClose: () -> Unit, onEdit: (StudyCard) -> Unit,
    onGenerate: (() -> Unit)? = null) {
    val card = deck.activeCard
    var revealed by remember(deck.id, deck.position, card?.id, card?.answer) { mutableStateOf(false) }
    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = onClose) { Text("Back to decks") }
            Text(deck.title, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (card != null) TextButton(onClick = { onEdit(card) }) { Text("Edit card") }
        }
        if (card == null) {
            FlashcardResults(deck, onChange, onGenerate)
        } else {
            LinearProgressIndicator(progress = { deck.position.toFloat() / deck.order.size }, modifier = Modifier.fillMaxWidth())
            Text("Card ${deck.position + 1} of ${deck.order.size}")
            OutlinedCard(onClick = { revealed = !revealed }, modifier = Modifier.fillMaxWidth().weight(1f)) {
                Column(Modifier.fillMaxSize().padding(24.dp).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(if (revealed) "Answer" else "Question", style = MaterialTheme.typography.labelLarge)
                    Spacer(Modifier.height(16.dp))
                    Text(if (revealed) card.answer else card.question, style = MaterialTheme.typography.headlineSmall)
                }
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(enabled = deck.position > 0, onClick = { onChange(deck.copy(position = deck.position - 1)) }) { Text("Previous") }
                Button(onClick = { revealed = !revealed }) { Text(if (revealed) "Show question" else "Show answer") }
                TextButton(onClick = { onChange(deck.copy(position = deck.position + 1)) }) { Text("Skip") }
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(enabled = revealed, onClick = { onChange(deck.grade(false)) }) { Text("Still learning") }
                Button(enabled = revealed, onClick = { onChange(deck.grade(true)) }) { Text("Got it") }
            }
        }
    }
}

private enum class CardReviewFilter(val label: String) {
    ALL("All"), REMEMBERED("Got it"), LEARNING("Still learning"), SKIPPED("Skipped");

    fun matches(deck: StudyDeck, card: StudyCard): Boolean = when (this) {
        ALL -> true
        REMEMBERED -> card.id in deck.remembered
        LEARNING -> card.id in deck.learning
        SKIPPED -> card.id !in deck.remembered && card.id !in deck.learning
    }
}

@Composable
private fun FlashcardResults(deck: StudyDeck, onChange: (StudyDeck) -> Unit, onGenerate: (() -> Unit)?) {
    var filter by remember(deck.id) { mutableStateOf(CardReviewFilter.ALL) }
    var expanded by remember(deck.id, filter) { mutableStateOf<String?>(null) }
    val remembered = deck.remembered.size
    val total = deck.cards.size
    LazyColumn(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item {
            OutlinedCard(Modifier.fillMaxWidth()) {
                Row(Modifier.padding(16.dp), horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(84.dp), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator(progress = { remembered.toFloat() / total }, Modifier.fillMaxSize(), strokeWidth = 6.dp)
                        Text("$remembered/$total", style = MaterialTheme.typography.titleLarge)
                    }
                    Column(Modifier.weight(1f)) {
                        Text("Study complete", style = MaterialTheme.typography.titleLarge)
                        Text("$remembered of $total remembered", style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
        }
        item {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { onChange(deck.restart()) }) { Text("Study again") }
                OutlinedButton(enabled = deck.learning.isNotEmpty(), onClick = { onChange(deck.restart(true)) }) { Text("Review still learning") }
                if (onGenerate != null) OutlinedButton(onClick = onGenerate) { Text("Generate new flashcards") }
            }
        }
        item {
            Text("Review your cards", style = MaterialTheme.typography.titleMedium)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                CardReviewFilter.entries.forEach { choice ->
                    val count = deck.cards.count { choice.matches(deck, it) }
                    FilterChip(filter == choice, { filter = choice }, label = { Text("${choice.label} ($count)") })
                }
            }
        }
        val visible = deck.cards.withIndex().filter { filter.matches(deck, it.value) }
        if (visible.isEmpty()) item { Text("No cards in this group.") }
        items(visible, key = { it.value.id }) { (index, card) ->
            val open = expanded == card.id
            val status = CardReviewFilter.entries.drop(1).first { it.matches(deck, card) }
            OutlinedCard(onClick = { expanded = if (open) null else card.id }, modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("Card ${index + 1} · ${status.label}", style = MaterialTheme.typography.labelMedium)
                    Text(card.question, style = MaterialTheme.typography.titleSmall)
                    if (open) {
                        HorizontalDivider(Modifier.padding(vertical = 4.dp))
                        Text("Answer", style = MaterialTheme.typography.labelMedium)
                        Text(card.answer, style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
        }
    }
}

@Composable
internal fun ClaudeSettingsDialog(notes: NoteViewModel, onDismiss: () -> Unit) {
    var key by remember { mutableStateOf("") }
    var model by remember { mutableStateOf(notes.claudeModel) }
    var error by remember { mutableStateOf<String?>(null) }
    val busy = notes.operationBusy
    fun save(apiKey: String?, modelId: String, failure: String) {
        error = null
        notes.configureClaude(apiKey, modelId) { saved ->
            if (saved) onDismiss() else error = failure
        }
    }
    AlertDialog(onDismissRequest = { if (!busy) onDismiss() }, title = { Text("Claude Haiku") }, text = {
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(if (notes.claudeConfigured) "An API key is saved on this device. Leave blank to keep it." else "Enter your Anthropic API key.")
            OutlinedTextField(key, { key = it.trim().take(512) }, label = { Text("API key") }, singleLine = true,
                enabled = !busy, visualTransformation = PasswordVisualTransformation())
            OutlinedTextField(model, { model = it.trim().take(100) }, label = { Text("Haiku model ID") },
                singleLine = true, enabled = !busy)
            Text("The key is encrypted on this device and excluded from notebook exports and sync.", style = MaterialTheme.typography.bodySmall)
            if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            if (notes.claudeConfigured) TextButton(enabled = !busy, onClick = {
                save("", notes.claudeModel, "Could not remove the saved key. Try again.")
            }) { Text("Remove saved key") }
        }
    }, confirmButton = { TextButton(enabled = notes.ready && !busy && model.startsWith("claude-haiku-") &&
        (key.isNotBlank() || notes.claudeConfigured), onClick = {
        if (key.any(Char::isWhitespace)) error = "Remove spaces from the API key."
        else save(key.takeIf { it.isNotBlank() }, model, "Could not save Claude settings. Try again.")
    }) { Text("Save") } }, dismissButton = { TextButton(onClick = onDismiss, enabled = !busy) { Text("Cancel") } })
}
