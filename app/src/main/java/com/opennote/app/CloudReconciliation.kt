package com.opennote.app

import java.io.IOException
import java.security.MessageDigest
import java.util.UUID

private fun NoteDocument.cloudContent() = withSettingsOf(NoteDocument()).copy(undo=emptyList(),redo=emptyList())
private fun NamedNotebook.cloudContent(): NamedNotebook {
    val source = notebook.pages
    val pages = object : AbstractList<NoteDocument>() {
        override val size: Int get() = source.size
        override fun get(index: Int) = source[index].cloudContent()
    }
    return copy(modified=0,notebook=notebook.copy(current=0,pages=pages))
}
private fun NamedNotebook.contentEquals(other: NamedNotebook) =
    copy(modified = 0).sameCloudContent(other.copy(modified = 0))

/** Alignment needs equality keys, not three retained copies of all decoded pages. */
private fun NoteDocument.cloudKey(): String {
    val digest = MessageDigest.getInstance("SHA-256")
    NoteCodec.write(cloudContent(), java.security.DigestOutputStream(DiscardOutputStream, digest))
    return digest.digest().localHex()
}

/** Retains the legacy deterministic UUID, so upgrading never creates a second recovery copy. */
internal fun conflictRecoveryId(book: NamedNotebook): String {
    val content=book.cloudContent()
    val hash=MessageDigest.getInstance("SHA-256")
    writeCloudLibrary(NotebookLibrary(listOf(content),content.id),java.security.DigestOutputStream(DiscardOutputStream,hash))
    return UUID.nameUUIDFromBytes(book.id.toByteArray()+hash.digest()).toString()
}

/** Old copies are linked only when their entire saved content reproduces the original UUID. */
private fun linkDeletedLegacyConflicts(library: NotebookLibrary, candidates: List<NamedNotebook>, deleted: Set<String>): NotebookLibrary {
    var changed=false
    val sources=candidates.distinctBy { it.id to it.name }
    val books=library.books.map { copy ->
        if (copy.conflictSourceId!=null || copy.restoredFromTrash || copy.trashed || !copy.name.endsWith(" (sync conflict)")) return@map copy
        val stem=copy.name.removeSuffix(" (sync conflict)")
        val possible=sources.filter { it.id!=copy.id && it.name.take(64)==stem &&
            (it.trashed || it.id in deleted || library.isFolderTrashed(it.folder)) }
        val source=possible.firstOrNull { parent ->
            val restored=copy.notebook.remapNotebookLinks(mapOf(copy.id to parent.id))
            listOf(false,true).any { favorite -> listOf(false,true).any { trashed ->
                conflictRecoveryId(copy.copy(id=parent.id,name=parent.name,favorite=favorite,trashed=trashed,
                    notebook=restored,conflictSourceId=null,restoredFromTrash=false))==copy.id
            } }
        }
        if (source==null) copy else { changed=true;copy.copy(conflictSourceId=source.id) }
    }
    return if (changed) library.copy(books=books) else library
}
private class MergeConflict : RuntimeException()
private fun <T> choose(base: T, mine: T, theirs: T): T = when {
    mine == theirs || theirs == base -> mine
    mine == base -> theirs
    else -> throw MergeConflict()
}

/** A stable ordering for simultaneous new strokes, independent of device clocks and sync order. */
private fun inkKey(ink: Ink): String {
    val digest=MessageDigest.getInstance("SHA-256")
    NoteCodec.write(NoteDocument(listOf(ink),undo=emptyList()),java.security.DigestOutputStream(DiscardOutputStream,digest))
    return digest.digest().joinToString("") { "%02x".format(it) }
}

private object DiscardOutputStream : java.io.OutputStream() {
    override fun write(value: Int) {}
    override fun write(bytes: ByteArray, offset: Int, length: Int) {}
}

private fun addedInk(base: List<Ink>, next: List<Ink>): List<List<Ink>>? {
    var matched=0
    val additions=List(base.size+1) { mutableListOf<Ink>() }
    for (ink in next) {
        if (matched < base.size && ink == base[matched]) matched++ else additions[matched] += ink
    }
    return additions.takeIf { matched == base.size }
}

