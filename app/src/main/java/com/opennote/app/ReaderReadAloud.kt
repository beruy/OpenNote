package com.opennote.app

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.opennote.app.reader.android.AndroidPageAnalyzer
import com.opennote.app.reader.article.Box
import com.opennote.app.reader.article.PageAnalysis
import com.opennote.app.reader.speech.References
import com.opennote.app.reader.speech.SpeechUnit
import com.opennote.app.reader.speech.SpeechUnits
import com.opennote.app.reader.speech.TextAlignment
import com.opennote.app.reader.ui.AppState
import com.opennote.app.reader.ui.ReadAloudController
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.max
import kotlin.math.min

/**
 * Reads the open notebook aloud from a page on, with the reader's voices and its text preparation
 * for physics (Kokoro, Chatterbox, the tablet's engines; Claude's rewriting when chosen). A page
 * made from a PDF is read from the original PDF: in column order, with displayed equations as
 * "Equation N" and figures, tables and reference lists left out; its typed text boxes follow.
 * Other pages read their typed text, or for a scanned picture, the recognized text.
 * Reading goes on in the background with media controls, and the editor follows the page.
 */
class NotebookReadAloud(
    private val state: AppState,
    private val notes: NoteViewModel,
    private val scope: CoroutineScope,
    val bookId: String,
    title: String,
) {
    val controller = ReadAloudController(state, scope, title = title)

    /** A problem the reader reported (a voice that failed to load, a lost connection), or null. */
    val message: String? get() = state.message

    /** The page whose sentence is being heard (0-based). */
    var page by mutableIntStateOf(0)
        private set

    /** Where the sentence being heard is: its page and rectangles in fractions of the page. */
    var highlight by mutableStateOf<Pair<Int, List<Box>>?>(null)
        private set

    /**
     * Where the text read from a page lies on it: the PDF text (from the page analysis) comes
     * first, then each typed text box with its range in the text and its bounds.
     */
    private class PageLayout(val analysis: PageAnalysis?, val pdfLength: Int, val typed: List<Pair<IntRange, Box>>) {
        fun boxes(start: Int, end: Int): List<Box> {
            if (end <= start) return emptyList()
            val result = ArrayList<Box>()
            if (analysis != null && start < pdfLength) result += analysis.boxesFor(start, min(end, pdfLength))
            typed.filter { (range, _) -> start <= range.last && end > range.first }.forEach { result += it.second }
            return result
        }
    }
    private class PageText(val text: String, val layout: PageLayout)
    private val layouts = HashMap<Int, PageLayout>()

    private val pages = notes.notebook.pages
    private val analyzers = HashMap<String, AndroidPageAnalyzer>()
    /** Page -> whether the page before it ended inside a reference list. */
    private val referencesBefore = HashMap<Int, Boolean>()
    private var nextPage = 0
    private var closed = false

    /** Called when there turned out to be nothing to read, so the player can go away. */
    var onEnded: (() -> Unit)? = null

    init {
        controller.onHeard = { unit, _ ->
            highlight = layouts[unit.block]?.let { layout -> unit.block to layout.boxes(unit.start, unit.end) }
            if (unit.block != page) {
                page = unit.block
                // Follow the reading in the editor while this notebook is still the open one.
                if (notes.library.selectedId == bookId && notes.notebook.current != unit.block) notes.openPage(unit.block)
            }
        }
        controller.more = more@{
            while (nextPage < pages.size) {
                val following = nextPage
                val units = unitsFor(following)
                nextPage = following + 1
                if (units.isNotEmpty()) return@more units
            }
            null
        }
    }

    /** Starts reading at the top of page [from]. */
    fun start(from: Int) {
        page = from
        scope.launch {
            var p = from
            while (p < pages.size && p - from <= 3) {
                val units = try {
                    unitsFor(p)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    notes.showMessage("Could not read page ${p + 1}: ${e.message ?: e::class.simpleName}")
                    emptyList()
                }
                if (closed) return@launch
                if (units.isNotEmpty()) {
                    nextPage = p + 1
                    page = p
                    controller.start(units)
                    return@launch
                }
                p++
            }
            notes.showMessage("No text to read on this page. Handwriting is not read aloud.")
            close()
            onEnded?.invoke()
        }
    }

    fun close() {
        if (closed) return
        closed = true
        highlight = null
        controller.close()
        val open = analyzers.values.toList()
        analyzers.clear()
        // PdfBox documents are closed off the main thread; an analysis in progress finishes first.
        scope.launch(Dispatchers.IO) { open.forEach { runCatching { it.close() } } }
    }

    private suspend fun unitsFor(index: Int): List<SpeechUnit> {
        val document = pages.getOrNull(index) ?: return emptyList()
        val page = withContext(Dispatchers.IO) { pageText(index, document) }
        val raw = page.text
        if (raw.isBlank()) return emptyList()
        layouts[index] = page.layout
        val text = if (state.settings.aiSpeech) {
            val pronunciations = state.pronunciations
            withContext(Dispatchers.IO) { runCatching { state.spokenScript.prepare(raw, pronunciations) }.getOrDefault(raw) }
        } else raw
        val units = SpeechUnits.fromPage(index, text, state.normalizer(), state.speechChunkLength())
        if (text == raw) return units
        // Text rewritten by Claude: each sentence is found in the page's own text by its words, for highlighting.
        val alignment = withContext(Dispatchers.Default) { TextAlignment(text, raw) }
        return units.map { unit ->
            alignment.map(unit.start, unit.end)?.let { found -> unit.copy(start = found.first, end = found.last + 1) }
                ?: unit.copy(start = 0, end = 0)
        }
    }

    /** The text of one page as it is read; blocks (PdfBox, text recognition), so call it off the main thread. */
    private fun pageText(index: Int, document: NoteDocument): PageText {
        var analysis: PageAnalysis? = null
        val pdf = document.pdfSource()?.let { source ->
            val file = PdfDocuments.file(source.id)
            if (!file.isFile) return@let null
            val found = runCatching { analyzer(source.id, file).analyze(source.page) }.getOrNull() ?: return@let null
            analysis = found
            // A reference list is blanked out with spaces, so positions still match the page analysis.
            val (speech, endsInside) = References.blank(found.speech, referencesBefore[index] ?: false)
            referencesBefore[index + 1] = endsInside
            speech
        }
        val text = StringBuilder()
        val first = pdf ?: document.nativePdfText()
        if (first.isNotBlank()) text.append(first)
        val pdfLength = if (pdf != null && pdf.isNotBlank()) pdf.length else 0
        val typed = ArrayList<Pair<IntRange, Box>>()
        for (box in document.typedTextBoxes()) {
            if (text.isNotEmpty()) text.append("\n\n")
            val start = text.length
            text.append(box.text)
            val left = box.points.minOf { it.x }
            val top = box.points.minOf { it.y }
            val right = max(box.points.maxOf { it.x }, left + 0.01f)
            val bottom = max(box.points.maxOf { it.y }, top + 0.01f)
            typed += (start until text.length) to Box(left, top, right, bottom)
        }
        val layout = PageLayout(analysis.takeIf { pdfLength > 0 }, pdfLength, typed)
        if (text.isNotBlank()) return PageText(text.toString(), layout)
        // A scanned page or a photo of a page: the text recognized on the tablet (not highlighted).
        val recognized = if (document.strokes.any { it.tool == InkTool.IMAGE || it.isBackground })
            runCatching { NoteFiles.recognizeText(document) }.getOrDefault("") else ""
        return PageText(recognized, PageLayout(null, 0, emptyList()))
    }

    @Synchronized
    private fun analyzer(id: String, file: File): AndroidPageAnalyzer =
        analyzers.getOrPut(id) { AndroidPageAnalyzer(file) }
}
