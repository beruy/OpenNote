package com.opennote.app

import java.security.MessageDigest
import java.util.UUID

const val MAX_CUSTOM_STUDY_TABS = 12
data class CustomStudyTab(val title: String, val description: String, val instructions: String,
    val id: String = UUID.randomUUID().toString(), val result: String = "", val previousSource: String = "",
    val generatedFingerprint: String = "", val generatedAt: Long = 0, val autoUpdate: Boolean = false) {
    init {
        require(title.isNotBlank() && title.length <= 80 && description.length <= 200)
        require(instructions.isNotBlank() && instructions.length <= 6000 && id.length in 1..80)
        require(result.length <= 20000 && previousSource.length <= 40000 && generatedAt >= 0)
        require(generatedFingerprint.isEmpty() || generatedFingerprint.matches(Regex("[a-f0-9]{64}")))
    }
    fun fingerprint(source: String, language: String): String {
        val digest = MessageDigest.getInstance("SHA-256")
        listOf(title, description, instructions, source, language).forEach { digest.update(it.toByteArray(Charsets.UTF_8)); digest.update(0.toByte()) }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }
    fun needsUpdate(source: String, language: String): Boolean = result.isBlank() || generatedFingerprint != fingerprint(source, language)
    fun completed(source: String, language: String, answer: String, now: Long): CustomStudyTab {
        require(source.isNotBlank() && source.length <= 40000 && answer.isNotBlank())
        return copy(result = answer, previousSource = source, generatedFingerprint = fingerprint(source, language), generatedAt = now)
    }
}

/** Combining sources is explicit and never silently discards the old source at the size limit. */
fun combineStudySources(current: String, incoming: String, append: Boolean): String {
    require(incoming.isNotBlank()) { "The source is empty" }
    val combined = if (append && current.isNotBlank()) "$current\n\n--- Added source ---\n$incoming" else incoming
    require(combined.length <= 40000) { "Combined sources exceed 40,000 characters. Shorten the source or turn off Append." }
    return combined
}

fun Notebook.customTabSource(read: (NoteDocument) -> String? = { null }): String = pages.mapIndexedNotNull { index, page ->
    val text = listOf(studyText(listOf(page)), read(page).orEmpty()).filter(String::isNotBlank).distinct().joinToString("\n")
    text.takeIf(String::isNotBlank)?.let { "[Page ${index + 1}]\n$it" }
}.joinToString("\n\n")

fun customStudyTabPresets(): List<CustomStudyTab> = listOf(
    CustomStudyTab("To-do", "Actions to finish next", "Create a checklist of concrete tasks from the source. Include owner and deadline only when stated. Separate completed and outstanding tasks; do not invent assignments."),
    CustomStudyTab("Follow-ups", "Decisions, open questions and next steps", "List decisions, unanswered questions, blockers and follow-ups. Include source quotes or section names for context. Flag missing owners or dates rather than guessing."),
    CustomStudyTab("Latest Numbers", "Previous versus current figures", "Compare the previous source with the current source. Create a Markdown table: Metric | Previous | Latest | Evidence. Include units, period and source labels. Never compare different reporting periods as if they were revisions. Distinguish changed, unchanged and missing figures. On the first generation, report a baseline and state that no previous snapshot exists."),
    CustomStudyTab("Study notes", "A living summary of all included sources", "Synthesize all current included sources into organized study notes. Use headings, key concepts, definitions, examples and a concise recap. Cite source titles. Note contradictions and missing information. Update the synthesis when sources change; exclude removed material rather than treating the previous snapshot as current evidence."),
    CustomStudyTab("Key Terms", "Terms, definitions, acronyms and formulas", "Create a Markdown table: Term | Definition | Acronym or formula | Source. Use only the current included sources. Distinguish explicit definitions from inferred descriptions and leave unsupported fields unknown. Include units for formulas when stated."),
    CustomStudyTab("Lecture Notes", "Structured notes from lecture text and transcripts", "Organize the current sources into lecture notes: overview, section-by-section explanation, worked examples stated in the sources, important distinctions, unanswered questions and a final checklist. Cite source titles. Do not invent explanations for missing diagrams or inaudible transcript sections.")
)
