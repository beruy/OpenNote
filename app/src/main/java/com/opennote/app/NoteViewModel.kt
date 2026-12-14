package com.opennote.app

import android.app.Application
import android.content.Context
import android.net.Uri
import java.util.UUID
import android.os.Handler
import android.os.Looper
import android.util.AtomicFile
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.edit
import androidx.lifecycle.AndroidViewModel
import java.io.File
import java.io.FileNotFoundException
import java.util.concurrent.Executors

class NoteViewModel(application: Application) : AndroidViewModel(application) {
    init { VideoMedia.initialize(application); TextFonts.initialize(application); PdfDocuments.initialize(application); PdfTiles.initialize(application); PdfMetadata.initialize(application) }
    private val preferences = application.getSharedPreferences("editor_preferences", Context.MODE_PRIVATE).also { prefs ->
        // Retire the experimental second rendering path on existing installations too.
        if (!prefs.getBoolean("stable_ink_default_applied", false)) prefs.edit {
            putBoolean("low_latency_ink", false); putBoolean("stable_ink_default_applied", true)
        }
        // As in Notewise: pages follow one another downwards and a finger scrolls them while the
        // pen writes. Applied once to existing installs too; both can be switched off in the ⋯ menu.
        if (!prefs.getBoolean("scroll_defaults_applied", false)) prefs.edit {
            putBoolean("continuous_pages", true); putBoolean("stylus_only", true); putBoolean("scroll_defaults_applied", true)
        }
    }
    var zoomWriting by mutableStateOf(false)
        private set
    var writingWindow by mutableStateOf(SelectionBounds(0.05f, 0.1f, 0.45f, 0.2f))
        private set
    fun toggleZoomWriting() { zoomWriting = !zoomWriting }
    fun fitWritingArea(width: Float, height: Float) {
        writingWindow = fitWritingWindow(writingWindow, document.pageSize, width, height)
    }
    fun moveWritingArea(dx: Float, dy: Float) {
        writingWindow = moveWritingWindow(writingWindow, if (dy != 0f) 0.05f - writingWindow.minX else dx, dy)
    }

    var toolboxOrder by mutableStateOf(decodeToolboxOrder(preferences.getString("toolbox_order", "").orEmpty()))
        private set
    var toolbarPosition by mutableStateOf(decodeToolbarPosition(preferences.getString("toolbar_position", null)))
        private set
    fun selectToolbarPosition(position: ToolbarPosition) {
        toolbarPosition = position
        preferences.edit { putString("toolbar_position", position.name) }
    }
    var hiddenTools by mutableStateOf(decodeHiddenTools(preferences.getString("toolbox_hidden", "").orEmpty()))
        private set
    fun moveTool(item: ToolboxItem, delta: Int) {
        toolboxOrder = movedToolboxItem(toolboxOrder, item, delta)
        preferences.edit { putString("toolbox_order", toolboxOrder.joinToString(",") { it.name }) }
    }
    fun setToolVisible(item: ToolboxItem, visible: Boolean) {
        if (item == ToolboxItem.HAND) return
        hiddenTools = if (visible) hiddenTools - item else hiddenTools + item
        preferences.edit { putString("toolbox_hidden", hiddenTools.joinToString(",") { it.name }) }
    }
    fun resetToolbox() {
        selectToolbarPosition(ToolbarPosition.TOP)
        toolboxOrder = decodeToolboxOrder(""); hiddenTools = emptySet()
        preferences.edit { remove("toolbox_order"); remove("toolbox_hidden") }
    }

    var shapeStyle by mutableStateOf(ShapeStyle(
        border = preferences.getInt("shape_border", 0xFF2456D9.toInt()),
        width = preferences.getFloat("shape_width", 4f).coerceIn(1f, 40f),
        line = ShapeLineStyle.entries.getOrElse(preferences.getInt("shape_line", 0)) { ShapeLineStyle.SOLID },
        fill = if (preferences.getBoolean("shape_has_fill", preferences.getBoolean("fill_shapes", false)))
            preferences.getInt("shape_fill", 0xFFFFB300.toInt()) else null,
        startHead = LineHead.entries.getOrElse(preferences.getInt("shape_start_head", 0)) { LineHead.DEFAULT },
        endHead = LineHead.entries.getOrElse(preferences.getInt("shape_end_head", 0)) { LineHead.DEFAULT },
        squareCaps = preferences.getBoolean("shape_square_caps", false),
        show3dLines = preferences.getBoolean("shape_show_3d", true)))
        private set
    var shapeKind by mutableStateOf(ShapeKind.entries.getOrNull(preferences.getInt("shape_kind", ShapeKind.RECTANGLE.ordinal))
        ?.takeIf { it.drawable } ?: ShapeKind.RECTANGLE)
        private set
    var shapeDetail by mutableFloatStateOf(preferences.getFloat("shape_detail", 0.5f).takeIf { it.isFinite() && it in 0f..1f } ?: 0.5f)
        private set
    var shapeCorners by mutableIntStateOf(preferences.getInt("shape_corners", 5).takeIf { it in 3..10000 } ?: 5)
        private set
    var shapeRotation by mutableFloatStateOf(preferences.getFloat("shape_rotation", 0f).takeIf { it.isFinite() && it in -kotlin.math.PI.toFloat()..kotlin.math.PI.toFloat() } ?: 0f)
        private set
    fun selectShapeDefaults(kind: ShapeKind, detail: Float, corners: Int, rotation: Float) {
        if (!kind.drawable || !detail.isFinite() || detail !in 0f..1f || corners !in 3..10000 ||
            !rotation.isFinite() || rotation !in -kotlin.math.PI.toFloat()..kotlin.math.PI.toFloat()) return
        shapeKind = kind; shapeDetail = detail; shapeCorners = corners; shapeRotation = rotation
        preferences.edit {
            putInt("shape_kind", kind.ordinal); putFloat("shape_detail", detail)
            putInt("shape_corners", corners); putFloat("shape_rotation", rotation)
        }
    }
    fun selectShapeStyle(style: ShapeStyle) {
        shapeStyle = style
        preferences.edit {
            putInt("shape_border", style.border); putFloat("shape_width", style.width)
            putInt("shape_line", style.line.ordinal); putBoolean("shape_has_fill", style.fill != null)
            putInt("shape_start_head", style.startHead.ordinal); putInt("shape_end_head", style.endHead.ordinal)
            putBoolean("shape_square_caps", style.squareCaps); putBoolean("shape_show_3d", style.show3dLines)
            style.fill?.let { putInt("shape_fill", it) }
        }
    }
    fun replaceShape(index: Int, ink: Ink) {
        val previous = document.strokes.getOrNull(index)?.takeUnless { it.locked } ?: return
        val next=if (ink.isBrushShape) ink.withShapeOutline(requireNotNull(ink.shape), document.pageSize)
            else ink.withCurvePressureFrom(previous,document.pageSize)
        change(if (next.shape?.connector != null) document.replaceConnectorShape(index,next)
            else document.replace(mapOf(index to next)), keepSelection = true)
    }
    fun addConnector(source: Int, side: Int, destination: Int?, destinationSide: Int, end: InkPoint) {
        val next=document.connect(source,side,destination,destinationSide,end)
        if (next == document) return
        change(next)
        placedObjects(setOf(document.strokes.lastIndex))
    }
    internal data class CanvasLinkEdit(val book: String, val page: Int, val ink: Ink)
    internal var canvasLinkEdit by mutableStateOf<CanvasLinkEdit?>(null)
        private set
    internal fun editCanvasLink(index: Int) {
        val book = library.selectedId ?: return
        val ink = document.strokes.getOrNull(index)?.takeIf { it.canCarryCanvasLink && !it.locked } ?: return
        if (!operationBusy) canvasLinkEdit = CanvasLinkEdit(book, notebook.current, ink)
    }
    internal fun dismissCanvasLinkEditor() { canvasLinkEdit = null }
    internal fun openNotebookLink(value: String): Boolean {
        pdfPageLinkAnchor(value)?.let { anchor ->
            if (operationBusy) { showMessage("Wait for the current operation."); return true }
            val target = notebook.pages.indexOfFirst { it.linkAnchor == anchor }
            if (target < 0) showMessage("Page unavailable")
            else {
                if (target == notebook.current) fitPage()
                openPage(target)
            }
            return true
        }
        val id = notebookLinkId(value) ?: return false
        if (operationBusy) { showMessage("Wait for the current operation."); return true }
        if (library.books.none { it.id == id && !library.isNotebookTrashed(it) }) {
            showMessage("Notebook unavailable")
            return true
        }
        val anchor = notebookLinkAnchor(value)
        withLoadedBook(id) { target ->
            val targetPage = if (anchor == null) -1 else target.notebook.pages.indexOfFirst { it.linkAnchor == anchor }
            if (anchor != null && targetPage < 0) showMessage("Page unavailable")
            else {
                openLoadedNotebook(id)
                if (targetPage >= 0) openPage(targetPage)
            }
        }
        return true
    }
    internal fun savePageLink(bookId: String, page: NoteDocument) {
        val edit = canvasLinkEdit ?: return
        if (operationBusy || library.selectedId != edit.book || notebook.current != edit.page ||
            document.strokes.none { it === edit.ink }) return
        val target = library.books.firstOrNull { it.id == bookId && it.loaded && !library.isNotebookTrashed(it) } ?: return
        val index = target.notebook.pages.indexOfFirst { it === page }
        if (index < 0) { showMessage("Page changed. Select it again."); return }
        val anchor = page.linkAnchor ?: UUID.randomUUID().toString()
        library = library.copy(books = library.books.map { book ->
            if (book.id != bookId) book else book.copy(notebook = book.notebook.copy(
                pages = book.notebook.pages.mapIndexed { i, p -> if (i == index) p.copy(linkAnchor = anchor) else p })).editedNow()
        })
        saveCanvasLink("opennote://notebook/$bookId#$anchor")
    }
    internal fun saveCanvasLink(address: String?) {
        val edit = canvasLinkEdit ?: return
        if (operationBusy || address != null && canvasLinkAddress(address) != address) return
        canvasLinkEdit = null
        val index = if (library.selectedId == edit.book && notebook.current == edit.page)
            document.strokes.indexOfFirst { it === edit.ink } else -1
        if (index < 0) { showMessage("The linked object changed. Select it and try again."); return }
        change(document.replace(mapOf(index to edit.ink.copy(linkUrl = address))), keepSelection = true)
    }
    /** Most recently used shape kinds, newest first, shown in the shape tool's quick bar. */
    var recentShapes by mutableStateOf(preferences.getString("recent_shapes", "").orEmpty().split(',')
        .mapNotNull { it.toIntOrNull()?.let(ShapeKind.entries::getOrNull) }.filter { it.drawable }.distinct()
        .ifEmpty { listOf(ShapeKind.ELLIPSE, ShapeKind.TRIANGLE, ShapeKind.RECTANGLE, ShapeKind.STAR) })
        private set
    fun useShape(kind: ShapeKind) {
        if (!kind.drawable) return
        recentShapes = (listOf(kind) + recentShapes.filter { it != kind }).take(5)
        preferences.edit { putString("recent_shapes", recentShapes.joinToString(",") { it.ordinal.toString() }) }
    }
    var stylusOnly by mutableStateOf(preferences.getBoolean("stylus_only", true))
        private set

    fun selectStylusOnly(enabled: Boolean) {
        stylusOnly = enabled
        preferences.edit { putBoolean("stylus_only", enabled) }
    }

    /** Holding the pen still at the end of a stroke turns it into a clean shape. */
    /** Scribbling back and forth over writing erases it (Notewise "scribble to erase"). */
    private var penScribbleToErase by mutableStateOf(preferences.getBoolean("scribble_to_erase", false))
    private var brushScribbleToErase by mutableStateOf(preferences.getBoolean("brush_scribble_to_erase", penScribbleToErase))
    val scribbleToErase: Boolean get() = if (penStyle.isBrush) brushScribbleToErase else penScribbleToErase
    fun selectScribbleToErase(enabled: Boolean) {
        if (penStyle.isBrush) {
            brushScribbleToErase = enabled
            preferences.edit { putBoolean("brush_scribble_to_erase", enabled) }
        } else {
            penScribbleToErase = enabled
            preferences.edit {
                if (!preferences.contains("brush_scribble_to_erase")) putBoolean("brush_scribble_to_erase", brushScribbleToErase)
                putBoolean("scribble_to_erase", enabled)
            }
        }
    }

    var circleToLasso by mutableStateOf(preferences.getBoolean("circle_to_lasso", true))
        private set
    var lassoScreenshot by mutableStateOf(preferences.getBoolean("lasso_screenshot", false))
        private set
    fun selectLassoScreenshot(enabled: Boolean) {
        lassoScreenshot = enabled
        if (enabled) selection = emptySet()
        preferences.edit { putBoolean("lasso_screenshot", enabled) }
    }
    fun selectCircleToLasso(enabled: Boolean) {
        circleToLasso = enabled
        preferences.edit { putBoolean("circle_to_lasso", enabled) }
    }

    // ---- Handwriting to text ----
    /** The text box that pen writing is turned into text for, while "Write by hand" is on. */
    var writingInto by mutableStateOf<Int?>(null)
        private set
    /** Handwriting waiting to be turned into text (indices on the current page). */
    private val pendingWriting = mutableListOf<Int>()
    private var recognizing = false
    private val recognizeLater = Runnable { recognizePendingWriting() }

    /** Starts "Write by hand" for a text box: words written with the pen are typed into it. */
    fun startWritingInto(index: Int) {
        if (document.strokes.getOrNull(index)?.let { it.tool == InkTool.TEXT && !it.locked } != true) return
        finishWriting()
        writingInto = index
        selection = emptySet()
    }
    /** A new empty text box at [at] (normalized), ready to be written into by hand. */
    fun startWritingNewText(at: InkPoint, size: Float = 28f) {
        if (!ready) return
        val page = document.pageSize
        val w = 0.5f.coerceAtMost(1f - at.x).coerceAtLeast(0.2f)
        val h = textBoxHeight("A", size, w, page)
        val left = at.x.coerceIn(0f, 1f - w); val top = at.y.coerceIn(0f, 1f - h)
        val index = document.strokes.size
        change(document.add(Ink(objectPoints(left, top, left + w, top + h), document.color, size, InkTool.TEXT, text = "")))
        startWritingInto(index)
    }
    /** Ends "Write by hand"; writing not yet turned into text is converted first. */
    fun finishWriting() {
        main.removeCallbacks(recognizeLater)
        if (pendingWriting.isNotEmpty()) recognizePendingWriting(closeAfter = true) else closeWriting()
    }
    private fun closeWriting() {
        val index = writingInto
        writingInto = null
        // An empty box left over from writing nothing is removed again.
        if (index != null && document.strokes.getOrNull(index)?.let { it.tool == InkTool.TEXT && it.text.isBlank() } == true)
            change(document.erase(setOf(index)))
    }
    /** Called for each stroke written with the pen; while writing into a text box it is queued for recognition. */
    fun onPenStroke(index: Int) {
        if (writingInto == null || document.strokes.getOrNull(index)?.tool != InkTool.PEN || index in stickyHandwriting(document.strokes)) return
        pendingWriting += index
        main.removeCallbacks(recognizeLater)
        main.postDelayed(recognizeLater, WRITING_PAUSE_MS)
    }
    private fun recognizePendingWriting(closeAfter: Boolean = false) {
        val target = writingInto ?: return
        if (recognizing) { main.postDelayed(recognizeLater, 400); return }
        val page = document
        val protected = stickyHandwriting(page.strokes)
        val indices = pendingWriting.toList().filter { it in page.strokes.indices && it !in protected }
        pendingWriting.clear()
        if (indices.isEmpty()) { if (closeAfter) closeWriting(); return }
        val strokes = indices.map { page.strokes[it] }
        val originalBox = page.strokes.getOrNull(target)?.takeIf { it.tool == InkTool.TEXT && !it.locked } ?: return
        val bookId = library.selectedId; val pageIndex = notebook.current
        recognizing = true
        writingStatus = "Reading your handwriting…"
        recognition.execute {
            val result = runCatching {
                val offset = handwritingInsertionOffset(originalBox, strokes, page.pageSize)
                HandwritingToText.recognize(strokes, page.pageSize, originalBox.text.take(offset ?: originalBox.text.length)) to offset
            }
            main.post {
                recognizing = false
                writingStatus = null
                result.onFailure { operationMessage = "Handwriting recognition failed: ${it.message ?: "no connection for the first download"}" }
                    .onSuccess { (words, offset) ->
                        val box = document.strokes.getOrNull(target)
                        // An asynchronous result must not alter another page or an edited box.
                        if (words.isNotBlank() && writingInto == target && library.selectedId == bookId && notebook.current == pageIndex && box == originalBox &&
                            indices.none { it in stickyHandwriting(document.strokes) } &&
                            indices.all { document.strokes.getOrNull(it) == page.strokes[it] }) {
                            val text = insertWordsAt(originalBox.text, words, offset ?: originalBox.text.length)
                            change(document.exchange(indices.toSet(), mapOf(target to textBoxWithText(originalBox, text, document.pageSize))))
                            remapPendingWriting(indices.toSet())
                        }
                    }
                if (closeAfter) closeWriting()
            }
        }
    }
    /** Update queued indices after one exchange removes ink or text objects. */
    private fun remapPendingWriting(removed: Set<Int>) {
        if (writingInto in removed) {
            writingInto = null
            pendingWriting.clear()
            main.removeCallbacks(recognizeLater)
            return
        }
        val remapped = pendingWriting.filter { it !in removed }.map { index -> index - removed.count { it < index } }
        pendingWriting.clear(); pendingWriting.addAll(remapped)
        writingInto = writingInto?.takeIf { it !in removed }?.let { index -> index - removed.count { it < index } }
    }
    /** One undoable exchange handles partial text erasure and ordinary crossed ink together. */
    fun scratchOut(points: List<InkPoint>, reach: Float): Boolean {
        val edit = scribbleChanges(document, points, reach) { textWordLayout(it, document.pageSize) }
        if (edit.isEmpty) return false
        change(edit.applyTo(document))
        if (edit.split.isEmpty()) remapPendingWriting(edit.remove)
        else {
            // Strokes cut in pieces leave the queue; the others keep their place under their new indices.
            if (writingInto != null && edit.newIndex(writingInto!!) == null) {
                writingInto = null; pendingWriting.clear(); main.removeCallbacks(recognizeLater)
            } else {
                val remapped = pendingWriting.mapNotNull(edit::newIndex)
                pendingWriting.clear(); pendingWriting.addAll(remapped)
                writingInto = writingInto?.let(edit::newIndex)
            }
        }
        return true
    }

    /** Shown while handwriting is being read. */
    var writingStatus by mutableStateOf<String?>(null)
        private set

    // ---- Read aloud: PDF text and typed text read with the tablet's own offline voices ----
    var readAloudActive by mutableStateOf(false)
        private set
    /** The page being read; the editor follows it. */
    var readAloudPage by mutableIntStateOf(0)
        private set
    var readAloudLoading by mutableStateOf(false)
        private set
    var readAloudLanguage by mutableStateOf(ReadingLanguage.entries.firstOrNull {
        it.name == preferences.getString("read_aloud_language", null) } ?: ReadingLanguage.AUTO)
        private set
    private var readAloudBook: String? = null
    private var readAloudGeneration = 0
    private var readerInstance: PageReader? = null
    val pageReader: PageReader get() = readerInstance ?: PageReader(getApplication()) { readAloudNextPage() }
        .also { readerInstance = it }

    /** Starts reading at the top of page [from] and goes on page by page. */
    fun startReadAloud(from: Int = notebook.current) {
        val book = library.selectedId ?: return
        readAloudActive = true
        readAloudBook = book
        loadReadAloudPage(from, play = true)
    }
    fun stopReadAloud() {
        readAloudGeneration++
        readerInstance?.pause()
        readAloudActive = false
        readAloudLoading = false
    }
    fun toggleReadAloud() {
        val reader = pageReader
        if (reader.playing) reader.pause()
        else if (library.selectedId != readAloudBook) startReadAloud()
        else reader.play()
    }
    fun selectReadAloudLanguage(language: ReadingLanguage) {
        readAloudLanguage = language
        preferences.edit { putString("read_aloud_language", language.name) }
        // Read the page again with the new language choice, from the same part.
        if (readAloudActive && !readAloudLoading) loadReadAloudPage(readAloudPage, pageReader.playing, pageReader.index)
    }
    fun readAloudNext() {
        val reader = pageReader
        if (reader.index + 1 < reader.segments.size) reader.seek(reader.index + 1) else readAloudNextPage(reader.playing)
    }
    fun readAloudPrevious() {
        val reader = pageReader
        if (reader.index > 0) reader.seek(reader.index - 1)
        else if (readAloudPage > 0) loadReadAloudPage(readAloudPage - 1, reader.playing)
    }
    private fun readAloudNextPage(play: Boolean = true) {
        if (!readAloudActive) return
        if (readAloudPage + 1 < notebook.pages.size) loadReadAloudPage(readAloudPage + 1, play)
        else pageReader.load(pageReader.segments, pageReader.segments.lastIndex, message = "End of the notebook")
    }
    /**
     * Gets the text of page [index] off the main thread: the PDF text and typed text boxes, or for a scanned page
     * without a text layer, offline text recognition. Empty pages are skipped while reading on.
     */
    private fun loadReadAloudPage(index: Int, play: Boolean, start: Int = 0) {
        val book = library.selectedId
        if (!readAloudActive || book == null || book != readAloudBook || index !in notebook.pages.indices) { stopReadAloud(); return }
        val pages = notebook
        val language = readAloudLanguage
        val generation = ++readAloudGeneration
        readerInstance?.pause()
        readAloudPage = index
        readAloudLoading = true
        if (notebook.current != index) openPage(index)
        recognition.execute {
            val parts = runCatching {
                val page = pages.pages[index]
                val text = page.readingText().ifBlank {
                    if (page.strokes.any { it.tool == InkTool.IMAGE || it.isBackground }) NoteFiles.recognizeText(page) else ""
                }
                readingSegments(text, language)
            }
            main.post {
                if (generation != readAloudGeneration || !readAloudActive) return@post
                readAloudLoading = false
                val segments = parts.getOrElse { error ->
                    pageReader.load(emptyList(), message = "Could not read this page: ${error.message ?: "unknown error"}")
                    return@post
                }
                if (segments.isEmpty() && play && index + 1 < pages.pages.size) loadReadAloudPage(index + 1, true)
                else pageReader.load(segments, start, play)
            }
        }
    }

    // ---- The reader (explain mode, neural read-aloud) on the PDF behind a page ----
    /** The original PDF behind the current page; null for a page without one or a PDF that is not on this tablet. */
    internal fun currentPdfForReader(): NotebookPdfPage? {
        val source = notebook.pages.getOrNull(notebook.current)?.pdfSource() ?: return null
        val file = PdfDocuments.file(source.id)
        if (!file.isFile) return null
        return NotebookPdfPage(file, source.id, library.selected?.name.orEmpty(), source.page)
    }
    /** Shows the page of the open notebook made from page [page] of the PDF [pdfId], when there is one. */
    fun showPdfPage(pdfId: String, page: Int) {
        if (library.selected == null) return
        val index = notebook.pages.indexOfFirst { it.pdfSource()?.let { source -> source.id == pdfId && source.page == page } == true }
        if (index >= 0 && index != notebook.current) openPage(index)
    }
    /** Re-reads whether a Claude API key is saved; the reader's settings share the key. */
    fun refreshClaudeConfigured() {
        disk.execute {
            val configured = claudeCredentials.read().isNotBlank()
            main.post { claudeConfigured = configured }
        }
    }

    // ---- Scientific calculator and math symbol bar ----
    var showCalculator by mutableStateOf(false)
        private set
    fun toggleCalculator() { showCalculator = !showCalculator; calculatorMinimized = false }
    /** Minimized, the calculator is a small chip that keeps its input; the symbol bar then types into text boxes. */
    var calculatorMinimized by mutableStateOf(false)
        private set
    fun minimizeCalculator(minimized: Boolean) { calculatorMinimized = minimized }
    var showMathBar by mutableStateOf(preferences.getBoolean("math_bar", false))
        private set
    fun toggleMathBar() {
        showMathBar = !showMathBar
        preferences.edit { putBoolean("math_bar", showMathBar) }
    }
    var calculatorInput by mutableStateOf(androidx.compose.ui.text.input.TextFieldValue(""))
    var calculatorDegrees by mutableStateOf(preferences.getBoolean("calculator_degrees", true))
        private set
    fun toggleCalculatorDegrees() {
        calculatorDegrees = !calculatorDegrees
        preferences.edit { putBoolean("calculator_degrees", calculatorDegrees) }
    }
    /** Results as degrees (or hours), minutes and seconds instead of decimals. */
    var calculatorSexagesimal by mutableStateOf(preferences.getBoolean("calculator_sexagesimal", false))
        private set
    fun toggleCalculatorSexagesimal() {
        calculatorSexagesimal = !calculatorSexagesimal
        preferences.edit { putBoolean("calculator_sexagesimal", calculatorSexagesimal) }
    }
    private fun calculatorText(value: Double) =
        if (calculatorSexagesimal) ScientificCalculator.formatSexagesimal(value) else ScientificCalculator.format(value)
    /** Recent calculations, newest first, as expression and result. */
    var calculatorHistory by mutableStateOf(emptyList<Pair<String, String>>())
        private set
    private var calculatorAns = 0.0
    /** The result of the current input, or why it has none. */
    fun calculatorPreview(): Result<String> = runCatching {
        calculatorText(ScientificCalculator.evaluate(calculatorInput.text, calculatorDegrees, calculatorAns))
    }
    /** Types [text] at the cursor, replacing any selected part. */
    fun typeInCalculator(text: String) {
        val value = calculatorInput
        val start = minOf(value.selection.start, value.selection.end).coerceIn(0, value.text.length)
        val end = maxOf(value.selection.start, value.selection.end).coerceIn(0, value.text.length)
        calculatorInput = androidx.compose.ui.text.input.TextFieldValue(value.text.replaceRange(start, end, text),
            androidx.compose.ui.text.TextRange(start + text.length))
    }
    fun calculatorBackspace() {
        val value = calculatorInput
        val start = minOf(value.selection.start, value.selection.end).coerceIn(0, value.text.length)
        val end = maxOf(value.selection.start, value.selection.end).coerceIn(0, value.text.length)
        if (start == end && start == 0) return
        val from = if (start == end) start - 1 else start
        calculatorInput = androidx.compose.ui.text.input.TextFieldValue(value.text.removeRange(from, end),
            androidx.compose.ui.text.TextRange(from))
    }
    fun clearCalculator() { calculatorInput = androidx.compose.ui.text.input.TextFieldValue("") }
    /** "=": the result replaces the input, so the next calculation can continue from it (or use Ans). */
    fun evaluateCalculator() {
        val expression = calculatorInput.text.trim()
        if (expression.isEmpty()) return
        val value = runCatching { ScientificCalculator.evaluate(expression, calculatorDegrees, calculatorAns) }.getOrNull() ?: return
        val result = calculatorText(value)
        calculatorAns = value
        calculatorHistory = (listOf(expression to result) + calculatorHistory).take(8)
        calculatorInput = androidx.compose.ui.text.input.TextFieldValue(result, androidx.compose.ui.text.TextRange(result.length))
    }
    /** Puts "expression = result" on the page as a text box. */
    fun insertCalculatorResult() {
        val expression = calculatorInput.text.trim()
        val line = if (expression.isNotEmpty() && calculatorPreview().isSuccess &&
            calculatorHistory.firstOrNull()?.second != expression) "$expression = ${calculatorPreview().getOrThrow()}"
            else calculatorHistory.firstOrNull()?.let { (asked, result) -> "$asked = $result" } ?: return
        editText(null, line, 28f, document.color, at = newObjectPosition())
    }
    /**
     * A symbol bar key: copied to the clipboard, and typed into the open calculator (when it means something there),
     * otherwise added to the selected text box, otherwise placed on the page as a new text box.
     */
    internal fun insertMathSymbol(symbol: MathSymbol) {
        runCatching {
            getApplication<Application>().getSystemService(android.content.ClipboardManager::class.java)
                ?.setPrimaryClip(android.content.ClipData.newPlainText("Math symbol", symbol.text))
        }
        val calc = symbol.calc
        if (showCalculator && !calculatorMinimized && calc != null) { typeInCalculator(calc); return }
        val index = selection.singleOrNull()?.takeIf { document.strokes.getOrNull(it)?.let { ink -> ink.tool == InkTool.TEXT && !ink.locked } == true }
        if (index != null) {
            val box = document.strokes[index]
            editText(index, box.text + symbol.text, box.width, box.color, box.textStyle)
        } else editText(null, symbol.text, 28f, document.color, at = newObjectPosition())
    }
    /** Near the top left of the part of the page on screen. */
    private fun newObjectPosition(): InkPoint? = visiblePageBounds()?.let {
        InkPoint(it.minX + (it.maxX - it.minX) * .08f, it.minY + (it.maxY - it.minY) * .12f)
    }
    fun panelOffset(key: String): androidx.compose.ui.geometry.Offset? = if (!preferences.contains("panel_${key}_x")) null
        else androidx.compose.ui.geometry.Offset(preferences.getFloat("panel_${key}_x", 0f), preferences.getFloat("panel_${key}_y", 0f))
    fun savePanelOffset(key: String, offset: androidx.compose.ui.geometry.Offset) {
        preferences.edit { putFloat("panel_${key}_x", offset.x); putFloat("panel_${key}_y", offset.y) }
    }

    /** Shown before the one-time formula model download. */
    var formulaDownloadPrompt by mutableStateOf(false)
        private set
    fun dismissFormulaDownload() { formulaDownloadPrompt = false }

    /** Lasso "Convert to formula": the selected handwriting becomes a typeset formula (LaTeX) in its place. */
    fun convertSelectionToFormula(downloadConfirmed: Boolean = false) {
        val app = getApplication<Application>()
        formulaDownloadPrompt = false
        if (!downloadConfirmed && !FormulaRecognizer.installed(app)) { formulaDownloadPrompt = true; return }
        val page = document
        val bookId = library.selectedId; val pageIndex = notebook.current
        val chosen = handwritingForTextConversion(page.strokes, carried)
        if (chosen.isEmpty()) { operationMessage = "Select a handwritten formula"; return }
        val strokes = chosen.map { page.strokes[it] }
        val box = selectionBounds(page.strokes, chosen.toSet()) ?: return
        val color = strokes.first().color
        val label = "Reading the formula…"
        operation(label, {
            if (!FormulaRecognizer.installed(app)) {
                FormulaRecognizer.download(app) { percent -> main.post { operationMessage = "Downloading formula recognition ($percent%)…" } }
                main.post { operationMessage = label }
            }
            val latex = FormulaRecognizer.recognize(app, strokes, page.pageSize)
            require(latex.isNotBlank()) { "No formula was recognized" }
            typesetFormulaPicture(latex, color) ?: throw IllegalStateException("Recognized \"$latex\", but it could not be typeset")
        }, recognition) { formula ->
            require(library.selectedId == bookId && notebook.current == pageIndex &&
                chosen.all { document.strokes.getOrNull(it) == page.strokes[it] && it !in stickyHandwriting(document.strokes) }) {
                "The page changed while the formula was read. Please try again."
            }
            val ink = formulaInk(formula, color, box.minX, box.minY, (box.maxY - box.minY) * page.pageSize.height, document.pageSize)
            change(document.exchange(chosen.toSet(), append = listOf(ink)))
            placedObjects(setOf(document.strokes.lastIndex))
        }
    }

