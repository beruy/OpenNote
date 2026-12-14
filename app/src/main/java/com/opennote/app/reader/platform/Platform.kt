package com.opennote.app.reader.platform

import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.ImageBitmap
import com.opennote.app.reader.article.Box
import com.opennote.app.reader.article.PageAnalysis
import java.io.Closeable
import java.io.File

/** Page size in PDF points (1/72 inch), already turned for the page's rotation. */
data class PageSize(val width: Float, val height: Float) {
    val aspect get() = if (width > 0f) height / width else 1.414f
}

data class OutlineItem(val title: String, val page: Int, val depth: Int)

/** An open PDF. All methods block; [render] may be slow, so call it off the main thread. */
interface PdfDoc : Closeable {
    val pageCount: Int
    fun pageSize(index: Int): PageSize
    /** Renders a page [widthPx] wide on a white background. */
    fun render(index: Int, widthPx: Int): ImageBitmap
    fun outline(): List<OutlineItem> = emptyList()

    /** Equations, figures and tables found on a page, and its text; null once the document is closed. Throws when the page cannot be read. */
    fun analyze(index: Int): PageAnalysis? = null

    /** A sharp PNG of part of a page ([box] in page fractions), at most [maxSidePx] on its longer side. */
    fun renderRegionPng(index: Int, box: Box, maxSidePx: Int): ByteArray
}

/** An installed text-to-speech engine, e.g. Samsung TTS ("com.samsung.SMT") or Google. */
/** An installed text-to-speech engine; [isDefault] marks the one chosen in the system settings. */
class TtsEngineInfo(val packageName: String, val label: String, val isDefault: Boolean = false)

/** What the media notification and the lock screen show while a book is read aloud. */
class ReadingSession(val title: String, val caption: String, val playing: Boolean)

/** Media buttons of the notification, the lock screen and headsets. */
interface ReadingControls {
    fun play()
    fun pause()
    fun next()
    fun previous()
    fun stop()
}

class VoiceInfo(val id: String, val label: String)

/** An open voice. Sentences are prepared (synthesized) ahead and then played one after another. */
interface SpeechOutput : Closeable {
    suspend fun prepare(text: String): Any
    /** Plays a prepared sentence and returns when it has been heard; cancelling stops it at once. */
    suspend fun play(prepared: Any)

    /** How long a prepared sentence plays, in seconds, at the chosen speed; null if not known (system voices). */
    fun seconds(prepared: Any): Float? = null
}

/** Reading aloud: the system's engines (Samsung, Google, …) and Kokoro running on the tablet. */
interface SpeechSupport {
    suspend fun systemEngines(): List<TtsEngineInfo>
    suspend fun systemVoices(enginePackage: String): List<VoiceInfo>
    fun nanoInstalled(): Boolean
    val nanoDownloadSize: Long
    suspend fun downloadNano(onProgress: (Long, Long) -> Unit, isCancelled: () -> Boolean)
    val kokoroSupported: Boolean
    val kokoroVoices: List<VoiceInfo>
    fun kokoroInstalled(): Boolean
    /** Approximate download size of the Kokoro model in bytes. */
    val kokoroDownloadSize: Long
    suspend fun downloadKokoro(onProgress: (Long, Long) -> Unit, isCancelled: () -> Boolean)
    /** Opens the voice chosen in [settings]. */
    suspend fun open(settings: com.opennote.app.reader.core.ReaderSettings): SpeechOutput
    fun keepScreenOn(on: Boolean)

    /**
     * Keeps reading aloud going when the app is in the background or the screen is off, and shows
     * media controls. A null [session] ends it, but only if [owner] is the one that started it.
     */
    fun background(owner: ReadingControls, session: ReadingSession?)
}

/** Small secrets (the Claude API key), stored encrypted on the device. */
interface SecretStore {
    fun get(name: String): String?
    fun put(name: String, value: String?)
}

/** A book file the user picked on this device. */
class PickedFile(
    val file: File,
    val displayName: String,
    /** Stable id for the library, so opening the same file again reuses its entry and position. */
    val id: String,
    /** True when [file] is OpenReader's own copy (Android copies picked files into the app). */
    val ownCopy: Boolean,
)

/** Google Drive sign-in (Google Play services on Android). */
interface DriveAuth {
    /** A valid access token; may show Google's consent screen. Throws when the user cancels. */
    suspend fun token(forceRefresh: Boolean = false): String

    suspend fun signOut()
}

/**
 * Everything that needs Android APIs. The rest of the app (EPUB parser, library, Drive client,
 * screens) does not touch Android classes, so it can be reused by a future Windows reader.
 */
interface Platform {
    /** Folder for the library list, settings and downloaded books. */
    val dataDir: File

    fun openPdf(file: File): PdfDoc

    /** Decodes a PNG/JPEG/GIF/WebP picture; null when it cannot be decoded (for example SVG). */
    fun decodeImage(bytes: ByteArray): ImageBitmap?

    /** Shows the system file picker for PDF files; null when the user cancels. */
    suspend fun pickBook(): PickedFile?

    val drive: DriveAuth

    val secrets: SecretStore

    val speech: SpeechSupport

    /** Typesets a LaTeX formula; null when it cannot be parsed. */
    fun renderLatex(latex: String, textSizePx: Float, argb: Int): ImageBitmap?

    fun openUrl(url: String)

    @Composable
    fun BackHandler(enabled: Boolean, onBack: () -> Unit)
}
