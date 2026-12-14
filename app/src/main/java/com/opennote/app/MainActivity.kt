package com.opennote.app

import android.Manifest
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.activity.result.ActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import kotlinx.coroutines.CompletableDeferred
import androidx.core.net.toUri
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.compose.BackHandler
import androidx.activity.enableEdgeToEdge
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.foundation.background
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.clickable
import androidx.compose.ui.Alignment
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.lifecycle.ViewModelProvider
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt
import com.opennote.app.ui.theme.OpenNoteTheme

private val PEN_COLORS = listOf("Black" to Color(0xFF18243B), "Blue" to Color(0xFF2456D9), "Red" to Color(0xFFBA2535),
    "Green" to Color(0xFF1E8A4C), "Orange" to Color(0xFFF08C00), "Purple" to Color(0xFF7B3FC4), "Gray" to Color(0xFF7A8494))
internal val HIGHLIGHTER_COLORS = listOf("Yellow" to Color(DEFAULT_HIGHLIGHTER_COLOR), "Green" to Color(0xFFB2F2A0),
    "Pink" to Color(0xFFFFB3D1), "Blue" to Color(0xFFA5D8FF), "Orange" to Color(0xFFFFC98A))
internal val TAPE_COLORS = listOf("Orange" to Color(DEFAULT_TAPE_COLOR), "Red" to Color(0xFFFF6876),
    "Green" to Color(0xFF82DF50), "Yellow" to Color(DEFAULT_HIGHLIGHTER_COLOR), "Blue" to Color(0xFF78DCEF))
private val PEN_WIDTHS = listOf(2f, 4f, 7f)
private val BRUSH_WIDTHS = listOf(4f, 12f, 24f)
private val ERASER_SIZES = listOf(8f, 16f, 30f)

class MainActivity : ComponentActivity() {
    // ---- The reader's file picker, Google consent screen and notification permission ----
    private var readerPickResult: CompletableDeferred<Uri?>? = null
    private val readerPicker = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        readerPickResult?.complete(uri)
        readerPickResult = null
    }
    private var readerConsentResult: CompletableDeferred<ActivityResult>? = null
    private val readerConsent = registerForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { result ->
        readerConsentResult?.complete(result)
        readerConsentResult = null
    }
    private val readerNotificationPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { }
    private var readerNotificationsAsked = false

    /** Shows the system picker for a PDF to read; null when cancelled. */
    suspend fun pickReaderDocument(): Uri? {
        val result = CompletableDeferred<Uri?>()
        readerPickResult?.complete(null)
        readerPickResult = result
        readerPicker.launch(arrayOf("application/pdf"))
        return result.await()
    }

    /** Shows Google's consent screen for the reader's read-only Drive access and waits for the answer. */
    suspend fun askReaderConsent(request: IntentSenderRequest): ActivityResult {
        val result = CompletableDeferred<ActivityResult>()
        readerConsentResult?.cancel()
        readerConsentResult = result
        readerConsent.launch(request)
        return result.await()
    }

    /** Asks once per run for permission to show the read-aloud controls (Android 13 and later). */
    fun askForReaderNotifications() {
        if (Build.VERSION.SDK_INT < 33 || readerNotificationsAsked) return
        if (checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) return
        readerNotificationsAsked = true
        readerNotificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
    }

    override fun onDestroy() {
        ViewModelProvider(this)[ReaderViewModel::class.java].link.detach(this)
        super.onDestroy()
    }
    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        ViewModelProvider(this)[NoteViewModel::class.java].receiveSharedIntent(intent)
    }
    override fun onStart() {
        super.onStart()
        ViewModelProvider(this)[NoteViewModel::class.java].onAppForeground()
    }
    override fun onStop() {
        ViewModelProvider(this)[NoteViewModel::class.java].onAppBackground()
        ViewModelProvider(this)[NoteViewModel::class.java].stopAudio()
        ViewModelProvider(this)[NoteViewModel::class.java].stopPlayingAudio()
        super.onStop()
    }
    override fun onCreate(savedInstanceState: Bundle?) {
        CrashReporter.install(this)
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val notes = ViewModelProvider(this)[NoteViewModel::class.java]
        val reader = ViewModelProvider(this)[ReaderViewModel::class.java]
        reader.link.attach(this)
        if (savedInstanceState == null) notes.receiveSharedIntent(intent)
        setContent {
            OpenNoteTheme {
              WithFileActions(notes) {
                notes.incomingExternal.firstOrNull()?.let { incoming ->
                    IncomingImportHost(notes, incoming)
                }
                CompositionLocalProvider(LocalReader provides reader) {
                    NotebookWorkspace(notes)
                    ReaderOverlay(reader, notes)
                }
                CrashReportDialog()
              }
            }
        }
    }
}

@Composable
internal fun NotebookWorkspace(notes: NoteViewModel) {
    val library = remember(notes) { movableContentOf { NotebookLibraryScreen(notes) } }
    val editor = remember(notes) { movableContentOf {
        key(notes.library.selectedId) {
            BackHandler(onBack = notes::showNotebooks)
            NoteScreen(notes)
            if (notes.showingPages) {
                PageOverviewScreen(notes)
            }
        }
    } }
    if (notes.showingLibrary || notes.library.selected == null) library()
    else if (notes.libraryBesideEditor) LibraryEditorSplit(
        library = library, editor = editor)
    else editor()
}

private const val MENU_ARROW = " ▾"

@Composable
private fun NoteScreen(notes: NoteViewModel) {
    var anchors by remember { mutableStateOf(emptyMap<String, androidx.compose.ui.unit.IntRect>()) }
    var selectedAnchor by remember { mutableStateOf(if (notes.penStyle.isBrush) "Brush" else "Pen") }
    val recorder: (String, androidx.compose.ui.unit.IntRect) -> Unit = remember {
        { label, bounds -> if (anchors[label] != bounds) anchors = anchors + (label to bounds) }
    }
    CompositionLocalProvider(LocalToolAnchorRecorder provides recorder,
        LocalToolPanelAnchor provides anchors[selectedAnchor], LocalToolPanelPosition provides notes.toolbarPosition) {
        NoteScreenContent(notes) { selectedAnchor = it }
    }
}

