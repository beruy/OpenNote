package com.opennote.app

import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.Assert.*
import org.junit.Test

class StudySourcesTest {
    private fun archive(slides: List<Pair<String, String>>) = ByteArrayOutputStream().also { output ->
        ZipOutputStream(output).use { zip -> slides.forEach { (name, xml) ->
            zip.putNextEntry(ZipEntry(name)); zip.write(xml.toByteArray()); zip.closeEntry()
        } }
    }.toByteArray()
    private fun slide(text: String) = """<p:sld xmlns:p="urn:presentation" xmlns:a="http://schemas.openxmlformats.org/drawingml/2006/main"><a:t>$text</a:t></p:sld>"""
    @Test fun pptxSlideOrderIsNumericAndXmlEntitiesAreDecoded() {
        val bytes = archive(listOf("ppt/slides/slide10.xml" to slide("Ten"), "ppt/slides/slide2.xml" to slide("Two &amp; more")))
        assertEquals("Two & more\n\nTen", studyTextFromPptx(bytes.inputStream()))
    }
    @Test fun externalEntitiesAndMissingSlidesAreRejected() {
        val xml = """<!DOCTYPE x [<!ENTITY leak SYSTEM "file:///does-not-exist">]><x>&leak;</x>"""
        assertThrows(Exception::class.java) { studyTextFromPptx(archive(listOf("ppt/slides/slide1.xml" to xml)).inputStream()) }
        assertThrows(IllegalArgumentException::class.java) { studyTextFromPptx(archive(listOf("other.xml" to "data")).inputStream()) }
    }
}
