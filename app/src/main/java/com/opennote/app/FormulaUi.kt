package com.opennote.app

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.unit.dp

/** The one-time model download prompt and the LaTeX editor for typeset formulas. */
@Composable
internal fun FormulaDialogs(notes: NoteViewModel) {
    if (notes.formulaDownloadPrompt) AlertDialog(onDismissRequest = notes::dismissFormulaDownload,
        title = { Text("Download formula recognition?") },
        text = {
            Text("Formula recognition runs on this tablet. It needs a one-time download of about " +
                "${FormulaRecognizer.DOWNLOAD_MB} MB from Hugging Face; after that it works offline.")
        },
        confirmButton = { TextButton(onClick = { notes.convertSelectionToFormula(downloadConfirmed = true) }) { Text("Download") } },
        dismissButton = { TextButton(onClick = notes::dismissFormulaDownload) { Text("Cancel") } })
    notes.formulaEditing?.let { index ->
        val original = notes.document.strokes.getOrNull(index)?.formulaLatex ?: return@let
        FormulaEditDialog(original, onDismiss = notes::dismissFormulaEdit) { notes.editFormula(index, it) }
    }
}

@Composable
private fun FormulaEditDialog(original: String, onDismiss: () -> Unit, onSave: (String) -> Unit) {
    var latex by remember(original) { mutableStateOf(original) }
    val preview = remember(latex) { typesetFormula(latex, 0xFF18243B.toInt(), 56f) }
    AlertDialog(onDismissRequest = onDismiss, title = { Text("Edit formula") },
        text = {
            Column {
                OutlinedTextField(latex, { latex = it.take(2000) }, Modifier.fillMaxWidth(), label = { Text("LaTeX") })
                Spacer(Modifier.height(12.dp))
                if (preview != null) Image(preview.asImageBitmap(), "Formula preview", Modifier.heightIn(max = 140.dp))
                else Text("This LaTeX cannot be typeset.", color = MaterialTheme.colorScheme.error)
            }
        },
        confirmButton = { TextButton(enabled = preview != null, onClick = { onSave(latex) }) { Text("Save") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } })
}
