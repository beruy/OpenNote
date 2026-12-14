package com.opennote.app

import java.io.*
import java.util.UUID

enum class StudyQuizType(val label: String, val instruction: String) {
    MIXED("Mixed", "Mix single-answer and multiple-answer questions only where useful."),
    SINGLE("Single answer", "Every question must have exactly one correct choice."),
    MULTIPLE("Multiple answers", "Every question must have at least two correct choices and at least one incorrect choice."),
    TRUE_FALSE("True / false", "Every question must have exactly two choices, True and False translated into the requested language, and exactly one correct choice.")
}

fun StudyQuiz.matchesType(type: StudyQuizType): Boolean = questions.all { question -> when (type) {
    StudyQuizType.MIXED -> true
    StudyQuizType.SINGLE -> question.correct.size == 1
    StudyQuizType.MULTIPLE -> question.correct.size >= 2 && question.correct.size < question.choices.size
    StudyQuizType.TRUE_FALSE -> question.choices.size == 2 && question.correct.size == 1
} }

data class StudyTurn(val question: String, val answer: String) {
    init { require(question.isNotBlank() && question.length <= 2000 && answer.isNotBlank() && answer.length <= 16000) }
}
data class StudyQuestion(val prompt: String, val choices: List<String>, val correct: Set<Int>,
    val explanation: String, val hint: String = "", val id: String = UUID.randomUUID().toString()) {
    init {
        require(prompt.isNotBlank() && prompt.length <= 2000 && choices.size in 2..6 && choices.distinct().size == choices.size)
        require(choices.all { it.isNotBlank() && it.length <= 1000 } && correct.isNotEmpty() && correct.all { it in choices.indices })
        require(explanation.isNotBlank() && explanation.length <= 4000 && hint.length <= 1000 && id.length in 1..80)
    }
}
data class StudyQuiz(val title: String, val questions: List<StudyQuestion>, val id: String = UUID.randomUUID().toString(),
    val position: Int = 0, val answers: Map<String, Set<Int>> = emptyMap()) {
    init {
        require(title.isNotBlank() && title.length <= 120 && id.length in 1..80 && questions.size in 1..20)
        require(questions.distinctBy { it.id }.size == questions.size && position in 0..questions.size)
        require(answers.all { (id, selected) -> questions.find { it.id == id }?.let { q -> selected.isNotEmpty() && selected.all { it in q.choices.indices } } == true })
    }
    val active: StudyQuestion? get() = questions.getOrNull(position)
    val correctCount: Int get() = questions.count { answers[it.id] == it.correct }
    fun check(selected: Set<Int>): StudyQuiz {
        val question = active ?: return this
        if (question.id in answers) return this
        require(selected.isNotEmpty() && selected.all { it in question.choices.indices })
        return copy(answers = answers + (question.id to selected))
    }
    fun next() = copy(position = (position + 1).coerceAtMost(questions.size))
    fun restart() = copy(position = 0, answers = emptyMap())
}
data class AudioPageLink(val pageIndex: Int, val signature: String) {
    init { require(pageIndex in 0 until NotebookCodec.MAX_PAGES && signature.length == 64) }
}
data class StudyPageSource(val pageIndex: Int, val text: String, val signature: String)
enum class StudyDocumentKind(val label: String) { SUMMARY("Summary"), STUDY_GUIDE("Study guide") }
data class StudyDocument(val title: String, val text: String, val kind: StudyDocumentKind,
    val id: String = UUID.randomUUID().toString()) {
    init { require(title.isNotBlank() && title.length <= 120 && text.isNotBlank() && text.length <= 20000 && id.length in 1..80) }
}
data class GuidedStudyAudio(val title: String, val script: String, val language: String,
    val id: String = UUID.randomUUID().toString(), val pageLinks: List<AudioPageLink?> = emptyList()) {
    init {
        require(title.isNotBlank() && title.length <= 120 && script.isNotBlank() && script.length <= 20000 && language.length in 1..60 && id.length in 1..80)
        require(pageLinks.isEmpty() || pageLinks.size == narrationSegments(script).size)
    }
}
data class StudyWorkspace(val bookId: String, val chatSource: String = "", val turns: List<StudyTurn> = emptyList(),
    val quizzes: List<StudyQuiz> = emptyList(), val audio: List<GuidedStudyAudio> = emptyList(), val documents: List<StudyDocument> = emptyList(),
    val customTabs: List<CustomStudyTab> = emptyList(), val tabSource: String = "", val tabsFollowNotebook: Boolean = false,
    val materials: List<StudyMaterial> = emptyList()) {
    init {
        require(bookId.length in 1..80 && chatSource.length <= 40000 && turns.size <= 40 && quizzes.size <= 20 && audio.size <= 20)
        require(quizzes.distinctBy { it.id }.size == quizzes.size && audio.distinctBy { it.id }.size == audio.size)
        require(documents.size <= 40 && documents.distinctBy { it.id }.size == documents.size)
        require(customTabs.size <= MAX_CUSTOM_STUDY_TABS && customTabs.distinctBy { it.id }.size == customTabs.size && tabSource.length <= 40000)
        require(materials.size <= MAX_STUDY_MATERIALS && materials.distinctBy { it.id }.size == materials.size && materials.sumOf { it.text.length } <= 200000)
        studyMaterialsText(materials)
    }
}

