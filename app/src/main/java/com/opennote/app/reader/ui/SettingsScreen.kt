@file:OptIn(ExperimentalMaterial3Api::class)

package com.opennote.app.reader.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.opennote.app.reader.article.ClaudeModel
import com.opennote.app.reader.core.Strings

const val CLAUDE_KEY = "claude-api-key"

@Composable
fun SettingsScreen(state: AppState) {
    val secrets = state.platform.secrets
    var hasKey by remember { mutableStateOf(!secrets.get(CLAUDE_KEY).isNullOrBlank()) }
    var keyText by remember { mutableStateOf("") }
    val settings = state.settings

    state.platform.BackHandler(enabled = true) { state.leaveSettings() }

    Scaffold(
        topBar = {
            TopAppBar(
                navigationIcon = { IconButton(onClick = { state.leaveSettings() }) { Icon(AppIcons.Back, Strings.back) } },
                title = { Text(Strings.settings) },
            )
        },
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.TopCenter) {
            Column(
                Modifier.widthIn(max = 720.dp).fillMaxWidth().verticalScroll(rememberScrollState()).padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Text(Strings.claudeSection, style = MaterialTheme.typography.titleMedium)
                Text(Strings.apiKeyHelp, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(
                    if (hasKey) "✓ ${Strings.apiKeySaved}" else Strings.apiKeyMissing,
                    color = if (hasKey) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.labelLarge,
                )
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = keyText,
                        onValueChange = { keyText = it.trim() },
                        modifier = Modifier.weight(1f),
                        singleLine = true,
                        label = { Text(Strings.apiKey) },
                        placeholder = { Text("sk-ant-…") },
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    )
                    Button(onClick = {
                        runCatching { secrets.put(CLAUDE_KEY, keyText) }
                            .onFailure { state.message = it.message ?: it::class.simpleName }
                        keyText = ""
                        hasKey = !secrets.get(CLAUDE_KEY).isNullOrBlank()
                    }, enabled = keyText.length > 20) { Text(Strings.save) }
                    if (hasKey) {
                        TextButton(onClick = {
                            secrets.put(CLAUDE_KEY, null)
                            hasKey = false
                        }) { Text(Strings.delete) }
                    }
                }
                Text(Strings.model, style = MaterialTheme.typography.labelLarge)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ClaudeModel.entries.forEach { model ->
                        FilterChip(
                            selected = settings.claudeModel == model.id,
                            onClick = { state.updateSettings { it.copy(claudeModel = model.id) } },
                            label = { Text(model.label) },
                        )
                    }
                }
                Text(Strings.modelHint, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(Strings.answerLanguage, style = MaterialTheme.typography.labelLarge)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(settings.answerTurkish, { state.updateSettings { it.copy(answerTurkish = true) } }, label = { Text(Strings.turkish) })
                    FilterChip(!settings.answerTurkish, { state.updateSettings { it.copy(answerTurkish = false) } }, label = { Text(Strings.english) })
                }
                HorizontalDivider()
                SpeechSettingsSection(state)
            }
        }
    }
}
