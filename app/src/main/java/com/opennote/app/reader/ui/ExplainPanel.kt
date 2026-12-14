package com.opennote.app.reader.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import com.opennote.app.reader.article.ChatTurn
import com.opennote.app.reader.article.ClaudeApi
import com.opennote.app.reader.article.ExplainPrompt
import com.opennote.app.reader.article.splitMath
import com.opennote.app.reader.core.Strings
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Something to explain: a cropped PDF region or an EPUB picture. [loadImage] returns the picture
 * bytes and their media type; [loadContext] the surrounding text.
 */
class ExplainRequest(
    val label: String,
    /** How the picture is described to Claude (in English). */
    val kindForPrompt: String,
    val documentTitle: String,
    /** Where it is, in English for Claude: "page 5", "chapter 3". */
    val location: String,
    val loadImage: suspend () -> Pair<ByteArray, String>,
    val loadContext: suspend () -> String,
)

private class Message(val fromUser: Boolean, text: String) {
    var text by mutableStateOf(text)
}

@Composable
fun ExplainPanel(state: AppState, request: ExplainRequest, modifier: Modifier, onClose: () -> Unit) {
    val scope = rememberCoroutineScope()
    val platform = state.platform
    val messages = remember(request) { mutableStateListOf<Message>() }
    val turns = remember(request) { ArrayList<ChatTurn>() }
    var image by remember(request) { mutableStateOf<Pair<ByteArray, String>?>(null) }
    var context by remember(request) { mutableStateOf("") }
    var running by remember(request) { mutableStateOf(false) }
    var job by remember(request) { mutableStateOf<Job?>(null) }
    var cancelled by remember(request) { mutableStateOf(false) }
    var error by remember(request) { mutableStateOf<String?>(null) }
    var question by remember(request) { mutableStateOf("") }
    val listState = rememberLazyListState()
    val apiKey = remember(request) { platform.secrets.get(CLAUDE_KEY) }

    fun ask(userText: String?) {
        val key = apiKey ?: return
        job = scope.launch {
            running = true
            cancelled = false
            error = null
            try {
                if (image == null) {
                    image = withContext(Dispatchers.IO) { request.loadImage() }
                    context = withContext(Dispatchers.IO) { runCatching { request.loadContext() }.getOrDefault("") }
                }
                val (bytes, type) = image!!
                if (bytes.size > 5_000_000) {
                    error = Strings.imageTooLarge
                    return@launch
                }
                if (turns.isEmpty()) {
                    turns += ChatTurn(true, ExplainPrompt.firstQuestion(request.kindForPrompt, request.documentTitle,
                        request.location, context, userText), bytes, type)
                } else {
                    turns += ChatTurn(true, userText.orEmpty())
                }
                if (userText != null) messages += Message(true, userText)
                val answer = Message(false, "")
                messages += answer
                val full = withContext(Dispatchers.IO) {
                    ClaudeApi.stream(
                        apiKey = key,
                        model = state.settings.claudeModel,
                        system = ExplainPrompt.system(state.settings.answerTurkish),
                        turns = turns,
                        isCancelled = { cancelled },
                    ) { piece -> answer.text += piece }
                }
                turns += ChatTurn(false, full.ifBlank { "…" })
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // Forget the unanswered question so the conversation stays valid.
                if (turns.isNotEmpty() && turns.last().fromUser) turns.removeAt(turns.size - 1)
                if (messages.lastOrNull()?.let { !it.fromUser && it.text.isEmpty() } == true) messages.removeAt(messages.size - 1)
                error = e.message ?: e::class.simpleName
            } finally {
                running = false
            }
        }
    }

    LaunchedEffect(request) { if (apiKey != null) ask(null) }
    LaunchedEffect(messages.size, messages.lastOrNull()?.text?.length) {
        if (messages.isNotEmpty()) listState.scrollToItem(messages.size)
    }

    Surface(modifier = modifier, color = MaterialTheme.colorScheme.surfaceContainerLow, shadowElevation = 8.dp) {
        Column(Modifier.fillMaxSize().navigationBarsPadding().imePadding()) {
            Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp, top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(AppIcons.Sparkle, null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.primary)
                Spacer(Modifier.width(8.dp))
                Text(request.label, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (running) TextButton(onClick = { cancelled = true; job?.cancel() }) { Text(Strings.stop) }
                IconButton(onClick = {
                    cancelled = true
                    job?.cancel()
                    onClose()
                }) { Icon(AppIcons.Close, Strings.close) }
            }
            HorizontalDivider()
            if (apiKey == null) {
                Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(Strings.needKey)
                    Button(onClick = { onClose(); state.screen = Screen.Settings }) { Text(Strings.openSettings) }
                }
                return@Column
            }
            LazyColumn(
                state = listState,
                modifier = Modifier.weight(1f).fillMaxWidth(),
                contentPadding = androidx.compose.foundation.layout.PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                item {
                    val bitmap by produceState<ImageBitmap?>(null, image) {
                        value = image?.first?.let { bytes -> withContext(Dispatchers.Default) { platform.decodeImage(bytes) } }
                    }
                    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                        val shown = bitmap
                        if (shown != null) {
                            Image(
                                shown, null,
                                Modifier.widthIn(max = 420.dp).heightIn(max = 220.dp)
                                    .background(androidx.compose.ui.graphics.Color.White, RoundedCornerShape(6.dp)).padding(4.dp),
                                contentScale = ContentScale.Fit,
                            )
                        } else if (image == null && running) {
                            Text(Strings.analyzing, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
                itemsIndexed(messages) { _, message ->
                    if (message.fromUser) {
                        Surface(color = MaterialTheme.colorScheme.secondaryContainer, shape = RoundedCornerShape(12.dp)) {
                            Text(message.text, Modifier.padding(horizontal = 12.dp, vertical = 8.dp))
                        }
                    } else if (message.text.isEmpty()) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                            Spacer(Modifier.width(10.dp))
                            Text(Strings.thinking, style = MaterialTheme.typography.bodySmall)
                        }
                    } else {
                        RichAnswer(message.text, state)
                    }
                }
                error?.let { item { Text(it, color = MaterialTheme.colorScheme.error) } }
            }
            HorizontalDivider()
            Row(Modifier.fillMaxWidth().padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    value = question,
                    onValueChange = { question = it },
                    modifier = Modifier.weight(1f),
                    placeholder = { Text(Strings.askMore) },
                    maxLines = 4,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                    keyboardActions = KeyboardActions(onSend = {
                        if (question.isNotBlank() && !running) { ask(question.trim()); question = "" }
                    }),
                )
                IconButton(
                    onClick = { ask(question.trim()); question = "" },
                    enabled = question.isNotBlank() && !running,
                ) { Icon(AppIcons.Send, Strings.askMore) }
            }
        }
    }
}

