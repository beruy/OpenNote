package com.opennote.app

import java.io.IOException
import java.util.concurrent.CancellationException

/** Serializes document references only; private videos are never read or uploaded by Drive sync. */
fun cloudLibraryBytes(library: NotebookLibrary): ByteArray = java.io.ByteArrayOutputStream().also {
    writeCloudLibrary(library, it)
}.toByteArray()

internal fun writeCloudLibrary(library: NotebookLibrary, output: java.io.OutputStream, maxBytes: Int? = null,
    onBook: ((NotebookTransferProgress) -> Unit)? = null) {
    // Undo snapshots can retain many old image payloads. They belong to this device, not the wire.
    // Pages are stripped one at a time while they are written: building stripped copies of every page first
    // decoded every unopened notebook at once and held the whole library in memory (cloud checkpoints).
    val compact=library.copy(books=library.books.map { book ->
        book.copy(notebook=book.notebook.copy(pages=PagesWithoutHistory(book.notebook.pages))) })
    if (maxBytes == null) NotebookLibraryCodec.write(compact, output, onBook)
    else NotebookLibraryCodec.write(compact, output, onBook, maxBytes)
}

/** A read-only view that drops each page's local undo history when the page is read, without copying the list. */
private class PagesWithoutHistory(private val pages: List<NoteDocument>) : AbstractList<NoteDocument>() {
    override val size: Int get() = pages.size
    override fun get(index: Int): NoteDocument = pages[index].let { page ->
        if (page.undo.isEmpty() && page.redo.isEmpty()) page else page.copy(undo = emptyList(), redo = emptyList())
    }
}

/**
 * Two-way merge of this device's library with the copy stored in the cloud.
 *
 * Notebooks are matched by id; the latest edit wins, with the published Drive copy breaking ties.
 * Notebooks only on one side are kept, except ids in [deleted] — notebooks
 * permanently deleted on this device — which are not brought back. Persistent deletion records
 * from either device take precedence; folder metadata uses its own modification time.
 * The open notebook stays open.
 */
fun syncMerge(local: NotebookLibrary, remote: NotebookLibrary, deleted: Set<String> = emptySet(),
    base: NotebookLibrary? = null): NotebookLibrary {
    val deletedFolders = (local.deletedFolderIds + remote.deletedFolderIds).toMutableSet()
    val localDetails = local.folders.map { local.folderInfo(it)!! }
    val remoteDetails = remote.folders.map { remote.folderInfo(it)!! }
    // Deleting a tree also excludes descendants present only on the other device.
    val allFolders = localDetails + remoteDetails
    do {
        val before = deletedFolders.size
        allFolders.filter { it.parentId in deletedFolders }.forEach { deletedFolders += it.id }
    } while (deletedFolders.size != before)
    val deletedBooks = (local.deletedBookIds + remote.deletedBookIds + deleted +
        (local.books + remote.books).filter { it.folder in deletedFolders }.map { it.id }).toSet()
    val remoteById = remote.books.filterNot { it.id in deletedBooks }.associateBy { it.id }
    val localBooks = local.books.filterNot { it.id in deletedBooks }
    val localIds = localBooks.map { it.id }.toSet()
    val books = localBooks.map { mine ->
        val theirs = remoteById[mine.id]
        when {
            theirs == null || mine.modified > theirs.modified || mine.sameCloudContent(theirs) -> mine
            else -> theirs.copy(notebook = theirs.notebook.withLocalDrawingSettings(mine.notebook))
        }
    } + remoteById.values.filter { it.id !in localIds }
    require(books.size <= NotebookLibrary.MAX_BOOKS) { "Sync would exceed the notebook limit" }
    val byId = localDetails.filterNot { it.id in deletedFolders }.associateBy { it.id }.toMutableMap()
    remoteDetails.filterNot { it.id in deletedFolders }.forEach { incoming ->
        val current = byId[incoming.id]
        byId[incoming.id] = if (current == null) incoming
            else mergeFolderMetadata(current, incoming, base?.folderInfo(incoming.id))
    }
    require(byId.size <= 100) { "Sync would exceed the folder limit" }
    val combined = byId.values.toList()
    val selected = local.selectedId?.takeIf { id -> books.any { it.id == id } } ?: books.firstOrNull()?.id
    // Invalid concurrent folder trees fail before either copy is changed, rather than losing trash state.
    val inKnownFolders = books.map {
        if (it.folder.isNotEmpty() && it.folder !in byId) it.copy(folder = "") else it
    }
    val display = maxOf(local.display, remote.display, displaySyncOrder)
    val merged = NotebookLibrary(inKnownFolders, selected, combined.map { it.id }, combined, deletedBooks, deletedFolders, display).withConflictTrash()
    return if (merged == local) local else merged
}

/** Equal device clocks must pick the same folder state on both peers, even without a baseline. */
private val folderSyncOrder = compareBy<FolderInfo>(
    { it.modified }, { it.trashed }, { it.name }, { it.parentId }, { it.color }, { it.style })

/** The latest default folder look wins; equal clocks pick the same one on both devices. */
private val displaySyncOrder = compareBy<LibraryDisplay>({ it.modified }, { it.folderStyle }, { it.tallFolders })