    /** Index of the formula whose LaTeX is being edited. */
    var formulaEditing by mutableStateOf<Int?>(null)
        private set
    fun startFormulaEdit(index: Int) {
        if (document.strokes.getOrNull(index)?.formulaLatex != null) formulaEditing = index
    }
    fun dismissFormulaEdit() { formulaEditing = null }
    /** Typesets [latex] again in place of the formula at [index], keeping its position and height. */
    fun editFormula(index: Int, latex: String) {
        formulaEditing = null
        val ink = document.strokes.getOrNull(index)?.takeIf { it.formulaLatex != null && !it.locked } ?: return
        val formula = typesetFormulaPicture(latex.trim(), ink.color) ?: run { operationMessage = "This LaTeX cannot be typeset"; return }
        val box = selectionBounds(listOf(ink), setOf(0)) ?: return
        val page = document.pageSize
        val updated = formulaInk(formula, ink.color, box.minX, box.minY, (box.maxY - box.minY) * page.height, page)
            .copy(opacity = ink.opacity, groupId = ink.groupId, linkUrl = ink.linkUrl, objectId = ink.objectId)
        change(document.exchange(emptySet(), mapOf(index to updated)))
    }

    /** Lasso "Convert to text": the selected handwriting becomes a text box in its place. */
    fun convertSelectionToText() {
        val page = document
        val bookId = library.selectedId; val pageIndex = notebook.current
        val chosen = handwritingForTextConversion(page.strokes, carried)
        if (chosen.isEmpty()) { operationMessage = "Select handwriting to convert"; return }
        val strokes = chosen.map { page.strokes[it] }
        val box = selectionBounds(page.strokes, chosen.toSet()) ?: return
        // Letter height: the middle of the strokes' heights.
        val heights = strokes.mapNotNull { selectionBounds(listOf(it), setOf(0)) }.map { (it.maxY - it.minY) * page.pageSize.height }.sorted()
        val size = textSizeForHandwriting(heights[heights.size / 2] * 1.4f)
        operationMessage = "Reading your handwriting…"
        recognition.execute {
            val result = runCatching { HandwritingToText.recognize(strokes, page.pageSize) }
            main.post {
                result.onFailure { operationMessage = "Handwriting recognition failed: ${it.message ?: "no connection for the first download"}" }
                    .onSuccess { text ->
                        if (text.isBlank()) { operationMessage = "No words were recognized"; return@onSuccess }
                        if (library.selectedId != bookId || notebook.current != pageIndex ||
                            chosen.any { document.strokes.getOrNull(it) != page.strokes[it] || it in stickyHandwriting(document.strokes) }) return@onSuccess
                        val w = (box.maxX - box.minX).coerceAtLeast(textBoxWidth(text, size, document.pageSize).coerceAtMost(1f - box.minX))
                        val h = textBoxHeight(text, size, w, document.pageSize)
                        val top = box.minY.coerceIn(0f, 1f - h)
                        val ink = Ink(objectPoints(box.minX, top, (box.minX + w).coerceAtMost(1f), top + h), strokes.first().color, size,
                            InkTool.TEXT, text = text)
                        change(document.exchange(chosen.toSet(), append = listOf(ink)))
                        placedObjects(setOf(document.strokes.lastIndex))
                        operationMessage = null
                    }
            }
        }
    }

    private var penHoldToShape by mutableStateOf(preferences.getBoolean("hold_to_shape", true))
    val holdToShape: Boolean get() = penHoldToShape
    fun selectHoldToShape(enabled: Boolean) {
        penHoldToShape = enabled
        preferences.edit {
            if (!preferences.contains("hold_highlighter")) putBoolean("hold_highlighter", holdHighlighter)
            putBoolean("hold_to_shape", enabled)
        }
    }

    var autoEditPenShape by mutableStateOf(preferences.getBoolean("auto_edit_pen_shape", true))
        private set
    fun selectAutoEditPenShape(enabled: Boolean) {
        autoEditPenShape = enabled
        preferences.edit { putBoolean("auto_edit_pen_shape", enabled) }
    }

    /** The one-finger scrolling tip above continuous pages stays hidden once closed. */
    var scrollHintDismissed by mutableStateOf(preferences.getBoolean("scroll_hint_dismissed", false))
        private set
    fun dismissScrollHint() {
        scrollHintDismissed = true
        preferences.edit { putBoolean("scroll_hint_dismissed", true) }
    }

    /** Handwriting recognition language: a tag from [HandwritingToText.LANGUAGES], or "" for the device language. */
    var handwritingLanguage by mutableStateOf(preferences.getString("handwriting_language", "").orEmpty()
        .also { HandwritingToText.language = it })
        private set
    init {
        // The LaTeX typesetter reads its fonts from the app's assets.
        ru.noties.jlatexmath.JLatexMathAndroid.init(application)
    }
    fun selectHandwritingLanguage(tag: String) {
        handwritingLanguage = tag
        HandwritingToText.language = tag
        preferences.edit { putString("handwriting_language", tag) }
    }

    /** Recognizable large shapes and open curves are completed on pen lift when enabled. */
    var autoShapes by mutableStateOf(preferences.getBoolean("auto_shapes", false))
        private set
    fun selectAutoShapes(enabled: Boolean) {
        autoShapes = enabled
        preferences.edit { putBoolean("auto_shapes", enabled) }
    }

    private var regularPenLineStyle by mutableStateOf(
        ShapeLineStyle.entries.getOrElse(preferences.getInt("pen_line_style", 0)) { ShapeLineStyle.SOLID })
    private var brushLineStyle by mutableStateOf(
        ShapeLineStyle.entries.getOrElse(preferences.getInt("brush_line_style", regularPenLineStyle.ordinal)) { ShapeLineStyle.SOLID })
    val penLineStyle: ShapeLineStyle get() = if (penStyle.isBrush) brushLineStyle else regularPenLineStyle
    fun selectPenLineStyle(style: ShapeLineStyle) {
        if (penStyle.isBrush) {
            brushLineStyle = style
            preferences.edit { putInt("brush_line_style", style.ordinal) }
        } else {
            regularPenLineStyle = style
            preferences.edit {
                if (!preferences.contains("brush_line_style")) putInt("brush_line_style", brushLineStyle.ordinal)
                putInt("pen_line_style", style.ordinal)
            }
        }
    }
    var straightHighlighter by mutableStateOf(preferences.getBoolean("straight_highlighter", false))
        private set
    fun selectStraightHighlighter(value: Boolean) {
        straightHighlighter = value; preferences.edit { putBoolean("straight_highlighter", value) }
    }
    var holdHighlighter by mutableStateOf(preferences.getBoolean("hold_highlighter", penHoldToShape))
        private set
    fun selectHoldHighlighter(value: Boolean) {
        holdHighlighter = value
        preferences.edit { putBoolean("hold_highlighter", value) }
    }
    var highlighterSquareTip by mutableStateOf(preferences.getBoolean("highlighter_square_tip", false))
        private set
    fun selectHighlighterSquareTip(value: Boolean) {
        highlighterSquareTip = value; preferences.edit { putBoolean("highlighter_square_tip", value) }
    }

    var lowLatencyInk by mutableStateOf(preferences.getBoolean("low_latency_ink", false))
        private set
    fun selectLowLatencyInk(enabled: Boolean) {
        lowLatencyInk = enabled
        preferences.edit { putBoolean("low_latency_ink", enabled) }
    }

    /** Lines lock to 15-degree steps; nearly upright ellipses and rectangles are straightened. */
    var snapToAngle by mutableStateOf(preferences.getBoolean("snap_to_angle", true))
        private set
    fun selectSnapToAngle(enabled: Boolean) {
        snapToAngle = enabled
        preferences.edit { putBoolean("snap_to_angle", enabled) }
    }
    var snapObjectAlign by mutableStateOf(preferences.getBoolean("snap_object_align", true))
        private set
    fun selectSnapObjectAlign(enabled: Boolean) {
        snapObjectAlign = enabled; preferences.edit { putBoolean("snap_object_align", enabled) }
    }

    /** Nearly equal sides become squares and circles. */
    var snapToAspectRatio by mutableStateOf(preferences.getBoolean("snap_to_aspect_ratio", true))
        private set
    /** Lasso resize keeps the selection's proportions. */
    /** Shapes: dragging a frame corner keeps the shape's proportions ("Keep aspect ratio" in the shape menu). */
    var shapeKeepAspect by mutableStateOf(preferences.getBoolean("shape_keep_aspect", false))
        private set
    fun selectShapeKeepAspect(enabled: Boolean) {
        shapeKeepAspect = enabled
        preferences.edit { putBoolean("shape_keep_aspect", enabled) }
    }
    var maintainAspectRatio by mutableStateOf(preferences.getBoolean("maintain_aspect_ratio", true))
        private set
    fun selectMaintainAspectRatio(enabled: Boolean) {
        maintainAspectRatio = enabled
        preferences.edit { putBoolean("maintain_aspect_ratio", enabled) }
    }
    fun selectSnapToAspectRatio(enabled: Boolean) {
        snapToAspectRatio = enabled
        preferences.edit { putBoolean("snap_to_aspect_ratio", enabled) }
    }

    val snapOptions: SnapOptions get() = SnapOptions(snapToAngle, snapToAspectRatio)
    var shapeSnapAlign by mutableStateOf(preferences.getBoolean("shape_snap_align",true))
        private set
    fun selectShapeSnapAlign(enabled: Boolean) {
        shapeSnapAlign=enabled;preferences.edit { putBoolean("shape_snap_align",enabled) }
    }
    var snapToPaperGrid by mutableStateOf(preferences.getBoolean("snap_to_paper_grid", true))
        private set
    fun selectSnapToPaperGrid(enabled: Boolean) {
        snapToPaperGrid = enabled; preferences.edit { putBoolean("snap_to_paper_grid", enabled) }
    }
    val shapeSnapOptions: SnapOptions get() = if(shapeSnapAlign) snapOptions else SnapOptions(false,false)

    /** Style of new pen strokes; existing strokes keep the style they were drawn with. */
    var penStyle by mutableStateOf(PenStyle.entries.getOrNull(preferences.getInt("pen_style", 0)) ?: PenStyle.NATURAL)
        private set
    private var lastPenStyle = PenStyle.entries.getOrNull(preferences.getInt("last_pen_style", penStyle.ordinal))
        ?.takeUnless { it.isBrush } ?: PenStyle.NATURAL
    private var lastBrushStyle = PenStyle.entries.getOrNull(preferences.getInt("last_brush_style", penStyle.ordinal))
        ?.takeIf { it.isBrush } ?: PenStyle.BRUSH
    fun activateDrawingTool(brush: Boolean) = selectPenStyle(if (brush) lastBrushStyle else lastPenStyle)
    fun selectPenStyle(style: PenStyle) {
        penStyle = style
        if (style.isBrush) lastBrushStyle = style else lastPenStyle = style
        preferences.edit { putInt("pen_style", style.ordinal); putInt(if (style.isBrush) "last_brush_style" else "last_pen_style", style.ordinal) }
    }

    /** How much stylus pressure changes the pen width, 0..1. */
    private var penPressureSensitivity by mutableFloatStateOf(
        preferences.getFloat("pressure_sensitivity", DEFAULT_PRESSURE_SENSITIVITY).coerceIn(0f, 1f))
    private var brushPressureSensitivity by mutableFloatStateOf(
        preferences.getFloat("brush_pressure_sensitivity", penPressureSensitivity).coerceIn(0f, 1f))
    val pressureSensitivity: Float get() = if (penStyle.isBrush) brushPressureSensitivity else penPressureSensitivity
    fun selectPressureSensitivity(value: Float) {
        val sensitivity = value.coerceIn(0f, 1f)
        if (penStyle.isBrush) {
            brushPressureSensitivity = sensitivity
            preferences.edit { putFloat("brush_pressure_sensitivity", sensitivity) }
        } else {
            penPressureSensitivity = sensitivity
            preferences.edit {
                if (!preferences.contains("brush_pressure_sensitivity")) putFloat("brush_pressure_sensitivity", brushPressureSensitivity)
                putFloat("pressure_sensitivity", sensitivity)
            }
        }
    }

    /** Smoothing applied to pen strokes when the pen lifts, 0 (off) to [MAX_STABILIZATION]. */
    private var penStabilization by mutableIntStateOf(preferences.getInt("stabilization", 0).coerceIn(0, MAX_STABILIZATION))
    private var brushStabilization by mutableIntStateOf(
        preferences.getInt("brush_stabilization", penStabilization).coerceIn(0, MAX_STABILIZATION))
    val stabilization: Int get() = if (penStyle.isBrush) brushStabilization else penStabilization
    fun selectStabilization(level: Int) {
        val value = level.coerceIn(0, MAX_STABILIZATION)
        if (penStyle.isBrush) {
            brushStabilization = value
            preferences.edit { putInt("brush_stabilization", value) }
        } else {
            penStabilization = value
            preferences.edit {
                if (!preferences.contains("brush_stabilization")) putInt("brush_stabilization", brushStabilization)
                putInt("stabilization", value)
            }
        }
    }

    /** Single finger touches do not draw while the S Pen is near the screen or was just used. */
    var palmRejection by mutableStateOf(preferences.getBoolean("palm_rejection", true))
        private set
    fun selectPalmRejection(enabled: Boolean) {
        palmRejection = enabled
        preferences.edit { putBoolean("palm_rejection", enabled) }
    }

    /** Developer overlay with drawing and saving timings; not saved between launches. */
    var showDrawingStats by mutableStateOf(false)
        private set
    fun selectShowDrawingStats(enabled: Boolean) { showDrawingStats = enabled }
    var lastSaveMillis by mutableLongStateOf(0L)
        private set
    var lastSavePages by mutableIntStateOf(0)
        private set

    // View state belongs to this activity's retained model, not the saved note file.
    val viewportState = mutableStateOf(PageViewport(0f, 0f, alignTop = true))
    private data class VisibleCanvas(val book: String?, val page: Int, val area: CanvasDropArea)
    private var visibleCanvas: VisibleCanvas? = null
    internal fun updateVisibleCanvas(book: String?, page: Int, area: CanvasDropArea?) {
        if (area == null) {
            if (visibleCanvas?.book == book && visibleCanvas?.page == page) visibleCanvas = null
        } else visibleCanvas = VisibleCanvas(book, page, area)
    }
    internal var lockedZoomLevel by mutableStateOf<Float?>(null)
        private set
    val zoomLocked: Boolean get() = lockedZoomLevel != null
    fun toggleZoomLock(level: Float = viewportState.value.zoom) {
        lockedZoomLevel = if (zoomLocked) null else level.coerceIn(MIN_PAGE_ZOOM, MAX_PAGE_ZOOM)
        zoomRequest = null
    }
    var doubleTapZoom by mutableStateOf(preferences.getBoolean("double_tap_zoom", false))
        private set
    fun selectDoubleTapZoom(enabled: Boolean) {
        doubleTapZoom = enabled
        preferences.edit { putBoolean("double_tap_zoom", enabled) }
    }
    var fingerUndoRedo by mutableStateOf(preferences.getBoolean("finger_undo_redo", false))
        private set
    fun selectFingerUndoRedo(enabled: Boolean) {
        fingerUndoRedo = enabled
        preferences.edit { putBoolean("finger_undo_redo", enabled) }
    }
    internal class PageZoomRequest(val book: String?, val page: Int, val level: Float?, val content: SelectionBounds?)
    internal var zoomRequest by mutableStateOf<PageZoomRequest?>(null)
        private set
    fun selectZoomLevel(level: Float) {
        if (zoomLocked || !level.isFinite()) return
        zoomRequest = PageZoomRequest(library.selectedId, notebook.current, level, null)
    }
    fun zoomToPageContent() {
        if (zoomLocked) return
        val strokes = document.shownStrokes().filterNot { it.isBackground }
        val outline = selectionScreenshotOutline(strokes, strokes.indices.toSet(), document.pageSize)
        if (outline == null) { fitPage(); return }
        val bounds = SelectionBounds(outline[0].x, outline[0].y, outline[2].x, outline[2].y)
        zoomRequest = PageZoomRequest(library.selectedId, notebook.current, null, bounds)
    }
    internal fun finishZoomRequest(request: PageZoomRequest) {
        if (zoomRequest === request) zoomRequest = null
    }
    var viewResetVersion by mutableIntStateOf(0)
        private set
    internal var continuousPageJump by mutableIntStateOf(0)
        private set
    fun fitPage() {
        zoomRequest = null
        val current = viewportState.value
        viewportState.value = PageViewport(current.width, current.height, zoom = lockedZoomLevel ?: 1f, pageSize = document.pageSize,
            alignTop = true)
        viewResetVersion++
    }
    var library by mutableStateOf(NotebookLibrary())
        private set
    var libraryIconSize by mutableStateOf(LibraryIconSize.entries.firstOrNull {
        it.name==preferences.getString("library_icon_size",null)
    } ?: LibraryIconSize.MEDIUM)
        private set
    fun selectLibraryIconSize(size: LibraryIconSize) {
        libraryIconSize=size
        preferences.edit { putString("library_icon_size",size.name) }
    }
    // Folder looks live in the library, so sync carries them to the other devices.
    val libraryFolderStyle: FolderStyle
        get() = FolderStyle.entries.firstOrNull { it.name == library.display.folderStyle } ?: FolderStyle.FLAT
    fun selectLibraryFolderStyle(style: FolderStyle) = folderChange { library.withDisplay(folderStyle = style.name) }
    val libraryFolderTall: Boolean get() = library.display.tallFolders
    fun selectLibraryFolderTall(tall: Boolean) = folderChange { library.withDisplay(tallFolders = tall) }
    private fun ownFolderStyle(id: String): FolderStyle? =
        library.folderInfo(id)?.style?.let { name -> FolderStyle.entries.firstOrNull { it.name == name } }
    fun folderStyle(id: String): FolderStyle = ownFolderStyle(id) ?: libraryFolderStyle
    fun hasOwnFolderStyle(id: String): Boolean = ownFolderStyle(id) != null
    /** A null [style] makes the folder follow the default style again. */
    fun setFolderStyle(id: String, style: FolderStyle?) = folderChange { library.styleFolder(id, style?.name.orEmpty()) }

    /**
     * Earlier versions kept folder looks in this device's settings. Moves them into the library once; an explicit
     * choice made later on any device wins over them, because they carry no modification time.
     */
    private fun withFolderLooksFromSettings(stored: NotebookLibrary): NotebookLibrary {
        if (preferences.getBoolean("folder_looks_in_library", false)) return stored
        val styles = preferences.getString("folder_styles", "").orEmpty().split(';').mapNotNull { entry ->
            val parts = entry.split('=')
            val style = FolderStyle.entries.firstOrNull { it.name == parts.getOrNull(1) }
            if (parts.size == 2 && parts[0].isNotBlank() && style != null) parts[0] to style.name else null
        }.toMap()
        val details = stored.folderDetails.map { folder ->
            val style = styles[folder.id]
            if (style != null && folder.style.isEmpty()) folder.copy(style = style) else folder
        }
        val defaultStyle = FolderStyle.entries.firstOrNull { it.name == preferences.getString("library_folder_style", null) }
        val tall = preferences.getBoolean("library_folder_tall", false)
        val display = if (stored.display == LibraryDisplay() && (defaultStyle != null || tall))
            LibraryDisplay(defaultStyle?.name.orEmpty(), tall, modified = 1L) else stored.display
        return stored.copy(folderDetails = details, display = display)
    }
    var showingLibrary by mutableStateOf(true)
        private set
    var showingPages by mutableStateOf(false)
        private set
    fun showPages() {
        if (!ready || library.selected == null) return
        selection = emptySet()
        showingPages = true
    }
    fun closePages() { showingPages = false }
    private var pageViewSettingsVersion by mutableIntStateOf(0)
    private fun pageViewFlag(name: String, fallback: Boolean = false): Boolean {
        pageViewSettingsVersion // Subscribe Compose to preference changes as well as notebook changes.
        return preferences.getBoolean("${name}_${library.selectedId}", fallback)
    }
    val continuousPages: Boolean get() = pageViewFlag("continuous_pages", preferences.getBoolean("continuous_pages", true))
    val horizontalPages: Boolean get() = pageViewFlag("horizontal_pages")
    val twoPageLayout: Boolean get() = pageViewFlag("two_page_layout")
    fun selectContinuousPages(value: Boolean) {
        preferences.edit { putBoolean("continuous_pages_${library.selectedId}", value) }
        pageViewSettingsVersion++; fitPage()
    }
    fun selectHorizontalPages(value: Boolean) {
        preferences.edit { putBoolean("horizontal_pages_${library.selectedId}", value) }
        selectContinuousPages(true)
    }
    fun selectTwoPageLayout(value: Boolean) {
        preferences.edit { putBoolean("two_page_layout_${library.selectedId}", value) }
        selectContinuousPages(true)
    }
    /** Changes the active editor page without repositioning the shared page list. */
    fun activateCanvasPage(index: Int) {
        if (!ready || index !in notebook.pages.indices || index == notebook.current) return
        stopAudio();stopPlayingAudio();selection = emptySet()
        zoomRequest = null
        library = library.update(notebook.goTo(index));save(syncToCloud = false)
    }
    fun openPage(index: Int) {
        if (!ready || index !in notebook.pages.indices) return
        goToPage(index)
        showingPages = false
    }
    fun duplicatePage(index: Int) { stopAudio(); stopPlayingAudio(); changePages(notebook.duplicatePage(index)) }
    fun duplicatePages(indices: Set<Int>) { stopAudio(); stopPlayingAudio(); changePages(notebook.duplicatePages(indices)) }
    fun movePage(from: Int, to: Int) { stopAudio(); stopPlayingAudio(); changePages(notebook.movePage(from, to)) }
    /** One selection can be reordered or moved atomically to another (or a new) notebook. */
    fun moveSelectedPages(indices: Set<Int>, targetId: String, position: Int, newNotebookName: String? = null): Boolean {
        if (!ready || operationBusy) return false
        val sourceId = library.selectedId ?: return false
        if (sourceId == targetId) {
            val next = notebook.movePages(indices, position)
            if (next === notebook) return false
            stopAudio();stopPlayingAudio();changePages(next)
            return true
        }
        val before = library
        if (before.books.any { !it.loaded }) {
            operation("Moving pages…", {
                val next = before.moveNotebookPages(sourceId, targetId, indices, position, newNotebookName)
                val previous = before.books.associateBy { it.id }
                val undo = next.books.filter { previous[it.id] !== it }.mapNotNull { book ->
                    previous[book.id]?.let { book.id to store.readNotebook(it) }
                }.toMap()
                next to undo
            }) { (next, undo) ->
                require(library === before) { "Notes changed. Try moving the pages again." }
                applyPageMove(sourceId, before, next, undo)
                if (next !== before) operationMessage = null
            }
            return true
        }
        val next = before.moveNotebookPages(sourceId, targetId, indices, position, newNotebookName)
        return applyPageMove(sourceId, before, next)
    }

    private fun applyPageMove(sourceId: String, before: NotebookLibrary, next: NotebookLibrary,
        loadedUndo: Map<String, Notebook> = emptyMap()): Boolean {
        if (next === before) { showMessage("Could not move pages. Check the destination and its page limit.");return false }
        stopAudio();stopPlayingAudio()
        val originals = before.books.associateBy { it.id }
        val changed = next.books.filter { originals[it.id] !== it }
        val undo = changed.associate { book -> book.id to (loadedUndo[book.id] ?: originals[book.id]?.notebook ?: Notebook(listOf(
            NoteDocument(template = book.notebook.page.template, paperStyle = book.notebook.page.paperStyle,
                pageSize = book.notebook.page.pageSize).withSettingsOf(book.notebook.page)))) }
        changed.filter { it.id != sourceId }.forEach { undoSteps.remove(it.id);redoSteps.remove(it.id) }
        record(sourceId, Step.Transfer(undo, changed.associate { it.id to it.notebook }))
        library = next
        selection = emptySet();fitPage();save()
        return true
    }
    private val emptyNotebook = Notebook()
    val notebook: Notebook get() = library.selected?.takeIf { it.loaded }?.notebook ?: emptyNotebook

    /** Split screen: the notebook and page shown beside the editor (read-only until swapped in). */
    var splitBookId by mutableStateOf<String?>(null)
        private set
    var splitPage by mutableIntStateOf(0)
    val splitBook: NamedNotebook? get() = library.books.firstOrNull { it.id == splitBookId && it.loaded && !library.isNotebookTrashed(it) }
    fun openSplit(id: String) = withLoadedBook(id) { book ->
        splitBookId = id
        splitPage = if (id == library.selectedId) (notebook.current + 1).coerceAtMost(book.notebook.pages.lastIndex) else book.notebook.current
    }
    fun closeSplit() { splitBookId = null }
    /** Set when the editor should ask which notebook to show beside the one just opened. */
    var askSplitPartner by mutableStateOf(false)
    /** Home remains available beside the full editor, including on portrait tablets. */
    var libraryBesideEditor by mutableStateOf(false)
        private set
    fun expandEditor() { libraryBesideEditor = false }
    /**
     * Home's "Open in split view" keeps the library on the left and opens this note on the right.
     */
    fun openInSplitView(id: String) {
        if (!ready || operationBusy || library.books.none { it.id == id && !library.isNotebookTrashed(it) }) return
        withLoadedBook(id) {
            closeSplit()
            askSplitPartner = false
            openLoadedNotebook(id)
            libraryBesideEditor = true
        }
    }
    /** Writes in the other pane: its notebook and [page] move to the editor, the editor's go beside it. */
    fun swapSplit(page: Int = splitPage) {
        val otherId = splitBook?.id ?: return
        val myId = library.selectedId ?: return
        val myPage = notebook.current
        if (otherId == myId) { splitPage = myPage; goToPage(page); return }
        openLoadedNotebook(otherId)
        goToPage(page.coerceIn(0, notebook.pages.lastIndex))
        splitBookId = myId; splitPage = myPage
    }
    fun showNotebooks() {
        stopAudio(); stopPlayingAudio()
        libraryBesideEditor = false
        showingPages = false
        selection = emptySet()
        libraryFolderRequest = library.selected?.folder?.takeIf {
            it in library.folders && !library.isFolderTrashed(it)
        }.orEmpty()
        showingLibrary = true
    }
    internal var libraryFolderRequest by mutableStateOf<String?>(null)
        private set
    internal fun consumeLibraryFolderRequest() { libraryFolderRequest = null }
    internal var newFolderParent by mutableStateOf<String?>(null)
        private set
    internal fun requestFolderFromEditor() {
        newFolderParent = library.selected?.folder.orEmpty()
        showNotebooks()
    }
    internal fun consumeNewFolderRequest() { newFolderParent = null }
    var recentNotebookIds by mutableStateOf(runCatching {
        val values = org.json.JSONArray(preferences.getString("quick_recent_books", "[]"))
        List(values.length().coerceAtMost(20)) { values.getString(it) }.distinct()
    }.getOrDefault(emptyList()))
        private set
    var quickPinnedIds by mutableStateOf(preferences.getStringSet("quick_pinned_books", emptySet()).orEmpty().toSet())
        private set
    fun toggleQuickPin(id: String) {
        if (!ready || library.books.none { it.id == id && !library.isNotebookTrashed(it) }) return
        quickPinnedIds = if (id in quickPinnedIds) quickPinnedIds - id else quickPinnedIds + id
        preferences.edit { putStringSet("quick_pinned_books", quickPinnedIds) }
    }
    internal fun withLoadedBook(id: String, use: (NamedNotebook) -> Unit) {
        if (!ready) return
        val entry = library.books.firstOrNull { it.id == id && !library.isNotebookTrashed(it) } ?: return
        if (entry.loaded) { use(entry); return }
        operation("Opening notebook…", { store.readNotebook(entry) }) { loaded ->
            if (cloudCleared) return@operation
            val current = library.books.firstOrNull { it.id == id && !library.isNotebookTrashed(it) }
            requireNotNull(current) { "Notebook unavailable" }
            if (current.notebook === entry.notebook) {
                library = library.withLoadedNotebook(id, loaded)
                operationMessage = null
                use(library.books.first { it.id == id })
            } else withLoadedBook(id, use)
        }
    }

    fun openNotebook(id: String) = withLoadedBook(id) { openLoadedNotebook(it.id) }

    internal fun openNotebookAt(id: String, page: Int?) = withLoadedBook(id) {
        openLoadedNotebook(id)
        if (page != null) openPage(page)
    }

    private val retiringNotebookIds = mutableSetOf<String>()
    private fun openLoadedNotebook(id: String) {
        stopAudio(); stopPlayingAudio()
        retiringNotebookIds.remove(id)
        library.selectedId?.takeIf { it != id }?.let(retiringNotebookIds::add)
        library.selectedId?.let { recentNotebookIds = recentNotebookIds(recentNotebookIds, it) }
        library = library.open(id)
        recentNotebookIds = recentNotebookIds(recentNotebookIds, id)
        preferences.edit { putString("quick_recent_books", org.json.JSONArray(recentNotebookIds).toString()) }
        showingPages = false
        selection = emptySet()
        fitPage()
        showingLibrary = false
        save(syncToCloud = false)
    }
    fun createCanvas(folderId: String = "") {
        if (!ready || operationBusy || library.books.size >= NotebookLibrary.MAX_BOOKS ||
            (folderId.isNotEmpty() && (folderId !in library.folders || library.isFolderTrashed(folderId)))) return
        val base = "Canvas " + java.time.LocalDate.now().toString()
        var name = base
        var number = 2
        while (library.books.any { it.name == name }) name = "$base (${number++})"
        createNotebook(name, folderId)
        val id = library.selectedId ?: return
        openNotebook(id)
    }
    fun createNotebook(name: String,folderId: String = "") {
        if (!ready || !NotebookLibrary.validName(name.trim()) || library.books.size >= NotebookLibrary.MAX_BOOKS) return
        stopAudio(); stopPlayingAudio()
        if (folderId.isNotEmpty() && folderId !in library.folders) return
        library.selectedId?.let(retiringNotebookIds::add)
        library = library.create(name)
        library = library.metadata(library.selectedId!!) { it.copy(folder = folderId).editedNow() }
        selection = emptySet()
        fitPage()
        showingLibrary = true
        save()
    }
    fun renameNotebook(id: String, name: String) {
        if (!ready || !NotebookLibrary.validName(name.trim())) return
        val book = library.books.firstOrNull { it.id == id } ?: return
        if (book.name == name.trim()) return
        library = library.rename(id, name).metadata(id) { it.editedNow() }
        save()
    }
    fun deleteNotebook(id: String) {
        if (!ready) return
        // Remembered so cloud sync does not bring the notebook back from another device's copy.
        rememberDeleted(id)
        library = library.delete(id)
        selection = emptySet()
        showingLibrary = true
        fitPage()
        save()
    }

