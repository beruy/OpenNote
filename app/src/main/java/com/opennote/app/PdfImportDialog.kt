package com.opennote.app

import android.net.Uri
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

data class PdfImportRequest(val uri: Uri,val pageCount: Int,val name: String,
    val destinationBookId: String? = null,val insertPosition: Int? = null,
    /** Folder for a new notebook ("" for Home). */
    val folder: String = "", val documentId: String? = null)

@Composable
fun PdfPageRangeDialog(pageCount: Int,maximumPages: Int,destination: String,onDismiss: () -> Unit,
    title: String = "Import PDF pages", confirmLabel: String = "Import pages",
    note: String = "Pages keep their size and orientation. Your writing is saved over the original PDF.",
    initialRange: String? = null,
    onImport: (List<Int>) -> Unit) {
    var range by rememberSaveable { mutableStateOf(initialRange ?: "1-${minOf(pageCount,maximumPages).coerceAtLeast(1)}") }
    val pages = remember(range,pageCount) { parsePageRange(range,pageCount) }
    val valid = pages != null && pages.size in 1..maximumPages
    AlertDialog(onDismissRequest = onDismiss,title = { Text(title) },text = {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(if (pageCount == 1) "1 source page" else "$pageCount source pages")
            Text(destination,style = MaterialTheme.typography.bodySmall)
            OutlinedTextField(range,{ range = it.take(5000) },label = { Text("Pages") },singleLine = true,
                modifier = Modifier.fillMaxWidth(),isError = !valid,
                supportingText = { Text("Example: 1-3, 5. Up to $maximumPages pages.") })
            Text("${pages?.size ?: 0} pages selected",style = MaterialTheme.typography.labelLarge)
            Text(note,
                style = MaterialTheme.typography.bodySmall)
        }
    },confirmButton = { TextButton(enabled = valid,onClick = { pages?.let(onImport) }) { Text(confirmLabel) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } })
}
