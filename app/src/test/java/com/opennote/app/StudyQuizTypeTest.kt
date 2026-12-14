package com.opennote.app

import org.junit.Assert.*
import org.junit.Test

class StudyQuizTypeTest {
    private fun quiz(choices: List<String>, answers: Set<Int>) = StudyQuiz("Test",listOf(
        StudyQuestion("Question",choices,answers,"Supported explanation")))
    @Test fun typeValidationDistinguishesSingleMultipleAndBinary() {
        val single = quiz(listOf("a","b","c"),setOf(1))
        assertTrue(single.matchesType(StudyQuizType.SINGLE))
        assertFalse(single.matchesType(StudyQuizType.MULTIPLE))
        assertFalse(single.matchesType(StudyQuizType.TRUE_FALSE))
        assertTrue(quiz(listOf("Doğru","Yanlış"),setOf(0)).matchesType(StudyQuizType.TRUE_FALSE))
        assertTrue(quiz(listOf("a","b","c"),setOf(0,2)).matchesType(StudyQuizType.MULTIPLE))
        assertFalse(quiz(listOf("a","b"),setOf(0,1)).matchesType(StudyQuizType.MULTIPLE))
        assertTrue(single.matchesType(StudyQuizType.MIXED))
    }
}
