package com.opennote.app

import androidx.core.graphics.scale
import android.content.Context
import android.net.Uri
import java.io.*
import java.util.zip.ZipFile
import javax.xml.parsers.SAXParserFactory
import org.xml.sax.Attributes
import org.xml.sax.InputSource
import org.xml.sax.SAXException
import org.xml.sax.helpers.DefaultHandler

val DOCUMENT_IMPORT_MIMES = arrayOf("application/pdf",
    "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
    "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
    "application/vnd.openxmlformats-officedocument.presentationml.presentation",
    "application/vnd.oasis.opendocument.text", "application/vnd.oasis.opendocument.spreadsheet",
    "application/vnd.oasis.opendocument.presentation")

data class OfficeSection(val title: String, val text: String)

/** ZIP parts are read individually; embedded movies/images are never inflated into memory. */
fun readOfficeSections(file: File): List<OfficeSection> = ZipFile(file).use { zip ->
    var xmlBytes = 0L
    fun parse(path: String, handler: DefaultHandler) {
        val entry = requireNotNull(zip.getEntry(path)) { "Missing document part: $path" }
        val bytes = zip.getInputStream(entry).use { source ->
            val out = ByteArrayOutputStream(); val buffer = ByteArray(8192)
            while (true) {
                val n = source.read(buffer); if (n < 0) break
                xmlBytes += n
                require(out.size() + n <= 16 * 1024 * 1024 && xmlBytes <= 64L * 1024 * 1024) { "Office document contains too much XML content" }
                out.write(buffer, 0, n)
            }
            out.toByteArray()
        }
        val declaration = bytes.toString(Charsets.UTF_8).replace("\u0000", "")
        require(!declaration.contains("<!DOCTYPE", true) && !declaration.contains("<!ENTITY", true)) { "XML document declarations are not supported" }
        val factory = SAXParserFactory.newInstance().apply {
            isNamespaceAware = true
            runCatching { setFeature("http://xml.org/sax/features/external-general-entities", false) }
            runCatching { setFeature("http://xml.org/sax/features/external-parameter-entities", false) }
        }
        val reader = factory.newSAXParser().xmlReader
        reader.entityResolver = org.xml.sax.EntityResolver { _, _ -> throw SAXException("External entities are not supported") }
        reader.contentHandler = handler
        reader.parse(InputSource(bytes.inputStream()))
    }
    fun text(path: String): String {
        val out = StringBuilder(); var capturing = 0
        parse(path, object : DefaultHandler() {
            override fun startElement(uri: String?, local: String, q: String?, a: Attributes) {
                if (local == "t" || (path == "content.xml" && local in setOf("p", "h"))) capturing++
                if (local == "tab") out.append('\t')
                if (local == "br" || local == "line-break") out.append('\n')
            }
            override fun characters(ch: CharArray, start: Int, length: Int) {
                if (capturing > 0) { out.append(ch, start, length); require(out.length <= 4_000_000) { "Office text is too long" } }
            }
            override fun endElement(uri: String?, local: String, q: String?) {
                if (local == "t" || (path == "content.xml" && local in setOf("p", "h"))) capturing--
                if (local == "tc" || local == "table-cell") out.append('\t')
                if (local in setOf("p", "tr", "h", "table-row")) out.append('\n')
            }
        })
        return out.toString().trim()
    }
    fun orderedParts(base: String, document: String, rels: String, element: String): List<Pair<String, String>> {
        val targets = mutableMapOf<String, String>()
        parse(rels, object : DefaultHandler() {
            override fun startElement(uri: String?, local: String, q: String?, a: Attributes) {
                if (local == "Relationship" && a.getValue("TargetMode") != "External") {
                    val target = a.getValue("Target") ?: return
                    val resolved = java.net.URI("$base/").resolve(target).normalize()
                    require(!resolved.isAbsolute && resolved.rawAuthority == null) { "Invalid Office part path" }
                    val path = resolved.path.removePrefix("/")
                    require(!path.split('/').contains("..")) { "Invalid Office part path" }
                    targets[a.getValue("Id")] = path
                }
            }
        })
        val ordered = mutableListOf<Pair<String, String>>()
        parse(document, object : DefaultHandler() {
            override fun startElement(uri: String?, local: String, q: String?, a: Attributes) {
                if (local == element) {
                    val id = (0 until a.length).firstOrNull { a.getLocalName(it) == "id" && a.getURI(it).endsWith("/relationships") }?.let(a::getValue)
                    val target = targets[id] ?: throw IllegalArgumentException("Missing Office relationship")
                    ordered += (a.getValue("name") ?: "Slide ${ordered.size + 1}") to target
                }
            }
        })
        return ordered
    }
    val result = when {
        zip.getEntry("word/document.xml") != null -> listOf(OfficeSection("", text("word/document.xml")))
        zip.getEntry("ppt/presentation.xml") != null -> orderedParts("ppt", "ppt/presentation.xml",
            "ppt/_rels/presentation.xml.rels", "sldId").map { (title, path) -> OfficeSection(title, text(path)) }
        zip.getEntry("xl/workbook.xml") != null -> {
            val strings = mutableListOf<String>(); val current = StringBuilder(); var inText = false
            if (zip.getEntry("xl/sharedStrings.xml") != null) parse("xl/sharedStrings.xml", object : DefaultHandler() {
                override fun startElement(uri: String?, local: String, q: String?, a: Attributes) {
                    if (local == "si") current.setLength(0)
                    if (local == "t") inText = true
                }
                override fun characters(ch: CharArray, start: Int, length: Int) { if (inText) current.append(ch, start, length) }
                override fun endElement(uri: String?, local: String, q: String?) {
                    if (local == "t") inText = false
                    if (local == "si") { require(strings.size < 200_000) { "Too many shared spreadsheet strings" }; strings += current.toString() }
                }
            })
            orderedParts("xl", "xl/workbook.xml", "xl/_rels/workbook.xml.rels", "sheet").map { (title, path) ->
                val out = StringBuilder(); val value = StringBuilder(); val formula = StringBuilder()
                var type = ""; var capture = ""; var column = 0; var lastColumn = 0
                parse(path, object : DefaultHandler() {
                    override fun startElement(uri: String?, local: String, q: String?, a: Attributes) {
                        when (local) {
                            "row" -> lastColumn = 0
                            "c" -> {
                                type = a.getValue("t").orEmpty(); value.setLength(0); formula.setLength(0)
                                val letters = a.getValue("r").orEmpty().takeWhile(Char::isLetter)
                                require(letters.length <= 3) { "Invalid spreadsheet column" }
                                column = if (letters.isEmpty()) lastColumn + 1 else letters.fold(0) { n, c -> n * 26 + (c.uppercaseChar() - 'A' + 1) }
                                require(column in 0..16384) { "Invalid spreadsheet column" }
                            }
                            "v", "t", "f" -> capture = local
                        }
                    }
                    override fun characters(ch: CharArray, start: Int, length: Int) {
                        if (capture == "f") formula.append(ch, start, length)
                        else if (capture.isNotEmpty()) value.append(ch, start, length)
                    }
                    override fun endElement(uri: String?, local: String, q: String?) {
                        if (local in setOf("v", "t", "f")) capture = ""
                        if (local == "c") {
                            val cell = when (type) {
                                "s" -> strings.getOrNull(value.toString().toIntOrNull() ?: -1) ?: error("Invalid shared string")
                                "b" -> if (value.toString() == "1") "TRUE" else "FALSE"
                                else -> value.toString().ifEmpty { if (formula.isNotEmpty()) "=$formula" else "" }
                            }
                            repeat((if (lastColumn == 0) column - 1 else column - lastColumn).coerceIn(0, 256)) { out.append('\t') }
                            out.append(cell); lastColumn = column.coerceAtLeast(lastColumn + 1)
                        }
                        if (local == "row") out.append('\n')
                        require(out.length <= 4_000_000) { "Spreadsheet text is too long" }
                    }
                })
                OfficeSection(title, out.toString().trim())
            }
        }
        zip.getEntry("content.xml") != null -> listOf(OfficeSection("", text("content.xml")))
        else -> error("Use a DOCX, XLSX, PPTX, ODT, ODS or ODP document. Export older Office files to these formats or PDF first.")
    }
    require(result.size <= NotebookCodec.MAX_PAGES && result.sumOf { it.text.length.toLong() } <= 4_000_000) { "Office document exceeds the notebook content limit" }
    require(result.any { it.text.isNotBlank() }) { "No readable text found. Export this document as PDF to import its images and layout." }
    result
}