/** Ignore view, pen settings and undo; detect page edits before following a saved narration link. */
fun studyPageSignature(page: NoteDocument): String {
    val digest = java.security.MessageDigest.getInstance("SHA-256")
    val sink = object : OutputStream() { override fun write(value: Int) = Unit
        override fun write(bytes: ByteArray, offset: Int, length: Int) = Unit }
    val normalized = page.copy(undo = emptyList(), redo = emptyList(), color = 0, width = 3f, highlighterColor = DEFAULT_HIGHLIGHTER_COLOR)
    java.security.DigestOutputStream(sink, digest).use { NoteCodec.write(normalized, it) }
    return digest.digest().joinToString("") { "%02x".format(it) }
}

fun guidedFollowPage(audio: GuidedStudyAudio, segment: Int, linkedBook: String?, currentBook: String?,
    notebook: Notebook, enabled: Boolean): Int? {
    if (!enabled || linkedBook == null || linkedBook != currentBook) return null
    val link = audio.pageLinks.getOrNull(segment) ?: return null
    val page = notebook.pages.getOrNull(link.pageIndex) ?: return null
    return link.pageIndex.takeIf { studyPageSignature(page) == link.signature }
}

/** TTS units are short enough for Android engines; pausing resumes from the current unit. */
fun narrationSegments(script: String): List<String> = script.split(Regex("\\n\\s*\\n")).flatMap { paragraph ->
    val result = mutableListOf<String>()
    var remaining = paragraph.trim()
    while (remaining.length > 1000) {
        var end = remaining.lastIndexOf(' ', 1000).takeIf { it >= 500 } ?: 1000
        if (remaining[end - 1].isHighSurrogate()) end--
        result += remaining.take(end).trim(); remaining = remaining.substring(end).trimStart()
    }
    if (remaining.isNotBlank()) result += remaining
    result
}

