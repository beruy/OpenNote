package com.opennote.app

import android.app.Application
import androidx.core.content.FileProvider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.lifecycle.AndroidViewModel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import com.opennote.app.reader.android.AndroidPlatform
import com.opennote.app.reader.android.ReaderActivityLink
import com.opennote.app.reader.ui.AppState
import com.opennote.app.reader.ui.ReaderApp

/**
 * The reader brought over from OpenReader: PDFs from Google Drive or this device, explain mode
 * (equations, figures and tables explained by Claude) and read-aloud with neural voices. It is
 * created the first time it is opened and outlives a rotated activity.
 */
class ReaderViewModel(application: Application) : AndroidViewModel(application) {
    val link = ReaderActivityLink()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    var state by mutableStateOf<AppState?>(null)
        private set

    /** The reader, created on first use and connected to [notes]. */
    fun reader(notes: NoteViewModel): AppState = state ?: AppState(AndroidPlatform(link, getApplication<Application>())).also { created ->
        created.addToNotes = { file, _ ->
            val context = getApplication<Application>()
            // A content link of OpenNote's own provider; the PDF import reads it in its own process.
            val uri = runCatching { FileProvider.getUriForFile(context, context.packageName + ".files", file) }.getOrNull()
            if (uri == null) notes.showMessage("This book cannot be added to the notes.")
            else {
                created.visible = false
                notes.importPdf(uri)
            }
        }
        created.showNotebookPage = { pdfId, page -> notes.showPdfPage(pdfId, page) }
        state = created
    }

    /** The notebook being read aloud with the reader's voices (toolbar button), if any. */
    var notebookReading by mutableStateOf<NotebookReadAloud?>(null)
        private set

    /**
     * The toolbar's read-aloud button: starts reading the open notebook from the current page, or
     * pauses and resumes it while it is being read.
     */
    fun readNotebook(notes: NoteViewModel) {
        val book = notes.library.selected ?: return
        val current = notebookReading
        if (current != null && current.bookId == book.id && current.controller.active) {
            if (current.controller.playing) current.controller.pause() else current.controller.resume()
            return
        }
        stopNotebookReading()
        // The older device-voice reader and this one would talk over each other.
        notes.stopReadAloud()
        notebookReading = NotebookReadAloud(reader(notes), notes, scope, book.id, book.name).also { reading ->
            reading.onEnded = { if (notebookReading === reading) notebookReading = null }
            reading.start(notes.notebook.current)
        }
    }

    fun stopNotebookReading() {
        notebookReading?.close()
        notebookReading = null
    }

    /** The reader's voice and reading settings, over the notebook; Back returns to it. */
    fun showSettings(notes: NoteViewModel) = reader(notes).showSettings()

    override fun onCleared() {
        notebookReading?.close()
        scope.cancel()
    }

    /** Opens the reader's own library: books from this device and from Google Drive. */
    fun showLibrary(notes: NoteViewModel) = reader(notes).show()

    /** Opens the PDF behind the current notebook page in the reader, at the same page. */
    fun openCurrentPage(notes: NoteViewModel) {
        val reader = reader(notes)
        val source = notes.currentPdfForReader()
        if (source == null) {
            notes.showMessage("This page has no PDF on this tablet to open in the reader.")
            return
        }
        reader.openNotebookPdf(source.file, source.pdfId, source.title, source.page)
    }
}

/** The original PDF of a notebook page: its file, its id in OpenNote, the notebook's name and the PDF page. */
internal class NotebookPdfPage(val file: java.io.File, val pdfId: String, val title: String, val page: Int)

/** The reader, provided by [MainActivity]; null in screens composed without it (UI tests). */
internal val LocalReader = staticCompositionLocalOf<ReaderViewModel?> { null }

/** Shows the reader over OpenNote while it is open. */
@Composable
internal fun ReaderOverlay(reader: ReaderViewModel, notes: NoteViewModel) {
    val state = reader.state ?: return
    // The reader's settings can save or delete the Claude key that OpenNote's Claude features use.
    LaunchedEffect(state.visible) { if (!state.visible) notes.refreshClaudeConfigured() }
    if (state.visible) ReaderApp(state)
}
