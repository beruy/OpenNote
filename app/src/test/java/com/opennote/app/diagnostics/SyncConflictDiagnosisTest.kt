package com.opennote.app.diagnostics

import com.opennote.app.*
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.lang.reflect.InvocationTargetException
import java.security.MessageDigest
import java.time.Instant

/** Offline only. No Android, network, credentials, or writes to the acquired files. */
class SyncConflictDiagnosisTest {
    private fun array(values: Iterable<Any?>) = JSONArray().also { out -> values.forEach { out.put(it ?: JSONObject.NULL) } }
    private fun obj(vararg values: Pair<String, Any?>) = JSONObject().also { out ->
        values.forEach { (key, value) -> out.put(key, value ?: JSONObject.NULL) }
    }
    private fun pageContent(page: NoteDocument) = page.withSettingsOf(NoteDocument()).copy(undo = emptyList(), redo = emptyList())
    private fun pages(book: NamedNotebook) = book.notebook.pages.map(::pageContent)
    private fun pageKey(page: NoteDocument): String {
        val hash = MessageDigest.getInstance("SHA-256")
        NoteCodec.write(pageContent(page), java.security.DigestOutputStream(java.io.OutputStream.nullOutputStream(), hash))
        return hash.digest().joinToString("") { "%02x".format(it) }
    }
    private fun metadata(book: NamedNotebook) = obj(
        "id" to book.id, "name" to book.name, "folder" to book.folder, "favorite" to book.favorite,
        "conflictSourceId" to book.conflictSourceId, "modified" to book.modified,
        "modifiedUTC" to Instant.ofEpochMilli(book.modified).toString(), "pages" to book.notebook.pages.size,
        "trashed" to book.trashed, "tags" to book.tags, "restoredFromTrash" to book.restoredFromTrash)

    private fun difference(before: NoteDocument, after: NoteDocument): JSONObject {
        fun subtract(a: List<Ink>, b: List<Ink>): List<Ink> {
            val counts = b.groupingBy { it }.eachCount().toMutableMap()
            return a.filter { ink ->
                val n = counts.getOrDefault(ink, 0)
                if (n > 0) { counts[ink] = n - 1; false } else true
            }
        }
        val removed = subtract(before.strokes, after.strokes)
        val added = subtract(after.strokes, before.strokes)
        val beforeIds = removed.mapNotNull { ink -> ink.objectId?.let { it to ink } }.toMap()
        val objectEdits = added.mapNotNull { next -> beforeIds[next.objectId]?.let { old ->
            obj("objectId" to next.objectId, "tool" to next.tool.name,
                "pointsChanged" to (old.points != next.points), "shapeChanged" to (old.shape != next.shape),
                "textChanged" to (old.text != next.text), "imageChanged" to (old.image != next.image),
                "styleChanged" to (old.copy(points = next.points, shape = next.shape, text = next.text, image = next.image) != next))
        } }
        var retained = 0
        for (ink in before.strokes) if (retained < after.strokes.size && after.strokes[retained] == ink) retained++
        return obj("removed" to removed.size, "added" to added.size,
            "copyStrokeSequenceContainedInCurrent" to (retained == after.strokes.size),
            "removedByTool" to obj(*removed.groupingBy { it.tool.name }.eachCount().map { it.key to it.value }.toTypedArray()),
            "addedByTool" to obj(*added.groupingBy { it.tool.name }.eachCount().map { it.key to it.value }.toTypedArray()),
            "removedNonBackground" to removed.count { !it.isBackground },
            "addedNonBackground" to added.count { !it.isBackground },
            "objectEdits" to array(objectEdits),
            "strokeOrderChanged" to (removed.isEmpty() && added.isEmpty() && before.strokes != after.strokes),
            "pageMetadataChanged" to (pageContent(before).copy(strokes = emptyList()) != pageContent(after).copy(strokes = emptyList())))
    }

