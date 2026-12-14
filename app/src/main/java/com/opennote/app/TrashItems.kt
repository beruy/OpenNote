package com.opennote.app

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

/** Trash actions stay visible in both grid and list views. Destructive actions open a confirmation. */
@Composable
fun TrashItemActions(enabled: Boolean, onRestore: () -> Unit, onDelete: () -> Unit) {
    Column(Modifier.padding(horizontal = 8.dp)) {
        TextButton(enabled = enabled, onClick = onRestore) { AppActionLabel(AppIcon.RESTORE, "Restore") }
        TextButton(enabled = enabled, onClick = onDelete) { AppActionLabel(AppIcon.TRASH, "Delete permanently") }
    }
}

@Composable
fun TrashedFolderCard(folder: FolderInfo, count: Int, enabled: Boolean, onRestore: () -> Unit, onDelete: () -> Unit) {
    OutlinedCard {
        Column(Modifier.padding(16.dp)) {
            AppActionLabel(AppIcon.FOLDER, folder.name)
            Text("Folder · $count notebooks", style = MaterialTheme.typography.bodySmall)
            TrashItemActions(enabled, onRestore, onDelete)
        }
    }
}

@Composable
fun TrashConfirmationDialog(title: String, message: String, enabled: Boolean, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(onDismissRequest = onDismiss, title = { Text(title) }, text = { Text(message) },
        confirmButton = { TextButton(enabled = enabled, onClick = onConfirm) { Text("Delete permanently") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } })
}