    internal fun checkBackupVideos(result: (Boolean) -> Unit) {
        val snapshot = library
        operation("Checking backup contents…", { snapshot.videoNames().isNotEmpty() }) {
            operationMessage = null
            result(it)
        }
    }
    /** The page being shown and edited. */
    val document: NoteDocument get() = notebook.page
    var ready by mutableStateOf(false)
        private set
    var status by mutableStateOf("Loading notes\u2026")
        private set
    var failed by mutableStateOf(false)
        private set
    private var revision = 0L
    private var durableRevision = 0L
    private var cloudSavePending = false
    // Index plus one file per page; only changed pages are rewritten on save.
    private val store = storeFor(File(application.filesDir, "library"))
    private val versionStore = NotebookVersions(File(application.filesDir, "recovery-points"))
    var versions by mutableStateOf(emptyList<NotebookVersion>())
        private set
    var versionWarning by mutableStateOf<String?>(null)
        private set
    private val nextVersionAt = mutableMapOf<String, Long>() // recovery queue only
    private val automaticRecovery = LatestTask<NotebookLibrary>(recoveryExecutor) { snapshot ->
        runCatching { automaticVersion(snapshot) }.onFailure { error ->
            main.post { versionWarning = "Automatic recovery point failed: ${error.message}" }
        }
    }

    fun refreshVersions() {
        val id = library.selectedId ?: return
        recoveryExecutor.execute {
            val result = runCatching { versionStore.list(id) }
            main.post {
                if (library.selectedId == id) result.onSuccess { versions = it }
                    .onFailure { versionWarning = "Cannot read recovery points: ${it.message}" }
            }
        }
    }

    fun createVersion() {
        val book = library.selected ?: return
        operation("Saving recovery point...", {
            versionStore.create(book.id, book.notebook)
            nextVersionAt[book.id] = System.currentTimeMillis() + NotebookVersions.INTERVAL_MS
        }, recoveryExecutor) { versionWarning = null; operationMessage = null; refreshVersions() }
    }

    fun restoreVersion(version: NotebookVersion) {
        val book = library.selected ?: return
        if (library.books.size >= NotebookLibrary.MAX_BOOKS) { showMessage("Notebook limit reached"); return }
        operation("Reading recovery point...", { versionStore.read(book.id, version.fileName) }, recoveryExecutor) { restored ->
            if (library.books.size >= NotebookLibrary.MAX_BOOKS) { showMessage("Notebook limit reached"); return@operation }
            val newId = UUID.randomUUID().toString()
            val copy = NamedNotebook(newId, book.name.take(65) + " (recovered)",
                restored.remapNotebookLinks(mapOf(book.id to newId)),
                modified = System.currentTimeMillis())
            library = library.copy(books = library.books + copy, selectedId = copy.id)
            selection = emptySet(); fitPage(); save(); operationMessage = null; versions = emptyList()
        }
    }

    private fun automaticVersion(snapshot: NotebookLibrary) {
        val now = System.currentTimeMillis()
        snapshot.books.filterNot { snapshot.isNotebookTrashed(it) }.forEach { book ->
            val due = nextVersionAt.getOrPut(book.id) {
                versionStore.list(book.id).firstOrNull()?.created?.plus(NotebookVersions.INTERVAL_MS) ?: 0L
            }
            if (now >= due && (due == 0L || book.modified > due - NotebookVersions.INTERVAL_MS)) {
                nextVersionAt[book.id] = now + NotebookVersions.INTERVAL_MS
                runCatching { versionStore.create(book.id, book.notebook, now) }.onFailure { error ->
                    main.post { versionWarning = "Automatic recovery point failed: ${error.message}" }
                }
            }
        }
    }

    // ---- Search inside handwriting, PDFs and scans ----
    private val searchIndex = SearchIndex(File(application.filesDir, "search-index.txt"))
    /** Changes whenever more pages have been read, so search results refresh. */
    var searchIndexVersion by mutableIntStateOf(0)
        private set
    private var indexBusy = false
    private val indexRun = Runnable { startIndexing() }
    /** The words read from a page's handwriting and pictures, once it has been read. */
    fun indexedText(page: NoteDocument): String? { searchIndexVersion; return searchIndex.textOf(page) }
    private fun indexLater(delay: Long) { main.removeCallbacks(indexRun); main.postDelayed(indexRun, delay) }
    /** Reads, in the background, every page that changed since it was last read. */
    private fun startIndexing() {
        if (indexBusy || !ready) return
        indexBusy = true
        val snapshot = library
        indexer.execute {
            try {
                var handwriting = true
                var read = 0
                val keys = HashSet<String>()
                for (book in snapshot.books.filterNot(snapshot::isNotebookTrashed)) for (index in 0 until book.pageCount) {
                    val page = runCatching { book.notebook.pages[index] }.getOrNull() ?: continue
                    val key = pageFingerprint(page) ?: continue
                    keys += key
                    if (searchIndex[key] != null) continue
                    val lines = if (!handwriting) null else runCatching {
                        handwritingLines(page).map { HandwritingToText.recognize(it, page.pageSize) }.filter { it.isNotBlank() }
                    }.onFailure { handwriting = false }.getOrNull()
                    // Without the handwriting model (no connection yet) the page is read again later.
                    if (lines == null && page.strokes.any { it.tool == InkTool.PEN }) continue
                    val pictures = page.shownStrokes().filter { it.tool == InkTool.IMAGE }
                      val scanned = if (pictures.isEmpty()) "" else runCatching {
                          val native = if (page.pdfSource() != null && pictures.size == 1) page.nativePdfText().takeIf { it.isNotBlank() } else null
                          native ?: NoteFiles.recognizeText(page.copy(strokes = pictures))
                      }.getOrNull() ?: continue
                    searchIndex[key] = (lines.orEmpty() + scanned).joinToString("\n").trim()
                    if (++read % 5 == 0) { runCatching { searchIndex.save() }; main.post { searchIndexVersion++ } }
                }
                searchIndex.keepOnly(keys)
                runCatching { searchIndex.save() }
            } finally {
                main.post { indexBusy = false; searchIndexVersion++ }
            }
        }
    }
    // Earlier single-file formats; read once for migration and otherwise left untouched.
    private val file = AtomicFile(File(application.filesDir, "library.onlb"))
    private val oldNotebookFile = AtomicFile(File(application.filesDir, "notebook.onbk"))
    // Single-page note from before notebooks; read once for migration and otherwise left untouched.
    private val legacyFile = AtomicFile(File(application.filesDir, "current-note.onote"))
    private val main = Handler(Looper.getMainLooper())

    init { load() }

    fun retry() {
        if (ready) save() else load()
    }

    private fun load() {
        failed = false
        status = "Loading notes\u2026"
        disk.execute {
            var migrated = false
            val result = runCatching {
                fun <T> readIfPresent(source: AtomicFile, read: (java.io.InputStream) -> T): T? {
                    return try { source.openRead().use(read) } catch (error: FileNotFoundException) {
                        if (source.baseFile.exists() || File(source.baseFile.path + ".bak").exists()) throw error
                        null
                    }
                }
                val started = android.os.SystemClock.elapsedRealtime()
                val stored = store.readSelected(Looper.getMainLooper().thread)
                if (getApplication<Application>().applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE != 0 && stored != null) {
                    val elapsed = android.os.SystemClock.elapsedRealtime() - started
                    val pages = stored.selected?.notebook?.pages.orEmpty()
                    val bytes = File(getApplication<Application>().filesDir, "library/pages").listFiles().orEmpty().sumOf { it.length() }
                    val media = pages.sumOf { page -> page.savedInk().flatMap(Ink::embeddedMedia).distinct().sumOf { it.length.toLong() } }
                    android.util.Log.d("OpenNoteLibrary", "readMs=$elapsed books=${stored.books.size} pages=${stored.books.sumOf { it.pageCount }} pageBytes=$bytes decodedPages=${pages.size} decodedEmbeddedMediaBytes=$media")
                }
                stored ?: run {
                    migrated = true
                    readIfPresent(file, NotebookLibraryCodec::read) ?: run {
                        val previous = readIfPresent(oldNotebookFile, NotebookCodec::read)
                            ?: readIfPresent(legacyFile, NoteCodec::read)?.let { Notebook(listOf(it)) }
                        if (previous != null) NotebookLibrary.migrate(previous) else NotebookLibrary()
                    }
                }
            }
            main.post {
                result.onSuccess {
                    val withLooks = runCatching { withFolderLooksFromSettings(it) }.getOrDefault(it)
                    library = withLooks
                    ready = true
                    prepareLocalSync()
                    status = ""
                    indexer.execute { searchIndex.load(); main.post { searchIndexVersion++ } }
                    indexLater(20_000L)
                    if (withLooks.folderDetails != it.folderDetails || withLooks.display != it.display) {
                        save(syncToCloud = false) { saved -> if (saved) preferences.edit { putBoolean("folder_looks_in_library", true) } }
                    } else {
                        preferences.edit { putBoolean("folder_looks_in_library", true) }
                        if (migrated) save(syncToCloud = false)
                    }
                    if (cloudEnabled && cloudToken != null) syncNow()
                }.onFailure {
                    failed = true
                    status = "Could not open notes. Your saved file has been kept."
                }
            }
        }
    }

    var tableDefaults by mutableStateOf(TableData.decode(preferences.getString("table_defaults", "").orEmpty()) ?: TableData(4, 3))
        private set
    /** Inserts a table and remembers its style and dimensions for the next insertion. */
    fun insertTable(data: TableData, center: InkPoint = InkPoint(0.5f, 0.4f)) {
        if (!ready) return
        tableDefaults = data.copy(cells = List(data.rows * data.columns) { "" })
        preferences.edit { putString("table_defaults", tableDefaults.encode()) }
        val index = document.strokes.size
        change(document.add(tableInk(data.rows, data.columns, document.pageSize, center, document.color, data)))
        placedObjects(setOf(index))
    }
    fun editTable(index: Int, data: TableData, fontSize: Float) {
        val ink = document.strokes.getOrNull(index)?.takeIf { it.tool == InkTool.TABLE && !it.locked } ?: return
        val before = ink.table
        change(document.replace(mapOf(index to ink.copy(text = data.encode(), width = fontSize.coerceIn(6f, 96f)))), keepSelection = true)
        // A change of look (not of cell text) becomes the style of the next new table.
        if (before == null || before.copy(cells = data.cells) != data) rememberTableStyle(data)
    }
    /** The look and size of [data] (without its text) is offered for the next new table. */
    fun rememberTableStyle(data: TableData) {
        val style = runCatching { data.copy(cells = List(data.rows * data.columns) { "" }, merges = emptyList(), cellStyles = emptyMap()) }.getOrNull() ?: return
        if (style == tableDefaults) return
        tableDefaults = style
        preferences.edit { putString("table_defaults", style.encode()) }
    }

    fun add(ink: Ink) = change(document.add(ink))
    fun erase(indices: Set<Int>) = change(document.erase(indices))
    // ---- Undo for everything (as in Notewise 3.6) ----
    // One history per notebook mixes drawing on a page with page changes (add, delete, move,
    // duplicate, templates, bookmarks), so Undo always reverses the most recent action of either
    // kind. It lives in memory; after a restart Undo falls back to the open page's own history.
    private sealed interface Step {
        /** Something drawn or edited on page [index]; that page's own undo list holds the details. */
        data class Page(val index: Int) : Step
        /** The page list as it was [before] and [after] a page change. */
        data class Pages(val before: Notebook, val after: Notebook, val contentChanged: Boolean = true) : Step
        /** A page transfer and any links following its pages must be undone together. */
        data class Transfer(val before: Map<String, Notebook>, val after: Map<String, Notebook>) : Step
    }
    private val undoSteps = mutableMapOf<String, MutableList<Step>>()
    private val redoSteps = mutableMapOf<String, MutableList<Step>>()
    /** Bumped whenever the histories change, so the Undo and Redo buttons update. */
    private var historyVersion by mutableIntStateOf(0)
    private var replaying = false
    private fun record(bookId: String?, step: Step) {
        if (replaying || bookId == null) return
        undoSteps.getOrPut(bookId) { mutableListOf() }.apply { add(step); if (size > MAX_HISTORY) removeAt(0) }
        redoSteps.remove(bookId)
        historyVersion++
    }
    /** Forgets the histories, for when a notebook changed from outside (sync, restore). */
    private fun forgetHistory() { undoSteps.clear(); redoSteps.clear(); historyVersion++ }
    val canUndo: Boolean get() { historyVersion; return undoSteps[library.selectedId].orEmpty().isNotEmpty() || document.undo.isNotEmpty() }
    val canRedo: Boolean get() { historyVersion; return redoSteps[library.selectedId].orEmpty().isNotEmpty() || document.redo.isNotEmpty() }
    fun undo() = step(undo = true)
    fun redo() = step(undo = false)
    private fun step(undo: Boolean) {
        if (!ready) return
        val id = library.selectedId ?: return
        val from = (if (undo) undoSteps else redoSteps)[id]
        val step = from?.removeLastOrNull()
        if (step == null) {
            // Nothing in this session's history: the page's own (saved) history still works.
            if (undo) change(document.undoLast()) else change(document.redoLast())
            return
        }
        replaying = true
        try {
            when (step) {
                is Step.Transfer -> {
                    val expected = if (undo) step.after else step.before
                    val restore = if (undo) step.before else step.after
                    if (expected.any { (bookId, pages) ->
                        val current = library.books.firstOrNull { it.id == bookId && !library.isNotebookTrashed(it) }
                        current == null || !current.copy(notebook = pages).sameCloudContent(current)
                    }) {
                        from?.add(step)
                        showMessage("Cannot undo this move because an affected notebook changed. Undo those edits first.")
                        return
                    }
                    library = library.copy(books = library.books.map { book ->
                        restore[book.id]?.let { book.copy(notebook = it).editedNow() } ?: book
                    })
                    restore.keys.filter { it != id }.forEach { undoSteps.remove(it);redoSteps.remove(it) }
                    selection = emptySet();fitPage();save()
                }
                is Step.Page -> {
                    val page = notebook.pages.getOrNull(step.index) ?: return
                    val next = if (undo) page.undoLast() else page.redoLast()
                    val moved = step.index != notebook.current
                    selection = emptySet()
                    library = library.update(notebook.copy(pages = notebook.pages.toMutableList().also { it[step.index] = next }, current = step.index))
                        .metadata(id) { it.editedNow() }
                    if (moved) fitPage()
                    save()
                }
                is Step.Pages -> {
                    // The notebook as it is now (with the pages' own redo lists) is what the opposite
                    // step returns to, so redoing a page change keeps what was drawn after it redoable.
                    val now = notebook
                    changePages(if (undo) step.before else step.after, step.contentChanged)
                    val applied = notebook
                    (if (undo) redoSteps else undoSteps).getOrPut(id) { mutableListOf() }
                        .add(if (undo) Step.Pages(applied, now, step.contentChanged) else Step.Pages(now, applied, step.contentChanged))
                    return
                }
            }
            (if (undo) redoSteps else undoSteps).getOrPut(id) { mutableListOf() }.add(step)
        } finally {
            replaying = false
            historyVersion++
        }
    }
    fun clear() = change(document.erase(document.strokes.indices.filter { !document.strokes[it].locked }.toSet()))
    private var brushWidth by mutableFloatStateOf(preferences.getFloat("brush_width", 0f))
    val penWidth: Float get() = if (penStyle.isBrush && brushWidth in 1f..penStyle.maxDrawingWidth) brushWidth else document.width
    private var brushColor by mutableStateOf(
        if (preferences.contains("brush_color")) preferences.getInt("brush_color", 0) else null)
    val creativeBrushColor: Int get() = brushColor ?: document.color
    val penColor: Int get() = if (penStyle.isBrush) creativeBrushColor else document.color

    var highlighterWidthSetting by mutableFloatStateOf(preferences.getFloat("highlighter_width", 3f).coerceIn(1f, 10f))
        private set

    fun selectHighlighterWidth(width: Float) {
        if (width !in 1f..10f || width == highlighterWidthSetting) return
        highlighterWidthSetting = width
        preferences.edit { putFloat("highlighter_width", width) }
    }

    fun selectPenWidth(width: Float) {
        if (width !in 1f..penStyle.maxDrawingWidth) return
        if (penStyle.isBrush) {
            brushWidth = width
            preferences.edit { putFloat("brush_width", width) }
        } else selectWidth(width)
    }

    var penPresets by mutableStateOf(boundedPenPresets(preferences.getString("pen_presets", "").orEmpty().split(';').mapNotNull(::decodePenPreset)))
        private set
    fun savePenPreset() {
        val preset = PenPreset(penColor, penWidth, penStyle, penLineStyle,
            pressureSensitivity.takeIf { penStyle.usesPressure }, stabilization)
        if (preset !in penPresets && penPresets.count { it.style.isBrush == preset.style.isBrush } < 8) {
            penPresets = penPresets + preset; persistPenPresets()
        }
    }
    fun removePenPreset(index: Int) {
        penPresets = penPresets.filterIndexed { i, _ -> i != index }; persistPenPresets()
    }
    fun applyPenPreset(preset: PenPreset) {
        if (preset.width !in 1f..preset.style.maxDrawingWidth) return
        selectPenStyle(preset.style)
        selectPenLineStyle(preset.lineStyle)
        if (preset.style.usesPressure) preset.pressureSensitivity?.let(::selectPressureSensitivity)
        preset.stabilization?.let(::selectStabilization)
        if (preset.style.isBrush) {
            selectPenWidth(preset.width)
            selectPenColor(preset.color)
        } else {
            rememberBrushColor()
            rememberBrushWidth()
            changePenSettings(document.copy(color = preset.color, width = preset.width))
        }
    }
    private fun persistPenPresets() { preferences.edit {
        putString("pen_presets", penPresets.joinToString(";", transform = ::encodePenPreset))
    } }
    private fun rememberBrushColor() {
        if (brushColor != null) return
        brushColor = document.color
        preferences.edit { putInt("brush_color", document.color) }
    }

    fun selectPenColor(color: Int) {
        if (penStyle.isBrush) {
            brushColor = color
            preferences.edit { putInt("brush_color", color) }
        } else selectColor(color)
    }

    fun selectColor(color: Int) {
        if (document.color != color) rememberBrushColor()
        changePenSettings(document.copy(color = color))
    }
    private fun rememberBrushWidth() {
        if (brushWidth in 1f..PenStyle.BRUSH.maxDrawingWidth) return
        brushWidth = document.width
        preferences.edit { putFloat("brush_width", brushWidth) }
    }

    fun selectWidth(width: Float) {
        if (document.width != width) rememberBrushWidth()
        changePenSettings(document.copy(width = width))
    }
    fun selectHighlighterColor(color: Int) = changePenSettings(document.copy(highlighterColor = color))

    private fun changePenSettings(note: NoteDocument) {
        if (!ready || library.selected == null || note == document) return
        library = library.update(notebook.withPage(note))
        save(syncToCloud = false)
    }
    fun applyPaper(template: PageTemplate, style: PaperStyle, allPages: Boolean, pageSize: PageSize = document.pageSize) {
        changePages(notebook.withPageAppearance(template, style, pageSize, allPages))
    }
    fun selectTemplate(template: PageTemplate) = change(document.copy(template = template))

    /** Indices of lasso-selected strokes; view state only, never saved. */
    val editorToolState = mutableStateOf(EditorTool.PEN)
    private var placedSession by mutableStateOf(PlacedSelection())
    val placedSelectionActive: Boolean get() = placedSession.active
    private var selectedObjects by mutableStateOf(emptySet<Int>())
    /** How far the current selection has been turned (degrees); its frame turns with it. A new selection starts upright. */
    var selectionAngle by mutableStateOf(0f)
        private set

    var selection: Set<Int>
        get() = selectedObjects
        private set(value) {
            if (value != selectedObjects) selectionAngle = 0f
            selectedObjects = value
            if (value.isEmpty()) dismissPlacedSelection(clearSelection = false)
        }

    /** The single completion point for explicit paste and insertion operations. */
    fun placedObjects(indices: Set<Int>) {
        select(indices)
        if (selection.isEmpty()) return
        placedSession = placedSession.place(editorToolState.value)
        editorToolState.value = EditorTool.LASSO
    }

    fun dismissPlacedSelection(tool: EditorTool? = null, clearSelection: Boolean = true) {
        if (!placedSession.active) return
        val restored = placedSession.dismiss(tool)!!
        placedSession = PlacedSelection()
        editorToolState.value = restored
        if (clearSelection) select(emptySet())
    }
    private data class LassoArea(val book: String?, val page: Int, val document: NoteDocument,
        val selection: Set<Int>, val outline: List<InkPoint>, val rectangle: Boolean)
    private var lassoArea: LassoArea? = null
    fun select(indices: Set<Int>, outline: List<InkPoint>? = null, rectangle: Boolean = false) {
        if (!ready) return
        unlockOfferState = null
        skippedLockedState = null
        // Choosing a sticky note or table also takes what is written on it, so they move as one.
        // Writing hidden on a folded sticky note is not shown as selected; it still travels with the note (see [carried]).
        selection = (withContents(document.strokes, indices) - hiddenByFoldedStickies(document.strokes)).filter { i -> document.strokes.getOrNull(i)?.let {
            !it.isBackground && (!it.locked || selectionOptions.includeLocked)
        } == true }.toSet()
        lassoArea = outline?.takeIf { it.size >= (if (rectangle) 2 else 3) && selection.isNotEmpty() }?.let {
            LassoArea(library.selectedId, notebook.current, document, selection, it.toList(), rectangle)
        }
    }
    fun lockSelection(locked: Boolean) {
        change(document.lockObjects(carried,locked), keepSelection = true)
    }
    /** A deliberate tap on sticky paper's header can select it even when locked. */
    fun selectStickyHeader(index: Int) {
        if (!ready || document.strokes.getOrNull(index)?.tool != InkTool.STICKY) return
        selection = withContents(document.strokes, setOf(index)) - hiddenByFoldedStickies(document.strokes)
    }
    /** Applies a style change to every unlocked shape in the selection (fill only where the shape can be filled), as one undo step. */
    fun restyleSelectedShapes(fillOnly: Boolean = false, transform: (ShapeStyle) -> ShapeStyle) {
        if (!ready) return
        val pageSize = document.pageSize
        val changes = selection.mapNotNull { index ->
            document.strokes.getOrNull(index)?.takeIf { ink ->
                val shape = ink.shape
                shape != null && !ink.locked && (!fillOnly || shape.kind.canFill)
            }?.let { ink -> index to transform(ShapeStyle.from(ink)).apply(ink, pageSize) }
        }.toMap()
        if (changes.isNotEmpty()) change(document.replace(changes), keepSelection = true)
    }

    // Locked objects cannot be selected; these let the user find and unlock them.
    private val pageKey: Pair<String?, Int> get() = library.selectedId to notebook.current
    private fun unlockable(index: Int): Boolean = document.strokes.getOrNull(index)?.let { it.locked && !it.isBackground } == true
    /** Locked objects on the current page (never PDF/background pages). */
    val lockedObjectIndices: List<Int> get() = document.strokes.indices.filter(::unlockable)
    private var unlockOfferState by mutableStateOf<Pair<Pair<String?, Int>, Int>?>(null)
    /** A locked object tapped with the Lasso: a small "Unlock" button is shown on it. */
    val unlockOffer: Int? get() = unlockOfferState?.takeIf { it.first == pageKey }?.second?.takeIf(::unlockable)
    fun offerUnlock(index: Int) { if (unlockable(index)) unlockOfferState = pageKey to index }
    private var skippedLockedState by mutableStateOf<Pair<Pair<String?, Int>, Set<Int>>?>(null)
    /** Locked objects inside the last lasso, which were not selected. */
    val skippedLocked: Set<Int> get() = skippedLockedState?.takeIf { it.first == pageKey }?.second?.filter(::unlockable)?.toSet().orEmpty()
    fun reportSkippedLocked(indices: Set<Int>) {
        skippedLockedState = indices.filter(::unlockable).toSet().takeIf { it.isNotEmpty() }?.let { pageKey to it }
    }
    fun dismissSkippedLocked() { skippedLockedState = null }
    /** Unlocks the skipped objects and adds them to the current selection. */
    fun unlockSkipped() {
        val skipped = skippedLocked
        skippedLockedState = null
        if (skipped.isEmpty()) return
        val keep = selection
        change(document.lockObjects(skipped, false), keepSelection = true)
        select(keep + skipped)
    }
    /** Unlocks [indices] (locked, non-background objects only) as one undo step and selects them. */
    fun unlockObjects(indices: Set<Int>) {
        val valid = indices.filter(::unlockable).toSet()
        unlockOfferState = null
        if (valid.isEmpty()) return
        change(document.lockObjects(valid, false))
        select(valid)
    }
    private var unlockModeState by mutableStateOf<Pair<Pair<String?, Int>, Set<Int>>?>(null)
    /** "Unlock objects…": the locked objects chosen so far, or null when that mode is off. */
    val unlockChoices: Set<Int>? get() = unlockModeState?.takeIf { it.first == pageKey }?.second
    fun startUnlockMode() {
        if (!ready) return
        if (lockedObjectIndices.isEmpty()) { showMessage("No locked objects on this page"); return }
        dismissPlacedSelection()
        select(emptySet())
        editorToolState.value = EditorTool.LASSO
        unlockModeState = pageKey to emptySet()
    }
    fun toggleUnlockChoice(index: Int) {
        val chosen = unlockChoices ?: return
        if (!unlockable(index)) return
        unlockModeState = pageKey to (if (index in chosen) chosen - index else chosen + index)
    }
    /** A lasso in unlock mode: chooses all locked objects inside, or unchooses them if all were chosen. */
    fun toggleUnlockChoices(indices: Set<Int>) {
        val chosen = unlockChoices ?: return
        val valid = indices.filter(::unlockable)
        if (valid.isEmpty()) return
        unlockModeState = pageKey to (if (valid.all { it in chosen }) chosen - valid.toSet() else chosen + valid)
    }
    fun chooseAllLocked() { if (unlockChoices != null) unlockModeState = pageKey to lockedObjectIndices.toSet() }
    fun cancelUnlockMode() { unlockModeState = null }
    fun unlockChosen() {
        val chosen = unlockChoices ?: return
        unlockModeState = null
        unlockObjects(chosen)
    }
    /** The selection plus the writing hidden on folded sticky notes in it, which moves, copies and deletes along. */
    private val carried: Set<Int> get() = withContents(document.strokes, selection)
    fun transformSelection(dx: Float, dy: Float, scale: Float) =
        change(document.transform(if (scale == 1f) carried else selection, dx, dy, scale), keepSelection = true)
    fun flipSelection(horizontal: Boolean) = change(document.flipObjects(selection, horizontal), keepSelection = true)
    /**
     * Moves the selection (with writing carried on its sticky notes) to page [target], with its top-left
     * corner at ([left], [top]) in that page's normalized coordinates. One undoable step; the target page
     * becomes the current page and the moved objects stay selected.
     */
    fun moveSelectionToPage(target: Int, left: Float, top: Float) {
        if (!ready || library.selected == null || target !in notebook.pages.indices || target == notebook.current) return
        transferSelection(notebook, notebook.current, target, left, top)
    }
    /**
     * "Move to page…": the selection keeps its place on the page. [target] null puts it on a new page
     * inserted after this one. One undoable step either way.
     */
    fun moveSelectionToPageNumber(target: Int?) {
        if (!ready || library.selected == null) return
        val box = selectionBounds(document.strokes, carried) ?: return
        if (target == null) {
            if (notebook.pages.size >= NotebookCodec.MAX_PAGES) { showMessage("Notebook page limit reached"); return }
            val source = notebook.current
            transferSelection(notebook.insertPage(source + 1), source, source + 1, box.minX, box.minY)
        } else if (target in notebook.pages.indices && target != notebook.current)
            transferSelection(notebook, notebook.current, target, box.minX, box.minY)
    }
    /** Moves the current selection from page [sourceIndex] of [base] onto page [target] of [base]. */
    private fun transferSelection(base: Notebook, sourceIndex: Int, target: Int, left: Float, top: Float) {
        val moved = carried
        val destination = base.pages[target]
        val media = moved.asSequence().mapNotNull { document.strokes.getOrNull(it) }.flatMap(Ink::embeddedMedia).distinct().toList()
        if (!destination.canEmbedMedia(*media.toTypedArray())) {
            showMessage("Page ${target + 1} has reached its embedded media limit.")
            return
        }
        val (source, receiving, placed) = transferObjects(base.pages[sourceIndex], destination, moved, left, top) ?: return
        val next = base.copy(pages = base.pages.mapIndexed { index, page ->
            when (index) { sourceIndex -> source; target -> receiving; else -> page }
        }).let { if (it.current == target) it else it.goTo(target) }
        record(library.selectedId, Step.Pages(notebook, next, true))
        library = library.update(next).metadata(library.selectedId!!) { it.editedNow() }
        zoomRequest = null
        if (!continuousPages) fitPage()
        save()
        select(placed)
    }
    var showMoveToPage by mutableStateOf(false)
        private set
    fun openMoveToPage() { if (selection.isNotEmpty()) showMoveToPage = true }
    fun closeMoveToPage() { showMoveToPage = false }

    // Where each visible sheet is on screen (root coordinates), so a dragged selection finds the page under the finger.
    private val sheetAreas = HashMap<Int, CanvasDropArea>()
    private var sheetAreasBook: String? = null
    internal fun updateSheetArea(book: String?, page: Int, area: CanvasDropArea?) {
        if (area == null) {
            if (book == sheetAreasBook) sheetAreas.remove(page)
            return
        }
        if (book != sheetAreasBook) { sheetAreas.clear(); sheetAreasBook = book }
        sheetAreas[page] = area
    }
    internal fun sheetAt(root: androidx.compose.ui.geometry.Offset): Pair<Int, CanvasDropArea>? {
        if (sheetAreasBook != library.selectedId) return null
        return sheetAreas.entries.firstOrNull { (page, area) -> page in notebook.pages.indices && area.visible.contains(root) }
            ?.let { it.key to it.value }
    }
    /** The selection being dragged over another page in continuous view; drawn above all sheets. */
    internal var crossPageDrag by mutableStateOf<CrossPageDrag?>(null)
    /** True while a selection is moved in continuous view, so the page list scrolls near its edges. */
    internal var movingSelection by mutableStateOf(false)
    /** Finger position (root coordinates) of that move; read every frame by the page list. */
    @Volatile internal var movePointer: androidx.compose.ui.geometry.Offset? = null
    fun resizeSelection(target: SelectionBounds) {
        val next = document.resizeObjects(selection, target)
        if (next == document && selection.any { document.strokes.getOrNull(it)?.isFoldedSticky == true })
            operationMessage = "The unfolded note would not fit on the page. Move it inward first."
        else change(next, keepSelection = true)
    }
    /** Dragging a side of a selected sticky note or table stretches only the paper or table. */
    fun resizeContainers(target: SelectionBounds) = change(document.resizeContainers(selection, target), keepSelection = true)

