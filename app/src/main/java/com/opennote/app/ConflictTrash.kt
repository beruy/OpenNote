package com.opennote.app

/** Conflict recoveries follow their source into Trash. Their content is never discarded here. */
internal fun NotebookLibrary.withConflictTrash(): NotebookLibrary {
    val byId=books.associateBy { it.id }
    var changed=false
    val updated=books.map { book ->
        if (book.trashed || book.conflictSourceId==null) return@map book
        val seen=mutableSetOf(book.id)
        var source=book.conflictSourceId
        var deleted=false
        var modified=book.modified
        while (source!=null && seen.add(source)) {
            if (source in deletedBookIds) { deleted=true;break }
            val parent=byId[source] ?: break
            if (isNotebookTrashed(parent)) { deleted=true;modified=maxOf(modified,parent.modified);break }
            source=parent.conflictSourceId
        }
        if (deleted) { changed=true;book.copy(trashed=true,modified=modified) } else book
    }
    return if (changed) copy(books=updated) else this
}