/** Actual line layout determines page breaks, so long documents are not clipped to a single box. */
fun officeNotebook(sections: List<OfficeSection>): Notebook {
    val pages = mutableListOf<NoteDocument>(); val page = PageSize()
    for (section in sections) {
        val text = listOf(section.title, section.text).filter(String::isNotBlank).joinToString("\n\n")
        var offset = 0
        while (offset < text.length) {
            require(pages.size < NotebookCodec.MAX_PAGES) { "Document exceeds ${NotebookCodec.MAX_PAGES} pages" }
            val chunk = text.substring(offset, minOf(offset + 12000, text.length))
            val ink = Ink(objectPoints(.06f, .06f, .94f, .94f), 0xFF18243B.toInt(), 24f, InkTool.TEXT, text = chunk)
            val layout = textBoxLayout(ink, (page.width * .88f).toInt())
            val lines = (0 until layout.lineCount).takeWhile { layout.getLineBottom(it) <= page.height * .88f }
            var line = lines.lastOrNull() ?: 0
            var end = layout.getLineEnd(line)
            // A final newline creates a fresh blank line when the page's substring is laid out.
            // Check that exact substring as well, rather than clipping the last line on the page.
            while (line > 0 && textBoxLayout(ink.copy(text = chunk.take(end)), (page.width * .88f).toInt()).height > page.height * .88f) {
                line--; end = layout.getLineEnd(line)
            }
            require(end > 0) { "Cannot paginate document" }
            pages += NoteDocument(strokes = listOf(ink.copy(text = chunk.take(end))), pageSize = page)
            offset += end
        }
    }
    require(pages.isNotEmpty()) { "Document contains no text" }
    return Notebook(pages)
}