    /** Puts a new sticky note on the page (Notewise 3.6) and selects it; write on it with the pen. */
    fun addStickyNote(center: InkPoint = InkPoint(0.5f, 0.35f)) {
        if (!ready) return
        // Leave pending ink intact; entering sticky-note writing must never type it into a text box.
        main.removeCallbacks(recognizeLater); pendingWriting.clear(); closeWriting()
        val index = document.strokes.size
        change(document.add(stickyNote(center, document.pageSize, stickyColor).withStickyAuthor(stickyAuthor)))
        placedObjects(setOf(index))
    }
    fun toggleStudyTape(index: Int) {
        val ink = document.strokes.getOrNull(index)?.takeIf { it.isStudyTape && !it.locked } ?: return
        change(document.replace(mapOf(index to ink.toggledStudyTape())))
    }
    var tapeWidth by mutableFloatStateOf(preferences.getFloat("study_tape_width", 40f).coerceIn(16f, 120f))
        private set
    fun selectTapeWidth(width: Float) {
        tapeWidth = width.coerceIn(16f, 120f)
        preferences.edit { putFloat("study_tape_width", tapeWidth) }
    }
    var tapeColor by mutableIntStateOf(preferences.getInt("study_tape_color", DEFAULT_TAPE_COLOR) or 0xff000000.toInt())
        private set
    fun selectTapeColor(color: Int) {
        tapeColor = color or 0xff000000.toInt()
        preferences.edit { putInt("study_tape_color", tapeColor) }
    }
    var tapeLineMode by mutableStateOf(TapeLineMode.entries.firstOrNull { it.name == preferences.getString("study_tape_line", "") }
        ?: TapeLineMode.ALWAYS)
        private set
    fun selectTapeLineMode(mode: TapeLineMode) {
        tapeLineMode = mode
        preferences.edit { putString("study_tape_line", mode.name) }
    }
    var tapePattern by mutableStateOf(StudyTapePattern.entries.firstOrNull { it.name == preferences.getString("study_tape_pattern", "") } ?: StudyTapePattern.SOLID)
        private set
    fun selectTapePattern(pattern: StudyTapePattern) {
        tapePattern = pattern; preferences.edit { putString("study_tape_pattern", pattern.name) }
    }
    var tapeShape by mutableStateOf(StudyTapeShape.entries.firstOrNull {
        it.name == preferences.getString("study_tape_shape", null)
    } ?: StudyTapeShape.LINE)
        private set
    fun selectTapeShape(shape: StudyTapeShape) {
        tapeShape = shape
        preferences.edit { putString("study_tape_shape", shape.name) }
    }
    var studyTapeIntroDismissed by mutableStateOf(preferences.getBoolean("study_tape_intro_dismissed", false))
        private set
    fun dismissStudyTapeIntro() {
        studyTapeIntroDismissed = true
        preferences.edit { putBoolean("study_tape_intro_dismissed", true) }
    }
    fun revealStudyTapes(reveal: Boolean) {
        change(document.replace(document.strokes.indices.filter { document.strokes[it].isStudyTape && !document.strokes[it].locked }
            .associateWith { document.strokes[it].withStudyTapeRevealed(reveal) }))
    }
    /** Paper colour for new sticky notes; the last one chosen is remembered. */
    var stickyColor by mutableIntStateOf(preferences.getInt("sticky_color", STICKY_COLORS.first()))
        private set
    var stickyAuthor by mutableStateOf(preferences.getString("sticky_author", "").orEmpty())
        private set
    fun selectStickyAuthor(author: String) {
        stickyAuthor = author.trim().replace(Regex("[\\r\\n\\t]+"), " ").take(60)
        preferences.edit { putString("sticky_author", stickyAuthor) }
    }
    fun setStickyAuthor(index: Int, author: String) {
        val ink = document.strokes.getOrNull(index)?.takeIf { it.tool == InkTool.STICKY && !it.locked } ?: return
        selectStickyAuthor(author)
        change(document.replace(mapOf(index to ink.withStickyAuthor(stickyAuthor))), keepSelection = true)
    }
    fun recolorStickyNotes(paper: Int) = recolorSelectedStickyNotes(paper, preserveOpacity = false)
    fun recolorStickyNotesRgb(paper: Int) = recolorSelectedStickyNotes(paper, preserveOpacity = true)
    private fun recolorSelectedStickyNotes(paper: Int, preserveOpacity: Boolean) {
        val changes = selection.sorted().mapNotNull { index ->
            val ink = document.strokes.getOrNull(index)?.takeIf { it.tool == InkTool.STICKY && !it.locked } ?: return@mapNotNull null
            val color = if (preserveOpacity) withInkRgb(ink.fillColor ?: STICKY_COLORS.first(), paper) else paper
            index to ink.copy(fillColor = color)
        }.toMap()
        val default = changes.values.firstOrNull()?.fillColor ?: return
        stickyColor = default
        preferences.edit { putInt("sticky_color", default) }
        change(document.replace(changes), keepSelection = true)
    }

    /** Folds a sticky note into a small circle, or opens a folded one; its writing is hidden meanwhile. */
    fun toggleStickyFold(index: Int) {
        change(document.toggleSticky(index), keepSelection = placedSelectionActive)
    }

    /** Turns page [index] a quarter turn; Undo turns it back. */
    fun rotatePage(index: Int, clockwise: Boolean) {
        if (!ready || index !in notebook.pages.indices) return
        stopAudio(); stopPlayingAudio()
        changePages(notebook.copy(pages = notebook.pages.mapIndexed { i, page -> if (i == index) page.rotatedQuarter(clockwise) else page }))
    }
    fun rotateSelection(degrees: Float) {
        val next = document.rotateObjects(selection,degrees)
        if (next == document) operationMessage = "The rotated selection would not fit on the page. Resize it first."
        else {
            change(next,keepSelection = true)
            selectionAngle = (selectionAngle + degrees) % 360f
        }
    }
    fun groupSelection() = change(document.groupObjects(selection), keepSelection = true)
    fun ungroupSelection() = change(document.ungroupObjects(selection), keepSelection = true)
    fun alignSelection(alignment: ObjectAlignment) = change(document.alignObjects(selection, alignment), keepSelection = true)
    fun deleteSelection() = change(document.erase(carried))

    fun insertPage(position: Int, template: PageTemplate = document.template) {
        stopAudio(); stopPlayingAudio(); changePages(notebook.insertPage(position, template))
    }
    fun addPage() = insertPage(notebook.current + 1)
    /** Append once, only if the notebook that received the gesture is still open and unchanged in size. */
    fun appendPageAfterPull(bookId: String?, pageCount: Int) {
        if (!ready || bookId == null || library.selectedId != bookId || recordingAudio ||
            notebook.pages.size != pageCount || pageCount >= NotebookCodec.MAX_PAGES) return
        // Use the last page's paper and the same undoable page command as Insert page.
        val last = notebook.goTo(notebook.pages.lastIndex)
        changePages(last.insertPage(last.pages.size))
    }
    fun deletePages(indices: Set<Int>) { stopAudio(); stopPlayingAudio(); changePages(notebook.deletePages(indices)) }
    private fun updatePageMetadata(index: Int,transform: (NoteDocument) -> NoteDocument) {
        if (!ready || index !in notebook.pages.indices || library.selectedId == null) return
        val next = notebook.copy(pages = notebook.pages.mapIndexed { i,page -> if (i == index) transform(page) else page })
        record(library.selectedId, Step.Pages(notebook, next))
        library = library.update(next).metadata(library.selectedId!!) { it.editedNow() }
        save()
    }
    fun setPageHeading(index: Int,heading: PageHeading?) = updatePageMetadata(index) { it.copy(heading = heading) }
    fun togglePageBookmark(index: Int) = updatePageMetadata(index) { it.copy(bookmarked = !it.bookmarked) }
    fun deletePage() { stopAudio(); stopPlayingAudio(); changePages(notebook.deleteCurrent()) }
    fun goToPage(index: Int) {
        stopAudio(); stopPlayingAudio()
        changePages(notebook.goTo(index), contentChanged = false)
    }

    fun swipePage(step: Int) {
        val target = notebook.current + step
        if (target in notebook.pages.indices) goToPage(target)
        else {
            fitPage()
            if (!failed) status = if (step > 0) "Last page. Tap Add page to continue." else "First page."
        }
    }

    /** Notebook page commands join the undo history; each page also retains its ink history. */
    private fun changePages(next: Notebook, contentChanged: Boolean = true) {
        if (!ready || library.selected?.loaded != true || next == notebook) return
        record(library.selectedId, Step.Pages(notebook, next, contentChanged))
        selection = emptySet()
        library = library.update(next)
        if (contentChanged) library = library.metadata(library.selectedId!!) { it.editedNow() }
        if (continuousPages) {
            zoomRequest = null
            continuousPageJump++
        } else fitPage()
        save(syncToCloud = contentChanged)
    }

    private fun change(note: NoteDocument, keepSelection: Boolean = false) {
        if (!ready || library.selected?.loaded != true || note == document) return
        // Any other stroke change may shift indices, so the selection would point at the wrong ink.
        if (!keepSelection && note.strokes != document.strokes) selection = emptySet()
        // A new entry in the page's own undo list is a new action in the notebook's history.
        if (note.undo.size > document.undo.size) record(library.selectedId, Step.Page(notebook.current))
        library = library.update(notebook.withPage(note)).metadata(library.selectedId!!) { it.editedNow() }
        save()
    }

    private fun NamedNotebook.editedNow() = copy(
        modified = maxOf(System.currentTimeMillis(), modified.coerceAtMost(Long.MAX_VALUE - 1) + 1))

    private fun save(syncToCloud: Boolean = true, onSaved: ((Boolean) -> Unit)? = null) {
        val snapshot = library
        val version = ++revision
        indexLater(INDEX_DELAY_MS)
        cloudSavePending = cloudSavePending || syncToCloud
        failed = false
        status = "Saving\u2026"
        disk.execute {
            val started = System.nanoTime()
            val result = runCatching { store.write(snapshot, pinSnapshot = true) }
            val millis = (System.nanoTime() - started) / 1_000_000
            val pages = store.lastPagesWritten
            main.post {
                if (result.isSuccess) {
                    lastSaveMillis = millis
                    lastSavePages = pages
                    durableRevision = version
                    library = library.releaseSavedBooks(snapshot, result.getOrThrow(), retiringNotebookIds,
                        setOfNotNull(library.selectedId, splitBookId))
                    retiringNotebookIds.removeAll { id -> library.books.none { it.id == id && it.loaded } }
                    // A newer edit may already be queued on slow storage. Publish each durable
                    // snapshot in disk order so continuous writing cannot starve the Wi-Fi peer.
                    localNetwork?.update(result.getOrThrow())
                }
                if (version == revision) {
                    failed = result.isFailure
                    status = if (failed) "Save failed. Keep the app open and retry." else "Saved"
                    if (!failed) {
                        if (localNetwork == null) prepareLocalSync()
                        if (cloudSavePending) { cloudSavePending = false; scheduleCloudSync() }
                        main.postDelayed({
                            // An older save must not dismiss a newer save or its error message.
                            if (version == revision && !failed) status = ""
                        }, 2_000L)
                    }
                }
                onSaved?.invoke(result.isSuccess)
            }
            if (result.isSuccess && pages > 0) automaticRecovery.offer(result.getOrThrow())
        }
    }

    internal var drawingInstruments by mutableStateOf(emptyList<DrawingInstrument>())
        private set
    internal fun showsRuler(kind: RulerKind) = drawingInstruments.any { it.kind != InstrumentKind.PROTRACTOR && it.rulerKind == kind }
    val protractorEnabled get() = drawingInstruments.any { it.kind == InstrumentKind.PROTRACTOR }

    fun chooseRuler(kind: RulerKind) {
        val instrumentKind = if (kind.isTriangle) InstrumentKind.SET_SQUARE else InstrumentKind.RULER
        val current = drawingInstruments.firstOrNull { it.kind == instrumentKind }
        drawingInstruments = when {
            current?.rulerKind == kind -> drawingInstruments - current
            current != null -> drawingInstruments.map { if (it == current) it.copy(rulerKind = kind) else it }
            kind.isTriangle -> drawingInstruments + DrawingInstrument(instrumentKind, .30f, .23f, size = .8f, rulerKind = kind)
            else -> drawingInstruments + DrawingInstrument(instrumentKind, .5f, .45f)
        }
    }

    fun toggleProtractor() {
        drawingInstruments = if (protractorEnabled) drawingInstruments.filterNot { it.kind == InstrumentKind.PROTRACTOR }
            else drawingInstruments + DrawingInstrument(InstrumentKind.PROTRACTOR, .60f, .77f)
    }

    internal fun transformInstrument(kind: InstrumentKind, dx: Float, dy: Float, turn: Float = 0f, factor: Float = 1f) {
        drawingInstruments = drawingInstruments.map { if (it.kind == kind) it.transform(dx, dy, turn, factor) else it }
    }

    private val audio = AudioNotes(application)
    var recordingAudio by mutableStateOf(false)
        private set
    var audioPaused by mutableStateOf(false)
        private set
    var playingAudio by mutableStateOf(false)
        private set
    var playingAudioKey by mutableStateOf<String?>(null)
        private set
    var playbackPaused by mutableStateOf(false)
        private set
    var playbackSpeed by mutableFloatStateOf(1f)
        private set
    val audioPosition: Int get() = audio.position
    val audioDuration: Int get() = audio.duration
    fun pausePlayback() {
        runCatching { audio.pausePlayback(!playbackPaused) }.onSuccess { playbackPaused = !playbackPaused }
            .onFailure { operationMessage = "Could not pause audio." }
    }
    fun seekAudio(position: Int) { runCatching { audio.seek(position) } }
    fun selectPlaybackSpeed(value: Float) {
        runCatching { audio.speed(value); if (playbackPaused) audio.pausePlayback(true) }.onSuccess { playbackSpeed = value }
            .onFailure { operationMessage = "This playback speed is not supported." }
    }
    /** When the current recording started and how long it has been paused, for the elapsed time shown. */
    private var recordingStarted = 0L
    private var recordingPausedFor = 0L
    private var recordingPausedAt = 0L
    /** Milliseconds recorded so far (pauses excluded). */
    val recordingElapsed: Long get() = if (!recordingAudio) 0L else
        ((if (audioPaused) recordingPausedAt else android.os.SystemClock.elapsedRealtime()) - recordingStarted - recordingPausedFor).coerceAtLeast(0L)
    fun startAudio() {
        if (!ready || recordingAudio) return
        runCatching { audio.start { stopAudio() } }.onSuccess {
            recordingAudio = true; audioPaused = false
            recordingStarted = android.os.SystemClock.elapsedRealtime(); recordingPausedFor = 0L
        }
            .onFailure { operationMessage = "Could not start microphone: ${it.message}" }
    }
    fun pauseAudio() {
        runCatching { audio.pause(!audioPaused) }.onSuccess {
            val now = android.os.SystemClock.elapsedRealtime()
            if (audioPaused) recordingPausedFor += now - recordingPausedAt else recordingPausedAt = now
            audioPaused = !audioPaused
        }
            .onFailure { operationMessage = "Could not pause recording" }
    }
    fun stopAudio() {
        if (!recordingAudio) return
        val elapsed = recordingElapsed / 1000
        recordingAudio = false; audioPaused = false
        runCatching { audio.stop() }.onSuccess { recorded ->
            if (recorded != null) {
                // Named by time and length, and placed where the reader is looking.
                val stamp = java.text.SimpleDateFormat("d MMM HH:mm", java.util.Locale.getDefault()).format(java.util.Date())
                val ink = recorded.copy(text = "Recording $stamp (${elapsed / 60}:${"%02d".format(elapsed % 60)})")
                    .centeredAt(visibleCenter)
                val index = document.strokes.size
                change(document.add(ink)); placedObjects(setOf(index))
                operationMessage = "Recording saved on this page. Use Play or Transcribe on it."
            }
        }
            .onFailure { operationMessage = "Recording was too short or could not be saved." }
    }
    // ---- Transcription: Whisper on the device, the Android recognizer, or OpenAI ----

    /** What is being transcribed: a recording on a page ([cardIndex] on [page] of [bookId]) or a chosen file. */
    data class TranscriptionSource(val title: String, val audio: TranscriptionAudio?, val bookId: String?, val page: Int,
        val cardIndex: Int? = null, val card: Ink? = null, val error: String? = null)
    var transcriptionSource by mutableStateOf<TranscriptionSource?>(null)
        private set
    /** Progress text while a transcription runs; null when idle. */
    var transcriptionProgress by mutableStateOf<String?>(null)
        private set
    var transcriptionText by mutableStateOf<String?>(null)
        private set
    var transcriptionError by mutableStateOf<String?>(null)
        private set
    var transcriptionEngine by mutableStateOf(TranscriptionEngine.entries.firstOrNull {
        it.name == preferences.getString("transcription_engine", null) } ?: TranscriptionEngine.WHISPER)
        private set
    var transcriptionLanguage by mutableStateOf(ReadingLanguage.entries.firstOrNull {
        it.name == preferences.getString("transcription_language", null) } ?: ReadingLanguage.AUTO)
        private set
    var openAiTranscriptionModel by mutableStateOf(preferences.getString("transcription_model", TRANSCRIPTION_MODEL) ?: TRANSCRIPTION_MODEL)
        private set
    fun selectTranscriptionEngine(engine: TranscriptionEngine) {
        transcriptionEngine = engine; preferences.edit { putString("transcription_engine", engine.name) }
    }
    fun selectTranscriptionLanguage(language: ReadingLanguage) {
        transcriptionLanguage = language; preferences.edit { putString("transcription_language", language.name) }
    }
    fun selectOpenAiTranscriptionModel(model: String) {
        openAiTranscriptionModel = model; preferences.edit { putString("transcription_model", model) }
    }
    val whisperInstalled: Boolean get() = WhisperTranscriber.installed(getApplication())
    val androidRecognizerAvailable: Boolean get() = AndroidSpeechTranscriber.available(getApplication())
    internal val openAiTranscriptionKey by lazy { ClaudeCredentialStore(getApplication(), "openai-transcription") }
    private val speech = Executors.newSingleThreadExecutor { task -> Thread(task, "OpenNote transcription").apply { isDaemon = true } }
    private var transcriptionTask: java.util.concurrent.Future<*>? = null
    @Volatile private var transcriptionCancelled = false

    /** Opens the transcription window for the recording at [index] on this page, or for a file chosen later. */
    fun openTranscription(index: Int? = null) {
        // A running transcription keeps its window; opening again just shows it.
        if (transcriptionProgress != null) return
        val card = index?.let { document.strokes.getOrNull(it) }?.takeIf { it.tool == InkTool.AUDIO }
        transcriptionText = null; transcriptionError = null
        transcriptionSource = if (card == null) TranscriptionSource("", null, library.selectedId, notebook.current)
        else runCatching {
            val audio = transcriptionAudio(card.text, android.util.Base64.decode(card.image, android.util.Base64.DEFAULT))
            TranscriptionSource(card.text.takeUnless { it.startsWith("Audio recording") } ?: "Recording", audio,
                library.selectedId, notebook.current, index, card)
        }.getOrElse { TranscriptionSource("Recording", null, library.selectedId, notebook.current, error = it.message ?: "Could not read the recording.") }
    }
    fun chooseTranscriptionFile(uri: Uri) {
        val source = transcriptionSource ?: return
        val app = getApplication<Application>()
        speech.execute {
            val result = runCatching {
                val name = documentName(uri)
                val bytes = requireNotNull(app.contentResolver.openInputStream(uri)) { "The file could not be opened." }
                    .use { readAudioBytes(it, MAX_TRANSCRIBED_FILE_BYTES) }
                transcriptionAudio(name, bytes)
            }
            main.post {
                if (transcriptionSource !== source) return@post
                transcriptionText = null; transcriptionError = null
                transcriptionSource = result.fold({ source.copy(title = it.name.substringBeforeLast('.'), audio = it, cardIndex = null, card = null, error = null) },
                    { source.copy(error = it.message ?: "Could not read the audio file.") })
            }
        }
    }
    fun closeTranscription() {
        cancelTranscription()
        transcriptionSource = null; transcriptionText = null; transcriptionError = null
    }
    fun cancelTranscription() {
        transcriptionCancelled = true
        transcriptionTask?.cancel(true)
        transcriptionTask = null
        transcriptionProgress = null
    }
    fun removeWhisperModel() {
        if (transcriptionProgress != null) return
        speech.execute { WhisperTranscriber.remove(getApplication()); main.post { transcriptionError = null; operationMessage = "Speech model removed." } }
    }

    /** Runs the chosen engine on the chosen audio; the text appears in the window for review. */
    fun startTranscription() {
        val source = transcriptionSource ?: return
        val audio = source.audio ?: return
        if (transcriptionProgress != null) return
        val app = getApplication<Application>()
        val engine = transcriptionEngine; val language = transcriptionLanguage; val model = openAiTranscriptionModel
        transcriptionCancelled = false
        transcriptionText = null; transcriptionError = null
        transcriptionProgress = "Starting…"
        fun report(text: String) = main.post { if (transcriptionSource === source && transcriptionProgress != null) transcriptionProgress = text }
        transcriptionTask = speech.submit {
            val result = runCatching {
                when (engine) {
                    TranscriptionEngine.OPENAI -> {
                        report("Sending to OpenAI ($model)…")
                        val code = when (language) { ReadingLanguage.TURKISH -> "tr"; ReadingLanguage.ENGLISH -> "en"; ReadingLanguage.AUTO -> null }
                        transcribeAudio(audio, openAiTranscriptionKey.read(), model, code)
                    }
                    else -> {
                        if (engine == TranscriptionEngine.WHISPER && !WhisperTranscriber.installed(app)) {
                            WhisperTranscriber.download(app) { report("Downloading the speech model ($it%)…") }
                        }
                        report("Reading the recording…")
                        val file = File(app.cacheDir, "transcribe-${System.nanoTime()}.${audio.name.substringAfterLast('.', "m4a")}")
                        val samples = try { file.writeBytes(audio.bytes); AudioDecoding.samples(file) } finally { file.delete() }
                        val minutes = samples.size / WhisperFeatures.SAMPLE_RATE / 60
                        if (engine == TranscriptionEngine.WHISPER) {
                            WhisperTranscriber.transcribe(app, samples, language, { done, total ->
                                report(if (done < total) "Transcribing on this device: part ${done + 1} of $total" +
                                    (if (total > 1) " (about ${minutes + 1} min of audio)" else "") + "…" else "Finishing…")
                            }) { transcriptionCancelled }
                        } else if (android.os.Build.VERSION.SDK_INT >= 33) {
                            report("Transcribing with the device's speech recognizer…")
                            AndroidSpeechTranscriber.transcribe(app, samples, language) { transcriptionCancelled }
                        } else error("The Android recognizer can read recordings from Android 13 on.")
                    }
                }
            }
            main.post {
                if (transcriptionSource !== source || transcriptionCancelled) return@post
                transcriptionProgress = null; transcriptionTask = null
                result.onSuccess { text ->
                    if (text.isBlank()) transcriptionError = "No speech was recognized in this recording."
                    else transcriptionText = text.take(40_000)
                }.onFailure { transcriptionError = it.message ?: "Transcription failed." }
            }
        }
    }

    /**
     * Puts the reviewed transcript under its recording (or in view), on new pages after this one when it
     * is too long, and optionally also among the AI study sources.
     */
    fun addTranscript(text: String, title: String, alsoAsStudySource: Boolean) {
        val source = transcriptionSource ?: return
        val clean = text.trim().take(40_000)
        if (clean.isEmpty() || !ready) return
        if (library.selectedId != source.bookId) { transcriptionError = "Open the notebook of the recording first."; return }
        if (notebook.current != source.page) goToPage(source.page)
        val card = source.cardIndex?.takeIf { document.strokes.getOrNull(it) == source.card }
        val below = card?.let { selectionBounds(document.strokes, setOf(it)) }
        val box = transcriptBox(clean, document, below, visibleCenter, document.color)
        if (box != null) {
            val index = document.strokes.size
            change(document.add(box)); placedObjects(setOf(index))
            operationMessage = "Transcript added on this page."
        } else {
            val pages = transcriptPages(clean, title.trim(), document, document.color)
            val next = notebook.insertPages(notebook.current + 1, pages)
            if (next === notebook) { transcriptionError = "The notebook has no room for more pages."; return }
            changePages(next)
            operationMessage = if (pages.size == 1) "Transcript added on a new page." else "Transcript added on ${pages.size} new pages."
        }
        if (alsoAsStudySource && !saveStudyMaterial(StudyMaterial(title.trim().ifBlank { "Transcript" }.take(120),
                StudyMaterialKind.AUDIO_TRANSCRIPT, clean))) operationMessage = "Transcript added. It could not also be saved as a study source."
        transcriptionSource = null; transcriptionText = null; transcriptionError = null
    }

    fun playAudio(index: Int) {
        playNotebookAudio(notebook.current, index)
    }
    fun playNotebookAudio(page: Int, index: Int) {
        if (recordingAudio) return
        val ink = notebook.pages.getOrNull(page)?.strokes?.getOrNull(index)?.takeIf { it.tool == InkTool.AUDIO } ?: return
        runCatching { audio.play(ink) { playingAudio = false; playingAudioKey = null } }.onSuccess {
            playingAudioKey = "$page:$index"; playingAudio = true; playbackPaused = false; playbackSpeed = 1f
        }
            .onFailure { playingAudio = false; playingAudioKey = null; operationMessage = "Could not play this recording." }
    }
    fun stopPlayingAudio() { audio.stopPlaying(); playingAudio = false; playingAudioKey = null; playbackPaused = false }
    override fun onCleared() {
        if (canCancelImport || pdfImportRequest != null) cancelPdfImport()
        cloudCleared = true
        stopLocalSync()
        main.removeCallbacks(syncLater)
        main.removeCallbacks(pullLater)
        audio.close()
        narratorInstance?.close()
        readerInstance?.close()
    }

