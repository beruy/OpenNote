package com.opennote.app

import android.content.Context
import android.net.Uri
import android.os.ParcelFileDescriptor
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.cos.COSDictionary
import com.tom_roush.pdfbox.io.MemoryUsageSetting
import com.tom_roush.pdfbox.io.RandomAccessRead
import com.tom_roush.pdfbox.io.ScratchFile
import com.tom_roush.pdfbox.pdfparser.PDFParser
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.interactive.action.PDActionGoTo
import com.tom_roush.pdfbox.pdmodel.interactive.action.PDActionURI
import com.tom_roush.pdfbox.pdmodel.interactive.annotation.PDAnnotationLink
import com.tom_roush.pdfbox.pdmodel.interactive.documentnavigation.destination.PDNamedDestination
import com.tom_roush.pdfbox.pdmodel.interactive.documentnavigation.destination.PDPageDestination
import com.tom_roush.pdfbox.pdmodel.interactive.documentnavigation.outline.PDOutlineItem
import java.io.File
import java.io.EOFException
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.util.Base64
import java.util.Collections
import java.util.IdentityHashMap
import java.util.UUID

internal const val PDF_BOOKMARK_PREFIX = "pdfbookmarks:v1\n"
internal data class PdfBookmark(val source: String, val order: Int, val parent: Int?, val title: String)
internal data class PdfNavigation(
    val bookmarks: Map<Int, List<PdfBookmark>> = emptyMap(),
    val links: Map<Int, List<PageLink>> = emptyMap()
)

/** Read PDF navigation without rendering pages or buffering the source PDF in memory. */
internal fun readPdfNavigation(
    context: Context, uri: Uri, cached: File?, selected: Set<Int>, includeBookmarks: Boolean,
    readLinks: Boolean, bookmarkSource: String = UUID.randomUUID().toString(),
    scratchDirectory: File = context.cacheDir, sourceDescriptor: (() -> ParcelFileDescriptor)? = null,
    pageAddress: (Int) -> String?
): PdfNavigation {
    if (!includeBookmarks && !readLinks) return PdfNavigation()
    fun read(document: PDDocument): PdfNavigation {
        val pages = document.pages.toList()
        val pageNumbers = IdentityHashMap<COSDictionary, Int>()
        pages.forEachIndexed { index, page -> pageNumbers[page.cosObject] = index }
        val bookmarks = if (includeBookmarks) readPdfBookmarks(document, selected, pageNumbers, bookmarkSource) else emptyMap()
        val links = if (readLinks) selected.associateWith { index ->
            pages.getOrNull(index)?.let { readPdfLinks(document, it, pageNumbers, pageAddress) }.orEmpty()
        } else emptyMap()
        return PdfNavigation(bookmarks, links)
    }
    return try {
        PDFBoxResourceLoader.init(context.applicationContext)
        val memory = MemoryUsageSetting.setupTempFileOnly(1024L * 1024 * 1024).setTempDir(scratchDirectory)
        val source = cached ?: uri.takeIf { it.scheme == "file" }?.path?.let(::File)
        if (source != null && sourceDescriptor == null) PDDocument.load(source, memory).use(::read)
        else {
            val descriptor = sourceDescriptor?.invoke() ?: requireNotNull(context.contentResolver.openFileDescriptor(uri, "r"))
            ParcelFileDescriptor.AutoCloseInputStream(descriptor).use { stream ->
                ScratchFile(memory).use { scratch ->
                    val parser = PDFParser(PdfChannelSource(stream.channel), scratch)
                    parser.parse()
                    parser.pdDocument.use(::read)
                }
            }
        }
    } catch (_: Exception) { PdfNavigation() }
}

private fun readPdfLinks(
    document: PDDocument, page: PDPage, pageNumbers: Map<COSDictionary, Int>, pageAddress: (Int) -> String?
): List<PageLink> {
    val crop = page.cropBox
    val annotations = runCatching { page.annotations }.getOrNull() ?: return emptyList()
    if (!crop.width.isFinite() || !crop.height.isFinite() || crop.width <= 0 || crop.height <= 0) return emptyList()
    var storedLength = 0
    return buildList {
        for (annotation in annotations) {
            if (annotation !is PDAnnotationLink || annotation.isHidden || annotation.isNoView) continue
            val link = runCatching {
                val rect = annotation.rectangle ?: return@runCatching null
                val x1 = ((rect.lowerLeftX - crop.lowerLeftX) / crop.width).coerceIn(0f, 1f)
                val x2 = ((rect.upperRightX - crop.lowerLeftX) / crop.width).coerceIn(0f, 1f)
                val y1 = ((rect.lowerLeftY - crop.lowerLeftY) / crop.height).coerceIn(0f, 1f)
                val y2 = ((rect.upperRightY - crop.lowerLeftY) / crop.height).coerceIn(0f, 1f)
                if (!(x1 < x2 && y1 < y2)) return@runCatching null
                val address = when (val action = annotation.action) {
                    is PDActionURI -> action.uri?.takeIf(::safeLinkAddress)
                    is PDActionGoTo, null -> {
                        val destination = if (action is PDActionGoTo) action.destination else annotation.destination
                        val target = when (destination) {
                            is PDNamedDestination -> document.documentCatalog.findNamedDestinationPage(destination)
                            is PDPageDestination -> destination
                            else -> null
                        }
                        target?.let { (it.page?.cosObject?.let(pageNumbers::get) ?: it.pageNumber) }
                            ?.let(pageAddress)
                    }
                    else -> null
                } ?: return@runCatching null
                when (page.rotation) {
                    90 -> PageLink(y1, x1, y2, x2, address)
                    180 -> PageLink(1f - x2, y1, 1f - x1, y2, address)
                    270 -> PageLink(1f - y2, 1f - x2, 1f - y1, 1f - x1, address)
                    else -> PageLink(x1, 1f - y2, x2, 1f - y1, address)
                }
            }.getOrNull() ?: continue
            // Four fixed-width coordinates, delimiters and the address in the saved representation.
            storedLength += 33 + link.url.length
            if (storedLength > MAX_PDF_METADATA) break
            add(link)
        }
    }
}