object StudyWorkspaceCodec {
    private fun DataOutputStream.string(value: String) {
        val bytes = value.toByteArray(Charsets.UTF_8); require(bytes.size <= 160000)
        writeInt(bytes.size); write(bytes)
    }
    private fun DataInputStream.string(): String {
        val count = readInt(); require(count in 0..160000)
        return String(ByteArray(count).also { readFully(it) }, Charsets.UTF_8)
    }
    fun write(workspaces: List<StudyWorkspace>, output: OutputStream) {
        require(workspaces.size <= 100 && workspaces.distinctBy { it.bookId }.size == workspaces.size)
        val data = DataOutputStream(output)
        data.writeInt(0x4f4e5341); data.writeInt(5); data.writeInt(workspaces.size)
        workspaces.forEach { work ->
            data.string(work.bookId); data.string(work.chatSource); data.writeInt(work.turns.size)
            work.turns.forEach { data.string(it.question); data.string(it.answer) }
            data.writeInt(work.quizzes.size)
            work.quizzes.forEach { quiz ->
                data.string(quiz.id); data.string(quiz.title); data.writeInt(quiz.position); data.writeInt(quiz.questions.size)
                quiz.questions.forEach { q ->
                    data.string(q.id); data.string(q.prompt); data.writeInt(q.choices.size); q.choices.forEach { data.string(it) }
                    data.writeInt(q.correct.fold(0) { mask, index -> mask or (1 shl index) })
                    data.string(q.explanation); data.string(q.hint)
                    data.writeInt(quiz.answers[q.id]?.fold(0) { mask, index -> mask or (1 shl index) } ?: 0)
                }
            }
            data.writeInt(work.audio.size)
            work.audio.forEach { audio ->
                data.string(audio.id); data.string(audio.title); data.string(audio.script); data.string(audio.language)
                data.writeInt(audio.pageLinks.size)
                audio.pageLinks.forEach { link -> data.writeBoolean(link != null); link?.let { data.writeInt(it.pageIndex); data.string(it.signature) } }
            }
            data.writeInt(work.documents.size)
            work.documents.forEach { data.string(it.id); data.string(it.title); data.string(it.text); data.string(it.kind.name) }
            data.string(work.tabSource); data.writeBoolean(work.tabsFollowNotebook)
            data.writeInt(work.customTabs.size)
            work.customTabs.forEach { tab ->
                data.string(tab.id); data.string(tab.title); data.string(tab.description); data.string(tab.instructions)
                data.string(tab.result); data.string(tab.previousSource); data.string(tab.generatedFingerprint)
                data.writeLong(tab.generatedAt); data.writeBoolean(tab.autoUpdate)
            }
            data.writeInt(work.materials.size)
            work.materials.forEach { material ->
                data.string(material.id); data.string(material.title); data.string(material.kind.name); data.string(material.text); data.writeBoolean(material.included); data.string(material.sourceUrl)
            }
        }
        data.flush()
    }
    fun read(input: InputStream): List<StudyWorkspace> {
        val data = DataInputStream(input)
        fun count(max: Int): Int = data.readInt().also { require(it in 0..max) }
        require(data.readInt() == 0x4f4e5341)
        val version = data.readInt(); require(version in 1..5)
        val result = List(count(100)) {
            val book = data.string(); val source = data.string()
            val turns = List(count(40)) { StudyTurn(data.string(), data.string()) }
            val quizzes = List(count(20)) {
                val id = data.string(); val title = data.string(); val position = data.readInt()
                val answers = mutableMapOf<String, Set<Int>>()
                val questions = List(count(20)) {
                    val qid = data.string(); val prompt = data.string(); val choices = List(count(6)) { data.string() }
                    fun mask(): Set<Int> { val mask = data.readInt(); require(mask >= 0 && mask < (1 shl choices.size)); return choices.indices.filter { mask and (1 shl it) != 0 }.toSet() }
                    val correct = mask(); val explanation = data.string(); val hint = data.string(); val chosen = mask()
                    if (chosen.isNotEmpty()) answers[qid] = chosen
                    StudyQuestion(prompt, choices, correct, explanation, hint, qid)
                }
                StudyQuiz(title, questions, id, position, answers)
            }
            val audio = List(count(20)) {
                val id = data.string(); val title = data.string(); val script = data.string(); val language = data.string()
                val links = if (version >= 2) List(count(20000)) { if (data.readBoolean()) AudioPageLink(data.readInt(), data.string()) else null } else emptyList()
                GuidedStudyAudio(title, script, language, id, links)
            }
            val documents = if (version >= 2) List(count(40)) {
                val id = data.string(); StudyDocument(data.string(), data.string(), StudyDocumentKind.valueOf(data.string()), id)
            } else emptyList()
            val tabSource = if (version >= 3) data.string() else ""
            val follow = version >= 3 && data.readBoolean()
            val tabs = if (version >= 3) List(count(MAX_CUSTOM_STUDY_TABS)) {
                val id = data.string(); val title = data.string(); val description = data.string(); val instructions = data.string()
                CustomStudyTab(title, description, instructions, id, data.string(), data.string(), data.string(), data.readLong(), data.readBoolean())
            } else emptyList()
            val materials = if (version >= 4) List(count(MAX_STUDY_MATERIALS)) {
                val id = data.string(); val title = data.string(); val kind = StudyMaterialKind.valueOf(data.string())
                val text = data.string(); val included = data.readBoolean()
                StudyMaterial(title, kind, text, id, included, if (version >= 5) data.string() else "")
            } else emptyList()
            StudyWorkspace(book, source, turns, quizzes, audio, documents, tabs, tabSource, follow, materials)
        }
        require(result.distinctBy { it.bookId }.size == result.size)
        return result
    }
}
