package com.opennote.app

import android.net.Uri

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

class FileActions(val importPdf: () -> Unit, val importImage: () -> Unit,
    val restore: () -> Unit, val record: () -> Unit, val export: (String) -> Unit, val importPdfHere: () -> Unit = importPdf,
    /** Asks where to save, then exports as chosen in the export window. */
    val exportWith: (ExportOptions) -> Unit = {}, val importAudio: () -> Unit = {},
    val importImages: (String) -> Unit = {}, val scanDocument: (String) -> Unit = {},
    val takePhoto: (String) -> Unit = {},
    /** Import a PDF or Office file as a new notebook in the given folder ("" for Home). */
    val importPdfInFolder: (String) -> Unit = { importPdf() },
    /** Choose a PDF or Office file and place some of its pages on the open page as pictures. */
    val placeDocumentPages: () -> Unit = {},
    /** Choose a PDF or Office file and put a card for it on the open page. */
    val attachDocument: () -> Unit = {})
val LocalFileActions = staticCompositionLocalOf<FileActions> { error("File actions missing") }

@Composable
fun WithFileActions(notes: NoteViewModel, content: @Composable () -> Unit) {
    var imageFolder by rememberSaveable { mutableStateOf("") }
    var photoFolder by rememberSaveable { mutableStateOf("") }
    var photoUri by rememberSaveable { mutableStateOf<Uri?>(null) }
    val camera = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { saved ->
        photoUri?.takeIf { saved }?.let { notes.importImageNotebook(listOf(it), photoFolder) }
        photoUri = null
    }
    val images = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) notes.importImageNotebook(uris, imageFolder)
    }
    val scan = rememberDocumentScanner({ uris, folder -> notes.importImageNotebook(uris, folder, true) }, notes::showMessage)
    var pdfDestination by rememberSaveable { mutableStateOf<String?>(null) }
    var pdfFolder by rememberSaveable { mutableStateOf("") }
    var pdfInsertPosition by rememberSaveable { mutableStateOf<Int?>(null) }
    var pendingDocument by rememberSaveable { mutableStateOf<Uri?>(null) }
    val pdf = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        pendingDocument = uri
    }
    // In-page documents: the picked file's type decides how it is read.
    val context = androidx.compose.ui.platform.LocalContext.current
    fun documentKind(uri: Uri): ExternalContentKind {
        val name = runCatching { context.contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { if (it.moveToFirst()) it.getString(0) else null } }.getOrNull().orEmpty()
        return externalContentKind(runCatching { context.contentResolver.getType(uri) }.getOrNull(), name)
    }
    val placeDocument = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) when (documentKind(uri)) {
            ExternalContentKind.PDF -> notes.inspectForPlacement(uri, true)
            ExternalContentKind.OFFICE -> notes.inspectForPlacement(uri, false)
            else -> notes.showMessage("Choose a PDF, Word, Excel, PowerPoint or OpenDocument file.")
        }
    }
    val attachDocument = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) when (documentKind(uri)) {
            ExternalContentKind.PDF -> notes.attachDocument(uri, true)
            ExternalContentKind.OFFICE -> notes.attachDocument(uri, false)
            else -> notes.showMessage("Choose a PDF, Word, Excel, PowerPoint or OpenDocument file.")
        }
    }
    val audio = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { it?.let(notes::importAudio) }
    val image = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { it?.let(notes::importImage) }
    val restore = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { it?.let(notes::restoreFile) }
    var pendingPdfPages by rememberSaveable { mutableStateOf<String?>(null) }
    val exportPdf = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/pdf")) { uri ->
        uri?.let { notes.exportFile(it, "pdf", pendingPdfPages?.split(',')?.map(String::toInt)) }
        pendingPdfPages = null
    }
    val exportPng = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("image/png")) { it?.let { notes.exportFile(it, "png") } }
    var backupVideos by rememberSaveable { mutableStateOf(false) }
    var backupChoice by rememberSaveable { mutableStateOf<String?>(null) }
    val backup = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) {
        it?.let { notes.exportFile(it, if (backupVideos) "backup-videos" else "backup") }
    }
    val notebook = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) {
        it?.let { notes.exportFile(it, if (backupVideos) "notebook-videos" else "notebook") }
    }
    // One "save as" launcher per file type, since the type is fixed when a launcher is created.
    var pendingExport by remember { mutableStateOf<ExportOptions?>(null) }
    val exportLaunchers = listOf("application/pdf", "image/png", "image/jpeg", "application/zip", "application/octet-stream", "text/markdown").associateWith { mime ->
        rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(mime)) { uri ->
            val options = pendingExport
            pendingExport = null
            if (uri != null && options != null) notes.exportWith(uri, options)
        }
    }
    val microphone = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) notes.startAudio()
    }
    val actions = FileActions({ pdfDestination = null;pdfInsertPosition = null;pdfFolder = "";pdf.launch(DOCUMENT_IMPORT_MIMES + "application/octet-stream") }, { image.launch(arrayOf("image/*")) },
        { restore.launch(arrayOf("*/*")) }, { microphone.launch(android.Manifest.permission.RECORD_AUDIO) }, { kind ->
            val name = exportBaseName(notes.library.selected?.name)
            when {
                kind.startsWith("pdf:") -> { pendingPdfPages = kind.substringAfter(':'); exportPdf.launch("$name${exportPagesSuffix(kind.substringAfter(':').split(',').mapNotNull(String::toIntOrNull), notes.notebook.pages.size)}.pdf") }
                kind == "pdf" -> { pendingPdfPages = null; exportPdf.launch("$name.pdf") }
                kind == "png" -> exportPng.launch("$name-page-${notes.notebook.current+1}.png")
                kind == "notebook" -> {
                    backupVideos = false
                    if (notes.notebook.pages.any { page -> page.savedInk().any { it.tool == InkTool.VIDEO } }) backupChoice = kind
                    else notebook.launch("$name.onlb")
                }
                else -> {
                    backupVideos = false
                    notes.checkBackupVideos { hasVideos ->
                        if (hasVideos) backupChoice = "backup"
                        else backup.launch("OpenNote-backup.onlb")
                    }
                }
            }
        },exportWith = { options ->
            val name = exportBaseName(notes.library.selected?.name)
            pendingExport = options
            // The name says which pages were exported: "-page-5", "-pages-3-7", "-pages-1-3,5"; nothing for all pages.
            val suffix = exportPagesSuffix(options.pages, notes.notebook.pages.size)
            exportLaunchers.getValue(options.mimeType).launch("$name$suffix.${options.extension}")
        }, importAudio = { audio.launch(arrayOf("audio/*")) }, importImages = { folder ->
            imageFolder = folder; images.launch(arrayOf("image/*"))
        }, scanDocument = scan, takePhoto = { folder ->
            photoFolder = folder
            runCatching {
                val target = notes.cameraTarget()
                photoUri = target
                camera.launch(target)
            }.onFailure { photoUri = null; notes.showMessage("Camera could not be opened: ${it.message}") }
        }, importPdfInFolder = { folder ->
            pdfDestination = null;pdfInsertPosition = null;pdfFolder = folder
            pdf.launch(DOCUMENT_IMPORT_MIMES + "application/octet-stream")
        }, importPdfHere = {
            pdfDestination = notes.library.selectedId;pdfInsertPosition = notes.notebook.current+1
            pdf.launch(DOCUMENT_IMPORT_MIMES + "application/octet-stream")
        }, placeDocumentPages = { placeDocument.launch(DOCUMENT_IMPORT_MIMES + "application/octet-stream") },
        attachDocument = { attachDocument.launch(DOCUMENT_IMPORT_MIMES + "application/octet-stream") })
    LaunchedEffect(notes.pendingOpen) {
        val (uri, type) = notes.pendingOpen ?: return@LaunchedEffect
        notes.consumeOpen()
        val view = android.content.Intent(android.content.Intent.ACTION_VIEW).apply {
            setDataAndType(uri, type)
            addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        runCatching { context.startActivity(android.content.Intent.createChooser(view, "Open with")) }
            .onFailure { notes.showMessage("No app on this device can open this file.") }
    }
    LaunchedEffect(notes.pendingShare) {
        val (uri, type) = notes.pendingShare ?: return@LaunchedEffect
        notes.consumeShare()
        val send = android.content.Intent(android.content.Intent.ACTION_SEND).apply {
            setType(type)
            putExtra(android.content.Intent.EXTRA_STREAM, uri)
            addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        runCatching { context.startActivity(android.content.Intent.createChooser(send, "Share")) }
    }
    notes.exportStatus?.let { status -> ExportDialog(status, notes::closeExportStatus) }
    backupChoice?.let { kind ->
        AlertDialog(onDismissRequest = { backupChoice = null }, title = { Text("Back up notes") },
            text = { IncludeVideosOption(backupVideos) { backupVideos = it } },
            confirmButton = { TextButton(onClick = {
                backupChoice = null
                if (kind == "notebook") {
                    val name = exportBaseName(notes.library.selected?.name)
                    notebook.launch("$name.onlb")
                } else backup.launch("OpenNote-backup.onlb")
            }) { Text("Export") } },
            dismissButton = { TextButton(onClick = { backupChoice = null }) { Text("Cancel") } })
    }
    CompositionLocalProvider(LocalFileActions provides actions) {
        Column(Modifier.fillMaxSize()) {
            Box(Modifier.weight(1f)) { content() }
            if (notes.guidedMiniPlayer && notes.activeGuidedAudio != null) GuidedMiniPlayer(notes)
            if (notes.recordingAudio) Surface(color = MaterialTheme.colorScheme.primaryContainer) {
                Row(Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 16.dp),
                    verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                    // Ticks once a second while recording; the clip stops by itself at 10 minutes.
                    var elapsed by remember { mutableLongStateOf(notes.recordingElapsed) }
                    LaunchedEffect(notes.audioPaused) { while (true) { elapsed = notes.recordingElapsed; kotlinx.coroutines.delay(500) } }
                    val seconds = elapsed / 1000
                    Text("● ${seconds / 60}:${"%02d".format(seconds % 60)} / 10:00", color = androidx.compose.ui.graphics.Color(0xFFE5484D),
                        style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(end = 12.dp))
                    Text(if (notes.audioPaused) "Recording paused" else "Recording · Keep writing; it is saved on this page when you stop",
                        Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                    TextButton(onClick = notes::pauseAudio) { Text(if (notes.audioPaused) "Resume" else "Pause") }
                    TextButton(onClick = notes::stopAudio) { Text("Stop and save") }
                }
            }
        }
    }
    notes.pdfImportRequest?.let { request ->
        val book = notes.library.books.firstOrNull { it.id == request.destinationBookId }
        val maximum = if (request.destinationBookId == null) NotebookCodec.MAX_PAGES else (NotebookCodec.MAX_PAGES-(book?.notebook?.pages?.size ?: NotebookCodec.MAX_PAGES)).coerceAtLeast(0)
        key(request.uri.toString(),request.destinationBookId) {
            PdfPageRangeDialog(request.pageCount,maximum,
                if (request.destinationBookId == null) "Create a new notebook: ${request.name}" else "Insert into ${book?.name ?: "unavailable notebook"}, after page ${request.insertPosition}",
                notes::cancelPdfImport, onImport = notes::confirmPdfImport)
        }
    }
    notes.pagePlacement?.let { request ->
        key(request) {
            PdfPageRangeDialog(request.pageCount, minOf(MAX_PLACED_PAGES, request.pageCount), "Place on this page: ${request.name}",
                notes::cancelPlacement, title = "Place pages as pictures", confirmLabel = "Place", initialRange = "1",
                note = if (request.pdfId != null) "Each page becomes a picture you can move, resize and write on. PDF pages stay sharp at any zoom."
                    else "Each page becomes a picture you can move, resize and write on.",
                onImport = notes::confirmPlacement)
        }
    }
    pendingDocument?.let { uri ->
        val context = androidx.compose.ui.platform.LocalContext.current
        var name by remember(uri) { mutableStateOf(uri.lastPathSegment ?: "Document") }
        var kind by remember(uri) { mutableStateOf(ExternalContentKind.UNSUPPORTED) }
        LaunchedEffect(uri) {
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                val displayName = runCatching { context.contentResolver.query(uri,
                    arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
                    if (it.moveToFirst()) it.getString(0) else null
                } }.getOrNull() ?: "Document"
                displayName to externalContentKind(runCatching { context.contentResolver.getType(uri) }.getOrNull(), displayName)
            }.let { name = it.first; kind = it.second }
        }
        DocumentImportDestination(name, kind, notes.library, pdfDestination, { pendingDocument = null }, initialFolder = pdfFolder) { destination, folder ->
            pendingDocument = null
            if (kind == ExternalContentKind.PDF) {
                val book = notes.library.books.firstOrNull { it.id == destination }
                val position = if (destination == pdfDestination) pdfInsertPosition else book?.notebook?.current?.plus(1)
                notes.inspectPdf(uri, destination, position, folder)
            } else notes.importOffice(uri, destination, folder)
            pdfDestination = null; pdfInsertPosition = null; pdfFolder = ""
        }
    }
    CloudAuthorizationHost(notes)
    if (notes.showCloudDialog) CloudDialog(notes) { notes.showCloudDialog = false }
    FormulaDialogs(notes)
    if (notes.playingAudio) AudioPlaybackDialog(notes)
    if (notes.recognizedText != null && !notes.operationBusy) TextEditorDialog(
        Ink(emptyList(), 0xFF18243B.toInt(), 28f, InkTool.TEXT, text = notes.recognizedText.orEmpty()),
        onDismiss = { notes.dismissRecognizedText(); notes.dismissOperation() },
        onApply = { text, size, color, style -> notes.editText(null, text, size, color, style); notes.dismissRecognizedText(); notes.dismissOperation() })
    val showOperation = notes.operationMessage != null && notes.recognizedText == null && notes.pdfImportRequest == null &&
        notes.screenshotRequest == null && !notes.showingAIStudy && !notes.showingClaudeDrawing &&
        !notes.showingFlashcards && notes.magicSelectionImage == null
    if (notes.canCancelImport || showOperation) AlertDialog(onDismissRequest = { if (!notes.operationBusy) notes.dismissOperation() },
        title = { Text(if (notes.operationBusy) "Please wait" else "File operation") },
        text = { Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (notes.operationBusy) LinearProgressIndicator(Modifier.fillMaxWidth())
            Text(notes.operationMessage.orEmpty())
        } }, confirmButton = {
            if (notes.canCancelImport) TextButton(onClick = notes::cancelPdfImport) { Text("Cancel") }
            else if (!notes.operationBusy) TextButton(onClick = notes::dismissOperation) { Text("OK") }
        })
}

