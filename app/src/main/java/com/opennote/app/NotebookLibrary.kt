package com.opennote.app

import java.io.*
import java.util.UUID

data class NamedNotebook(val id: String, val name: String, val notebook: Notebook,
    val folder: String = "", val favorite: Boolean = false, val trashed: Boolean = false,
    val tags: String = "", val modified: Long = 0L, val conflictSourceId: String? = null,
    val restoredFromTrash: Boolean = false) {
    val pageCount: Int get() = notebook.pages.size
    internal val loaded: Boolean get() = notebook.onDisk == null
}

data class NotebookLibrary(val books: List<NamedNotebook> = emptyList(), val selectedId: String? = null, val folders: List<String> = emptyList(), val folderDetails: List<FolderInfo> = emptyList(),
    val deletedBookIds: Set<String> = emptySet(), val deletedFolderIds: Set<String> = emptySet(),
    val display: LibraryDisplay = LibraryDisplay()) {
    init {
        require(folders.size <= 100 && folders.distinct().size == folders.size && folders.all(::validName))
        require(books.all { (it.folder.isEmpty() || validName(it.folder)) && it.tags.length <= 500 })
        require((deletedBookIds + deletedFolderIds).all { it.isNotBlank() && it.length <= 80 })
        require(deletedBookIds.size <= MAX_DELETED_IDS && deletedFolderIds.size <= MAX_DELETED_IDS)
        require(books.none { it.id in deletedBookIds } && folders.none { it in deletedFolderIds })
        validateFolderTree()
        require(books.size <= MAX_BOOKS)
        require(books.map { it.id }.toSet().size == books.size)
        require(books.all { it.id.isNotBlank() && it.id.length <= 80 && validName(it.name) })
        require(books.all { it.conflictSourceId == null || it.conflictSourceId.isNotBlank() && it.conflictSourceId.length <= 80 && it.conflictSourceId != it.id })
        require(books.none { it.restoredFromTrash && it.conflictSourceId != null })
        require(if (books.isEmpty()) selectedId == null else books.any { it.id == selectedId })
    }
    val selected: NamedNotebook? get() = books.firstOrNull { it.id == selectedId }
    internal fun withLoadedNotebook(id: String, notebook: Notebook) =
        copy(books = books.map { if (it.id == id) it.copy(notebook = notebook) else it })

    /** Release only unchanged, durably saved books after the editor switches away from them. */
    internal fun releaseSavedBooks(saved: NotebookLibrary, disk: NotebookLibrary, candidates: Set<String>, keep: Set<String>): NotebookLibrary {
        val original = saved.books.associateBy { it.id }
        val stored = disk.books.associateBy { it.id }
        var changed = false
        val next = books.map { book ->
            val replacement = stored[book.id]
            if (book.id in candidates && book.id !in keep && book === original[book.id] && replacement != null && book.loaded) {
                changed = true; replacement
            } else book
        }
        return if (changed) copy(books = next) else this
    }
    fun create(name: String, id: String = UUID.randomUUID().toString()): NotebookLibrary {
        require(validName(name.trim()) && books.size < MAX_BOOKS)
        return copy(books = books + NamedNotebook(id, name.trim(), Notebook()), selectedId = id)
    }
    fun open(id: String) = if (books.any { it.id == id }) copy(selectedId = id) else this
    fun rename(id: String, name: String): NotebookLibrary {
        require(validName(name.trim()))
        return copy(books = books.map { if (it.id == id) it.copy(name = name.trim()) else it })
    }
    fun delete(id: String): NotebookLibrary {
        val remaining = books.filterNot { it.id == id }
        return copy(books = remaining, selectedId = if (selectedId == id) remaining.firstOrNull()?.id else selectedId,
            deletedBookIds = deletedBookIds + id).withConflictTrash()
    }
    fun update(notebook: Notebook) = copy(books = books.map {
        if (it.id == selectedId) it.copy(notebook = notebook) else it
    })
    fun metadata(id: String, transform: (NamedNotebook) -> NamedNotebook) =
        copy(books = books.map { if (it.id == id) transform(it) else it }).withConflictTrash()
    fun addFolder(name: String,parentId: String = ""): NotebookLibrary {
        val value = name.trim()
        require(validName(value) && (parentId.isEmpty() || parentId in folders && !isFolderTrashed(parentId)))
        if (folderChildren(parentId).any { it.name == value }) return this
        require(folders.size < 100) { "Folder limit reached" }
        val id = if (parentId.isEmpty() && value !in folders && value !in deletedFolderIds) value else UUID.randomUUID().toString()
        val detail = FolderInfo(id,value,parentId,modified = System.currentTimeMillis())
        return copy(folders = folders + id,folderDetails = folderDetails + detail)
    }
    fun renameFolder(id: String,name: String): NotebookLibrary {
        val folder = folderInfo(id) ?: return this
        require(validName(name.trim()))
        return copy(folderDetails = folderDetails.filterNot { it.id == id } + folder.copy(name = name.trim(), modified = System.currentTimeMillis()))
    }
    fun colorFolder(id: String,color: Int): NotebookLibrary {
        val folder = folderInfo(id) ?: return this
        return copy(folderDetails = folderDetails.filterNot { it.id == id } + folder.copy(color = color, modified = System.currentTimeMillis()))
    }
    /** An empty [style] makes the folder follow the library's default style again. */
    fun styleFolder(id: String,style: String): NotebookLibrary {
        val folder = folderInfo(id) ?: return this
        require(validFolderStyleName(style))
        if (folder.style == style) return this
        return copy(folderDetails = folderDetails.filterNot { it.id == id } + folder.copy(style = style, modified = System.currentTimeMillis()))
    }
    fun withDisplay(folderStyle: String = display.folderStyle,tallFolders: Boolean = display.tallFolders): NotebookLibrary {
        if (folderStyle == display.folderStyle && tallFolders == display.tallFolders) return this
        return copy(display = LibraryDisplay(folderStyle, tallFolders, System.currentTimeMillis()))
    }
    fun moveFolder(id: String,parentId: String): NotebookLibrary {
        val folder = folderInfo(id) ?: return this
        require(parentId.isEmpty() || parentId in folders && !isFolderTrashed(parentId))
        require(parentId !in folderSubtree(id)) { "A folder cannot move inside itself" }
        return copy(folderDetails = folderDetails.filterNot { it.id == id } + folder.copy(parentId = parentId, modified = System.currentTimeMillis()))
    }
    /** Remove this folder tree, retaining its notebooks in the removed folder's parent. */
    fun removeFolder(name: String): NotebookLibrary {
        val removed = folderSubtree(name)
        val parent = folderInfo(name)?.parentId.orEmpty()
        return copy(folders = folders.filterNot { it in removed },folderDetails = folderDetails.filterNot { it.id in removed },
            books = books.map { if (it.folder in removed) it.copy(folder = parent, modified = System.currentTimeMillis()) else it },
            deletedFolderIds = deletedFolderIds + removed)
    }
    fun duplicate(id: String): NotebookLibrary {
        val book = books.firstOrNull { it.id == id } ?: return this
        if (books.size >= MAX_BOOKS) return this
        val newId = UUID.randomUUID().toString()
        val clone = book.copy(id = newId, name = (book.name.take(73) + " (copy)"), conflictSourceId = null, restoredFromTrash = false,
            notebook = book.notebook.copy(pages = book.notebook.pages.map { it.copy(undo = emptyList(), redo = emptyList()) })
                .remapNotebookLinks(mapOf(id to newId)))
        return copy(books = books + clone)
    }
    /** Merge creates new IDs, preserving both existing and restored notes. */
    fun merge(other: NotebookLibrary): NotebookLibrary {
        require(books.size + other.books.size <= MAX_BOOKS) { "Notebook limit exceeded" }
        var merged = this
        val folderIds = mutableMapOf<String,String>()
        val orphanFolders = other.books.map { it.folder }.filter { it.isNotEmpty() && it !in other.folders }.distinct().map { FolderInfo(it,it) }
        (other.folderTree(includeTrashed = true)+orphanFolders).forEach { source ->
            val parent = folderIds[source.parentId].orEmpty()
            val existing = if (source.trashed || merged.isFolderTrashed(parent)) null else merged.folderChildren(parent).firstOrNull { it.name == source.name }
            if (existing != null) folderIds[source.id] = existing.id
            else {
                val id = UUID.randomUUID().toString()
                merged = merged.copy(folders = merged.folders + id, folderDetails = merged.folderDetails + source.copy(id = id,parentId = parent))
                folderIds[source.id] = id
            }
        }
        // Allocate every identity before rewriting cross-notebook links in the restored set.
        val bookIds = other.books.associate { it.id to UUID.randomUUID().toString() }
        val added = other.books.map { it.copy(id = bookIds.getValue(it.id),folder = folderIds[it.folder] ?: it.folder,
            conflictSourceId = it.conflictSourceId?.let(bookIds::get),
            notebook = it.notebook.remapNotebookLinks(bookIds)) }
        return merged.copy(books = books + added,selectedId = selectedId ?: added.firstOrNull()?.id)
    }
    companion object {
        const val MAX_BOOKS = 100
        const val MAX_DELETED_IDS = 100_000
        fun validName(name: String) = name.isNotBlank() && name.length <= 80 && name.none { it.isISOControl() }
        fun migrate(notebook: Notebook) = NotebookLibrary(listOf(NamedNotebook("legacy", "My notes", notebook)), "legacy")
    }
}

