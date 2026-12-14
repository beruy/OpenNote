package com.opennote.app

import android.graphics.Paint
import android.graphics.RectF
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.text.TextUtils
import androidx.core.graphics.createBitmap
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.util.Locale
import org.json.JSONObject
import androidx.core.graphics.withTranslation

// ---- Documents on the page ----
// A PDF or Office document can be placed on the open page in two ways:
//  * Pages as pictures: each chosen page becomes a picture that moves and resizes like any other.
//    PDF pages stay vector (they refer to the stored PDF); Office pages are drawn into images.
//  * A file card: a small card that opens the file in another app. It is a picture whose text holds
//    the file's name, type and size, so older app versions simply show the card picture.
//    A PDF card shows the first page and keeps the PDF in the document store, which syncs it.
//    An Office card keeps the file's bytes inside the note (embedded media), so it syncs too.

internal const val FILE_CARD_PREFIX = "opennote-file:"
/** Office files travel inside the note; their Base64 text must stay within the 4 MiB embedded media limit. */
const val MAX_ATTACHED_OFFICE_BYTES = 3_000_000
/** Most document pages placed on one page at a time. */
const val MAX_PLACED_PAGES = 12
/** Width of a new file card on the page. */
const val FILE_CARD_MM = 48f

data class AttachedFile(val name: String, val mime: String, val bytes: Long, val pages: Int = 0) {
    val isPdf: Boolean get() = mime == "application/pdf"
    /** Short type label for the card, such as PDF or DOCX. */
    val label: String get() = name.substringAfterLast('.', "").uppercase(Locale.ROOT).filter(Char::isLetterOrDigit).take(5)
        .ifEmpty { if (isPdf) "PDF" else "FILE" }
}

internal fun attachedFileText(file: AttachedFile): String = FILE_CARD_PREFIX + JSONObject()
    .put("name", file.name.filterNot(Char::isISOControl).take(120)).put("mime", file.mime.take(120))
    .put("bytes", file.bytes).put("pages", file.pages).toString()

/** The file a card on the page stands for, or null for other objects. */
val Ink.attachedFile: AttachedFile? get() {
    if (tool != InkTool.IMAGE || isBackground || !text.startsWith(FILE_CARD_PREFIX)) return null
    return runCatching {
        val json = JSONObject(text.removePrefix(FILE_CARD_PREFIX))
        AttachedFile(json.getString("name"), json.getString("mime"), json.optLong("bytes"), json.optInt("pages"))
    }.getOrNull()
}

/** The Base64 bytes of an attached Office file. PDF cards keep their file in the document store instead. */
internal val Ink.attachedFileData: String? get() = imageEditSource?.image?.takeIf { attachedFile?.isPdf == false }

/** The topmost visible file card at [point] (normalized), as an index into [NoteDocument.strokes]. */
internal fun NoteDocument.fileCardAt(point: InkPoint): Int? {
    val p = InkPoint(point.x * pageSize.width, point.y * pageSize.height)
    val hidden = hiddenByFoldedStickies(strokes)
    val top = strokes.indices.lastOrNull { i -> i !in hidden && !strokes[i].isBackground &&
        strokes[i].copy(locked = false).hitByEraser(p, p, pageSize.width, pageSize.height, 0f) } ?: return null
    return top.takeIf { strokes[it].attachedFile != null }
}

/** "2.4 MB", "245 KB". */
internal fun fileSizeLabel(bytes: Long): String = when {
    bytes >= 1_000_000 -> String.format(Locale.ROOT, "%.1f MB", bytes / 1_000_000.0)
    bytes >= 1_000 -> "${(bytes + 500) / 1_000} KB"
    else -> "$bytes B"
}

/** A file name that is safe to write in the app's cache, keeping its extension. */
internal fun safeFileName(name: String): String {
    val clean = name.replace(Regex("[\\\\/:*?\"<>|\\p{Cntrl}]"), "_").trim().trimStart('.').take(100)
    return clean.ifBlank { "document" }
}

/** Reads at most [maximum] bytes, even when the document provider does not report a size. */
internal fun readBoundedBytes(input: InputStream, maximum: Int): ByteArray {
    val output = ByteArrayOutputStream()
    val buffer = ByteArray(8192)
    while (true) {
        val count = input.read(buffer)
        if (count < 0) break
        require(output.size().toLong() + count <= maximum) {
            "Office files up to ${maximum / 1_000_000} MB can be attached. Larger ones can be added as pages."
        }
        output.write(buffer, 0, count)
    }
    require(output.size() > 0) { "The file is empty." }
    return output.toByteArray()
}

/**
 * A frame with the given [aspect] (width / height, physical) centred at [center] and kept on the
 * page. It is [widthMm] wide when given, otherwise as wide as [fraction] of the page; either way it
 * is never taller than [fraction] of the page.
 */
internal fun fittedFrame(aspect: Float, pageSize: PageSize, center: InkPoint, fraction: Float = .8f, widthMm: Float? = null): List<InkPoint> {
    require(aspect.isFinite() && aspect > 0f && fraction in 0.05f..1f)
    val pageAspect = pageSize.width / pageSize.height
    var w = (widthMm?.let { it / pageSize.widthMm } ?: fraction).coerceAtMost(fraction)
    var h = w * pageAspect / aspect
    if (h > fraction) { h = fraction; w = h * aspect / pageAspect }
    val left = (center.x - w / 2).coerceIn(0f, 1f - w)
    val top = (center.y - h / 2).coerceIn(0f, 1f - h)
    return objectPoints(left, top, left + w, top + h)
}

