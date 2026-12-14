package com.opennote.app

import java.io.InputStream
import java.util.zip.ZipInputStream
import javax.xml.parsers.SAXParserFactory
import org.xml.sax.Attributes
import org.xml.sax.helpers.DefaultHandler

/** PPTX slide text in numeric slide order, with bounded decompression and no external entities. */
internal fun studyTextFromPptx(input: InputStream): String {
    val slides = sortedMapOf<Int, String>()
    val slideName = Regex("ppt/slides/slide([0-9]+)\\.xml")
    var total = 0L
    ZipInputStream(input).use { zip ->
        while (true) {
            val entry = zip.nextEntry ?: break
            val match = slideName.matchEntire(entry.name)
            val bytes = java.io.ByteArrayOutputStream()
            val buffer = ByteArray(8192)
            while (true) {
                val count = zip.read(buffer); if (count < 0) break
                total += count
                require(total <= 32L * 1024 * 1024) { "Presentation exceeds the 32 MB extraction limit" }
                if (match != null) {
                    require(bytes.size() + count <= 1024 * 1024) { "Slide XML is too large" }
                    bytes.write(buffer, 0, count)
                }
            }
            if (match != null) {
                require(slides.size < 200) { "Choose a presentation with at most 200 slides" }
                val xml = bytes.toByteArray()
                require(xml.none { it == 0.toByte() }) { "PPTX slide XML must use UTF-8 encoding" }
                // Reject declarations before invoking either the Android or desktop SAX provider.
                val xmlText = String(xml, Charsets.UTF_8)
                require(!xmlText.contains("<!DOCTYPE", ignoreCase = true) && !xmlText.contains("<!ENTITY", ignoreCase = true)) {
                    "Presentation XML declarations are not supported"
                }
                val text = StringBuilder()
                val factory = SAXParserFactory.newInstance().apply {
                    isNamespaceAware = true
                    runCatching { setFeature("http://xml.org/sax/features/external-general-entities", false) }
                    runCatching { setFeature("http://xml.org/sax/features/external-parameter-entities", false) }
                    runCatching { setFeature("http://apache.org/xml/features/disallow-doctype-decl", true) }
                }
                val parser = factory.newSAXParser()
                parser.parse(xml.inputStream(), object : DefaultHandler() {
                    override fun resolveEntity(publicId: String?, systemId: String?): org.xml.sax.InputSource {
                        throw org.xml.sax.SAXException("External XML entities are not supported")
                    }
                    private var inText = false
                    override fun startElement(uri: String?, localName: String?, qName: String?, attributes: Attributes?) {
                        inText = localName == "t" && uri == "http://schemas.openxmlformats.org/drawingml/2006/main"
                    }
                    override fun characters(chars: CharArray, start: Int, length: Int) {
                        if (inText) { require(text.length + length <= 40000); text.append(chars, start, length) }
                    }
                    override fun endElement(uri: String?, localName: String?, qName: String?) {
                        if (inText) text.append('\n')
                        inText = false
                    }
                })
                slides[match.groupValues[1].toInt()] = text.toString().trim()
                require(slides.values.sumOf { it.length + 2 } <= 40000) { "Presentation text exceeds 40,000 characters" }
            }
        }
    }
    require(slides.isNotEmpty()) { "No PPTX slides found. Export older .ppt files as .pptx first." }
    return slides.values.joinToString("\n\n").trim().also {
        require(it.isNotBlank()) { "The slides have no extractable text. Import them as PDF and use OCR." }
    }
}
