package com.opennote.app.reader.article

import com.opennote.app.reader.core.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ClaudeApiTest {
    @Test
    fun requestIsValidJsonWithImageFirst() {
        val body = ClaudeApi.buildRequest(
            "claude-sonnet-5-5", "System \"quoted\"\nline",
            listOf(ChatTurn(true, "Explain ψ = e^{ikx}", byteArrayOf(1, 2, 3)), ChatTurn(false, "ok"), ChatTurn(true, "why?")),
            1000,
        )
        val json = Json.obj(body)
        assertEquals("claude-sonnet-5-5", json["model"])
        assertEquals(true, json["stream"])
        @Suppress("UNCHECKED_CAST")
        val messages = json["messages"] as List<Map<String, Any?>>
        assertEquals(3, messages.size)
        @Suppress("UNCHECKED_CAST")
        val first = messages[0]["content"] as List<Map<String, Any?>>
        assertEquals("image", first[0]["type"])
        assertEquals("text", first[1]["type"])
        assertEquals("assistant", messages[1]["role"])
    }

    @Test
    fun readsTextDeltas() {
        assertEquals("Hi", ClaudeApi.parseEvent("""{"type":"content_block_delta","index":0,"delta":{"type":"text_delta","text":"Hi"}}"""))
        assertEquals(null, ClaudeApi.parseEvent("""{"type":"message_start","message":{}}"""))
        var failed = false
        try {
            ClaudeApi.parseEvent("""{"type":"error","error":{"type":"overloaded_error","message":"Overloaded"}}""")
        } catch (e: ClaudeException) {
            failed = e.message == "Overloaded"
        }
        assertTrue(failed)
    }

    @Test
    fun splitsDisplayFormulas() {
        val parts = splitMath("Energy:\n\$\$E = mc^2\$\$\nand \\[ \\hbar\\omega \\] end, unfinished \$\$x")
        assertEquals(listOf(false, true, false, true, false), parts.map { it.first })
        assertEquals("E = mc^2", parts[1].second)
        assertEquals("\\hbar\\omega", parts[3].second)
        assertEquals("image/png", imageMediaType(byteArrayOf(0x89.toByte(), 'P'.code.toByte(), 'N'.code.toByte(), 'G'.code.toByte(), 0)))
        assertEquals(null, imageMediaType("<svg></svg>".toByteArray()))
    }
}