/** Pictures of document pages ([image] and its width / height), stepped down and right so each one shows. */
internal fun placedDocumentPages(pages: List<Pair<String, Float>>, pageSize: PageSize, center: InkPoint): List<Ink> {
    val fraction = if (pages.size > 1) .7f else .8f
    return pages.mapIndexed { i, (image, aspect) ->
        val step = .03f * i
        Ink(fittedFrame(aspect, pageSize, InkPoint(center.x + step, center.y + step), fraction), 0xFF000000.toInt(), 1f,
            InkTool.IMAGE, image = image)
    }
}

/** A card for a PDF: its first page, with the PDF kept in the document store. */
internal fun pdfFileCard(source: PdfSource, file: AttachedFile, aspect: Float, pageSize: PageSize, center: InkPoint): Ink =
    Ink(fittedFrame(aspect, pageSize, center, fraction = .5f, widthMm = FILE_CARD_MM), 0xFF000000.toInt(), 1f, InkTool.IMAGE,
        image = source.encode(), text = attachedFileText(file))

/** A card for an Office file: the card picture, with the file's bytes kept alongside it. */
internal fun officeFileCard(card: String, cardAspect: Float, data: String, file: AttachedFile, pageSize: PageSize, center: InkPoint): Ink =
    Ink(fittedFrame(cardAspect, pageSize, center, fraction = .5f, widthMm = FILE_CARD_MM), 0xFF000000.toInt(), 1f, InkTool.IMAGE,
        image = card, text = attachedFileText(file), imageEditSource = ImageEditSource(data, ImageCrop()))

private const val CARD_WIDTH = 640
private const val CARD_HEIGHT = 384
const val OFFICE_CARD_ASPECT = CARD_WIDTH.toFloat() / CARD_HEIGHT

/** Badge colour by file type: blue for documents, green for sheets, orange for slides. */
internal fun fileCardColor(label: String): Int = when (label) {
    "PDF" -> 0xFFD93025.toInt()
    "XLSX", "ODS", "CSV" -> 0xFF1E8E3E.toInt()
    "PPTX", "ODP" -> 0xFFE8710A.toInt()
    else -> 0xFF2456D9.toInt()
}

/** The picture of an Office file card: a type badge, the file name and its size. */
internal fun officeCardPicture(file: AttachedFile): String {
    val bitmap = createBitmap(CARD_WIDTH, CARD_HEIGHT)
    try {
        val canvas = android.graphics.Canvas(bitmap)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        val card = RectF(6f, 6f, CARD_WIDTH - 6f, CARD_HEIGHT - 6f)
        paint.color = 0xFFFFFFFF.toInt(); canvas.drawRoundRect(card, 36f, 36f, paint)
        paint.style = Paint.Style.STROKE; paint.strokeWidth = 5f; paint.color = 0xFFC9CED6.toInt()
        canvas.drawRoundRect(card, 36f, 36f, paint)
        paint.style = Paint.Style.FILL; paint.color = fileCardColor(file.label)
        val badge = RectF(40f, 40f, 200f, 240f)
        canvas.drawRoundRect(badge, 24f, 24f, paint)
        val label = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFFFFFFFF.toInt(); textSize = if (file.label.length > 4) 40f else 48f
            typeface = android.graphics.Typeface.DEFAULT_BOLD; textAlign = Paint.Align.CENTER
        }
        canvas.drawText(file.label, badge.centerX(), badge.centerY() + label.textSize / 3, label)
        val title = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFF18243B.toInt(); textSize = 40f; typeface = android.graphics.Typeface.DEFAULT_BOLD
        }
        val width = CARD_WIDTH - 240 - 40
        val layout = StaticLayout.Builder.obtain(file.name, 0, file.name.length, title, width)
            .setMaxLines(3).setEllipsize(TextUtils.TruncateAt.END).setAlignment(Layout.Alignment.ALIGN_NORMAL).build()
        canvas.withTranslation(240f, 44f) { layout.draw(this) }
        val detail = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF5F6B7A.toInt(); textSize = 32f }
        canvas.drawText("${file.label} · ${fileSizeLabel(file.bytes)}", 40f, CARD_HEIGHT - 96f, detail)
        canvas.drawText("Tap Open file to view", 40f, CARD_HEIGHT - 48f, detail)
        return bitmap.encoded()
    } finally { bitmap.recycle() }
}

/** The name strip drawn over a PDF card's first page, so it reads as a file and not a picture. */
internal fun drawPdfCardLabel(canvas: android.graphics.Canvas, file: AttachedFile, width: Float, height: Float) {
    val band = (height * 0.26f).coerceAtMost(width * 0.3f)
    val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    paint.color = 0xE618243B.toInt()
    canvas.drawRect(0f, height - band, width, height, paint)
    val badgeWidth = band * 1.3f
    paint.color = fileCardColor(file.label)
    canvas.drawRect(0f, height - band, badgeWidth, height, paint)
    val text = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFFFFFFFF.toInt(); textSize = band * 0.36f; typeface = android.graphics.Typeface.DEFAULT_BOLD
    }
    text.textAlign = Paint.Align.CENTER
    canvas.drawText(file.label, badgeWidth / 2, height - band / 2 + text.textSize / 3, text)
    text.textAlign = Paint.Align.LEFT
    val room = width - badgeWidth - band * 0.4f
    if (room > 4f) {
        val name = TextUtils.ellipsize(file.name, text, room, TextUtils.TruncateAt.END).toString()
        canvas.drawText(name, badgeWidth + band * 0.2f, height - band / 2 + text.textSize / 3, text)
    }
}