/** Shows Claude's answer: paragraphs, "- " bullets, **bold**, `code` and $$…$$ formulas typeset with LaTeX. */
@Composable
fun RichAnswer(text: String, state: AppState) {
    val parts = remember(text) { splitMath(text) }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        for ((isMath, part) in parts) {
            if (isMath) {
                FormulaImage(part, state)
            } else {
                for (paragraph in part.split(Regex("\n{2,}"))) {
                    if (paragraph.isBlank()) continue
                    for (line in paragraph.trim().lines()) {
                        val trimmed = line.trimStart()
                        val bullet = trimmed.startsWith("- ") || trimmed.startsWith("• ") || trimmed.startsWith("* ")
                        val body = if (bullet) trimmed.substring(2) else line
                        Row {
                            if (bullet) Text("•  ", style = MaterialTheme.typography.bodyLarge)
                            Text(inlineMarkdown(body), style = MaterialTheme.typography.bodyLarge)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun FormulaImage(latex: String, state: AppState) {
    val density = LocalDensity.current
    val color = MaterialTheme.colorScheme.onSurface.toArgb()
    val sizePx = with(density) { MaterialTheme.typography.bodyLarge.fontSize.toPx() } * 1.15f
    val bitmap by produceState<ImageBitmap?>(null, latex, color) {
        value = withContext(Dispatchers.Default) { state.platform.renderLatex(latex, sizePx, color) }
    }
    val image = bitmap
    Box(Modifier.fillMaxWidth().padding(vertical = 4.dp), contentAlignment = Alignment.Center) {
        if (image != null) {
            Image(
                image, latex,
                Modifier.widthIn(max = with(density) { image.width.toDp() }),
                contentScale = ContentScale.Fit,
            )
        } else {
            Text(latex, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodyMedium)
        }
    }
}

private fun inlineMarkdown(text: String): AnnotatedString = buildAnnotatedString {
    val pattern = Regex("""\*\*(.+?)\*\*|`([^`]+)`|\$([^$\n]+)\$""")
    var index = 0
    for (match in pattern.findAll(text)) {
        append(text.substring(index, match.range.first))
        when {
            match.groups[1] != null -> withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { append(match.groups[1]!!.value) }
            match.groups[2] != null -> withStyle(SpanStyle(fontFamily = FontFamily.Monospace)) { append(match.groups[2]!!.value) }
            // Single-$ inline LaTeX (should be rare given the instructions): show it plainly in italics.
            else -> withStyle(SpanStyle(fontStyle = androidx.compose.ui.text.font.FontStyle.Italic)) { append(match.groups[3]!!.value) }
        }
        index = match.range.last + 1
    }
    append(text.substring(index))
}