    var selectionOptions by mutableStateOf(SelectionOptions())
        private set
    fun selectSelectionOptions(value: SelectionOptions) {
        selectionOptions = value
        selection = selection.filter { document.strokes.getOrNull(it)?.let(value::accepts) == true }.toSet()
    }
    // Sticky notes are not erased with the writing on them; delete them with the lasso instead.
    // The choice is remembered between sessions.
    var eraserCategories by mutableStateOf(preferences.getString("eraser_categories", null)?.let { saved ->
        saved.split(',').mapNotNull { name -> InkCategory.entries.firstOrNull { it.name == name } }.toSet()
    } ?: (InkCategory.entries.toSet() - InkCategory.STICKY_NOTES))
        private set
    fun selectEraserCategories(value: Set<InkCategory>) {
        eraserCategories = value
        preferences.edit { putString("eraser_categories", value.joinToString(",") { it.name }) }
    }
    var eraserAutoReturn by mutableStateOf(preferences.getBoolean("eraser_auto_return", false))
        private set
    fun selectEraserAutoReturn(value: Boolean) {
        eraserAutoReturn = value; preferences.edit { putBoolean("eraser_auto_return", value) }
    }
    var pixelEraser by mutableStateOf(preferences.getBoolean("pixel_eraser", false))
        private set
    var eraserSize by mutableFloatStateOf(preferences.getFloat("eraser_size", 12f).coerceIn(4f, 40f))
        private set
    fun selectEraser(pixel: Boolean, size: Float) {
        pixelEraser = pixel; eraserSize = size.coerceIn(4f, 40f)
        preferences.edit { putBoolean("pixel_eraser", pixel); putFloat("eraser_size", eraserSize) }
    }
    fun eraseFragments(changes: Map<Int, List<Ink>>) = change(document.replaceFragments(changes))
    fun arrangeSelection(front: Boolean) = change(document.arrange(carried, front))
    /** The layers window (objects of this page in drawing order). */
    var showLayers by mutableStateOf(false)
        private set
    fun toggleLayers() { showLayers = !showLayers }
    /** Selects the layer's object, ready to move or resize. */
    fun selectLayer(index: Int) {
        if (document.strokes.getOrNull(index) == null) return
        placedObjects(setOf(index))
    }
    private fun reselect(ink: Ink) {
        document.strokes.indexOfFirst { it === ink }.takeIf { it >= 0 }?.let { placedObjects(setOf(it)) }
    }
    fun moveLayer(index: Int, up: Boolean) {
        val ink = document.strokes.getOrNull(index) ?: return
        change(document.moveLayer(index, up)); reselect(ink)
    }
    fun layerToEnd(index: Int, front: Boolean) {
        val ink = document.strokes.getOrNull(index)?.takeIf { !it.locked } ?: return
        change(document.arrange(withContents(document.strokes, setOf(index), includeGroups = false), front)); reselect(ink)
    }
    fun lockLayer(index: Int) {
        val ink = document.strokes.getOrNull(index) ?: return
        val changed = ink.copy(locked = !ink.locked)
        change(document.replace(mapOf(index to changed)))
        if (!changed.locked) reselect(changed)
    }
    var recognizedText by mutableStateOf<String?>(null)
        private set
    fun dismissRecognizedText() { recognizedText = null }
    fun recognizePage() {
        val page = document
        operation("Recognizing text on this device...", { NoteFiles.recognizeText(page) }) {
            require(it.isNotBlank()) { "No text found. Try a sharper image or larger text." }
            recognizedText = it.take(16000)
        }
    }
    var operationBusy by mutableStateOf(false)
        private set
    var operationMessage by mutableStateOf<String?>(null)
        private set
    fun dismissOperation() { operationMessage = null }
    /** Shows a short message in the editor's status area. */
    fun showMessage(message: String) { operationMessage = message }
    private var clipboard by mutableStateOf(emptyList<Ink>())
    private var clipboardPageSize = PageSize()
    val canPaste: Boolean get() = clipboard.isNotEmpty() || clipboardElements.isNotEmpty()
    /** What Copy or Cut last took, shown in the Library under "From clipboard". */
    val clipboardPreview: LibraryElement? get() = clipboard.takeIf { it.isNotEmpty() }?.let {
        elementFromSelection("Clipboard", NoteDocument(strokes = it, undo = emptyList(), pageSize = clipboardPageSize), it.indices.toSet())
    }
    fun saveClipboardToLibrary(name: String) {
        val element = clipboardPreview?.copy(name = name.trim().ifEmpty { "Element" }.take(60)) ?: return
        if (libraryElements.size < MAX_LIBRARY_ELEMENTS) saveLibraryElements(libraryElements + element)
    }
    fun copySelection(cut: Boolean = false) {
        clipboardPageSize = document.pageSize
        clipboard = carried.sorted().mapNotNull { document.strokes.getOrNull(it) }.filterNot { it.locked }
        clipboardPreview?.copy(name = "Copied selection")?.let(::rememberClipboardElement)
        if (cut) deleteSelection()
    }
    /** Read the Android clipboard only in response to an explicit Paste action. */
    fun pasteDeviceClipboard() {
        if (!ready || operationBusy || showingLibrary || library.selected == null) return
        runCatching {
            val manager = getApplication<Application>().getSystemService(android.content.ClipboardManager::class.java)
            val clip = manager?.primaryClip ?: error("The device clipboard is empty or unavailable.")
            val mime = clip.description.takeIf { it.mimeTypeCount > 0 }?.getMimeType(0)
            externalClip(clip, mime) ?: error("Copy text, an image or a PDF before pasting.")
        }.onSuccess { importExternal(it, false) }
            .onFailure { showMessage(it.message ?: "Could not read the device clipboard.") }
    }
    fun pasteSelection() {
        if (!ready) return
        if (clipboard.isEmpty()) { if (clipboardElements.isNotEmpty()) insertClipboardElement(0); return }
        val content = NoteDocument(strokes = clipboard,undo = emptyList(),pageSize = clipboardPageSize).withPageSize(document.pageSize).strokes
        if (!document.canEmbedMedia(*content.asSequence().flatMap(Ink::embeddedMedia).distinct().toList().toTypedArray())) {
            showMessage("This page has reached its embedded media limit.")
            return
        }
        val box = selectionBounds(content, content.indices.toSet()) ?: return
        // With a sticky note or table selected, Paste puts the copy on it, so it belongs to it.
        selectedContainer(document.strokes, selection)?.let { container ->
            val area = selectionBounds(document.strokes, setOf(container))
            // Pasting a note into itself (Copy, then Paste) is a duplicate, placed next to it as before.
            if (area != null && content.none { it.tool == document.strokes[container].tool && it.points == document.strokes[container].points }) {
                val start = document.strokes.size
                change(document.addAll(pastedOnto(content.withFreshGroups(), area)))
                placedObjects((start until document.strokes.size).toSet())
                return
            }
        }
        // Next to the original when that spot is in view (Duplicate); otherwise in the middle of what is visible.
        val nearby = box.clampTranslation(0.03f, 0.03f)
        val placedBox = box.translated(nearby.first, nearby.second)
        val view = visiblePageBounds()
        val centreX = (placedBox.minX + placedBox.maxX) / 2; val centreY = (placedBox.minY + placedBox.maxY) / 2
        val (dx, dy) = if (view == null || centreX in view.minX..view.maxX && centreY in view.minY..view.maxY) nearby
            else visibleCenter.let { c -> box.clampTranslation(c.x - (box.minX + box.maxX) / 2, c.y - (box.minY + box.maxY) / 2) }
        val start = document.strokes.size
        change(document.addAll(content.withFreshGroups().map { it.transformed(box, 1f, dx, dy) }))
        placedObjects((start until document.strokes.size).toSet())
    }
    /** Saved, reusable elements (the Library tool); stored apart from notebooks. */
    var libraryElements by mutableStateOf(emptyList<LibraryElement>())
        private set
    var flashcardDecks by mutableStateOf(emptyList<StudyDeck>())
        private set
    var flashcardsReady by mutableStateOf(false)
        private set
    private val flashcardFile = AtomicFile(File(application.filesDir, "flashcards.onfc"))
    private val claudeCredentials = ClaudeCredentialStore(application)
    var claudeModel by mutableStateOf(preferences.getString("claude_haiku_model", DEFAULT_HAIKU_MODEL) ?: DEFAULT_HAIKU_MODEL)
        private set
    var claudeConfigured by mutableStateOf(false)
        private set
    var studySource by mutableStateOf("")
        private set
    var studySourcePages by mutableStateOf(emptyList<StudyPageSource>())
        private set
    private var studySourceBookId: String? = null
    init {
        disk.execute {
            val result = runCatching { flashcardFile.openRead().use(FlashcardCodec::read) }
            val configured = claudeCredentials.read().isNotBlank()
            main.post {
                claudeConfigured = configured
                result.onSuccess { flashcardDecks = it; flashcardsReady = true }
                    .onFailure { if (it is FileNotFoundException) flashcardsReady = true else operationMessage = "Could not read saved flashcards. The file was kept." }
            }
        }
    }
    var appendStudyImports by mutableStateOf(true)
    fun updateStudySource(text: String) { studySource = text.take(40000); studySourcePages = emptyList(); studySourceBookId = null }
    private fun applyStudyMaterials(next: List<StudyMaterial>): Boolean {
        val work = currentStudyWorkspace ?: return false
        if (!studyAssistantReady) return false
        return runCatching {
            val source = studyMaterialsText(next)
            work.copy(materials = next, tabSource = source) to source
        }.fold(onSuccess = { (updated, source) -> saveStudyWorkspace(updated); updateStudySource(source); operationMessage = null; true },
            onFailure = { operationMessage = it.message ?: "Could not update sources"; false })
    }
    fun saveStudyMaterial(material: StudyMaterial): Boolean {
        val work = currentStudyWorkspace ?: return false
        val existing = work.materials.any { it.id == material.id }
        return if (existing) applyStudyMaterials(work.materials.map { if (it.id == material.id) material else it })
        else {
            val base = if (!appendStudyImports && material.included) work.materials.map { it.copy(included = false) }
            else work.materials.ifEmpty {
                if (appendStudyImports && studySource.isNotBlank() && studySource != material.text)
                    listOf(StudyMaterial("Current notes", StudyMaterialKind.TEXT, studySource))
                else emptyList()
            }
            applyStudyMaterials(base + material)
        }
    }
    fun deleteStudyMaterial(id: String) { currentStudyWorkspace?.let { applyStudyMaterials(it.materials.filterNot { item -> item.id == id }) } }
    fun useSavedStudyMaterials() { currentStudyWorkspace?.let { applyStudyMaterials(it.materials) } }
    fun addNotebookStudyMaterial(allPages: Boolean = false) {
        val pages = if (allPages) notebook else Notebook(listOf(document))
        val text = pages.customTabSource(::indexedText)
        if (text.isBlank()) { operationMessage = "No readable notebook text yet. Use Read page (OCR) for handwriting or scans."; return }
        if (text.length > 40000) { operationMessage = "Notebook text exceeds 40,000 characters. Add fewer pages."; return }
        saveStudyMaterial(StudyMaterial(if (allPages) "Notebook text" else "Page ${notebook.current + 1}", StudyMaterialKind.CANVAS, text))
    }
    fun importStudyImage(uri: Uri) {
        val bookId = library.selectedId
        val pageSize = document.pageSize
        operation("Reading image source on this device…", {
            val image = NoteFiles.image(getApplication(), uri, pageSize)
            val text = NoteFiles.recognizeText(NoteDocument(strokes = listOf(image), pageSize = pageSize))
            require(text.isNotBlank() && text.length <= 40000) { "The image must contain 1–40,000 readable characters." }
            StudyMaterial(documentName(uri).take(120).ifBlank { "Image" }, StudyMaterialKind.IMAGE, text)
        }) { if (library.selectedId == bookId) saveStudyMaterial(it) }
    }
    fun readFlashcardFile(uri: Uri, onRead: (String) -> Unit) = readStudyFile(uri) { text, name ->
        onRead("[Imported: $name]\n$text")
    }
    fun importStudyMaterial(uri: Uri) = readStudyFile(uri) { text, name ->
        saveStudyMaterial(StudyMaterial(name.ifBlank { "Document" }, StudyMaterialKind.DOCUMENT, text))
    }
    private fun readStudyFile(uri: Uri, onRead: (String, String) -> Unit) {
        val bookId = library.selectedId
        operation("Reading source text…", {
            val app = getApplication<Application>()
            val mime = app.contentResolver.getType(uri).orEmpty()
            val name = documentName(uri).lowercase(java.util.Locale.ROOT)
            val text = if (mime == "application/pdf" || name.endsWith(".pdf")) {
                require(NoteFiles.pdfPageCount(app, uri) <= 20) { "For PDFs over 20 pages, import selected pages into the notebook and use Read page (OCR)." }
                NoteFiles.pdf(app, uri).pages.joinToString("\n\n") { NoteFiles.recognizeText(it) }
            } else if (mime == "application/vnd.openxmlformats-officedocument.presentationml.presentation" || name.endsWith(".pptx")) {
                app.contentResolver.openInputStream(uri)!!.use(::studyTextFromPptx)
            } else app.contentResolver.openInputStream(uri)!!.bufferedReader(Charsets.UTF_8).use { reader ->
                val buffer = CharArray(40001); var total = 0
                while (total < buffer.size) { val count = reader.read(buffer, total, buffer.size - total); if (count < 0) break; total += count }
                require(total <= 40000) { "Text file exceeds 40,000 characters" }
                String(buffer, 0, total)
            }
            require(text.length <= 40000 && text.isNotBlank()) { "Source must contain 1–40,000 readable characters" }
            text to documentName(uri).take(120)
        }) { (text, name) ->
            if (library.selectedId == bookId) { operationMessage = null; onRead(text, name) }
        }
    }
    fun useStudyPageText(allPages: Boolean = false) {
        val pages = if (allPages) notebook.pages.mapIndexed { index, page -> index to page } else listOf(notebook.current to document)
        val chunks = pages.map { (index, page) -> Triple(index, page, studyText(listOf(page))) }.filter { it.third.isNotBlank() }
        val text = chunks.joinToString("\n\n") { it.third }
        if (text.length > 40000) { operationMessage = "The source exceeds 40,000 characters. Choose a smaller source."; return }
        if (appendStudyImports && studySource.isNotBlank()) {
            runCatching { combineStudySources(studySource, text, true) }.onSuccess(::updateStudySource)
                .onFailure { operationMessage = it.message }; return
        }
        studySource = text
        studySourceBookId = library.selectedId
        studySourcePages = chunks.map { StudyPageSource(it.first, it.third, studyPageSignature(it.second)) }
    }
    fun readFlashcardPage(onRead: (String) -> Unit) = readStudyPageText { text, _ -> onRead(text) }

    private fun readStudyPageText(onRead: (String, StudyPageSource) -> Unit) {
        val page = document
        val bookId = library.selectedId; val index = notebook.current
        operation("Reading the page on this device…", { NoteFiles.recognizeText(page) to studyPageSignature(page) }) { (text, signature) ->
            if (library.selectedId != bookId) return@operation
            require(text.length <= 40000) { "The source exceeds 40,000 characters." }
            operationMessage = null
            onRead(text, StudyPageSource(index, text, signature))
        }
    }
    fun readStudyPage() = readStudyPageText { text, page ->
        if (appendStudyImports && studySource.isNotBlank()) updateStudySource(combineStudySources(studySource, text, true))
        else { studySource = text; studySourceBookId = library.selectedId; studySourcePages = listOf(page) }
    }
    fun configureClaude(apiKey: String?, model: String, onFinished: (Boolean) -> Unit) {
        require(model.startsWith("claude-haiku-") && model.length <= 100) { "Choose a Claude Haiku model ID" }
        operation("Saving Claude settings…", {
            runCatching {
                apiKey?.let { claudeCredentials.write(it.trim()) }
                claudeCredentials.read().isNotBlank().also { configured ->
                    if (apiKey != null) check(configured == apiKey.isNotBlank())
                }
            }
        }) { result ->
            result.onSuccess { configured ->
                claudeConfigured = configured
                claudeModel = model
                preferences.edit { putString("claude_haiku_model", model) }
            }
            operationMessage = null
            onFinished(result.isSuccess)
        }
    }
    private fun saveFlashcards(decks: List<StudyDeck>) {
        if (!flashcardsReady) return
        flashcardDecks = decks
        disk.execute {
            runCatching {
                val output = flashcardFile.startWrite()
                try { FlashcardCodec.write(decks, output); flashcardFile.finishWrite(output) }
                catch (error: Throwable) { flashcardFile.failWrite(output); throw error }
            }.onFailure { main.post { operationMessage = "Could not save flashcards: ${it.message}" } }
        }
    }
    fun createFlashcardDeck(title: String, cards: List<StudyCard>) {
        val book = library.selectedId ?: return
        if (!flashcardsReady || cards.isEmpty() || flashcardDecks.size >= MAX_STUDY_DECKS) return
        saveFlashcards(flashcardDecks + StudyDeck(book, title.trim().ifBlank { "Flashcards" }.take(120), cards))
    }
    fun generateFlashcards(title: String, source: String, options: FlashcardOptions) {
        val book = library.selectedId ?: return
        if (!flashcardsReady || flashcardDecks.size >= MAX_STUDY_DECKS) return
        val model = claudeModel
        claudeOperation("Claude Haiku is creating flashcards…", {
            ClaudeFlashcardClient(claudeCredentials.read(), model).generate(source, options)
        }) { cards ->
            require(flashcardDecks.size < MAX_STUDY_DECKS) { "Flashcard deck limit reached" }
            saveFlashcards(flashcardDecks + StudyDeck(book, title.trim().ifBlank { "Flashcards" }.take(120), cards))
            operationMessage = null
        }
    }
    fun deleteFlashcardDeck(id: String) = saveFlashcards(flashcardDecks.filterNot { it.id == id })
    fun updateFlashcardDeck(deck: StudyDeck) = saveFlashcards(flashcardDecks.map { if (it.id == deck.id) deck else it })
    var studyWorkspaces by mutableStateOf(emptyList<StudyWorkspace>())
        private set
    var studyAssistantReady by mutableStateOf(false)
        private set
    var showingFlashcards by mutableStateOf(false)
    var showingAIStudy by mutableStateOf(false)
    private val studyAssistantFile = AtomicFile(File(application.filesDir, "study-assistant.onsa"))
    init {
        disk.execute {
            val loaded = runCatching { studyAssistantFile.openRead().use(StudyWorkspaceCodec::read) }
            main.post { loaded.onSuccess { studyWorkspaces = it; studyAssistantReady = true }
                .onFailure { if (it is FileNotFoundException) studyAssistantReady = true else operationMessage = "Could not read saved study sessions. The file was kept." } }
        }
    }
    val currentStudyWorkspace: StudyWorkspace? get() = library.selectedId?.let { id -> studyWorkspaces.find { it.bookId == id } ?: StudyWorkspace(id) }
    private fun saveStudyWorkspace(work: StudyWorkspace) {
        if (!studyAssistantReady) return
        val next = studyWorkspaces.filterNot { it.bookId == work.bookId } + work
        require(next.size <= 100) { "Study workspace limit reached" }
        studyWorkspaces = next
        disk.execute {
            runCatching {
                val output = studyAssistantFile.startWrite()
                try { StudyWorkspaceCodec.write(next, output); studyAssistantFile.finishWrite(output) }
                catch (error: Throwable) { studyAssistantFile.failWrite(output); throw error }
            }.onFailure { main.post { operationMessage = "Could not save the study session" } }
        }
    }
    fun openAIStudy() {
        if (showingAIStudy) return
        val work = currentStudyWorkspace
        dismissOperation()
        if (work?.materials?.isNotEmpty() == true) updateStudySource(work.tabSource)
        else {
            val source = work?.tabSource.orEmpty()
            if (source.isNotBlank()) updateStudySource(source)
            else { updateStudySource(""); useStudyPageText() }
        }
        showingAIStudy = true
    }
    fun saveCustomStudyTab(tab: CustomStudyTab) {
        val work = currentStudyWorkspace ?: return
        if (!studyAssistantReady) return
        val exists = work.customTabs.any { it.id == tab.id }
        if (!exists && work.customTabs.size >= MAX_CUSTOM_STUDY_TABS) return
        saveStudyWorkspace(work.copy(customTabs = if (exists) work.customTabs.map { if (it.id == tab.id) tab else it } else work.customTabs + tab,
            tabSource = studySource))
    }
    fun deleteCustomStudyTab(id: String) {
        currentStudyWorkspace?.let { saveStudyWorkspace(it.copy(customTabs = it.customTabs.filterNot { tab -> tab.id == id })) }
    }
    fun followNotebookForCustomTabs(follow: Boolean) {
        currentStudyWorkspace?.let { saveStudyWorkspace(it.copy(tabsFollowNotebook = follow)) }
    }
    fun generateCustomStudyTab(id: String, language: String) {
        val work = currentStudyWorkspace ?: return
        val tab = work.customTabs.find { it.id == id } ?: return
        if (!studyAssistantReady || !claudeConfigured || language.isBlank()) return
        val source = if (work.tabsFollowNotebook) notebook.customTabSource(::indexedText) else studySource
        val model = claudeModel
        claudeOperation("Claude is updating ${tab.title}…", {
            val request = claudeCustomTabRequest(source, model, tab, language)
            tab.completed(source, language, claudeStudyText(ClaudeFlashcardClient(claudeCredentials.read(), model).requestRaw(request)), System.currentTimeMillis())
        }) { generated ->
            val current = studyWorkspaces.find { it.bookId == work.bookId } ?: return@claudeOperation
            // A deleted tab stays deleted; edits made after the request keep their own settings.
            saveStudyWorkspace(current.copy(tabSource = source, customTabs = current.customTabs.map { saved ->
                if (saved.id == id) saved.copy(result = generated.result, previousSource = generated.previousSource,
                    generatedFingerprint = generated.generatedFingerprint, generatedAt = generated.generatedAt) else saved
            })); operationMessage = null
        }
    }
    private data class MagicPreview(val image: ByteArray, val outline: List<InkPoint>, val book: String, val page: Int,
        val source: NoteDocument, val indices: Set<Int>? = null)
    private data class MagicCleanupPreview(val beforeImage: ByteArray, val image: ByteArray, val page: NoteDocument)
    private var magicPreview by mutableStateOf<MagicPreview?>(null)
    private var magicCleanupPreview by mutableStateOf<MagicCleanupPreview?>(null)
    private val currentMagicPreview: MagicPreview?
        get() = magicPreview?.takeIf { it.book == library.selectedId && it.page == notebook.current && it.source === document }
    val magicSelectionImage: ByteArray? get() = currentMagicPreview?.image
    val magicSelectionOutline: List<InkPoint>? get() = currentMagicPreview?.outline
    val magicCleanupImage: ByteArray? get() = currentMagicPreview?.let { magicCleanupPreview?.image }
    val magicCleanupBeforeImage: ByteArray? get() = currentMagicPreview?.let { magicCleanupPreview?.beforeImage }
    val magicSelectionHasBackground: Boolean get() = currentMagicPreview?.let { preview ->
        preview.indices == null && preview.source.strokes.any { it.isBackground }
    } == true
    var magicSelectionAnswer by mutableStateOf("")
        private set
    fun openMagicSelection() {
        val book = library.selectedId ?: return
        val page = notebook.current
        val source = document
        val outline = selectionScreenshotOutline(source.strokes, selection, source.pageSize) ?: return
        val selected = elementFromSelection("Selection", source, selection)?.content ?: return
        val indices = selection.toSet()
        operation("Preparing selected content…", {
            java.io.ByteArrayOutputStream().also { NoteFiles.exportSelectionPng(selected, it) }.toByteArray()
                .also { require(it.size <= 4_500_000) { "Selection image is too large. Select a smaller area." } }
        }) { showMagicPreview(MagicPreview(it, outline, book, page, source, indices), source) }
    }
    private fun showMagicPreview(preview: MagicPreview, source: NoteDocument) {
        operationMessage = null
        if (library.selectedId != preview.book || notebook.current != preview.page || document !== source) return
        magicSelectionAnswer = ""
        magicCleanupPreview = null
        magicPreview = preview
    }
    fun closeMagicSelection() { magicPreview = null; magicCleanupPreview = null; magicSelectionAnswer = "" }
    fun cancelMagicCleanup() { magicCleanupPreview = null }
    fun previewMagicCleanup(pdfMode: PdfCleanupMode = PdfCleanupMode.REMOVE_MARKS) {
        val preview = currentMagicPreview ?: return
        if (operationBusy) return
        magicCleanupPreview = null
        magicSelectionAnswer = ""
        operation("Preparing cleanup preview…", {
            val pdfArea = preview.indices == null && preview.source.strokes.any { it.isBackground }
            val cleaned = if (pdfArea)
                preview.source.cleanPdfArea(preview.outline, pdfMode)
            else preview.source.cleanMagicArea(preview.outline, preview.indices)
            require(cleaned !== preview.source) { if (pdfArea) "No marks found to clean in this PDF area. Try Clear PDF area to remove its background too."
                else "No editable pen or highlighter marks here. Images, text and locked objects are preserved." }
            val region = ScreenshotRegion.create(preview.outline, cleaned.pageSize, 1f)
            fun render(page: NoteDocument) = java.io.ByteArrayOutputStream().also { NoteFiles.screenshot(page, region, true, it).recycle() }.toByteArray()
            MagicCleanupPreview(render(preview.source), render(cleaned), cleaned)
        }) { if (currentMagicPreview === preview) magicCleanupPreview = it; operationMessage = null }
    }
    fun applyMagicCleanup() {
        val preview = currentMagicPreview ?: return
        val cleaned = magicCleanupPreview ?: return
        if (operationBusy || document !== preview.source) return
        change(cleaned.page)
        closeMagicSelection()
        operationMessage = "Selected area cleaned. Undo restores it."
    }
    fun askMagicSelection(question: String) {
        if (isMagicCleanupRequest(question)) { previewMagicCleanup(); return }
        val image = magicSelectionImage ?: return
        val model = claudeModel
        if (operationBusy || !claudeConfigured || question.isBlank()) return
        magicCleanupPreview = null
        claudeOperation("Claude is reading the selection…", {
            val request = claudeMagicSelectionRequest(android.util.Base64.encodeToString(image, android.util.Base64.NO_WRAP), model, question.trim())
            claudeStudyText(ClaudeFlashcardClient(claudeCredentials.read(), model).requestRaw(request))
        }) { if (magicSelectionImage === image) magicSelectionAnswer = it; operationMessage = null }
    }
    fun askAIAboutSelection() {
        val page = document; val book = library.selectedId; val index = notebook.current
        val element = elementFromSelection("Selection", document, selection) ?: return
        val typed = studyText(listOf(element.content))
        if (typed.isNotBlank()) {
            updateStudySource(typed); studySourceBookId = book; studySourcePages = listOf(StudyPageSource(index, typed, studyPageSignature(page))); showingAIStudy = true
        }
        else operation("Reading selected material on this device…", { NoteFiles.recognizeText(element.content) }) {
            require(it.isNotBlank() && it.length <= 40000) { "No readable source text in the selection" }
            studySource = it; studySourceBookId = book; studySourcePages = listOf(StudyPageSource(index, it, studyPageSignature(page)))
            showingAIStudy = true; operationMessage = null
        }
    }
    // ---- Draw with Claude ----
    var showingClaudeDrawing by mutableStateOf(false)
    /** The request that opened the drawing window (for example from Chat), or empty. */
    var claudeDrawingPrompt by mutableStateOf("")
        private set
    private class DrawingPreview(val drawing: ClaudeDrawing, val book: String, val page: Int)
    private var drawingPreview by mutableStateOf<DrawingPreview?>(null)
    val claudeDrawingPng: ByteArray? get() = drawingPreview?.drawing?.png
    fun openClaudeDrawing(prompt: String = "") {
        dismissOperation()
        claudeDrawingPrompt = prompt.take(MAX_DRAWING_PROMPT); drawingPreview = null; showingClaudeDrawing = true
    }
    fun closeClaudeDrawing() { showingClaudeDrawing = false; drawingPreview = null; dismissOperation() }
    /** Only this explicit action sends the typed request (and nothing from the notebook) to Anthropic. */
    fun drawWithClaude(prompt: String, style: DrawingStyle) {
        val book = library.selectedId ?: return
        if (!claudeConfigured || prompt.isBlank()) return
        val page = notebook.current; val size = document.pageSize; val model = claudeModel
        claudeOperation("Claude Haiku is drawing…", {
            val response = ClaudeFlashcardClient(claudeCredentials.read(), model).requestRaw(claudeDrawingRequest(prompt.trim(), style, model))
            renderClaudeDrawing(sanitizeClaudeSvg(claudeDrawingText(response)), size)
        }) { drawing ->
            if (showingClaudeDrawing) drawingPreview = DrawingPreview(drawing, book, page)
            operationMessage = null
        }
    }
    fun insertClaudeDrawing() {
        val preview = drawingPreview ?: return
        if (library.selectedId != preview.book || notebook.current != preview.page) {
            operationMessage = "The page changed. Generate the drawing again."; return
        }
        if (!document.canEmbedMedia(preview.drawing.ink.image)) { operationMessage = "This page has reached its embedded media limit."; return }
        val index = document.strokes.size
        change(document.add(preview.drawing.ink.centeredAt(visibleCenter))); placedObjects(setOf(index))
        closeClaudeDrawing()
    }
    fun askStudyQuestion(question: String, language: String) {
        val work = currentStudyWorkspace ?: return
        if (!studyAssistantReady || !claudeConfigured || language.isBlank() || question.isBlank() || work.turns.size >= 40) return
        val source = if (work.turns.isEmpty()) studySource else work.chatSource
        if (source.isBlank()) return
        val model = claudeModel
        claudeOperation("Claude Haiku is reading your question…", {
            val request = claudeChatRequest(source, model, work.turns, question.trim(), language)
            claudeStudyText(ClaudeFlashcardClient(claudeCredentials.read(), model).requestRaw(request))
        }) { answer ->
            val current = studyWorkspaces.find { it.bookId == work.bookId } ?: work
            require(current.turns == work.turns) { "The conversation changed. Try again." }
            saveStudyWorkspace(current.copy(chatSource = source, turns = current.turns + StudyTurn(question.trim(), answer)))
            operationMessage = null
        }
    }
    fun clearStudyChat() { currentStudyWorkspace?.let { saveStudyWorkspace(it.copy(chatSource = "", turns = emptyList())) } }
    fun generateStudyQuiz(title: String, options: FlashcardOptions, type: StudyQuizType = StudyQuizType.MIXED) {
        val work = currentStudyWorkspace ?: return
        if (!studyAssistantReady || work.quizzes.size >= 20) return
        val source = studySource; val model = claudeModel
        claudeOperation("Claude Haiku is creating a quiz…", {
            parseClaudeQuiz(ClaudeFlashcardClient(claudeCredentials.read(), model)
                .requestRaw(claudeQuizRequest(source, model, options,type)), title.trim().ifBlank { "Quiz" }.take(120), options.count,type)
        }) { quiz ->
            val current = studyWorkspaces.find { it.bookId == work.bookId } ?: work
            saveStudyWorkspace(current.copy(quizzes = current.quizzes + quiz)); operationMessage = null
        }
    }
    fun updateStudyQuiz(quiz: StudyQuiz) { currentStudyWorkspace?.let { work ->
        saveStudyWorkspace(work.copy(quizzes = work.quizzes.map { if (it.id == quiz.id) quiz else it }))
    } }
    fun deleteStudyQuiz(id: String) { currentStudyWorkspace?.let { saveStudyWorkspace(it.copy(quizzes = it.quizzes.filterNot { q -> q.id == id })) } }
    fun generateGuidedAudio(title: String, language: String, minutes: Int, instructions: String) {
        val work = currentStudyWorkspace ?: return
        if (!studyAssistantReady || work.audio.size >= 20) return
        val source = studySource; val model = claudeModel
        val pages = studySourcePages.takeIf { studySourceBookId == work.bookId }.orEmpty()
        claudeOperation("Claude Haiku is preparing guided narration…", {
            require(minutes in 1..10 && language.length in 1..60 && instructions.length <= 2000)
            val request = claudeLinkedAudioRequest(source, pages, model, language, minutes, instructions)
            parseLinkedAudio(ClaudeFlashcardClient(claudeCredentials.read(), model).requestRaw(request),
                title.trim().ifBlank { "Guided study" }.take(120), language, pages)
        }) { audio ->
            val current = studyWorkspaces.find { it.bookId == work.bookId } ?: work
            saveStudyWorkspace(current.copy(audio = current.audio + audio)); operationMessage = null
        }
    }
    fun deleteGuidedAudio(id: String) {
        if (activeGuidedAudio?.id == id) stopGuidedAudio()
        currentStudyWorkspace?.let { saveStudyWorkspace(it.copy(audio = it.audio.filterNot { a -> a.id == id })) }
    }
    fun generateStudyDocument(title: String, kind: StudyDocumentKind, language: String, instructions: String) {
        val work = currentStudyWorkspace ?: return
        if (!studyAssistantReady || work.documents.size >= 40) return
        val source = studySource; val model = claudeModel
        claudeOperation("Claude Haiku is preparing ${kind.label.lowercase()}…", {
            val request = claudeStudyDocumentRequest(source, model, kind, language, instructions)
            StudyDocument(title.trim().ifBlank { kind.label }.take(120),
                claudeStudyText(ClaudeFlashcardClient(claudeCredentials.read(), model).requestRaw(request)), kind)
        }) { doc ->
            val current = studyWorkspaces.find { it.bookId == work.bookId } ?: work
            saveStudyWorkspace(current.copy(documents = current.documents + doc)); operationMessage = null
        }
    }
    fun deleteStudyDocument(id: String) { currentStudyWorkspace?.let { saveStudyWorkspace(it.copy(documents = it.documents.filterNot { d -> d.id == id })) } }
    private var narratorInstance: GuidedNarrator? = null
    val guidedNarrator: GuidedNarrator get() = narratorInstance ?: GuidedNarrator(getApplication()) { segment -> followGuidedSegment(segment) }
        .also { narratorInstance = it }
    var activeGuidedAudio by mutableStateOf<GuidedStudyAudio?>(null)
        private set
    private var guidedAudioBookId: String? = null
    var guidedMiniPlayer by mutableStateOf(false)
        private set
    var guidedFollowPages by mutableStateOf(preferences.getBoolean("guided_follow_pages", false))
        private set
    fun selectGuidedFollowPages(enabled: Boolean) { guidedFollowPages = enabled; preferences.edit { putBoolean("guided_follow_pages", enabled) } }
    fun openGuidedAudio(audio: GuidedStudyAudio) {
        if (activeGuidedAudio?.id != audio.id || guidedAudioBookId != library.selectedId) {
            activeGuidedAudio = audio; guidedAudioBookId = library.selectedId; guidedNarrator.load(audio)
        }
        guidedMiniPlayer = false
    }
    fun minimizeGuidedAudio() { if (activeGuidedAudio != null) guidedMiniPlayer = true }
    fun closeAIStudy() { minimizeGuidedAudio(); showingAIStudy = false; dismissOperation() }
    fun expandGuidedAudio() {
        val id = guidedAudioBookId ?: return
        if (library.books.none { it.id == id && !library.isNotebookTrashed(it) }) { stopGuidedAudio(); return }
        if (id != library.selectedId) openNotebook(id)
        guidedMiniPlayer = false; showingAIStudy = true
    }
    fun stopGuidedAudio() { narratorInstance?.pause(); activeGuidedAudio = null; guidedAudioBookId = null; guidedMiniPlayer = false }
    private fun followGuidedSegment(segment: Int) {
        val audio = activeGuidedAudio ?: return
        if (!recordingAudio) guidedFollowPage(audio, segment, guidedAudioBookId, library.selectedId, notebook, guidedFollowPages)?.let {
            if (it != notebook.current) goToPage(it)
        }
    }
    private val elementsFile = AtomicFile(File(application.filesDir, "elements.onel"))
    private val clipboardHistoryFile = AtomicFile(File(application.filesDir, "clipboard-history.onel"))
    private var clipboardHistoryEdited = false
    var clipboardElements by mutableStateOf(emptyList<LibraryElement>())
        private set
    init {
        loadLibraryElements()
        disk.execute {
            val loaded = runCatching { clipboardHistoryFile.openRead().use(ElementLibraryCodec::read) }.getOrDefault(emptyList())
            val bounded = loaded.asReversed().fold(emptyList<LibraryElement>(), ::updatedClipboardHistory)
            main.post { if (!clipboardHistoryEdited) clipboardElements = bounded }
        }
    }
    private fun saveClipboardHistory(next: List<LibraryElement>) {
        clipboardHistoryEdited = true
        clipboardElements = next
        disk.execute {
            val stream = clipboardHistoryFile.startWrite()
            runCatching { ElementLibraryCodec.write(next, stream); clipboardHistoryFile.finishWrite(stream) }
                .onFailure { clipboardHistoryFile.failWrite(stream) }
        }
    }
    private fun rememberClipboardElement(element: LibraryElement) {
        saveClipboardHistory(updatedClipboardHistory(clipboardElements, element))
    }
    fun insertClipboardElement(index: Int, at: InkPoint = visibleCenter) {
        placeElement(clipboardElements.getOrNull(index) ?: return, at)
    }
    fun keepClipboardElement(index: Int) {
        val element = clipboardElements.getOrNull(index) ?: return
        if (libraryElements.size < MAX_LIBRARY_ELEMENTS) saveLibraryElements(libraryElements + element)
    }
    fun removeClipboardElement(index: Int) {
        if (index in clipboardElements.indices) saveClipboardHistory(clipboardElements.filterIndexed { i, _ -> i != index })
    }
    fun clearClipboardHistory() {
        clipboard = emptyList()
        saveClipboardHistory(emptyList())
    }
    /** The device clipboard is inspected only after pressing Read device clipboard. */
    fun readDeviceClipboardForLibrary() {
        if (!ready || operationBusy) return
        val app = getApplication<Application>()
        val incoming = runCatching {
            val clip = app.getSystemService(android.content.ClipboardManager::class.java)?.primaryClip
                ?: error("The device clipboard is empty or unavailable.")
            val value = externalClip(clip, clip.description.takeIf { it.mimeTypeCount > 0 }?.getMimeType(0))
                ?: error("Copy text or an image first.")
            require(value.text != null || value.uris.size == 1 && app.contentResolver.getType(value.uris.single()).orEmpty().startsWith("image/")) {
                "Copy text or one image to read it into the library. Import documents using File & Doc."
            }
            value
        }.getOrElse { showMessage(it.message ?: "Could not read clipboard"); return }
        operation("Reading clipboard…", {
            when (val decoded = readExternalContent(app, incoming, false, PageSize())) {
                is DecodedExternalContent.Text -> clipboardTextElement(decoded.text)
                is DecodedExternalContent.Images -> elementFromSelection("Copied image", NoteDocument(strokes = decoded.images), decoded.images.indices.toSet())!!
                else -> error("Copy text or one image first.")
            }
        }) { rememberClipboardElement(it); operationMessage = null }
    }

