package com.opennote.app

import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.Assert.*
import org.junit.Test

class OfficeImportTest {
    private fun read(vararg entries: Pair<String, String>): List<OfficeSection> {
        val file = Files.createTempFile("office-test-", ".zip").toFile()
        try {
            ZipOutputStream(file.outputStream()).use { zip -> entries.forEach { (name, xml) ->
                zip.putNextEntry(ZipEntry(name)); zip.write(xml.toByteArray()); zip.closeEntry()
            } }
            return readOfficeSections(file)
        } finally { file.delete() }
    }
    @Test fun wordImportsParagraphsAndTableCellTextWithoutInflatingMedia() {
        val sections = read("word/document.xml" to """<w:document xmlns:w="urn:word"><w:body><w:p><w:r><w:t>Türkçe hücre</w:t></w:r></w:p><w:tr><w:tc><w:p><w:r><w:t>A</w:t></w:r></w:p></w:tc><w:tc><w:p><w:r><w:t>B</w:t></w:r></w:p></w:tc></w:tr></w:body></w:document>""",
            "word/media/image1.png" to "Not XML or a valid image")
        assertTrue(sections.single().text.startsWith("Türkçe hücre\n"))
        assertTrue(sections.single().text.contains("A")); assertTrue(sections.single().text.contains("B"))
    }
    @Test fun presentationUsesRelationshipOrderInsteadOfNumericFilenames() {
        val sections = read("ppt/presentation.xml" to """<p:presentation xmlns:p="urn:p" xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships"><p:sldIdLst><p:sldId id="256" r:id="r2"/><p:sldId id="257" r:id="r1"/></p:sldIdLst></p:presentation>""",
            "ppt/_rels/presentation.xml.rels" to """<Relationships><Relationship Id="r1" Target="slides/slide1.xml"/><Relationship Id="r2" Target="slides/slide2.xml"/></Relationships>""",
            "ppt/slides/slide1.xml" to "<slide><p><t>Second</t></p></slide>", "ppt/slides/slide2.xml" to "<slide><p><t>First</t></p></slide>")
        assertEquals(listOf("First", "Second"), sections.map { it.text })
    }
    @Test fun spreadsheetKeepsSheetNamesAndCachedCellValues() {
        val section = read("xl/workbook.xml" to """<workbook xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships"><sheets><sheet name="Budget" sheetId="1" r:id="r1"/></sheets></workbook>""",
            "xl/_rels/workbook.xml.rels" to """<Relationships><Relationship Id="r1" Target="worksheets/sheet1.xml"/></Relationships>""",
            "xl/sharedStrings.xml" to "<sst><si><t>Course</t></si></sst>",
            "xl/worksheets/sheet1.xml" to """<worksheet><row><c r="A1" t="s"><v>0</v></c><c r="B1"><v>42</v></c></row><row><c r="A2" t="inlineStr"><is><t>Sum</t></is></c><c r="B2"><f>SUM(B1)</f><v>42</v></c></row></worksheet>""").single()
        assertEquals("Budget", section.title)
        assertEquals("Course\t42\nSum\t42", section.text)
    }
    @Test fun openDocumentTextAndOfficeMimeTypesAreAccepted() {
        assertEquals("Hello world", read("content.xml" to "<document><p>Hello <span>world</span></p></document>").single().text)
        for (extension in listOf("docx", "xlsx", "pptx", "odt", "ods", "odp"))
            assertEquals(ExternalContentKind.OFFICE, externalContentKind("application/octet-stream", "file.$extension"))
        assertEquals(ExternalContentKind.UNSUPPORTED, externalContentKind("application/msword", "old.doc"))
    }
    @Test fun externalEntitiesAreRejectedBeforeParsing() {
        assertThrows(IllegalArgumentException::class.java) {
            read("word/document.xml" to "<!DOCTYPE x [<!ENTITY e SYSTEM 'file:///secret'>]><document><t>&e;</t></document>")
        }
    }
}
