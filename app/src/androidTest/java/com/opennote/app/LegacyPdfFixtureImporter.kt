package com.opennote.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color as AndroidColor
import android.graphics.RectF
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.ParcelFileDescriptor
import androidx.core.graphics.createBitmap
import java.io.File
import kotlin.math.roundToInt

/** The previous importer is retained only as a reference for small generated device fixtures. */
internal object LegacyPdfFixtureImporter {
    private fun <T> withLocalFile(context: Context, uri: Uri, action: (File) -> T): T {
        val file = File.createTempFile("legacy-pdf-fixture-", ".pdf", context.cacheDir)
        try {
            requireNotNull(context.contentResolver.openInputStream(uri)).use { source -> file.outputStream().use(source::copyTo) }
            return action(file)
        } finally { file.delete() }
    }
    /** Each PDF page is flattened at import resolution and protected from the eraser. */
    /** Seekable providers can be rendered directly, avoiding two copies of a large PDF in cache. */
    private fun <T> withPdfRenderer(context: Context, uri: Uri, action: (PdfRenderer, File?) -> T): T {
        val descriptor = requireNotNull(context.contentResolver.openFileDescriptor(uri, "r")) { "Cannot open PDF" }
        val seekable = try { android.system.Os.lseek(descriptor.fileDescriptor, 0, android.system.OsConstants.SEEK_CUR); true }
            catch (_: android.system.ErrnoException) { false }
        if (seekable) return descriptor.use { PdfRenderer(it).use { renderer -> action(renderer, null) } }
        descriptor.close()
        return withLocalFile(context, uri) { file ->
            PdfRenderer(ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)).use { action(it, file) }
        }
    }
    fun pdfPageCount(context: Context,uri: Uri): Int = withPdfRenderer(context,uri) { renderer, _ ->
            renderer.pageCount.also { count -> require(count in 1..10000) { "PDF must contain 1–10000 pages" } }
    }
    fun pdf(context: Context, uri: Uri, pageIndices: List<Int>? = null, includePageLinks: Boolean = true,
        onProgress: (Int, Int) -> Unit = { _, _ -> }): Notebook =
        withPdfRenderer(context, uri) { renderer, cached ->
            require(renderer.pageCount in 1..10000) { "PDF must contain 1–10000 pages" }
            val selected = pageIndices ?: (0 until renderer.pageCount).toList()
            require(selected.size in 1..NotebookCodec.MAX_PAGES && selected.distinct().size == selected.size && selected.all { it in 0 until renderer.pageCount }) {
                "Select 1–${NotebookCodec.MAX_PAGES} valid PDF pages"
            }
            // The whole import shares one memory budget (Base64 characters). Pages that need less, such as
            // plain text, leave the rest to later pages with photos or dense diagrams.
            var remaining = minOf(48L * 1024 * 1024, Runtime.getRuntime().maxMemory() / 12)
            val hint = PdfEncodingHint()
            val selectedSet = selected.toHashSet()
            val anchors = mutableMapOf<Int, String>()
            fun pageAddress(target: Int): String? {
                if (!includePageLinks || target !in selectedSet) return null
                return pdfPageLink(anchors.getOrPut(target) { java.util.UUID.randomUUID().toString() })
            }
            val navigation = readPdfNavigation(context, uri, cached, selectedSet, includePageLinks,
                readLinks = android.os.Build.VERSION.SDK_INT < 35, pageAddress = ::pageAddress)
            val pages = selected.mapIndexed { order, index ->
                onProgress(order, selected.size)
                renderer.openPage(index).use { page ->
                    // About 240 dpi for A4: sharp at full-screen size on large tablets; shrunk only to fit the budget.
                    val scale = minOf(2000f/page.width, 2800f/page.height)
                    val bitmap = createBitmap((page.width*scale).roundToInt().coerceAtLeast(1), (page.height*scale).roundToInt().coerceAtLeast(1), Bitmap.Config.ARGB_8888)
                    try {
                        bitmap.eraseColor(AndroidColor.WHITE)
                        page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                        val pageBudget = (remaining / (selected.size - order) * 3 / 4)
                            .coerceIn(4096L, PDF_PAGE_MAX_BYTES.toLong()).toInt()
                        val encoded = encodePdfBitmap(bitmap, pageBudget, hint)
                        remaining = (remaining - encoded.length).coerceAtLeast(0L)
                        val pageSize = runCatching { PageSize.millimeters(page.width*25.4f/72f,page.height*25.4f/72f) }
                            .getOrElse { throw IllegalArgumentException("PDF page ${index+1} is outside the supported 21–2100 mm dimensions.",it) }
                        fun pageLink(bounds: RectF, address: String) = PageLink(bounds.left / page.width, bounds.top / page.height,
                            bounds.right / page.width, bounds.bottom / page.height, address)
                        val webLinks = if (android.os.Build.VERSION.SDK_INT >= 35) runCatching {
                            page.linkContents.flatMap { link ->
                                val address = link.uri.toString()
                                if (safeLinkAddress(address)) link.bounds.map { pageLink(it, address) } else emptyList()
                            }
                        }.getOrDefault(emptyList()) else emptyList()
                        val internalLinks = if (includePageLinks && android.os.Build.VERSION.SDK_INT >= 35) runCatching {
                            page.gotoLinks.flatMap { link ->
                                val address = pageAddress(link.destination.pageNumber) ?: return@flatMap emptyList()
                                link.bounds.map { pageLink(it, address) }
                            }
                        }.getOrDefault(emptyList()) else emptyList()
                        val nativeText = if (android.os.Build.VERSION.SDK_INT >= 35) runCatching {
                            val contents = page.textContents
                            val direct = contents.filter { it.bounds.isNotEmpty() }.map { content ->
                                PdfTextBlock(content.text, content.bounds.minOf { it.left } / page.width,
                                    content.bounds.minOf { it.top } / page.height, content.bounds.maxOf { it.right } / page.width,
                                    content.bounds.maxOf { it.bottom } / page.height)
                            }
                            // Some Android PDF engines return raw text without coordinates. Search
                            // those native lines to obtain their actual page bounds before saving.
                            // Searching is slow (one pass over the page per line), so it is only done when the
                            // engine gave no positions at all, and for a limited number of lines.
                            val located = if (direct.isNotEmpty()) emptyList() else contents.filter { it.bounds.isEmpty() }.flatMap { it.text.lines() }
                                .map(String::trim).filter { it.isNotBlank() && it.length <= 2000 }.distinct().take(48)
                                .flatMap { text -> page.searchText(text).mapNotNull { match ->
                                    val bounds = match.bounds
                                    if (bounds.isEmpty()) null else match.textStartIndex to PdfTextBlock(text,
                                        bounds.minOf { it.left } / page.width, bounds.minOf { it.top } / page.height,
                                        bounds.maxOf { it.right } / page.width, bounds.maxOf { it.bottom } / page.height)
                                } }.sortedBy { it.first }.map { it.second }
                            (direct + located).distinct()
                        }.getOrDefault(emptyList()) else emptyList()
                        val ink = Ink(objectPoints(0f,0f,1f,1f), AndroidColor.BLACK,
                            1f, InkTool.IMAGE, image = encoded, locked = true, isBackground = true,
                            text = encodePdfPage(webLinks + internalLinks + navigation.links[index].orEmpty(),
                                nativeText, navigation.bookmarks[index].orEmpty()))
                        NoteDocument(strokes = listOf(ink), undo = emptyList(),pageSize = pageSize)
                    } finally { bitmap.recycle() }
                }
            }
            Notebook(pages.mapIndexed { order, page -> anchors[selected[order]]?.let { page.copy(linkAnchor = it) } ?: page })
        }
}
