package com.opennote.app.reader.android

import com.opennote.app.reader.article.Box
import com.opennote.app.reader.article.Glyph
import com.opennote.app.reader.article.PageAnalysis
import com.opennote.app.reader.article.RegionFinder
import com.opennote.app.reader.platform.OutlineItem
import com.tom_roush.pdfbox.contentstream.PDFStreamEngine
import com.tom_roush.pdfbox.contentstream.operator.Operator
import com.tom_roush.pdfbox.contentstream.operator.state.Concatenate
import com.tom_roush.pdfbox.contentstream.operator.state.Restore
import com.tom_roush.pdfbox.contentstream.operator.state.Save
import com.tom_roush.pdfbox.cos.COSBase
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.cos.COSNumber
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.graphics.form.PDFormXObject
import com.tom_roush.pdfbox.pdmodel.graphics.image.PDImageXObject
import com.tom_roush.pdfbox.pdmodel.interactive.documentnavigation.outline.PDOutlineItem
import com.tom_roush.pdfbox.text.PDFTextStripper
import com.tom_roush.pdfbox.text.TextPosition
import java.io.Closeable
import java.io.File
import kotlin.math.max
import kotlin.math.min

/**
 * Reads the characters (with their fonts) and the drawings of a PDF page with PdfBox, then lets
 * [RegionFinder] find the equations, figures and tables. PdfBox is not thread-safe, so calls are
 * serialized.
 */
class AndroidPageAnalyzer(file: File) : Closeable {
    private val document: PDDocument = PDDocument.load(file)
    private val cache = HashMap<Int, PageAnalysis>()

    @Synchronized
    fun analyze(index: Int): PageAnalysis = cache.getOrPut(index) {
        val page = document.getPage(index)
        val crop = page.cropBox
        val rotated = page.rotation % 180 != 0
        val width = if (rotated) crop.height else crop.width
        val height = if (rotated) crop.width else crop.height

        val collector = GlyphCollector()
        collector.startPage = index + 1
        collector.endPage = index + 1
        collector.getText(document)

        val graphics = if (rotated) emptyList() else runCatching {
            GraphicsCollector().also { it.processPage(page) }.boxes.map { b ->
                // PDF user space (origin bottom-left) -> points from the crop box's top-left.
                Box(b[0] - crop.lowerLeftX, crop.upperRightY - b[3], b[2] - crop.lowerLeftX, crop.upperRightY - b[1])
            }
        }.getOrDefault(emptyList())

        RegionFinder.analyze(collector.glyphs, graphics, width, height)
    }

    /** The PDF's own bookmarks (table of contents) with their target pages. */
    @Synchronized
    fun outline(): List<OutlineItem> {
        val result = ArrayList<OutlineItem>()
        val pages = document.pages
        fun walk(items: Iterable<PDOutlineItem>, depth: Int) {
            for (item in items) {
                if (result.size >= 3000) return
                val page = runCatching { item.findDestinationPage(document) }.getOrNull()
                val index = page?.let { pages.indexOf(it) } ?: -1
                val title = item.title?.trim().orEmpty()
                if (index >= 0 && title.isNotEmpty()) result += OutlineItem(title, index, depth)
                walk(item.children(), depth + 1)
            }
        }
        runCatching { document.documentCatalog.documentOutline?.let { walk(it.children(), 0) } }
        return result
    }

    override fun close() = document.close()

    private class GlyphCollector : PDFTextStripper() {
        val glyphs = ArrayList<Glyph>()

        init {
            sortByPosition = true
        }

        override fun writeString(text: String?, textPositions: MutableList<TextPosition>?) {
            textPositions?.forEach { p ->
                val size = if (p.fontSizeInPt > 0f) p.fontSizeInPt else p.heightDir
                glyphs += Glyph(p.unicode ?: "", p.xDirAdj, p.yDirAdj, p.widthDirAdj, size, p.font?.name ?: "")
            }
        }
    }

    /**
     * Collects the bounding boxes of pictures and stroked or filled paths. Path operators are read
     * directly; only the graphics-state operators (q, Q, cm) are left to PdfBox, which keeps the
     * current transformation matrix up to date.
     */
    private class GraphicsCollector : PDFStreamEngine() {
        val boxes = ArrayList<FloatArray>()
        private var path: FloatArray? = null

        init {
            addOperator(Concatenate())
            addOperator(Save())
            addOperator(Restore())
        }

        private fun extend(x: Float, y: Float) {
            val m = graphicsState.currentTransformationMatrix
            val px = m.scaleX * x + m.shearX * y + m.translateX
            val py = m.shearY * x + m.scaleY * y + m.translateY
            val p = path
            if (p == null) path = floatArrayOf(px, py, px, py) else {
                p[0] = min(p[0], px); p[1] = min(p[1], py); p[2] = max(p[2], px); p[3] = max(p[3], py)
            }
        }

        private fun finish(keep: Boolean) {
            val p = path
            if (keep && p != null && boxes.size < 20_000) boxes += p
            path = null
        }

        override fun processOperator(operator: Operator, operands: MutableList<COSBase>) {
            val n = operands.mapNotNull { (it as? COSNumber)?.floatValue() }
            when (operator.name) {
                "m", "l" -> if (n.size >= 2) extend(n[0], n[1])
                "c" -> if (n.size >= 6) { extend(n[0], n[1]); extend(n[2], n[3]); extend(n[4], n[5]) }
                "v", "y" -> if (n.size >= 4) { extend(n[0], n[1]); extend(n[2], n[3]) }
                "re" -> if (n.size >= 4) {
                    extend(n[0], n[1]); extend(n[0] + n[2], n[1]); extend(n[0], n[1] + n[3]); extend(n[0] + n[2], n[1] + n[3])
                }
                "S", "s", "f", "F", "f*", "B", "B*", "b", "b*" -> finish(true)
                "n" -> finish(false)
                "Do" -> drawObject(operands.firstOrNull() as? COSName)
                else -> super.processOperator(operator, operands)
            }
        }

        private fun drawObject(name: COSName?) {
            if (name == null) return
            when (val xObject = runCatching { resources?.getXObject(name) }.getOrNull()) {
                is PDImageXObject -> {
                    val saved = path
                    path = null
                    extend(0f, 0f); extend(1f, 0f); extend(0f, 1f); extend(1f, 1f)
                    finish(true)
                    path = saved
                }
                is PDFormXObject -> runCatching { showForm(xObject) }
                else -> {}
            }
        }
    }
}
