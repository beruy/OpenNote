package com.opennote.app.reader.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Surface
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import com.opennote.app.reader.article.Box as RegionBox
import com.opennote.app.reader.article.PageAnalysis
import com.opennote.app.reader.article.PageRegion
import com.opennote.app.reader.article.RegionKind
import com.opennote.app.reader.speech.References
import com.opennote.app.reader.speech.SpeechUnit
import com.opennote.app.reader.speech.SpeechUnits
import com.opennote.app.reader.speech.TextAlignment
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.opennote.app.reader.core.BookEntry
import com.opennote.app.reader.core.Bookmark
import com.opennote.app.reader.core.Bookmarks
import com.opennote.app.reader.core.Strings
import com.opennote.app.reader.platform.OutlineItem
import com.opennote.app.reader.platform.PageSize
import com.opennote.app.reader.platform.PdfDoc
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.ceil
import kotlin.math.sqrt

private const val MAX_RENDER_PIXELS = 12_000_000
private const val MIN_ZOOM = 1f
private const val MAX_ZOOM = 4f

private val invertColors = ColorFilter.colorMatrix(
    ColorMatrix(
        floatArrayOf(
            -1f, 0f, 0f, 0f, 255f,
            0f, -1f, 0f, 0f, 255f,
            0f, 0f, -1f, 0f, 255f,
            0f, 0f, 0f, 1f, 0f,
        ),
    ),
)

/** Saved PDF position: "page:fraction of the page scrolled past". */
private fun parsePdfPosition(value: String): Pair<Int, Float> {
    val parts = value.split(':')
    return (parts.getOrNull(0)?.toIntOrNull() ?: 0) to (parts.getOrNull(1)?.toFloatOrNull() ?: 0f)
}

private class OpenPdf(val doc: PdfDoc, val sizes: List<PageSize>) {
    var outline by mutableStateOf<List<OutlineItem>>(emptyList())
}

@Composable
fun PdfReaderScreen(state: AppState, book: BookEntry) {
    var pdf by remember(book.id) { mutableStateOf<OpenPdf?>(null) }
    val holder = remember(book.id) { arrayOfNulls<PdfDoc>(1) }

    LaunchedEffect(book.id) {
        try {
            val opened = withContext(Dispatchers.IO) {
                val doc = state.platform.openPdf(book.file)
                holder[0] = doc
                val sizes = (0 until doc.pageCount).map(doc::pageSize)
                OpenPdf(doc, sizes)
            }
            pdf = opened
            // The PDF's bookmarks are read in the background so the pages appear at once.
            val bookmarks = withContext(Dispatchers.IO) { runCatching { opened.doc.outline() }.getOrDefault(emptyList()) }
            if (bookmarks.isNotEmpty()) opened.outline = bookmarks
        } catch (e: Exception) {
            state.message = "${Strings.cannotOpen}: ${e.message ?: e::class.simpleName}"
            state.closeReader()
        }
    }
    DisposableEffect(book.id) {
        onDispose { holder[0]?.let { doc -> runCatching { doc.close() } } }
    }

    val opened = pdf
    if (opened == null) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
        return
    }
    PdfPages(state, book, opened)
}