    /** Templates made from the user's own images and PDFs (the template window's Custom tab). */
    private val templateStore = CustomTemplateStore(File(application.filesDir, "templates"))
    var customTemplates by mutableStateOf(emptyList<CustomTemplate>())
        private set
    internal var templateApplyAllPages by mutableStateOf(preferences.getBoolean("template_apply_all_pages", false))
        private set

    internal fun selectTemplateApplyScope(allPages: Boolean) {
        templateApplyAllPages = allPages
        preferences.edit { putBoolean("template_apply_all_pages", allPages) }
    }
    init { refreshTemplates() }
    private fun refreshTemplates() = disk.execute {
        val list = runCatching { templateStore.list() }.getOrDefault(emptyList())
        main.post { customTemplates = list }
    }
    /** Adds an image (one page) or a PDF (one page each) as a custom template. */
    fun importTemplate(uri: Uri) {
        val app = getApplication<Application>()
        val pdf = app.contentResolver.getType(uri) == "application/pdf"
        val name = documentName(uri).substringBeforeLast('.').filterNot(Char::isISOControl).take(80).ifBlank { "Template" }
        operation("Adding template...", {
            val pages = if (pdf) NoteFiles.pdf(app, uri, includePageLinks = false).pages else {
                val size = PageSize()
                val ink = NoteFiles.image(app, uri, size)
                val w = ink.points.maxOf { it.x } - ink.points.minOf { it.x }
                val h = ink.points.maxOf { it.y } - ink.points.minOf { it.y }
                listOf(templatePageFromImage(ink.image, h * size.height / (w * size.width)))
            }
            templateStore.add(name, pages)
        }) { refreshTemplates() }
    }
    fun renameTemplate(template: CustomTemplate, name: String) {
        val clean = name.filterNot(Char::isISOControl).trim().take(80).ifBlank { return }
        operation("Renaming template...", { templateStore.rename(template, clean) }) { refreshTemplates() }
    }
    fun deleteTemplate(template: CustomTemplate) = operation("Deleting template...", { templateStore.delete(template) }) { refreshTemplates() }
    /**
     * Puts a custom template on the current page. A template with several pages fills this page
     * and adds the rest after it; a one-page template can go on every page instead.
     */
    fun applyCustomTemplate(template: CustomTemplate, allPages: Boolean) {
        val bookId = library.selectedId
        val snapshot = notebook
        operation("Applying template...", { templateStore.pages(template) }) { pages ->
            require(library.selectedId == bookId && notebook == snapshot) { "The notebook changed. Please try again." }
            val current = notebook.current
            val next = if (allPages) notebook.copy(pages = notebook.pages.map { it.withTemplatePage(pages[0]) })
            else {
                val first = notebook.copy(pages = notebook.pages.toMutableList().also { it[current] = it[current].withTemplatePage(pages[0]) })
                if (pages.size == 1) first else {
                    require(first.pages.size + pages.size - 1 <= NotebookCodec.MAX_PAGES) { "Notebook page limit reached" }
                    first.insertPages(current + 1, pages.drop(1)).copy(current = current)
                }
            }
            changePages(next)
        }
    }
    /** A built-in template with its paper colour and size; [removeBackground] also drops a template or PDF image. */
    fun applyBuiltInTemplate(template: PageTemplate, style: PaperStyle, size: PageSize, allPages: Boolean, removeBackground: Boolean) {
        changePages(notebook.withPageAppearance(template, style, size, allPages, removeBackground))
    }
    private fun loadLibraryElements() = disk.execute {
        val loaded = runCatching { elementsFile.openRead().use(ElementLibraryCodec::read) }.getOrNull()
        if (loaded != null) main.post { libraryElements = loaded }
    }
    private fun saveLibraryElements(next: List<LibraryElement>) {
        libraryElements = next
        disk.execute {
            val stream = elementsFile.startWrite()
            runCatching { ElementLibraryCodec.write(next, stream); elementsFile.finishWrite(stream) }
                .onFailure { elementsFile.failWrite(stream) }
        }
    }
    fun saveSelectionToLibrary(name: String) {
        if (libraryElements.size >= MAX_LIBRARY_ELEMENTS) return
        val element = elementFromSelection(name, document, selection) ?: return
        saveLibraryElements(libraryElements + element)
        operationMessage = "Saved \"${element.name}\" to the library"
    }
    fun saveSelectionAsSticker(name: String) {
        if (libraryElements.size >= MAX_LIBRARY_ELEMENTS) return
        val element = elementFromSelection(name, document, selection)?.asSticker() ?: return
        saveLibraryElements(libraryElements + element)
        operationMessage = "Saved \"${element.name}\" as a reusable sticker"
    }
    fun renameLibraryElement(index: Int, name: String) {
        val current = libraryElements.getOrNull(index) ?: return
        val clean = name.trim().take(60)
        if (clean.isNotEmpty()) saveLibraryElements(libraryElements.toMutableList().also { it[index] = current.copy(name = clean) })
    }
    fun tagLibraryElement(index: Int, tags: String) {
        val current = libraryElements.getOrNull(index) ?: return
        saveLibraryElements(libraryElements.toMutableList().also { it[index] = current.copy(tags = normalizeElementTags(tags)) })
    }
    fun deleteLibraryElement(index: Int) {
        if (index in libraryElements.indices) saveLibraryElements(libraryElements.filterIndexed { i, _ -> i != index })
    }
    /** The visible part of the current page, in normalized page coordinates, when the page reports it. */
    private fun visiblePageBounds(): SelectionBounds? {
        val area = visibleCanvas?.takeIf { it.book == library.selectedId && it.page == notebook.current }?.area ?: return null
        val a = area.viewport.normalized(InkPoint(area.visible.left - area.origin.x, area.visible.top - area.origin.y))
        val b = area.viewport.normalized(InkPoint(area.visible.right - area.origin.x, area.visible.bottom - area.origin.y))
        return SelectionBounds(a.x, a.y, b.x, b.y).takeIf { it.maxX > it.minX && it.maxY > it.minY }
    }
    /** The middle of what is currently visible, in normalized page coordinates. */
    val visibleCenter: InkPoint get() {
        val reported = visibleCanvas?.takeIf { it.book == library.selectedId && it.page == notebook.current }?.area
        reported?.normalizedAt(reported.visible.center)?.let { return it }
        return viewportState.value.let { view ->
            if (view.width <= 0f) InkPoint(0.5f, 0.4f) else view.normalized(InkPoint(view.width / 2, view.height / 2))
        }
    }
    fun insertLibraryElement(index: Int, at: InkPoint = visibleCenter) {
        placeElement(libraryElements.getOrNull(index) ?: return, at)
    }
    /** Drops a library item ([CLIPBOARD_SOURCE] for the clipboard) centred on [at] (normalized). */
    fun placeLibraryItem(source: Int, at: InkPoint, pageIndex: Int? = null) {
        if (!ready || pageIndex != null && pageIndex !in notebook.pages.indices) return
        val element = when {
            source == CLIPBOARD_SOURCE -> clipboardPreview
            source <= -2 -> clipboardHistoryIndex(source)?.let(clipboardElements::getOrNull)
            else -> libraryElements.getOrNull(source)
        }
        if (element == null) return
        if (pageIndex != null) activateCanvasPage(pageIndex)
        placeElement(element, InkPoint(at.x.coerceIn(0f, 1f), at.y.coerceIn(0f, 1f)))
    }
    private fun placeElement(element: LibraryElement, at: InkPoint) {
        if (!ready) return
        if (!document.canEmbedMedia(*element.content.strokes.asSequence().flatMap(Ink::embeddedMedia).distinct().toList().toTypedArray())) {
            showMessage("This page has reached its embedded media limit.")
            return
        }
        val start = document.strokes.size
        change(document.addAll(element.placedOn(document.pageSize, at).withFreshGroups()))
        placedObjects((start until document.strokes.size).toSet())
    }
    fun selectAll() = select(document.strokes.indices.filter { selectionOptions.accepts(document.strokes[it]) }.toSet())
    fun recolorSelection(color: Int) = change(document.replace(selection.filter { !document.strokes[it].locked }.associateWith { document.strokes[it].copy(color = color) }), true)
    fun recolorSelectionRgb(rgb: Int) = change(document.recolorSelectedInk(selection, rgb = rgb), true)
    fun applySelectionColor(color: Int, changeOpacity: Boolean) = change(document.recolorSelectedInk(selection,
        rgb = color, opacity = if (changeOpacity) (color ushr 24) / 255f else null), true)
    fun changeSelectionOpacity(opacity: Float) = change(document.recolorSelectedInk(selection, opacity = opacity), true)
    fun toggleBookmark() = change(document.copy(bookmarked = !document.bookmarked))
    fun metadata(id: String, folder: String? = null, tags: String? = null, favorite: Boolean? = null, trashed: Boolean? = null) {
        if (!ready) return
        applyMetadata(id, folder, tags, favorite, trashed)
        save()
    }
    /** Applies the same change to several notebooks and saves once. */
    fun metadata(ids: Collection<String>, folder: String? = null, favorite: Boolean? = null, trashed: Boolean? = null) {
        if (!ready || ids.isEmpty()) return
        val known = library.books.map { it.id }.toSet()
        ids.filter { it in known }.forEach { applyMetadata(it, folder, null, favorite, trashed) }
        save()
    }
    private fun applyMetadata(id: String, folder: String?, tags: String?, favorite: Boolean?, trashed: Boolean?) {
        library = library.metadata(id) { it.copy(folder = folder ?: if (trashed == false && library.isFolderTrashed(it.folder)) "" else it.folder, tags = tags ?: it.tags,
            favorite = favorite ?: it.favorite, trashed = trashed ?: it.trashed,
            modified = maxOf(System.currentTimeMillis(),it.modified.coerceAtMost(Long.MAX_VALUE-1)+1),
            conflictSourceId = if (trashed == false && it.trashed) null else it.conflictSourceId,
            restoredFromTrash = it.restoredFromTrash || trashed == false && it.trashed) }
    }
    private fun folderChange(update: () -> NotebookLibrary) {
        if (!ready) return
        runCatching(update).onSuccess {
            library = it
            if (library.selected?.let(library::isNotebookTrashed) == true) { showingLibrary = true;selection = emptySet() }
            save()
        }
            .onFailure { operationMessage = it.message ?: "Could not update folder" }
    }
    fun addFolder(name: String,parentId: String = "") = folderChange { library.addFolder(name,parentId) }
    fun renameFolder(id: String,name: String) = folderChange { library.renameFolder(id,name) }
    fun moveFolder(id: String,parentId: String) = folderChange { library.moveFolder(id,parentId) }
    fun colorFolder(id: String,color: Int) = folderChange { library.colorFolder(id,color) }
    /** A new folder, coloured as chosen in the new-folder window. */
    fun addFolder(name: String,parentId: String,color: Int) = folderChange {
        library.addFolder(name,parentId).let { next ->
            next.folderChildren(parentId).firstOrNull { it.name == name.trim() }?.let { next.colorFolder(it.id,color) } ?: next
        }
    }
    fun removeFolder(name: String) = folderChange { library.removeFolder(name) }
    fun trashFolder(id: String) = folderChange { library.trashFolder(id) }
    /** Moves several folders at once; a folder inside another chosen folder moves with its parent. */
    fun moveFolders(ids: Collection<String>, parentId: String) = folderChange {
        outermostFolders(ids).fold(library) { next, id -> next.moveFolder(id, parentId) }
    }
    fun trashFolders(ids: Collection<String>) = folderChange {
        outermostFolders(ids).fold(library) { next, id -> next.trashFolder(id) }
    }
    private fun outermostFolders(ids: Collection<String>): List<String> {
        val chosen = ids.toSet()
        return chosen.filter { id -> library.folderAncestors(id).dropLast(1).none { it.id in chosen } }
    }
    fun restoreFolder(id: String) = folderChange { library.restoreFolder(id) }
    fun deleteTrashedFolder(id: String) { if (ready) applyTrashDeletion(library.deleteTrashedFolder(id)) }
    fun emptyTrash() { if (ready) applyTrashDeletion(library.emptyTrash()) }
    private fun applyTrashDeletion(next: NotebookLibrary) {
        val removed = library.books.map { it.id }.toSet() - next.books.map { it.id }.toSet()
        removed.forEach { undoSteps.remove(it);redoSteps.remove(it) }
        library = next
        if (removed.isNotEmpty()) { selection = emptySet();historyVersion++;showingLibrary = true;fitPage() }
        save()
    }

    fun duplicateNotebook(id: String) = withLoadedBook(id) { library = library.duplicate(it.id); save() }
    /** Format used for new text boxes; follows the last formatting choice. */
    var textFormat by mutableStateOf(TextFormat())
    fun restyleText(index: Int, format: TextFormat) {
        textFormat = format
        val ink = document.strokes.getOrNull(index)?.takeIf { it.tool == InkTool.TEXT && !it.locked } ?: return
        val updated = ink.copy(width = format.size, color = format.color, textStyle = format.style)
        val fitted = if (format.style.padding != ink.textStyle.padding || format.style.backgroundRounding != ink.textStyle.backgroundRounding)
            textBoxWithText(updated, updated.text, document.pageSize) else updated
        change(document.replace(mapOf(index to fitted)), keepSelection = true)
    }
    /** Removes one object (for example a text box whose text was cleared). */
    fun eraseObject(index: Int) = change(document.erase(setOf(index)))
    fun editStickyText(index: Int, text: String, size: Float, color: Int, style: TextStyleSpec) {
        if (!ready) return
        val updated = document.withStickyText(index, text, size, color, style)
        if (updated == document) return
        change(updated, keepSelection = placedSelectionActive)
        selection = withContents(document.strokes, setOf(index))
    }
    fun editText(index: Int?, text: String, size: Float, color: Int, style: TextStyleSpec = TextStyleSpec(), at: InkPoint? = null) {
        if (!ready || text.isBlank() || text.length > 16000) return
        if (index != null && document.strokes.getOrNull(index)?.locked != false) return
        val existing = index?.let { document.strokes.getOrNull(it) }?.takeIf { it.tool == InkTool.TEXT }
        val page = document.pageSize
        val ink = existing?.let { box ->
            val updated = box.copy(text = text, width = size, color = color, textStyle = style)
            // An upright box keeps its width and grows or shrinks to fit its lines.
            val a = box.points.getOrNull(0); val b = box.points.getOrNull(1)
            if (a == null || b == null || kotlin.math.abs(a.y - b.y) > 1e-4f || b.x <= a.x) updated else {
                val h = textBoxHeight(text, size, b.x - a.x, page, style)
                val top = a.y.coerceIn(0f, 1f - h)
                updated.copy(points = objectPoints(a.x, top, b.x, top + h))
            }
        } ?: run {
            val w = textBoxWidth(text, size, page, style)
            val h = textBoxHeight(text, size, w, page, style)
            val left = (at?.x ?: 0.1f).coerceIn(0f, 1f - w)
            val top = (at?.y ?: 0.1f).coerceIn(0f, 1f - h)
            Ink(objectPoints(left, top, left + w, top + h), color, size, InkTool.TEXT, text = text, textStyle = style)
        }
        if (existing != null) change(document.replace(mapOf(index to ink)), true)
        else { val i = document.strokes.size; change(document.add(ink)); selection = setOf(i) }
    }
    /** Claude requests can wait minutes on the network, so they never hold up the disk queue that saves notes. */
    private fun <T> claudeOperation(label: String, work: () -> T, apply: (T) -> Unit = {}) = operation(label, work, network, apply)
    private fun <T> operation(label: String, work: () -> T, executor: java.util.concurrent.Executor = disk, apply: (T) -> Unit = {}) {
        if (operationBusy || !ready) return
        operationBusy = true; operationMessage = label
        val generation = importGeneration
        val job = Runnable {
            val result = runCatching(work)
            main.post {
                if (executor === pdfImportExecutor) {
                    if (generation != importGeneration) {
                        result.onSuccess { value ->
                            val ids = when (value) {
                                is PdfImportRequest -> listOfNotNull(value.documentId)
                                is PdfImportOutcome -> value.notebook.pages.mapNotNull { it.pdfSource()?.id }
                                is DecodedExternalContent.Pages -> value.notebook.pages.mapNotNull { it.pdfSource()?.id }
                                else -> emptyList()
                            }
                            pdfImportExecutor.execute { ids.distinct().forEach(PdfDocuments::discard) }
                        }
                        return@post
                    }
                    releaseImportAccess()
                    activeImportDocumentId = null
                    importTask = null
                }
                operationBusy = false
                result.onSuccess { value ->
                    runCatching { apply(value) }.onSuccess { if (operationMessage == label) operationMessage = "Completed" }
                        .onFailure { operationMessage = it.message ?: "Operation failed" }
                }.onFailure { operationMessage = it.message ?: "Could not complete the operation" }
            }
        }
        if (executor === pdfImportExecutor) importTask = pdfImportExecutor.submit(job)
        else executor.execute(job)
    }
    private var importTask by mutableStateOf<java.util.concurrent.Future<*>?>(null)
    private var activeImportDocumentId: String? = null
    private var importAccess: android.view.DragAndDropPermissions? = null
    private fun releaseImportAccess() {
        importAccess?.let { runCatching { it.release() } }
        importAccess = null
    }
    private var importGeneration = 0L
    val canCancelImport get() = importTask != null
    var pdfImportRequest by mutableStateOf<PdfImportRequest?>(null)
        private set
    fun inspectPdf(uri: Uri,destinationBookId: String? = null,insertPosition: Int? = null,folder: String = "") = operation("Reading PDF...", {
        val name = documentName(uri).substringBeforeLast('.').filterNot(Char::isISOControl).take(80).ifBlank { "Imported PDF" }
        val (id, sizes) = PdfDocumentImport.prepare(getApplication(), uri, name)
        PdfImportRequest(uri, sizes.size, name, destinationBookId, insertPosition, folder, id)
    }, pdfImportExecutor) { request -> pdfImportRequest = request }
    fun cancelPdfImport() {
        if (importTask != null) {
            importGeneration++
            importTask?.cancel(true)
            PdfDocuments.cancelCopy()
            activeImportDocumentId?.let { id -> pdfImportExecutor.execute { PdfDocuments.discard(id) } }
            activeImportDocumentId = null
            releaseImportAccess()
            importTask = null
            operationBusy = false
        }
        pdfImportRequest?.documentId?.let(PdfDocuments::discard)
        pdfImportRequest = null
        operationMessage = null
    }
    fun confirmPdfImport(pageIndices: List<Int>) {
        val request = pdfImportRequest ?: return
        fun startImport() {
            if (pdfImportRequest !== request) return
            pdfImportRequest = null
            importPdfInternal(request.uri,pageIndices,request.destinationBookId,request.insertPosition,request.name,request.folder,request.documentId)
        }
        val destination = request.destinationBookId
        if (destination == null) startImport()
        else withLoadedBook(destination) { startImport() }
    }
    fun importPdf(uri: Uri) = importPdfInternal(uri,null,null,null,null)
    /** A folder that can still take a new notebook, or Home. */
    private fun liveFolder(id: String) = id.takeIf { it in library.folders && !library.isFolderTrashed(it) }.orEmpty()
    private fun importPdfInternal(uri: Uri,pageIndices: List<Int>?,destinationBookId: String?,insertPosition: Int?,displayName: String?,folder: String = "", documentId: String? = null) {
        if (!ready || operationBusy) return
        activeImportDocumentId = documentId
        val progress = importProgress()
        operation("Importing PDF...", { PdfDocumentImport.read(getApplication(),uri,pageIndices,
            displayName ?: documentName(uri),documentId,progress) }, pdfImportExecutor) { result ->
            val imported = result.notebook
            imported.pages.mapNotNull { it.pdfSource()?.id }.distinct().forEach(PdfDocuments::hashLater)
            stopAudio();stopPlayingAudio()
            if (destinationBookId == null) {
                require(library.books.size < NotebookLibrary.MAX_BOOKS) { "Notebook limit reached" }
                val id = UUID.randomUUID().toString()
                val name = displayName ?: documentName(uri).substringBeforeLast('.').filterNot(Char::isISOControl).take(80).ifBlank { "Imported PDF" }
                library = library.copy(books = library.books + NamedNotebook(id,name,imported,folder = liveFolder(folder),
                    modified = System.currentTimeMillis()),selectedId = id)
            } else {
                val target = library.books.firstOrNull { it.id == destinationBookId && !library.isNotebookTrashed(it) }
                requireNotNull(target) { "The destination notebook is no longer available" }
                require(insertPosition != null && insertPosition in 0..target.notebook.pages.size) { "The insertion position is no longer valid" }
                require(target.notebook.pages.size+imported.pages.size <= NotebookCodec.MAX_PAGES) { "Notebook page limit reached" }
                record(destinationBookId, Step.Pages(target.notebook, target.notebook.insertPages(insertPosition,imported.pages)))
                library = library.metadata(destinationBookId) {
                    it.copy(notebook = it.notebook.insertPages(insertPosition,imported.pages),modified = System.currentTimeMillis())
                }.open(destinationBookId)
            }
            showingLibrary = false;showingPages = false;selection = emptySet();fitPage();save()
            operationMessage = result.message
        }
    }
    private fun importProgress(): (Int, Int) -> Unit {
        val generation = importGeneration
        return { done, total ->
            main.post {
                if (generation == importGeneration && canCancelImport) operationMessage = "Importing PDF: ${done + 1}/$total"
            }
        }
    }
    fun importOffice(uri: Uri, destinationBookId: String? = null, folder: String = "") {
        val target = library.books.firstOrNull { it.id == destinationBookId && !library.isNotebookTrashed(it) }
        if (target != null && !target.loaded) {
            withLoadedBook(target.id) { importOffice(uri, destinationBookId, folder) }
            return
        }
        val before = target?.notebook
        operation("Importing Office document…", { importOfficeNotebook(getApplication(), uri) }) { imported ->
            if (destinationBookId == null) {
                val name = documentName(uri).substringBeforeLast('.').filterNot(Char::isISOControl).take(80).ifBlank { "Imported document" }
                addExternalNotebook(name, imported, folder)
            } else {
                val current = library.books.firstOrNull { it.id == destinationBookId && !library.isNotebookTrashed(it) }
                require(before != null && current?.notebook == before) { "Destination changed. Import the document again." }
                require(before.pages.size + imported.pages.size <= NotebookCodec.MAX_PAGES) { "Notebook page limit reached" }
                val next = before.insertPages(before.current + 1, imported.pages)
                record(destinationBookId, Step.Pages(before, next))
                library = library.metadata(destinationBookId) { it.copy(notebook = next, modified = System.currentTimeMillis()) }.open(destinationBookId)
                showingLibrary = false; showingPages = false; selection = emptySet(); fitPage(); save()
            }
            operationMessage = null
        }
    }
    /** Each confirmed photo becomes a protected page, like an imported PDF. */
    fun importImageNotebook(uris: List<Uri>, folderId: String = "", scanned: Boolean = false) {
        if (!ready || operationBusy) return
        val sources = uris.toList()
        operation(if (scanned) "Importing scanned pages…" else "Importing image pages…", {
            imageNotebook(sources) { uri -> NoteFiles.image(getApplication(), uri) }
        }) { imported ->
            require(library.books.size < NotebookLibrary.MAX_BOOKS) { "Notebook limit reached" }
            stopAudio(); stopPlayingAudio()
            val id = UUID.randomUUID().toString()
            val folder = folderId.takeIf { it in library.folders && !library.isFolderTrashed(it) }.orEmpty()
            val name = if (scanned) "Scanned document" else "Imported images"
            library = library.copy(books = library.books + NamedNotebook(id, name, imported, folder = folder,
                modified = System.currentTimeMillis()), selectedId = id)
            showingLibrary = false; showingPages = false; selection = emptySet(); fitPage(); save()
            operationMessage = null
        }
    }
    fun flipSelectedImage(horizontal: Boolean) {
        val index = selection.singleOrNull() ?: return
        val ink = document.strokes.getOrNull(index) ?: return
        change(document.replace(mapOf(index to ink.flippedImage(horizontal))),true)
    }
    /** "Remove background" (Notewise AI background removal) for the selected picture; one undoable step. */
    fun removeImageBackground(index: Int, fromOriginal: Boolean = false, onApplied: () -> Unit = {}) =
        editImage(index, "Removing the background…", onApplied) { ink ->
            NoteFiles.removeBackground(getApplication<Application>(), if (fromOriginal) ink.originalImage() else ink)
        }

    fun cropSelectedImage(crop: ImageCrop) {
        val index = selection.singleOrNull() ?: return
        cropImage(index, crop)
    }

    fun cropImage(index: Int, crop: ImageCrop, onApplied: () -> Unit = {}) =
        editImage(index, "Cropping image…", onApplied) { NoteFiles.cropImage(it.originalImage(), crop) }

    fun restoreOriginalImage(index: Int) {
        if (operationBusy) return
        val ink = document.strokes.getOrNull(index)?.takeIf { it.tool == InkTool.IMAGE && !it.locked } ?: return
        change(document.replace(mapOf(index to ink.originalImage())), keepSelection = true)
    }

    private fun editImage(index: Int, label: String, onApplied: () -> Unit, edit: (Ink) -> Ink) {
        val bookId = library.selectedId
        val pageIndex = notebook.current
        val ink = document.strokes.getOrNull(index)?.takeIf { it.tool == InkTool.IMAGE && !it.locked } ?: return
        operation(label, { edit(ink) }, imageExecutor) { result ->
            require(library.selectedId == bookId && notebook.current == pageIndex && document.strokes.getOrNull(index) === ink) {
                "The picture changed meanwhile. Select it and try again."
            }
            require(document.canEmbedMedia(result.image, result.imageEditSource?.image.orEmpty())) {
                "This page has reached its image budget."
            }
            change(document.replace(mapOf(index to result)), keepSelection = true)
            onApplied()
        }
    }
    /** Imports an image; [at] (normalized) centres it where it was dropped. [keepAccess] holds drag-and-drop read permission. */
    var incomingExternal by mutableStateOf(emptyList<IncomingExternalContent>())
        private set
    fun receiveSharedIntent(intent: android.content.Intent) {
        runCatching { externalIntent(intent) }.onSuccess { incoming ->
            if (incoming != null) {
                if (incomingExternal.size < 5) incomingExternal = incomingExternal + incoming
                else operationMessage = "Finish the pending shared imports before sharing more."
            }
        }.onFailure { operationMessage = it.message ?: "Unsupported shared content" }
    }
    fun dismissSharedImport() { incomingExternal = incomingExternal.drop(1) }

    internal fun importDroppedContent(drag: android.view.DragEvent, at: InkPoint, pageIndex: Int?, activity: android.app.Activity?): Boolean {
        if (!ready || operationBusy || pageIndex != null && pageIndex !in notebook.pages.indices) return false
        val mime = drag.clipDescription?.takeIf { it.mimeTypeCount > 0 }?.getMimeType(0)
        val incoming = runCatching { externalClip(drag.clipData, mime) }
            .onFailure { showMessage(it.message ?: "Could not read dropped content") }.getOrNull() ?: return false
        val access = if (incoming.uris.isNotEmpty()) activity?.requestDragAndDropPermissions(drag) else null
        if (pageIndex != null) activateCanvasPage(pageIndex)
        importExternal(incoming, false, at, access)
        return true
    }
    fun confirmSharedImport(newNotebook: Boolean) {
        if (!ready || operationBusy) return
        val incoming = incomingExternal.firstOrNull() ?: return
        dismissSharedImport()
        importExternal(incoming, newNotebook)
    }
    private fun addExternalNotebook(title: String, book: Notebook, folder: String = "") {
        require(library.books.size < NotebookLibrary.MAX_BOOKS) { "Notebook limit reached" }
        val id = UUID.randomUUID().toString()
        library = library.copy(books = library.books + NamedNotebook(id, title, book, folder = liveFolder(folder),
            modified = System.currentTimeMillis()), selectedId = id)
        showingLibrary = false; showingPages = false; selection = emptySet(); fitPage(); save()
    }
    fun importExternal(incoming: IncomingExternalContent, newNotebook: Boolean, at: InkPoint = visibleCenter,
        access: android.view.DragAndDropPermissions? = null) {
        if (!ready || operationBusy) { runCatching { access?.release() }; return }
        val bookId = library.selectedId; val pageIndex = notebook.current; val snapshot = document
        importAccess = access
        val progress = importProgress()
        operation("Importing shared content…", {
            readExternalContent(getApplication(), incoming, newNotebook, snapshot.pageSize, progress).also { decoded ->
                if (decoded is DecodedExternalContent.Images) {
                    var budget = snapshot
                    decoded.images.forEach { image ->
                        require(budget.canEmbedMedia(image.image)) { "This page has reached its image budget. Import into a new notebook instead." }
                        budget = budget.copy(strokes = budget.strokes + image)
                    }
                }
            }
        }, pdfImportExecutor) { decoded ->
            if (decoded is DecodedExternalContent.Pages)
                decoded.notebook.pages.mapNotNull { it.pdfSource()?.id }.distinct().forEach(PdfDocuments::hashLater)
            if (!newNotebook) require(library.selectedId == bookId && notebook.current == pageIndex && document.pageSize == snapshot.pageSize) {
                "The destination page changed. Share the content again."
            }
            when (decoded) {
                is DecodedExternalContent.Pages -> if (newNotebook || bookId == null) addExternalNotebook(decoded.title, decoded.notebook) else {
                    val before = notebook
                    require(before.pages.size + decoded.notebook.pages.size <= NotebookCodec.MAX_PAGES) { "Notebook page limit reached" }
                    val next = before.insertPages(pageIndex + 1, decoded.notebook.pages)
                    record(bookId, Step.Pages(before, next))
                    library = library.metadata(bookId) { it.copy(notebook = next, modified = System.currentTimeMillis()) }.open(bookId)
                    showingLibrary = false; showingPages = false; selection = emptySet(); fitPage(); save()
                }
                is DecodedExternalContent.Images -> {
                    val group = if (decoded.images.size > 1) UUID.randomUUID().toString() else null
                    val images = decoded.images.mapIndexed { index, ink -> ink.centeredAt(InkPoint(
                        (at.x + index * .02f).coerceIn(0f, 1f), (at.y + index * .02f).coerceIn(0f, 1f))).copy(groupId = group) }
                    val start = document.strokes.size; change(document.addAll(images)); placedObjects((start until document.strokes.size).toSet())
                }
                is DecodedExternalContent.Text -> {
                    if (newNotebook || bookId == null) addExternalNotebook("Shared text", externalTextNotebook(decoded.text))
                    else dropText(decoded.text, at)
                }
            }
            operationMessage = (decoded as? DecodedExternalContent.Pages)?.importMessage
        }
    }
    fun importImage(uri: Uri, at: InkPoint? = null, keepAccess: Any? = null) {
        val bookId = library.selectedId; val pageIndex = notebook.current; val size = document.pageSize
        operation("Importing image...", { keepAccess.hashCode(); NoteFiles.image(getApplication(), uri,size) }) { imported ->
            require(library.selectedId == bookId && notebook.current == pageIndex && document.pageSize == size) { "The page changed during import. Please try again." }
            val ink = at?.let { imported.centeredAt(it) } ?: imported
            val index = document.strokes.size; change(document.add(ink)); placedObjects(setOf(index))
        }
    }
    fun importAudio(uri: Uri) {
        val snapshot = document; val bookId = library.selectedId; val pageIndex = notebook.current
        operation("Importing audio (up to 3 MB)...", {
            importAudioClip(getApplication(), uri).also { require(snapshot.canEmbedMedia(it.image)) { "This page has reached its embedded media limit." } }
        }) { ink ->
            require(library.selectedId == bookId && notebook.current == pageIndex && document === snapshot) {
                "The page changed during audio import. Please try again."
            }
            val index = document.strokes.size
            change(document.add(ink)); placedObjects(setOf(index))
        }
    }