private fun mergeFolderMetadata(mine: FolderInfo, theirs: FolderInfo, base: FolderInfo?): FolderInfo {
    val winner = maxOf(mine, theirs, folderSyncOrder)
    if (base == null) return winner
    // A rename on one tablet must not undo a color or location change on the other.
    // Conflicting changes to the same field follow the same deterministic winner.
    fun <T> field(original: T, local: T, remote: T, fallback: T): T = when {
        local == remote || remote == original -> local
        local == original -> remote
        else -> fallback
    }
    return winner.copy(
        name = field(base.name, mine.name, theirs.name, winner.name),
        parentId = field(base.parentId, mine.parentId, theirs.parentId, winner.parentId),
        color = field(base.color, mine.color, theirs.color, winner.color),
        style = field(base.style, mine.style, theirs.style, winner.style),
        trashed = field(base.trashed, mine.trashed, theirs.trashed, winner.trashed))
}

/** Device navigation, pen settings and undo history don't cause a cloud rewrite. */
internal fun NamedNotebook.sameCloudContent(other: NamedNotebook): Boolean {
    if (this === other) return true
    if (modified != other.modified || name != other.name || folder != other.folder ||
        tags != other.tags || favorite != other.favorite || trashed != other.trashed || conflictSourceId != other.conflictSourceId || restoredFromTrash != other.restoredFromTrash) return false
    val pages = notebook.pages
    val others = other.notebook.pages
    if (pages === others || notebook.onDisk?.let { backing -> other.notebook.onDisk?.let(backing::sameFiles) } == true) return true
    return pages.size == others.size && pages.indices.all { index ->
        val page = pages[index]
        val incoming = others[index]
        page === incoming || page.withSettingsOf(incoming).copy(undo = incoming.undo, redo = incoming.redo) == incoming
    }
}

internal fun NotebookLibrary.sameCloudContent(other: NotebookLibrary): Boolean {
    if (this === other) return true
    if (books.size != other.books.size || deletedBookIds != other.deletedBookIds || display != other.display ||
        deletedFolderIds != other.deletedFolderIds || folders.toSet() != other.folders.toSet() ||
        folders.any { folderInfo(it) != other.folderInfo(it) }) return false
    val theirs = other.books.associateBy { it.id }
    return books.all { mine -> theirs[mine.id]?.let(mine::sameCloudContent) == true }
}

internal data class CloudFile(val id: String, val version: Long)
internal data class CloudSyncResult(val file: CloudFile, val library: NotebookLibrary)
internal class CloudVersionChanged : IOException("The Drive copy changed during sync")

internal interface CloudLibraryStore {
    fun findLibrary(): CloudFile?
    fun readLibrary(file: CloudFile): NotebookLibrary
    fun writeLibrary(expected: CloudFile?, library: NotebookLibrary): CloudFile
    fun desktopEdits(): List<DesktopEdit> = emptyList()
}

internal data class DesktopEdit(val base: Long, val book: NamedNotebook)

/** The desktop publishes proposed edits separately. Apply them only to their exact base revision. */
internal fun applyDesktopEdits(library: NotebookLibrary, edits: List<DesktopEdit>): NotebookLibrary {
    val books = library.books.associateBy { it.id }.toMutableMap()
    var changed = false
    for ((base, incoming) in edits.sortedBy { it.book.modified }) {
        if (incoming.id in library.deletedBookIds || incoming.modified <= base || incoming.trashed) continue
        val current = books[incoming.id]
        val updated = if (current == null) {
            if (base != -1L || books.size >= NotebookLibrary.MAX_BOOKS) continue
            incoming.copy(folder = incoming.folder.takeIf { it in library.folders && !library.isFolderTrashed(it) }.orEmpty())
        } else {
            if (current.modified != base || library.isNotebookTrashed(current)) continue
            current.copy(name = incoming.name, modified = incoming.modified,
                notebook = incoming.notebook.withLocalDrawingSettings(current.notebook))
        }
        books[incoming.id] = updated
        changed = true
    }
    if (!changed) return library
    return library.copy(books = books.values.toList(), selectedId = library.selectedId ?: books.values.first().id)
}

/** A known Drive revision only needs a download when its version changes. */
internal fun syncCloudLibrary(
    store: CloudLibraryStore,
    local: NotebookLibrary,
    deleted: Set<String>,
    baseline: CloudSyncResult? = null,
    onRemote: (CloudSyncResult) -> Unit = {},
    connected: () -> Boolean
): CloudSyncResult {
    val file = store.findLibrary()
    val checkpoint = baseline?.takeIf { it.file.id == file?.id }
    if (checkpoint != null && file != null && file.version < checkpoint.file.version) throw CloudVersionChanged()
    val desktop = store.desktopEdits()
    val cachedRemote = checkpoint?.takeIf { it.file == file }?.library
    val remote = cachedRemote ?: file?.let(store::readLibrary)
    val merged = applyDesktopEdits(
        if ((remote == null || cachedRemote != null) && local.deletedBookIds.containsAll(deleted)) local
        else reconcileCloudLibrary(local, remote ?: NotebookLibrary(), checkpoint?.library, deleted), desktop)
    if (file != null && remote != null && merged.sameCloudContent(remote)) return CloudSyncResult(file, merged)
    if (!connected()) throw CancellationException()
    return try {
        CloudSyncResult(store.writeLibrary(file, merged), merged)
    } catch (error: IOException) {
        // If publication fails, receive the observed changes once before retrying the upload.
        if (file != null && remote != null && cachedRemote == null) onRemote(CloudSyncResult(file, remote))
        throw error
    }
}