/** One atomic snapshot keeps names, selection, pages and histories consistent on disk. */
object NotebookLibraryCodec {
    private const val MAGIC = 0x4F4E4C42
    private const val MAX_BYTES = 256 * 1024 * 1024
    fun write(library: NotebookLibrary, output: OutputStream) = write(library, output, null)

    internal fun write(library: NotebookLibrary, output: OutputStream, onBook: ((NotebookTransferProgress) -> Unit)?) =
        write(library, output, onBook, MAX_BYTES)

    /** [maxBytes] bounds the notebooks' total size; the cloud checkpoint allows more than portable files. */
    internal fun write(library: NotebookLibrary, output: OutputStream, onBook: ((NotebookTransferProgress) -> Unit)?, maxBytes: Int) {
        val data = DataOutputStream(output)
        data.writeInt(MAGIC)
        val version = when {
            library.usesFolderStyles -> 7
            library.books.any { it.conflictSourceId != null || it.restoredFromTrash } -> 6
            else -> 5
        }
        data.writeInt(version)
        data.writeInt(library.books.size)
        data.writeUTF(library.selectedId ?: "")
        var remaining = maxBytes
        library.books.forEachIndexed { index, book ->
            data.writeUTF(book.id)
            data.writeUTF(book.name)
            writeBookMetadata(data, book, version >= 6)
            val onBytes = onBook?.let { bookProgress(book.name, index + 1, library.books.size, it) }
            remaining -= writeSized(data, remaining, onBytes) { out -> NotebookCodec.write(book.notebook, out) }
        }
        data.writeInt(library.folders.size)
        library.folders.forEach(data::writeUTF)
        writeFolderDetails(data,library.folderDetails,version >= 7)
        writeDeletedIds(data,library.deletedBookIds);writeDeletedIds(data,library.deletedFolderIds)
        if (version >= 7) writeLibraryDisplay(data,library.display)
        data.flush()
    }
    fun read(input: InputStream): NotebookLibrary = read(input, null)

