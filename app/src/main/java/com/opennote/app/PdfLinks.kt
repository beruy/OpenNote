package com.opennote.app

/** A web or notebook-local link on an imported PDF page, in normalized page coordinates. */
data class PageLink(val left: Float, val top: Float, val right: Float, val bottom: Float, val url: String) {
    operator fun contains(point: InkPoint): Boolean = point.x in left..right && point.y in top..bottom
    val valid: Boolean get() = listOf(left, top, right, bottom).all { it.isFinite() && it in 0f..1f } && right > left && bottom > top
}

private const val LINK_PREFIX = "links:v1\n"
private const val PDF_PAGE_LINK_PREFIX = "opennote://page/"
internal fun pdfPageLink(anchor: String): String = "$PDF_PAGE_LINK_PREFIX$anchor"
internal fun pdfPageLinkAnchor(address: String): String? =
    address.removePrefix(PDF_PAGE_LINK_PREFIX).takeIf { address.startsWith(PDF_PAGE_LINK_PREFIX) && validPageAnchor(it) }

private fun validPdfLinkAddress(address: String) = safeLinkAddress(address) || pdfPageLinkAnchor(address) != null
/** Background inks keep their links in their otherwise unused text, so the note format is unchanged. */
internal const val MAX_PDF_METADATA = 15_000

/** Only addresses that open in a browser or mail app are kept. */
fun safeLinkAddress(url: String): Boolean {
    val lower = url.trim().lowercase()
    return (lower.startsWith("https://") || lower.startsWith("http://") || lower.startsWith("mailto:")) &&
        url.length <= 2000 && url.none { it == '\n' || it == '\t' || it.isISOControl() }
}

/** Packs links into a background ink's text: one line per area, as "left,top,right,bottom<TAB>url". */
fun encodePageLinks(links: List<PageLink>, maxLength: Int = MAX_PDF_METADATA): String {
    val text = StringBuilder(LINK_PREFIX)
    for (link in links) {
        if (!link.valid || !validPdfLinkAddress(link.url)) continue
        val line = listOf(link.left, link.top, link.right, link.bottom).joinToString(",") { "%.5f".format(java.util.Locale.US, it) } +
            "\t" + link.url.trim() + "\n"
        if (text.length + line.length > maxLength) break
        text.append(line)
    }
    return if (text.length == LINK_PREFIX.length) "" else text.toString()
}

/** The links stored on an imported page's background, if any. */
fun Ink.pageLinks(): List<PageLink> {
    PdfSource.parse(image)?.let { return copy(image = "", text = PdfMetadata.read(it)).pageLinks() }
    if (!isBackground || !text.startsWith(LINK_PREFIX)) return emptyList()
    return text.substringBefore("\n$PDF_BOOKMARK_PREFIX").substringBefore("\n$PDF_TEXT_PREFIX")
        .removePrefix(LINK_PREFIX).lineSequence().mapNotNull { line ->
        val parts = line.split('\t', limit = 2)
        val box = parts.getOrNull(0)?.split(',')?.map { it.toFloatOrNull() ?: Float.NaN }
        val url = parts.getOrNull(1) ?: return@mapNotNull null
        if (box?.size != 4 || !validPdfLinkAddress(url)) null else PageLink(box[0], box[1], box[2], box[3], url).takeIf { it.valid }
    }.toList()
}

/**
 * The link under a normalized point on this page. Link areas belong to the background image, so
 * they follow it if the page was resized; a small margin makes thin lines of text easy to tap.
 */
fun NoteDocument.linkAt(point: InkPoint, margin: Float = 0.006f): String? {
    if (!point.x.isFinite() || !point.y.isFinite() || !margin.isFinite() || margin < 0f) return null
    if (pdfMasked(point)) return null
    for (background in strokes.asReversed().filter { it.isBackground && it.points.size >= 4 }) {
        val links = background.pageLinks().takeIf { it.isNotEmpty() } ?: continue
        // Invert the image frame, as native PDF text does, including quarter turns and flips.
        val a = background.points[0]; val b = background.points[1]; val d = background.points[3]
        val ux = b.x - a.x; val uy = b.y - a.y
        val vx = d.x - a.x; val vy = d.y - a.y
        val determinant = ux * vy - uy * vx
        if (!determinant.isFinite() || kotlin.math.abs(determinant) < 1e-8f) continue
        val dx = point.x - a.x; val dy = point.y - a.y
        val local = InkPoint((dx * vy - dy * vx) / determinant, (ux * dy - uy * dx) / determinant)
        links.lastOrNull { local.x in it.left - margin..it.right + margin && local.y in it.top - margin..it.bottom + margin }?.let { return it.url }
    }
    return null
}
