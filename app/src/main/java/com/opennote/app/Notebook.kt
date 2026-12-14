package com.opennote.app

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.InputStream
import java.io.OutputStream

/**
 * An ordered set of pages. Each page keeps its own strokes, undo history, and template.
 * Pen settings are shared: they are copied to a page whenever it becomes the current page.
 */
data class Notebook(val pages: List<NoteDocument> = listOf(NoteDocument()), val current: Int = 0) {
    init {
        require(pages.isNotEmpty() && current in pages.indices)
    }

    val page: NoteDocument get() = pages[current]
    internal val onDisk: DiskNotebookPages? get() = pages as? DiskNotebookPages
    internal fun loaded(): Notebook = if (onDisk == null) this else copy(pages = pages.toList())

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is Notebook || current != other.current) return false
        val backing = onDisk
        val otherBacking = other.onDisk
        return if (backing != null || otherBacking != null)
            backing != null && otherBacking != null && backing.sameFiles(otherBacking)
        else pages == other.pages
    }
    override fun hashCode(): Int = 31 * (onDisk?.fileHash() ?: pages.hashCode()) + current
    override fun toString(): String = if (onDisk != null) "Notebook(${pages.size} pages on disk, current=$current)"
        else "Notebook(pages=$pages, current=$current)"

    fun withPage(page: NoteDocument) = copy(pages = pages.toMutableList().also { it[current] = page })

    fun goTo(index: Int): Notebook {
        if (index !in pages.indices || index == current) return this
        return copy(pages = pages.toMutableList().also { it[index] = it[index].withSettingsOf(page) }, current = index)
    }

    /** Inserts a page at a precise position, preserving the current paper and pen settings. */
    fun insertPage(position: Int, template: PageTemplate = page.template): Notebook {
        if (pages.size >= NotebookCodec.MAX_PAGES || position !in 0..pages.size) return this
        val blank = NoteDocument(template = template, paperStyle = page.paperStyle, pageSize = page.pageSize).withSettingsOf(page)
        return copy(pages = pages.toMutableList().also { it.add(position, blank) }, current = position)
    }
    fun addPageAfterCurrent(): Notebook = insertPage(current + 1)
    fun insertPages(position: Int,inserted: List<NoteDocument>): Notebook {
        if (position !in 0..pages.size || inserted.isEmpty() || pages.size+inserted.size > NotebookCodec.MAX_PAGES) return this
        val anchors = pages.mapNotNull { it.linkAnchor }.toMutableSet()
        val unique = inserted.map { page ->
            if (page.linkAnchor != null && !anchors.add(page.linkAnchor)) page.copy(linkAnchor = null) else page
        }
        val next = pages.toMutableList().also { it.addAll(position,unique) }
        next[position] = next[position].withSettingsOf(page)
        return copy(pages = next,current = position)
    }

    /** Copies visible content and settings, starting a fresh edit history for the copy. */
    fun duplicatePage(index: Int): Notebook {
        if (index !in pages.indices || pages.size >= NotebookCodec.MAX_PAGES) return this
        val duplicate = pages[index].copy(undo = emptyList(), redo = emptyList(), linkAnchor = null)
        return copy(pages = pages.toMutableList().also { it.add(index + 1, duplicate) }, current = index + 1)
    }

    /** Copies of several pages, placed together after the last of them, in their original order. */
    fun duplicatePages(indices: Set<Int>): Notebook {
        val chosen = indices.filter { it in pages.indices }.sorted()
        if (chosen.isEmpty() || pages.size + chosen.size > NotebookCodec.MAX_PAGES) return this
        val copies = chosen.map { pages[it].copy(undo = emptyList(), redo = emptyList(), linkAnchor = null) }
        val at = chosen.last() + 1
        return copy(pages = pages.toMutableList().also { it.addAll(at, copies) }, current = at)
    }

    /** Reorders pages while keeping the same page selected, even across identical blank pages. */
    fun movePage(from: Int, to: Int): Notebook {
        if (from !in pages.indices || to !in pages.indices || from == to) return this
        val reordered = pages.toMutableList().also { it.add(to, it.removeAt(from)) }
        val selected = when {
            current == from -> to
            from < current && to >= current -> current - 1
            from > current && to <= current -> current + 1
            else -> current
        }
        return copy(pages = reordered, current = selected)
    }

    /** Moves a selection as one ordered block; [position] is its final zero-based start. */
    fun movePages(indices: Set<Int>, position: Int): Notebook {
        val chosen = indices.filter { it in pages.indices }.toSet()
        if (chosen.isEmpty() || position !in 0..pages.size - chosen.size) return this
        val order = pages.indices.filterNot { it in chosen }.toMutableList().also {
            it.addAll(position, chosen.sorted())
        }
        if (order == pages.indices.toList()) return this
        return Notebook(order.map { pages[it] }, order.indexOf(current))
    }

    /** Removing every page leaves fresh paper; no deleted ink or page metadata survives. */
    fun deletePages(indices: Set<Int>): Notebook {
        val removed = indices.filter { it in pages.indices }.toSet()
        if (removed.isEmpty()) return this
        if (removed.size == pages.size) {
            val cleared = Notebook(listOf(NoteDocument(template = page.template, paperStyle = page.paperStyle,
                pageSize = page.pageSize).withSettingsOf(page)))
            return if (cleared == this) this else cleared
        }
        val remaining = pages.withIndex().filter { it.index !in removed }
        val target = remaining.indexOfFirst { it.index >= current }.takeIf { it >= 0 } ?: remaining.lastIndex
        val next = remaining.map { it.value }.toMutableList()
        next[target] = next[target].withSettingsOf(page)
        return Notebook(next,target)
    }
    fun deleteCurrent(): Notebook = deletePages(setOf(current))

}

