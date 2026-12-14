package com.opennote.app

import java.io.DataInputStream
import java.io.DataOutputStream

/** Ancestor state hides a whole tree without changing previously trashed notebooks. */
fun NotebookLibrary.isFolderTrashed(id: String): Boolean = id.isNotEmpty() && folderAncestors(id).any { it.trashed }
fun NotebookLibrary.isNotebookTrashed(book: NamedNotebook): Boolean = book.trashed || isFolderTrashed(book.folder)
fun NotebookLibrary.trashFolderRoots(): List<FolderInfo> = folderTree(includeTrashed = true)
    .filter { it.trashed && !isFolderTrashed(it.parentId) }

fun NotebookLibrary.trashFolder(id: String, now: Long = System.currentTimeMillis()): NotebookLibrary {
    val info = folderInfo(id)?.takeUnless { isFolderTrashed(id) } ?: return this
    val modified = maxOf(now, info.modified.coerceAtMost(Long.MAX_VALUE - 1) + 1)
    return copy(folderDetails = folderDetails.filterNot { it.id == id } + info.copy(trashed = true, modified = modified)).withConflictTrash()
}

fun NotebookLibrary.restoreFolder(id: String, now: Long = System.currentTimeMillis()): NotebookLibrary {
    val info = folderInfo(id)?.takeIf { it.trashed } ?: return this
    // Restore at root if the previous parent is still in trash. Avoid duplicate active sibling names.
    val parent = info.parentId.takeUnless { isFolderTrashed(it) }.orEmpty()
    var name = info.name
    var suffix = 1
    while (folderChildren(parent).any { it.id != id && it.name == name }) name = info.name.take(64) + " (restored ${suffix++})"
    val modified = maxOf(now, info.modified.coerceAtMost(Long.MAX_VALUE - 1) + 1)
    return copy(folderDetails = folderDetails.filterNot { it.id == id } + info.copy(name = name, parentId = parent, trashed = false, modified = modified))
}

fun NotebookLibrary.restoreNotebook(id: String, now: Long = System.currentTimeMillis()): NotebookLibrary = metadata(id) {
    it.copy(trashed = false, folder = if (isFolderTrashed(it.folder)) "" else it.folder,
        modified = maxOf(now,it.modified.coerceAtMost(Long.MAX_VALUE-1)+1), conflictSourceId = null,
        restoredFromTrash = true)
}

/** Only the explicit trash confirmation may permanently remove a folder and its entire contents. */
fun NotebookLibrary.deleteTrashedFolder(id: String): NotebookLibrary {
    if (!isFolderTrashed(id)) return this
    val removed = folderSubtree(id)
    val removedBooks = books.filter { it.folder in removed }.map { it.id }.toSet()
    val remaining = books.filterNot { it.id in removedBooks }
    return copy(books = remaining, selectedId = selectedId?.takeIf { it !in removedBooks } ?: remaining.firstOrNull()?.id,
        folders = folders.filterNot { it in removed }, folderDetails = folderDetails.filterNot { it.id in removed },
        deletedBookIds = deletedBookIds + removedBooks, deletedFolderIds = deletedFolderIds + removed).withConflictTrash()
}

fun NotebookLibrary.emptyTrash(): NotebookLibrary {
    var result = this
    trashFolderRoots().forEach { result = result.deleteTrashedFolder(it.id) }
    result.books.filter { result.isNotebookTrashed(it) }.forEach { result = result.delete(it.id) }
    return result
}

internal fun writeDeletedIds(data: DataOutputStream, ids: Set<String>) {
    require(ids.size <= NotebookLibrary.MAX_DELETED_IDS)
    data.writeInt(ids.size);ids.sorted().forEach(data::writeUTF)
}
internal fun readDeletedIds(data: DataInputStream): Set<String> {
    val count = data.readInt();require(count in 0..NotebookLibrary.MAX_DELETED_IDS)
    return List(count) { data.readUTF().also { require(it.isNotBlank() && it.length <= 80) } }.toSet()
}
