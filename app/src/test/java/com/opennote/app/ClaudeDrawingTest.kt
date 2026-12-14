package com.opennote.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class ClaudeDrawingTest {
    private val parachute = """<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 800 600">
        <defs><linearGradient id="g"><stop offset="0" stop-color="#f60"/><stop offset="1" stop-color="#fc0"/></linearGradient></defs>
        <!-- canopy -->
        <path d="M100 250 Q400 0 700 250 Z" fill="url(#g)"/>
        <line x1="100" y1="250" x2="400" y2="520" stroke="black"/>
        <rect x="370" y="500" width="60" height="60"/>
        <text x="420" y="120">Canopy</text></svg>"""

    private fun rejected(svg: String) {
        try { sanitizeClaudeSvg(svg); fail("accepted: $svg") } catch (_: IllegalArgumentException) {}
    }

    @Test fun requestUsesHaikuAndOnlyTheTypedPrompt() {
        val request = claudeDrawingRequest("Draw a parachute", DrawingStyle.DIAGRAM, "claude-haiku-5-5")
        assertEquals("claude-haiku-5-5", request.getString("model"))
        assertEquals(8000, request.getInt("max_tokens"))
        assertTrue(request.getString("system").contains("<svg>"))
        assertTrue(request.getString("system").contains(DrawingStyle.DIAGRAM.instruction))
        assertEquals("Draw a parachute", request.getJSONArray("messages").getJSONObject(0).getString("content"))
    }

    @Test fun requestRejectsOtherModelsAndBadPrompts() {
        listOf({ claudeDrawingRequest("x", DrawingStyle.COLOUR, "claude-opus-5-5") },
            { claudeDrawingRequest(" ", DrawingStyle.COLOUR, "claude-haiku-5-5") },
            { claudeDrawingRequest("a".repeat(MAX_DRAWING_PROMPT + 1), DrawingStyle.COLOUR, "claude-haiku-5-5") }).forEach {
            try { it(); fail() } catch (_: IllegalArgumentException) {}
        }
    }

    @Test fun acceptsAPlainDrawingInsideFences() {
        val svg = sanitizeClaudeSvg("```svg\n$parachute\n```")
        assertTrue(svg.startsWith("<svg") && svg.endsWith("</svg>"))
        assertTrue("canopy" !in svg)
    }

    @Test fun readsTheTextOfAFinishedAnswer() {
        val response = """{"stop_reason":"end_turn","content":[{"type":"text","text":"<svg></svg>"}]}"""
        assertEquals("<svg></svg>", claudeDrawingText(response))
        try { claudeDrawingText(response.replace("end_turn", "max_tokens")); fail() } catch (_: IllegalArgumentException) {}
    }

    @Test fun rejectsAnythingThatIsNotPlainDrawing() {
        val inner = listOf(
            "<script>alert(1)</script>",
            "<rect onload=\"x()\" width=\"1\"/>",
            "<a href=\"https://example.com\"><rect/></a>",
            "<rect fill=\"url(https://example.com/x)\"/>",
            "<image href=\"data:image/png;base64,AAAA\"/>",
            "<foreignObject><div/></foreignObject>",
            "<use href=\"#g\"/>",
            "<style>rect{}</style>",
            "<animate attributeName=\"x\"/>",
        )
        inner.forEach { rejected("<svg xmlns=\"http://www.w3.org/2000/svg\">$it</svg>") }
        rejected("<svg><!ENTITY x SYSTEM \"file:///etc/passwd\"><text>&x;</text></svg>")
        // Anything before the drawing, such as a document type, is never kept.
        assertEquals("<svg><rect/></svg>", sanitizeClaudeSvg("<!DOCTYPE svg><svg><rect/></svg>"))
        rejected("I cannot draw that.")
    }
}