private data class InkOccurrence(val ink: Ink,val occurrence: Int)
/** Deterministic interleaving that preserves each device's drawing order (including images under ink). */
private fun interleaveInk(local: List<Ink>,remote: List<Ink>): List<Ink> {
    if (local.isEmpty()) return remote
    if (remote.isEmpty() || local == remote) return local
    fun occurrences(inks: List<Ink>): List<InkOccurrence> {
        val counts=mutableMapOf<Ink,Int>()
        return inks.map { ink -> val count=counts.getOrDefault(ink,0);counts[ink]=count+1;InkOccurrence(ink,count) }
    }
    val mine=occurrences(local);val theirs=occurrences(remote)
    val nodes=(mine+theirs).toSet()
    val outgoing=nodes.associateWith { mutableSetOf<InkOccurrence>() }
    val incoming=nodes.associateWith { 0 }.toMutableMap()
    listOf(mine,theirs).forEach { sequence -> sequence.zipWithNext().forEach { (a,b) ->
        if (outgoing.getValue(a).add(b)) incoming[b]=incoming.getValue(b)+1
    } }
    val keys = mutableMapOf<Ink, String>()
    val ready=java.util.PriorityQueue(compareBy<InkOccurrence> { keys.getOrPut(it.ink) { inkKey(it.ink) } }
        .thenBy { it.occurrence })
    incoming.filterValues { it == 0 }.keys.forEach(ready::add)
    val result=mutableListOf<Ink>()
    while (ready.isNotEmpty()) {
        val next=ready.remove();result+=next.ink
        outgoing.getValue(next).forEach { node ->
            val degree=incoming.getValue(node)-1;incoming[node]=degree
            if (degree==0) ready.add(node)
        }
    }
    if (result.size != nodes.size) throw MergeConflict()
    return result
}

/**
 * [this] looks like the hand-drawn [original] moved or restyled: pen or highlighter ink with the same shape, possibly
 * shifted. Text, pictures and other objects carry their content, so an equal outline says nothing about them.
 */
private fun Ink.derivedFrom(original: Ink): Boolean {
    if (original.tool != InkTool.PEN && original.tool != InkTool.HIGHLIGHTER) return false
    if (tool != original.tool || points.size != original.points.size || points.isEmpty()) return false
    val dx = points[0].x - original.points[0].x
    val dy = points[0].y - original.points[0].y
    return points.indices.all { index ->
        kotlin.math.abs(points[index].x - original.points[index].x - dx) < 1e-4f &&
            kotlin.math.abs(points[index].y - original.points[index].y - dy) < 1e-4f
    }
}

private fun mergeErasedAndAddedInk(base: List<Ink>, local: List<Ink>, remote: List<Ink>): List<Ink> {
    val baseSet = base.toSet()
    if (baseSet.size != base.size) throw MergeConflict()
    fun retained(inks: List<Ink>): Set<Ink> {
        val shared = inks.filter { it in baseSet }
        val set = shared.toSet()
        if (base.filter { it in set } != shared) throw MergeConflict()
        return set
    }
    val left = retained(local)
    val right = retained(remote)
    val common = left intersect right
    fun kept(inks: List<Ink>) = inks.filter { it !in baseSet || it in common }
    // Keep conflicting edits of existing structured objects recoverable.
    val additions = (local + remote).filter { it !in baseSet }
    val changedIds = additions.mapNotNull { it.objectId }.toSet()
    if (base.any { it !in common && it.objectId in changedIds }) throw MergeConflict()
    // Legacy structured objects lack IDs. Two replacements at the original position
    // cannot safely be treated as independent edits to that object.
    val removedByBoth = base.filter { it !in left && it !in right && it.tool != InkTool.PEN && it.tool != InkTool.HIGHLIGHTER }
    val localObjects = local.filter { it !in baseSet }.map { it.tool to it.points }.toSet()
    val remoteObjects = remote.filter { it !in baseSet }.map { it.tool to it.points }.toSet()
    if (removedByBoth.any { (it.tool to it.points) in localObjects && (it.tool to it.points) in remoteObjects })
        throw MergeConflict()
    // Pen ink has no object ID. When both devices removed the same stroke and one of them put back a moved or
    // restyled copy, merging would draw the stroke twice or bring back ink the other device erased.
    val unidentified = additions.filter { it.objectId == null }
    if (base.any { old -> old.objectId == null && old !in left && old !in right && unidentified.any { it.derivedFrom(old) } })
        throw MergeConflict()
    val shared = base.filter { it in common }
    val leftGaps = addedInk(shared, kept(local)) ?: throw MergeConflict()
    val rightGaps = addedInk(shared, kept(remote)) ?: throw MergeConflict()
    return buildList {
        for (gap in leftGaps.indices) {
            addAll(interleaveInk(leftGaps[gap], rightGaps[gap]))
            shared.getOrNull(gap)?.let(::add)
        }
    }
}

