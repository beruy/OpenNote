package com.opennote.app

import java.io.File

/**
 * Search inside handwriting, imported PDFs and scanned pages (Notewise "quick search"): every
 * page's writing is read with handwriting recognition and its pictures with text recognition,
 * on the device and in the background. The words are kept in a small file next to the library,
 * keyed by a fingerprint of what is on the page, so a page is read again only after it changes.
 */
class SearchIndex(private val file: File) {
    private val texts = HashMap<String, String>()
    private var dirty = false

    @Synchronized fun load() {
        texts.clear()
        runCatching {
            if (!file.exists()) return
            val lines = file.readLines()
            val encoded = lines.firstOrNull() == "OpenNoteSearchIndex:2"
            (if (encoded) lines.drop(1) else lines).forEach { line ->
                val tab = line.indexOf('\t')
                if (tab > 0) {
                    val value = line.substring(tab + 1)
                    // A damaged cache entry must not hide all subsequent pages.
                    val decoded = if (encoded) runCatching {
                        String(java.util.Base64.getDecoder().decode(value), Charsets.UTF_8)
                    }.getOrNull() else value.replace("\\n", "\n")
                    if (decoded != null) texts[line.substring(0, tab)] = decoded
                }
            }
        }
    }
    @Synchronized fun save() {
        if (!dirty) return
        val temp = File(file.parentFile, file.name + ".tmp")
        temp.writeText("OpenNoteSearchIndex:2\n" + texts.entries.joinToString("\n") { (key, text) ->
            key + "\t" + java.util.Base64.getEncoder().encodeToString(text.toByteArray(Charsets.UTF_8))
        })
        java.nio.file.Files.move(temp.toPath(), file.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING)
        dirty = false
    }
    @Synchronized operator fun get(key: String): String? = texts[key]
    @Synchronized operator fun set(key: String, text: String) { texts[key] = text; dirty = true }
    /** Forgets pages that no longer exist, so the file does not grow forever. */
    @Synchronized fun keepOnly(keys: Set<String>) { if (texts.keys.retainAll(keys)) dirty = true }

    /** The words read from [page], or null when it has not been read yet (or has nothing to read). */
    fun textOf(page: NoteDocument): String? = pageFingerprint(page)?.let { get(it) }
}

/**
 * A fingerprint of what search reads on a page (handwriting and pictures), or null when there is
 * nothing to read. Typed text is searched directly and is not part of it.
 */
fun pageFingerprint(page: NoteDocument): String? {
    val readable = page.shownStrokes().filter { it.tool == InkTool.PEN || it.tool == InkTool.IMAGE }
    if (readable.isEmpty()) return null
    var hash = 1125899906842597L
    for (ink in readable) {
        hash = 31 * hash + ink.tool.ordinal
        if (ink.tool == InkTool.IMAGE) { hash = 31 * hash + ink.image.length; hash = 31 * hash + ink.image.hashCode() }
        for (p in ink.points) { hash = 31 * hash + java.lang.Float.floatToIntBits(p.x); hash = 31 * hash + java.lang.Float.floatToIntBits(p.y) }
    }
    return java.lang.Long.toHexString(hash) + "-" + readable.size
}

/**
 * The page's handwriting split into lines, top to bottom, each in the order it was written:
 * a stroke belongs to a line when its middle is level with the line's middle, within about a
 * letter's height. Recognition works line by line, as written text does.
 */
fun handwritingLines(page: NoteDocument): List<List<Ink>> {
    val pen = page.shownStrokes().filter { it.tool == InkTool.PEN && it.shape == null && it.points.size > 1 }
    if (pen.isEmpty()) return emptyList()
    val boxes = pen.map { selectionBounds(listOf(it), setOf(0))!! }
    val heights = boxes.map { it.maxY - it.minY }.sorted()
    val letter = heights[heights.size / 2].coerceAtLeast(0.004f)
    val lines = mutableListOf<MutableList<Int>>()
    val middles = mutableListOf<Float>()
    pen.indices.sortedBy { (boxes[it].minY + boxes[it].maxY) / 2 }.forEach { i ->
        val middle = (boxes[i].minY + boxes[i].maxY) / 2
        val line = middles.indexOfLast { kotlin.math.abs(it - middle) <= letter * 0.9f }
        if (line >= 0) { lines[line] += i; middles[line] = (middles[line] * (lines[line].size - 1) + middle) / lines[line].size }
        else { lines += mutableListOf(i); middles += middle }
    }
    return lines.sortedBy { middles[lines.indexOf(it)] }.map { line -> line.sorted().map { pen[it] } }
}

/** A short piece of [text] around the first [needle], for a search result. */
fun excerptAround(text: String, needle: String): String? {
    val found = text.indexOf(needle, ignoreCase = true)
    if (found < 0) return null
    val start = (found - 36).coerceAtLeast(0)
    val end = (found + needle.length + 76).coerceAtMost(text.length)
    return (if (start > 0) "…" else "") + text.substring(start, end).replace('\n', ' ') + if (end < text.length) "…" else ""
}
