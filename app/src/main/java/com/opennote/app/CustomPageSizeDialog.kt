package com.opennote.app

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import java.util.Locale

/** Edits a draft only; cancelling never changes the page or its contents. */
@Composable
fun CustomPageSizeDialog(initial: PageSize, onDismiss: () -> Unit, onApply: (PageSize) -> Unit) {
    var draft by remember(initial) { mutableStateOf(initial) }
    var width by remember { mutableStateOf("%.2f".format(Locale.US, initial.widthMm)) }
    var height by remember { mutableStateOf("%.2f".format(Locale.US, initial.heightMm)) }
    var locked by remember { mutableStateOf(false) }
    var valid by remember { mutableStateOf(true) }
    fun edit(text: String, isWidth: Boolean) {
        if (isWidth) width = text.take(10) else height = text.take(10)
        val number = (if (isWidth) width else height).replace(',', '.').toFloatOrNull()
        val next = if (locked) number?.let { resizedPageDimension(draft, it, isWidth, true) }
            else runCatching { PageSize.millimeters(width.replace(',', '.').toFloat(), height.replace(',', '.').toFloat()) }.getOrNull()
        valid = next != null
        if (next != null) {
            draft = next
            if (locked) {
                if (isWidth) height = "%.2f".format(Locale.US, next.heightMm)
                else width = "%.2f".format(Locale.US, next.widthMm)
            }
        }
    }
    AlertDialog(onDismissRequest = onDismiss, title = { Text("Custom page size") }, text = {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(width, { edit(it, true) }, Modifier.weight(1f), label = { Text("Width (mm)") },
                    singleLine = true, isError = !valid, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
                OutlinedTextField(height, { edit(it, false) }, Modifier.weight(1f), label = { Text("Height (mm)") },
                    singleLine = true, isError = !valid, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Keep aspect ratio", Modifier.weight(1f))
                Switch(locked, { locked = it }, enabled = valid)
            }
            TextButton(enabled = valid, onClick = {
                draft = PageSize(draft.height, draft.width)
                width = "%.2f".format(Locale.US, draft.widthMm)
                height = "%.2f".format(Locale.US, draft.heightMm)
            }) { Text("Swap width and height") }
            Text(if (valid) "Contents fit proportionally when applied." else "Each side must be between 21 and 2100 mm.",
                style = MaterialTheme.typography.bodySmall)
        }
    }, confirmButton = { TextButton(enabled = valid, onClick = { onApply(draft) }) { Text("Use size") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } })
}
