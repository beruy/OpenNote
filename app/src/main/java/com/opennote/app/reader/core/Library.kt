package com.opennote.app.reader.core

import java.io.File
import java.io.RandomAccessFile

/** OpenNote's reader opens PDFs only. */
enum class BookFormat { PDF }

/** Finds out from the file's first bytes whether it is a PDF; null for anything else. */
fun detectFormat(file: File): BookFormat? {
    if (!file.isFile || file.length() < 8) return null
    val head = ByteArray(1024)
    val count = RandomAccessFile(file, "r").use { it.read(head) }
    if (count <= 0) return null
    val text = String(head, 0, count, Charsets.ISO_8859_1)
    return if (text.contains("%PDF-")) BookFormat.PDF else null
}

/** A new file in [dir] named after [name] (cleaned of characters Android and Windows reject). */
fun uniqueFile(dir: File, name: String): File {
    dir.mkdirs()
    val clean = name.replace(Regex("[\\\\/:*?\"<>|\\u0000-\\u001f]"), "_").trim().ifEmpty { "book" }.take(120)
    val dot = clean.lastIndexOf('.')
    val stem = if (dot > 0) clean.substring(0, dot) else clean
    val ext = if (dot > 0) clean.substring(dot) else ""
    var file = File(dir, clean)
    var n = 2
    while (file.exists()) {
        file = File(dir, "$stem ($n)$ext")
        n++
    }
    return file
}

/**
 * One book in the library. [position] is reader-specific ("page:offset" for PDF,
 * "chapter:item:offset" for EPUB); [progress] is 0..1 for the progress bar.
 */
data class BookEntry(
    val id: String,
    val title: String,
    val author: String,
    val format: BookFormat,
    val path: String,
    /** True when [path] is the reader's own copy (downloaded or imported) and may be deleted with the entry. */
    val ownCopy: Boolean,
    val driveId: String? = null,
    val driveModified: String? = null,
    val addedAt: Long = System.currentTimeMillis(),
    val lastOpened: Long = System.currentTimeMillis(),
    val position: String = "",
    val progress: Float = 0f,
) {
    val file get() = File(path)
}

/** The list of opened books, kept as a small tab-separated file in the app's data folder. */
class Library(val dataDir: File) {
    val booksDir = File(dataDir, "books").apply { mkdirs() }
    private val indexFile = File(dataDir, "library.tsv")
    private val entries = LinkedHashMap<String, BookEntry>()

    init {
        if (indexFile.isFile) {
            indexFile.readLines(Charsets.UTF_8).forEach { line -> decode(line)?.let { entries[it.id] = it } }
        }
    }

    @Synchronized
    fun all(): List<BookEntry> = entries.values.sortedByDescending { it.lastOpened }

    @Synchronized
    fun find(id: String): BookEntry? = entries[id]

    @Synchronized
    fun findByDrive(driveId: String): BookEntry? = entries.values.firstOrNull { it.driveId == driveId }

    @Synchronized
    fun put(entry: BookEntry) {
        entries[entry.id] = entry
        save()
    }

    @Synchronized
    fun updatePosition(id: String, position: String, progress: Float) {
        val entry = entries[id] ?: return
        entries[id] = entry.copy(position = position, progress = progress.coerceIn(0f, 1f), lastOpened = System.currentTimeMillis())
        save()
    }

    @Synchronized
    fun remove(id: String) {
        val entry = entries.remove(id) ?: return
        if (entry.ownCopy && entry.file.parentFile?.canonicalPath == booksDir.canonicalPath) entry.file.delete()
        save()
    }

    /** A file name inside [booksDir] for a new copy, keeping the original name readable. */
    fun copyTarget(name: String): File = uniqueFile(booksDir, name)

    /** Builds an entry for a file that was just opened. */
    fun describe(file: File, id: String, displayName: String, format: BookFormat, ownCopy: Boolean,
                 driveId: String? = null, driveModified: String? = null): BookEntry {
        val previous = entries[id]
        val title = displayName.substringBeforeLast('.').ifBlank { displayName }
        val author = ""
        return BookEntry(
            id = id, title = title, author = author, format = format, path = file.absolutePath, ownCopy = ownCopy,
            driveId = driveId, driveModified = driveModified,
            addedAt = previous?.addedAt ?: System.currentTimeMillis(),
            lastOpened = System.currentTimeMillis(),
            position = previous?.position.orEmpty(), progress = previous?.progress ?: 0f,
        )
    }

    private fun save() {
        val temp = File(dataDir, "library.tsv.tmp")
        temp.writeText(entries.values.joinToString("\n") { encode(it) }, Charsets.UTF_8)
        if (!temp.renameTo(indexFile)) {
            indexFile.delete()
            temp.renameTo(indexFile)
        }
    }

    private fun encode(e: BookEntry): String = listOf(
        "1", e.id, e.title, e.author, e.format.name, e.path, if (e.ownCopy) "1" else "0",
        e.driveId.orEmpty(), e.driveModified.orEmpty(), e.addedAt.toString(), e.lastOpened.toString(),
        e.position, e.progress.toString(),
    ).joinToString("\t") { escape(it) }

    private fun decode(line: String): BookEntry? {
        val f = line.split('\t').map(::unescape)
        if (f.size < 13 || f[0] != "1") return null
        return runCatching {
            BookEntry(
                id = f[1], title = f[2], author = f[3], format = BookFormat.valueOf(f[4]), path = f[5],
                ownCopy = f[6] == "1", driveId = f[7].ifEmpty { null }, driveModified = f[8].ifEmpty { null },
                addedAt = f[9].toLong(), lastOpened = f[10].toLong(), position = f[11], progress = f[12].toFloat(),
            )
        }.getOrNull()
    }

    private fun escape(value: String) = value.replace("\\", "\\\\").replace("\t", "\\t").replace("\n", "\\n").replace("\r", "")

    private fun unescape(value: String): String {
        if (value.indexOf('\\') < 0) return value
        val out = StringBuilder()
        var i = 0
        while (i < value.length) {
            val c = value[i]
            if (c == '\\' && i + 1 < value.length) {
                when (value[i + 1]) {
                    't' -> out.append('\t')
                    'n' -> out.append('\n')
                    else -> out.append(value[i + 1])
                }
                i += 2
            } else {
                out.append(c)
                i++
            }
        }
        return out.toString()
    }
}