    /** Exact page anchors first, then unique imported background, then positional comparison. */
    private fun compare(copy: Notebook, current: Notebook): JSONObject {
        val a = copy.pages.map(::pageContent)
        val b = current.pages.map(::pageContent)
        val used = mutableSetOf<Int>()
        val matches = mutableMapOf<Int, Pair<Int, String>>()
        a.forEachIndexed { index, page ->
            val exact = b.indices.firstOrNull { it !in used && b[it] == page }
            if (exact != null) { used += exact; matches[index] = exact to "exact-content" }
        }
        a.forEachIndexed { index, page ->
            if (index in matches) return@forEachIndexed
            val backgrounds = page.strokes.filter { it.isBackground }
            val candidates = if (backgrounds.isEmpty()) emptyList() else b.indices.filter {
                it !in used && b[it].strokes.filter { ink -> ink.isBackground } == backgrounds
            }
            if (candidates.size == 1) {
                used += candidates.single(); matches[index] = candidates.single() to "unique-background"
            }
        }
        if (a.size == b.size) a.indices.filterNot { it in matches }.forEach { index ->
            if (index !in used) { used += index; matches[index] = index to "position-in-equal-page-count" }
        }
        val changes = matches.entries.sortedBy { it.key }.mapNotNull { (index, match) ->
            val (other, method) = match
            if (a[index] == b[other]) null else difference(b[other], a[index]).also {
                it.put("copyPage", index + 1); it.put("currentPage", other + 1); it.put("alignment", method)
            }
        }
        val unmatchedA = a.indices.filterNot { it in matches }
        val unmatchedB = b.indices.filterNot { it in used }
        val allCopyContentPresent = unmatchedA.isEmpty() && changes.all {
            it.getBoolean("copyStrokeSequenceContainedInCurrent") && !it.getBoolean("pageMetadataChanged")
        } && matches.entries.sortedBy { it.key }.map { it.value.first }.zipWithNext().all { (x, y) -> x < y }
        return obj("samePagesInOrder" to (a == b), "samePageContentIgnoringOrder" to
            (changes.isEmpty() && unmatchedA.isEmpty() && unmatchedB.isEmpty()),
            "allCopyContentPresentInCurrentInOrder" to allCopyContentPresent,
            "pageMatches" to array(matches.entries.sortedBy { it.key }.map { (copyIndex, match) ->
                obj("copyPage" to copyIndex + 1, "currentPage" to match.first + 1, "alignment" to match.second)
            }),
            "copyPageCount" to a.size, "currentPageCount" to b.size,
            "differentPages" to array(changes), "unmatchedCopyPages" to array(unmatchedA.map { it + 1 }),
            "unmatchedCurrentPages" to array(unmatchedB.map { it + 1 }),
            "alignmentCaution" to "Unmatched pages are candidates, not proof of an insertion/deletion; positional matches are explicitly marked.")
    }

    private val reconciliation = Class.forName("com.opennote.app.CloudReconciliationKt")
    private fun call(name: String, vararg args: Any?): Any? {
        val method = reconciliation.declaredMethods.single { it.name == name && it.parameterCount == args.size }
        method.isAccessible = true
        try { return method.invoke(null, *args) } catch (error: InvocationTargetException) { throw error.targetException }
    }
    private fun failure(error: Throwable) = obj("exception" to error.javaClass.name,
        "frames" to array(error.stackTrace.filter { it.className == reconciliation.name }.map { "${it.methodName}:${it.lineNumber}" }))

    /** Annotates the exact ambiguous runs; the merge decision still comes from production code. */
    private fun alignmentEvidence(base: List<NoteDocument>, next: List<NoteDocument>): JSONObject {
        val locations = next.indices.groupBy { next[it] }
        val counts = base.groupingBy { it }.eachCount()
        val unique = base.indices.mapNotNull { index ->
            locations[base[index]]?.singleOrNull()?.takeIf { counts[base[index]] == 1 }?.let { index to it }
        }
        val crossed = unique.zipWithNext().firstOrNull { (a, b) -> a.second >= b.second }
        if (crossed != null) return obj("kind" to "unchanged-pages-reordered", "basePages" to array(listOf(crossed.first.first + 1, crossed.second.first + 1)),
            "nextPages" to array(listOf(crossed.first.second + 1, crossed.second.second + 1)))
        val anchors = listOf(-1 to -1) + unique + (base.size to next.size)
        for ((start, end) in anchors.zipWithNext()) {
            var a = start.first + 1; var b = start.second + 1
            var endA = end.first; var endB = end.second
            while (a < endA && b < endB && base[a] == next[b]) { a++; b++ }
            while (a < endA && b < endB && base[endA - 1] == next[endB - 1]) { endA--; endB-- }
            if (a != endA && b != endB && endA - a != endB - b)
                return obj("kind" to "unequal-unanchored-edited-page-runs", "basePages" to array((a until endA).map { it + 1 }),
                    "nextPages" to array((b until endB).map { it + 1 }),
                    "caution" to "No stable identity distinguishes edited, inserted, and deleted pages in this run.")
        }
        return obj("kind" to "no-ambiguous-run-found")
    }