@Composable
private fun NoteScreenContent(notes: NoteViewModel, onToolAnchor: (String) -> Unit) {
    val document = notes.document
    val files = LocalFileActions.current
    var tool by notes.editorToolState
    var previousTool by rememberSaveable { mutableStateOf(EditorTool.PEN) }
    var showText by rememberSaveable { mutableStateOf(false) }
    var textIndex by rememberSaveable { mutableStateOf<Int?>(null) }
    var textAt by remember { mutableStateOf<InkPoint?>(null) }
    var tableEditing by remember { mutableStateOf<Pair<Int, Pair<Int, Int>?>?>(null) }
    var showCustomColor by rememberSaveable { mutableStateOf(false) }
    var showSelectionOptions by rememberSaveable { mutableStateOf(false) }
    var showEraserOptions by rememberSaveable { mutableStateOf(false) }
    var showSearch by rememberSaveable { mutableStateOf(false) }
    var showKeyboardShortcuts by rememberSaveable { mutableStateOf(false) }
    var showContents by rememberSaveable { mutableStateOf(false) }
    var showHeading by rememberSaveable { mutableStateOf(false) }
    var renameDraft by rememberSaveable { mutableStateOf<String?>(null) }
    var showImageCrop by rememberSaveable { mutableStateOf(false) }
    var croppingImage by remember(notes.library.selectedId, notes.notebook.current) { mutableStateOf<Pair<Int, Ink>?>(null) }
    val cropIndex = croppingImage?.let { (index, image) -> index.takeIf { document.strokes.getOrNull(it) === image } }
    fun openImageCrop(index: Int) {
        notes.document.strokes.getOrNull(index)?.takeIf { it.tool == InkTool.IMAGE && !it.locked }?.let {
            croppingImage = index to it
        }
    }
    BackHandler(enabled = cropIndex != null) { if (!notes.operationBusy) croppingImage = null }
    var showRotation by rememberSaveable { mutableStateOf(false) }
    var showPageLayout by rememberSaveable { mutableStateOf(false) }
    var showHighlighter by rememberSaveable { mutableStateOf(false) }
    var showPaperStyle by rememberSaveable { mutableStateOf(false) }
    var showTemplates by rememberSaveable { mutableStateOf(false) }
    var showImagePanel by rememberSaveable { mutableStateOf(false) }
    var showStickers by rememberSaveable { mutableStateOf(false) }

    var linkToOpen by rememberSaveable { mutableStateOf<String?>(null) }
    var showExportPages by rememberSaveable { mutableStateOf(false) }
    var showVersions by rememberSaveable { mutableStateOf(false) }
    var showJump by rememberSaveable { mutableStateOf(false) }
    var showLibrary by rememberSaveable { mutableStateOf(false) }
    var showSplit by remember { mutableStateOf(false) }
    var showTable by remember { mutableStateOf(false) }
    var showShapePanel by remember { mutableStateOf(false) }
    var shapePanelAnchor by remember { mutableStateOf<androidx.compose.ui.unit.IntRect?>(null) }
    var showPenPanel by remember { mutableStateOf(false) }
    var lastToolbarTool by remember { mutableStateOf<String?>(null) }
    var extraToolOptions by remember { mutableStateOf<EditorTool?>(null) }
    TranscriptionWindow(notes)
    var confirmClear by remember { mutableStateOf(false) }
    var confirmDeletePage by remember { mutableStateOf(false) }
    // Focus mode hides the toolbars so the page fills the screen; a small button brings them back.
    var focusMode by rememberSaveable { mutableStateOf(false) }
    var viewMode by rememberSaveable { mutableStateOf(false) }
    var showQuickControls by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(tool) { if (tool != EditorTool.ERASER) previousTool = tool }
    val shapeKind = notes.shapeKind
    val shapeDetail = notes.shapeDetail
    val shapeCorners = notes.shapeCorners
    val shapeRotation = notes.shapeRotation
    val selectedShapeIndex = notes.selection.singleOrNull()?.takeIf { document.strokes.getOrNull(it)?.let { ink -> ink.shape != null && !ink.locked } == true }
    val selectedShape = selectedShapeIndex?.let { document.strokes[it] }
    // Leaving the lasso tool drops the selection so it cannot be moved by accident later.
    // The shape tool keeps its selection too, so a just-drawn shape can be edited right away.
    LaunchedEffect(tool) { if (tool != EditorTool.LASSO && tool != EditorTool.SHAPE) notes.select(emptySet()) }
    val stylusOnly = notes.stylusOnly && !notes.placedSelectionActive
    val zoom = remember { mutableFloatStateOf(notes.viewportState.value.zoom) }
    val page = notes.notebook.current

    // Text typed straight onto the page (Notewise style); the dialog remains for continuous pages.
    var inline by remember { mutableStateOf<InlineText?>(null) }
    var inlineEditorBounds by remember { mutableStateOf<TextBounds?>(null) }
    fun commitInline() {
        val edit = inline ?: return
        inline = null
        inlineEditorBounds = null
        if (edit.text.isBlank()) { edit.index?.let(notes::eraseObject); return }
        notes.editText(edit.index, edit.text, edit.format.size, edit.format.color, edit.format.style, edit.at)
    }
    fun openText(index: Int?, at: InkPoint?) {
        commitInline()
        val existing = index?.let { document.strokes.getOrNull(it) }?.takeIf { it.tool == InkTool.TEXT && !it.locked }
        notes.dismissPlacedSelection(EditorTool.TEXT)
        if (tool != EditorTool.TEXT) tool = EditorTool.TEXT
        inline = InlineText(existing?.let { index }, at ?: existing?.points?.firstOrNull() ?: notes.visibleCenter,
            existing?.text.orEmpty(), existing?.let(TextFormat::of) ?: notes.textFormat)
    }
    LaunchedEffect(tool) { if (tool != EditorTool.TEXT) commitInline() }
    if (tool == EditorTool.TAPE && !viewMode && !notes.studyTapeIntroDismissed) {
        StudyTapeIntro(notes::dismissStudyTapeIntro)
    }
    fun changeTextFormat(format: TextFormat) {
        notes.textFormat = format
        inline?.let { inline = it.copy(format = format) }
    }
    fun openTable(index: Int, cell: Pair<Int, Int>?) { tableEditing = index to cell }

    fun tapTool(target: EditorTool, brush: Boolean = false) {
        notes.dismissPlacedSelection()
        if (target == EditorTool.ERASER && tool != EditorTool.ERASER) previousTool = tool
        if (!notes.operationBusy) croppingImage = null
        onToolAnchor(when (target) {
            EditorTool.PEN -> if (brush) "Brush" else "Pen"
            EditorTool.HIGHLIGHTER -> "Highlighter"
            EditorTool.ERASER -> "Eraser"
            EditorTool.LASSO -> "Lasso"
            EditorTool.SHAPE -> "Shapes"
            EditorTool.TEXT -> "Text"
            EditorTool.HAND -> "Read only: scroll and zoom"
            EditorTool.LASER -> "Laser pointer"
            EditorTool.TAPE -> "Study tape"
        })
        val key = if (target == EditorTool.PEN && brush) "BRUSH" else target.name
        val same = tool == target && (target != EditorTool.PEN || notes.penStyle.isBrush == brush)
        val details = same && lastToolbarTool == key
        lastToolbarTool = key
        showPenPanel = false; showHighlighter = false; showEraserOptions = false
        showSelectionOptions = false; showShapePanel = false; extraToolOptions = null
        if (target == EditorTool.PEN) notes.activateDrawingTool(brush)
        tool = target
        if (!details && target in setOf(EditorTool.PEN, EditorTool.HIGHLIGHTER, EditorTool.TAPE)) showQuickControls = true
        if (details) when (target) {
            EditorTool.PEN -> showPenPanel = true
            EditorTool.HIGHLIGHTER -> showHighlighter = true
            EditorTool.ERASER -> showEraserOptions = true
            EditorTool.LASSO -> showSelectionOptions = true
            EditorTool.SHAPE -> showShapePanel = true
            else -> extraToolOptions = target
        }
    }
    LaunchedEffect(tool, notes.penStyle.isBrush) {
        val active = if (tool == EditorTool.PEN && notes.penStyle.isBrush) "BRUSH" else tool.name
        if (lastToolbarTool != active) lastToolbarTool = null
    }
    extraToolOptions?.let { target -> ToolOptionsDialog(notes, target, notes.textFormat,
        onTextFormat = ::changeTextFormat, onCustomColor = { extraToolOptions = null; showCustomColor = true },
        onDismiss = { extraToolOptions = null }) }

    if (notes.screenshotRequest != null) ScreenshotDialog(notes)
    notes.canvasLinkEdit?.let { CanvasLinkEditor(notes, it) }
    if (showTable) TableDialog(notes.tableDefaults, onDismiss = { showTable = false }, onChange = notes::rememberTableStyle) { data ->
        notes.insertTable(data, notes.visibleCenter); showTable = false
    }
    tableEditing?.let { (index, cell) ->
        val ink = document.strokes.getOrNull(index)
        val data = ink?.table
        if (ink == null || data == null) tableEditing = null
        else key(index) {
            TableEditorDialog(data, cell, ink.width, onDismiss = { tableEditing = null }) { next, size ->
                notes.editTable(index, next, size); tableEditing = null
            }
        }
    }
    if (showShapePanel) ShapePanel(shapeKind, selectedShape?.let(ShapeStyle::from) ?: notes.shapeStyle,
        selectedShape?.shape, shapeDetail, shapeCorners, shapeRotation,
        onDismiss = { showShapePanel = false }, onApply = { kind, style, detail, corners, rotation ->
            // Applying an edited object must also select that kind for the next drawing.
            notes.selectShapeDefaults(kind, detail, corners, rotation)
            notes.useShape(kind)
            notes.selectShapeStyle(style)
            if (!notes.placedSelectionActive) tool = EditorTool.SHAPE
            if (selectedShape != null) {
                val old = selectedShape.shape!!
                val controls = if (kind == old.kind || old.usesFrame()) old.controls else {
                    val bounds = selectionBounds(listOf(selectedShape), setOf(0))!!
                    listOf(InkPoint(bounds.minX, bounds.minY), InkPoint(bounds.maxX, bounds.maxY))
                }
                // The corner radius stays; corner-by-corner radii only while the corners stay the same.
                val base = if (kind == old.kind && kind.editsPoints) old.copy(detail = detail,corners = corners)
                    else shapeSpecFromFrame(kind,controls,rotation,detail,corners,pageSize = document.pageSize)
                val spec = base.copy(rounding = if (kind.roundable) old.rounding else 0f,
                    cornerRounds = if (kind == old.kind && corners == old.corners) old.cornerRounds else emptyList())
                notes.replaceShape(selectedShapeIndex, style.apply(selectedShape.copy(shape = spec), document.pageSize))
            }
            showShapePanel = false
        }, pageSize = document.pageSize, anchor = if (tool == EditorTool.SHAPE) LocalToolPanelAnchor.current else shapePanelAnchor,
        toolbarAttached = tool == EditorTool.SHAPE, drawingTools = {
            ShapeDrawingTools(notes) { showShapePanel=false;notes.select(emptySet());tool=EditorTool.PEN }
        })
    if (notes.showMoveToPage) MoveToPageDialog(notes, notes::closeMoveToPage)
    if (showPenPanel) PenPanel(notes, PEN_COLORS,
        onCustomColor = { showCustomColor = true },
        onDismiss = { showPenPanel = false })
    if (showText) TextEditorDialog(textIndex?.let { document.strokes.getOrNull(it) },
        onDismiss = { showText = false }, onApply = { text, size, color, style ->
            notes.editText(textIndex, text, size, color, style, textAt); showText = false
        })
    if (showSelectionOptions) SelectionOptionsDialog(notes) { showSelectionOptions = false }
    if (showEraserOptions) EraserOptionsDialog(notes, onClear = {
        showEraserOptions = false
        confirmClear = true
    }) { showEraserOptions = false }
    if (showSearch) NotebookSearchDialog(notes) { showSearch = false }
    if (showKeyboardShortcuts) KeyboardShortcutsDialog { showKeyboardShortcuts = false }
    if (showContents) OutlineDialog(notes) { showContents = false }
    renameDraft?.let { draft ->
        val bookId = notes.library.selectedId
        AlertDialog(onDismissRequest = { renameDraft = null },
            title = { Text("Rename notebook") },
            text = {
                OutlinedTextField(draft, { renameDraft = it.take(80) },
                    label = { Text("Name") }, singleLine = true)
            },
            confirmButton = {
                TextButton(enabled = notes.ready && !notes.operationBusy && bookId != null &&
                    NotebookLibrary.validName(draft.trim()), onClick = {
                    bookId?.let { notes.renameNotebook(it, draft) }
                    renameDraft = null
                }) { Text("Save") }
            },
            dismissButton = { TextButton(onClick = { renameDraft = null }) { Text("Cancel") } })
    }
    if (showHeading) PageHeadingEditor(document.heading, { showHeading = false }) { heading ->
        notes.setPageHeading(page, heading); showHeading = false
    }
    if (showImageCrop) ImageCropEditor(notes) { showImageCrop = false }
    if (showRotation) CompositionLocalProvider(LocalToolPanelPosition provides ToolbarPosition.TOP) {
        RotationDialog(notes) { showRotation = false }
    }
    if(showPageLayout) PageLayoutPanel(notes) {showPageLayout=false}
    if (showHighlighter) HighlighterOptionsDialog(notes, onCustomColor = { showCustomColor = true }) { showHighlighter = false }
    if (showPaperStyle) PaperStyleDialog(notes) { showPaperStyle = false }
    if (showTemplates) TemplateDialog(notes) { showTemplates = false }
    linkToOpen?.let { url ->
        val context = androidx.compose.ui.platform.LocalContext.current
        AlertDialog(onDismissRequest = { linkToOpen = null }, title = { Text("Open link") },
            text = { Text("Do you want to open this link?\n$url") },
            confirmButton = { TextButton(onClick = {
                linkToOpen = null
                runCatching { context.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, url.toUri())) }
                    .onFailure { notes.showMessage("No app can open this link") }
            }) { Text("Open") } },
            dismissButton = { TextButton(onClick = { linkToOpen = null }) { Text("Cancel") } })
    }
    if (showStickers) StickerPanel(notes) { showStickers = false }
    if (notes.showingFlashcards) FlashcardsDialog(notes) { notes.showingFlashcards = false; notes.dismissOperation() }
    if (notes.showingAIStudy) AIStudyDialog(notes, notes::closeAIStudy)
    if (notes.showingClaudeDrawing) ClaudeDrawingDialog(notes)
    notes.pdfTextCapture?.let { capture -> PdfTextCaptureDialog(capture, notes::dismissPdfTextCapture,
        onInsert = { notes.editText(null, capture.text, 28f, notes.document.color); notes.dismissPdfTextCapture() },
        onHighlight = notes::highlightCapturedPdfText) }
    if (showImagePanel) ImagePanel(notes, onGallery = { files.importImage() },
        onStickers = { showStickers = true }) { showImagePanel = false }
    if (showExportPages) ExportDialog(notes) { showExportPages = false }
    if (showVersions) VersionHistoryDialog(notes) { showVersions = false }
    if (showJump) GoToPageDialog(notes) { showJump = false }
    if (showSplit) SplitChooserDialog(notes) { showSplit = false }
    LaunchedEffect(notes.askSplitPartner) { if (notes.askSplitPartner) { notes.askSplitPartner = false; showSplit = true } }
    if (showCustomColor) {
        val initial = when (tool) {
            EditorTool.PEN -> notes.penColor
            EditorTool.HIGHLIGHTER -> document.highlighterColor
            EditorTool.TAPE -> notes.tapeColor
            EditorTool.SHAPE -> notes.shapeStyle.border
            EditorTool.TEXT -> (inline?.format ?: notes.textFormat).color
            EditorTool.LASSO -> notes.selection.sorted().firstNotNullOfOrNull { index ->
                document.strokes.getOrNull(index)?.takeIf { it.canRecolorFromSelection }?.color
            } ?: document.color
            else -> document.color
        }
        CustomInkColorDialog(initial, allowOpacity = tool != EditorTool.TAPE, onDismiss = { showCustomColor = false }) { color ->
            when (tool) {
                EditorTool.PEN -> notes.selectPenColor(color)
                EditorTool.HIGHLIGHTER -> notes.selectHighlighterColor(color)
                EditorTool.TAPE -> notes.selectTapeColor(color)
                EditorTool.SHAPE -> notes.selectShapeStyle(notes.shapeStyle.copy(border = color))
                EditorTool.LASSO -> notes.selection.singleOrNull()?.takeIf { document.strokes.getOrNull(it)?.tool == InkTool.TEXT }
                    ?.let { notes.restyleText(it, TextFormat.of(document.strokes[it]).copy(color = color)) }
                    ?: notes.applySelectionColor(color, (color ushr 24) != (initial ushr 24))
                EditorTool.TEXT -> changeTextFormat((inline?.format ?: notes.textFormat).copy(color = color))
                else -> notes.selectColor(color)
            }
            showCustomColor = false
        }
    }

    Scaffold(modifier = Modifier.notebookShortcuts(requestFocus = true) { shortcut ->
        notes.ready && !notes.operationBusy && inline == null && cropIndex == null && when (shortcut) {
            NotebookShortcut.NEW_NOTE -> { notes.createCanvas(notes.library.selected?.folder.orEmpty()); true }
            NotebookShortcut.NEW_FOLDER -> { notes.requestFolderFromEditor(); true }
            NotebookShortcut.FIND -> { notes.dismissPlacedSelection(); showSearch = true; true }
            NotebookShortcut.UNDO -> { if (!viewMode) notes.undo(); true }
            NotebookShortcut.REDO -> { if (!viewMode) notes.redo(); true }
            NotebookShortcut.ZOOM_IN, NotebookShortcut.ZOOM_OUT -> {
                if (!notes.zoomLocked) {
                    val factor = if (shortcut == NotebookShortcut.ZOOM_IN) 1.25f else .8f
                    notes.selectZoomLevel(zoom.floatValue * factor)
                }
                true
            }
            else -> false
        }
    }, containerColor = MaterialTheme.colorScheme.background) { padding ->
        EditorWorkspace(notes.toolbarPosition, Modifier.fillMaxSize().padding(padding), toolbar = {
            if (!focusMode) EditorTopBar(notes, tool, viewMode, showQuickControls,
                onViewMode = { commitInline(); notes.select(emptySet()); viewMode = !viewMode },
                onToggleQuickControls = { showQuickControls = !showQuickControls },
                onTool = { tapTool(it) }, onBrush = { tapTool(EditorTool.PEN, brush = true) },
                onSearch = { showSearch = true },
                onImage = { lastToolbarTool = null; showImagePanel = true },
                onTable = { onToolAnchor("Insert table"); lastToolbarTool = null; showTable = true },
                onLibrary = { lastToolbarTool = null; showLibrary = !showLibrary },
                onSplit = { if (notes.splitBook != null) notes.closeSplit() else showSplit = true },
                onShapes = { tapTool(EditorTool.SHAPE) },
                moreMenu = { close ->
                    DropdownMenuItem(leadingIcon = { AppGlyph(AppIcon.FIT) }, text = { Text("Full screen: hide toolbars") },
                        onClick = { close(); focusMode = true })
                    DropdownMenuItem(leadingIcon = { AppGlyph(AppIcon.PEN) }, text = { Text("Rename") },
                        enabled = notes.ready && !notes.operationBusy && notes.library.selected != null,
                        onClick = { close(); renameDraft = notes.library.selected?.name })
                    DropdownMenuItem(leadingIcon = { AppGlyph(AppIcon.OUTLINE) }, text = { Text("Outline") },
                        onClick = { close(); showContents = true })
                    DropdownMenuItem(leadingIcon = { AppGlyph(if (document.bookmarked) AppIcon.BOOKMARKED else AppIcon.BOOKMARK) },
                        text = { Text(if (document.bookmarked) "Remove bookmark" else "Bookmark this page") },
                        onClick = { close(); notes.toggleBookmark() })
                    if (notes.libraryBesideEditor) DropdownMenuItem(leadingIcon = { AppGlyph(AppIcon.SPLIT) },
                        text = { Text("Expand note") }, onClick = { close(); notes.expandEditor() })
                    MoreMenuItems(notes, close, onPaper = { showPaperStyle = true }, onTemplate = { showTemplates = true }, onHeading = { showHeading = true },
                        onJump = { showJump = true }, onExportPages = { showExportPages = true },
                        onVersions = { showVersions = true }, onFlashcards = { notes.dismissOperation(); notes.showingFlashcards = true },
                        onClear = { confirmClear = true }, onDeletePage = { confirmDeletePage = true },
                        onPageLayout={onToolAnchor("More");showPageLayout=true}, onKeyboardShortcuts = { showKeyboardShortcuts = true })
                })
        }) {
            val activity = androidx.activity.compose.LocalActivity.current
            var canvasOrigin by remember { mutableStateOf(androidx.compose.ui.geometry.Offset.Zero) }
            var libraryDrag by remember { mutableStateOf<LibraryDrag?>(null) }
            var libraryPanelLeft by remember { mutableFloatStateOf(Float.MAX_VALUE) }
            val pageDropAreas = remember(notes.library.selectedId) { mutableStateMapOf<Int?, CanvasDropArea>() }
            SplitContainer(notes.splitBook != null, Modifier.fillMaxWidth().weight(1f), second = { SplitPane(notes, it) }) { area ->
            Box(area
                .onGloballyPositioned { canvasOrigin = it.positionInRoot() }) {
                @Composable
                fun pageCanvas(index: Int?, modifier: Modifier) {
                    val width = if (tool == EditorTool.HIGHLIGHTER) notes.highlighterWidthSetting else notes.penWidth
                    NoteCanvas(notes, if (viewMode) EditorTool.HAND else tool, stylusOnly, width,
                        onZoomChange = { zoom.floatValue = it }, shapeKind = shapeKind, shapeDetail = shapeDetail,
                        shapeCorners = shapeCorners, shapeRotation = shapeRotation, onEditShape = { showShapePanel = true },
                        onEraseFinished = { tool = previousTool }, modifier = modifier, pageIndex = index,
                        hiddenIndex = inline?.index,
                        editorBounds = inlineEditorBounds.takeIf { inline != null && (index == null || index == notes.notebook.current) },
                        onToolChange = { tool = it },
                        croppingIndex = cropIndex.takeIf { index == null || index == notes.notebook.current }, onCropImage = ::openImageCrop,
                        onCropFinished = { croppingImage = null }, onSaveToLibrary = { showLibrary = true }, onOpenLink = { if (!notes.openNotebookLink(it)) linkToOpen = it },
                        onExternalDrop = { drag, at ->
                            notes.importDroppedContent(drag, at, index, activity)
                        },
                        onDropAreaChanged = { area ->
                            if (area == null) pageDropAreas.remove(index) else pageDropAreas[index] = area
                        },
                        overlay = { view ->
                            // The sentence being read aloud with the reader's voices.
                            LocalReader.current?.notebookReading?.takeIf { it.bookId == notes.library.selectedId }
                                ?.let { reading -> ReadAloudHighlight(reading, view, index ?: notes.notebook.current) }
                            // Typing happens on the page itself, also when pages follow one another.
                            inline?.let { edit ->
                                InlineTextEditor(edit, edit.index?.let { document.strokes.getOrNull(it) }, view,
                                    onBoundsChange = { inlineEditorBounds = it }) { text -> inline = inline?.copy(text = text) }
                            }
                        },
                        onTextTap = { point, hit ->
                            val ink = hit?.let { document.strokes.getOrNull(it) }
                            when (ink?.tool) {
                                InkTool.TEXT -> openText(hit, null)
                                InkTool.TABLE -> openTable(hit, ink.tableCellAt(point, document.pageSize))
                                else -> openText(null, point)
                            }
                        })
                }
                if (notes.continuousPages) ContinuousPages(notes, Modifier.fillMaxSize(),
                    readOnly = viewMode || tool == EditorTool.HAND, onZoomChange = { zoom.floatValue = it }) { index, modifier ->
                    pageCanvas(index, modifier)
                }
                else pageCanvas(null, Modifier.fillMaxSize())
                // A selection dragged between pages follows the finger above all sheets.
                notes.crossPageDrag?.let { CrossPageGhost(it, canvasOrigin) }
                // Locked objects: choosing which to unlock, or those a lasso skipped.
                if (notes.unlockChoices != null) UnlockModeBar(notes, Modifier.align(Alignment.BottomCenter).padding(bottom = 24.dp))
                else if (notes.skippedLocked.isNotEmpty()) SkippedLockedBar(notes, Modifier.align(Alignment.BottomCenter).padding(bottom = 24.dp))
                if (!viewMode && !focusMode && tool == EditorTool.TAPE) {
                    val hintPosition = when (notes.toolbarPosition) {
                        ToolbarPosition.TOP -> Alignment.TopCenter
                        ToolbarPosition.BOTTOM -> Alignment.BottomCenter
                        ToolbarPosition.LEFT -> Alignment.TopStart
                        ToolbarPosition.RIGHT -> Alignment.TopEnd
                    }
                    StudyTapeHint(Modifier.align(hintPosition).padding(
                        start = 12.dp, end = 12.dp, bottom = 10.dp,
                        top = if (showQuickControls && notes.toolbarPosition != ToolbarPosition.BOTTOM) 60.dp else 10.dp))
                }
                if (focusMode) Surface(Modifier.align(Alignment.TopStart).padding(10.dp), shape = RoundedCornerShape(12.dp),
                    tonalElevation = 2.dp, shadowElevation = 4.dp) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        ToolbarButton(ToolbarIcon.FIT, "Show toolbars", size = 40.dp) { notes.dismissPlacedSelection(); focusMode = false }
                        ToolbarButton(ToolbarIcon.UNDO, "Undo", size = 40.dp, enabled = notes.canUndo, onClick = notes::undo)
                        ToolbarButton(ToolbarIcon.REDO, "Redo", size = 40.dp, enabled = notes.canRedo, onClick = notes::redo)
                    }
                }
                else if (!viewMode && (showQuickControls || inline != null) && !notes.magicAreaMode && cropIndex == null) ToolQuickBar(notes, tool, Modifier.align(Alignment.TopCenter).padding(top = 10.dp, start = 12.dp, end = 12.dp)
                    .onGloballyPositioned { coordinates ->
                        val bounds = coordinates.boundsInWindow()
                        shapePanelAnchor = androidx.compose.ui.unit.IntRect(bounds.left.roundToInt(),bounds.top.roundToInt(),bounds.right.roundToInt(),bounds.bottom.roundToInt())
                    },
                    shapeKind = shapeKind, onShapeKind = {
                        notes.selectShapeDefaults(it, shapeDetailAfterKindChange(shapeKind, it, shapeDetail),
                            if (shapeKind != it) 5 else shapeCorners, shapeRotation)
                        notes.useShape(it); notes.select(emptySet())
                    },
                    onCustomColor = { showCustomColor = true },
                    onPenPanel = { onToolAnchor(if (notes.penStyle.isBrush) "Brush" else "Pen"); showPenPanel = true },
                    onHighlighterPanel = { onToolAnchor("Highlighter"); showHighlighter = true },
                    onEraserPanel = { onToolAnchor("Eraser"); showEraserOptions = true },
                    onClear = { confirmClear = true }, onShapes = { showShapePanel = true },
                    onSelectionPanel = { onToolAnchor("Lasso"); showSelectionOptions = true }, onRotate = { onToolAnchor("Rotate selection"); showRotation = true },
                    onCrop = { notes.selection.singleOrNull()?.let(::openImageCrop); tool = EditorTool.LASSO }, onLibrary = { showLibrary = true },
                    onEditText = { openText(it, null) }, onEditTable = { openTable(it, null) },
                    onTranscribe = { notes.openTranscription(notes.selection.singleOrNull()) },
                    textFormat = inline?.format ?: notes.textFormat, onTextFormat = ::changeTextFormat,
                    typing = inline != null, onTextDone = ::commitInline)
                PageIndicator(notes, zoom, Modifier.align(Alignment.BottomStart).padding(12.dp)) { showJump = true }
                MathPanels(notes)
                // "Write by hand": pen writing turns into typed words in the chosen text box.
                LaunchedEffect(notes.writingInto) { if (notes.writingInto != null) tool = EditorTool.PEN }
                LaunchedEffect(tool) {
                    if (notes.writingInto != null && tool !in setOf(EditorTool.PEN, EditorTool.ERASER, EditorTool.HAND)) notes.finishWriting()
                }
                if (notes.writingInto != null) Surface(Modifier.align(Alignment.BottomCenter).padding(bottom = 64.dp), shape = RoundedCornerShape(24.dp),
                    tonalElevation = 3.dp, shadowElevation = 8.dp) {
                    Row(Modifier.padding(horizontal = 14.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        AppGlyph(AppIcon.PEN)
                        Text(notes.writingStatus ?: "Write with the pen; your words are typed into the text box when you pause.",
                            Modifier.widthIn(max = 420.dp), style = MaterialTheme.typography.bodyMedium)
                        Button(onClick = notes::finishWriting) { Text("Done") }
                    }
                }
                // Clip mode: draw around part of a picture or PDF page to make it a new picture.
                LaunchedEffect(notes.clipping) { if (notes.clipping) tool = EditorTool.LASSO }
                LaunchedEffect(tool) { if (tool != EditorTool.LASSO && notes.clipping) notes.cancelClipping() }
                if (notes.clipping) Surface(Modifier.align(Alignment.BottomCenter).padding(bottom = 64.dp), shape = RoundedCornerShape(24.dp),
                    tonalElevation = 3.dp, shadowElevation = 8.dp) {
                    Row(Modifier.padding(horizontal = 14.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(if (notes.pdfTextAreaMode) "Select PDF text blocks" else if (notes.magicAreaMode) "Circle an area to ask AI" else if (notes.screenshotMode) "Draw a screenshot region" else "Draw around the part to clip", style = MaterialTheme.typography.bodyMedium)
                        FilterChip(!notes.clipRectangle, { notes.clipRectangle = false }, label = { Text("Freeform") }, leadingIcon = { AppGlyph(AppIcon.LASSO, Modifier.size(18.dp)) })
                        FilterChip(notes.clipRectangle, { notes.clipRectangle = true }, label = { Text("Rectangle") }, leadingIcon = { AppGlyph(AppIcon.RECTANGLE, Modifier.size(18.dp)) })
                        TextButton(onClick = notes::cancelClipping) { Text("Cancel") }
                    }
                }
                if (notes.failed) Surface(Modifier.align(Alignment.BottomEnd).padding(12.dp), shape = RoundedCornerShape(20.dp),
                    color = MaterialTheme.colorScheme.errorContainer) {
                    Row(Modifier.padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(notes.status, Modifier.widthIn(max = 260.dp), maxLines = 2, overflow = TextOverflow.Ellipsis,
                            style = MaterialTheme.typography.bodySmall)
                        TextButton(onClick = notes::retry) { Text("Retry") }
                    }
                }
                if (notes.versionWarning != null && !notes.failed) Surface(
                    Modifier.align(Alignment.BottomStart).padding(12.dp), shape = RoundedCornerShape(20.dp),
                    color = MaterialTheme.colorScheme.errorContainer) {
                    Row(Modifier.padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text("Recovery points need attention", style = MaterialTheme.typography.bodySmall)
                        TextButton(onClick = { showVersions = true }) { Text("Details") }
                    }
                }
                // The library stays open beside the page; items are dragged from it onto the page.
                if (showLibrary) LibraryPanel(notes, Modifier.align(Alignment.CenterEnd)
                    .onGloballyPositioned { libraryPanelLeft = it.positionInRoot().x },
                    onClose = { showLibrary = false }, drag = libraryDrag,
                    onDragStart = { libraryDrag = it },
                    onDragEnd = { cancelled ->
                        val drop = libraryDrag
                        libraryDrag = null
                        if (!cancelled && drop != null && drop.position.x < libraryPanelLeft) {
                            val target = pageDropAreas.entries.firstOrNull { it.value.normalizedAt(drop.position) != null }
                            val at = target?.value?.normalizedAt(drop.position)
                            if (target != null && at != null) {
                                notes.placeLibraryItem(drop.source, at, target.key)
                                tool = EditorTool.LASSO
                            }
                        }
                    })
                libraryDrag?.let { LibraryDragGhost(it, canvasOrigin) }
            }
            }
            if (notes.zoomWriting) ZoomWritingPanel(notes, tool)
        }
    }
    if (confirmClear) AlertDialog(onDismissRequest = { confirmClear = false },
        title = { Text("Clear this page?") },
        text = { Text("All unlocked objects will be removed. You can undo this action.") },
        confirmButton = { TextButton(onClick = {
            notes.clear(); confirmClear = false
        }) { Text("Clear") } },
        dismissButton = { TextButton(onClick = { confirmClear = false }) { Text("Cancel") } })
    if (confirmDeletePage) AlertDialog(onDismissRequest = { confirmDeletePage = false },
        title = { Text("Delete this page?") },
        text = { Text("The page, its ink, and its undo history will be removed. This cannot be undone.") },
        confirmButton = { TextButton(onClick = {
            notes.deletePage(); confirmDeletePage = false
        }) { Text("Delete") } },
        dismissButton = { TextButton(onClick = { confirmDeletePage = false }) { Text("Cancel") } })
}