/** PDFBox's InputStream loader copies the whole source. Use the provider's seekable handle instead. */
private class PdfChannelSource(private val channel: FileChannel) : RandomAccessRead {
    private val buffer = ByteBuffer.allocate(16 * 1024)
    private var start = 0L
    private var count = 0
    private var position = 0L
    private val size = channel.size()

    private fun buffered(): Boolean {
        if (position >= size) return false
        if (position !in start until start + count) {
            start = position - position % buffer.capacity()
            buffer.clear()
            while (buffer.hasRemaining() && channel.read(buffer, start + buffer.position()) > 0) {
                // A content provider may return fewer bytes than requested.
            }
            count = buffer.position()
        }
        return position < start + count
    }

    override fun read(): Int = if (buffered()) buffer.array()[(position++ - start).toInt()].toInt() and 255 else -1
    override fun read(bytes: ByteArray): Int = read(bytes, 0, bytes.size)
    override fun read(bytes: ByteArray, offset: Int, length: Int): Int {
        var copied = 0
        while (copied < length && buffered()) {
            val index = (position - start).toInt()
            val step = minOf(length - copied, count - index)
            buffer.array().copyInto(bytes, offset + copied, index, index + step)
            position += step
            copied += step
        }
        return if (copied == 0 && length > 0) -1 else copied
    }
    override fun getPosition() = position
    override fun seek(value: Long) { require(value >= 0); position = value }
    override fun length() = size
    override fun isClosed() = !channel.isOpen
    override fun peek(): Int = read().also { if (it >= 0) rewind(1) }
    override fun rewind(bytes: Int) = seek(position - bytes)
    override fun readFully(length: Int) = ByteArray(length).also { if (read(it) != length) throw EOFException() }
    override fun isEOF() = !buffered()
    override fun available() = (size - position).coerceIn(0L, Int.MAX_VALUE.toLong()).toInt()
    override fun close() = channel.close()
}

private fun readPdfBookmarks(
    document: PDDocument, selected: Set<Int>, pageNumbers: Map<COSDictionary, Int>, source: String
): Map<Int, List<PdfBookmark>> {
    val first = document.documentCatalog.documentOutline?.firstChild ?: return emptyMap()
    val pending = ArrayDeque<Pair<PDOutlineItem, Int?>>()
    val visited = Collections.newSetFromMap(IdentityHashMap<COSDictionary, Boolean>())
    val bookmarks = mutableMapOf<Int, MutableList<PdfBookmark>>()
    pending.addLast(first to null)
    while (pending.isNotEmpty() && visited.size < 10_000) {
        val (item, parent) = pending.removeLast()
        if (!visited.add(item.cosObject)) continue
        val index = runCatching { item.findDestinationPage(document)?.cosObject?.let(pageNumbers::get) }.getOrNull()
        val title = item.title.orEmpty().filterNot(Char::isISOControl).trim().take(120)
        val bookmark = if (index != null && index in selected && title.isNotBlank()) {
            PdfBookmark(source, visited.size, parent, title).also { bookmarks.getOrPut(index) { mutableListOf() }.add(it) }
        } else null
        item.nextSibling?.let { pending.addLast(it to parent) }
        item.firstChild?.let { pending.addLast(it to (bookmark?.order ?: parent)) }
    }
    return bookmarks
}

internal fun encodePdfBookmarks(bookmarks: List<PdfBookmark>): String {
    if (bookmarks.isEmpty()) return ""
    val output = StringBuilder(PDF_BOOKMARK_PREFIX)
    for (bookmark in bookmarks) {
        val title = Base64.getEncoder().encodeToString(bookmark.title.toByteArray(Charsets.UTF_8))
        val line = "${bookmark.source}\t${bookmark.order}\t${bookmark.parent ?: 0}\t$title\n"
        if (output.length + line.length > 4096) break
        output.append(line)
    }
    return output.toString()
}

internal fun Ink.pdfBookmarks(): List<PdfBookmark> {
    PdfSource.parse(image)?.let { return copy(image = "", text = PdfMetadata.read(it)).pdfBookmarks() }
    if (!isBackground) return emptyList()
    val bookmarks = if (text.startsWith(PDF_BOOKMARK_PREFIX)) text.removePrefix(PDF_BOOKMARK_PREFIX)
        else text.substringAfter("\n$PDF_BOOKMARK_PREFIX", "")
    return bookmarks.lineSequence().mapNotNull { line ->
        val fields = line.split('\t', limit = 4)
        if (fields.size != 4 || !validPageAnchor(fields[0])) return@mapNotNull null
        val order = fields[1].toIntOrNull()?.takeIf { it > 0 } ?: return@mapNotNull null
        val parent = fields[2].toIntOrNull()?.takeIf { it in 0 until order } ?: return@mapNotNull null
        val title = runCatching { String(Base64.getDecoder().decode(fields[3]), Charsets.UTF_8) }.getOrNull()
            ?.takeIf { it.isNotBlank() && it.length <= 120 && it.none(Char::isISOControl) } ?: return@mapNotNull null
        PdfBookmark(fields[0], order, parent.takeIf { it > 0 }, title)
    }.toList()
}