    /**
     * Reads a library from [stream], positioned at [start], without decoding any page: each notebook's pages are
     * read from the file when they are accessed. [stream] stays open while the library is in use, so a newer file
     * replacing this one on disk does not change what it reads.
     */
    internal fun readLazily(stream: FileInputStream, start: Long, maxBytes: Int): NotebookLibrary {
        var consumed = 0L
        val counting = object : FilterInputStream(BufferedInputStream(stream)) {
            override fun read(): Int = super.read().also { if (it >= 0) consumed++ }
            override fun read(b: ByteArray, off: Int, len: Int): Int = super.read(b, off, len).also { if (it > 0) consumed += it }
            override fun skip(n: Long): Long = super.skip(n).also { consumed += it }
        }
        val data = DataInputStream(counting)
        require(data.readInt() == MAGIC) { "Invalid library format" }
        val version = data.readInt()
        require(version in 1..7)
        val count = data.readInt()
        require(count in 0..NotebookLibrary.MAX_BOOKS)
        val selected = data.readUTF().ifEmpty { null }
        var remaining = maxBytes
        val channel = stream.channel
        val books = List(count) {
            val id = data.readUTF()
            val name = data.readUTF()
            val metadata = if (version >= 2) readBookMetadata(data, version >= 6) else BookMetadata()
            val size = data.readInt()
            require(size in 1..remaining)
            remaining -= size
            val bookStart = consumed
            val index = NotebookCodec.readPageIndex(data) { start + consumed }
            require(consumed - bookStart == size.toLong()) { "Invalid notebook size" }
            metadata.apply(NamedNotebook(id, name, Notebook(FilePages(stream, channel, index.offsets, index.sizes), index.current)))
        }
        val folders = if (version >= 2) readFolders(data) else emptyList()
        val details = if (version >= 3) readFolderDetails(data, version >= 4, version >= 5, version >= 7) else emptyList()
        val deletedBooks = if (version >= 5) readDeletedIds(data) else emptySet()
        val deletedFolders = if (version >= 5) readDeletedIds(data) else emptySet()
        val display = if (version >= 7) readLibraryDisplay(data) else LibraryDisplay()
        require(data.read() == -1)
        return NotebookLibrary(books, selected, folders,details,deletedBooks,deletedFolders,display)
    }

    internal fun read(input: InputStream, onBook: ((NotebookTransferProgress) -> Unit)?): NotebookLibrary =
        read(input, onBook, MAX_BYTES, null)

    /** Portable restore validates every page while retaining only temporary immutable page files. */
    internal fun readStored(input: InputStream, maxBytes: Int): NotebookLibrary =
        read(input, null, maxBytes, PageSnapshots())