private fun mergePage(base: NoteDocument, mine: NoteDocument, theirs: NoteDocument): NoteDocument {
    val b=base.cloudContent();val m=mine.cloudContent();val t=theirs.cloudContent()
    if (m == t || t == b) return mine
    if (m == b) return theirs.withLocalInkHistory(mine)
    val localAdditions=addedInk(base.strokes,mine.strokes)
    val remoteAdditions=addedInk(base.strokes,theirs.strokes)
    val strokes=when {
        mine.strokes == theirs.strokes || theirs.strokes == base.strokes -> mine.strokes
        mine.strokes == base.strokes -> theirs.strokes
        localAdditions != null && remoteAdditions != null -> {
            // A shared stroke must occur only once, while repeated strokes on one device stay repeated.
            buildList {
                // Keep the gap around each shared stroke: a received insertion before an
                // in-flight local stroke must stay before it, rather than reorder the base.
                for (i in localAdditions.indices) {
                    addAll(interleaveInk(localAdditions[i],remoteAdditions[i]))
                    base.strokes.getOrNull(i)?.let(::add)
                }
            }
        }
        else -> mergeErasedAndAddedInk(base.strokes, mine.strokes, theirs.strokes)
    }
    val page=mine.copy(strokes=strokes,undo=emptyList(),redo=emptyList(),
        template=choose(base.template,mine.template,theirs.template),
        bookmarked=choose(base.bookmarked,mine.bookmarked,theirs.bookmarked),
        paperStyle=choose(base.paperStyle,mine.paperStyle,theirs.paperStyle),
        pageSize=choose(base.pageSize,mine.pageSize,theirs.pageSize),
        heading=choose(base.heading,mine.heading,theirs.heading),
        linkAnchor=choose(base.linkAnchor,mine.linkAnchor,theirs.linkAnchor))
    // Keep any attachments valid after merging independent additions.
    return page.copy(strokes=resolveConnectors(page.strokes,page.strokes,page.pageSize)).withLocalInkHistory(mine)
}