@Composable
fun TextEditorDialog(initial: Ink?, onDismiss: () -> Unit, onApply: (String, Float, Int, TextStyleSpec) -> Unit) {
    var text by rememberSaveable { mutableStateOf(initial?.text ?: "") }
    var size by rememberSaveable { mutableFloatStateOf(initial?.width ?: 28f) }
    var color by rememberSaveable { mutableIntStateOf(initial?.color ?: 0xFF18243B.toInt()) }
    var bold by rememberSaveable { mutableStateOf(initial?.textStyle?.bold ?: false) }
    var italic by rememberSaveable { mutableStateOf(initial?.textStyle?.italic ?: false) }
    var underline by rememberSaveable { mutableStateOf(initial?.textStyle?.underline ?: false) }
    var strike by rememberSaveable { mutableStateOf(initial?.textStyle?.strike ?: false) }
    var font by rememberSaveable { mutableStateOf(initial?.textStyle?.font ?: TextFont.SANS) }
    var alignment by rememberSaveable { mutableStateOf(initial?.textStyle?.alignment ?: TextAlignment.LEFT) }
    var background by rememberSaveable { mutableStateOf(initial?.textStyle?.background) }
    val style = (initial?.textStyle ?: TextStyleSpec()).copy(bold = bold, italic = italic, underline = underline,
        strike = strike, font = font, alignment = alignment, background = background)
    AlertDialog(onDismissRequest = onDismiss, title = { Text(if (initial == null) "Insert text" else "Edit text") },
        text = { Column(Modifier.heightIn(max = 560.dp).verticalScroll(rememberScrollState())) {
            OutlinedTextField(text, { if (it.length <= 16000) text = it }, label = { Text("Text") },
                modifier = Modifier.fillMaxWidth().heightIn(min = 150.dp, max = 260.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                FilterChip(bold, { bold = !bold }, label = { Text("Bold") }, leadingIcon = { AppGlyph(AppIcon.BOLD, Modifier.size(18.dp)) })
                FilterChip(italic, { italic = !italic }, label = { Text("Italic") }, leadingIcon = { AppGlyph(AppIcon.ITALIC, Modifier.size(18.dp)) })
            }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                FilterChip(underline, { underline = !underline }, label = { Text("Underline") }, leadingIcon = { AppGlyph(AppIcon.UNDERLINE, Modifier.size(18.dp)) })
                FilterChip(strike, { strike = !strike }, label = { Text("Strike") }, leadingIcon = { AppGlyph(AppIcon.STRIKE, Modifier.size(18.dp)) })
            }
            Text("Font", style = MaterialTheme.typography.labelLarge)
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) { TextFont.entries.forEach { item ->
                FilterChip(font == item, { font = item }, label = { Text(item.label, fontFamily = item.composeFamily()) }, leadingIcon = { AppGlyph(AppIcon.TEXT, Modifier.size(18.dp)) })
            } }
            Text("Alignment", style = MaterialTheme.typography.labelLarge)
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) { TextAlignment.entries.forEach { item ->
                FilterChip(alignment == item, { alignment = item }, label = { Text(item.label) }, leadingIcon = { AppGlyph(when (item) { TextAlignment.LEFT -> AppIcon.ALIGN_LEFT; TextAlignment.CENTER -> AppIcon.ALIGN_CENTER; TextAlignment.RIGHT -> AppIcon.ALIGN_RIGHT }, Modifier.size(18.dp)) })
            } }
            Text("Text background", style = MaterialTheme.typography.labelLarge)
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf(null to "None", 0xFFFFF3B0.toInt() to "Yellow", 0xFFE3F0FF.toInt() to "Blue").forEach { (value,label) ->
                    FilterChip(background == value, { background = value }, label = { Text(label) })
                }
            }
            Text("Font size: ${sliderPercentText(size, 12f..96f)} (${size.toInt()})", Modifier.padding(top = 12.dp))
            StandardSlider(size.coerceIn(12f, 96f), { size = it }, valueRange = 12f..96f)
            Row { listOf(0xFF18243B, 0xFF2456D9, 0xFFBA2535, 0xFF148560).forEach { value ->
                TextButton(onClick = { color = value.toInt() }) {
                    Text(if (color == value.toInt()) "[A]" else "A", color = androidx.compose.ui.graphics.Color(value))
                }
            } }
            Text("Use Lasso to move or resize the text box.", style = MaterialTheme.typography.bodySmall)
        } }, confirmButton = { TextButton(enabled = text.isNotBlank(), onClick = { onApply(text, size, color, style) }) { Text("Apply") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } })
}