fun NoteDocument.withSettingsOf(other: NoteDocument) =
    if (color == other.color && width == other.width && highlighterColor == other.highlighterColor) this
    else copy(color = other.color, width = other.width, highlighterColor = other.highlighterColor)

/** Preserve the settings on this device when importing the same notebook's edited pages. */
internal fun Notebook.withLocalDrawingSettings(local: Notebook): Notebook {
    val openPage = local.current.coerceIn(pages.indices)
    return mapStoredPages { index, page ->
        val settings = if (index == openPage) local.page else local.pages.getOrElse(index) { local.page }
        page.withSettingsOf(settings)
    }.copy(current = openPage)
}

/** Notebook container: a header followed by length-prefixed pages in the [NoteCodec] format. */
object NotebookCodec {
    private const val MAGIC = 0x4F4E424B // "ONBK"
    private const val VERSION = 1
    /**
     * Pages per notebook. Raised from 1,000 to match the PDF importer's 10,000-page limit; original-PDF
     * pages are lightweight references. Older app versions reject notebooks above 1,000 pages, so update
     * every Android device together. The Windows app still stops at 1,000.
     */
    const val MAX_PAGES = 10_000
    private const val MAX_PAGE_BYTES = 64 * 1024 * 1024

    fun write(notebook: Notebook, output: OutputStream) {
        val data = DataOutputStream(output)
        require(notebook.pages.size in 1..MAX_PAGES)
        data.writeInt(MAGIC)
        data.writeInt(VERSION)
        data.writeInt(notebook.pages.size)
        data.writeInt(notebook.current)
        notebook.pages.forEach { page ->
            writeSized(data, MAX_PAGE_BYTES) { NoteCodec.write(page, it) }
        }
        data.flush()
    }

    /**
     * Reads a notebook's header and records where each page is in the file instead of decoding it.
     * [position] is the absolute file offset of the next byte [data] will read.
     */
    internal fun readPageIndex(data: DataInputStream, position: () -> Long): PageIndex {
        require(data.readInt() == MAGIC) { "Invalid notebook file" }
        require(data.readInt() in 1..VERSION) { "Unsupported notebook version" }
        val count = data.readInt()
        require(count in 1..MAX_PAGES)
        val current = data.readInt()
        require(current in 0 until count)
        val offsets = LongArray(count); val sizes = IntArray(count)
        for (index in 0 until count) {
            val size = data.readInt()
            require(size in 1..MAX_PAGE_BYTES)
            offsets[index] = position(); sizes[index] = size
            var skipped = 0L
            while (skipped < size) {
                val step = data.skip(size - skipped)
                if (step <= 0) { require(data.read() >= 0) { "Truncated notebook" }; skipped++ } else skipped += step
            }
        }
        return PageIndex(offsets, sizes, current)
    }
    internal class PageIndex(val offsets: LongArray, val sizes: IntArray, val current: Int)

    fun read(input: InputStream): Notebook = read(input, null)

    internal fun read(input: InputStream, snapshots: PageSnapshots?): Notebook {
        val data = DataInputStream(input)
        require(data.readInt() == MAGIC) { "Invalid notebook file" }
        require(data.readInt() in 1..VERSION) { "Unsupported notebook version" }
        val count = data.readInt()
        require(count in 1..MAX_PAGES)
        val current = data.readInt()
        require(current in 0 until count)
        fun readPage(): NoteDocument {
            val size = data.readInt()
            require(size in 1..MAX_PAGE_BYTES)
            // Each page validates its own data and history, so one damaged page rejects the file.
            return NoteCodec.read(SizedInputStream(data, size))
        }
        val pages = if (snapshots == null) List(count) { readPage() }
            else snapshots.pages(List(count) { snapshots.write(readPage()) })
        require(data.read() == -1) { "Unexpected trailing data" }
        return Notebook(pages, current)
    }
}
