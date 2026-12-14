package com.opennote.app

import androidx.core.graphics.scale
import androidx.core.graphics.createBitmap
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color as AndroidColor
import android.graphics.RectF
import android.graphics.pdf.PdfDocument
import android.net.Uri
import android.util.Base64
import android.util.LruCache
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.exifinterface.media.ExifInterface
import androidx.core.graphics.withTranslation
import com.google.android.gms.common.moduleinstall.InstallStatusListener
import com.google.android.gms.common.moduleinstall.ModuleInstall
import com.google.android.gms.common.moduleinstall.ModuleInstallRequest
import com.google.android.gms.common.moduleinstall.ModuleInstallStatusUpdate.InstallState
import com.google.android.gms.tasks.TaskCompletionSource
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.segmentation.subject.SubjectSegmenter
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.util.concurrent.TimeUnit
import kotlin.math.roundToInt


// Room for at least two full-resolution PDF pages (about 22 MB each), so neighbouring pages in
// continuous view are not decoded again on every redraw. Scaled to the app's heap.
private val bitmapCache = object : LruCache<String, Bitmap>(
    (Runtime.getRuntime().maxMemory() / 8).coerceIn(24L * 1024 * 1024, 96L * 1024 * 1024).toInt()) {
    override fun sizeOf(key: String, value: Bitmap) = value.allocationByteCount
}
// The lock only guards the cache itself: decoding a page image takes tens of milliseconds and must not
// make the drawing thread wait for a background decode of another page.
internal fun imageBitmap(encoded: String): Bitmap? = cachedImageBitmap(encoded) ?: decodeImageBitmap(encoded)

internal fun cachedImageBitmap(encoded: String): Bitmap? = synchronized(bitmapCache) { bitmapCache.get(encoded) }

private fun decodeImageBitmap(encoded: String): Bitmap? = runCatching {
    val bytes = Base64.decode(encoded, Base64.NO_WRAP)
    val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
    require(options.outWidth in 1..4096 && options.outHeight in 1..4096)
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
}.getOrNull()?.let { decoded -> synchronized(bitmapCache) { bitmapCache.get(encoded) ?: decoded.also { bitmapCache.put(encoded, it) } } }

/** Room left in the image cache for pages that are not on screen yet (about two A4 PDF pages need 45 MB). */
internal fun imageCacheHasRoomForNeighbours(): Boolean = bitmapCache.maxSize() >= 72 * 1024 * 1024

private val imageDecoder = java.util.concurrent.Executors.newFixedThreadPool(2) { task ->
    Thread(task, "OpenNote image decode").apply { isDaemon = true; priority = Thread.NORM_PRIORITY - 1 }
}
private val pendingImageDecodes: MutableSet<String> = java.util.concurrent.ConcurrentHashMap.newKeySet()
private val mainThread = android.os.Handler(android.os.Looper.getMainLooper())

/** Increases whenever a background decode finishes, so canvases that skipped a missing image draw again. */
internal val decodedImageVersion = androidx.compose.runtime.mutableIntStateOf(0)

/**
 * Decodes an embedded image off the main thread. A PDF page at 240 dpi is a 2000 x 2800 WebP stored as
 * Base64 text; decoding it while drawing made the first frame of a page jump take 100-200 ms.
 */
internal fun prefetchImageBitmap(encoded: String) {
    PdfSource.parse(encoded)?.let { PdfTiles.preview(it); return }
    if (encoded.isEmpty() || cachedImageBitmap(encoded) != null || !pendingImageDecodes.add(encoded)) return
    imageDecoder.execute {
        try {
            // Uploading the texture now keeps that cost out of the first frame that shows the page.
            decodeImageBitmap(encoded)?.prepareToDraw()
        } finally {
            pendingImageDecodes.remove(encoded)
            mainThread.post { decodedImageVersion.intValue++ }
        }
    }
}

