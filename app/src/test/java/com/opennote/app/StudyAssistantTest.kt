package com.opennote.app

import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream

class StudyAssistantTest {
    private fun quiz() = StudyQuiz("Biology", listOf(
        StudyQuestion("Choose one", listOf("A", "B"), setOf(0), "A is supported", "Read the first line", "one"),
        StudyQuestion("Choose all", listOf("X", "Y", "Z"), setOf(0, 2), "Both are required", id = "two")
    ), id = "quiz")
    @Test fun multiAnswerScoringRequiresTheExactSetAndDoesNotAllowRerating() {
        val first = quiz().check(setOf(0))
        assertEquals(1, first.correctCount)
        assertEquals(first, first.check(setOf(1)))
        val completed = first.next().check(setOf(0)).next()
        assertNull(completed.active)
        assertEquals(1, completed.correctCount)
        assertEquals(2, quiz().check(setOf(0)).next().check(setOf(0, 2)).next().correctCount)
    }
    @Test fun skippedQuestionsAndRetryAreSeparateFromWrongAnswers() {
        val result = quiz().next().check(setOf(1)).next()
        assertEquals(1, result.questions.size - result.answers.size)
        assertEquals(0, result.correctCount)
        assertEquals(quiz().questions, result.restart().questions)
        assertTrue(result.restart().answers.isEmpty())
    }
    @Test fun workspacePersistsQuizProgressChatSourceAndGuidedNarration() {
        val expected = StudyWorkspace("book", "Kaynak 🧠".repeat(3000), listOf(StudyTurn("Question", "Answer")),
            listOf(quiz().check(setOf(0)).next()), listOf(GuidedStudyAudio("Guide", "First\n\nSecond", "tr-TR", "audio")))
        val bytes = ByteArrayOutputStream().also { StudyWorkspaceCodec.write(listOf(expected), it) }.toByteArray()
        assertEquals(listOf(expected), StudyWorkspaceCodec.read(ByteArrayInputStream(bytes)))
        assertThrows(Exception::class.java) { StudyWorkspaceCodec.read(ByteArrayInputStream(bytes.copyOf(bytes.size - 2))) }
    }
    @Test fun malformedQuizAndAnswerIndicesAreRejected() {
        assertThrows(IllegalArgumentException::class.java) { quiz().check(setOf(2)) }
        assertThrows(IllegalArgumentException::class.java) { quiz().check(emptySet()) }
        assertThrows(IllegalArgumentException::class.java) { StudyQuestion("Q", listOf("A", "B"), setOf(4), "E") }
        assertThrows(IllegalArgumentException::class.java) { quiz().copy(answers = mapOf("missing" to setOf(0))) }
    }
    @Test fun narrationSplitsAtWordsAndPreservesUnicodeWithoutOversizedUtterances() {
        val script = "Hello world ".repeat(200) + "\n\n" + "🧠".repeat(800)
        val parts = narrationSegments(script)
        assertTrue(parts.size > 2)
        assertTrue(parts.all { it.isNotBlank() && it.length <= 1000 && !it.last().isHighSurrogate() && !it.first().isLowSurrogate() })
        assertEquals(script.filterNot(Char::isWhitespace), parts.joinToString("").filterNot(Char::isWhitespace))
    }
    @Test fun tapePatternSurvivesToggleAndLegacyTapeRemainsSolid() {
        val points = listOf(InkPoint(.2f, .3f), InkPoint(.8f, .3f))
        StudyTapePattern.entries.forEach { pattern ->
            val tape = studyTape(points, 0xff00ffff.toInt(), 40f, pattern)
            assertTrue(tape.isStudyTape); assertEquals(pattern, tape.toggledStudyTape().studyTapePattern)
            assertEquals(tape, tape.toggledStudyTape().toggledStudyTape())
        }
        assertEquals(StudyTapePattern.SOLID, studyTape(points, 0, 40f).studyTapePattern)
    }
}
