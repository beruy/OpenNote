package com.opennote.app.reader.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Snackbar
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.opennote.app.reader.core.BookEntry
import com.opennote.app.reader.core.BookFormat
import com.opennote.app.reader.core.Bookmarks
import com.opennote.app.reader.core.LOCAL_ID_PREFIX
import com.opennote.app.reader.core.Library
import com.opennote.app.reader.core.ReaderSettings
import com.opennote.app.reader.core.ReadingTheme
import com.opennote.app.reader.core.Strings
import com.opennote.app.reader.core.detectFormat
import com.opennote.app.reader.platform.Platform
import com.opennote.app.reader.speech.PronunciationList
import com.opennote.app.reader.speech.NANO_PASSAGE_LENGTH
import com.opennote.app.reader.speech.ReadingStats
import com.opennote.app.reader.speech.SpeechNormalizer
import com.opennote.app.reader.speech.SpokenScript
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

sealed interface Screen {
    data object Library : Screen
    data object Drive : Screen
    data object Settings : Screen
    data object Pronunciations : Screen
    data class Reader(val book: BookEntry) : Screen
}

/** Library ids of PDFs that belong to OpenNote notebooks: this prefix and the notebook PDF's id. */
const val NOTEBOOK_ID_PREFIX = "opennote:"

/** The reader's state: which screen is open, the library and the reading settings. */
class AppState(val platform: Platform) {
    /** True while the reader covers OpenNote. */
    var visible by mutableStateOf(false)

    /** The page shown in the PDF reader (0-based); OpenNote opens it when the reader closes. */
    var readerPage = 0

    /** The notebook PDF the reader was opened from, to return to its page on closing. */
    private var returnPdfId: String? = null

    /** Imports a book into OpenNote as a new notebook (file, display name); set by OpenNote. */
    var addToNotes: ((File, String) -> Unit)? = null

    /** Shows the notebook page made from page [page] of the notebook PDF [pdfId]; set by OpenNote. */
    var showNotebookPage: ((pdfId: String, page: Int) -> Unit)? = null

    val library = Library(platform.dataDir)
    var books by mutableStateOf(library.all())
        private set
    var screen by mutableStateOf<Screen>(Screen.Library)
    var settings by mutableStateOf(ReaderSettings.load(platform.dataDir))
        private set
    private val pronunciationList = PronunciationList(platform.dataDir)

    /** Timing of the last reading aloud (shown in the settings). */
    var readingStats by mutableStateOf<ReadingStats?>(null)

    /** Bookmarks of all books and where reading aloud stopped in each. */
    val bookmarks = Bookmarks(platform.dataDir)

    /** Page texts rewritten for listening by Claude, kept in the app's folder. */
    val spokenScript = SpokenScript(java.io.File(platform.dataDir, "spoken"), apiKey = { platform.secrets.get(CLAUDE_KEY) })
    var pronunciations by mutableStateOf(pronunciationList.load())
        private set
    var message by mutableStateOf<String?>(null)
    var busy by mutableStateOf(false)

    fun refresh() {
        books = library.all()
    }

    fun updatePronunciations(entries: Map<String, String>) {
        pronunciations = entries
        runCatching { pronunciationList.save(entries) }
    }

    /** Longest highlighted passage. Chatterbox splits normalized model input separately. */
    fun speechChunkLength() = when (settings.speechEngine) {
        "chatterbox" -> NANO_PASSAGE_LENGTH
        "server", "cloud" -> 300
        "kokoro" -> 240
        else -> 320
    }

    /** Rewrites text for the voice, with the user's pronunciation list. */
    fun normalizer() = SpeechNormalizer(pronunciations)

    fun updateSettings(change: (ReaderSettings) -> ReaderSettings) {
        settings = change(settings)
        runCatching { settings.save(platform.dataDir) }
    }

    fun open(entry: BookEntry) {
        if (!entry.file.isFile) {
            message = Strings.missingFile
            return
        }
        val opened = entry.copy(lastOpened = System.currentTimeMillis())
        library.put(opened)
        refresh()
        screen = Screen.Reader(opened)
    }

    /** Adds a file to the library (or finds its existing entry) and opens it. */
    suspend fun openFile(
        file: File, id: String, displayName: String, ownCopy: Boolean,
        driveId: String? = null, driveModified: String? = null,
    ) {
        busy = true
        try {
            val entry = withContext(Dispatchers.IO) {
                val format = detectFormat(file) ?: return@withContext null
                var bookFile = file
                val previous = library.find(id)
                if (previous != null && previous.ownCopy && previous.file.isFile && previous.file.canonicalPath != file.canonicalPath) {
                    if (id.startsWith(LOCAL_ID_PREFIX)) {
                        // The same content is already in the library: keep that copy, drop the new one.
                        if (ownCopy) file.delete()
                        bookFile = previous.file
                    } else {
                        previous.file.delete()
                    }
                }
                library.describe(bookFile, id, displayName, format, ownCopy, driveId, driveModified)
            }
            if (entry == null) {
                message = Strings.unsupported
                withContext(Dispatchers.IO) {
                    val path = file.canonicalPath
                    if (ownCopy && library.all().none { it.file.canonicalPath == path }) file.delete()
                }
                return
            }
            open(entry)
        } catch (e: Exception) {
            message = "${Strings.cannotOpen}: ${e.message ?: e::class.simpleName}"
        } finally {
            busy = false
        }
    }

    /** True when the settings were opened from a notebook, so leaving them returns there. */
    private var settingsFromNotes = false