/** Text and image objects share the same undo, lasso and layer model as ink. */
fun DrawScope.drawMedia(ink: Ink, view: PageViewport): Boolean {
    if (ink.tool != InkTool.TEXT && ink.tool != InkTool.IMAGE && ink.tool != InkTool.AUDIO && ink.tool != InkTool.TABLE &&
        ink.tool != InkTool.STICKY && ink.tool != InkTool.VIDEO) return false
    if (ink.points.size < 4) return true
    val corners = ink.points.take(4).map { view.toScreen(InkPoint(it.x*view.pageSize.width,it.y*view.pageSize.height)) }
    val a = corners[0]; val b = corners[1]; val d = corners[3]
    val width = kotlin.math.hypot(b.x-a.x,b.y-a.y)
    val height = kotlin.math.hypot(d.x-a.x,d.y-a.y)
    if (width < 0.1f || height < 0.1f) return true
    val matrix = android.graphics.Matrix()
    if (!matrix.setPolyToPoly(floatArrayOf(0f,0f,width,0f,width,height,0f,height),0,
            corners.flatMap { listOf(it.x,it.y) }.toFloatArray(),0,4)) return true
    val native = drawContext.canvas.nativeCanvas
    val save = native.save()
    try {
        native.concat(matrix)
        if (ink.tool == InkTool.STICKY) {
            val paper = ink.fillColor ?: STICKY_COLORS.first()
            // Fade the whole paper, including its header, fold and shadow, as one surface.
            val paperLayer = native.saveLayerAlpha(-16f, -16f, width + 16f, height + 16f, paper ushr 24)
            drawStickyPaper(native, paper or 0xFF000000.toInt(), width, height, view.scale, ink.isFoldedSticky)
            if (!ink.isFoldedSticky && ink.stickyAuthor.isNotBlank()) {
                val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
                    color = 0x99000000.toInt()
                    textSize = minOf(12f * view.scale, height * .08f, width * .08f).coerceAtLeast(1f)
                }
                val author = ink.stickyAuthor
                val count = paint.breakText(author, true, width * .82f, null)
                val label = if (count < author.length) author.take((count - 1).coerceAtLeast(0)) + "…" else author
                native.drawText(label, width * .06f, height - maxOf(paint.fontMetrics.descent, height * .035f), paint)
            }
            native.restoreToCount(paperLayer)
            return true
        }
        native.clipRect(0f,0f,width,height)
        if (ink.tool == InkTool.VIDEO) {
            VideoMedia.draw(native, ink, width, height)
        } else if (ink.tool == InkTool.TABLE) {
            ink.table?.let { drawTableContent(native, it, ink, width, height, view.scale) }
        } else if (ink.tool == InkTool.IMAGE) {
            val pdf = PdfSource.parse(ink.image)
            if (pdf != null) {
                PdfTiles.draw(native, pdf, width, height)
                ink.attachedFile?.let { drawPdfCardLabel(native, it, width, height) }
            }
            else imageBitmap(ink.image)?.let { bitmap ->
                native.drawBitmap(bitmap,null,RectF(0f,0f,width,height),
                    android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG or android.graphics.Paint.FILTER_BITMAP_FLAG).apply {
                        alpha = (ink.opacity.coerceIn(0f, 1f) * 255).roundToInt()
                    })
            }
        } else {
            ink.textStyle.background?.let { background ->
                val radius = minOf(width, height) / 2 * ink.textStyle.backgroundRounding
                native.drawRoundRect(0f,0f,width,height,radius,radius,android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { color = background })
            }
            // Layout in page units, then scale, so exports and word hit testing share exact line breaks.
            native.scale(view.scale, view.scale)
            val inset = ink.textStyle.inset(width / view.scale, height / view.scale)
            native.translate(inset, inset)
            textBoxLayout(ink, (width / view.scale).roundToInt().coerceAtLeast(1), height / view.scale).draw(native)
        }
    } finally { native.restoreToCount(save) }
    return true
}

internal fun Bitmap.encoded(): String = ByteArrayOutputStream().use {
    val maximum = 3 * 1024 * 1024
    var working = this
    try {
        check(working.compress(Bitmap.CompressFormat.PNG, 100, it)) { "Could not encode image" }
        // JPEG destroys cutout/crop transparency. Keep alpha images as PNG and reduce their
        // pixel dimensions only when needed to fit the document's embedded image limit.
        if (hasAlpha()) {
            while (it.size() > maximum) {
                val width = (working.width * .8f).toInt().coerceAtLeast(1)
                val height = (working.height * .8f).toInt().coerceAtLeast(1)
                require(width < working.width || height < working.height) { "Image is too large" }
                val smaller = working.scale(width, height, true)
                if (working !== this) working.recycle()
                working = smaller
                it.reset()
                check(working.compress(Bitmap.CompressFormat.PNG, 100, it)) { "Could not encode image" }
            }
        } else if (it.size() > 2 * 1024 * 1024) {
            it.reset()
            check(compress(Bitmap.CompressFormat.JPEG, 88, it)) { "Could not encode image" }
        }
        require(it.size() <= maximum) { "Image is too large" }
        Base64.encodeToString(it.toByteArray(), Base64.NO_WRAP)
    } finally {
        if (working !== this) working.recycle()
    }
}

