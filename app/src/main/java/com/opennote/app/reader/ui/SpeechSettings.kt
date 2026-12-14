@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)

package com.opennote.app.reader.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.opennote.app.reader.core.Strings
import com.opennote.app.reader.speech.CloudVoice
import com.opennote.app.reader.speech.TtsServer
import com.opennote.app.reader.platform.TtsEngineInfo
import com.opennote.app.reader.platform.VoiceInfo
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import java.util.Locale

/** Voice engine, voice, speed, Kokoro download, try/compare, and the pronunciation list. */
@Composable
fun SpeechSettingsSection(state: AppState) {
    val scope = rememberCoroutineScope()
    val speech = state.platform.speech
    val settings = state.settings
    var engines by remember { mutableStateOf<List<TtsEngineInfo>?>(null) }
    var voices by remember { mutableStateOf<List<VoiceInfo>?>(null) }
    var kokoroInstalled by remember { mutableStateOf(speech.kokoroInstalled()) }
    var nanoInstalled by remember { mutableStateOf(speech.nanoInstalled()) }
    val nanoSelected = settings.speechEngine == "chatterbox"
    val serverSelected = settings.speechEngine == "server"
    val cloudSelected = settings.speechEngine == "cloud"
    val modelInstalled = when {
        serverSelected || cloudSelected -> true
        nanoSelected -> nanoInstalled
        else -> kokoroInstalled
    }
    var downloadProgress by remember { mutableStateOf<Float?>(null) }
    var downloadCancelled by remember { mutableStateOf(false) }
    var sampleJob by remember { mutableStateOf<Job?>(null) }
    val tester = remember { ReadAloudController(state, scope) }
    DisposableEffect(Unit) { onDispose { tester.close() } }

    LaunchedEffect(Unit) { engines = runCatching { speech.systemEngines() }.getOrDefault(emptyList()) }
    LaunchedEffect(settings.systemEngine) {
        voices = null
        voices = runCatching { speech.systemVoices(settings.systemEngine) }.getOrDefault(emptyList())
    }

    fun sample(choices: List<String>) {
        val previous = sampleJob
        previous?.cancel()
        sampleJob = scope.launch {
            previous?.join()
            try {
                val selected = state.settings
                val text = state.normalizer().normalize(Strings.sampleSentence)
                for (engine in choices) tester.sample(text, selected.copy(speechEngine = engine))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                state.message = "${Strings.readAloudError} ${e.message}"
            }
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(Strings.speechSection, style = MaterialTheme.typography.titleMedium)
        Text(Strings.voiceEngine, style = MaterialTheme.typography.labelLarge)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(settings.speechEngine == "system", { state.updateSettings { it.copy(speechEngine = "system") } },
                enabled = downloadProgress == null, label = { Text(Strings.systemVoices) })
            FilterChip(settings.speechEngine == "kokoro", { state.updateSettings { it.copy(speechEngine = "kokoro") } },
                enabled = downloadProgress == null, label = { Text("Kokoro") })
            FilterChip(nanoSelected, { state.updateSettings { it.copy(speechEngine = "chatterbox") } },
                enabled = downloadProgress == null, label = { Text("Chatterbox Nano") })
            FilterChip(serverSelected, { state.updateSettings { it.copy(speechEngine = "server") } },
                enabled = downloadProgress == null, label = { Text(Strings.serverVoice) })
            FilterChip(cloudSelected, { state.updateSettings { it.copy(speechEngine = "cloud") } },
                enabled = downloadProgress == null, label = { Text(Strings.cloudVoice) })
        }

        if (settings.speechEngine == "system") {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                // Naming the default engine shows which voice "default" really means on this device.
                val defaultLabel = engines.orEmpty().firstOrNull { it.isDefault }?.label
                FilterChip(settings.systemEngine.isEmpty(), { state.updateSettings { it.copy(systemEngine = "", systemVoice = "") } },
                    label = { Text(defaultLabel?.let { Strings.engineDefaultIs(it) } ?: Strings.engineDefault) })
                engines.orEmpty().forEach { engine ->
                    FilterChip(settings.systemEngine == engine.packageName,
                        { state.updateSettings { it.copy(systemEngine = engine.packageName, systemVoice = "") } },
                        label = { Text(engine.label) })
                }
            }
            Text(Strings.voice, style = MaterialTheme.typography.labelLarge)
            val list = voices
            if (list == null) {
                Text(Strings.loadingVoices, style = MaterialTheme.typography.bodySmall)
            } else {
                LazyColumn(Modifier.fillMaxWidth().heightIn(max = 280.dp)) {
                    item { VoiceRow(Strings.voiceDefault, settings.systemVoice.isEmpty()) { state.updateSettings { it.copy(systemVoice = "") } } }
                    items(list, key = { it.id }) { voice ->
                        VoiceRow(voice.label, settings.systemVoice == voice.id) { state.updateSettings { it.copy(systemVoice = voice.id) } }
                    }
                }
            }
        } else if (serverSelected) {
            Text(Strings.serverHint, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            ServerFields(state)
        } else if (cloudSelected) {
            CloudFields(state)
        } else {
            if (!nanoSelected && !speech.kokoroSupported) {
                Text(Strings.kokoroRequiresPie, style = MaterialTheme.typography.bodySmall)
            } else if (!modelInstalled) {
                val downloadLabel = if (nanoSelected) Strings.nanoDownload else Strings.kokoroDownload
                val size = if (nanoSelected) speech.nanoDownloadSize else speech.kokoroDownloadSize
                Text(if (nanoSelected) Strings.nanoHelp else Strings.kokoroHelp, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                val progress = downloadProgress
                if (progress == null) {
                    Button(onClick = {
                        downloadCancelled = false
                        downloadProgress = 0f
                        scope.launch {
                            try {
                                val report = { done: Long, total: Long -> downloadProgress = (done.toFloat() / total).coerceIn(0f, 1f) }
                                if (nanoSelected) {
                                    speech.downloadNano(report) { downloadCancelled }
                                    nanoInstalled = speech.nanoInstalled()
                                } else {
                                    speech.downloadKokoro(report) { downloadCancelled }
                                    kokoroInstalled = speech.kokoroInstalled()
                                }
                            } catch (e: CancellationException) {
                                throw e
                            } catch (e: InterruptedException) {
                                // cancelled by the user
                            } catch (e: Exception) {
                                state.message = "$downloadLabel: ${e.message}"
                            } finally {
                                downloadProgress = null
                            }
                        }
                    }) { Text("$downloadLabel (~${size / (1024 * 1024)} MB)") }
                } else {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        LinearProgressIndicator(progress = { progress }, modifier = Modifier.weight(1f))
                        Text(Strings.percent((progress * 100).toInt()))
                        TextButton(onClick = { downloadCancelled = true }) { Text(Strings.cancel) }
                    }
                }
            } else if (nanoSelected) {
                Text(Strings.nanoReady, color = MaterialTheme.colorScheme.primary)
            } else {
                Text("✓ ${Strings.kokoroReady}", color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelLarge)
                Text(Strings.voice, style = MaterialTheme.typography.labelLarge)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    speech.kokoroVoices.forEach { voice ->
                        FilterChip(settings.kokoroVoice == voice.id, { state.updateSettings { it.copy(kokoroVoice = voice.id) } },
                            label = { Text(voice.label) })
                    }
                }
            }
        }

        Text("${Strings.speed}: ${String.format(Locale.ROOT, "%.2f", settings.speechRate)}×", style = MaterialTheme.typography.labelLarge)
        Slider(settings.speechRate, { v -> state.updateSettings { it.copy(speechRate = (v * 20).toInt() / 20f) } }, valueRange = 0.6f..2.0f)

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Button(onClick = { sample(listOf(settings.speechEngine)) },
                enabled = settings.speechEngine == "system" || modelInstalled) { Text(Strings.tryVoice) }
            // The same sentence with each voice in turn: tablet voices, the downloaded models, and the
            // selected online voice (server or DeepInfra) last.
            val choices = buildList {
                add("system")
                if (kokoroInstalled) add("kokoro")
                if (nanoInstalled) add("chatterbox")
                if (serverSelected || cloudSelected) add(settings.speechEngine)
            }
            if (choices.size > 1) {
                OutlinedButton(onClick = { sample(choices) }) { Text(Strings.compareVoices) }
            }
        }
        Text(Strings.sampleSentence, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

        // How the last reading went on this tablet: whether the voice keeps up, and the waits.
        state.readingStats?.takeIf { it.sentences > 0 }?.let { stats ->
            val engineName = when (stats.engine) {
                "chatterbox" -> "Chatterbox Nano"
                "server" -> Strings.serverVoice
                "cloud" -> CloudVoice.model(settings.cloudModel).label
                "kokoro" -> "Kokoro"
                else -> Strings.systemVoices
            }
            Text(Strings.readingStatsTitle, style = MaterialTheme.typography.labelLarge)
            Text(
                Strings.readingStats(engineName, stats.sentences, stats.startSeconds, stats.ratio, stats.waits, stats.waitSeconds, stats.longestWait),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        Text(Strings.aiSpeechTitle, style = MaterialTheme.typography.labelLarge)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(!settings.aiSpeech, { state.updateSettings { it.copy(aiSpeech = false) } }, label = { Text(Strings.aiSpeechRules) })
            FilterChip(settings.aiSpeech, { state.updateSettings { it.copy(aiSpeech = true) } }, label = { Text(Strings.aiSpeechClaude) })
        }
        Text(Strings.aiSpeechHint, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        val hasKey = remember(settings.aiSpeech) { !state.platform.secrets.get(CLAUDE_KEY).isNullOrBlank() }
        if (settings.aiSpeech && !hasKey) {
            Text(Strings.aiSpeechNeedsKey, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
        }
        TextButton(onClick = { state.screen = Screen.Pronunciations }) { Text(Strings.pronunciations + " ›") }
        HorizontalDivider()
    }
}

@Composable
private fun VoiceRow(label: String, selected: Boolean, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
        RadioButton(selected = selected, onClick = onClick)
        Text(label, style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
fun PronunciationScreen(state: AppState) {
    var written by remember { mutableStateOf("") }
    var spoken by remember { mutableStateOf("") }
    state.platform.BackHandler(enabled = true) { state.screen = Screen.Settings }
    Scaffold(
        topBar = {
            TopAppBar(
                navigationIcon = { IconButton(onClick = { state.screen = Screen.Settings }) { Icon(AppIcons.Back, Strings.back) } },
                title = { Text(Strings.pronunciations) },
            )
        },
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.TopCenter) {
            Column(
                Modifier.widthIn(max = 720.dp).fillMaxWidth().verticalScroll(rememberScrollState()).padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(Strings.pronunciationsHelp, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(written, { written = it }, Modifier.weight(1f), singleLine = true, label = { Text(Strings.term) })
                    OutlinedTextField(spoken, { spoken = it }, Modifier.weight(1f), singleLine = true, label = { Text(Strings.spokenAs) })
                    Button(onClick = {
                        state.updatePronunciations(LinkedHashMap(state.pronunciations).apply { put(written.trim(), spoken.trim()) })
                        written = ""
                        spoken = ""
                    }, enabled = written.isNotBlank() && spoken.isNotBlank()) { Text(Strings.add) }
                }
                HorizontalDivider()
                state.pronunciations.forEach { (term, said) ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(term, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
                        Text("→ $said", Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
                        IconButton(onClick = {
                            state.updatePronunciations(LinkedHashMap(state.pronunciations).apply { remove(term) })
                        }) { Icon(AppIcons.Delete, Strings.delete) }
                    }
                }
            }
        }
    }
}

/** Address and key of a fixed speech server (Modal), kept in the encrypted secret store. */
@Composable
private fun ServerFields(state: AppState) {
    val secrets = state.platform.secrets
    var saved by remember { mutableStateOf(secrets.get(TtsServer.URL_SECRET)?.takeIf { it.isNotBlank() }) }
    var address by remember { mutableStateOf(saved.orEmpty()) }
    var key by remember { mutableStateOf("") }
    Text(
        saved?.let { "✓ ${Strings.serverSaved}: $it" } ?: Strings.serverColab,
        color = if (saved != null) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
        style = MaterialTheme.typography.labelLarge,
    )
    OutlinedTextField(
        value = address,
        onValueChange = { address = it.trim() },
        modifier = Modifier.fillMaxWidth(),
        singleLine = true,
        label = { Text(Strings.serverAddress) },
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
    )
    OutlinedTextField(
        value = key,
        onValueChange = { key = it.trim() },
        modifier = Modifier.fillMaxWidth(),
        singleLine = true,
        label = { Text(Strings.serverKey) },
        visualTransformation = PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
    )
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        // The key field starts empty; leaving it empty keeps the key already saved.
        val newKey = key.ifEmpty { secrets.get(TtsServer.KEY_SECRET).orEmpty() }
        Button(
            onClick = {
                secrets.put(TtsServer.URL_SECRET, address.trimEnd('/'))
                secrets.put(TtsServer.KEY_SECRET, newKey)
                key = ""
                saved = address.trimEnd('/')
            },
            enabled = TtsServer.manual(address, newKey) != null,
        ) { Text(Strings.save) }
        if (saved != null) {
            TextButton(onClick = {
                secrets.put(TtsServer.URL_SECRET, null)
                secrets.put(TtsServer.KEY_SECRET, null)
                saved = null
                address = ""
                key = ""
            }) { Text(Strings.delete) }
        }
    }
}

/** DeepInfra: model, voice and the user's API key (kept in the encrypted secret store). */
@Composable
private fun CloudFields(state: AppState) {
    val settings = state.settings
    val secrets = state.platform.secrets
    var hasKey by remember { mutableStateOf(!secrets.get(CloudVoice.KEY_SECRET).isNullOrBlank()) }
    var key by remember { mutableStateOf("") }
    val model = CloudVoice.model(settings.cloudModel)
    Text(Strings.cloudHint, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        CloudVoice.MODELS.forEach { option ->
            val price = if (option.dollarsPerMillion == 0.0) Strings.cloudFree else Strings.cloudPerMillion
            FilterChip(option.id == model.id, { state.updateSettings { it.copy(cloudModel = option.id) } },
                label = { Text("${option.label} · $price") })
        }
    }
    if (model.voices.isNotEmpty()) {
        Text(Strings.voice, style = MaterialTheme.typography.labelLarge)
        val chosen = CloudVoice.voice(model, settings.cloudVoice)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            model.voices.forEach { voice ->
                FilterChip(voice == chosen, { state.updateSettings { it.copy(cloudVoice = voice) } }, label = { Text(voice) })
            }
        }
    }
    Text(
        if (hasKey) "✓ ${Strings.cloudKeySaved}" else Strings.cloudKeyMissing,
        color = if (hasKey) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
        style = MaterialTheme.typography.labelLarge,
    )
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(
            value = key,
            onValueChange = { key = it.trim() },
            modifier = Modifier.weight(1f),
            singleLine = true,
            label = { Text(Strings.cloudKey) },
            visualTransformation = PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
        )
        Button(onClick = {
            secrets.put(CloudVoice.KEY_SECRET, key)
            key = ""
            hasKey = !secrets.get(CloudVoice.KEY_SECRET).isNullOrBlank()
        }, enabled = key.length >= 16) { Text(Strings.save) }
        if (hasKey) {
            TextButton(onClick = {
                secrets.put(CloudVoice.KEY_SECRET, null)
                hasKey = false
            }) { Text(Strings.delete) }
        }
    }
}