    private fun read(input: InputStream, onBook: ((NotebookTransferProgress) -> Unit)?, maxBytes: Int,
        snapshots: PageSnapshots?): NotebookLibrary {
        val data = DataInputStream(input)
        require(data.readInt() == MAGIC) { "Invalid library format" }
        val version = data.readInt()
        require(version in 1..7)
        val count = data.readInt()
        require(count in 0..NotebookLibrary.MAX_BOOKS)
        val selected = data.readUTF().ifEmpty { null }
        var remaining = maxBytes
        val books = List(count) { index ->
            val id = data.readUTF()
            val name = data.readUTF()
            val metadata = if (version >= 2) readBookMetadata(data, version >= 6) else BookMetadata()
            val size = data.readInt()
            require(size in 1..remaining)
            remaining -= size
            val onBytes = onBook?.let { bookProgress(name, index + 1, count, it) }
            metadata.apply(NamedNotebook(id, name, NotebookCodec.read(SizedInputStream(data, size, onBytes), snapshots)))
        }
        val folders = if (version >= 2) readFolders(data) else emptyList()
        val details = if (version >= 3) readFolderDetails(data, version >= 4, version >= 5, version >= 7) else emptyList()
        val deletedBooks = if (version >= 5) readDeletedIds(data) else emptySet()
        val deletedFolders = if (version >= 5) readDeletedIds(data) else emptySet()
        val display = if (version >= 7) readLibraryDisplay(data) else LibraryDisplay()
        require(data.read() == -1)
        return NotebookLibrary(books, selected, folders,details,deletedBooks,deletedFolders,display)
    }

    private fun bookProgress(name: String, index: Int, count: Int, report: (NotebookTransferProgress) -> Unit): (Int, Int) -> Unit {
        var lastPercent = -1
        return { size, transferred ->
            val percent = transferred * 20L / size * 5
            if (percent.toInt() != lastPercent) {
                lastPercent = percent.toInt()
                report(NotebookTransferProgress(name, index, count, lastPercent))
            }
        }
    }
}

internal data class NotebookTransferProgress(val name: String, val index: Int, val count: Int, val percent: Int)

internal data class BookMetadata(val folder: String = "", val favorite: Boolean = false,
    val trashed: Boolean = false, val tags: String = "", val modified: Long = 0L, val conflictSourceId: String? = null,
    val restoredFromTrash: Boolean = false) {
    fun apply(book: NamedNotebook) = book.copy(folder = folder, favorite = favorite,
        trashed = trashed, tags = tags, modified = modified, conflictSourceId = conflictSourceId, restoredFromTrash = restoredFromTrash)
}
internal fun writeBookMetadata(data: DataOutputStream, book: NamedNotebook, withConflictSource: Boolean = false) {
    data.writeUTF(book.folder); data.writeBoolean(book.favorite); data.writeBoolean(book.trashed)
    data.writeUTF(book.tags); data.writeLong(book.modified)
    if (withConflictSource) { data.writeUTF(book.conflictSourceId.orEmpty()); data.writeBoolean(book.restoredFromTrash) }
}
internal fun readBookMetadata(data: DataInputStream, withConflictSource: Boolean = false) = BookMetadata(data.readUTF(), data.readBoolean(),
    data.readBoolean(), data.readUTF(), data.readLong(), if (withConflictSource) data.readUTF().ifEmpty { null } else null,
    withConflictSource && data.readBoolean())
internal fun readFolders(data: DataInputStream): List<String> {
    val count = data.readInt(); require(count in 0..100)
    return List(count) { data.readUTF() }
}

/**
 * Pages read on demand from an open file. Decoded pages are only weakly cached, so a large library is never held
 * in memory at once. [stream] is kept to keep the file descriptor open for [channel].
 */
internal class FilePages(private val stream: FileInputStream, private val channel: java.nio.channels.FileChannel,
    private val offsets: LongArray, private val sizes: IntArray) : AbstractList<NoteDocument>() {
    private val cache = java.util.concurrent.atomic.AtomicReferenceArray<java.lang.ref.WeakReference<NoteDocument>>(offsets.size)
    override val size: Int get() = offsets.size

    override fun get(index: Int): NoteDocument {
        cache.get(index)?.get()?.let { return it }
        val buffer = java.nio.ByteBuffer.allocate(sizes[index])
        var position = offsets[index]
        while (buffer.hasRemaining()) {
            val read = channel.read(buffer, position)
            if (read < 0) throw EOFException("Truncated library file")
            position += read
        }
        val page = NoteCodec.read(ByteArrayInputStream(buffer.array()))
        cache.set(index, java.lang.ref.WeakReference(page))
        return page
    }
}
