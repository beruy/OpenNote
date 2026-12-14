package com.opennote.app

import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.Base64
import java.util.UUID
import org.json.JSONArray
import org.json.JSONObject

internal data class PdfPageRequest(val order: Int, val sourcePage: Int, val budget: Int,
    val shrinks: Int, val quality: Int, val metadata: Boolean, val skipNavigation: Boolean,
    val overlapEncoding: Boolean = true)

internal data class PdfImportOutcome(val notebook: Notebook, val missingText: List<Int>,
    val replaced: List<Int>, val navigationSkipped: Boolean) {
    val message: String? get() = buildList {
        if (missingText.isNotEmpty()) add("No searchable text on pages ${pdfPageRanges(missingText)}.")
        if (replaced.isNotEmpty()) add("Pages replaced: ${pdfPageRanges(replaced)}.")
        if (navigationSkipped) add("PDF navigation metadata could not be read.")
    }.joinToString(" ").ifEmpty { null }
}

internal fun pdfPageRanges(pages: List<Int>): String {
    val ranges = mutableListOf<String>()
    val sorted = pages.distinct().sorted()
    var index = 0
    while (index < sorted.size) {
        val first = sorted[index]
        var last = first
        while (index + 1 < sorted.size && sorted[index + 1] == last + 1) last = sorted[++index]
        ranges += if (first == last) "$first" else "$first–$last"
        index++
    }
    return ranges.joinToString(", ")
}

internal class PdfHelperDied : Exception("The PDF helper process stopped")

/** A failed metadata pass gets a clean render-only pass. Two failed render passes replace the page. */
internal class PdfPageRecovery {
    var metadataDisabled = false
        private set
    private var renderFailures = 0
    fun failed(stage: String): Boolean {
        if (stage == "render" || metadataDisabled) renderFailures++
        metadataDisabled = true
        return renderFailures >= 2
    }
}

/** This is temporary IPC data. Notebook and library serialization continue to use their existing codecs. */
internal class PdfImportFiles(val directory: File) {
    val source = File(directory, "source.pdf")
    private val planFile = File(directory, "plan.json")
    fun plan(): JSONObject = JSONObject(planFile.readText())
    fun writePlan(selected: List<Int>, includeLinks: Boolean) {
        writeJson(planFile, JSONObject().put("selected", JSONArray(selected))
            .put("includeLinks", includeLinks).put("bookmarkSource", UUID.randomUUID().toString())
            .put("anchors", JSONArray(selected.map { UUID.randomUUID().toString() })))
    }
    fun image(order: Int) = File(directory, "$order.image")
    fun metadata(order: Int) = File(directory, "$order.json")
    fun complete(order: Int) = image(order).isFile && metadata(order).isFile
    fun page(order: Int) = JSONObject(metadata(order).readText())
    fun stage(order: Int): String = runCatching {
        JSONObject(File(directory, "stage.json").readText()).takeIf { it.getInt("order") == order }?.getString("stage")
    }.getOrNull() ?: "render"
    fun mark(order: Int, stage: String, size: PageSize? = null) {
        val json = JSONObject().put("order", order).put("stage", stage)
        size?.let { json.put("width", it.width).put("height", it.height) }
        writeJson(File(directory, "stage.json"), json)
    }
    fun dimensions(): PageSize = runCatching {
        val json = JSONObject(File(directory, "stage.json").readText())
        PageSize(json.getDouble("width").toFloat(), json.getDouble("height").toFloat())
    }.getOrDefault(PageSize())

