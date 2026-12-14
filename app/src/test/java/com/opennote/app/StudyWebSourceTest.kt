package com.opennote.app

import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.URL
import java.nio.ByteBuffer
import org.junit.Assert.*
import org.junit.Test

class StudyWebSourceTest {
    private val publicAddress = { _: String -> arrayOf(InetAddress.getByAddress(byteArrayOf(8,8,8,8))) }
    private class Page(private val html: String, private val status: Int = 200,
        private val type: String = "text/html; charset=UTF-8", private val redirect: String? = null): HttpURLConnection(URL("https://example.org")) {
        var closed = false
        override fun connect() {}
        override fun disconnect() { closed = true }
        override fun usingProxy() = false
        override fun getResponseCode() = status
        override fun getContentType() = type
        override fun getContentLengthLong() = html.toByteArray().size.toLong()
        override fun getInputStream() = html.toByteArray().inputStream()
        override fun getHeaderField(name: String?) = if (name == "Location") redirect else null
    }

    @Test fun urlValidationPreservesEncodedQueriesAndRejectsCredentialsAndNonWebSchemes() {
        assertEquals("https://example.org/a%20b?key=a%26b",studyWebsiteUrl("https://example.org/a%20b?key=a%26b#section"))
        for (url in listOf("file:///private","javascript:alert(1)","http://example.org","https://user:secret@example.org","https://localhost/a"))
            assertThrows(IllegalArgumentException::class.java) { studyWebsiteUrl(url) }
    }

    @Test fun extractionKeepsArticleTextAndEntitiesWithoutScriptsOrNavigation() {
        val source = studyWebsiteText("""<html><head><title>Cells &amp; Energy</title></head><nav>Unrelated navigation</nav>
            <main><h1>Membranes</h1><script>secretScript()</script><style>.hidden{}</style>
            <p>ATP &amp; glucose &#x1F9E0;</p><p>Ca&#178;+</p></main></html>""","https://example.org/article")
        assertEquals("Cells & Energy",source.title)
        assertEquals("Membranes\nATP & glucose 🧠\nCa²+",source.text)
        assertFalse(source.text.contains("navigation") || source.text.contains("secretScript"))
    }

    @Test fun anonymousReadingFollowsBoundedRedirectsAndClosesConnections() {
        val first = Page("",302,redirect = "/article")
        val second = Page("<title>Biology</title><p>Cells use ATP.</p>")
        val requests = mutableListOf<String>()
        val result = readStudyWebsite("https://example.org/start",{ url ->
            requests += url.toString(); if (requests.size == 1) first else second
        },publicAddress)
        assertEquals(listOf("https://example.org/start","https://example.org/article"),requests)
        assertEquals("https://example.org/article",result.url)
        assertEquals("Cells use ATP.",result.text)
        assertTrue(first.closed && second.closed)
        assertNull(second.getRequestProperty("Authorization"))
        assertNull(second.getRequestProperty("Cookie"))
    }

    @Test fun nonPublicHostsAndUnsupportedOrOversizedResponsesFailBeforeSaving() {
        assertThrows(IllegalArgumentException::class.java) {
            readStudyWebsite("https://127.0.0.1",{ error("Must not connect") },{ arrayOf(InetAddress.getByAddress(byteArrayOf(127,0,0,1))) })
        }
        assertThrows(IllegalArgumentException::class.java) { readStudyWebsite("https://example.org/a",{ Page("pdf",type = "application/pdf") },publicAddress) }
        assertThrows(IllegalArgumentException::class.java) { studyWebsiteText("<p>${"x".repeat(40001)}</p>","https://example.org") }
        assertThrows(IllegalArgumentException::class.java) { studyWebsiteText("", "https://example.org") }
        assertThrows(IllegalArgumentException::class.java) { readStudyWebsite("https://example.org/a",{ Page("",302,redirect = "http://example.org") },publicAddress) }
    }

    @Test fun websiteUrlAndTextRoundTripAndOnlyIncludedSourcesFeedStudyOutputs() {
        val website = StudyMaterial("Biology",StudyMaterialKind.WEBSITE,"Cells use ATP.",sourceUrl = "https://example.org/article")
        val work = StudyWorkspace("book",materials = listOf(website),tabSource = studyMaterialsText(listOf(website)))
        val bytes = ByteArrayOutputStream().also { StudyWorkspaceCodec.write(listOf(work),it) }.toByteArray()
        assertEquals(listOf(work),StudyWorkspaceCodec.read(bytes.inputStream()))
        assertTrue(work.tabSource.contains(website.sourceUrl))
        assertEquals("",studyMaterialsText(listOf(website.copy(included = false))))
    }

    @Test fun versionFourSourceLibrariesRemainReadable() {
        val work = StudyWorkspace("book",materials = listOf(StudyMaterial("Old text",StudyMaterialKind.TEXT,"Existing lecture")))
        val current = ByteArrayOutputStream().also { StudyWorkspaceCodec.write(listOf(work),it) }.toByteArray()
        val legacy = current.copyOf(current.size-4) // v4 had no trailing URL string on the material.
        ByteBuffer.wrap(legacy).putInt(4,4)
        assertEquals(listOf(work),StudyWorkspaceCodec.read(legacy.inputStream()))
    }
}