/** Undo, redo and hand stay fixed while the drawing tools scroll independently. */
@Composable
private fun EditorTopBar(notes: NoteViewModel, tool: EditorTool, viewMode: Boolean, quickControls: Boolean,
    onViewMode: () -> Unit, onToggleQuickControls: () -> Unit, onTool: (EditorTool) -> Unit, onBrush: () -> Unit, onSearch: () -> Unit,
    onImage: () -> Unit, onTable: () -> Unit, onLibrary: () -> Unit, onShapes: () -> Unit, onSplit: () -> Unit,
    moreMenu: @Composable ColumnScope.(close: () -> Unit) -> Unit) {
    val document = notes.document
    val ready = notes.ready
    val size = 36.dp
    var customizing by remember { mutableStateOf(false) }
    if (customizing) ToolboxSettingsDialog(notes) { customizing = false }
    CompositionLocalProvider(LocalEditorToolbarAction provides { notes.dismissPlacedSelection() }) {
    Box(Modifier.dismissPlacedOnPress(notes)) {
    PinnedToolbarLayout(
        position = notes.toolbarPosition,
        showDrawingTools = !viewMode,
        navigation = {
            ToolbarButton(ToolbarIcon.BACK, "Back to library", size = size, onClick = notes::showNotebooks)
            ToolbarButton(ToolbarIcon.PAGES, "All pages, bookmarks and outline", size = size, enabled = ready, onClick = notes::showPages)
            QuickSwitchButton(notes, size)
            EditorNavigationMenu(notes, size, onSearch)
        },
        pinned = {
            ToolbarButton(ToolbarIcon.UNDO, "Undo", size = size, enabled = notes.canUndo, onClick = notes::undo)
            ToolbarButton(ToolbarIcon.REDO, "Redo", size = size, enabled = notes.canRedo, onClick = notes::redo)
            ToolbarButton(ToolbarIcon.HAND, "Read only: scroll and zoom", tool == EditorTool.HAND, ready, size = size) { onTool(EditorTool.HAND) }
        },
        tools = {
            scrollingToolboxItems(notes.toolboxOrder, notes.hiddenTools).forEach { item -> key(item) {
                when (item) {
                    ToolboxItem.PEN -> {
ToolbarButton(ToolbarIcon.PEN, "Pen", tool == EditorTool.PEN && !notes.penStyle.isBrush, ready, Color(document.color), size) { onTool(EditorTool.PEN) }
                    }
                    ToolboxItem.BRUSH -> {
ToolbarButton(ToolbarIcon.BRUSH, "Brush", tool == EditorTool.PEN && notes.penStyle.isBrush, ready, Color(notes.creativeBrushColor), size, onClick = onBrush)
                    }
                    ToolboxItem.HIGHLIGHTER -> {
ToolbarButton(ToolbarIcon.HIGHLIGHTER, "Highlighter", tool == EditorTool.HIGHLIGHTER, ready,
                Color(document.highlighterColor), size) { onTool(EditorTool.HIGHLIGHTER) }
                    }
                    ToolboxItem.ERASER -> {
ToolbarButton(ToolbarIcon.ERASER, "Eraser", tool == EditorTool.ERASER, ready, size = size) { onTool(EditorTool.ERASER) }
                    }
                    ToolboxItem.LASSO -> {
ToolbarButton(ToolbarIcon.LASSO, "Lasso", tool == EditorTool.LASSO, ready, size = size) { onTool(EditorTool.LASSO) }
                    }
                    ToolboxItem.SHAPES -> {
ToolbarButton(ToolbarIcon.SHAPE, "Shapes", tool == EditorTool.SHAPE, ready, size = size, onClick = onShapes)
                    }
                    ToolboxItem.TEXT -> {
ToolbarButton(ToolbarIcon.TEXT, "Text", tool == EditorTool.TEXT, ready, size = size) { onTool(EditorTool.TEXT) }
                    }
                    ToolboxItem.IMAGE -> {
ToolbarButton(ToolbarIcon.IMAGE, "Insert image", enabled = ready, size = size, onClick = onImage)
                    }
                    ToolboxItem.TABLE -> {
ToolbarButton(ToolbarIcon.TABLE, "Insert table", enabled = ready, size = size, onClick = onTable)
                    }
                    ToolboxItem.STICKY -> {
ToolbarButton(ToolbarIcon.STICKY, "Sticky note", enabled = ready, accent = Color(notes.stickyColor), size = size) {
    notes.addStickyNote(); if (tool != EditorTool.PEN) onTool(EditorTool.PEN)
}
                    }
                    ToolboxItem.TAPE -> {
                        StudyTapeToolbarButton(tool == EditorTool.TAPE, ready, size) { onTool(EditorTool.TAPE) }
                    }
                    ToolboxItem.LIBRARY -> {
ToolbarButton(ToolbarIcon.LIBRARY, "Library", enabled = ready, size = size, onClick = onLibrary)
                    }
                    ToolboxItem.RULER -> {
// Measuring tools: the ruler and the protractor, each shown or hidden from this menu.
            var measuring by remember { mutableStateOf(false) }
            Box {
                ToolbarButton(ToolbarIcon.RULER, "Ruler and protractor", notes.drawingInstruments.isNotEmpty(), ready,
                    size = size) { measuring = true }
                DropdownMenu(expanded = measuring, onDismissRequest = { measuring = false }) {
                    DropdownMenuItem(leadingIcon = { AppGlyph(AppIcon.RULER) }, text = { Text("Ruler") }, trailingIcon = { Checkbox(notes.showsRuler(RulerKind.STRAIGHT), null) },
                        onClick = { notes.chooseRuler(RulerKind.STRAIGHT); measuring = false })
                    RulerKind.entries.filter { it.isTriangle }.forEach { kind ->
                        DropdownMenuItem(leadingIcon = { AppGlyph(AppIcon.TRIANGLE_RULER) }, text = { Text(kind.label) },
                            trailingIcon = { Checkbox(notes.showsRuler(kind), null) },
                            onClick = { notes.chooseRuler(kind); measuring = false })
                    }
                    DropdownMenuItem(leadingIcon = { AppGlyph(AppIcon.PROTRACTOR) }, text = { Text("Protractor") }, trailingIcon = { Checkbox(notes.protractorEnabled, null) },
                        onClick = { notes.toggleProtractor(); measuring = false })
                    Text("Drag with one finger. Two fingers turn it and pinch to resize.",
                        Modifier.padding(horizontal = 16.dp, vertical = 6.dp).widthIn(max = 220.dp), style = MaterialTheme.typography.bodySmall)
                }
            }
                    }
                    ToolboxItem.SPLIT -> {
ToolbarButton(ToolbarIcon.SPLIT, if (notes.splitBook != null) "Close split screen" else "Split screen",
                notes.splitBook != null, ready, size = size, onClick = onSplit)
                    }
                    ToolboxItem.LASER -> {
ToolbarButton(ToolbarIcon.LASER, "Laser pointer", tool == EditorTool.LASER, ready, Color(0xFFFF364D), size) { onTool(EditorTool.LASER) }
                    }
                    ToolboxItem.HAND -> Unit // The hand tool belongs to the fixed controls.
                    ToolboxItem.READ_ALOUD -> {
                        val reader = LocalReader.current
                        val reading = reader?.notebookReading
                        val playing = reading != null && reading.bookId == notes.library.selectedId && reading.controller.playing
ToolbarButton(ToolbarIcon.READ_ALOUD, if (playing) "Pause reading aloud" else "Read aloud from this page", selected = playing,
                enabled = ready && reader != null, size = size) { reader?.readNotebook(notes) }
                    }
                    ToolboxItem.AUDIO -> {
ToolbarButton(ToolbarIcon.MIC, if (notes.recordingAudio) "Recording" else "Record audio", notes.recordingAudio, ready,
                Color(0xFFE5484D), size, onClick = LocalFileActions.current.record)
                    }
                }
            } }
        },
        quickToggle = {
            ToolbarButton(ToolbarIcon.QUICK_CONTROLS, if (quickControls) "Hide quick controls" else "Show quick controls",
                selected = quickControls, enabled = ready, size = size, onClick = onToggleQuickControls)
        },
        trailing = {
            ToolbarButton(ToolbarIcon.VIEW, if (viewMode) "Return to editing" else "View mode", selected = viewMode,
                enabled = ready, size = size, onClick = onViewMode)
            var more by remember { mutableStateOf(false) }
            Box {
                ToolbarButton(ToolbarIcon.MORE, "More", size = size, enabled = ready) { more = true }
                DropdownMenu(expanded = more, onDismissRequest = { more = false }, shape = RoundedCornerShape(18.dp),
                    containerColor = MaterialTheme.colorScheme.surface) {
                    moreMenu { more = false }
                    HorizontalDivider()
                    DropdownMenuItem(leadingIcon = { AppGlyph(AppIcon.SETTINGS) }, text = { Text("Customize toolbar…") },
                        onClick = { more = false; customizing = true })
                }
            }
        })
    }
    }
}

