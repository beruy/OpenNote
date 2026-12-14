package com.opennote.app

import android.content.Context
import android.net.Uri
import java.io.File
import org.json.JSONArray
import org.json.JSONObject

internal object PdfDocumentImport {
    fun prepare(context: Context, uri: Uri, name: String): Pair<String, List<Pair<Int, Int>>> {
        val id = PdfDocuments.copy(context, uri, name)
        try {
            PdfTiles.initialize(context)
            PdfMetadata.initialize(context)
            val sizes = PdfTiles.engine().inspect(id)
            val metadata = File(PdfDocuments.file(id).parentFile, "$id.json")
            val json = JSONObject(metadata.readText()).put("pageCount", sizes.size)
                .put("sizes", JSONArray(sizes.map { JSONArray(listOf(it.first, it.second)) }))
            PdfImportFiles.writeJson(metadata, json)
            return id to sizes
        } catch (error: Throwable) { PdfDocuments.discard(id); throw error }
    }

    fun read(context: Context, uri: Uri, selected: List<Int>?, name: String, existingId: String? = null,
        progress: (Int, Int) -> Unit = { _, _ -> }): PdfImportOutcome {
        PdfDocuments.initialize(context)
        val (id, dimensions) = if (existingId == null) prepare(context, uri, name) else {
            val sizes = JSONObject(File(PdfDocuments.file(existingId).parentFile, "$existingId.json").readText()).getJSONArray("sizes")
            existingId to List(sizes.length()) { sizes.getJSONArray(it).let { row -> row.getInt(0) to row.getInt(1) } }
        }
        try {
            val pages = selected ?: dimensions.indices.toList()
            require(pages.size in 1..NotebookCodec.MAX_PAGES && pages.distinct().size == pages.size && pages.all { it in dimensions.indices })
            val notes = pages.mapIndexed { order, index ->
                if (Thread.currentThread().isInterrupted) throw InterruptedException("PDF import cancelled")
                progress(order, pages.size)
                val (width, height) = dimensions[index]
                val size = PageSize.millimeters(width * 25.4f / 72, height * 25.4f / 72)
                val background = Ink(objectPoints(0f, 0f, 1f, 1f), 0xFF000000.toInt(), 1f, InkTool.IMAGE,
                    image = PdfSource(id, index).encode(), locked = true, isBackground = true)
                NoteDocument(strokes = listOf(background), undo = emptyList(), pageSize = size, linkAnchor = PdfMetadata.anchor(id, index))
            }
            return PdfImportOutcome(Notebook(notes), emptyList(), emptyList(), false)
        } catch (error: Throwable) { PdfDocuments.discard(id); throw error }
    }
}
