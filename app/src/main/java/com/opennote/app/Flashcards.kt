package com.opennote.app

import java.io.*
import java.util.UUID

const val MAX_STUDY_CARDS = 100
const val MAX_STUDY_DECKS = 100
data class StudyCard(val question: String, val answer: String, val id: String = UUID.randomUUID().toString()) {
    init { require(question.isNotBlank() && question.length <= 2000 && answer.isNotBlank() && answer.length <= 6000 && id.length in 1..80) }
}
data class StudyDeck(val bookId: String, val title: String, val cards: List<StudyCard>,
    val id: String = UUID.randomUUID().toString(), val position: Int = 0,
    val remembered: Set<String> = emptySet(), val learning: Set<String> = emptySet(),
    val order: List<String> = cards.map { it.id }) {
    init {
        require(bookId.length in 1..80 && id.length in 1..80 && title.isNotBlank() && title.length <= 120)
        require(cards.size in 1..MAX_STUDY_CARDS && cards.distinctBy { it.id }.size == cards.size && position in 0..order.size)
        require(order.isNotEmpty() && order.distinct().size == order.size && order.all { id -> cards.any { it.id == id } })
        require(remembered.intersect(learning).isEmpty() && (remembered + learning).all { id -> cards.any { it.id == id } })
    }
    fun grade(known: Boolean): StudyDeck {
        val card = activeCard ?: return this
        return copy(position = position + 1,
            remembered = if (known) remembered + card.id else remembered - card.id,
            learning = if (known) learning - card.id else learning + card.id)
    }
    val activeCard: StudyCard? get() = order.getOrNull(position)?.let { id -> cards.first { it.id == id } }
    fun restart(onlyLearning: Boolean = false): StudyDeck {
        val next = if (onlyLearning) cards.filter { it.id in learning } else cards
        return if (next.isEmpty()) this else copy(order = next.map { it.id }, position = 0,
            remembered = if (onlyLearning) remembered else emptySet(), learning = if (onlyLearning) learning else emptySet())
    }

    fun withCard(card: StudyCard): StudyDeck {
        val previous = cards.find { it.id == card.id }
        if (previous == card) return this
        if (previous != null) return copy(cards = cards.map { if (it.id == card.id) card else it },
            remembered = remembered - card.id, learning = learning - card.id)
        if (cards.size >= MAX_STUDY_CARDS) return this
        return copy(cards = cards + card, order = if (order.size == cards.size) order + card.id else order)
    }
}

data class FlashcardOptions(val count: Int = 10, val difficulty: String = "Medium", val language: String = "Türkçe",
    val instructions: String = "") {
    init { require(count in 1..50 && difficulty in listOf("Easy", "Medium", "Hard") && language.isNotBlank() && language.length <= 60 && instructions.length <= 2000) }
}

/** Explicit term/definition pairs, never presented as AI output. */
fun flashcardsFromPairs(source: String, maximum: Int = 50): List<StudyCard> {
    require(maximum in 1..MAX_STUDY_CARDS)
    return source.lineSequence().mapNotNull { line ->
        val separator = when { '\t' in line -> "\t"; "::" in line -> "::"; ':' in line -> ":"; else -> return@mapNotNull null }
        val question = line.substringBefore(separator).trim()
        val answer = line.substringAfter(separator).trim()
        if (question.isBlank() || answer.isBlank() || question.length > 2000 || answer.length > 6000) null else StudyCard(question, answer)
    }.distinctBy { it.question.lowercase(java.util.Locale.ROOT) to it.answer }.take(maximum).toList()
}

fun studyText(pages: List<NoteDocument>): String = pages.flatMap { page -> page.shownStrokes().mapNotNull { ink ->
    when (ink.tool) {
        InkTool.TEXT -> ink.text.takeIf { it.isNotBlank() }
        InkTool.TABLE -> ink.table?.let { table -> (0 until table.rows).joinToString("\n") { row ->
            (0 until table.columns).joinToString("\t") { column -> table.cell(row, column) }
        } }
        else -> if (ink.isBackground) ink.pdfTextBlocks().joinToString("\n") { it.text }.takeIf { it.isNotBlank() } else null
    }
} }.joinToString("\n\n")

/** Separate atomic study store: no changes to existing notebook encodings. */
object FlashcardCodec {
    fun write(decks: List<StudyDeck>, output: OutputStream) {
        require(decks.size <= MAX_STUDY_DECKS && decks.distinctBy { it.id }.size == decks.size)
        val data = DataOutputStream(output)
        data.writeInt(0x4f4e4643); data.writeInt(1); data.writeInt(decks.size)
        decks.forEach { deck ->
            data.writeUTF(deck.id); data.writeUTF(deck.bookId); data.writeUTF(deck.title)
            data.writeInt(deck.position); data.writeInt(deck.cards.size)
            deck.cards.forEach { card ->
                data.writeUTF(card.id); data.writeUTF(card.question); data.writeUTF(card.answer)
                data.writeByte(if (card.id in deck.remembered) 1 else if (card.id in deck.learning) 2 else 0)
            }
            data.writeInt(deck.order.size); deck.order.forEach(data::writeUTF)
        }
        data.flush()
    }
    fun read(input: InputStream): List<StudyDeck> {
        val data = DataInputStream(input)
        require(data.readInt() == 0x4f4e4643 && data.readInt() == 1) { "Invalid flashcard file" }
        val count = data.readInt(); require(count in 0..MAX_STUDY_DECKS)
        val decks = List(count) {
            val id = data.readUTF(); val book = data.readUTF(); val title = data.readUTF()
            val position = data.readInt(); val cards = data.readInt(); require(cards in 1..MAX_STUDY_CARDS)
            val remembered = mutableSetOf<String>(); val learning = mutableSetOf<String>()
            val content = List(cards) {
                val cardId = data.readUTF(); val question = data.readUTF(); val answer = data.readUTF()
                when (data.readUnsignedByte()) { 0 -> Unit; 1 -> remembered += cardId; 2 -> learning += cardId; else -> error("Invalid card progress") }
                StudyCard(question, answer, cardId)
            }
            val orderCount = data.readInt(); require(orderCount in 1..cards)
            val order = List(orderCount) { data.readUTF() }
            StudyDeck(book, title, content, id, position, remembered, learning, order)
        }
        require(decks.distinctBy { it.id }.size == decks.size)
        return decks
    }
}
