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
import kotlinx.coroutines.Job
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
 * Reading resumes at the sentence where it last stopped in the notebook; the player can also start
 * at the top of a page, at the beginning of the notebook or at a sentence the user taps (see [pick]).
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
    /** The latest request to start reading somewhere; a newer one replaces it. */
    private var starting: Job? = null

    /** True while the next tap on the page chooses the sentence to read from. */
    var picking by mutableStateOf(false)
        private set

    /** Where reading stopped in this notebook, kept with the reader's bookmarks: "page:0:sentence start". */
    private val heardKey = "notebook:$bookId"

    /** Called when there turned out to be nothing to read, so the player can go away. */
    var onEnded: (() -> Unit)? = null

    init {
        controller.onHeard = { unit, _ ->
            highlight = layouts[unit.block]?.let { layout -> unit.block to layout.boxes(unit.start, unit.end) }
            runCatching { state.bookmarks.setHeard(heardKey, "${unit.block}:0:${unit.text.take(40)}") }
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

    /**
     * Starts reading page [from]: with [resume], at the sentence where reading last stopped when that
     * was on this page, otherwise at the top. The editor turns to the page.
     */
    fun start(from: Int, resume: Boolean = true) {
        picking = false
        if (controller.playing) controller.pause()
        page = from
        starting?.cancel()
        starting = scope.launch {
            var p = from
            // Pages without anything to read (a long reference list) are passed over.
            while (p < pages.size && p - from <= 10) {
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
                    showInEditor(p)
                    controller.start(units, if (resume && p == from) resumeIndex(p, units) else 0)
                    return@launch
                }
                p++
            }
            notes.showMessage("No text to read on this page. Handwriting is not read aloud.")
            close()
            onEnded?.invoke()
        }
    }

    /** The page (0-based) where reading last stopped in this notebook, or null when it was never read. */
    fun stoppedPage(): Int? =
        state.bookmarks.heard(heardKey)?.substringBefore(':')?.toIntOrNull()?.takeIf { it in pages.indices }

    /** Goes back to the sentence where reading last stopped, on whatever page it was. */
    fun resumeWhereStopped() {
        start(stoppedPage() ?: return, resume = true)
    }

    private fun showInEditor(index: Int) {
        if (notes.library.selectedId == bookId && notes.notebook.current != index) notes.openPage(index)
    }

    /** The sentence of [units] (on [page]) where reading last stopped, or 0. */
    private fun resumeIndex(page: Int, units: List<SpeechUnit>): Int {
        val stopped = state.bookmarks.heard(heardKey)?.split(':', limit = 3) ?: return 0
        if (stopped.size < 3 || stopped[0].toIntOrNull() != page) return 0
        return units.indexOfFirst { it.text.take(40) == stopped[2] }.coerceAtLeast(0)
    }

    /** Pauses reading; the next tap on a page chooses the sentence to read from. */
    fun pick() {
        controller.pause()
        picking = true
    }

    fun cancelPick() {
        picking = false
    }

    /**
     * Reads from the sentence at ([x], [y]) on page [index] (fractions of the page): the sentence
     * under the tap, or the nearest one. A page without positions (recognized text) starts at the top.
     */
    fun startAt(index: Int, x: Float, y: Float) {
        picking = false
        starting?.cancel()
        starting = scope.launch {
            val units = try {
                unitsFor(index)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                notes.showMessage("Could not read page ${index + 1}: ${e.message ?: e::class.simpleName}")
                return@launch
            }
            if (closed) return@launch
            if (units.isEmpty()) {
                notes.showMessage("No text to read on this page. Handwriting is not read aloud.")
                return@launch
            }
            val layout = layouts[index]
            fun distance(box: Box): Float {
                val dx = max(0f, max(box.left - x, x - box.right))
                val dy = max(0f, max(box.top - y, y - box.bottom))
                return dx * dx + dy * dy
            }
            val chosen = units.indices.minByOrNull { i ->
                layout?.boxes(units[i].start, units[i].end)?.minOfOrNull(::distance) ?: Float.MAX_VALUE
            }?.takeIf { layout != null } ?: 0
            nextPage = index + 1
            page = index
            controller.start(units, chosen)
        }
    }

    fun close() {
        if (closed) return
        closed = true
        picking = false
        highlight = null
        starting?.cancel()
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
        // Whether the PDF page has text of its own, even if all of it is left out (a reference list).
        var pdfHasText = false
        val pdf = document.pdfSource()?.let { source ->
            val file = PdfDocuments.file(source.id)
            if (!file.isFile) return@let null
            val found = runCatching { analyzer(source.id, file).analyze(source.page) }.getOrNull() ?: return@let null
            analysis = found
            pdfHasText = found.speech.isNotBlank()
            // Reading that starts here, perhaps in the middle of a reference list: look at the pages before.
            val inside = referencesBefore[index] ?: References.startsInside(index) { k ->
                if (k == index) return@startsInside found.speech
                val earlier = pages.getOrNull(k)?.pdfSource()?.takeIf { it.id == source.id } ?: return@startsInside null
                runCatching { analyzer(source.id, file).analyze(earlier.page).speech }.getOrNull()
            }
            // A reference list is blanked out with spaces, so positions still match the page analysis.
            val (speech, endsInside) = References.blank(found.speech, inside)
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
        // A page whose text was all left out is not read by text recognition either.
        if (text.isNotBlank() || pdfHasText) return PageText(text.toString(), layout)
        // A scanned page or a photo of a page: the text recognized on the tablet (not highlighted).
        val recognized = if (document.strokes.any { it.tool == InkTool.IMAGE || it.isBackground })
            runCatching { NoteFiles.recognizeText(document) }.getOrDefault("") else ""
        return PageText(recognized, PageLayout(null, 0, emptyList()))
    }

    @Synchronized
    private fun analyzer(id: String, file: File): AndroidPageAnalyzer =
        analyzers.getOrPut(id) { AndroidPageAnalyzer(file) }
}