@Composable
private fun EditorNavigationMenu(notes: NoteViewModel, size: androidx.compose.ui.unit.Dp, onSearch: () -> Unit) {
    val files = LocalFileActions.current
    var expanded by remember { mutableStateOf(false) }
    var insert by remember { mutableStateOf(false) }
    val canAdd = notes.notebook.pages.size < NotebookCodec.MAX_PAGES
    Box {
        ToolbarButton(ToolbarIcon.NAVIGATION_MENU, "Navigation menu", selected = expanded, enabled = notes.ready, size = size) {
            insert = false
            expanded = true
        }
        DropdownMenu(expanded, onDismissRequest = { expanded = false }, modifier = Modifier.widthIn(min = 200.dp),
            shape = RoundedCornerShape(18.dp), containerColor = MaterialTheme.colorScheme.surface) {
            if (insert) {
                DropdownMenuItem(text = { Text("Insert") }, leadingIcon = { AppGlyph(AppIcon.BACK_ARROW) },
                    onClick = { insert = false })
                HorizontalDivider()
                DropdownMenuItem(text = { Text("Insert page before") }, leadingIcon = { AppGlyph(AppIcon.ADD_PAGE) },
                    enabled = canAdd, onClick = { expanded = false; notes.insertPage(notes.notebook.current) })
                DropdownMenuItem(text = { Text("Insert page after") }, leadingIcon = { AppGlyph(AppIcon.ADD_PAGE) },
                    enabled = canAdd, onClick = { expanded = false; notes.addPage() })
                DropdownMenuItem(text = { Text("PDF / Office as new pages…") }, leadingIcon = { AppGlyph(AppIcon.IMPORT) },
                    enabled = canAdd, onClick = { expanded = false; files.importPdfHere() })
            } else {
                DropdownMenuItem(text = { Text("Insert") }, leadingIcon = { AppGlyph(AppIcon.PLUS_SQUARE) },
                    onClick = { insert = true })
                DropdownMenuItem(text = { Text("Search") }, leadingIcon = { AppGlyph(AppIcon.SEARCH) },
                    onClick = { expanded = false; onSearch() })
            }
        }
    }
}

