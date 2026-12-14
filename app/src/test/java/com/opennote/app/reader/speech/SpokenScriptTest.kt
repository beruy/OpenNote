package com.opennote.app.reader.speech

import com.opennote.app.reader.article.ClaudeException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files

class SpokenScriptTest {
    @Test
    fun sendsEachPageOnceAndKeepsTheAnswer() {
        val dir = Files.createTempDirectory("spoken").toFile()
        var calls = 0
        var prompt = ""
        val script = SpokenScript(dir, { "key" }) { _, system, text ->
            calls++
            prompt = system
            "Spoken: $text"
        }
        val pronunciations = mapOf("ZnO" to "zinc oxide")
        assertTrue(!script.isReady("The gap is 3.37 eV [12].", pronunciations))
        assertEquals("Spoken: The gap is 3.37 eV [12].", script.prepare("The gap is 3.37 eV [12].", pronunciations))
        assertEquals("Spoken: The gap is 3.37 eV [12].", script.prepare("The gap is 3.37 eV [12].", pronunciations))
        assertEquals(1, calls)
        assertTrue(script.isReady("The gap is 3.37 eV [12].", pronunciations))
        assertTrue(prompt, prompt.contains("ZnO -> zinc oxide"))
        assertTrue(prompt, prompt.contains("Equation 3."))
        // A changed pronunciation list asks again.
        script.prepare("The gap is 3.37 eV [12].", mapOf("ZnO" to "Z n O"))
        assertEquals(2, calls)
        dir.deleteRecursively()
    }

    @Test
    fun failsWithoutAKey() {
        val dir = Files.createTempDirectory("spoken").toFile()
        val script = SpokenScript(dir, { null }) { _, _, _ -> error("must not be called") }
        val failure = runCatching { script.prepare("Some text.", emptyMap()) }.exceptionOrNull()
        assertTrue("$failure", failure is ClaudeException)
        dir.deleteRecursively()
    }
}