/** Rebase local edit indices around peer additions, keeping those additions in every undo state. */
internal fun NoteDocument.withLocalInkHistory(local: NoteDocument): NoteDocument {
    val page = withSettingsOf(local)
    if (strokes == local.strokes) {
        val retained = page.copy(undo = local.undo, redo = local.redo)
        return if (retained == local) local else retained
    }
    if (local.undo.isEmpty() && local.redo.isEmpty()) return page.copy(undo = emptyList(), redo = emptyList())
    if (strokes.size >= local.strokes.size && strokes.subList(0, local.strokes.size) == local.strokes)
        return page.copy(undo = local.undo, redo = local.redo)
    val locations = strokes.withIndex().groupBy({ it.value }, { it.index })
    val used = mutableMapOf<Ink, Int>()
    val localToMerged = local.strokes.map { ink ->
        val occurrence = used.getOrDefault(ink, 0)
        used[ink] = occurrence + 1
        locations[ink]?.getOrNull(occurrence)
    }
    if (localToMerged.filterNotNull().zipWithNext().any { (a, b) -> a >= b })
        return page.copy(undo = emptyList(), redo = emptyList())
    val originals = localToMerged.filterNotNull().toSet()
    fun rebase(history: List<InkEdit>, reverse: Boolean): List<InkEdit> {
        val sequence = strokes.indices.map { it in originals }.toMutableList()
        val visible = localToMerged.map { it != null }.toMutableList()
        val rebased = mutableListOf<InkEdit>()
        for (edit in history.asReversed()) {
            val remove = if (reverse) edit.added else edit.removed
            val insert = if (reverse) edit.removed else edit.added
            val before = sequence.indices.filter { sequence[it] }
            if (remove.any { it.index !in visible.indices || !visible[it.index] }) break
            if (insert.any { it.index !in 0 until visible.size - remove.size + insert.size }) break
            val removed = remove.map { item -> item.copy(index = before[visible.take(item.index).count { it }]) }
            removed.sortedByDescending { it.index }.forEach { sequence.removeAt(it.index) }
            remove.sortedByDescending { it.index }.forEach { visible.removeAt(it.index) }
            val inserted = insert.sortedBy { it.index }.map { item ->
                val after = sequence.indices.filter { sequence[it] }
                val index = after.getOrNull(visible.take(item.index).count { it }) ?: sequence.size
                sequence.add(index, true)
                visible.add(item.index, true)
                item.copy(index = index)
            }
            rebased += if (reverse) InkEdit(removed, inserted) else InkEdit(inserted, removed)
        }
        return rebased.asReversed()
    }
    return page.copy(undo = rebase(local.undo, true), redo = rebase(local.redo, false))
}

private fun Notebook.withLocalInkHistory(local: Notebook): Notebook {
    val alignment = try {
        alignPages(local.pages.map { it.cloudKey() }, pages.map { it.cloudKey() })
    } catch (_: MergeConflict) {
        return withLocalDrawingSettings(local)
    }
    val settings = withLocalDrawingSettings(local)
    val previous = alignment.matches.withIndex().mapNotNull { (old, next) -> next?.let { it to old } }.toMap()
    val open = alignment.matches[local.current] ?: settings.current
    return settings.mapStoredPages { index, page ->
        val retained = previous[index]?.let { pages[index].withLocalInkHistory(local.pages[it]) } ?: page
        if (index == open) retained.withSettingsOf(local.page) else retained
    }.copy(current = open)
}

private data class PageAlignment(val matches: List<Int?>, val inserted: Map<Int, List<Int>>)

/** Match unchanged pages first, then align equal-sized runs of edited pages between anchors. */
private fun <T> alignPages(base: List<T>, next: List<T>): PageAlignment {
    val indices = next.indices.groupBy { next[it] }
    val baseCounts = base.groupingBy { it }.eachCount()
    val unique = base.indices.mapNotNull { index ->
        indices[base[index]]?.singleOrNull()?.takeIf { baseCounts[base[index]] == 1 }?.let { index to it }
    }
    if (unique.zipWithNext().any { (a, b) -> a.second >= b.second }) throw MergeConflict()
    val matches = MutableList<Int?>(base.size) { null }
    val inserted = mutableMapOf<Int, List<Int>>()
    val anchors = listOf(-1 to -1) + unique + (base.size to next.size)
    for ((start, end) in anchors.zipWithNext()) {
        var a = start.first + 1
        var b = start.second + 1
        var endA = end.first
        var endB = end.second
        while (a < endA && b < endB && base[a] == next[b]) matches[a++] = b++
        while (a < endA && b < endB && base[endA - 1] == next[endB - 1]) matches[--endA] = --endB
        when {
            a == endA -> if (b < endB) inserted[a] = (b until endB).toList()
            b == endB -> Unit
            endA - a == endB - b -> {
                for (offset in 0 until endA - a) matches[a + offset] = b + offset
            }
            else -> throw MergeConflict()
        }
        if (end.first < base.size) matches[end.first] = end.second
    }
    return PageAlignment(matches, inserted)
}