private fun InputStream.copyLimited(output: OutputStream, maximum: Long) {
    val buffer = ByteArray(8192); var total = 0L
    while (true) {
        val count = read(buffer); if (count < 0) break
        total += count; require(total <= maximum) { "File exceeds the import size limit" }
        output.write(buffer, 0, count)
    }
}

object NoteFiles {
    private fun <T> withLocalFile(context: Context, uri: Uri, action: (File) -> T): T {
        val file = File.createTempFile("note-import-", ".tmp", context.cacheDir)
        try {
            requireNotNull(context.contentResolver.openInputStream(uri)).use { input ->
                file.outputStream().use { input.copyLimited(it, 1024L * 1024 * 1024) }
            }
            return action(file)
        } finally { file.delete() }
    }
    /**
     * Removes a picture's background with ML Kit subject segmentation (on the device; Google Play
     * services fetches the model once). The picture is trimmed to what is left and keeps its place,
     * size and turn on the page.
     */
    fun removeBackground(context: Context, ink: Ink): Ink {
        require(ink.tool == InkTool.IMAGE && !ink.locked && ink.points.size >= 4) { "Select an unlocked picture" }
        val source = requireNotNull(imageBitmap(ink.image)) { "Could not decode image" }
        val options = com.google.mlkit.vision.segmentation.subject.SubjectSegmenterOptions.Builder().enableForegroundBitmap().build()
        fun createSegmenter() = com.google.mlkit.vision.segmentation.subject.SubjectSegmentation.getClient(options)
        var segmenter = createSegmenter()
        val foreground = try {
            if (prepareBackgroundRemover(context, segmenter)) {
                // A fresh client initializes against the installed model after a first-use download.
                val replacement = createSegmenter()
                segmenter.close()
                segmenter = replacement
            }
            val result = runCatching {
                com.google.android.gms.tasks.Tasks.await(segmenter.process(com.google.mlkit.vision.common.InputImage.fromBitmap(source, 0)),
                    90, java.util.concurrent.TimeUnit.SECONDS)
            }.getOrElse { error ->
                // The first time, Google Play services may still be fetching the model.
                throw IllegalStateException(if (error.message.orEmpty().contains("download", ignoreCase = true))
                    "The background remover is still being downloaded. Try again in a minute." else error.message ?: "Background removal failed")
            }
            requireNotNull(result.getForegroundBitmap()) { "No subject was found in this picture" }
        } finally { segmenter.close() }
        try { return trimBackgroundResult(ink, foreground) }
        finally { if (foreground !== source) foreground.recycle() }
    }

    private fun prepareBackgroundRemover(context: Context, segmenter: SubjectSegmenter): Boolean {
        val client = ModuleInstall.getClient(context)
        val ready = TaskCompletionSource<Unit>()
        var requested = false
        val listener = InstallStatusListener { update ->
            when (update.installState) {
                InstallState.STATE_COMPLETED -> ready.trySetResult(Unit)
                InstallState.STATE_FAILED, InstallState.STATE_CANCELED ->
                    ready.trySetException(IllegalStateException("Google Play services could not download the model."))
            }
        }
        try {
            if (Tasks.await(client.areModulesAvailable(segmenter), 10, TimeUnit.SECONDS).areModulesAvailable()) return false
            val request = ModuleInstallRequest.newBuilder().addApi(segmenter).setListener(listener).build()
            requested = true
            val accepted = Tasks.await(client.installModules(request), 15, TimeUnit.SECONDS)
            if (!accepted.areModulesAlreadyInstalled()) Tasks.await(ready.task, 60, TimeUnit.SECONDS)
            return true
        } catch (error: Exception) {
            throw IllegalStateException("Could not prepare background removal. Check the connection and try again.", error)
        } finally {
            if (requested) client.unregisterListener(listener)
        }
    }