fun importOfficeNotebook(context: Context, uri: Uri): Notebook {
    val file = File.createTempFile("office-import-", ".zip", context.cacheDir)
    try {
        requireNotNull(context.contentResolver.openInputStream(uri)).use { input -> file.outputStream().use { output ->
            val buffer = ByteArray(64 * 1024); var count = 0L
            while (true) { val n = input.read(buffer); if (n < 0) break
                count += n; require(count <= 1024L * 1024 * 1024) { "Office file exceeds 1 GB" }; output.write(buffer, 0, n)
            }
        } }
        return officeNotebook(readOfficeSections(file))
    } finally { file.delete() }
}

/**
 * Where the last PDF page fitted its budget (how many times it was shrunk and at which quality step),
 * so the next pages of the same document start there instead of retrying every larger setting.
 */
internal class PdfEncodingHint { var shrinks = 0; var quality = 0 }

/**
 * Lossy WebP keeps printed text and line art much cleaner than JPEG at the same size. Text needs
 * resolution more than quality, so below 65 the page is drawn smaller instead of blurrier.
 */
private val PDF_QUALITIES = listOf(92, 85, 75, 65)
private const val PDF_SHRINK = .85f
/** Largest PDF page image: its Base64 text stays within a note's 4 MiB embedded media limit. */
internal const val PDF_PAGE_MAX_BYTES = 3_000_000

@Suppress("DEPRECATION")
private val PDF_FORMAT = if (android.os.Build.VERSION.SDK_INT >= 30) android.graphics.Bitmap.CompressFormat.WEBP_LOSSY
    else android.graphics.Bitmap.CompressFormat.WEBP

private fun compressPdfQuality(bitmap: android.graphics.Bitmap, step: Int): ByteArrayOutputStream =
    ByteArrayOutputStream().also { out ->
        check(bitmap.compress(PDF_FORMAT, PDF_QUALITIES[step], out))
    }

internal fun encodeFullQualityPdf(bitmap: android.graphics.Bitmap): ByteArray = compressPdfQuality(bitmap, 0).toByteArray()

internal fun encodePdfBitmapBytes(source: android.graphics.Bitmap, maximumBytes: Int, hint: PdfEncodingHint,
    fullQuality: ByteArray? = null): ByteArray {
    var bitmap = source
    fun shrink() {
        val next = bitmap.scale((bitmap.width * PDF_SHRINK).toInt().coerceAtLeast(1), (bitmap.height * PDF_SHRINK).toInt().coerceAtLeast(1), true)
        if (bitmap !== source) bitmap.recycle()
        bitmap = next
    }
    try {
        // Start one step better than the previous page needed: similar pages usually fit the same way.
        var start = (hint.quality - 1).coerceAtLeast(0)
        repeat(hint.shrinks) { shrink() }
        var shrinks = hint.shrinks
        while (true) {
            for (step in start until PDF_QUALITIES.size) {
                val cached = fullQuality?.takeIf { step == 0 && shrinks == 0 }
                val bytes = if (cached == null) compressPdfQuality(bitmap, step) else null
                val length = cached?.size ?: requireNotNull(bytes).size()
                if (length <= maximumBytes) {
                    // Fitting at the best quality with room to spare lets the next page try a size larger.
                    val roomy = step == 0 && length < maximumBytes / 2
                    hint.shrinks = if (roomy) (shrinks - 1).coerceAtLeast(0) else shrinks; hint.quality = step
                    return cached ?: requireNotNull(bytes).toByteArray()
                }
            }
            start = 0; shrinks++
            require(bitmap.width > 32 && bitmap.height > 32) { "Cannot fit PDF page in import memory budget" }
            shrink()
        }
    } finally { if (bitmap !== source) bitmap.recycle() }
}

internal fun encodePdfBitmap(source: android.graphics.Bitmap, maximumBytes: Int, hint: PdfEncodingHint = PdfEncodingHint()): String =
    EmbeddedMediaPool.share(android.util.Base64.encodeToString(encodePdfBitmapBytes(source, maximumBytes, hint),
        android.util.Base64.NO_WRAP))
