package com.opennote.app

import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.OutputStream
import java.lang.ref.WeakReference
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.UUID
import java.util.concurrent.Callable
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executors

/**
 * Saves the notebook library as one small index file plus one file per page, so that a save only
 * writes the pages that changed. Pages are immutable values: a page object that was already
 * written keeps its file, and any edit produces a new object that gets a new file.
 *
 * Crash safety: new page files are written and synced first, then the index is replaced
 * atomically, and only then are page files that no index refers to any more deleted. A crash at
 * any point leaves either the old or the new index, and every page file it names.
 *
 * Not thread-safe; use it from a single background thread.
 */
class LibraryStore internal constructor(private val directory: File, private val parallelReadMinPages: Int) {
    constructor(directory: File) : this(directory, PARALLEL_READ_MIN_PAGES)
    private val pagesDir = File(directory, "pages")
    private val indexFile = File(directory, INDEX_NAME)
    /** Page objects already on disk, mapped to their file names. Identity, not equality, decides. */
    private val written = WeakIdentityCache<NoteDocument, String>()
    private val importedFiles = mutableMapOf<File, String>()
    private val pageSnapshots = mutableListOf<WeakReference<DiskNotebookPages>>()

    private fun storedName(source: File): String? {
        val file = source.absoluteFile
        if (file.parentFile == pagesDir.absoluteFile && PAGE_NAME.matches(file.name) && file.isFile) return file.name
        return importedFiles[file]?.takeIf { File(pagesDir, it).isFile }
    }

    /** Number of page files written by the last [write]; for tests and diagnostics. */
    var lastPagesWritten = 0
        private set

    /** Returns null when no library has been saved in this format yet. */
    fun read(): NotebookLibrary? {
        if (!indexFile.exists()) return null
        val index = DataInputStream(indexFile.inputStream().buffered()).use { decodeIndex(it) }
        written.clear()
        val names = index.books.flatMap { it.pageFiles }
        val decoded = readPages(names)
        var next = 0
        val books = index.books.map { entry ->
            val pages = entry.pageFiles.map { name -> decoded[next++].also { written[it] = name } }
            entry.metadata.apply(NamedNotebook(entry.id, entry.name, Notebook(pages, entry.current)))
        }
        return NotebookLibrary(books, index.selectedId, index.folders,index.folderDetails,index.deletedBooks,index.deletedFolders,index.display)
    }

    /** An immutable library snapshot with page counts and selection available from the index. */
    fun readIndex(uiThread: Thread? = null): NotebookLibrary? {
        if (!indexFile.exists()) return null
        val index = DataInputStream(indexFile.inputStream().buffered()).use(::decodeIndex)
        written.clear()
        val books = index.books.map { entry ->
            val pages = DiskNotebookPages(pagesDir, entry.pageFiles, uiThread)
            pageSnapshots += WeakReference(pages)
            entry.metadata.apply(NamedNotebook(entry.id, entry.name, Notebook(pages, entry.current)))
        }
        return NotebookLibrary(books, index.selectedId, index.folders, index.folderDetails, index.deletedBooks, index.deletedFolders, index.display)
    }

    fun readNotebook(book: NamedNotebook): Notebook {
        val pages = book.notebook.onDisk ?: return book.notebook
        val decoded = readInOrder(pages.size, pages::get)
        decoded.forEachIndexed { index, page ->
            val name = if (pages.directory == pagesDir && !pages.hasAliases) pages.names[index]
                else storedName(pages.file(index))
            if (name != null) written[page] = name
        }
        return Notebook(decoded, book.notebook.current)
    }

    fun readSelected(uiThread: Thread? = null): NotebookLibrary? {
        val library = readIndex(uiThread) ?: return null
        val selected = library.selected ?: return library
        return library.withLoadedNotebook(selected.id, readNotebook(selected))
    }

    /**
     * Decodes page files in their given order. Parallel decoding is off by default: on the tablets it was
     * no faster on the SM-X700 and slower on the SM-X930 (LAZY-LIBRARY-RESULTS-2026-11-17.md). The internal
     * constructor keeps it available for benchmarks.
     */
    private fun readPages(names: List<String>): List<NoteDocument> =
        readInOrder(names.size) { File(pagesDir, names[it]).inputStream().buffered().use(NoteCodec::read) }

