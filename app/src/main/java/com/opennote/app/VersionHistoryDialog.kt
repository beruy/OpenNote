package com.opennote.app

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import java.text.DateFormat
import java.util.Date

@Composable
fun VersionHistoryDialog(notes: NoteViewModel, onDismiss: () -> Unit) {
    LaunchedEffect(notes.library.selectedId) { notes.refreshVersions() }
    AlertDialog(onDismissRequest = onDismiss, title = { Text("Recovery points") }, text = {
        Column(Modifier.heightIn(max = 480.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Saved on this device after edits, at most every 15 minutes. Keeps up to 20 per notebook within a shared 256 MB limit. Unchanged pages share storage. Restore opens a new copy.")
            Text("Video files stay on this device; these copies contain their references. Export an OpenNote backup separately for off-device protection.", style = MaterialTheme.typography.bodySmall)
            if (notes.versionWarning != null) Text(notes.versionWarning!!, color = MaterialTheme.colorScheme.error)
            if (notes.versions.isEmpty()) Text("No recovery points yet.")
            notes.versions.forEach { version ->
                HorizontalDivider()
                Text(DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(version.created)))
                Text("Content: ${version.bytes / 1024} KB", style = MaterialTheme.typography.bodySmall)
                TextButton(enabled = !notes.operationBusy, onClick = { notes.restoreVersion(version) }) { Text("Restore as new notebook") }
            }
        }
    }, confirmButton = { TextButton(onClick = onDismiss) { Text("Done") } }, dismissButton = {
        TextButton(enabled = notes.ready && !notes.operationBusy, onClick = notes::createVersion) { Text("Save point now") }
    })
}