/** Export progress ("Exporting 3/11"), then "Note exported" with View and Share, as in Notewise. */
@Composable
private fun ExportDialog(status: NoteViewModel.ExportStatus, onClose: () -> Unit) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val uri = status.uri
    androidx.compose.ui.window.Dialog(onDismissRequest = { if (uri != null) onClose() }) {
        Surface(shape = androidx.compose.foundation.shape.RoundedCornerShape(20.dp), tonalElevation = 3.dp) {
            Column(Modifier.width(320.dp).padding(20.dp), horizontalAlignment = androidx.compose.ui.Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Box(Modifier.fillMaxWidth()) {
                    Text("Export", Modifier.align(androidx.compose.ui.Alignment.Center), style = MaterialTheme.typography.titleMedium)
                    if (uri != null) TextButton(onClick = onClose, Modifier.align(androidx.compose.ui.Alignment.CenterEnd)) { AppGlyph(AppIcon.CLOSE, description = "Close") }
                }
                if (uri == null) {
                    LinearProgressIndicator(progress = { if (status.total > 0) status.done.toFloat() / status.total else 0f },
                        modifier = Modifier.fillMaxWidth(0.6f))
                    Text("Exporting ${status.done}/${status.total}", style = MaterialTheme.typography.bodySmall)
                } else {
                    Surface(Modifier.size(48.dp), shape = androidx.compose.foundation.shape.CircleShape, color = MaterialTheme.colorScheme.primary) {
                        Box(contentAlignment = androidx.compose.ui.Alignment.Center) {
                            AppGlyph(AppIcon.CHECK, color = MaterialTheme.colorScheme.onPrimary)
                        }
                    }
                    Text("Note exported", style = MaterialTheme.typography.bodyLarge)
                    Text("The file is saved on your device.", style = MaterialTheme.typography.bodySmall)
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        OutlinedButton(onClick = {
                            val view = android.content.Intent(android.content.Intent.ACTION_VIEW).apply {
                                setDataAndType(uri, status.mime); addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
                            }
                            runCatching { context.startActivity(view) }
                        }) { Text("View") }
                        Button(onClick = {
                            val send = android.content.Intent(android.content.Intent.ACTION_SEND).apply {
                                type = status.mime
                                putExtra(android.content.Intent.EXTRA_STREAM, uri)
                                addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
                            }
                            runCatching { context.startActivity(android.content.Intent.createChooser(send, "Share")) }
                        }) { Text("Share") }
                    }
                }
            }
        }
    }
}
