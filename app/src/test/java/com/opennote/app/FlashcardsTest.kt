package com.opennote.app

import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream

class FlashcardsTest {
    private val cards = listOf(StudyCard("Q1", "A1", "one"), StudyCard("Q2", "A2", "two"))
    private fun deck() = StudyDeck("book", "Biology", cards, "deck")
    @Test fun gradingTracksBothOutcomesAndCompletion() {
        val done = deck().grade(false).grade(true)
        assertNull(done.activeCard)
        assertEquals(setOf("two"), done.remembered)
        assertEquals(setOf("one"), done.learning)
        assertEquals(done, done.grade(true))
    }
    @Test fun retryOnlyLearningDoesNotDeleteMasteredCards() {
        val retry = deck().grade(false).grade(true).restart(true)
        assertEquals(cards, retry.cards)
        assertEquals(listOf("one"), retry.order)
        assertEquals("one", retry.activeCard!!.id)
        val done = retry.grade(true)
        assertTrue(done.learning.isEmpty())
        assertEquals(setOf("one", "two"), done.remembered)
        assertEquals(listOf("one", "two"), done.restart().order)
    }
    @Test fun changingAnAnswerRatingRemovesItsOldRating() {
        val rated = deck().grade(false).copy(position = 0).grade(true)
        assertEquals(setOf("one"), rated.remembered)
        assertTrue(rated.learning.isEmpty())
    }
    @Test fun aSkippedRetryStillNeedsPractice() {
        val rated = deck().grade(false).grade(true)
        val retry = rated.restart(true).copy(position = 1)
        assertNull(retry.activeCard)
        assertEquals(setOf("one"), retry.learning)
        assertEquals(setOf("two"), retry.remembered)
        assertEquals("one", retry.restart(true).activeCard!!.id)
    }

    @Test fun editingAndAddingCardsKeepOtherRatingsAndTheStudyPosition() {
        val rated = deck().grade(false).grade(true)
        val edited = rated.withCard(cards.first().copy(answer = "Corrected"))
        assertEquals(rated.position, edited.position)
        assertEquals(rated.order, edited.order)
        assertEquals(setOf("two"), edited.remembered)
        assertTrue(edited.learning.isEmpty())
        val added = edited.withCard(StudyCard("New question", "New answer", "three"))
        assertEquals("three", added.activeCard!!.id)
        assertEquals(edited.remembered, added.remembered)
        val retry = rated.restart(true)
        assertEquals(retry.order, retry.withCard(added.cards.last()).order)
    }
    @Test fun deckAndPartialStudyProgressSurviveRoundTrip() {
        val expected = deck().grade(false)
        val bytes = ByteArrayOutputStream().also { FlashcardCodec.write(listOf(expected), it) }.toByteArray()
        assertEquals(listOf(expected), FlashcardCodec.read(ByteArrayInputStream(bytes)))
        assertThrows(Exception::class.java) { FlashcardCodec.read(ByteArrayInputStream(bytes.copyOf(bytes.size - 2))) }
    }
    @Test fun reviewOrderSurvivesRoundTripAndKeepsOtherCards() {
        val retry = deck().grade(false).grade(true).restart(true)
        val bytes = ByteArrayOutputStream().also { FlashcardCodec.write(listOf(retry), it) }.toByteArray()
        assertEquals(retry, FlashcardCodec.read(ByteArrayInputStream(bytes)).single())
    }
    @Test fun parserAcceptsExplicitPairsWithoutInventingAnswers() {
        val source = "Neuron: Nerve cell\nNo separator\nSynapse\tJunction\nNeuron: Nerve cell\nTerm:: Definition\nBlank: "
        assertEquals(listOf("Neuron", "Synapse", "Term"), flashcardsFromPairs(source).map { it.question })
        assertEquals(1, flashcardsFromPairs(source, 1).size)
    }
    @Test fun invalidProgressAndDuplicateIdsAreRejected() {
        assertThrows(IllegalArgumentException::class.java) { deck().copy(order = listOf("missing")) }
        assertThrows(IllegalArgumentException::class.java) { deck().copy(remembered = setOf("one"), learning = setOf("one")) }
        assertThrows(IllegalArgumentException::class.java) { deck().copy(cards = listOf(cards[0], cards[0])) }
        assertThrows(IllegalArgumentException::class.java) { FlashcardOptions(count = 0) }
    }
    @Test fun sourceOmitsHiddenStickyContentsAndMediaMetadata() {
        val sticky = stickyNote(InkPoint(.5f, .4f), PageSize()).withStickyAuthor("Hidden author").foldedSticky(PageSize())
        val hidden = Ink(objectPoints(.45f, .38f, .55f, .42f), 0, 20f, InkTool.TEXT, text = "Hidden answer")
        val visible = hidden.copy(points = objectPoints(.1f, .8f, .9f, .9f), text = "Visible source")
        assertEquals("Visible source", studyText(listOf(NoteDocument(strokes = listOf(sticky, hidden, visible)))))
    }
}