    fun savePage(request: PdfPageRequest, bytes: ByteArray, size: PageSize, text: String,
        targets: Set<Int>, hint: PdfEncodingHint) {
        writeBytes(image(request.order), bytes)
        writeJson(metadata(request.order), JSONObject().put("source", request.sourcePage)
            .put("width", size.width).put("height", size.height).put("text", text)
            .put("targets", JSONArray(targets.toList())).put("replaced", false)
            .put("encodedLength", 4 * ((bytes.size + 2) / 3))
            .put("shrinks", hint.shrinks).put("quality", hint.quality))
    }
    fun replacePage(order: Int, sourcePage: Int) {
        val size = dimensions()
        writeBytes(image(order), byteArrayOf())
        writeJson(metadata(order), JSONObject().put("source", sourcePage)
            .put("width", size.width).put("height", size.height).put("text", "")
            .put("targets", JSONArray()).put("replaced", true).put("encodedLength", 0)
            .put("shrinks", 0).put("quality", 0))
    }
    fun assemble(selected: List<Int>, navigationSkipped: Boolean): PdfImportOutcome {
        val plan = plan()
        val anchors = plan.getJSONArray("anchors")
        val missing = mutableListOf<Int>()
        val replaced = mutableListOf<Int>()
        val targets = mutableSetOf<Int>()
        val pages = selected.mapIndexed { order, sourcePage ->
            if (Thread.currentThread().isInterrupted) throw InterruptedException("PDF import cancelled")
            require(complete(order)) { "Incomplete PDF page ${sourcePage + 1}" }
            val page = page(order)
            require(page.getInt("source") == sourcePage)
            val size = PageSize(page.getDouble("width").toFloat(), page.getDouble("height").toFloat())
            val references = page.getJSONArray("targets")
            repeat(references.length()) { targets += references.getInt(it) }
            val document = if (page.getBoolean("replaced")) {
                replaced += sourcePage + 1
                NoteDocument(strokes = listOf(Ink(objectPoints(.1f,.1f,.9f,.25f), 0xFF18243B.toInt(),
                    24f, InkTool.TEXT, text = "Page ${sourcePage + 1} could not be imported")), undo = emptyList(), pageSize = size)
            } else {
                val encoded = Base64.getEncoder().encodeToString(image(order).readBytes())
                require(encoded.length == page.getInt("encodedLength"))
                val background = Ink(objectPoints(0f,0f,1f,1f), 0xFF000000.toInt(), 1f, InkTool.IMAGE,
                    image = EmbeddedMediaPool.share(encoded), locked = true, isBackground = true, text = page.getString("text"))
                if (background.pdfTextBlocks().isEmpty()) missing += sourcePage + 1
                NoteDocument(strokes = listOf(background), undo = emptyList(), pageSize = size)
            }
            document
        }
        return PdfImportOutcome(Notebook(pages.mapIndexed { order, page ->
            if (selected[order] in targets) page.copy(linkAnchor = anchors.getString(order)) else page
        }), missing, replaced, navigationSkipped)
    }
    companion object {
        fun job(cache: File, id: String): PdfImportFiles {
            require(runCatching { UUID.fromString(id).toString() == id }.getOrDefault(false))
            return PdfImportFiles(File(File(cache, "pdf-import"), id))
        }
        fun writeJson(file: File, json: JSONObject) = writeBytes(file, json.toString().toByteArray())
        fun writeBytes(file: File, bytes: ByteArray) {
            val pending = File(file.parentFile, file.name + ".tmp")
            pending.writeBytes(bytes)
            Files.move(pending.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
        }
    }
}

/** The coordinator advances only after an atomic page result, including when its acknowledgement was lost. */
internal fun runPdfImport(files: PdfImportFiles, selected: List<Int>, imageBudget: Long,
    progress: (Int, Int) -> Unit, importPage: (PdfPageRequest) -> Unit): PdfImportOutcome {
    var remaining = imageBudget
    var shrinks = 0
    var quality = 0
    var skipNavigation = false
    var overlapEncoding = true
    for ((order, sourcePage) in selected.withIndex()) {
        val recovery = PdfPageRecovery()
        while (!files.complete(order)) {
            if (Thread.currentThread().isInterrupted) throw InterruptedException("PDF import cancelled")
            progress(order, selected.size)
            val request = PdfPageRequest(order, sourcePage,
                (remaining / (selected.size - order) * 3 / 4).coerceIn(4096L, PDF_PAGE_MAX_BYTES.toLong()).toInt(),
                shrinks, quality, !recovery.metadataDisabled, skipNavigation, overlapEncoding)
            files.mark(order, "render")
            try {
                importPage(request)
                check(files.complete(order)) { "The PDF helper returned an incomplete page" }
            } catch (_: PdfHelperDied) {
                // Continue with the smaller serial memory footprint if the worker dies.
                overlapEncoding = false
                if (files.complete(order)) break
                val stage = files.stage(order)
                if (stage == "lookahead") continue
                if (stage == "navigation") skipNavigation = true
                if (recovery.failed(stage)) files.replacePage(order, sourcePage)
            }
        }
        val result = files.page(order)
        remaining = (remaining - result.getInt("encodedLength")).coerceAtLeast(0L)
        shrinks = result.getInt("shrinks")
        quality = result.getInt("quality")
    }
    return files.assemble(selected, skipNavigation)
}