    private fun readInOrder(count: Int, read: (Int) -> NoteDocument): List<NoteDocument> {
        val threads = minOf(Runtime.getRuntime().availableProcessors(), MAX_READ_THREADS)
        if (count < parallelReadMinPages || threads < 2) return List(count, read)
        val pool = Executors.newFixedThreadPool(threads) { task -> Thread(task, "OpenNote library read") }
        try {
            val results = pool.invokeAll(List(count) { index -> Callable { read(index) } })
            return results.map { result ->
                try { result.get() } catch (error: ExecutionException) { throw error.cause ?: error }
            }
        } finally {
            pool.shutdownNow()
        }
    }

    fun write(library: NotebookLibrary, pinSnapshot: Boolean = false): NotebookLibrary {
        pagesDir.mkdirs()
        pageSnapshots.removeAll { it.get() == null }
        val snapshots = pageSnapshots.mapNotNull { it.get() }
        var count = 0
        val entries = library.books.map { book ->
            val stored = book.notebook.onDisk?.takeIf { it.directory == pagesDir && !it.hasAliases }
            val names = stored?.names ?: book.notebook.pages.indices.map { index ->
                val source = book.notebook.onDisk?.file(index)?.absoluteFile
                source?.let(::storedName) ?: run {
                    val page = book.notebook.pages[index]
                    val name = written[page] ?: run {
                        val name = "${UUID.randomUUID()}$PAGE_SUFFIX"
                        writeAtomically(File(pagesDir, name)) { NoteCodec.write(page, it) }
                        written[page] = name
                        count++
                        name
                    }
                    if (source != null) importedFiles[source] = name
                    name
                }
            }
            IndexEntry(book.id, book.name, book.notebook.current, names,
                BookMetadata(book.folder, book.favorite, book.trashed, book.tags, book.modified, book.conflictSourceId, book.restoredFromTrash))
        }
        writeAtomically(indexFile) { writeIndex(Index(library.selectedId, entries, library.folders,library.folderDetails,library.deletedBookIds,library.deletedFolderIds,library.display), DataOutputStream(it)) }
        lastPagesWritten = count
        // Forget pages that are no longer part of the library and delete their files.
        val live = entries.flatMap { it.pageFiles }.toSet()
        written.retainValues(live)
        importedFiles.entries.removeAll { it.value !in live }
        // Older snapshots can be held by an in-flight sync, search, or backup after a local deletion.
        val pinned = snapshots.flatMapTo(mutableSetOf()) { it.names }
        pagesDir.listFiles()?.forEach { if (it.name !in live && it.name !in pinned) it.delete() }
        if (!pinSnapshot) return library
        // A recovery job may outlive this save. Pin immutable files, never the decoded library.
        return library.copy(books = library.books.zip(entries) { book, entry ->
            val pages = DiskNotebookPages(pagesDir, entry.pageFiles, null)
            pageSnapshots += WeakReference(pages)
            book.copy(notebook = book.notebook.copy(pages = pages))
        })
    }

    private data class IndexEntry(val id: String, val name: String, val current: Int, val pageFiles: List<String>, val metadata: BookMetadata)
    private data class Index(val selectedId: String?, val books: List<IndexEntry>, val folders: List<String>,val folderDetails: List<FolderInfo>,val deletedBooks: Set<String>,val deletedFolders: Set<String>,
        val display: LibraryDisplay = LibraryDisplay())

    private fun writeIndex(index: Index, data: DataOutputStream) {
        data.writeInt(INDEX_MAGIC)
        val styled = index.display != LibraryDisplay() || index.folderDetails.any { it.style.isNotEmpty() }
        val version = when {
            styled -> 7
            index.books.any { it.metadata.conflictSourceId != null || it.metadata.restoredFromTrash } -> 6
            else -> 5
        }
        data.writeInt(version)
        data.writeUTF(index.selectedId ?: "")
        data.writeInt(index.books.size)
        index.books.forEach { book ->
            data.writeUTF(book.id)
            data.writeUTF(book.name)
            data.writeInt(book.current)
            data.writeInt(book.pageFiles.size)
            book.pageFiles.forEach(data::writeUTF)
            val m = book.metadata
            data.writeUTF(m.folder); data.writeBoolean(m.favorite); data.writeBoolean(m.trashed)
            data.writeUTF(m.tags); data.writeLong(m.modified)
            if (version >= 6) { data.writeUTF(m.conflictSourceId.orEmpty()); data.writeBoolean(m.restoredFromTrash) }
        }
        data.writeInt(index.folders.size)
        index.folders.forEach(data::writeUTF)
        writeFolderDetails(data,index.folderDetails,version >= 7)
        writeDeletedIds(data,index.deletedBooks);writeDeletedIds(data,index.deletedFolders)
        if (version >= 7) writeLibraryDisplay(data,index.display)
        data.flush()
    }