@Composable
private fun PdfPages(state: AppState, book: BookEntry, pdf: OpenPdf) {
    val scope = rememberCoroutineScope()
    val count = pdf.sizes.size
    // The library has the latest place (the screen's entry can be older when the activity was recreated).
    val (savedPage, savedFraction) = remember(book.id) { parsePdfPosition(state.library.find(book.id)?.position ?: book.position) }
    val listState = rememberLazyListState(initialFirstVisibleItemIndex = savedPage.coerceIn(0, (count - 1).coerceAtLeast(0)))
    var zoom by remember { mutableFloatStateOf(1f) }
    var barsVisible by remember { mutableStateOf(true) }
    var showGoTo by remember { mutableStateOf(false) }
    var showOutline by remember { mutableStateOf(false) }
    val night = state.settings.pdfNight
    val horizontal = rememberScrollState()
    val focus = remember { FocusRequester() }
    val density = LocalDensity.current
    val insets = WindowInsets.safeDrawing.asPaddingValues()

    // The page being read: the one that fills most of the screen. (The first visible one can be
    // the previous page when only its last lines show at the top.)
    val currentPage by remember {
        derivedStateOf {
            val info = listState.layoutInfo
            info.visibleItemsInfo.maxByOrNull { item ->
                minOf(info.viewportEndOffset, item.offset + item.size) - maxOf(info.viewportStartOffset, item.offset)
            }?.index ?: listState.firstVisibleItemIndex
        }
    }
    // OpenNote opens this page of the notebook when the reader closes.
    LaunchedEffect(currentPage) { state.readerPage = currentPage }
    var explainMode by remember { mutableStateOf(false) }
    var selectMode by remember { mutableStateOf(false) }
    val analyses = remember { mutableStateMapOf<Int, PageAnalysis>() }
    val failedPages = remember { mutableStateMapOf<Int, String>() }
    var request by remember { mutableStateOf<ExplainRequest?>(null) }
    val reader = remember {
        ReadAloudController(state, scope, book.title).apply {
            // Remembers the sentence being read ("page:number:first words"), to continue there next time.
            onHeard = { unit, number -> state.bookmarks.setHeard(book.id, "${unit.block}:$number:${unit.text.take(40)}") }
        }
    }
    /** True while the next tap on a page chooses the sentence to read from. */
    var picking by remember { mutableStateOf(false) }
    LaunchedEffect(reader.active) { if (!reader.active) picking = false }
    var showBookmarks by remember { mutableStateOf(false) }
    var bookmarks by remember { mutableStateOf(state.bookmarks.of(book.id)) }
    /** The sentence being read aloud; highlighted on its page. */
    val heard = reader.current.takeIf { reader.active }
    // Keep the highlighted sentence on the screen.
    LaunchedEffect(heard) {
        val unit = heard ?: return@LaunchedEffect
        val boxes = analyses[unit.block]?.boxesFor(unit.start, unit.end).orEmpty()
        val info = listState.layoutInfo
        val item = info.visibleItemsInfo.firstOrNull { it.index == unit.block }
        if (item == null) {
            listState.animateScrollToItem(unit.block)
            return@LaunchedEffect
        }
        if (boxes.isEmpty()) return@LaunchedEffect
        val top = item.offset + boxes.minOf { it.top } * item.size
        val bottom = item.offset + boxes.maxOf { it.bottom } * item.size
        if (top < info.viewportStartOffset + 120 || bottom > info.viewportEndOffset - 160) {
            listState.animateScrollToItem(unit.block, (boxes.minOf { it.top } * item.size - info.viewportSize.height / 4).toInt().coerceAtLeast(0))
        }
    }
    DisposableEffect(book.id) { onDispose { reader.close() } }

    var aiFailureShown by remember { mutableStateOf(false) }
    // Page → whether the page before it ended inside a reference list (filled in as pages are read).
    val referencesBefore = remember(book.id) { HashMap<Int, Boolean>() }

    suspend fun analysisOf(page: Int): PageAnalysis? =
        analyses[page] ?: withContext(Dispatchers.IO) { runCatching { pdf.doc.analyze(page) }.getOrNull() }
            ?.also { analyses[page] = it }

    /** The page's text as it will be spoken: rewritten by Claude when chosen in the settings, else as extracted. */
    suspend fun textToRead(speech: String): String {
        if (!state.settings.aiSpeech || speech.isBlank()) return speech
        val pronunciations = state.pronunciations
        if (!state.spokenScript.isReady(speech, pronunciations)) state.message = Strings.aiSpeechPreparing
        return try {
            withContext(Dispatchers.IO) { state.spokenScript.prepare(speech, pronunciations) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // Offline or no key: read by the rules, and say so once.
            if (!aiFailureShown) {
                aiFailureShown = true
                state.message = "${Strings.aiSpeechFailed} ${e.message ?: e::class.simpleName}"
            }
            speech
        }
    }

    /** Has Claude prepare the next page while this one is read, so there is no wait between pages. */
    /**
     * The page's text for reading aloud, with any reference list blanked out (positions unchanged,
     * for highlighting). A list that runs on from the page before is known once that page was read.
     */
    suspend fun readableSpeech(page: Int, analysis: PageAnalysis): String {
        // Reading that starts here, perhaps in the middle of a reference list: look at the pages before.
        val inside = referencesBefore[page] ?: References.startsInside(page) { k -> analysisOf(k)?.speech }
        val (speech, endsInside) = References.blank(analysis.speech, inside)
        referencesBefore[page + 1] = endsInside
        return speech
    }

    fun prepareAhead(page: Int) {
        if (!state.settings.aiSpeech || page >= count) return
        val pronunciations = state.pronunciations
        scope.launch {
            val analysis = analysisOf(page) ?: return@launch
            val speech = readableSpeech(page, analysis)
            if (speech.isBlank()) return@launch
            withContext(Dispatchers.IO) { runCatching { state.spokenScript.prepare(speech, pronunciations) } }
        }
    }

    /** The sentence of [units] (on [page]) where reading aloud stopped last time, or 0. */
    fun resumeIndex(page: Int, units: List<SpeechUnit>): Int {
        val stopped = state.bookmarks.heard(book.id)?.split(':', limit = 3) ?: return 0
        if (stopped.size < 3 || stopped[0].toIntOrNull() != page) return 0
        return units.indexOfFirst { it.text.take(40) == stopped[2] }.takeIf { it >= 0 }
            ?: stopped[1].toIntOrNull()?.takeIf { it in units.indices } ?: 0
    }

    /**
     * The page's sentences. Their start and end point into the page's extracted text, so that the
     * sentence can be highlighted; for text rewritten by Claude they are found by matching words.
     */
    suspend fun unitsFor(page: Int, analysis: PageAnalysis): List<SpeechUnit> {
        val speech = readableSpeech(page, analysis)
        val text = if (speech.isBlank()) speech else textToRead(speech)
        val units = SpeechUnits.fromPage(page, text, state.normalizer(), state.speechChunkLength())
        if (text == speech) return units
        val alignment = withContext(Dispatchers.Default) { TextAlignment(text, speech) }
        return units.map { unit ->
            alignment.map(unit.start, unit.end)?.let { found -> unit.copy(start = found.first, end = found.last + 1) }
                ?: unit.copy(start = 0, end = 0)
        }
    }

    /**
     * Reads the page aloud from its text (equations and figure labels left out), then the next pages
     * without a pause between them. With [resume], reading continues from the sentence where it
     * stopped last time on that page; with [tap] (fractions of the page), from the sentence there or
     * the nearest one.
     */
    fun readFrom(page: Int, resume: Boolean = false, tap: Pair<Float, Float>? = null) {
        picking = false
        if (reader.playing) reader.pause()
        scope.launch {
            var p = page
            // Pages without anything to read (a long reference list) are passed over.
            while (p < count && p - page <= 10) {
                val analysis = analysisOf(p) ?: break
                val units = unitsFor(p, analysis)
                if (units.isNotEmpty()) {
                    // Scrolling waits for the screen; with the app in the background the reading must not.
                    val shown = p
                    if (listState.firstVisibleItemIndex != shown) scope.launch { listState.animateScrollToItem(shown) }
                    // The following pages join the same queue, so their first sentences are
                    // synthesized while this page is still being read.
                    var nextPage = p + 1
                    reader.more = more@{
                        while (nextPage < count) {
                            // The page counts as taken only once its sentences are ready: pausing
                            // cancels this halfway, and resuming must prepare the same page again.
                            val following = nextPage
                            val next = analysisOf(following) ?: return@more null
                            val nextUnits = unitsFor(following, next)
                            nextPage = following + 1
                            if (nextUnits.isNotEmpty()) {
                                prepareAhead(following + 1)
                                return@more nextUnits
                            }
                        }
                        null
                    }
                    reader.onFinished = null
                    val first = when {
                        p != page -> 0
                        tap != null -> {
                            val (x, y) = tap
                            units.indices.minByOrNull { i ->
                                analysis.boxesFor(units[i].start, units[i].end).minOfOrNull { box ->
                                    val dx = max(0f, max(box.left - x, x - box.right))
                                    val dy = max(0f, max(box.top - y, y - box.bottom))
                                    dx * dx + dy * dy
                                } ?: Float.MAX_VALUE
                            } ?: 0
                        }
                        resume -> resumeIndex(p, units)
                        else -> 0
                    }
                    reader.start(units, first)
                    prepareAhead(p + 1)
                    return@launch
                }
                p++
            }
            state.message = Strings.nothingToRead
        }
    }

    fun explain(index: Int, region: PageRegion) {
        selectMode = false
        val label = when (region.kind) {
            RegionKind.EQUATION -> Strings.equation(region.number)
            RegionKind.FIGURE -> Strings.figure(region.number)
            RegionKind.TABLE -> Strings.table(region.number)
            RegionKind.SELECTION -> Strings.selection
        } + " · ${Strings.page} ${index + 1}"
        val forPrompt = when (region.kind) {
            RegionKind.EQUATION -> "a displayed equation" + (region.number?.let { " (numbered ($it) in the paper)" } ?: "")
            RegionKind.FIGURE -> "Figure ${region.number ?: ""} together with its caption".replace("  ", " ")
            RegionKind.TABLE -> "Table ${region.number ?: ""} with its caption".replace("  ", " ")
            RegionKind.SELECTION -> "a region of the page selected by the reader"
        }
        request = ExplainRequest(
            label = label,
            kindForPrompt = forPrompt,
            documentTitle = book.title,
            location = "page ${index + 1}",
            loadImage = { pdf.doc.renderRegionPng(index, region.box, 1568) to "image/png" },
            loadContext = { (analyses[index] ?: pdf.doc.analyze(index))?.text.orEmpty() },
        )
    }

    // Restore the part of the page that was scrolled past, once the first layout is known.
    LaunchedEffect(Unit) {
        runCatching { focus.requestFocus() }
        if (savedFraction > 0f) {
            snapshotFlow { listState.layoutInfo.visibleItemsInfo.firstOrNull() }.filterNotNull().first().let { item ->
                listState.scrollToItem(item.index, (item.size * savedFraction).toInt())
            }
        }
    }
    // The latest position is kept at once; it is written to disk shortly after scrolling stops,
    // and always when the reader closes (so a quick jump-and-leave is not lost).
    val latest = remember { arrayOfNulls<Pair<String, Float>>(1) }
    fun currentPosition(): Pair<String, Float> {
        val index = listState.firstVisibleItemIndex
        val itemSize = listState.layoutInfo.visibleItemsInfo.firstOrNull { it.index == index }?.size ?: 0
        val fraction = if (itemSize > 0) (listState.firstVisibleItemScrollOffset.toFloat() / itemSize).coerceIn(0f, 0.999f) else 0f
        return "$index:$fraction" to ((index + fraction) / count.coerceAtLeast(1)).coerceIn(0f, 1f)
    }
    LaunchedEffect(listState) {
        snapshotFlow { listState.firstVisibleItemIndex to listState.firstVisibleItemScrollOffset }.collectLatest {
            latest[0] = currentPosition()
            delay(700)
            latest[0]?.let { (position, progress) -> state.savePosition(book.id, position, progress) }
        }
    }
    DisposableEffect(book.id) {
        onDispose { latest[0]?.let { (position, progress) -> state.savePosition(book.id, position, progress) } }
    }

    fun setZoom(value: Float) {
        zoom = value.coerceIn(MIN_ZOOM, MAX_ZOOM)
    }

    BoxWithConstraints(Modifier.fillMaxSize()) {
    val wide = maxWidth >= 900.dp
    Row(Modifier.fillMaxSize()) {
    BoxWithConstraints(
        Modifier.weight(1f).fillMaxHeight()
            .background(if (night) Color(0xFF101012) else Color(0xFFE4E4E8))
            .focusRequester(focus)
            .focusable()
            .readerKeys(
                onPage = { forward -> scope.launch { listState.pageBy(if (forward) 0.9f else -0.9f) } },
                onLine = { forward -> scope.launch { listState.pageBy(if (forward) 0.12f else -0.12f) } },
                onHomeEnd = { end -> scope.launch { listState.scrollToItem(if (end) count - 1 else 0) } },
                onZoom = { zoomIn -> setZoom(if (zoomIn) zoom * 1.25f else zoom / 1.25f) },
            ),
    ) {
        val viewport = maxWidth
        val pageWidth: Dp = (viewport - 16.dp) * zoom
        Box(
            Modifier.fillMaxSize()
                .pinchZoom { change -> setZoom(zoom * change) }
                .readerTaps(
                    onBack = { scope.launch { listState.pageBy(-0.9f) } },
                    onForward = { scope.launch { listState.pageBy(0.9f) } },
                    onToggleBars = { barsVisible = !barsVisible },
                    onDoubleTap = { setZoom(if (zoom > 1.05f) 1f else 2f) },
                )
                .horizontalScroll(horizontal, enabled = zoom > 1.01f),
        ) {
            LazyColumn(
                state = listState,
                userScrollEnabled = !selectMode,
                modifier = Modifier.width(pageWidth + 16.dp).fillMaxHeight(),
                contentPadding = PaddingValues(
                    top = insets.calculateTopPadding() + 8.dp,
                    bottom = insets.calculateBottomPadding() + 8.dp,
                ),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                items(count, key = { it }) { index ->
                    if (explainMode) {
                        LaunchedEffect(index) {
                            if (analyses[index] == null && index !in failedPages) {
                                val result = withContext(Dispatchers.IO) { runCatching { pdf.doc.analyze(index) } }
                                result.onSuccess { found -> if (found != null) analyses[index] = found }
                                result.onFailure { e ->
                                    e.printStackTrace()
                                    val reason = "${e::class.simpleName}: ${e.message ?: ""}".trimEnd(' ', ':')
                                    if (failedPages.isEmpty()) state.message = "${Strings.analysisFailed} $reason"
                                    failedPages[index] = reason
                                }
                            }
                        }
                    }
                    PdfPageView(
                        pdf.doc, index, pdf.sizes[index], pageWidth, night, density.density,
                        regions = if (explainMode) analyses[index]?.regions.orEmpty() else emptyList(),
                        analyzing = explainMode && analyses[index] == null && index !in failedPages,
                        selecting = selectMode,
                        onRegion = { region -> explain(index, region) },
                        highlight = heard?.takeIf { it.block == index && it.end > it.start }
                            ?.let { unit -> analyses[index]?.boxesFor(unit.start, unit.end) }.orEmpty(),
                        onTap = if (picking) { x, y -> readFrom(index, tap = x to y) } else null,
                    )
                }
            }
        }

        if (barsVisible) {
            Column(Modifier.align(Alignment.TopCenter).fillMaxWidth()) {
                ReaderTopBar(
                    title = book.title,
                    subtitle = Strings.pageOf(currentPage + 1, count) + if (zoom > 1.01f) " · ${(zoom * 100).toInt()}%" else "",
                    onBack = { state.closeReader() },
                ) {
                    val addToNotes = state.addToNotes
                    if (addToNotes != null && !book.id.startsWith(NOTEBOOK_ID_PREFIX)) {
                        TextButton(onClick = { addToNotes(book.file, book.title) }) { Text(Strings.addToNotes) }
                    }
                    if (pdf.outline.isNotEmpty()) {
                        IconButton(onClick = { showOutline = true }) { Icon(AppIcons.Contents, Strings.contents) }
                    }
                    val marked = bookmarks.any { parsePdfPosition(it.position).first == currentPage }
                    IconButton(onClick = { showBookmarks = true }) {
                        Icon(if (marked) AppIcons.Bookmark else AppIcons.BookmarkBorder, Strings.bookmarks,
                            tint = if (marked) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    IconButton(onClick = { if (reader.active) reader.stop() else readFrom(currentPage, resume = true) }) {
                        Icon(AppIcons.Speaker, Strings.readAloud,
                            tint = if (reader.active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    IconButton(onClick = {
                        explainMode = !explainMode
                        if (!explainMode) selectMode = false
                    }) {
                        Icon(AppIcons.Sparkle, Strings.explainMode,
                            tint = if (explainMode) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    IconButton(onClick = { setZoom(zoom / 1.25f) }) { Icon(AppIcons.Remove, Strings.zoomOut) }
                    IconButton(onClick = { setZoom(zoom * 1.25f) }) { Icon(AppIcons.Add, Strings.zoomIn) }
                    IconButton(onClick = { state.updateSettings { it.copy(pdfNight = !it.pdfNight) } }) {
                        Icon(AppIcons.Night, Strings.nightPdf)
                    }
                }
            }
            if (!reader.active) Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth()) {
                if (explainMode) {
                    ReaderBottomBar {
                        Icon(AppIcons.Sparkle, null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.primary)
                        Spacer(Modifier.width(10.dp))
                        Text(
                            when {
                                selectMode -> Strings.selectHint
                                currentPage in failedPages -> Strings.analysisFailed + " " + Strings.selectInstead
                                analyses[currentPage]?.regions?.isEmpty() == true -> Strings.nothingFound
                                analyses[currentPage] == null -> Strings.analyzing
                                else -> Strings.explainHint
                            },
                            Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium,
                        )
                        FilterChip(
                            selected = selectMode,
                            onClick = { selectMode = !selectMode },
                            label = { Text(Strings.selectByHand) },
                            leadingIcon = { Icon(AppIcons.Crop, null, Modifier.size(18.dp)) },
                        )
                    }
                } else ReaderBottomBar {
                    var sliderValue by remember(currentPage) { mutableFloatStateOf(currentPage.toFloat()) }
                    Slider(
                        value = sliderValue,
                        onValueChange = { sliderValue = it },
                        onValueChangeFinished = { scope.launch { listState.scrollToItem(sliderValue.toInt()) } },
                        valueRange = 0f..(count - 1).coerceAtLeast(1).toFloat(),
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(onClick = { showGoTo = true }) { Text(Strings.pageOf(sliderValue.toInt() + 1, count)) }
                }
            }
        }
        if (reader.active) {
            ReadAloudBar(reader, if (picking) Strings.tapToStart else reader.current?.text,
                Modifier.align(Alignment.BottomCenter).fillMaxWidth()) {
                var open by remember { mutableStateOf(false) }
                IconButton(onClick = { if (picking) picking = false else open = true }) {
                    Icon(AppIcons.Hand, if (picking) Strings.cancelStartFrom else Strings.startFrom,
                        tint = if (picking) MaterialTheme.colorScheme.primary else LocalContentColor.current)
                }
                DropdownMenu(open, { open = false }) {
                    val stopped = remember(open) {
                        state.bookmarks.heard(book.id)?.substringBefore(':')?.toIntOrNull()?.takeIf { open && it in 0 until count }
                    }
                    if (stopped != null) {
                        DropdownMenuItem(text = { Text(Strings.whereStopped(stopped + 1)) },
                            leadingIcon = { Icon(AppIcons.Bookmark, null) },
                            onClick = { open = false; readFrom(stopped, resume = true) })
                    }
                    DropdownMenuItem(text = { Text(Strings.topOfPage(currentPage + 1)) },
                        leadingIcon = { Icon(AppIcons.File, null) },
                        onClick = { open = false; readFrom(currentPage) })
                    DropdownMenuItem(text = { Text(Strings.beginningOfBook) },
                        leadingIcon = { Icon(AppIcons.Contents, null) },
                        onClick = { open = false; readFrom(0) })
                    DropdownMenuItem(text = { Text(Strings.tappedSentence) },
                        leadingIcon = { Icon(AppIcons.Hand, null) },
                        onClick = { open = false; reader.pause(); picking = true })
                }
            }
        }
    }
    val current = request
    if (current != null && wide) {
        ExplainPanel(state, current, Modifier.width(440.dp).fillMaxHeight()) { request = null }
    }
    }
    val current = request
    if (current != null && !wide) {
        ExplainPanel(state, current, Modifier.align(Alignment.BottomCenter).fillMaxWidth().fillMaxHeight(0.55f)) { request = null }
    }
    }

    if (showGoTo) {
        GoToPageDialog(count, onDismiss = { showGoTo = false }) { page ->
            showGoTo = false
            scope.launch { listState.scrollToItem(page) }
        }
    }
    if (showBookmarks) {
        val heardUnit = reader.current.takeIf { reader.active }
        BookmarksDialog(
            here = if (heardUnit != null) Bookmarks.snippet(heardUnit.text, 40) else "${Strings.page} ${currentPage + 1}",
            bookmarks = bookmarks,
            onAdd = {
                showBookmarks = false
                scope.launch {
                    // While reading aloud, the sentence being heard; otherwise the top of the screen.
                    val mark = if (heardUnit != null) {
                        val page = heardUnit.block
                        val pageUnits = reader.units.filter { it.block == page }
                        val fraction = (pageUnits.indexOf(heardUnit).toFloat() / pageUnits.size.coerceAtLeast(1)).coerceIn(0f, 0.9f)
                        Bookmark("$page:$fraction", "${Strings.page} ${page + 1}", Bookmarks.snippet(heardUnit.text), System.currentTimeMillis())
                    } else {
                        // The top of the screen, unless that is still the end of the previous page.
                        val top = currentPosition().first
                        val position = if (parsePdfPosition(top).first == currentPage) top else "$currentPage:0.0"
                        val (page, fraction) = parsePdfPosition(position)
                        val text = analysisOf(page)?.text.orEmpty()
                        val from = text.indexOf(' ', (text.length * fraction).toInt()).takeIf { fraction > 0.05f && it >= 0 } ?: 0
                        Bookmark(position, "${Strings.page} ${page + 1}", Bookmarks.snippet(text.substring(from)), System.currentTimeMillis())
                    }
                    state.bookmarks.add(book.id, mark)
                    bookmarks = state.bookmarks.of(book.id)
                    state.message = Strings.bookmarkAdded
                }
            },
            onOpen = { mark ->
                showBookmarks = false
                if (reader.active) reader.stop()
                val (page, fraction) = parsePdfPosition(mark.position)
                scope.launch {
                    val target = page.coerceIn(0, count - 1)
                    listState.scrollToItem(target)
                    val size = listState.layoutInfo.visibleItemsInfo.firstOrNull { it.index == target }?.size ?: 0
                    if (size > 0 && fraction > 0f) listState.scrollToItem(target, (size * fraction).toInt())
                }
            },
            onDelete = { mark ->
                state.bookmarks.remove(book.id, mark.createdAt)
                bookmarks = state.bookmarks.of(book.id)
            },
            onDismiss = { showBookmarks = false },
        )
    }
    if (showOutline) {
        AlertDialog(
            onDismissRequest = { showOutline = false },
            title = { Text(Strings.contents) },
            text = {
                LazyColumn {
                    items(pdf.outline) { item ->
                        Text(
                            item.title,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.fillMaxWidth()
                                .clickable {
                                    showOutline = false
                                    scope.launch { listState.scrollToItem(item.page.coerceIn(0, count - 1)) }
                                }
                                .padding(start = (item.depth * 16).dp, top = 10.dp, bottom = 10.dp),
                        )
                    }
                }
            },
            confirmButton = { TextButton(onClick = { showOutline = false }) { Text(Strings.ok) } },
        )
    }
}

/** Width in pixels to render a page at: rounded up to steps of 256 px and capped for memory. */
private fun renderWidth(widthPx: Float, size: PageSize): Int {
    var width = (ceil(widthPx / 256f) * 256f).toInt().coerceAtLeast(256)
    val height = width * size.aspect
    if (width * height > MAX_RENDER_PIXELS) width = sqrt(MAX_RENDER_PIXELS / size.aspect).toInt()
    return width.coerceAtMost(4096)
}

@Composable
private fun PdfPageView(
    doc: PdfDoc, index: Int, size: PageSize, width: Dp, night: Boolean, density: Float,
    regions: List<PageRegion>, analyzing: Boolean, selecting: Boolean, onRegion: (PageRegion) -> Unit,
    highlight: List<RegionBox> = emptyList(),
    onTap: ((Float, Float) -> Unit)? = null,
) {
    val tapped by rememberUpdatedState(onTap)
    val target = renderWidth(width.value * density, size)
    var bitmap by remember(index) { mutableStateOf<ImageBitmap?>(null) }
    LaunchedEffect(index, target) {
        // While pinching, wait until the zoom settles before rendering again.
        if (bitmap != null) delay(250)
        val rendered = withContext(Dispatchers.IO) { runCatching { doc.render(index, target) }.getOrNull() }
        if (rendered != null) bitmap = rendered
    }
    val height = width * size.aspect
    var dragStart by remember { mutableStateOf<Offset?>(null) }
    var dragEnd by remember { mutableStateOf<Offset?>(null) }
    val selectionColor = MaterialTheme.colorScheme.primary
    Box(
        Modifier.width(width).aspectRatio(1f / size.aspect).background(if (night) Color.Black else Color.White)
            // While choosing where to read from, a tap picks the sentence (fractions of the page).
            .pointerInput(onTap != null) {
                if (onTap == null) return@pointerInput
                detectTapGestures { tap -> tapped?.invoke(tap.x / this.size.width, tap.y / this.size.height) }
            }
            .pointerInput(selecting) {
                if (!selecting) return@pointerInput
                detectDragGestures(
                    onDragStart = { dragStart = it; dragEnd = it },
                    onDrag = { change, amount ->
                        change.consume()
                        dragEnd = (dragEnd ?: change.position) + amount
                    },
                    onDragEnd = {
                        val a = dragStart
                        val b = dragEnd
                        dragStart = null
                        dragEnd = null
                        if (a != null && b != null && abs(a.x - b.x) > 24f && abs(a.y - b.y) > 16f) {
                            val w = this.size.width.toFloat()
                            val h = this.size.height.toFloat()
                            onRegion(PageRegion(RegionKind.SELECTION,
                                RegionBox(min(a.x, b.x) / w, min(a.y, b.y) / h, max(a.x, b.x) / w, max(a.y, b.y) / h).clamped01(), null))
                        }
                    },
                    onDragCancel = { dragStart = null; dragEnd = null },
                )
            }
            .drawWithContent {
                drawContent()
                // The sentence being read aloud, like a highlighter pen on paper.
                val pad = 1.5.dp.toPx()
                for (box in highlight) {
                    drawRect(
                        if (night) Color(0x5C64B5F6) else Color(0x73FFE34D),
                        Offset(box.left * this.size.width - pad, box.top * this.size.height - pad),
                        Size((box.right - box.left) * this.size.width + 2 * pad, (box.bottom - box.top) * this.size.height + 2 * pad),
                        blendMode = if (night) BlendMode.SrcOver else BlendMode.Multiply,
                    )
                }
                val a = dragStart
                val b = dragEnd
                if (a != null && b != null) {
                    drawRect(selectionColor.copy(alpha = 0.12f), Offset(min(a.x, b.x), min(a.y, b.y)), Size(abs(a.x - b.x), abs(a.y - b.y)))
                    drawRect(selectionColor, Offset(min(a.x, b.x), min(a.y, b.y)), Size(abs(a.x - b.x), abs(a.y - b.y)), style = Stroke(2.dp.toPx()))
                }
            },
    ) {
        bitmap?.let {
            Image(
                it, contentDescription = "${Strings.page} ${index + 1}",
                modifier = Modifier.fillMaxSize(),
                contentScale = ContentScale.FillBounds,
                colorFilter = if (night) invertColors else null,
            )
        }
        if (!selecting) {
            for (region in regions) RegionFrame(region, width, height, onRegion)
        }
        if (analyzing) {
            CircularProgressIndicator(Modifier.align(Alignment.TopEnd).padding(8.dp).size(20.dp), strokeWidth = 2.dp)
        }
    }
}

/** A light frame around a found equation, figure or table; tapping it asks Claude. */
@Composable
private fun RegionFrame(region: PageRegion, pageWidth: Dp, pageHeight: Dp, onRegion: (PageRegion) -> Unit) {
    val color = when (region.kind) {
        RegionKind.EQUATION -> MaterialTheme.colorScheme.primary
        RegionKind.FIGURE -> MaterialTheme.colorScheme.tertiary
        else -> MaterialTheme.colorScheme.secondary
    }
    val label = when (region.kind) {
        RegionKind.EQUATION -> Strings.equation(region.number)
        RegionKind.FIGURE -> Strings.figure(region.number)
        RegionKind.TABLE -> Strings.table(region.number)
        RegionKind.SELECTION -> Strings.selection
    }
    Box(
        Modifier.offset(x = pageWidth * region.box.left, y = pageHeight * region.box.top)
            .size(width = pageWidth * region.box.width, height = pageHeight * region.box.height)
            .border(1.5.dp, color.copy(alpha = 0.55f), RoundedCornerShape(4.dp))
            .background(color.copy(alpha = 0.04f))
            .clickable { onRegion(region) },
    ) {
        Surface(
            color = color,
            shape = RoundedCornerShape(bottomEnd = 6.dp),
            modifier = Modifier.align(Alignment.TopStart),
        ) {
            Text("✦ $label", Modifier.padding(horizontal = 5.dp, vertical = 1.dp),
                style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.surface)
        }
    }
}

@Composable
private fun GoToPageDialog(count: Int, onDismiss: () -> Unit, onGo: (Int) -> Unit) {
    var text by remember { mutableStateOf("") }
    val page = text.toIntOrNull()?.takeIf { it in 1..count }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(Strings.goToPage) },
        text = {
            OutlinedTextField(
                value = text,
                onValueChange = { value -> text = value.filter(Char::isDigit).take(6) },
                singleLine = true,
                label = { Text("1 – $count") },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            )
        },
        confirmButton = { TextButton(onClick = { page?.let { onGo(it - 1) } }, enabled = page != null) { Text(Strings.ok) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(Strings.cancel) } },
    )
}
