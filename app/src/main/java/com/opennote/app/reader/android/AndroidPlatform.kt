package com.opennote.app.reader.android

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import com.opennote.app.MainActivity
import com.opennote.app.reader.article.Box
import com.opennote.app.reader.article.PageAnalysis
import com.opennote.app.reader.core.LOCAL_ID_PREFIX
import com.opennote.app.reader.core.copyWithFingerprint
import com.opennote.app.reader.core.uniqueFile
import com.opennote.app.reader.platform.DriveAuth
import com.opennote.app.reader.platform.OutlineItem
import com.opennote.app.reader.platform.PageSize
import com.opennote.app.reader.platform.PdfDoc
import com.opennote.app.reader.platform.PickedFile
import com.opennote.app.reader.platform.Platform
import com.opennote.app.reader.platform.SecretStore
import com.opennote.app.reader.platform.SpeechSupport
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import ru.noties.jlatexmath.JLatexMathAndroid
import ru.noties.jlatexmath.JLatexMathDrawable
import java.io.ByteArrayOutputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import kotlin.math.min
import kotlin.math.roundToInt

class AndroidPlatform(private val link: ReaderActivityLink, context: Context) : Platform {
    /** The OpenNote activity on screen; the file picker and links need it. */
    private val activity: MainActivity get() = link.require()
    private val appContext: Context = context.applicationContext

    /** The reader keeps its library, settings and downloaded books apart from OpenNote's notebooks. */
    override val dataDir: File = File(appContext.filesDir, "reader").apply { mkdirs() }
    override val drive: DriveAuth = AndroidDriveAuth(link)
    override val secrets: SecretStore = AndroidSecretStore(appContext)
    override val speech: SpeechSupport = AndroidSpeech(link, appContext, drive, secrets)

    init {
        PDFBoxResourceLoader.init(appContext)
        JLatexMathAndroid.init(appContext)
    }

    override fun renderLatex(latex: String, textSizePx: Float, argb: Int): ImageBitmap? = runCatching {
        val drawable = JLatexMathDrawable.builder(latex).textSize(textSizePx).color(argb).padding(4).build()
        val width = drawable.intrinsicWidth
        val height = drawable.intrinsicHeight
        if (width <= 0 || height <= 0) return null
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        drawable.setBounds(0, 0, width, height)
        drawable.draw(Canvas(bitmap))
        bitmap.asImageBitmap()
    }.getOrNull()

    override fun openPdf(file: File): PdfDoc = AndroidPdfDoc(file)

    override fun decodeImage(bytes: ByteArray): ImageBitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sample = 1
        while (bounds.outWidth / sample > 2048 || bounds.outHeight / sample > 2048) sample *= 2
        val options = BitmapFactory.Options().apply { inSampleSize = sample }
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)?.asImageBitmap()
    }

    override suspend fun pickBook(): PickedFile? {
        val uri = activity.pickReaderDocument() ?: return null
        return importUri(uri)
    }

    /** Copies a picked or shared document into the app, since content links do not last. */
    suspend fun importUri(uri: Uri): PickedFile = withContext(Dispatchers.IO) {
        val resolver = appContext.contentResolver
        var name: String? = null
        runCatching {
            resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val nameIndex = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (nameIndex >= 0) name = cursor.getString(nameIndex)
                }
            }
        }
        val displayName = name ?: uri.lastPathSegment?.substringAfterLast('/') ?: "book"
        val target = uniqueFile(File(dataDir, "books"), displayName)
        val input = resolver.openInputStream(uri) ?: throw IOException("Cannot read $displayName")
        val fingerprint = try {
            input.use { source -> target.outputStream().use { copyWithFingerprint(source, it) } }
        } catch (e: Exception) {
            target.delete()
            throw e
        }
        PickedFile(target, displayName, LOCAL_ID_PREFIX + fingerprint, ownCopy = true)
    }

    override fun openUrl(url: String) {
        runCatching { activity.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
    }

    @Composable
    override fun BackHandler(enabled: Boolean, onBack: () -> Unit) {
        androidx.activity.compose.BackHandler(enabled, onBack)
    }
}

/** PDF pages drawn by Android's own renderer. The renderer allows one open page at a time. */
private class AndroidPdfDoc(private val file: File) : PdfDoc {
    private val descriptor = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
    private val renderer = try {
        PdfRenderer(descriptor)
    } catch (e: Exception) {
        descriptor.close()
        throw if (e is SecurityException) IOException("The PDF is password-protected") else e
    }
    private val lock = Any()
    private var closed = false
    private val sizes = HashMap<Int, PageSize>()

    override val pageCount: Int = renderer.pageCount

    override fun pageSize(index: Int): PageSize = synchronized(lock) {
        check(!closed) { "PDF closed" }
        sizes.getOrPut(index) {
            renderer.openPage(index).use { page -> PageSize(page.width.toFloat(), page.height.toFloat()) }
        }
    }

    override fun render(index: Int, widthPx: Int): ImageBitmap = synchronized(lock) {
        check(!closed) { "PDF closed" }
        renderer.openPage(index).use { page ->
            val height = (widthPx * page.height.toFloat() / page.width).roundToInt().coerceAtLeast(1)
            val bitmap = Bitmap.createBitmap(widthPx, height, Bitmap.Config.ARGB_8888)
            bitmap.eraseColor(android.graphics.Color.WHITE)
            page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
            bitmap.asImageBitmap()
        }
    }

    override fun renderRegionPng(index: Int, box: Box, maxSidePx: Int): ByteArray = synchronized(lock) {
        check(!closed) { "PDF closed" }
        renderer.openPage(index).use { page ->
            val left = box.left * page.width
            val top = box.top * page.height
            val regionWidth = (box.width * page.width).coerceAtLeast(1f)
            val regionHeight = (box.height * page.height).coerceAtLeast(1f)
            // Up to 6x (432 dpi) so small equations stay sharp, limited by the size Claude accepts.
            val scale = min(6f, min(maxSidePx / regionWidth, maxSidePx / regionHeight))
            val bitmap = Bitmap.createBitmap(
                (regionWidth * scale).roundToInt().coerceAtLeast(1), (regionHeight * scale).roundToInt().coerceAtLeast(1),
                Bitmap.Config.ARGB_8888,
            )
            bitmap.eraseColor(android.graphics.Color.WHITE)
            val matrix = Matrix().apply {
                setScale(scale, scale)
                postTranslate(-left * scale, -top * scale)
            }
            page.render(bitmap, null, matrix, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
            ByteArrayOutputStream().use { out ->
                bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
                bitmap.recycle()
                out.toByteArray()
            }
        }
    }

    // PdfBox reads the page's characters and drawings; it is opened only when explain mode is used.
    private val analyzerLock = Any()
    private var analyzer: AndroidPageAnalyzer? = null

    override fun outline(): List<OutlineItem> = synchronized(analyzerLock) {
        if (closed) return emptyList()
        val reader = analyzer ?: AndroidPageAnalyzer(file).also { analyzer = it }
        reader.outline()
    }

    override fun analyze(index: Int): PageAnalysis? = synchronized(analyzerLock) {
        if (closed) return null
        val reader = analyzer ?: AndroidPageAnalyzer(file).also { analyzer = it }
        reader.analyze(index)
    }

    override fun close() {
        synchronized(lock) {
            if (!closed) {
                closed = true
                renderer.close()
                descriptor.close()
            }
        }
        synchronized(analyzerLock) {
            runCatching { analyzer?.close() }
            analyzer = null
        }
    }
}