private fun mergeBook(base: NamedNotebook, mine: NamedNotebook, theirs: NamedNotebook): NamedNotebook? = try {
    val ancestry=choose(base.conflictSourceId to base.restoredFromTrash,
        mine.conflictSourceId to mine.restoredFromTrash,theirs.conflictSourceId to theirs.restoredFromTrash)
    val b=base.notebook.pages;val m=mine.notebook.pages;val t=theirs.notebook.pages
    val original = b.map { it.cloudKey() }
    val local = m.map { it.cloudKey() }
    val remote = t.map { it.cloudKey() }
    var current = mine.notebook.current
    val pages = if (local == remote || remote == original) m
    else {
        val left = alignPages(original, local)
        val right = alignPages(original, remote)
        val merged = buildNotebookPages(base.notebook.onDisk != null || mine.notebook.onDisk != null || theirs.notebook.onDisk != null) {
            for (index in 0..b.size) {
                val addedHere = left.inserted[index].orEmpty()
                val addedThere = right.inserted[index].orEmpty()
                if (addedHere.isNotEmpty() && addedThere.isNotEmpty() &&
                    addedHere.map(local::get) != addedThere.map(remote::get)) throw MergeConflict()
                if (addedHere.isNotEmpty()) {
                    for (page in addedHere) {
                        if (page == mine.notebook.current) current = size
                        add(m[page])
                    }
                } else addedThere.forEach { add(t[it].withSettingsOf(mine.notebook.page)) }
                if (index == b.size) continue
                val ours = left.matches[index]
                val theirsIndex = right.matches[index]
                if (ours != null && ours == mine.notebook.current) current = size
                when {
                    ours != null && theirsIndex != null -> add(mergePage(b[index], m[ours], t[theirsIndex]))
                    ours != null && local[ours] != original[index] -> throw MergeConflict()
                    theirsIndex != null && remote[theirsIndex] != original[index] -> throw MergeConflict()
                }
            }
        }
        if (merged.size !in 1..NotebookCodec.MAX_PAGES) throw MergeConflict()
        merged
    }
    mine.copy(name=choose(base.name,mine.name,theirs.name),folder=choose(base.folder,mine.folder,theirs.folder),
        favorite=choose(base.favorite,mine.favorite,theirs.favorite),trashed=choose(base.trashed,mine.trashed,theirs.trashed),
        tags=choose(base.tags,mine.tags,theirs.tags),conflictSourceId=ancestry.first,
        restoredFromTrash=ancestry.second,modified=maxOf(mine.modified,theirs.modified),
        notebook=Notebook(pages,current.coerceIn(pages.indices)))
} catch (_: MergeConflict) { null }

/**
 * A permanent deletion on one device must not silently discard what the other device changed since the last common
 * state: an edit, or restoring the notebook from the trash. The deleted ID stays deleted; the changed notebook is kept
 * as a separate "(recovered)" notebook whose ID both devices derive identically from its content.
 * Without a common state there is no evidence of a change, so the deletion wins as before.
 */
private fun keptAfterDeletion(local: NotebookLibrary, remote: NotebookLibrary, deleted: Set<String>,
    base: NotebookLibrary?, merged: NotebookLibrary): List<NamedNotebook> {
    if (base == null) return emptyList()
    val originals = base.books.associateBy { it.id }
    val gone = merged.deletedBookIds
    fun changed(book: NamedNotebook, deletedHere: Set<String>): Boolean {
        if (book.id !in gone || book.id in deletedHere) return false
        val original = originals[book.id] ?: return false
        return !book.contentEquals(original)
    }
    val sources = local.books.filter { changed(it, local.deletedBookIds + deleted) } +
        remote.books.filter { changed(it, remote.deletedBookIds) }
    val rescued = mutableListOf<NamedNotebook>()
    for (book in sources) {
        val id = UUID.nameUUIDFromBytes(("recovered:" + conflictRecoveryId(book)).toByteArray()).toString()
        if (id in gone || merged.books.any { it.id == id } || rescued.any { it.id == id }) continue
        rescued += book.copy(id = id, name = book.name.take(64) + " (recovered)", favorite = false, trashed = false,
            folder = book.folder.takeIf { it in merged.folders && !merged.isFolderTrashed(it) }.orEmpty(),
            conflictSourceId = null, restoredFromTrash = false, notebook = book.notebook.remapNotebookLinks(mapOf(book.id to id)))
    }
    return rescued
}