/** Page settings, page actions, export, and input preferences. */
@Composable
private fun MoreMenuItems(notes: NoteViewModel, close: () -> Unit, onPaper: () -> Unit, onTemplate: () -> Unit, onHeading: () -> Unit,
    onJump: () -> Unit, onExportPages: () -> Unit, onVersions: () -> Unit, onClear: () -> Unit, onDeletePage: () -> Unit,
    onFlashcards: () -> Unit,onPageLayout: () -> Unit, onKeyboardShortcuts: () -> Unit) {
    val files = LocalFileActions.current
    val document = notes.document
    val page = notes.notebook.current
    val pageCount = notes.notebook.pages.size
    val canAdd = pageCount < NotebookCodec.MAX_PAGES
    @Composable
    fun check(label: String, icon: AppIcon, value: Boolean, onChange: (Boolean) -> Unit) = DropdownMenuItem(leadingIcon = { AppGlyph(icon) }, text = { Text(label) },
        trailingIcon = { Checkbox(value, onCheckedChange = null) }, onClick = { onChange(!value) })
    @Composable
    fun header(label: String) = Text(label, Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
        style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
    Column(Modifier.widthIn(min = 260.dp)) {
        header("Page")
        DropdownMenuItem(leadingIcon = { AppGlyph(AppIcon.GRID) }, text = { Text("Change template…") }, onClick = { close(); onTemplate() })
        DropdownMenuItem(leadingIcon = { AppGlyph(AppIcon.CROP) }, text = { Text("Clip an area (picture or PDF)…") }, onClick = { close(); notes.startClipping() })
        DropdownMenuItem(leadingIcon = { AppGlyph(AppIcon.LASSO) }, text = { Text("Magic select an area…") }, onClick = { close(); notes.startMagicArea() })
        DropdownMenuItem(leadingIcon = { AppGlyph(AppIcon.TEXT) }, text = { Text("Select PDF text area…") }, onClick = { close(); notes.startPdfTextArea() })
        DropdownMenuItem(leadingIcon = { AppGlyph(AppIcon.PAGES) }, text = { Text("Paper size, colors and spacing…") }, onClick = { close(); onPaper() })
        DropdownMenuItem(leadingIcon = { AppGlyph(AppIcon.OUTLINE) }, text = { Text("Add to outline / page heading…") }, onClick = { close(); onHeading() })
        DropdownMenuItem(leadingIcon = { AppGlyph(AppIcon.ADD_PAGE) }, text = { Text("Insert page before") }, enabled = canAdd, onClick = { notes.insertPage(page); close() })
        DropdownMenuItem(leadingIcon = { AppGlyph(AppIcon.ADD_PAGE) }, text = { Text("Insert page after") }, enabled = canAdd, onClick = { notes.addPage(); close() })
        DropdownMenuItem(leadingIcon = { AppGlyph(AppIcon.COPY) }, text = { Text("Duplicate page") }, enabled = canAdd, onClick = { notes.duplicatePage(page); close() })
        DropdownMenuItem(leadingIcon = { AppGlyph(AppIcon.PAGES) }, text = { Text("Go to page…") }, onClick = { close(); onJump() })
        DropdownMenuItem(leadingIcon = { AppGlyph(AppIcon.ERASER) }, text = { Text("Clear page…") }, enabled = document.strokes.isNotEmpty(), onClick = { close(); onClear() })
        DropdownMenuItem(leadingIcon = { AppGlyph(AppIcon.TRASH) }, text = { Text("Delete page…") }, enabled = pageCount > 1, onClick = { close(); onDeletePage() })
        HorizontalDivider()
        header("Insert")
        DropdownMenuItem(leadingIcon = { AppGlyph(AppIcon.PASTE) }, text = { Text("Paste from device clipboard") },
            enabled = notes.ready && !notes.operationBusy, onClick = { close(); notes.pasteDeviceClipboard() })
        DropdownMenuItem(leadingIcon = { AppGlyph(AppIcon.LIBRARY) }, text = { Text("Flashcards / Claude Haiku…") }, onClick = { close(); onFlashcards() })
        DropdownMenuItem(leadingIcon = { AppGlyph(AppIcon.LIBRARY) }, text = { Text("AI study: chat, quiz, guided audio…") }, onClick = { close(); notes.openAIStudy() })
        DropdownMenuItem(leadingIcon = { AppGlyph(AppIcon.IMPORT) }, text = { Text("Draw with Claude…") }, onClick = { close(); notes.openClaudeDrawing() })
        DropdownMenuItem(leadingIcon = { AppGlyph(AppIcon.MIC) }, text = { Text(if (notes.recordingAudio) "Stop recording and save" else "Record audio") },
            enabled = notes.ready, onClick = { close(); if (notes.recordingAudio) notes.stopAudio() else files.record() })
        DropdownMenuItem(leadingIcon = { AppGlyph(AppIcon.TEXT) }, text = { Text("Transcribe audio…") }, enabled = notes.ready && !notes.recordingAudio,
            onClick = { close()
                val selected = notes.selection.singleOrNull()?.takeIf { notes.document.strokes.getOrNull(it)?.tool == InkTool.AUDIO }
                notes.openTranscription(selected ?: notes.document.strokes.indexOfLast { it.tool == InkTool.AUDIO }.takeIf { it >= 0 }) })
        DropdownMenuItem(leadingIcon = { AppGlyph(AppIcon.MIC) }, text = { Text("Audio file (up to 3 MB)…") }, onClick = { close(); files.importAudio() })
        DropdownMenuItem(leadingIcon = { AppGlyph(AppIcon.IMPORT) }, text = { Text("PDF / Office as new pages…") }, enabled = canAdd, onClick = { close(); files.importPdfHere() })
        DropdownMenuItem(leadingIcon = { AppGlyph(AppIcon.IMAGE) }, text = { Text("PDF / Office page on this page…") },
            enabled = notes.ready && !notes.operationBusy, onClick = { close(); files.placeDocumentPages() })
        DropdownMenuItem(leadingIcon = { AppGlyph(AppIcon.LINK) }, text = { Text("Attach PDF / Office file…") },
            enabled = notes.ready && !notes.operationBusy, onClick = { close(); files.attachDocument() })
        DropdownMenuItem(leadingIcon = { AppGlyph(AppIcon.TEXT) }, text = { Text("Recognize page text (offline)") }, onClick = { notes.recognizePage(); close() })
        DropdownMenuItem(leadingIcon = { AppGlyph(AppIcon.PLAY) }, text = { Text("Read aloud from this page") }, onClick = { close(); notes.startReadAloud() })
        val reader = LocalReader.current
        DropdownMenuItem(leadingIcon = { AppGlyph(AppIcon.EYE) }, text = { Text("Explain and listen in the reader") },
            enabled = reader != null && document.pdfSource() != null, onClick = { close(); reader?.openCurrentPage(notes) })
        check("Layers", AppIcon.FRONT, notes.showLayers) { notes.toggleLayers() }
        check("Scientific calculator", AppIcon.GRID, notes.showCalculator) { notes.toggleCalculator() }
        check("Math symbols, Greek letters and constants", AppIcon.TEXT, notes.showMathBar) { notes.toggleMathBar() }
        HorizontalDivider()
        header("Export")
        DropdownMenuItem(leadingIcon = { AppGlyph(AppIcon.UNDO) }, text = { Text("Recovery points…") }, onClick = { close(); onVersions() })
        DropdownMenuItem(leadingIcon = { AppGlyph(AppIcon.EXPORT) }, text = { Text("Export…") }, onClick = { close(); onExportPages() })
        DropdownMenuItem(leadingIcon = { AppGlyph(AppIcon.SHARE) }, text = { Text("Share notebook as PDF…") }, onClick = { close(); notes.shareExport("pdf") })
        DropdownMenuItem(leadingIcon = { AppGlyph(AppIcon.SHARE) }, text = { Text("Share this page as image…") }, onClick = { close(); notes.shareExport("png") })
        HorizontalDivider()
        header("Google Drive")
        DropdownMenuItem(leadingIcon = { AppGlyph(AppIcon.QR) }, text = { Text("Share link with QR code…") }, onClick = { close(); notes.shareLink("pdf") })
        DropdownMenuItem(leadingIcon = { AppGlyph(AppIcon.LINK) }, text = { Text("Share this page as a link…") }, onClick = { close(); notes.shareLink("page") })
        DropdownMenuItem(leadingIcon = { AppGlyph(AppIcon.SYNC) }, text = { Text(if (notes.cloudEnabled) "Sync now" else "Set up sync…") },
            onClick = { close(); if (notes.cloudEnabled) notes.syncNow() else notes.showCloudDialog = true })
        DropdownMenuItem(leadingIcon = { AppGlyph(AppIcon.SYNC) }, text = { Text("Sync settings…") }, onClick = { close(); notes.showCloudDialog = true })
        HorizontalDivider()
        header("View and input")
        check("Zoom writing box", AppIcon.SEARCH, notes.zoomWriting) { notes.toggleZoomWriting() }
        check("Continuous pages", AppIcon.PAGES, notes.continuousPages) { notes.selectContinuousPages(it) }
        DropdownMenuItem(leadingIcon={AppGlyph(AppIcon.PAGES)},text={Text("Scroll and layout…")},
            onClick={close();onPageLayout()})
        DropdownMenuItem(leadingIcon = { AppGlyph(AppIcon.FIT) }, text = { Text("Fit page to screen") }, onClick = { notes.fitPage(); close() })
        if (!notes.penStyle.isBrush) {
            check("Hold to draw shape", AppIcon.SHAPE, notes.holdToShape) { notes.selectHoldToShape(it) }
            check("Auto shapes while writing", AppIcon.SHAPE, notes.autoShapes) { notes.selectAutoShapes(it) }
        }
        check("Scribble to erase", AppIcon.ERASER, notes.scribbleToErase) { notes.selectScribbleToErase(it) }
        // Tapping cycles through the languages; the menu stays open so the choice is visible.
        DropdownMenuItem(leadingIcon = { AppGlyph(AppIcon.TEXT) },
            text = { Text("Handwriting language: ${HandwritingToText.languageName(notes.handwritingLanguage)}") },
            onClick = { notes.selectHandwritingLanguage(HandwritingToText.nextLanguage(notes.handwritingLanguage)) })
        check("Circle to lasso", AppIcon.LASSO, notes.circleToLasso) { notes.selectCircleToLasso(it) }
        check("Snap to angle", AppIcon.PROTRACTOR, notes.snapToAngle) { notes.selectSnapToAngle(it) }
        check("Snap objects to align", AppIcon.GRID, notes.snapObjectAlign) { notes.selectSnapObjectAlign(it) }
        check("Snap to aspect ratio", AppIcon.RECTANGLE, notes.snapToAspectRatio) { notes.selectSnapToAspectRatio(it) }
        check("S Pen only (fingers scroll)", AppIcon.PEN, notes.stylusOnly) { notes.selectStylusOnly(it) }
        check("Double-tap to zoom", AppIcon.SEARCH, notes.doubleTapZoom) { notes.selectDoubleTapZoom(it) }
        check("Two-/three-finger double-tap Undo/Redo", AppIcon.UNDO, notes.fingerUndoRedo) { notes.selectFingerUndoRedo(it) }
        DropdownMenuItem(leadingIcon = { AppGlyph(AppIcon.SETTINGS) }, text = { Text("Keyboard shortcuts…") },
            onClick = { close(); onKeyboardShortcuts() })
        check("Palm rejection", AppIcon.HAND, notes.palmRejection) { notes.selectPalmRejection(it) }
        check("Low-latency ink", AppIcon.PEN, notes.lowLatencyInk) { notes.selectLowLatencyInk(it) }
        check("Drawing stats", AppIcon.CHART, notes.showDrawingStats) { notes.selectShowDrawingStats(it) }
        DropdownMenuItem(leadingIcon = { AppGlyph(AppIcon.UNLOCK) }, text = { Text("Unlock objects…") }, onClick = { close(); notes.startUnlockMode() })
    }
}

/** Floating options for the current tool, or actions for the current selection. */
@Composable
private fun ToolQuickBar(notes: NoteViewModel, tool: EditorTool, modifier: Modifier, shapeKind: ShapeKind, onShapeKind: (ShapeKind) -> Unit,
    onCustomColor: () -> Unit, onPenPanel: () -> Unit, onHighlighterPanel: () -> Unit, onEraserPanel: () -> Unit,
    onClear: () -> Unit, onShapes: () -> Unit, onSelectionPanel: () -> Unit, onRotate: () -> Unit, onCrop: () -> Unit,
    onLibrary: () -> Unit, onEditText: (Int) -> Unit, onEditTable: (Int) -> Unit, onTranscribe: (Ink) -> Unit,
    textFormat: TextFormat, onTextFormat: (TextFormat) -> Unit, typing: Boolean, onTextDone: () -> Unit) {
    val document = notes.document
    if (!notes.ready || tool == EditorTool.HAND) return
    val scroll = rememberScrollState()
    QuickAccessBar(modifier.widthIn(max = 900.dp)) {
        Row(Modifier.horizontalScroll(scroll), verticalAlignment = Alignment.CenterVertically) {
            when (tool) {
                EditorTool.TAPE -> {
                    CustomColorSwatch(onCustomColor)
                    TAPE_COLORS.forEach { (name, color) -> ColorSwatch(color,
                        notes.tapeColor == color.toArgb(), "$name tape") { notes.selectTapeColor(color.toArgb()) } }
                    listOf(20f, 40f, 60f, 100f).forEach { width ->
                        WidthPreset(width / 10f, notes.tapeWidth == width, Color(notes.tapeColor),
                            "Tape width ${width.toInt()}") { notes.selectTapeWidth(width) }
                    }
                    StudyTapePatternMenu(notes.tapePattern, notes.tapeColor, notes::selectTapePattern)
                    QuickText("Reveal all", icon = AppIcon.CHECK) { notes.revealStudyTapes(true) }
                    QuickText("Hide all", icon = AppIcon.LOCK) { notes.revealStudyTapes(false) }
                }
                EditorTool.PEN -> {
                    val ink = notes.penColor
                    LinePatternPicker(notes.penLineStyle, notes::selectPenLineStyle, compact = true)
                    QuickDivider()
                    val widths = if (notes.penStyle.isBrush) BRUSH_WIDTHS else PEN_WIDTHS
                    widths.forEach { w -> WidthPreset(w, kotlin.math.abs(notes.penWidth - w) < 0.05f, Color(ink)) { notes.selectPenWidth(w) } }
                    QuickDivider()
                    PEN_COLORS.forEach { (name, color) ->
                        ColorSwatch(color, (color.toArgb() and 0xFFFFFF) == (ink and 0xFFFFFF), "$name ink") {
                            notes.selectPenColor(withInkRgb(ink, color.toArgb()))
                        }
                    }
                    CustomColorSwatch(onCustomColor)
                    QuickDivider()
                    ToolbarButton(ToolbarIcon.SETTINGS, "Pen and brush settings", onClick = onPenPanel)
                }
                EditorTool.HIGHLIGHTER -> {
                    QuickText("Straight line", selected = notes.straightHighlighter, icon = AppIcon.LINE_STYLE) {
                        notes.selectStraightHighlighter(!notes.straightHighlighter)
                    }
                    var showOpacity by remember { mutableStateOf(false) }
                    Box {
                        val opacity = sliderPercentText((document.highlighterColor ushr 24) / 255f, .01f..1f)
                        QuickText("Opacity $opacity$MENU_ARROW", onClick = { showOpacity = true })
                        DropdownMenu(showOpacity, onDismissRequest = { showOpacity = false }) {
                            Box(Modifier.width(240.dp).padding(horizontal = 16.dp)) {
                                OpacityControl(document.highlighterColor, onColor = notes::selectHighlighterColor)
                            }
                        }
                    }
                    QuickDivider()
                    PEN_WIDTHS.forEach { w ->
                        WidthPreset(w * 2.2f, kotlin.math.abs(notes.highlighterWidthSetting - w) < 0.05f, Color(document.highlighterColor),
                            "Highlighter width ${w.toInt()}") { notes.selectHighlighterWidth(w) }
                    }
                    QuickDivider()
                    HIGHLIGHTER_COLORS.forEach { (name, color) ->
                        val argb = (color.toArgb() and 0xFFFFFF) or (document.highlighterColor and 0xFF000000.toInt())
                        ColorSwatch(color, (document.highlighterColor and 0xFFFFFF) == (color.toArgb() and 0xFFFFFF), "$name highlighter") {
                            notes.selectHighlighterColor(argb)
                        }
                    }
                    CustomColorSwatch(onCustomColor)
                    QuickDivider()
                    ToolbarButton(ToolbarIcon.SETTINGS, "Highlighter settings", onClick = onHighlighterPanel)
                }
                EditorTool.ERASER -> {
                    ERASER_SIZES.forEach { size ->
                        WidthPreset(size / 3f, notes.eraserSize == size, MaterialTheme.colorScheme.onSurfaceVariant) {
                            notes.selectEraser(notes.pixelEraser, size)
                        }
                    }
                    QuickDivider()
                    EraserModePicker(notes.pixelEraser) { notes.selectEraser(it, notes.eraserSize) }
                    QuickDivider()
                    QuickText("Options$MENU_ARROW", icon = AppIcon.SETTINGS, onClick = onEraserPanel)
                    QuickText("Clear page", icon = AppIcon.ERASER, enabled = document.strokes.isNotEmpty(), onClick = onClear)
                }
                EditorTool.LASSO -> SelectionQuickItems(notes, onCustomColor, onSelectionPanel, onRotate, onCrop, onLibrary, onEditText, onEditTable, onTranscribe)
                EditorTool.SHAPE -> {
                    // Recent shapes, as in Notewise: tap one, then drag on the page to draw it.
                    (listOf(shapeKind) + notes.recentShapes.filter { it != shapeKind }).take(5).forEach { kind ->
                        val chosen = kind == shapeKind
                        Box(Modifier.size(40.dp).clip(RoundedCornerShape(10.dp))
                            .background(if (chosen) MaterialTheme.colorScheme.primaryContainer else Color.Transparent)
                            .clickable { onShapeKind(kind) }
                            .semantics { contentDescription = kind.label }, contentAlignment = Alignment.Center) {
                            ShapeIcon(kind, if (chosen) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface)
                        }
                    }
                    QuickText("All shapes$MENU_ARROW", icon = AppIcon.TABLE, onClick = onShapes)
                    QuickDivider()
                    shapePalette.take(6).forEach { color ->
                        ColorSwatch(Color(color), notes.shapeStyle.border == color, "Shape color") {
                            notes.selectShapeStyle(notes.shapeStyle.copy(border = color))
                        }
                    }
                    CustomColorSwatch(onCustomColor)
                    QuickDivider()
                    listOf(2f, 4f, 8f).forEach { w ->
                        WidthPreset(w, notes.shapeStyle.width == w, Color(notes.shapeStyle.border)) {
                            notes.selectShapeStyle(notes.shapeStyle.copy(width = w))
                        }
                    }
                    QuickDivider()
                    QuickText("Fill", icon = AppIcon.FILL, selected = notes.shapeStyle.fill != null) {
                        val style = notes.shapeStyle
                        notes.selectShapeStyle(style.copy(fill = if (style.fill == null) (style.border and 0xFFFFFF) or (56 shl 24) else null))
                    }
                }
                EditorTool.TEXT -> {
                    if (typing) { QuickText("Done", icon = AppIcon.CHECK, selected = true, onClick = onTextDone); QuickDivider() }
                    // Notewise: make a text block, then write in it by hand to convert it into typed text.
                    QuickText("Write by hand", icon = AppIcon.PEN) {
                        val c = notes.visibleCenter
                        notes.startWritingNewText(InkPoint((c.x - 0.25f).coerceAtLeast(0.05f), (c.y - 0.15f).coerceAtLeast(0.05f)), textFormat.size)
                    }
                    QuickDivider()
                    TextFormatBar(textFormat, onTextFormat, onCustomColor)
                }
                EditorTool.LASER -> Text("Laser pointer: drawings fade away.", Modifier.padding(horizontal = 8.dp),
                    style = MaterialTheme.typography.bodyMedium)
                EditorTool.HAND -> Unit
            }
        }
    }
}

@Composable
private fun SelectionQuickItems(notes: NoteViewModel, onCustomColor: () -> Unit, onSelectionPanel: () -> Unit,
    onRotate: () -> Unit, onCrop: () -> Unit, onLibrary: () -> Unit, onEditText: (Int) -> Unit, onEditTable: (Int) -> Unit, onTranscribe: (Ink) -> Unit) {
    val document = notes.document
    val selection = notes.selection
    if (selection.isEmpty()) {
        val options = notes.selectionOptions
        QuickText("Freeform", icon = AppIcon.LASSO, selected = !options.rectangle) { notes.selectSelectionOptions(options.copy(rectangle = false)) }
        QuickText("Rectangle", icon = AppIcon.RECTANGLE, selected = options.rectangle) { notes.selectSelectionOptions(options.copy(rectangle = true)) }
        QuickText("Magic select an area", icon = AppIcon.LASSO, enabled = !notes.operationBusy, onClick = notes::startMagicArea)
        QuickDivider()
        QuickText("Screenshot", icon = AppIcon.SCREENSHOT, selected = notes.lassoScreenshot) {
            notes.selectLassoScreenshot(!notes.lassoScreenshot)
        }
        QuickText("Select all", icon = AppIcon.SELECT_ALL) { notes.selectAll() }
        QuickText("Paste", icon = AppIcon.PASTE, enabled = notes.canPaste) { notes.pasteSelection() }
        QuickText("Paste from device", icon = AppIcon.PASTE, enabled = notes.ready && !notes.operationBusy,
            onClick = notes::pasteDeviceClipboard)
        QuickText("Options$MENU_ARROW", icon = AppIcon.SETTINGS, onClick = onSelectionPanel)
        return
    }
    val single = selection.singleOrNull()?.let { document.strokes.getOrNull(it) }
    val unlocked = selection.any { document.strokes.getOrNull(it)?.locked == false }
    when (single?.tool) {
        InkTool.TABLE -> QuickText("Edit table", icon = AppIcon.TABLE, enabled = !single.locked) { onEditTable(selection.single()) }
        InkTool.TEXT -> {
            QuickText("Edit text", icon = AppIcon.TEXT, enabled = !single.locked) { onEditText(selection.single()) }
            QuickText("Write by hand", icon = AppIcon.PEN, enabled = !single.locked) { notes.startWritingInto(selection.single()) }
            if (!single.locked) {
                QuickDivider()
                TextFormatBar(TextFormat.of(single), { notes.restyleText(selection.single(), it) }, onCustomColor)
                QuickDivider()
            }
        }
        InkTool.IMAGE -> {
            QuickText("Crop", icon = AppIcon.CROP, enabled = !single.locked, onClick = onCrop)
            QuickText("Flip", icon = AppIcon.FLIP_HORIZONTAL, enabled = !single.locked) { notes.flipSelectedImage(true) }
        }
        InkTool.AUDIO -> {
            QuickText("Play", icon = AppIcon.PLAY) { notes.playAudio(selection.single()) }
            QuickText("Transcribe", icon = AppIcon.TEXT, enabled = !notes.operationBusy && !notes.recordingAudio) { onTranscribe(single) }
        }
        else -> Unit
    }
    QuickText("Copy", icon = AppIcon.COPY) { notes.copySelection() }
    QuickText("Cut", icon = AppIcon.CUT, enabled = unlocked) { notes.copySelection(true) }
    QuickText("Delete", icon = AppIcon.TRASH, enabled = unlocked) { notes.deleteSelection() }
    QuickText("Rotate", icon = AppIcon.ROTATE, enabled = unlocked, anchorName="Rotate selection", onClick = onRotate)
    QuickText("Front", icon = AppIcon.FRONT, enabled = unlocked) { notes.arrangeSelection(true) }
    QuickText("Back", icon = AppIcon.BACK_LAYER, enabled = unlocked) { notes.arrangeSelection(false) }
    QuickText(if (unlocked) "Lock" else "Unlock") { notes.lockSelection(unlocked) }
    QuickText("Save to library", icon = AppIcon.LIBRARY, onClick = onLibrary)
    QuickDivider()
    PEN_COLORS.take(5).forEach { (name, color) ->
        ColorSwatch(color, false, "Recolor $name", size = 24.dp) { notes.recolorSelection(color.toArgb()) }
    }
    CustomColorSwatch(onCustomColor)
}

/** Separate page and zoom controls share the bottom-left capsule. */
@Composable
private fun PageIndicator(notes: NoteViewModel, zoomState: FloatState, modifier: Modifier, onGoToPage: () -> Unit) {
    val zoom = zoomState.floatValue
    val page = notes.notebook.current
    val count = notes.notebook.pages.size
    var zoomMenu by remember { mutableStateOf(false) }
    Surface(modifier, shape = RoundedCornerShape(20.dp), tonalElevation = 2.dp, shadowElevation = 3.dp,
        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.95f)) {
        Row(Modifier.height(46.dp).padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = onGoToPage, enabled = notes.ready, contentPadding = PaddingValues(horizontal = 8.dp),
                modifier = Modifier.semantics { contentDescription = "Go to page" }) {
                Column(Modifier.widthIn(min = 36.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("${page + 1}", style = MaterialTheme.typography.labelMedium)
                    HorizontalDivider(Modifier.width(28.dp))
                    Text("$count", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            VerticalDivider(Modifier.height(26.dp))
            Box {
                TextButton(onClick = { zoomMenu = true }, enabled = notes.ready, contentPadding = PaddingValues(horizontal = 8.dp),
                    modifier = Modifier.semantics { contentDescription = "Zoom level" }) {
                    if (notes.zoomLocked) {
                        AppGlyph(AppIcon.LOCK, Modifier.size(14.dp), description = "Zoom locked")
                        Spacer(Modifier.width(4.dp))
                    }
                    Text("${(zoom * 100).roundToInt()}%", style = MaterialTheme.typography.labelMedium)
                }
                DropdownMenu(zoomMenu, { zoomMenu = false }) {
                    listOf(50, 100, 200, 300, 400, 500, 600).forEach { percent ->
                        val selected = (zoom * 100).roundToInt() == percent
                        DropdownMenuItem(text = { Text("$percent%") }, enabled = !notes.zoomLocked,
                            trailingIcon = { if (selected) AppGlyph(AppIcon.CHECK, description = "Current zoom") }, onClick = {
                            zoomMenu = false
                            notes.selectZoomLevel(percent / 100f)
                        })
                    }
                    HorizontalDivider()
                    DropdownMenuItem(text = { Text("Fit page") }, enabled = !notes.zoomLocked,
                        onClick = { zoomMenu = false; notes.fitPage() })
                    DropdownMenuItem(text = { Text("Zoom to fit content") }, enabled = !notes.zoomLocked,
                        leadingIcon = { AppGlyph(AppIcon.FIT) },
                        onClick = { zoomMenu = false; notes.zoomToPageContent() })
                    DropdownMenuItem(text = { Text(if (notes.zoomLocked) "Unlock zoom" else "Lock zoom") },
                        leadingIcon = { AppGlyph(if (notes.zoomLocked) AppIcon.UNLOCK else AppIcon.LOCK) },
                        onClick = { zoomMenu = false; notes.toggleZoomLock(zoom) })
                }
            }
        }
    }
}

/** Editor and split pane side by side in landscape, one above the other in portrait. */
@Composable
private fun SplitContainer(split: Boolean, modifier: Modifier, second: @Composable (Modifier) -> Unit,
    first: @Composable (Modifier) -> Unit) {
    if (!split) { first(modifier); return }
    val windowSize = androidx.compose.ui.platform.LocalWindowInfo.current.containerSize
    if (windowSize.width >= windowSize.height) Row(modifier) {
        first(Modifier.weight(1f).fillMaxHeight())
        VerticalDivider(color = MaterialTheme.colorScheme.outline)
        second(Modifier.weight(1f).fillMaxHeight())
    } else Column(modifier) {
        first(Modifier.weight(1f).fillMaxWidth())
        HorizontalDivider(color = MaterialTheme.colorScheme.outline)
        second(Modifier.weight(1f).fillMaxWidth())
    }
}