    /** Keep soft alpha edges and the original placement; the caller owns the bitmap. */
    internal fun trimBackgroundResult(ink: Ink, foreground: Bitmap): Ink {
            // Trim the empty margins left around the subject.
            val w = foreground.width; val h = foreground.height
            val row = IntArray(w)
            var left = w; var top = h; var right = -1; var bottom = -1
            for (y in 0 until h) {
                foreground.getPixels(row, 0, w, 0, y, w, 1)
                for (x in 0 until w) if ((row[x] ushr 24) > 0) {
                    if (x < left) left = x; if (x > right) right = x
                    if (y < top) top = y; bottom = y
                }
            }
            require(right >= left && bottom >= top) { "No subject was found in this picture" }
            val trimmed = Bitmap.createBitmap(foreground, left, top, right - left + 1, bottom - top + 1)
            val encoded = try { trimmed.encoded() }
                finally { if (trimmed !== foreground) trimmed.recycle() }
            return ink.withImageEdit(encoded, ImageCrop(
                left / w.toFloat(), top / h.toFloat(), (right + 1) / w.toFloat(), (bottom + 1) / h.toFloat()))
    }

    fun cropImage(ink: Ink, crop: ImageCrop): Ink {
        require(ink.tool == InkTool.IMAGE && !ink.locked) { "Select an unlocked image" }
        val source = requireNotNull(imageBitmap(ink.image)) { "Could not decode image" }
        val left = (crop.left*source.width).toInt().coerceIn(0,source.width-1)
        val top = (crop.top*source.height).toInt().coerceIn(0,source.height-1)
        val right = kotlin.math.ceil(crop.right * source.width).toInt().coerceIn(left+1,source.width)
        val bottom = kotlin.math.ceil(crop.bottom * source.height).toInt().coerceIn(top+1,source.height)
        val bitmap = Bitmap.createBitmap(source,left,top,right-left,bottom-top)
        // Ellipse and freeform crops keep only the inside of the shape; the rest becomes transparent.
        val shaped = if (crop.shape == CropShape.RECTANGLE) bitmap else {
            val out = createBitmap(bitmap.width, bitmap.height, Bitmap.Config.ARGB_8888)
            val canvas = android.graphics.Canvas(out)
            val mask = android.graphics.Path().apply {
                fillType = android.graphics.Path.FillType.EVEN_ODD
                if (crop.shape == CropShape.ELLIPSE) addOval(RectF(0f, 0f, out.width.toFloat(), out.height.toFloat()), android.graphics.Path.Direction.CW)
                else crop.outline.forEachIndexed { i, p ->
                    val x = p.x * source.width - left; val y = p.y * source.height - top
                    if (i == 0) moveTo(x, y) else lineTo(x, y)
                }
                close()
            }
            val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG or android.graphics.Paint.FILTER_BITMAP_FLAG)
            canvas.drawPath(mask, paint)
            paint.xfermode = android.graphics.PorterDuffXfermode(android.graphics.PorterDuff.Mode.SRC_IN)
            canvas.drawBitmap(bitmap, 0f, 0f, paint)
            out
        }
        try {
            val actual = ImageCrop(left.toFloat()/source.width,top.toFloat()/source.height,
                right.toFloat()/source.width,bottom.toFloat()/source.height)
            return ink.withImageEdit(shaped.encoded(), actual)
        } finally {
            if (shaped !== bitmap) shaped.recycle()
            if (bitmap !== source) bitmap.recycle()
        }
    }
    fun image(context: Context, uri: Uri, pageSize: PageSize = PageSize()): Ink = withLocalFile(context, uri) { file ->
        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path, options)
        require(options.outWidth > 0 && options.outHeight > 0) { "Unsupported image" }
        var sample = 1
        while (maxOf(options.outWidth, options.outHeight) / sample > 1600) sample *= 2
        options.inJustDecodeBounds = false; options.inSampleSize = sample
        val decoded = requireNotNull(BitmapFactory.decodeFile(file.path, options)) { "Could not read image" }
        val orientation = runCatching {
            ExifInterface(file.path).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
        }.getOrDefault(1)
        val bitmap = orientImage(decoded,orientation)
        if (bitmap !== decoded) decoded.recycle()
        try {
            val ratio = bitmap.height.toFloat() / bitmap.width
            val w = minOf(0.7f, 0.7f * pageSize.height / (pageSize.width * ratio))
            val h = w * pageSize.width * ratio / pageSize.height
            Ink(objectPoints(0.15f, 0.15f, 0.15f+w, 0.15f+h), AndroidColor.BLACK, 1f,
                InkTool.IMAGE, image = bitmap.encoded())
        } finally { bitmap.recycle() }
    }
    /** Native PDF parsing and rendering are isolated from the editor process. */
    fun pdfPageCount(context: Context, uri: Uri): Int = PdfImportClient.pageCount(context, uri)

    fun pdf(context: Context, uri: Uri, pageIndices: List<Int>? = null, includePageLinks: Boolean = true,
        onProgress: (Int, Int) -> Unit = { _, _ -> }): Notebook =
        PdfDocumentImport.read(context, uri, pageIndices, uri.lastPathSegment ?: "Imported PDF", progress = onProgress).notebook

    private fun render(page: NoteDocument, canvas: android.graphics.Canvas, width: Int, height: Int, includeBackground: Boolean = true) {
        CanvasDrawScope().draw(Density(1f), LayoutDirection.Ltr, Canvas(canvas), Size(width.toFloat(), height.toFloat())) {
            val fitted = PageViewport(width.toFloat(), height.toFloat(), zoom = 1f / 0.96f, pageSize = page.pageSize)
            drawPageContent(page, fitted, includeBackground)
        }
    }
    private fun DrawScope.drawPageContent(page: NoteDocument, view: PageViewport, includeBackground: Boolean) {
        if (includeBackground) {
            drawRect(androidx.compose.ui.graphics.Color(page.paperStyle.color),
                androidx.compose.ui.geometry.Offset(view.left, view.top),
                Size(page.pageSize.width * view.scale, page.pageSize.height * view.scale))
            drawPageTemplate(page.template, view, page.paperStyle)
        }
        screenshotStrokes(page, includeBackground).forEach { drawPageInk(it, view, 0.25f) }
    }

    /**
     * A whole page drawn as a picture for placing on another page: about [longSide] pixels on its
     * longer side, on white paper. Returns the encoded picture and its width / height.
     */
    fun pagePicture(page: NoteDocument, longSide: Int = 1600): Pair<String, Float> {
        val aspect = page.pageSize.width / page.pageSize.height
        val w = (if (aspect >= 1f) longSide else (longSide * aspect).roundToInt()).coerceAtLeast(1)
        val h = (if (aspect >= 1f) (longSide / aspect).roundToInt() else longSide).coerceAtLeast(1)
        val bitmap = createBitmap(w, h, Bitmap.Config.ARGB_8888)
        try {
            val native = android.graphics.Canvas(bitmap)
            native.drawColor(android.graphics.Color.WHITE)
            render(page, native, w, h)
            return bitmap.encoded() to w.toFloat() / h
        } finally { bitmap.recycle() }
    }

    /** Render the clipped page at about twice screen resolution without allocating a full-page bitmap. */
    fun screenshot(page: NoteDocument, region: ScreenshotRegion, includeBackground: Boolean, output: OutputStream): Bitmap {
        val bitmap = createBitmap(region.width, region.height, Bitmap.Config.ARGB_8888)
        try {
            val fullW = page.pageSize.width * region.pixelsPerUnit
            val fullH = page.pageSize.height * region.pixelsPerUnit
            val native = android.graphics.Canvas(bitmap)
            native.translate(-region.left * fullW, -region.top * fullH)
            native.clipPath(android.graphics.Path().apply {
                region.outline.forEachIndexed { i, p ->
                    if (i == 0) moveTo(p.x * fullW, p.y * fullH) else lineTo(p.x * fullW, p.y * fullH)
                }
                close()
            })
            CanvasDrawScope().draw(Density(1f), LayoutDirection.Ltr, Canvas(native), Size(fullW, fullH)) {
                drawPageContent(page, PageViewport(fullW, fullH, zoom = 1f / 0.96f, pageSize = page.pageSize), includeBackground)
            }
            check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, output))
            // The dialog needs only a small preview; keep the shared PNG at the requested resolution.
            val factor = minOf(1f, 900f / maxOf(bitmap.width, bitmap.height))
            return if (factor < 1f) bitmap.scale((bitmap.width * factor).roundToInt().coerceAtLeast(1), (bitmap.height * factor).roundToInt().coerceAtLeast(1), true)
                .also { bitmap.recycle() } else bitmap
        } catch (error: Throwable) { bitmap.recycle(); throw error }
    }

    /** Writes every page as a vector PDF page; [onPage] reports how many pages are done. */
    fun exportPdf(book: Notebook, output: OutputStream, onPage: (Int) -> Unit = {}, scale: Float = 1f) {
        require(scale.isFinite() && scale in 0.25f..4f)
        if (book.pages.any { it.pdfSource() != null }) {
            exportOriginalPdf(book, output, onPage, scale) { note, destination, includeBackground ->
                val overlay = PdfDocument()
                try {
                    val w = (note.pageSize.widthMm * 72 / 25.4f).roundToInt().coerceAtLeast(1)
                    val h = (note.pageSize.heightMm * 72 / 25.4f).roundToInt().coerceAtLeast(1)
                    val page = overlay.startPage(PdfDocument.PageInfo.Builder(w, h, 1).create())
                    render(note, page.canvas, w, h, includeBackground)
                    overlay.finishPage(page)
                    overlay.writeTo(destination)
                } finally { overlay.close() }
            }
            return
        }
        val pdf = PdfDocument()
        try {
            book.pages.forEachIndexed { index, document ->
                val width = (document.pageSize.widthMm*72f/25.4f*scale).roundToInt().coerceAtLeast(1)
                val height = (document.pageSize.heightMm*72f/25.4f*scale).roundToInt().coerceAtLeast(1)
                val page = pdf.startPage(PdfDocument.PageInfo.Builder(width,height,index+1).create())
                try { render(document,page.canvas,width,height) } finally { pdf.finishPage(page) }
                onPage(index + 1)
            }
            pdf.writeTo(output)
        } finally { pdf.close() }
    }
    fun recognizeText(page: NoteDocument): String {
        val dimensions = rasterDimensions(page.pageSize)
        val bitmap = createBitmap(dimensions.first, dimensions.second, Bitmap.Config.ARGB_8888)
        val recognizer = com.google.mlkit.vision.text.TextRecognition.getClient(
            com.google.mlkit.vision.text.latin.TextRecognizerOptions.DEFAULT_OPTIONS)
        try {
            render(page, android.graphics.Canvas(bitmap), bitmap.width, bitmap.height)
            val image = com.google.mlkit.vision.common.InputImage.fromBitmap(bitmap, 0)
            return com.google.android.gms.tasks.Tasks.await(recognizer.process(image), 60, java.util.concurrent.TimeUnit.SECONDS).text
        } finally { recognizer.close(); bitmap.recycle() }
    }
    /** Render only selected objects, then trim transparent margins without clipping thick ink. */
    fun exportSelectionPng(page: NoteDocument, output: OutputStream) {
        require(page.strokes.isNotEmpty()) { "Select content to share" }
        val (width, height) = rasterDimensions(page.pageSize)
        val bitmap = createBitmap(width, height, Bitmap.Config.ARGB_8888)
        try {
            CanvasDrawScope().draw(Density(1f), LayoutDirection.Ltr,
                Canvas(android.graphics.Canvas(bitmap)), Size(width.toFloat(), height.toFloat())) {
                val view = PageViewport(width.toFloat(), height.toFloat(), zoom = 1f / 0.96f, pageSize = page.pageSize)
                page.shownStrokes().forEach { drawPageInk(it, view, 0.25f) }
            }
            val row = IntArray(width)
            var left = width; var top = height; var right = -1; var bottom = -1
            for (y in 0 until height) {
                bitmap.getPixels(row, 0, width, 0, y, width, 1)
                for (x in row.indices) if ((row[x] ushr 24) != 0) {
                    left = minOf(left, x); right = maxOf(right, x)
                    top = minOf(top, y); bottom = maxOf(bottom, y)
                }
            }
            require(right >= left) { "Selected content has no visible pixels" }
            left = (left - 4).coerceAtLeast(0); top = (top - 4).coerceAtLeast(0)
            right = (right + 4).coerceAtMost(width - 1); bottom = (bottom + 4).coerceAtMost(height - 1)
            val cropped = Bitmap.createBitmap(bitmap, left, top, right - left + 1, bottom - top + 1)
            try { check(cropped.compress(Bitmap.CompressFormat.PNG, 100, output)) }
            finally { if (cropped !== bitmap) cropped.recycle() }
        } finally { bitmap.recycle() }
    }

    /**
     * One page as a picture: PNG at a higher resolution when [quality] is preferred, otherwise a
     * smaller JPEG. [scale] enlarges or shrinks the picture.
     */
    fun exportImage(page: NoteDocument, output: OutputStream, quality: Boolean, scale: Float = 1f) {
        val longest = (2262f * scale * (if (quality) 1.5f else 1f)).roundToInt().coerceIn(256, 4096)
        val dimensions = rasterDimensions(page.pageSize, longest)
        val bitmap = createBitmap(dimensions.first, dimensions.second, Bitmap.Config.ARGB_8888)
        try {
            render(page, android.graphics.Canvas(bitmap), bitmap.width, bitmap.height)
            check(if (quality) bitmap.compress(Bitmap.CompressFormat.PNG, 100, output)
                else bitmap.compress(Bitmap.CompressFormat.JPEG, 88, output))
        } finally { bitmap.recycle() }
    }
    /**
     * The part of [page] inside [outline] (normalized page points) as a new picture laid exactly over
     * that area: pictures, PDF pages and ink, without the paper and its lines, transparent outside
     * the outline. The original objects are not changed.
     */
    fun clipRegion(page: NoteDocument, outline: List<InkPoint>): Ink {
        require(outline.size >= 3) { "Draw around the part to clip" }
        val l = outline.minOf { it.x }.coerceIn(0f, 1f); val r = outline.maxOf { it.x }.coerceIn(0f, 1f)
        val t = outline.minOf { it.y }.coerceIn(0f, 1f); val b = outline.maxOf { it.y }.coerceIn(0f, 1f)
        val regionW = (r - l) * page.pageSize.width; val regionH = (b - t) * page.pageSize.height
        require(regionW >= 5f && regionH >= 5f) { "Draw around a larger area" }
        // Up to 1600 pixels on the long side, and never more detail than 4 pixels per page unit.
        val perUnit = minOf(1600f / maxOf(regionW, regionH), 4f)
        val bitmap = createBitmap((regionW * perUnit).roundToInt().coerceAtLeast(1), (regionH * perUnit).roundToInt().coerceAtLeast(1), Bitmap.Config.ARGB_8888)
        try {
            val fullW = page.pageSize.width * perUnit; val fullH = page.pageSize.height * perUnit
            val canvas = android.graphics.Canvas(bitmap)
            canvas.translate(-l * fullW, -t * fullH)
            canvas.clipPath(android.graphics.Path().apply {
                outline.forEachIndexed { i, p -> if (i == 0) moveTo(p.x * fullW, p.y * fullH) else lineTo(p.x * fullW, p.y * fullH) }
                close()
            })
            // At this zoom the page exactly fills fullW × fullH.
            val view = PageViewport(fullW, fullH, zoom = 1f / 0.96f, pageSize = page.pageSize)
            CanvasDrawScope().draw(Density(1f), LayoutDirection.Ltr, Canvas(canvas), Size(fullW, fullH)) {
                page.shownStrokes().forEach { drawPageInk(it, view, 0.25f) }
            }
            return Ink(objectPoints(l, t, r, b), AndroidColor.BLACK, 1f, InkTool.IMAGE, image = bitmap.encoded())
        } finally { bitmap.recycle() }
    }
    /** Several pages as pictures in one ZIP file, named by page number. */
    fun exportImagesZip(pages: List<Pair<Int, NoteDocument>>, output: OutputStream, quality: Boolean, scale: Float, onPage: (Int) -> Unit) {
        java.util.zip.ZipOutputStream(output).use { zip ->
            pages.forEachIndexed { done, (number, page) ->
                zip.putNextEntry(java.util.zip.ZipEntry("page-${number + 1}.${if (quality) "png" else "jpg"}"))
                exportImage(page, zip, quality, scale)
                zip.closeEntry()
                onPage(done + 1)
            }
        }
    }
    fun exportPng(page: NoteDocument, output: OutputStream) {
        val dimensions = rasterDimensions(page.pageSize)
        val bitmap = createBitmap(dimensions.first, dimensions.second, Bitmap.Config.ARGB_8888)
        try {
            render(page, android.graphics.Canvas(bitmap), bitmap.width, bitmap.height)
            check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, output))
        } finally { bitmap.recycle() }
    }
}

