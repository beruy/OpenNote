package com.opennote.app

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns

enum class ExternalContentKind { PDF, IMAGE, TEXT, OFFICE, UNSUPPORTED }
fun externalContentKind(mime: String?, name: String = ""): ExternalContentKind {
    val type = mime?.substringBefore(';')?.trim()?.lowercase().orEmpty()
    val extension = name.substringAfterLast('.', "").lowercase()
    return when {
        type == "application/pdf" || extension == "pdf" -> ExternalContentKind.PDF
        type in DOCUMENT_IMPORT_MIMES.drop(1) || extension in setOf("docx", "xlsx", "pptx", "odt", "ods", "odp") -> ExternalContentKind.OFFICE
        type.startsWith("image/") || extension in setOf("png", "jpg", "jpeg", "webp", "gif", "bmp", "heic", "heif") -> ExternalContentKind.IMAGE
        type.startsWith("text/") || extension in setOf("txt", "md", "csv", "html", "htm") -> ExternalContentKind.TEXT
        else -> ExternalContentKind.UNSUPPORTED
    }
}
fun validateExternalBatch(kinds: List<ExternalContentKind>) {
    require(kinds.size in 1..20) { "Share 1–20 images or one PDF/text file." }
    require(kinds.none { it == ExternalContentKind.UNSUPPORTED }) { "Share a PDF, DOCX, XLSX, PPTX, OpenDocument, image or text. Export older DOC/XLS/PPT files as PDF or modern Office files first." }
    require(kinds.all { it == ExternalContentKind.IMAGE } || kinds.size == 1) { "Share one PDF or text file at a time; image batches can contain up to 20 pictures." }
}
fun externalText(text: String): String {
    require(text.isNotBlank() && text.length <= 16000) { "Shared text must contain 1–16,000 characters." }
    return text
}
data class IncomingExternalContent(val uris: List<Uri> = emptyList(), val text: String? = null, val mime: String? = null)

fun externalClip(clip: ClipData?, mime: String? = null, fallbackText: String? = null): IncomingExternalContent? {
    require(clip == null || clip.itemCount <= 20) { "Share at most 20 items at once." }
    val uris = (0 until (clip?.itemCount ?: 0)).mapNotNull { clip!!.getItemAt(it).uri }.distinct()
    if (uris.isNotEmpty()) {
        // Web URLs are text links. No network request is made to fetch remote content.
        if (uris.all { it.scheme in setOf("http", "https") }) return IncomingExternalContent(text = externalText(uris.joinToString("\n")))
        require(uris.all { it.scheme == "content" }) { "Only files shared through an Android content provider are accepted." }
        return IncomingExternalContent(uris, mime = mime)
    }
    val text = fallbackText ?: (0 until (clip?.itemCount ?: 0)).mapNotNull { clip!!.getItemAt(it).text?.toString() }.joinToString("\n")
    return text.takeIf { it.isNotBlank() }?.let { IncomingExternalContent(text = externalText(it)) }
}

@Suppress("DEPRECATION")
fun externalIntent(intent: Intent): IncomingExternalContent? {
    if (intent.action !in setOf(Intent.ACTION_SEND, Intent.ACTION_SEND_MULTIPLE, Intent.ACTION_VIEW)) return null
    val streams = when (intent.action) {
        Intent.ACTION_SEND_MULTIPLE -> intent.getParcelableArrayListExtra<Uri>(Intent.EXTRA_STREAM).orEmpty()
        Intent.ACTION_VIEW -> listOfNotNull(intent.data)
        else -> listOfNotNull(intent.getParcelableExtra<Uri>(Intent.EXTRA_STREAM))
    }
    if (streams.isNotEmpty()) {
        require(streams.size <= 20)
        val clip = ClipData.newRawUri("Shared files", streams.first())
        streams.drop(1).forEach { clip.addItem(ClipData.Item(it)) }
        return externalClip(clip, intent.type)
    }
    val text = intent.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString()
        ?: intent.getStringExtra(Intent.EXTRA_HTML_TEXT)?.let { android.text.Html.fromHtml(it, android.text.Html.FROM_HTML_MODE_LEGACY).toString() }
    return externalClip(intent.clipData, intent.type, text) ?: throw IllegalArgumentException("No supported text, PDF or image was shared.")
}

sealed class DecodedExternalContent {
    data class Pages(val title: String, val notebook: Notebook, val importMessage: String? = null) : DecodedExternalContent()
    data class Images(val images: List<Ink>) : DecodedExternalContent()
    data class Text(val text: String) : DecodedExternalContent()
}

/** Fully prepare a batch before publishing any pages or objects. */
fun readExternalContent(context: Context, incoming: IncomingExternalContent, newNotebook: Boolean, pageSize: PageSize,
    pdfProgress: (Int, Int) -> Unit = { _, _ -> }): DecodedExternalContent {
    incoming.text?.let { return DecodedExternalContent.Text(externalText(it)) }
    val names = incoming.uris.map { uri -> runCatching {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
            if (it.moveToFirst()) it.getString(0) else null
        }
    }.getOrNull() ?: "Shared file" }
    val mimes = incoming.uris.map { context.contentResolver.getType(it) ?: incoming.mime }
    val kinds = incoming.uris.mapIndexed { i, _ -> externalContentKind(mimes[i], names[i]) }
    validateExternalBatch(kinds)
    return when (kinds.first()) {
        ExternalContentKind.OFFICE -> DecodedExternalContent.Pages(names.first().substringBeforeLast('.').filterNot(Char::isISOControl).trim().take(80).ifBlank { "Imported document" }, importOfficeNotebook(context, incoming.uris.single()))
        ExternalContentKind.PDF -> PdfDocumentImport.read(context, incoming.uris.single(), null, names.first(), progress = pdfProgress).let { result ->
            DecodedExternalContent.Pages(names.first().substringBeforeLast('.').filterNot(Char::isISOControl).trim()
                .take(80).ifBlank { "Shared PDF" }, result.notebook, result.message)
        }
        ExternalContentKind.TEXT -> {
            val text = requireNotNull(context.contentResolver.openInputStream(incoming.uris.single())).bufferedReader().use { reader ->
                val buffer = CharArray(16001); var count = 0
                while (count < buffer.size) { val n = reader.read(buffer, count, buffer.size - count); if (n < 0) break; count += n }
                externalText(String(buffer, 0, count))
            }
            DecodedExternalContent.Text(externalText(if (mimes.single()?.startsWith("text/html") == true) android.text.Html.fromHtml(text, android.text.Html.FROM_HTML_MODE_LEGACY).toString() else text))
        }
        ExternalContentKind.IMAGE -> if (newNotebook) DecodedExternalContent.Pages("Shared images", imageNotebook(incoming.uris) { NoteFiles.image(context, it) }) else {
            val images = incoming.uris.map { NoteFiles.image(context, it, pageSize) }
            require(images.sumOf { it.image.length.toLong() } <= 40L * 1024 * 1024) { "Shared images are too large. Share fewer at a time." }
            DecodedExternalContent.Images(images)
        }
        else -> error("Unsupported external content")
    }
}

fun externalTextNotebook(text: String): Notebook {
    val clean = externalText(text)
    val page = PageSize()
    val width = textBoxWidth(clean, 28f, page)
    val height = textBoxHeight(clean, 28f, width, page)
    val top = .1f.coerceAtMost(1f - height)
    val ink = Ink(objectPoints(.1f, top, .1f + width, top + height), 0xFF18243B.toInt(), 28f, InkTool.TEXT, text = clean)
    return Notebook(listOf(NoteDocument(strokes = listOf(ink), pageSize = page)))
}