/** Three-way reconciliation. Ambiguous edits are kept as a deterministic, non-duplicating recovery notebook. */
internal fun reconcileCloudLibrary(local: NotebookLibrary, remote: NotebookLibrary, base: NotebookLibrary?,
    deleted: Set<String> = emptySet()): NotebookLibrary {
    val candidates=local.books+remote.books+base?.books.orEmpty()
    val removed=local.deletedBookIds+remote.deletedBookIds+deleted
    val linkedLocal=linkDeletedLegacyConflicts(local,candidates,removed)
    val linkedRemote=linkDeletedLegacyConflicts(remote,candidates,removed)
    val merged=syncMerge(linkedLocal,linkedRemote,deleted,base)
    val mine=linkedLocal.books.associateBy { it.id };val theirs=linkedRemote.books.associateBy { it.id };val originals=base?.books?.associateBy { it.id }.orEmpty()
    val recoveries=mutableListOf<NamedNotebook>()
    val books=merged.books.map { winner ->
        val m=mine[winner.id] ?: return@map winner
        val t=theirs[winner.id] ?: return@map winner
        if (m.contentEquals(t)) return@map winner.copy(notebook=m.notebook)
        val b=originals[winner.id]
        val explicitRestore=m.restoredFromTrash && !m.trashed && m.modified>=t.modified || t.restoredFromTrash && !t.trashed && t.modified>=m.modified
        val knownRestore=b?.trashed==true && (!m.trashed && m.modified>b.modified && m.modified>=t.modified ||
            !t.trashed && t.modified>b.modified && t.modified>=m.modified)
        val deletionWins=(m.trashed || t.trashed) && !knownRestore && !explicitRestore
        fun honorDeletion(book: NamedNotebook) = if (deletionWins) book.copy(trashed=true,modified=maxOf(m.modified,t.modified)) else book
        if (m.copy(trashed=t.trashed,conflictSourceId=t.conflictSourceId,restoredFromTrash=t.restoredFromTrash).contentEquals(t)) return@map honorDeletion(
            if (explicitRestore) (if (m.restoredFromTrash && !m.trashed) m else t)
            else if (knownRestore && m.trashed!=t.trashed) (if (!m.trashed) m else t) else winner).copy(notebook=m.notebook)
        if (b != null) {
            if (m.contentEquals(b)) return@map honorDeletion(t.copy(notebook=t.notebook.withLocalInkHistory(m.notebook)))
            if (t.contentEquals(b)) return@map honorDeletion(m)
            mergeBook(b,m,t)?.let { return@map honorDeletion(it) }
        }
        // A missing baseline must never make a reconnect silently destroy an unpublished edit.
        val loser=if (winner === m || winner.contentEquals(m)) t else m
        val id=conflictRecoveryId(loser)
        if (id !in merged.deletedBookIds && merged.books.none { it.id == id } && recoveries.none { it.id == id })
            recoveries += loser.copy(id=id,name=loser.name.take(64)+" (sync conflict)",favorite=false,
                trashed=deletionWins || loser.trashed,conflictSourceId=loser.id,restoredFromTrash=false,
                notebook=loser.notebook.remapNotebookLinks(mapOf(loser.id to id)))
        honorDeletion(winner)
    }
    val rescued=keptAfterDeletion(linkedLocal,linkedRemote,deleted,base,merged)
    if (books.size+recoveries.size+rescued.size > NotebookLibrary.MAX_BOOKS) throw IOException("Keep space for a sync conflict notebook, then retry")
    val all=books+recoveries+rescued
    val selected=merged.selectedId?.takeIf { id -> all.any { it.id==id } } ?: all.firstOrNull()?.id
    val result=merged.copy(books=all,selectedId=selected).withConflictTrash()
    return if (result == local) local else result
}