/** Android EXIF orientation values 1–8, applied before an image receives its page frame. */
fun orientImage(source: Bitmap, orientation: Int): Bitmap {
    val matrix = android.graphics.Matrix()
    when (orientation) {
        2 -> matrix.setScale(-1f,1f)
        3 -> matrix.setRotate(180f)
        4 -> matrix.setScale(1f,-1f)
        5 -> { matrix.setRotate(90f);matrix.postScale(-1f,1f) }
        6 -> matrix.setRotate(90f)
        7 -> { matrix.setRotate(-90f);matrix.postScale(-1f,1f) }
        8 -> matrix.setRotate(270f)
        else -> return source
    }
    return Bitmap.createBitmap(source,0,0,source.width,source.height,matrix,true)
}

/**
 * A sticky note's paper: a soft shadow, the coloured square, a slightly darker bar along the top
 * with the fold button (–) at its right end, and a folded bottom-right corner. A folded note is a
 * small coloured paper icon with the same folded corner.
 */
private fun drawStickyPaper(native: android.graphics.Canvas, paper: Int, width: Float, height: Float, scale: Float, folded: Boolean) {
    fun darker(f: Float) = (0xFF shl 24) or (((paper shr 16 and 0xFF) * f).toInt() shl 16) or
        (((paper shr 8 and 0xFF) * f).toInt() shl 8) or ((paper and 0xFF) * f).toInt()
    val fill = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
    val shadow = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { color = 0x1F000000 }
    val lift = (2.5f * scale).coerceIn(1f, 8f)
    if (folded) {
        val unit = minOf(width, height)
        val inset = unit * 0.04f
        val radius = unit * 0.15f
        val fold = unit * 0.27f
        val right = width - inset
        val bottom = height - inset
        val body = android.graphics.Path().apply {
            moveTo(inset + radius, inset)
            lineTo(right - radius, inset); quadTo(right, inset, right, inset + radius)
            lineTo(right, bottom - fold); lineTo(right - fold, bottom)
            lineTo(inset + radius, bottom); quadTo(inset, bottom, inset, bottom - radius)
            lineTo(inset, inset + radius); quadTo(inset, inset, inset + radius, inset)
            close()
        }
        native.withTranslation(lift * 0.3f, lift * 0.6f) {
            drawPath(body, shadow)
        }
        native.drawPath(body, fill.apply { color = paper })
        val corner = android.graphics.Path().apply {
            moveTo(right, bottom - fold); lineTo(right - fold, bottom - fold); lineTo(right - fold, bottom); close()
        }
        native.drawPath(corner, fill.apply { color = darker(0.74f) })
        native.drawPath(body, fill.apply { style = android.graphics.Paint.Style.STROKE; strokeWidth = 2 * inset; color = darker(0.65f) })
        return
    }
    val fold = stickyFold(width, height)
    native.drawRect(lift * 0.4f, lift, width + lift * 0.4f, height + lift, shadow)
    val body = android.graphics.Path().apply {
        moveTo(0f, 0f); lineTo(width, 0f); lineTo(width, height - fold); lineTo(width - fold, height); lineTo(0f, height); close()
    }
    native.drawPath(body, fill.apply { color = paper })
    // The bar along the top: drag it to move the note, or tap its "–" to fold the note.
    val pxPerMm = scale / 0.21f
    val bar = stickyBarHeight(height / pxPerMm) * pxPerMm
    native.drawRect(0f, 0f, width, bar, android.graphics.Paint().apply { color = darker(0.93f) })
    val minus = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
        strokeWidth = (bar * 0.12f).coerceAtLeast(1f); strokeCap = android.graphics.Paint.Cap.ROUND; color = darker(0.5f)
    }
    val cx = width - bar * 0.8f
    native.drawLine(cx - bar * 0.25f, bar / 2, cx + bar * 0.25f, bar / 2, minus)
    val grip = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { color = darker(0.7f) }
    listOf(-1, 0, 1).forEach { native.drawCircle(width / 2 + it * bar * 0.3f, bar / 2, (bar * 0.07f).coerceAtLeast(0.8f), grip) }
    val corner = android.graphics.Path().apply { moveTo(width, height - fold); lineTo(width - fold, height - fold); lineTo(width - fold, height); close() }
    native.drawPath(corner, android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { color = darker(0.82f) })
}