    /** Pages of a PDF or Office document waiting for the reader to choose which ones go on the open page. */
    data class PagePlacement(val name: String, val pageCount: Int, val bookId: String?, val pageIndex: Int,
        val pdfId: String? = null, val pdfSizes: List<Pair<Int, Int>> = emptyList(), val office: Notebook? = null)
    var pagePlacement by mutableStateOf<PagePlacement?>(null)
        private set

    /** Reads a PDF or Office document so that some of its pages can be placed on this page as pictures. */
    fun inspectForPlacement(uri: Uri, pdf: Boolean) {
        if (!ready || operationBusy || library.selectedId == null) return
        val bookId = library.selectedId; val pageIndex = notebook.current
        val name = documentName(uri).substringBeforeLast('.').filterNot(Char::isISOControl).take(80).ifBlank { "Document" }
        if (pdf) operation("Reading PDF...", {
            val (id, sizes) = PdfDocumentImport.prepare(getApplication(), uri, name)
            if (sizes.isEmpty()) { PdfDocuments.discard(id); error("The PDF has no pages.") }
            PagePlacement(name, sizes.size, bookId, pageIndex, pdfId = id, pdfSizes = sizes)
        }, pdfImportExecutor) { pagePlacement = it }
        else operation("Reading Office document…", {
            val pages = importOfficeNotebook(getApplication(), uri)
            PagePlacement(name, pages.pages.size, bookId, pageIndex, office = pages)
        }) { pagePlacement = it }
    }
    fun cancelPlacement() {
        pagePlacement?.pdfId?.let { id -> pdfImportExecutor.execute { PdfDocuments.discard(id) } }
        pagePlacement = null
    }
    /** Puts the chosen pages ([pages], 0-based) on the open page as pictures, stepped so each one shows. */
    fun confirmPlacement(pages: List<Int>) {
        val request = pagePlacement ?: return
        if (library.selectedId != request.bookId || notebook.current != request.pageIndex) {
            cancelPlacement(); operationMessage = "The page changed. Choose the document again."; return
        }
        val chosen = pages.distinct().filter { it in 0 until request.pageCount }.take(MAX_PLACED_PAGES)
        if (chosen.isEmpty()) { cancelPlacement(); return }
        pagePlacement = null
        val center = visibleCenter
        val pdfId = request.pdfId
        if (pdfId != null) {
            PdfDocuments.hashLater(pdfId)
            val images = chosen.map { page ->
                val (w, h) = request.pdfSizes[page]
                PdfSource(pdfId, page).encode() to (w.toFloat() / h.coerceAtLeast(1)).takeIf { it.isFinite() && it > 0f }.let { it ?: 0.707f }
            }
            insertPlaced(placedDocumentPages(images, document.pageSize, center))
            return
        }
        val office = request.office ?: return
        val snapshot = document; val size = document.pageSize
        operation("Placing pages…", { chosen.map { NoteFiles.pagePicture(office.pages[it]) } }) { images ->
            require(library.selectedId == request.bookId && notebook.current == request.pageIndex && document === snapshot) {
                "The page changed while the pages were drawn. Please try again."
            }
            require(document.canEmbedMedia(*images.map { it.first }.toTypedArray())) { "This page has reached its embedded media limit." }
            insertPlaced(placedDocumentPages(images, size, center))
        }
    }
    private fun insertPlaced(inks: List<Ink>) {
        if (inks.isEmpty()) return
        val start = document.strokes.size
        change(document.addAll(inks))
        placedObjects((start until document.strokes.size).toSet())
        // Several pages lie on top of each other: the layers window lets each be picked and ordered.
        if (inks.size > 1) {
            showLayers = true
            operationMessage = "${inks.size} pages placed. Pick one in Layers to move it or bring it forward."
        }
    }

    /** Puts a card for a PDF or Office file on the page; the card opens the file in another app. */
    fun attachDocument(uri: Uri, pdf: Boolean) {
        if (!ready || operationBusy || library.selectedId == null) return
        val app = getApplication<Application>()
        val bookId = library.selectedId; val pageIndex = notebook.current; val size = document.pageSize; val center = visibleCenter
        val name = documentName(uri).filterNot(Char::isISOControl).trim().take(120).ifBlank { if (pdf) "Document.pdf" else "Document" }
        val mime = if (pdf) "application/pdf" else runCatching { app.contentResolver.getType(uri) }.getOrNull()
            ?.takeIf { it in DOCUMENT_IMPORT_MIMES } ?: officeMime(name)
        if (pdf) operation("Attaching PDF…", {
            val (id, sizes) = PdfDocumentImport.prepare(app, uri, name.substringBeforeLast('.'))
            if (sizes.isEmpty()) { PdfDocuments.discard(id); error("The PDF has no pages.") }
            val (w, h) = sizes.first()
            val aspect = (w.toFloat() / h.coerceAtLeast(1)).takeIf { it.isFinite() && it > 0f } ?: 0.707f
            pdfFileCard(PdfSource(id, 0), AttachedFile(name, mime, PdfDocuments.file(id).length(), sizes.size), aspect, size, center)
        }, pdfImportExecutor) { card ->
            PdfSource.parse(card.image)?.id?.let(PdfDocuments::hashLater)
            require(library.selectedId == bookId && notebook.current == pageIndex && document.pageSize == size) {
                "The page changed while the file was read. Please try again."
            }
            insertPlaced(listOf(card))
        }
        else operation("Attaching file…", {
            val bytes = requireNotNull(app.contentResolver.openInputStream(uri)) { "The file could not be opened." }
                .use { readBoundedBytes(it, MAX_ATTACHED_OFFICE_BYTES) }
            val file = AttachedFile(name, mime, bytes.size.toLong())
            officeFileCard(officeCardPicture(file), OFFICE_CARD_ASPECT, java.util.Base64.getEncoder().encodeToString(bytes), file, size, center)
        }) { card ->
            require(library.selectedId == bookId && notebook.current == pageIndex && document.pageSize == size) {
                "The page changed while the file was read. Please try again."
            }
            require(document.canEmbedMedia(card.image, card.attachedFileData.orEmpty())) { "This page has reached its embedded media limit." }
            insertPlaced(listOf(card))
        }
    }
    private fun officeMime(name: String): String = when (name.substringAfterLast('.', "").lowercase()) {
        "docx" -> DOCUMENT_IMPORT_MIMES[1]; "xlsx" -> DOCUMENT_IMPORT_MIMES[2]; "pptx" -> DOCUMENT_IMPORT_MIMES[3]
        "odt" -> DOCUMENT_IMPORT_MIMES[4]; "ods" -> DOCUMENT_IMPORT_MIMES[5]; "odp" -> DOCUMENT_IMPORT_MIMES[6]
        else -> "application/octet-stream"
    }

    /** A file card's file, written to the cache, ready to be opened in another app. */
    var pendingOpen by mutableStateOf<Pair<Uri, String>?>(null)
        private set
    fun consumeOpen() { pendingOpen = null }
    fun openAttachedFile(card: Ink) {
        val file = card.attachedFile ?: return
        val app = getApplication<Application>()
        operation("Opening ${file.label}…", {
            val folder = File(app.cacheDir, "shared/open").apply { mkdirs() }
            folder.listFiles()?.forEach { it.delete() }
            val target = File(folder, safeFileName(file.name))
            if (file.isPdf) {
                val source = requireNotNull(PdfSource.parse(card.image)) { "The PDF is missing." }
                val stored = PdfDocuments.file(source.id)
                require(stored.isFile) { "This PDF has not reached this device yet. Sync, then try again." }
                stored.copyTo(target, overwrite = true)
            } else target.writeBytes(java.util.Base64.getDecoder().decode(requireNotNull(card.attachedFileData) { "The file is missing." }))
            androidx.core.content.FileProvider.getUriForFile(app, app.packageName + ".files", target) to file.mime
        }) { pendingOpen = it }
    }

    /** Video bytes stay in this device's private storage; the document only keeps their filename. */
    fun importVideo(uri: Uri) {
        val bookId = library.selectedId; val pageIndex = notebook.current; val size = document.pageSize
        operation("Importing video...", { VideoMedia.import(getApplication(), uri, size) }) { ink ->
            require(library.selectedId == bookId && notebook.current == pageIndex && document.pageSize == size) {
                "The page changed during import. Please try again."
            }
            val index = document.strokes.size
            change(document.add(ink))
            placedObjects(setOf(index))
        }
    }