    private fun replay(base: NamedNotebook?, mine: NamedNotebook, theirs: NamedNotebook): JSONObject {
        fun library(book: NamedNotebook) = NotebookLibrary(listOf(book), book.id,
            folders = listOf(book.folder).filter { it.isNotEmpty() })
        val result = reconcileCloudLibrary(library(mine), library(theirs), base?.let(::library))
        val copies = result.books.filter { it.id != mine.id }
        val answer = obj("base" to (base != null), "copyIds" to array(copies.map { it.id }),
            "copyCreated" to copies.isNotEmpty())
        if (base == null) return answer.put("path", if (copies.isEmpty()) "no-copy" else "a: b == null")
        val merged = call("mergeBook", base, mine, theirs)
        answer.put("mergeBookSucceeded", merged != null)
        if (merged != null || copies.isEmpty()) return answer.put("path", "no-copy")
        val bookFields = listOf("name", "folder", "favorite", "trashed", "tags", "ancestry")
        fun values(b: NamedNotebook): List<Any?> = listOf(b.name, b.folder, b.favorite, b.trashed, b.tags,
            b.conflictSourceId to b.restoredFromTrash)
        val bv = values(base); val mv = values(mine); val tv = values(theirs)
        answer.put("metadataConflicts", array(bookFields.indices.filter {
            mv[it] != tv[it] && mv[it] != bv[it] && tv[it] != bv[it]
        }.map(bookFields::get)))
        val bp = pages(base); val mp = pages(mine); val tp = pages(theirs)
        var alignmentFailed = false
        for ((side, next) in listOf("local" to mp, "remote" to tp)) {
            try { call("alignPages", bp, next) } catch (e: Throwable) {
                alignmentFailed = true; answer.put("alignFailure_$side", failure(e).put("pageRanges", alignmentEvidence(bp, next)))
            }
        }
        val pageFailures = mutableListOf<JSONObject>()
        // Reflect the production alignment so edited/inserted pages keep the exact base index.
        if (!alignmentFailed) {
            fun alignment(next: List<NoteDocument>): Pair<List<Int?>, Map<Int, List<Int>>> {
                val value = call("alignPages", bp, next)!!
                val matches = value.javaClass.getDeclaredMethod("getMatches").also { it.isAccessible = true }.invoke(value)
                val inserted = value.javaClass.getDeclaredMethod("getInserted").also { it.isAccessible = true }.invoke(value)
                @Suppress("UNCHECKED_CAST")
                return (matches as List<Int?>) to (inserted as Map<Int, List<Int>>)
            }
            val left = alignment(mp); val right = alignment(tp)
            val structures = mutableListOf<JSONObject>()
            for (index in 0..bp.size) {
                val x = left.second[index].orEmpty(); val y = right.second[index].orEmpty()
                if (x.isNotEmpty() && y.isNotEmpty() && x.map(mp::get) != y.map(tp::get))
                    structures += obj("baseGapBeforePage" to index + 1, "kind" to "different-pages-inserted-on-both-sides",
                        "localPages" to array(x.map { it + 1 }), "remotePages" to array(y.map { it + 1 }))
                if (index == bp.size) continue
                val m = left.first[index]; val t = right.first[index]
                if (m != null && t != null) {
                    try { call("mergePage", base.notebook.pages[index], mine.notebook.pages[m], theirs.notebook.pages[t]) }
                    catch (e: Throwable) {
                        pageFailures += failure(e).put("basePage", index + 1).put("localPage", m + 1).put("remotePage", t + 1)
                            .put("localEdit", difference(bp[index], mp[m])).put("remoteEdit", difference(bp[index], tp[t]))
                    }
                } else if (m != null && mp[m] != bp[index] || t != null && tp[t] != bp[index]) {
                    structures += obj("basePage" to index + 1, "kind" to "delete-versus-edit",
                        "localPage" to m?.plus(1), "remotePage" to t?.plus(1),
                        "localEdit" to if (m == null) obj("kind" to "page-deleted") else difference(bp[index], mp[m]),
                        "remoteEdit" to if (t == null) obj("kind" to "page-deleted") else difference(bp[index], tp[t]))
                }
            }
            answer.put("structuralConflicts", array(structures))
        }
        answer.put("pageFailures", array(pageFailures))
        return answer.put("path", when {
            alignmentFailed -> "b: alignPages"
            pageFailures.isNotEmpty() -> "c: mergePage (see production stack frames)"
            answer.getJSONArray("metadataConflicts").length() > 0 -> "d: metadata choose"
            else -> "b/e: page structure or page-count limit (see structuralConflicts)"
        })
    }