    private fun decodeIndex(data: DataInputStream): Index {
        require(data.readInt() == INDEX_MAGIC) { "Invalid library index" }
        val version = data.readInt()
        require(version in 1..INDEX_VERSION) { "Unsupported library index version" }
        val selected = data.readUTF().ifEmpty { null }
        val count = data.readInt()
        require(count in 0..NotebookLibrary.MAX_BOOKS)
        val books = List(count) {
            val id = data.readUTF()
            val name = data.readUTF()
            val current = data.readInt()
            val pageCount = data.readInt()
            require(pageCount in 1..NotebookCodec.MAX_PAGES)
            require(current in 0 until pageCount)
            // Only plain generated names: an index can never point outside the pages folder.
            val pages = List(pageCount) { data.readUTF().also { require(PAGE_NAME.matches(it)) { "Invalid page file name" } } }
            IndexEntry(id, name, current, pages, if (version >= 2) readBookMetadata(data, version >= 6) else BookMetadata())
        }
        val folders = if (version >= 2) readFolders(data) else emptyList()
        val details = if (version >= 3) readFolderDetails(data, version >= 4, version >= 5, version >= 7) else emptyList()
        val deletedBooks = if (version >= 5) readDeletedIds(data) else emptySet()
        val deletedFolders = if (version >= 5) readDeletedIds(data) else emptySet()
        val display = if (version >= 7) readLibraryDisplay(data) else LibraryDisplay()
        require(data.read() == -1) { "Unexpected trailing data" }
        return Index(selected, books, folders,details,deletedBooks,deletedFolders,display)
    }

    /** Writes to a temporary file, syncs it to storage, then renames it over [target]. */
    private fun writeAtomically(target: File, write: (OutputStream) -> Unit) {
        val temp = File(target.parentFile, target.name + TEMP_SUFFIX)
        try {
            FileOutputStream(temp).use { output ->
                val buffered = BufferedOutputStream(output)
                write(buffered)
                buffered.flush()
                output.fd.sync()
            }
            // One atomic rename over the old file: rename(2) on Android; unlike File.renameTo it also
            // replaces an existing file on Windows, where the JVM unit tests run.
            Files.move(temp.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE)
        } catch (error: Exception) {
            temp.delete()
            throw error
        }
    }

    companion object {
        const val INDEX_NAME = "library.index"
        private const val INDEX_MAGIC = 0x4F4E4C49 // "ONLI"
        // Version 5 adds folder trash state and deletion tombstones.
        private const val INDEX_VERSION = 7
        private const val PAGE_SUFFIX = ".onote"
        private const val TEMP_SUFFIX = ".tmp"
        private const val PARALLEL_READ_MIN_PAGES = Int.MAX_VALUE
        private const val MAX_READ_THREADS = 4
        private val PAGE_NAME = Regex("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}\\.onote")
    }
}

/** Page files are immutable. Weak values avoid retaining an unopened notebook after a background read. */
internal data class PageFile(val file: File, @Suppress("unused") val lifetime: Any)

internal class DiskNotebookPages(val directory: File, val names: List<String>, private val uiThread: Thread?,
    private val owner: PageSnapshots? = null, private val aliases: Map<Int, PageFile> = emptyMap()) :
    AbstractList<NoteDocument>() {
    private val cache = java.util.concurrent.atomic.AtomicReferenceArray<WeakReference<NoteDocument>>(names.size)
    override val size: Int get() = names.size
    val hasAliases get() = aliases.isNotEmpty()
    fun file(index: Int): File = aliases[index]?.file ?: File(directory, names[index])
    fun reference(index: Int): PageFile = aliases[index] ?: PageFile(file(index), owner ?: this)

    internal fun seed(index: Int, page: NoteDocument) { cache.set(index, WeakReference(page)) }

    override fun get(index: Int): NoteDocument {
        check(Thread.currentThread() !== uiThread) { "Open the notebook before accessing its pages on the UI thread" }
        val previous = cache.get(index)
        previous?.get()?.let { return it }
        val decoded = file(index).inputStream().buffered().use(NoteCodec::read)
        if (cache.compareAndSet(index, previous, WeakReference(decoded))) return decoded
        return cache.get(index)?.get() ?: decoded
    }

    fun sameFiles(other: DiskNotebookPages): Boolean = directory == other.directory && names == other.names &&
        (!hasAliases && !other.hasAliases || indices.all { file(it) == other.file(it) })
    fun fileHash(): Int = 31 * directory.hashCode() + names.hashCode()
}