    /** Clip mode: the next lasso outline cuts that part of the page out as a new picture. */
    var clipping by mutableStateOf(false)
        private set
    /** Clip with a rectangle instead of a freehand outline. */
    var clipRectangle by mutableStateOf(false)
    var screenshotMode by mutableStateOf(false)
        private set
    var pdfTextAreaMode by mutableStateOf(false)
        private set
    var pdfTextCapture by mutableStateOf<PdfTextCapture?>(null)
        private set
    fun dismissPdfTextCapture() { pdfTextCapture = null }
    fun startPdfTextArea() { pdfTextAreaMode = true; magicAreaMode = false; screenshotMode = false; clipping = true; selection = emptySet() }
    fun highlightCapturedPdfText() {
        val capture = pdfTextCapture ?: return
        if (capture.bookId != library.selectedId || capture.pageIndex != notebook.current || capture.source.strokes != document.strokes) {
            pdfTextCapture = null; operationMessage = "The source page changed. Select the text again."; return
        }
        val highlights = pdfTextHighlights(capture.blocks, document.pageSize, document.highlighterColor)
        if (highlights.isNotEmpty()) change(document.addAll(highlights))
        pdfTextCapture = null
    }
    var magicAreaMode by mutableStateOf(false)
        private set
    fun startMagicArea() {
        if (!ready || operationBusy || library.selectedId == null) return
        pdfTextAreaMode = false; magicAreaMode = true; screenshotMode = false; clipping = true; selection = emptySet()
        clipRectangle = selectionOptions.rectangle
    }
    fun startClipping() { pdfTextAreaMode = false; magicAreaMode = false; screenshotMode = false; clipping = true; selection = emptySet() }
    fun startScreenshot() {
        pdfTextAreaMode = false; magicAreaMode = false; screenshotMode = true; clipping = true; clipRectangle = selectionOptions.rectangle; selection = emptySet()
    }
    fun cancelClipping() { clipping = false; screenshotMode = false; magicAreaMode = false; pdfTextAreaMode = false }
    /** Turns the part of this page inside [outline] (normalized) into a new picture on top of it. */
    fun clipArea(outline: List<InkPoint>, screenScale: Float = viewportState.value.scale) {
        clipping = false
        if (pdfTextAreaMode) {
            pdfTextAreaMode = false
            val snapshot = document; val bookId = library.selectedId; val pageIndex = notebook.current
            operation("Reading selected PDF text…", {
                val blocks = snapshot.pdfTextIn(outline)
                val text = if (blocks.isNotEmpty()) blocks.joinToString("\n") { it.text } else {
                    val region = ScreenshotRegion.create(outline, snapshot.pageSize, screenScale)
                    val output = java.io.ByteArrayOutputStream()
                    NoteFiles.screenshot(snapshot, region, true, output).recycle()
                    val image = Ink(objectPoints(0f, 0f, 1f, 1f), 0, 1f, InkTool.IMAGE,
                        image = android.util.Base64.encodeToString(output.toByteArray(), android.util.Base64.NO_WRAP))
                    val capturePage = NoteDocument(strokes = listOf(image), pageSize = PageSize(region.width.toFloat().coerceAtLeast(100f), region.height.toFloat().coerceAtLeast(100f)))
                    NoteFiles.recognizeText(capturePage)
                }
                require(text.isNotBlank()) { "No readable text found in that area. Try a larger selection." }
                PdfTextCapture(text.take(16000), blocks, snapshot, bookId, pageIndex)
            }) { pdfTextCapture = it; operationMessage = null }
            return
        }
        if (magicAreaMode) {
            magicAreaMode = false
            val book = library.selectedId ?: return
            val page = notebook.current
            val snapshot = document
            operation("Preparing selected area…", {
                val region = ScreenshotRegion.create(outline, snapshot.pageSize, screenScale)
                val image = java.io.ByteArrayOutputStream().also { output ->
                    NoteFiles.screenshot(snapshot, region, true, output).recycle()
                }.toByteArray().also { require(it.size <= 4_500_000) { "Selection image is too large. Select a smaller area." } }
                MagicPreview(image, region.outline, book, page, snapshot)
            }) { showMagicPreview(it, snapshot) }
            return
        }
        if (screenshotMode) {
            screenshotMode = false
            openScreenshot(outline, screenScale)
            return
        }
        val snapshot = document
        val bookId = library.selectedId; val pageIndex = notebook.current
        operation("Clipping...", { NoteFiles.clipRegion(snapshot, outline) }) { ink ->
            require(library.selectedId == bookId && notebook.current == pageIndex) { "The page changed while clipping. Please try again." }
            val index = document.strokes.size
            change(document.add(ink))
            placedObjects(setOf(index))
        }
    }
    /** Pictures already used in this notebook, newest first, for the Image window. */
    val recentImages: List<Ink> get() = notebook.pages.asReversed().asSequence()
        .flatMap { page -> page.strokes.asReversed().asSequence() }
        .filter { it.tool == InkTool.IMAGE && !it.isBackground && it.image.isNotEmpty() && it.points.size >= 4 }
        .distinctBy { it.image }.take(12).toList()
    /** Adds another copy of a picture used before, in the middle of the screen. */
    fun insertImageAgain(image: Ink) {
        if (!ready) return
        val index = document.strokes.size
        change(document.add(image.copy(locked = false).centeredAt(visibleCenter)))
        placedObjects(setOf(index))
    }
    var recentStickerIds by mutableStateOf(preferences.getString("recent_sticker_ids", "").orEmpty().split('|').filter { it.isNotBlank() })
        private set
    fun insertSticker(id: String) {
        if (!ready) return
        val sticker = builtInStickers.find { it.id == id } ?: return
        val ink = sticker.imageInk(document.pageSize).centeredAt(visibleCenter)
        val index = document.strokes.size
        change(document.add(ink))
        placedObjects(setOf(index))
        recentStickerIds = (listOf(id) + recentStickerIds).distinct().take(24)
        preferences.edit { putString("recent_sticker_ids", recentStickerIds.joinToString("|")) }
    }
    /** A file in the cache that the camera app writes a new photo into. */
    fun cameraTarget(): Uri {
        val app = getApplication<Application>()
        val folder = File(app.cacheDir, "camera").apply { mkdirs() }
        folder.listFiles()?.forEach { it.delete() }
        return androidx.core.content.FileProvider.getUriForFile(app, app.packageName + ".files", File(folder, "photo-${System.currentTimeMillis()}.jpg"))
    }
    /** Text dropped from another app becomes a text box at the drop point. */
    fun dropText(text: String, at: InkPoint) {
        val clean = text.take(16000)
        if (clean.isNotBlank()) {
            val start = document.strokes.size
            editText(null, clean, 28f, document.color, TextStyleSpec(), at)
            if (document.strokes.size > start) placedObjects((start until document.strokes.size).toSet())
        }
    }
    private fun documentName(uri: Uri): String = runCatching {
        getApplication<Application>().contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME),
            null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null }
    }.getOrNull() ?: "Imported note"
    /** Progress of the export shown in the export dialog; [uri] is set once the file is written. */
    data class ExportStatus(val done: Int, val total: Int, val uri: Uri? = null, val mime: String = "")
    var exportStatus by mutableStateOf<ExportStatus?>(null)
    fun closeExportStatus() { exportStatus = null }
    fun exportFile(uri: Uri, kind: String, pageIndices: List<Int>? = null) {
        if (operationBusy || !ready) return
        val snapshot = library
        val book = notebook
        val selected = if (kind == "pdf") pageIndices?.let { indices ->
            if (indices.isEmpty() || indices.any { it !in book.pages.indices }) null
            else Notebook(indices.distinct().map { book.pages[it] })
        } ?: book else book
        val total = if (kind == "pdf") selected.pages.size else 1
        val mime = when (kind) { "pdf" -> "application/pdf"; "png" -> "image/png"; else -> "application/octet-stream" }
        exportStatus = ExportStatus(0, total)
        operation("Exporting...", {
            try {
                requireNotNull(getApplication<Application>().contentResolver.openOutputStream(uri, "wt")).use { output ->
                    when (kind) {
                        "pdf" -> NoteFiles.exportPdf(selected, output, onPage = { done -> main.post { exportStatus = exportStatus?.copy(done = done) } })
                        "png" -> NoteFiles.exportPng(book.page, output)
                        "notebook", "notebook-videos" -> {
                            val single = NotebookLibrary(listOf(snapshot.selected!!), snapshot.selectedId, snapshot.folders, snapshot.folderDetails)
                            if (kind == "notebook-videos") NotebookBackups.write(single, File(getApplication<Application>().filesDir, "videos"), output)
                            else if (PdfDocuments.sources(single).isNotEmpty()) NotebookBackups.writeWithPdf(single, File(getApplication<Application>().filesDir, "videos"), output)
                            else NotebookBackups.writePlain(single, output)
                        }
                        "backup-videos" -> NotebookBackups.write(snapshot, File(getApplication<Application>().filesDir, "videos"), output)
                        else -> if (PdfDocuments.sources(snapshot).isNotEmpty()) NotebookBackups.writeWithPdf(snapshot, File(getApplication<Application>().filesDir, "videos"), output)
                            else NotebookBackups.writePlain(snapshot, output)
                    }
                }
            } catch (failure: Throwable) {
                main.post { exportStatus = null }
                throw failure
            }
        }) { exportStatus = ExportStatus(total, total, uri, mime) }
    }
    /** Exports the chosen pages as set in the export window, reporting progress page by page. */
    fun exportWith(uri: Uri, options: ExportOptions) {
        if (operationBusy || !ready) return
        val snapshot = library
        val book = notebook
        val chosen = options.pages.distinct().filter { it in book.pages.indices }.sorted()
        if (chosen.isEmpty()) return
        val total = if (options.format == ExportFormat.NOTEBOOK) 1 else chosen.size
        exportStatus = ExportStatus(0, total)
        fun progress(done: Int) = main.post { exportStatus = exportStatus?.copy(done = done) }
        operation("Exporting...", {
            try {
                requireNotNull(getApplication<Application>().contentResolver.openOutputStream(uri, "wt")).use { output ->
                    val pages = chosen.map { book.pages[it] }
                    when (options.format) {
                        ExportFormat.MARKDOWN -> {
                            output.write(notebookMarkdown(snapshot.selected?.name ?: "OpenNote", chosen.zip(pages)).toByteArray(Charsets.UTF_8))
                            progress(pages.size)
                        }
                        ExportFormat.PDF -> NoteFiles.exportPdf(Notebook(pages), output, ::progress, options.scale)
                        ExportFormat.IMAGE -> if (pages.size == 1) { NoteFiles.exportImage(pages[0], output, options.quality, options.scale); progress(1) }
                            else NoteFiles.exportImagesZip(chosen.zip(pages), output, options.quality, options.scale, ::progress)
                        ExportFormat.NOTEBOOK -> {
                            val selected = snapshot.selected!!.copy(notebook = Notebook(pages))
                            val single = NotebookLibrary(listOf(selected), selected.id, snapshot.folders, snapshot.folderDetails)
                            if (options.includeVideos) NotebookBackups.write(single, File(getApplication<Application>().filesDir, "videos"), output)
                            else if (PdfDocuments.sources(single).isNotEmpty()) NotebookBackups.writeWithPdf(single, File(getApplication<Application>().filesDir, "videos"), output)
                            else NotebookBackups.writePlain(single, output)
                        }
                    }
                }
            } catch (failure: Throwable) {
                main.post { exportStatus = null }
                throw failure
            }
        }) { exportStatus = ExportStatus(total, total, uri, options.mimeType) }
    }
    /** A finished export waiting to be handed to the system share sheet: content URI and MIME type. */
    var pendingShare by mutableStateOf<Pair<Uri, String>?>(null)
    fun consumeShare() { pendingShare = null }
    /** Exports to a private cache file and offers it to other apps (mail, Drive, messaging…). */
    fun shareExport(kind: String, pageIndices: List<Int>? = null) {
        val book = notebook
        val app = getApplication<Application>()
        val baseName = (library.selected?.name ?: "OpenNote").replace(Regex("[^\\p{L}\\p{N} _-]"), "_").ifBlank { "OpenNote" }
        operation("Preparing to share...", {
            val folder = File(app.cacheDir, "shared").apply { mkdirs() }
            folder.listFiles()?.forEach { it.delete() }
            val file = File(folder, if (kind == "png") "$baseName-page-${book.current + 1}.png" else "$baseName.pdf")
            file.outputStream().use { output ->
                if (kind == "png") NoteFiles.exportPng(book.page, output)
                else NoteFiles.exportPdf(pageIndices?.let { indices ->
                    require(indices.isNotEmpty() && indices.all { it in book.pages.indices }) { "Invalid page range" }
                    Notebook(indices.distinct().map { book.pages[it] })
                } ?: book, output)
            }
            androidx.core.content.FileProvider.getUriForFile(app, app.packageName + ".files", file) to
                if (kind == "png") "image/png" else "application/pdf"
        }) { shared ->
            pendingShare = shared
            operationMessage = null
        }
    }
    /** Capture the selection before asynchronous rendering; never alter the page or clipboard. */
    fun shareSelection() {
        val page = document.copy(strokes = selection.sorted().mapNotNull { document.strokes.getOrNull(it) })
        if (page.strokes.isEmpty()) return
        val app = getApplication<Application>()
        operation("Preparing selection...", {
            val folder = File(app.cacheDir, "shared").apply { mkdirs() }
            val file = File.createTempFile("selection-", ".png", folder)
            try {
                file.outputStream().use { NoteFiles.exportSelectionPng(page, it) }
                androidx.core.content.FileProvider.getUriForFile(app, app.packageName + ".files", file) to "image/png"
            } catch (error: Exception) {
                file.delete()
                throw error
            }
        }) { shared -> pendingShare = shared; operationMessage = null }
    }

    data class ScreenshotRequest(val page: NoteDocument, val region: ScreenshotRegion,
        val originalOutline: List<InkPoint>, val freeformRegion: ScreenshotRegion?, val rectangleRegion: ScreenshotRegion)
    data class ScreenshotPreview(val uri: Uri, val bitmap: android.graphics.Bitmap)
    var screenshotRequest by mutableStateOf<ScreenshotRequest?>(null)
        private set
    var screenshotPreview by mutableStateOf<ScreenshotPreview?>(null)
        private set
    var screenshotBackground by mutableStateOf(true)
        private set
    var screenshotRectangle by mutableStateOf(false)
        private set
    fun takeLassoScreenshot(outline: List<InkPoint>, screenScale: Float, rectangle: Boolean = false) =
        openScreenshot(outline, screenScale, rectangle)
    fun selectScreenshotRectangle(rectangle: Boolean) {
        val request = screenshotRequest ?: return
        if (operationBusy || screenshotRectangle == rectangle) return
        val region = (if (rectangle) request.rectangleRegion else request.freeformRegion) ?: return
        screenshotRectangle = rectangle
        screenshotRequest = request.copy(region = region)
        screenshotPreview = null
        renderScreenshot()
    }

    fun screenshotSelection(screenScale: Float) {
        val drawn = lassoArea?.takeIf {
            it.book == library.selectedId && it.page == notebook.current && it.selection == selection &&
                it.document.strokes === document.strokes && it.document.pageSize == document.pageSize
        }
        if (drawn != null) openScreenshot(drawn.outline, screenScale, drawn.rectangle)
        else selectionScreenshotOutline(document.strokes, selection, document.pageSize)?.let { openScreenshot(it, screenScale) }
    }
    private fun openScreenshot(outline: List<InkPoint>, screenScale: Float, rectangle: Boolean = false) {
        if (operationBusy) return
        val page = document
        runCatching {
            fun region(points: List<InkPoint>) = ScreenshotRegion.create(points, page.pageSize, screenScale)
            val rect = region(if (rectangle) selectionPolygon(outline, true) else screenshotOutline(outline, true))
            val freeform = if (rectangle) runCatching { region(outline) }.getOrNull() else region(outline)
            ScreenshotRequest(page, if (rectangle) rect else requireNotNull(freeform), outline.toList(), freeform, rect)
        }.onSuccess { request ->
            screenshotRequest = request
            screenshotRectangle = rectangle
            screenshotBackground = true
            screenshotPreview = null
            renderScreenshot()
        }.onFailure { operationMessage = it.message ?: "Could not capture screenshot" }
    }
    fun selectScreenshotBackground(enabled: Boolean) {
        if (operationBusy || screenshotBackground == enabled) return
        screenshotBackground = enabled
        screenshotPreview = null
        renderScreenshot()
    }
    private fun renderScreenshot() {
        val request = screenshotRequest ?: return
        val background = screenshotBackground
        val app = getApplication<Application>()
        operation("Rendering screenshot...", {
            val folder = File(app.cacheDir, "shared").apply { check(isDirectory || mkdirs()) }
            val file = File.createTempFile("screenshot-", ".png", folder)
            try {
                val preview = file.outputStream().use { NoteFiles.screenshot(request.page, request.region, background, it) }
                ScreenshotPreview(androidx.core.content.FileProvider.getUriForFile(app, app.packageName + ".files", file), preview)
            } catch (error: Exception) { file.delete(); throw error }
        }) { result ->
            if (screenshotRequest === request && screenshotBackground == background) screenshotPreview = result
            operationMessage = null
        }
    }
    fun closeScreenshot() { screenshotRequest = null; screenshotPreview = null; operationMessage = null }
    fun copyScreenshot() {
        val preview = screenshotPreview ?: return
        val request = screenshotRequest ?: return
        val app = getApplication<Application>()
        val clipboard = app.getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
        clipboard.setPrimaryClip(android.content.ClipData.newUri(app.contentResolver, "OpenNote screenshot", preview.uri))
        operation("Copying screenshot…", {
            NoteFiles.image(app, preview.uri, request.page.pageSize).copy(points = objectPoints(
                request.region.left, request.region.top, request.region.right, request.region.bottom))
        }) { ink ->
            this.clipboard = listOf(ink)
            clipboardPageSize = request.page.pageSize
            clipboardPreview?.copy(name = "Screenshot")?.let(::rememberClipboardElement)
            operationMessage = "Screenshot copied"
        }
    }
    fun shareScreenshot() {
        val preview = screenshotPreview ?: return
        pendingShare = preview.uri to "image/png"
        closeScreenshot()
    }

    // ---- Google Drive sync and sharing ----

    /** Sync is wanted (remembered); the access token itself is only kept in memory. */
    var cloudEnabled by mutableStateOf(preferences.getBoolean("cloud_sync", false))
        private set
    private var cloudToken: String? = null
    /** Set when the screen should ask Google for (usually silent) permission to use Drive. */
    var needsCloudAuthorization by mutableStateOf(cloudEnabled)
    internal var cloudAuthorizationInProgress by mutableStateOf(false)
    var cloudBusy by mutableStateOf(false)
        private set
    internal var cloudTransfer by mutableStateOf<DriveProgress?>(null)
        private set
    internal var cloudNotebookTransfer by mutableStateOf<NotebookTransferProgress?>(null)
        private set
    var cloudStatus by mutableStateOf(if (cloudEnabled) "Connecting to Google Drive…" else "Not connected")
        private set
    var lastCloudSync by mutableLongStateOf(preferences.getLong("cloud_last_sync", 0L))
        private set
    /** A link shared through Drive, shown with its QR code. */
    var sharedLink by mutableStateOf<SharedLink?>(null)
    private var pendingCloudShare: String? = null
    private var cloudSyncQueued = false
    private val syncLater = Runnable { cloudSyncQueued=false;startCloudSync(showProgress = true) }
    private var knownCloudFile: CloudFile? = null
    private var cloudBaseline: CloudSyncResult? = null
    @Volatile private var cloudCheckpointRequested: CloudSyncResult? = null
    private var cloudChunkCache = CloudChunkCache(File(application.cacheDir, "drive-media"))
    private val cloudBaselineFile = AtomicFile(File(application.filesDir,"cloud-baseline.oncb"))
    private fun readCloudBaseline() = synchronized(cloudCheckpointLock) {
        // openRead restores an interrupted write's backup; the checkpoint is then read lazily from its file.
        runCatching { cloudBaselineFile.openRead().close(); CloudBaselineCodec.read(cloudBaselineFile.baseFile) }.getOrNull()
    }
    /** Tests can exercise delayed/reordered network responses using isolated libraries. */
    internal var cloudStoreFactory: ((String, DesktopInbox) -> CloudLibraryStore)? = null
    private var desktopInbox = DesktopInbox()
    /** A Drive transfer is running; a foreground service keeps its connection alive meanwhile. */
    private var cloudRunning = false
        set(value) {
            if (field == value) return
            field = value
            CloudSyncService.setActive(getApplication<Application>(), value)
        }
    @Volatile private var cloudCleared = false
    @Volatile private var cloudSession = 0L
    private var cloudRetryCount by mutableIntStateOf(0)
    private var cloudNextPushAt = 0L
    private var cloudStorageFull by mutableStateOf(false)
    private var cloudRetryBlocked by mutableStateOf(false)
    /**
     * Several sync attempts in a row failed (for example while offline). Sync keeps retrying on its own, so this
     * only tints the sync icon; it never shows the banner.
     */
    val cloudNeedsAttention: Boolean
        get() = cloudEnabled && (cloudNeedsAction || cloudRetryCount >= CLOUD_ATTENTION_FAILURES)
    /**
     * Sync stopped and cannot continue without the user: Drive is full or a permanent failure blocked retries.
     * Only this shows the library banner, so a stalled sync is never silent but routine retries stay quiet.
     */
    val cloudNeedsAction: Boolean
        get() = cloudEnabled && (cloudStorageFull || cloudRetryBlocked)
    /** The most recent failed sync attempt (time and reason), kept for the sync dialog after retries overwrite the status. */
    var lastCloudProblem by mutableStateOf<Pair<Long, String>?>(null)
        private set
    var localSyncEnabled by mutableStateOf(preferences.getBoolean("local_sync",true))
        private set
    var localSyncStatus by mutableStateOf("Waiting for Wi-Fi live sync")
        private set
    var localSyncPeers by mutableIntStateOf(0)
        private set
    internal var localSyncRoundTripMs by mutableLongStateOf(0L)
        private set
    var needsLocalNetworkPermission by mutableStateOf(false)
    private var localPermissionDenied=false
    private var localNetwork: LocalNetworkSync?=null
    private var localCredentials: LocalSyncCredentials?=null
    private var localCachedBase: NotebookLibrary?=null
    private var localGeneration=0L
    private var localSetupRunning=false
    private var localRetryScheduled = false
    private val localRetry = Runnable {
        localRetryScheduled = false
        prepareLocalSync()
    }
    private val localKeyStore by lazy { ClaudeCredentialStore(getApplication(),"local-sync") }
    private val localDeviceId=preferences.getString("local_device_id",null)?.takeIf { it.matches(Regex("[0-9a-f]{32}")) }
        ?: UUID.randomUUID().toString().replace("-","").also { preferences.edit { putString("local_device_id",it) } }
    internal var localSyncTestCredentials: LocalSyncCredentials?=null
    internal var localSyncTestBase: NotebookLibrary?=null
    internal var localSyncTestAcknowledged: ((NotebookLibrary) -> Unit)? = null
    internal var localSyncTestWifi: (() -> Boolean)? = null

    fun selectLocalSync(enabled: Boolean) {
        localSyncEnabled=enabled;localPermissionDenied=false
        preferences.edit { putBoolean("local_sync",enabled) }
        if (enabled) prepareLocalSync() else { stopLocalSync();localSyncStatus="Wi-Fi live sync is off" }
    }
    fun onLocalNetworkPermission(granted: Boolean) {
        localPermissionDenied=!granted
        if (granted) prepareLocalSync() else localSyncStatus="Allow local network access for Wi-Fi live sync"
    }
    fun reconnectLocalSync() {
        if (!cloudEnabled || !localSyncEnabled) return
        localPermissionDenied = false
        stopLocalSync()
        prepareLocalSync()
    }
    fun requestLocalNetworkPermission() { localPermissionDenied=false;prepareLocalSync() }
    private fun stopLocalSync() {
        main.removeCallbacks(localRetry)
        localRetryScheduled = false
        localGeneration++;localNetwork?.close();localNetwork=null;localSyncPeers=0
        localSyncStatus=if(localSyncEnabled) "Wi-Fi live sync disconnected" else "Wi-Fi live sync is off"
    }
    private fun prepareLocalSync() {
        if (!ready || !appVisible || !cloudEnabled || !localSyncEnabled || cloudCleared || localRetryScheduled || durableRevision != revision) return
        if (cloudStoreFactory!=null && localSyncTestCredentials==null) return
        if (android.os.Build.VERSION.SDK_INT>=37 && androidx.core.content.ContextCompat.checkSelfPermission(
                getApplication(),"android.permission.ACCESS_LOCAL_NETWORK")!=android.content.pm.PackageManager.PERMISSION_GRANTED) {
            localSyncStatus="Allow local network access for Wi-Fi live sync"
            if (!localPermissionDenied) { needsLocalNetworkPermission=true }
            return
        }
        localSyncTestCredentials?.let { localCredentials=it;localCachedBase=localSyncTestBase }
        val credentials=localCredentials
        if (credentials!=null) {
            val base=localSyncTestBase ?: cloudBaseline?.takeIf { it.file.id==credentials.libraryId }?.library ?: localCachedBase
            if (localNetwork!=null || base==null) return
            val generation=++localGeneration
            localSyncStatus="Looking for your other tablet on Wi-Fi…"
            val service=LocalNetworkSync(getApplication(),credentials,localDeviceId,base,library,
                onPatch={ patch,done -> main.post {
                    if (generation!=localGeneration || cloudCleared || !appVisible || !localSyncEnabled || !cloudEnabled) done(false)
                    else applyLocalSyncPatch(patch) { saved -> done(saved && generation == localGeneration) }
                } },
                onPeers={ count -> main.post { if (generation==localGeneration) {
                    localSyncPeers=count;localSyncStatus=if(count>0) "Live on Wi-Fi · $count tablet(s) connected" else "Looking for your other tablet on Wi-Fi…"
                } } }, onError = { reason -> main.post {
                    if (generation == localGeneration) {
                        stopLocalSync()
                        localSyncStatus = reason
                        localRetryScheduled = true
                        main.postDelayed(localRetry, LOCAL_RETRY_MS)
                    }
                } },
                onAcknowledged={ snapshot, millis -> main.post {
                    if (generation == localGeneration) {
                        localSyncRoundTripMs = millis
                        localSyncTestAcknowledged?.invoke(snapshot)
                    }
                } }, wifiAvailable = localSyncTestWifi, onTransferStatus = { progress -> main.post {
                    if (generation == localGeneration) localSyncStatus = progress ?: if (localSyncPeers > 0)
                        "Live on Wi-Fi · $localSyncPeers tablet(s) connected" else "Looking for your other tablet on Wi-Fi…"
                } })
            localNetwork=service;service.start()
        } else if (!localSetupRunning && cloudStoreFactory==null) {
            localSetupRunning=true;val session=cloudSession
            localSetup.execute {
                val cached=runCatching { LocalSyncCredentials.read(localKeyStore.read()) }.getOrNull()
                val baseline=readCloudBaseline()
                main.post {
                    localSetupRunning=false
                    if (cloudCleared || !cloudEnabled) return@post
                    // Authorization can replace the session while cached setup is reading disk.
                    // Discard that result, but start the new session instead of waiting for Drive.
                    if (session!=cloudSession) { prepareLocalSync();return@post }
                    if(cached!=null && baseline?.file?.id==cached.libraryId) {
                        localCredentials=cached;localCachedBase=baseline.library;prepareLocalSync()
                    }
                    knownCloudFile?.let(::ensureLocalCredentials)
                }
            }
        }
    }

    private fun mergeLatestLibrary(valid: () -> Boolean, merge: (NotebookLibrary) -> NotebookLibrary,
        done: (Result<NotebookLibrary>) -> Unit) {
        if (!valid()) {
            done(Result.failure(java.util.concurrent.CancellationException()))
            return
        }
        val snapshot = library
        val split = splitBookId
        syncMergeExecutor.execute {
            val result = runCatching {
                val merged = merge(snapshot)
                val visible = setOfNotNull(merged.selectedId, split)
                if (merged.books.none { it.id in visible && !it.loaded }) merged
                else merged.copy(books = merged.books.map { book ->
                    if (book.id in visible && !book.loaded) book.copy(notebook = book.notebook.loaded()) else book
                })
            }
            main.post {
                if (!valid()) done(Result.failure(java.util.concurrent.CancellationException()))
                else if (snapshot !== library || split != splitBookId) mergeLatestLibrary(valid, merge, done)
                else done(result)
            }
        }
    }

    internal fun applyLocalSyncPatch(patch: LocalSyncPatch, done: (Boolean) -> Unit) {
        val generation = localGeneration
        mergeLatestLibrary({ generation == localGeneration && !cloudCleared }, patch::applyTo) { result ->
            result.onSuccess { incoming ->
                if (incoming !== library) applyCloudLibrary(incoming, syncToCloud = true, onSaved = done)
                // A retry can already match memory after a failed write. It still needs a durable copy.
                else if (durableRevision != revision) save(syncToCloud = false, onSaved = done)
                else done(true)
            }.onFailure {
                if (it !is java.util.concurrent.CancellationException)
                    localSyncStatus = "Local sync paused: ${it.message ?: "could not merge"}"
                done(false)
            }
        }
    }
    private fun ensureLocalCredentials(file: CloudFile) {
        if (cloudStoreFactory!=null || !cloudEnabled || !localSyncEnabled || cloudCleared) return
        if (localCredentials?.libraryId==file.id) { prepareLocalSync();return }
        if (localSetupRunning) return
        val token=cloudToken ?: return
        stopLocalSync();localCredentials=null;localSetupRunning=true
        localSyncStatus="Preparing private Wi-Fi live sync…"
        val session=cloudSession
        localSetup.execute {
            val result=runCatching { DriveClient(token).localSyncCredentials(file.id).also { runCatching { localKeyStore.write(it.stored()) } } }
            main.post {
                localSetupRunning=false
                if (cloudCleared || !cloudEnabled) return@post
                if (session!=cloudSession) { prepareLocalSync();return@post }
                result.onSuccess { localCredentials=it;localCachedBase=cloudBaseline?.library;prepareLocalSync() }
                    .onFailure { localSyncStatus="Wi-Fi live sync setup will retry when Drive reconnects" }
            }
        }
    }
    private val pullLater = object : Runnable {
        override fun run() {
            if (!cloudEnabled || !appVisible) return
            if (cloudRetryCount == 0) startCloudSync(showProgress = false)
            main.postDelayed(this, CLOUD_POLL_INTERVAL_MS)
        }
    }
    private var appVisible = false
    /** Local changes are waiting for the delayed upload. */
    private var syncPending = false
    /** The app came to the screen: fetch what other devices changed meanwhile and keep doing so. */
    fun onAppForeground() {
        appVisible = true
        prepareLocalSync()
        if (!cloudEnabled) return
        if (cloudToken == null) { needsCloudAuthorization = true; return }
        startCloudSync(showProgress = syncPending)
        scheduleCloudPoll()
    }
    /** The app left the screen: send pending changes now instead of waiting. */
    fun onAppBackground() {
        appVisible = false
        stopLocalSync()
        narratorInstance?.pause()
        readerInstance?.pause()
        main.removeCallbacks(pullLater)
        if (syncPending) startCloudSync(showProgress = true)
    }
    private val deletedIds: Set<String> get() = preferences.getStringSet("cloud_deleted", emptySet()).orEmpty()
    private fun rememberDeleted(id: String) = preferences.edit { putStringSet("cloud_deleted", (deletedIds + id).toSet()) }

    var showCloudDialog by mutableStateOf(false)
    fun connectCloud() { needsCloudAuthorization = true; cloudStatus = "Connecting to Google Drive…" }
    fun disconnectCloud() {
        cloudAuthorizationInProgress=false;needsCloudAuthorization=false
        cloudEnabled = false
        cloudToken = null
        syncPending = false
        resetCloudSession()
        localCredentials=null;localCachedBase=null
        if (cloudStoreFactory==null) localSetup.execute { runCatching { localKeyStore.write("") } }
        main.removeCallbacks(pullLater)
        preferences.edit { putBoolean("cloud_sync", false); remove("cloud_book_baselines") }
        cloudStatus = "Not connected"
    }
    fun onCloudAuthorized(token: String) {
        cloudAuthorizationInProgress=false
        resetCloudSession()
        cloudToken = token
        cloudEnabled = true
        preferences.edit { putBoolean("cloud_sync", true) }
        pendingCloudShare?.let { pendingCloudShare = null; shareLink(it) }
        syncNow()
        prepareLocalSync()
        scheduleCloudPoll()
    }
    fun onCloudAuthorizationFailed(message: String?) {
        cloudAuthorizationInProgress=false
        cloudStatus = "Google Drive is not connected: ${message ?: "permission was not given"}"
        pendingCloudShare = null
    }
    private fun scheduleCloudSync() {
        if (!cloudEnabled) return
        if (cloudRetryBlocked) { cloudRetryBlocked = false; cloudRetryCount = 0 }
        syncPending = true
        if (!cloudRunning && !cloudStorageFull && cloudRetryCount == 0 && cloudToken != null) {
            cloudStatus = "Changes waiting to sync…"
        }
        queueCloudSync(if (appVisible) PUSH_DELAY_MS else 0L)
    }

    private fun queueCloudSync(delay: Long) {
        if (cloudCleared || cloudRunning || cloudStorageFull || cloudRetryBlocked || cloudToken == null) return
        // Batch from the FIRST pending edit. New strokes must not postpone the upload forever.
        if (cloudSyncQueued && delay > 0L) return
        main.removeCallbacks(syncLater)
        cloudSyncQueued=true
        main.postDelayed(syncLater, delay)
    }

    private fun scheduleCloudPoll() {
        main.removeCallbacks(pullLater)
        if (appVisible) main.postDelayed(pullLater, CLOUD_POLL_INTERVAL_MS)
    }

    private fun resetCloudSession() {
        cloudSession++
        stopLocalSync()
        knownCloudFile = null
        cloudBaseline = null
        cloudCheckpointRequested = null
        cloudChunkCache = CloudChunkCache(File(getApplication<Application>().cacheDir, "drive-media"))
        desktopInbox = DesktopInbox()
        cloudRunning = false
        cloudBusy = false
        cloudTransfer = null
        cloudNotebookTransfer = null
        cloudRetryCount = 0
        cloudNextPushAt = 0L
        cloudStorageFull = false
        cloudRetryBlocked = false
        main.removeCallbacks(syncLater)
        cloudSyncQueued=false
    }

    private fun cloudFailure(error: Throwable) {
        if (error is IllegalArgumentException) android.util.Log.w("OpenNoteSync", "Retryable sync validation failure", error)
        if (error is DriveAuthException) {
            cloudToken = null
            if (appVisible) needsCloudAuthorization = true
        }
        cloudStatus = "Sync failed: ${error.message ?: "network error"}"
    }

    /** Checks Drive immediately, joining a sync that is already running. */
    fun syncNow() {
        cloudRetryBlocked = false
        cloudRetryCount = 0
        if (cloudToken == null) { connectCloud(); return }
        cloudStorageFull = false
        cloudNextPushAt = 0L
        if (ready && failed && durableRevision != revision) retry()
        startCloudSync(showProgress = true)
    }

    private fun startCloudSync(showProgress: Boolean) {
        if (!ready || !cloudEnabled || cloudCleared || cloudStorageFull || cloudRetryBlocked) return
        val token = cloudToken ?: return
        if (cloudRunning) {
            if (showProgress) {
                cloudBusy = true
                cloudStatus = "Syncing…"
            }
            return
        }
        // A large import must reach the atomic local index before any network work can publish it.
        if (durableRevision != revision) {
            if (showProgress) cloudStatus = if (failed) "Sync paused: local notes could not be saved."
                else "Waiting for local notes to save…"
            if (!failed) queueCloudSync(PUSH_DELAY_MS)
            return
        }
        if (syncPending && appVisible) {
            val pause=cloudNextPushAt-android.os.SystemClock.uptimeMillis()
            if (pause > 0L) { queueCloudSync(pause);return }
        }
        if (showProgress) {
            cloudBusy = true
            cloudStatus = "Syncing…"
        }
        main.removeCallbacks(syncLater)
        cloudSyncQueued=false
        val localChanged = syncPending
        syncPending = false
        cloudRunning = true
        val localSnapshot = library
        val known = knownCloudFile
        val baselineSnapshot = cloudBaseline
        val tombstones = deletedIds.toSet()
        val session = cloudSession
        val inbox = desktopInbox
        val chunkCache = cloudChunkCache
        cloudExecutor.execute {
            val connected = { session == cloudSession && !cloudCleared }
            if (!connected()) return@execute
            val drive = runCatching {
                chunkCache.installed = localSnapshot
                if (getApplication<Application>().applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE != 0) {
                    chunkCache.onPrepareMetrics = { android.util.Log.d("OpenNoteSyncMemory", it.toString()) }
                }
                cloudStoreFactory?.invoke(token, inbox) ?: DriveClient(token, inbox, chunkCache = chunkCache, connected = connected).apply {
                    onLibraryProgress = { progress ->
                        main.post {
                            if (connected()) {
                                if (cloudTransfer?.transfer != progress.transfer) cloudNotebookTransfer = null
                                cloudTransfer = progress
                            }
                        }
                    }
                    onNotebookProgress = { transfer, progress ->
                        main.post {
                            if (connected() && cloudTransfer?.transfer == transfer) cloudNotebookTransfer = progress
                        }
                    }
                }
            }
            val result = runCatching {
                val baseline=baselineSnapshot ?: readCloudBaseline()
                syncCloudLibrary(drive.getOrThrow(), localSnapshot, tombstones, baseline,
                    onRemote={ observed -> main.post {
                        if (session != cloudSession || cloudCleared) return@post
                        // The first connection has no common ancestor yet: its full reconciliation
                        // must finish before applying intermediate data over unpublished local ink.
                        val common=baseline?.takeIf { it.file.id == observed.file.id } ?: return@post
                        var needsPush = false
                        mergeLatestLibrary({ connected() && cloudBaseline?.file?.let {
                            it.id != observed.file.id || it.version <= observed.file.version
                        } != false }, { current ->
                            reconcileCloudLibrary(current, observed.library, common.library, tombstones).also {
                                needsPush = !it.sameCloudContent(observed.library)
                            }
                        }) { merged ->
                            merged.onSuccess { incoming ->
                                if (incoming !== library) {
                                    applyCloudLibrary(incoming)
                                    syncPending = needsPush
                                }
                                cloudBaseline = observed
                            }
                        }
                    } }, connected=connected)
            }
            main.post {
                if (session != cloudSession || cloudCleared) return@post
                cloudTransfer = null
                cloudNotebookTransfer = null
                result.onSuccess { copy ->
                    val announce = localChanged || copy.file != known || cloudRetryCount != 0
                    cloudRetryCount = 0
                    mergeLatestLibrary(connected, { current ->
                        if (current === localSnapshot) copy.library
                        else reconcileCloudLibrary(current, copy.library, localSnapshot, tombstones)
                    }) { merged ->
                        val next = merged.getOrElse { error ->
                            if (!connected()) return@mergeLatestLibrary
                            cloudRunning = false
                            cloudBusy = false
                            syncPending = true
                            cloudFailure(error)
                            return@mergeLatestLibrary
                        }
                        // Advance the checkpoint only after the incoming changes reach disk.
                        val finish = { saved: Boolean ->
                            finishCloudSync(session, copy, known, announce, localChanged, saved)
                        }
                        when {
                            next !== library -> {
                                cloudBusy = true
                                cloudStatus = "Saving changes from Google Drive…"
                                applyCloudLibrary(next, onSaved = finish)
                            }
                            durableRevision != revision -> save(syncToCloud = false, onSaved = finish)
                            else -> finish(true)
                        }
                    }
                }.onFailure { error ->
                    cloudRunning = false
                    cloudBusy = false
                    syncPending = syncPending || localChanged
                    android.util.Log.w("OpenNoteSync", "Sync attempt failed", error)
                    lastCloudProblem = System.currentTimeMillis() to when (error) {
                        is CloudVersionChanged -> "Another device changed Google Drive during this sync"
                        is DriveStorageFull -> "Google Drive storage is full"
                        else -> error.message?.takeIf { it.isNotBlank() }?.take(300) ?: error.javaClass.simpleName
                    }
                    val permanent = permanentCloudFailure(error)
                    if (permanent != null && library === localSnapshot) {
                        cloudRetryBlocked = true
                        cloudRetryCount = 0
                        main.removeCallbacks(syncLater)
                        cloudSyncQueued = false
                        cloudStatus = permanent
                        return@onFailure
                    }
                    if (error is DriveStorageFull) {
                        cloudStorageFull = true
                        cloudStatus = "Google Drive storage is full. Free up space, then tap Sync now."
                        return@onFailure
                    }
                    if (error is CloudVersionChanged) {
                        knownCloudFile = null
                        cloudStatus = "Drive changed during sync. Retrying…"
                    } else cloudFailure(error)
                    val retries = cloudRetryCount
                    cloudRetryCount = (retries + 1).coerceAtMost(5)
                    if (appVisible || syncPending && retries < 3) {
                        val baseDelay = if (error is CloudVersionChanged) 500L else PUSH_DELAY_MS
                        queueCloudSync((baseDelay shl retries).coerceAtMost(30_000L))
                    }
                }
            }
            val client = drive.getOrNull() as? DriveClient
            result.getOrNull()?.let { synced ->
                if (client != null && connected()) runCatching { client.publishDesktopPreview(synced.library, connected) }
                if (client != null && connected()) maintainCloudObjects(client, synced.library)
            }
        }
    }

    /** Drive upkeep on the cloud worker at most every [CLOUD_MAINTENANCE_INTERVAL_MS]; a failure waits for the next sync. */
    private fun maintainCloudObjects(client: DriveClient, library: NotebookLibrary) {
        val now = System.currentTimeMillis()
        val last = preferences.getLong("cloud_maintenance", 0L)
        if (now - last in 0 until CLOUD_MAINTENANCE_INTERVAL_MS) return
        runCatching { client.maintainCloudObjects(library) }
            .onSuccess { trashed ->
                // Not run: this session has not read or published the live root yet.
                if (trashed == null) return@onSuccess
                preferences.edit { putLong("cloud_maintenance", now) }
                if (trashed > 0) android.util.Log.i("OpenNoteSync", "Moved $trashed unused sync objects to the Drive trash")
            }
            .onFailure { android.util.Log.w("OpenNoteSync", "Drive upkeep failed; it runs again after the next sync", it) }
    }

    private fun finishCloudSync(
        session: Long, copy: CloudSyncResult, known: CloudFile?, announce: Boolean, localChanged: Boolean, saved: Boolean
    ) {
        if (session != cloudSession || cloudCleared) return
        if (saved) {
            val snapshot = library
            syncMergeExecutor.execute {
                val comparison = runCatching { snapshot.sameCloudContent(copy.library) }
                main.post {
                    if (session != cloudSession || cloudCleared) return@post
                    completeCloudSync(session, copy, known, announce, localChanged, true,
                        library === snapshot && comparison.getOrDefault(false))
                }
            }
        } else completeCloudSync(session, copy, known, announce, localChanged, false, false)
    }

    private fun completeCloudSync(session: Long, copy: CloudSyncResult, known: CloudFile?, announce: Boolean,
        localChanged: Boolean, saved: Boolean, sameContent: Boolean) {
        val wasBusy = cloudBusy
        cloudRunning = false
        cloudBusy = false
        if (!saved) {
            syncPending = true
            cloudStatus = "Sync paused: local notes could not be saved."
            if (!failed) queueCloudSync(if (appVisible) PUSH_DELAY_MS else 0L)
            return
        }
        if (known != copy.file) {
            cloudCheckpointRequested = copy
            cloudCheckpointExecutor.execute {
                // A large merge checkpoint must never hold up local saves and Wi-Fi publication.
                // When Drive advances faster than storage, write only the newest waiting checkpoint.
                synchronized(cloudCheckpointLock) {
                    if (session == cloudSession && cloudCheckpointRequested === copy) {
                        var output: java.io.FileOutputStream? = null
                        try {
                            output = cloudBaselineFile.startWrite()
                            CloudBaselineCodec.write(copy, output)
                            cloudBaselineFile.finishWrite(output)
                        } catch (error: Exception) {
                            // Sync continues; after a restart an older checkpoint only means more conflict copies.
                            android.util.Log.w("OpenNoteSync", "Could not save the cloud checkpoint", error)
                            output?.let(cloudBaselineFile::failWrite)
                        }
                    }
                }
            }
        }
        cloudBaseline = copy
        knownCloudFile = copy.file
        ensureLocalCredentials(copy.file)
        syncPending = !sameContent
        // Give a slower peer a chance to finish its conditional upload between batches.
        if (localChanged) cloudNextPushAt = android.os.SystemClock.uptimeMillis() + PULL_INTERVAL_MS
        if (syncPending) {
            cloudStatus = "Changes waiting to sync…"
            queueCloudSync(if (appVisible) PUSH_DELAY_MS else 0L)
        } else if (announce || wasBusy) {
            lastCloudSync = System.currentTimeMillis()
            preferences.edit { putLong("cloud_last_sync", lastCloudSync) }
            cloudStatus = "Synced with Google Drive"
        }
    }

    private fun applyCloudLibrary(merged: NotebookLibrary, syncToCloud: Boolean = false, onSaved: ((Boolean) -> Unit)? = null) {
        val keepOpen = library.selectedId
        val previous = library.books.associateBy { it.id }
        val current = merged.books.associateBy { it.id }
        val changed = previous.keys.filter { previous[it] !== current[it] }
        val oldPage = library.selected?.takeIf { it.loaded }?.notebook?.page
        val nextPage = merged.selected?.notebook?.page
        val selected = if (keepOpen != merged.selectedId || oldPage == null || nextPage == null ||
            merged.selected?.let(merged::isNotebookTrashed) == true) emptySet()
        else if (selection.isEmpty() || oldPage.strokes === nextPage.strokes) selection
        else {
            var from = 0
            buildSet {
                nextPage.strokes.forEachIndexed { index, ink ->
                    if (oldPage.strokes.getOrNull(from) == ink) {
                        if (from in selection) add(index)
                        from++
                    }
                }
                if (from != oldPage.strokes.size) clear()
            }
        }
        library = merged
        changed.forEach { id ->
            val before = previous[id]?.notebook
            val after = current[id]?.notebook
            fun compatible(step: Step, undo: Boolean) = step is Step.Page && before != null && after != null &&
                before.pages.size == after.pages.size && before.pages.getOrNull(step.index)?.let { old ->
                    val page = after.pages[step.index]
                    if (page === old) true else if (undo)
                        page.undo.isNotEmpty() && page.undo.size == old.undo.size
                    else page.redo.isNotEmpty() && page.redo.size == old.redo.size
                } == true
            undoSteps[id]?.retainAll { compatible(it, true) }
            redoSteps[id]?.retainAll { compatible(it, false) }
        }
        historyVersion++
        if (keepOpen != merged.selectedId || merged.selected?.let(merged::isNotebookTrashed) == true) showingLibrary = true
        selection = selected
        save(syncToCloud, onSaved)
    }

    /** Uploads the notebook (or this page) as a PDF to Drive and shows a view link with a QR code. */
    fun shareLink(kind: String = "pdf") {
        val token = cloudToken ?: run { pendingCloudShare = kind; connectCloud(); return }
        val book = notebook
        val name = (library.selected?.name ?: "OpenNote").replace(Regex("[^\\p{L}\\p{N} _-]"), "_").ifBlank { "OpenNote" }
        operation("Uploading to Google Drive...", {
            val bytes = java.io.ByteArrayOutputStream().also { output ->
                if (kind == "page") NoteFiles.exportPdf(Notebook(listOf(book.page)), output) else NoteFiles.exportPdf(book, output)
            }.toByteArray()
            val drive = DriveClient(token)
            val title = if (kind == "page") "$name - page ${book.current + 1}" else name
            val id = drive.create("$title.pdf", "application/pdf", drive.folder(), bytes)
            SharedLink(id, title, drive.shareWithLink(id), true)
        }) { link ->
            sharedLink = link
            operationMessage = null
        }
    }

    /** "Share with everyone" in the share window: lets anyone with the link view it, or nobody but you. */
    fun setLinkSharing(on: Boolean) {
        val link = sharedLink ?: return
        val token = cloudToken ?: run { connectCloud(); return }
        sharedLink = link.copy(public = on, updating = true)
        network.execute {
            val result = runCatching { DriveClient(token).setLinkSharing(link.fileId, on) }
            main.post {
                if (sharedLink?.fileId != link.fileId) return@post
                result.onSuccess { sharedLink = link.copy(public = on, updating = false) }.onFailure {
                    sharedLink = link.copy(updating = false)
                    cloudFailure(it)
                    showMessage("Could not change sharing: ${it.message ?: "network error"}")
                }
            }
        }
    }

    fun restoreFile(uri: Uri) {
        val snapshot = library
        operation("Reading backup...", {
            val app = getApplication<Application>()
            val prepared = requireNotNull(app.contentResolver.openInputStream(uri)).use {
                NotebookBackups.prepare(it, File(app.filesDir, "videos"))
            }
            try {
                snapshot.merge(prepared.library) // Check capacity before installing any media.
                prepared.install()
                prepared
            } catch (error: Throwable) { prepared.close(); throw error }
        }) { prepared ->
            operationBusy = true
            operationMessage = "Restoring backup…"
            mergeLatestLibrary({ !cloudCleared }, { current -> current.merge(prepared.library) }) { result ->
                operationBusy = false
                prepared.use {
                    result.onSuccess { merged ->
                        library = merged
                        it.accept()
                        forgetHistory(); showingLibrary = true; selection = emptySet(); save()
                        operationMessage = "Completed"
                    }.onFailure { operationMessage = it.message ?: "Could not restore the backup" }
                }
            }
        }
    }

    companion object {
        /** Actions kept per notebook for Undo. */
        private const val MAX_HISTORY = 300
        /** Pages are read for search this long after the last change. */
        private const val INDEX_DELAY_MS = 45_000L
        // Reading pages for search runs on its own thread, behind everything else.
        private val indexer = Executors.newSingleThreadExecutor { Thread(it, "search-index").apply { priority = Thread.MIN_PRIORITY } }
        /** "Write by hand" turns writing into text after the pen rests this long. */
        private const val WRITING_PAUSE_MS = 1_200L
        // Handwriting recognition (and its one-time model download) never holds up saving.
        private val recognition = Executors.newSingleThreadExecutor()
        /** How often the open app asks Drive whether another device changed something. */
        private const val PULL_INTERVAL_MS = 2_000L
        /** How often an open app asks Drive for changes. Tablets on the same Wi-Fi exchange edits directly. */
        private const val CLOUD_POLL_INTERVAL_MS = 10_000L
        private const val CLOUD_MAINTENANCE_INTERVAL_MS = 12L * 60 * 60 * 1000
        private const val LOCAL_RETRY_MS = 3_000L
        /** Fixed batch window from the first edit, including while the pen keeps moving. */
        private const val PUSH_DELAY_MS = 600L
        private const val CLOUD_ATTENTION_FAILURES = 3
        // Drive requests may wait on the network while local writes keep running.
        private val cloudExecutor = Executors.newSingleThreadExecutor()
        private val cloudCheckpointLock = Any()
        private val cloudCheckpointExecutor = Executors.newSingleThreadExecutor {
            Thread(it, "cloud-checkpoint").apply { priority = Thread.MIN_PRIORITY }
        }
        private val syncMergeExecutor = Executors.newSingleThreadExecutor()
        private val localSetup = Executors.newSingleThreadExecutor()
        private val imageExecutor = Executors.newSingleThreadExecutor()
        private val pdfImportExecutor = Executors.newSingleThreadExecutor()
        // One queue across activity/view-model instances: a new load cannot overtake a pending save.
        // Writes survive activity destruction and never block drawing on the UI thread.
        private val disk = Executors.newSingleThreadExecutor()
        private val recoveryExecutor = Executors.newSingleThreadExecutor {
            Thread(it, "recovery-points").apply { priority = Thread.MIN_PRIORITY }
        }
        // Claude and other slow web requests: never queued behind (or in front of) note saves.
        private val network = Executors.newSingleThreadExecutor()
        // One store per folder, shared by view-model instances, so its record of written pages stays valid.
        private val stores = HashMap<String, LibraryStore>()
        private fun storeFor(directory: File) = synchronized(stores) {
            stores.getOrPut(directory.absolutePath) { LibraryStore(directory) }
        }
    }
}

/** A Drive file shared from the share window; [public] means anyone with the link can view it. */
data class SharedLink(val fileId: String, val title: String, val url: String, val public: Boolean, val updating: Boolean = false)