    @Test fun diagnoseOfflineCopies() {
        val configured = System.getProperty("opennote.diagnose")
        assumeTrue("Set -Dopennote.diagnose to the PC acquisition folder", !configured.isNullOrBlank())
        val root = File(configured!!).canonicalFile
        require(root.isDirectory && root.path.replace('\\', '/').contains("/build/sync-diagnosis"))
        val devices = listOf("SM-X700", "SM-X930")
        if (System.getProperty("opennote.diagnose.indexOnly") == "true") {
            val method = LibraryStore::class.java.getDeclaredMethod("readIndex", java.io.DataInputStream::class.java)
                .also { it.isAccessible = true }
            fun field(value: Any, name: String): Any? = value.javaClass.getDeclaredField(name)
                .also { it.isAccessible = true }.get(value)
            val indexes = devices.map { device ->
                val index = File(root, "$device/library.index.before").inputStream().use {
                    method.invoke(LibraryStore(File(root, "$device/files/library")), java.io.DataInputStream(it))!!
                }
                val books = field(index, "books") as List<*>
                @Suppress("UNCHECKED_CAST")
                val folders = field(index, "folderDetails") as List<FolderInfo>
                obj("device" to device, "folders" to array(folders.map {
                    obj("id" to it.id, "name" to it.name, "parentId" to it.parentId)
                }), "books" to array(books.map { entry ->
                    val info = field(entry!!, "metadata")!!
                    val id = field(entry, "id") as String
                    val prefix = MessageDigest.getInstance("SHA-256").digest(id.toByteArray(Charsets.UTF_8))
                        .joinToString("") { "%02x".format(it) }
                    obj("id" to id, "name" to field(entry, "name"), "folder" to field(info, "folder"),
                        "hashPrefix" to prefix, "pages" to array(field(entry, "pageFiles") as List<*>))
                }))
            }
            File(root, "index-inventory.json").writeText(array(indexes).toString(2), Charsets.UTF_8)
            return
        }
        val libraries = devices.associateWith { device ->
            require(File(root, "$device/manifest.json").isFile) { "Acquisition not complete: $device" }
            require(JSONObject(File(root, "$device/manifest.json").readText()).getBoolean("indexStable")) { "Library changed during acquisition: $device" }
            LibraryStore(File(root, "$device/files/library")).read()!!
        }
        val baselines = devices.associateWith { device -> File(root, "$device/files/cloud-baseline.oncb").let {
            if (it.isFile) it.inputStream().use(CloudBaselineCodec::read) else null
        } }
        val known = (libraries.values + baselines.values.mapNotNull { it?.library }).flatMap { it.books }
        fun target(book: NamedNotebook) = book.folder.contains("Fizik11", ignoreCase = true) ||
            libraries.values.any { lib -> lib.folderInfo(book.folder)?.name?.equals("Fizik11", ignoreCase = true) == true } ||
            book.conflictSourceId != null || book.name.contains("(sync conflict)")
        val relevant = known.filter(::target).map { it.id }.toSet()
        val inventory = devices.map { device -> obj("device" to device, "bookCount" to libraries.getValue(device).books.size,
            "books" to array(libraries.getValue(device).books.filter { it.id in relevant }.map { book ->
                metadata(book).put("pageHashes", array(book.notebook.pages.map(::pageKey)))
            })) }
        val baselineReport = devices.map { device ->
            val baseline = baselines[device]
            obj("device" to device, "exists" to (baseline != null), "fileId" to baseline?.file?.id,
                "version" to baseline?.file?.version, "books" to array(libraries.getValue(device).books.filter { it.id in relevant }.map { book ->
                    val old = baseline?.library?.books?.firstOrNull { it.id == book.id }
                    obj("id" to book.id, "presentInBase" to (old != null), "baseMetadata" to old?.let(::metadata),
                        "baseVsCurrent" to old?.let { compare(it.notebook, book.notebook) },
                        "sameCloudContent" to old?.sameCloudContent(book))
                }))
        }
        val recoveryMatches = mutableListOf<JSONObject>()
        val recoveryNotebooks = mutableMapOf<String, MutableList<Pair<String, Notebook>>>()
        for (device in devices) {
            val versions = NotebookVersions(File(root, "$device/files/recovery-points"))
            val decodedFiles = mutableSetOf<String>()
            for (book in known.distinctBy { it.id }) {
                val entries = versions.list(book.id)
                for (version in entries) {
                    // Decode every recovery point through the app's own codec, retaining relevant ones only.
                    val notebook = versions.read(book.id, version.fileName)
                    decodedFiles += version.fileName
                    val evidence = "$device/files/recovery-points/${version.fileName}"
                    val record = obj("device" to device, "bookId" to book.id, "evidence" to evidence,
                        "created" to version.created, "createdUTC" to Instant.ofEpochMilli(version.created).toString(),
                        "pages" to notebook.pages.size, "bytes" to version.bytes)
                    if (book.id in relevant) {
                        recoveryNotebooks.getOrPut(book.id) { mutableListOf() }.add(evidence to notebook)
                        record.put("vsCurrent", array(libraries.entries.mapNotNull { (otherDevice, lib) ->
                            lib.books.firstOrNull { it.id == book.id }?.let {
                                obj("device" to otherDevice, "comparison" to compare(notebook, it.notebook))
                            }
                        }))
                    }
                    recoveryMatches += record
                }
            }
            File(root, "$device/files/recovery-points").listFiles().orEmpty()
                .filter { it.extension == "onbk" && it.name !in decodedFiles }.forEach { file ->
                    val notebook = file.inputStream().buffered().use(NotebookCodec::read)
                    recoveryMatches += obj("device" to device, "bookId" to null,
                        "bookHash" to file.name.substringBefore('-'), "evidence" to "$device/files/recovery-points/${file.name}",
                        "created" to file.name.substringAfter('-').substringBefore('-').toLong(),
                        "pages" to notebook.pages.size, "bytes" to file.length(),
                        "note" to "Source ID absent from acquired current libraries and baselines; decoded with NotebookCodec.")
                }
        }
        val copies = libraries.values.flatMap { it.books }
            .filter { it.conflictSourceId != null || it.name.endsWith(" (sync conflict)") }
            .distinctBy { it.copy(notebook = Notebook(pages(it), 0)) }
        val copyReport = copies.map { copy ->
            val stem = copy.name.removeSuffix(" (sync conflict)")
            val candidates = known.filter { it.id != copy.id &&
                (it.id == copy.conflictSourceId || it.name.take(64) == stem) }.distinctBy { it.id to it.name }
            val lineage = mutableListOf<JSONObject>()
            for (source in candidates) {
                val restored = copy.notebook.remapNotebookLinks(mapOf(copy.id to source.id))
                for (favorite in listOf(false, true)) for (trashed in listOf(false, true)) {
                    val loser = copy.copy(id = source.id, name = source.name, favorite = favorite,
                        trashed = trashed, conflictSourceId = source.conflictSourceId, restoredFromTrash = source.restoredFromTrash,
                        notebook = restored)
                    if (conflictRecoveryId(loser) != copy.id) continue
                    val matchingDevices = libraries.filterValues { lib ->
                        lib.books.any { it.id == source.id && pages(it) == pages(loser) }
                    }.keys
                    val matchingBaselines = baselines.filterValues { base ->
                        base?.library?.books?.any { it.id == source.id && pages(it) == pages(loser) } == true
                    }.keys
                    val matchingRecoveries = recoveryNotebooks[source.id].orEmpty().filter { (_, nb) ->
                        nb.pages.map(::pageContent) == pages(loser)
                    }.map { it.first }
                    lineage += obj("sourceId" to source.id, "sourceName" to source.name,
                        "favorite" to favorite, "trashed" to trashed, "idReproduces" to true,
                        "matchingCurrentDevices" to array(matchingDevices), "matchingBaselineDevices" to array(matchingBaselines),
                        "matchingRecoveryFiles" to array(matchingRecoveries),
                        "noBaseReplayAgainstCurrent" to array(libraries.entries.mapNotNull { (device, lib) ->
                            lib.books.firstOrNull { it.id == source.id }?.let { winner ->
                                obj("device" to device, "result" to replay(null, loser, winner))
                            }
                        }))
                }
            }
            obj("copy" to metadata(copy), "copyDevices" to array(libraries.filterValues { lib ->
                lib.books.any { it.id == copy.id && pages(it) == pages(copy) }
            }.keys), "lineage" to array(lineage), "candidateSourceIds" to array(candidates.map { it.id }.distinct()),
                "comparisons" to array(libraries.entries.flatMap { (device, lib) -> candidates.mapNotNull { candidate ->
                    lib.books.firstOrNull { it.id == candidate.id }?.let { current ->
                        obj("device" to device, "sourceId" to current.id, "sourceName" to current.name,
                            "comparison" to compare(copy.notebook.remapNotebookLinks(mapOf(copy.id to current.id)), current.notebook))
                    }
                } }))
        }
        val replays = mutableListOf<JSONObject>()
        // Actual acquired triples: current peers against each acquired baseline.
        for (id in relevant) {
            val left = libraries.getValue(devices[0]).books.firstOrNull { it.id == id } ?: continue
            val right = libraries.getValue(devices[1]).books.firstOrNull { it.id == id } ?: continue
            for (device in devices) {
                val base = baselines[device]?.library?.books?.firstOrNull { it.id == id }
                replays += obj("id" to id, "local" to devices[0], "remote" to devices[1], "baseDevice" to device,
                    "historicalEvent" to false, "result" to replay(base, left, right))
            }
        }
        // Reconstruction: loser content proven by UUID, current source, current baseline, and recovery-point candidate bases.
        for (copy in copies) for (source in known.filter { it.id != copy.id &&
            (it.id == copy.conflictSourceId || it.name.take(64) == copy.name.removeSuffix(" (sync conflict)")) }.distinctBy { it.id }) {
            val loser = copy.copy(id = source.id, name = source.name, favorite = source.favorite, conflictSourceId = source.conflictSourceId,
                restoredFromTrash = source.restoredFromTrash, notebook = copy.notebook.remapNotebookLinks(mapOf(copy.id to source.id)))
            val candidateBases = baselines.entries.mapNotNull { (device, baseline) ->
                baseline?.library?.books?.firstOrNull { it.id == source.id }?.let { "$device/files/cloud-baseline.oncb" to it }
            } + recoveryNotebooks[source.id].orEmpty().map { (path, nb) -> path to source.copy(notebook = nb) }
            for ((evidence, base) in candidateBases) {
                replays += obj("id" to source.id, "copyId" to copy.id, "baseEvidence" to evidence,
                    "historicalEvent" to false, "metadataAssumption" to "Recovery-point notebooks contain no historical book metadata; source metadata is reused.",
                    "result" to replay(base, loser, source))
            }
        }
        val peers = relevant.mapNotNull { id ->
            val left = libraries.getValue(devices[0]).books.firstOrNull { it.id == id }
            val right = libraries.getValue(devices[1]).books.firstOrNull { it.id == id }
            if (left == null || right == null) null else obj("id" to id, "name" to left.name,
                "copyDevice" to devices[0], "currentDevice" to devices[1],
                "comparison" to compare(left.notebook, right.notebook),
                "reverseComparison" to compare(right.notebook, left.notebook))
        }
        val results = obj("inventory" to array(inventory), "baselines" to array(baselineReport), "peerComparisons" to array(peers),
            "recoveryPoints" to array(recoveryMatches), "copies" to array(copyReport), "replays" to array(replays))
        File(root, "decoded-diagnosis.json").writeText(results.toString(2), Charsets.UTF_8)
        println("Offline diagnosis: ${copies.size} copies, ${recoveryMatches.size} recovery points, ${replays.size} replays. Output: ${File(root, "decoded-diagnosis.json")}")
    }
}