    /** Shows the settings (voices, Claude) over OpenNote. */
    fun showSettings() {
        returnPdfId = null
        settingsFromNotes = true
        screen = Screen.Settings
        visible = true
    }

    fun leaveSettings() {
        screen = Screen.Library
        if (settingsFromNotes) {
            settingsFromNotes = false
            visible = false
        }
    }

    /** Shows the reader's own library (books from this device and from Google Drive). */
    fun show() {
        returnPdfId = null
        settingsFromNotes = false
        if (screen is Screen.Reader) screen = Screen.Library
        visible = true
    }

    /**
     * Opens the PDF behind an OpenNote notebook at page [page], for explaining and reading aloud.
     * The file stays OpenNote's; the reader only keeps its place and bookmarks.
     */
    fun openNotebookPdf(file: File, pdfId: String, title: String, page: Int) {
        if (!file.isFile) {
            message = Strings.missingFile
            return
        }
        val id = NOTEBOOK_ID_PREFIX + pdfId
        val entry = (library.find(id) ?: library.describe(file, id, title, BookFormat.PDF, ownCopy = false))
            .copy(title = title.ifBlank { file.name }, path = file.absolutePath, position = "${page.coerceAtLeast(0)}:0.0")
        returnPdfId = pdfId
        readerPage = page
        visible = true
        open(entry)
    }

    fun pickLocal(scope: CoroutineScope) {
        scope.launch {
            val picked = runCatching { platform.pickBook() }
                .onFailure { message = "${Strings.cannotOpen}: ${it.message}" }
                .getOrNull() ?: return@launch
            openFile(picked.file, picked.id, picked.displayName, picked.ownCopy)
        }
    }

    fun remove(entry: BookEntry) {
        library.remove(entry.id)
        bookmarks.removeBook(entry.id)
        refresh()
    }

    fun savePosition(id: String, position: String, progress: Float) {
        library.updatePosition(id, position, progress)
        // The final save of a closing reader happens after the library screen is shown.
        if (screen !is Screen.Reader) refresh()
    }

    fun closeReader() {
        val book = (screen as? Screen.Reader)?.book
        refresh()
        screen = Screen.Library
        val pdfId = returnPdfId
        if (book != null && pdfId != null && book.id == NOTEBOOK_ID_PREFIX + pdfId) {
            // Opened from a notebook: go back to it, at the page that was being read.
            returnPdfId = null
            visible = false
            showNotebookPage?.invoke(pdfId, readerPage)
        }
    }

    /** Handles Back / Esc. Returns false when there is nothing to go back to. */
    fun back(): Boolean = when (screen) {
        Screen.Library -> {
            visible = false
            true
        }
        else -> {
            closeReader()
            true
        }
    }
}

data class ReaderColors(val background: Color, val text: Color, val secondary: Color, val link: Color)

fun readerColors(theme: ReadingTheme) = when (theme) {
    ReadingTheme.LIGHT -> ReaderColors(Color(0xFFFFFFFF), Color(0xFF1B1B1F), Color(0xFF6B6B73), Color(0xFF1A5FB4))
    ReadingTheme.SEPIA -> ReaderColors(Color(0xFFF5ECD7), Color(0xFF4A3B2A), Color(0xFF85725B), Color(0xFF8A4B12))
    ReadingTheme.DARK -> ReaderColors(Color(0xFF141416), Color(0xFFD6D6DA), Color(0xFF8E8E96), Color(0xFF8AB4F8))
}

@Composable
fun ReaderTheme(theme: ReadingTheme, content: @Composable () -> Unit) {
    val scheme = when (theme) {
        ReadingTheme.DARK -> darkColorScheme()
        ReadingTheme.SEPIA -> lightColorScheme(
            primary = Color(0xFF8A4B12), background = Color(0xFFF5ECD7), surface = Color(0xFFF5ECD7),
            surfaceContainer = Color(0xFFEDE2CA), surfaceContainerHigh = Color(0xFFE6D9BE),
        )
        ReadingTheme.LIGHT -> lightColorScheme(primary = Color(0xFF1A5FB4))
    }
    MaterialTheme(colorScheme = scheme, content = content)
}

/** The reader inside OpenNote, shown over the notebooks while [AppState.visible] is true. */
@Composable
fun ReaderApp(state: AppState) {
    val scope = rememberCoroutineScope()
    ReaderTheme(state.settings.theme) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            Box(Modifier.fillMaxSize()) {
                // Registered before the screens, so their own Back handling (Drive folders, settings) comes first.
                state.platform.BackHandler(enabled = true) { state.back() }
                when (val screen = state.screen) {
                    Screen.Library -> LibraryScreen(state, onPickLocal = { state.pickLocal(scope) })
                    Screen.Drive -> DriveScreen(state)
                    Screen.Settings -> SettingsScreen(state)
                    Screen.Pronunciations -> PronunciationScreen(state)
                    is Screen.Reader -> when (screen.book.format) {
                        BookFormat.PDF -> PdfReaderScreen(state, screen.book)
                    }
                }
                if (state.busy) {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
                }
                state.message?.let { text ->
                    LaunchedEffect(text) {
                        delay(5000)
                        if (state.message == text) state.message = null
                    }
                    Snackbar(
                        modifier = Modifier.align(Alignment.BottomCenter).padding(16.dp),
                        dismissAction = {
                            androidx.compose.material3.TextButton(onClick = { state.message = null }) { Text(Strings.ok) }
                        },
                    ) { Text(text) }
                }
            }
        }
    }
}
