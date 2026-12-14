package com.opennote.app

import java.util.UUID

/** Local extracted sources. A transcript is pasted text, not an automatic audio transcription. */
enum class StudyMaterialKind(val label: String) { TEXT("Text"), DOCUMENT("Document"), CANVAS("Notebook / canvas"), IMAGE("Image OCR"), AUDIO_TRANSCRIPT("Audio transcript"), WEBSITE("Website") }
data class StudyMaterial(val title: String, val kind: StudyMaterialKind, val text: String,
    val id: String = UUID.randomUUID().toString(), val included: Boolean = true, val sourceUrl: String = "") {
    init {
        require(title.isNotBlank() && title.length <= 120 && text.isNotBlank() && text.length <= 40000)
        require(id.length in 1..80)
        require(sourceUrl.length <= 4000 && (sourceUrl.isEmpty() || sourceUrl == studyWebsiteUrl(sourceUrl)))
        require(kind != StudyMaterialKind.WEBSITE || sourceUrl.isNotBlank())
    }
}
const val MAX_STUDY_MATERIALS = 20
fun studyMaterialsText(materials: List<StudyMaterial>): String {
    val combined = materials.filter { it.included }.joinToString("\n\n") {
        "[Source: ${it.title} · ${it.kind.label}]\n" + (if (it.sourceUrl.isNotBlank()) "URL: ${it.sourceUrl}\n" else "") + it.text
    }
    require(combined.length <= 40000) { "Included sources exceed 40,000 characters. Exclude or shorten a source." }
    return combined
}
