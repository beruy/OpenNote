package com.opennote.app.reader.core

import java.io.File
import java.util.Properties

/**
 * A place in a book. [position] uses the reader's own format ("page:fraction" for PDF,
 * "chapter:item:offset" for EPUB); [label] says where it is ("Page 5", a chapter title) and
 * [snippet] quotes the text there.
 */
data class Bookmark(val position: String, val label: String, val snippet: String, val createdAt: Long)

/**
 * The bookmarks of all books, and for each book the last sentence heard while reading aloud, so
 * that reading aloud continues from there. Kept as small files in the app's data folder.
 */
class Bookmarks(dataDir: File) {
    private val file = File(dataDir, "bookmarks.tsv")
    private val heardFile = File(dataDir, "heard.properties")
    private val marks = ArrayList<Pair<String, Bookmark>>()
    private val heard = Properties()

    init {
        if (file.isFile) {
            file.readLines(Charsets.UTF_8).forEach { line ->
                val parts = line.split('\t')
                if (parts.size >= 5) {
                    marks += parts[0] to Bookmark(parts[1], parts[3], parts[4], parts[2].toLongOrNull() ?: 0L)
                }
            }
        }
        if (heardFile.isFile) runCatching { heardFile.inputStream().use(heard::load) }
    }

    /** The book's bookmarks in reading order. */
    @Synchronized
    fun of(bookId: String): List<Bookmark> =
        marks.filter { it.first == bookId }.map { it.second }.sortedWith { a, b -> compare(a.position, b.position) }

    @Synchronized
    fun add(bookId: String, bookmark: Bookmark) {
        marks += bookId to bookmark
        save()
    }

    @Synchronized
    fun remove(bookId: String, createdAt: Long) {
        marks.removeAll { it.first == bookId && it.second.createdAt == createdAt }
        save()
    }

    /** Forgets everything about a book removed from the library. */
    @Synchronized
    fun removeBook(bookId: String) {
        marks.removeAll { it.first == bookId }
        save()
        if (heard.remove(bookId) != null) saveHeard()
    }

    /** Where reading aloud stopped in the book, in the reader's own format; null if never read aloud. */
    @Synchronized
    fun heard(bookId: String): String? = heard.getProperty(bookId)

    @Synchronized
    fun setHeard(bookId: String, value: String) {
        if (heard.getProperty(bookId) == value) return
        heard.setProperty(bookId, value)
        saveHeard()
    }

    private fun save() {
        val text = marks.joinToString("") { (book, mark) ->
            listOf(book, mark.position, mark.createdAt.toString(), mark.label, mark.snippet)
                .joinToString("\t") { clean(it) } + "\n"
        }
        write(file, text)
    }

    private fun saveHeard() {
        val temp = File(heardFile.path + ".tmp")
        runCatching {
            temp.outputStream().use { heard.store(it, "OpenReader: last sentence heard per book") }
            replaceFile(temp, heardFile)
        }
    }

    private fun write(target: File, text: String) {
        runCatching {
            target.parentFile?.mkdirs()
            val temp = File(target.path + ".tmp")
            temp.writeText(text, Charsets.UTF_8)
            replaceFile(temp, target)
        }
    }

    companion object {
        private fun clean(value: String) = value.replace(Regex("[\\t\\r\\n]+"), " ").trim()

        /** Orders positions such as "3:0.25" or "2:14:0" by their numbers, left to right. */
        fun compare(a: String, b: String): Int {
            val x = a.split(':').map { it.toDoubleOrNull() ?: 0.0 }
            val y = b.split(':').map { it.toDoubleOrNull() ?: 0.0 }
            for (i in 0 until maxOf(x.size, y.size)) {
                val c = x.getOrElse(i) { 0.0 }.compareTo(y.getOrElse(i) { 0.0 })
                if (c != 0) return c
            }
            return 0
        }

        /** A short quotation of [text] for a bookmark: about [length] characters, cut at a word. */
        fun snippet(text: String, length: Int = 90): String {
            val flat = text.replace(Regex("\\s+"), " ").trim()
            if (flat.length <= length) return flat
            val cut = flat.lastIndexOf(' ', length).takeIf { it > length / 2 } ?: length
            return flat.substring(0, cut) + "…"
        }
    }
}
