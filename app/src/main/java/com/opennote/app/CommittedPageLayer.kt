package com.opennote.app

import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.unit.IntSize
import kotlin.math.ceil

/** Record the page in document coordinates so a viewport change only transforms its drawing. */
internal class CommittedPageLayer(private val layer: GraphicsLayer) {
    private var strokes: List<Ink>? = null
    private var template: PageTemplate? = null
    private var paper: PaperStyle? = null
    private var pageSize: PageSize? = null
    private var waitingForBackground = false

    fun draw(scope: DrawScope, page: NoteDocument, view: PageViewport, backgroundPending: Boolean) = with(scope) {
        if (strokes !== page.strokes || template != page.template || paper != page.paperStyle ||
            pageSize != page.pageSize || waitingForBackground && !backgroundPending) {
            val canonical = PageViewport(page.pageSize.width, page.pageSize.height, pageSize = page.pageSize, edgeToEdge = true)
            val recordedSize = IntSize(ceil(canonical.width).toInt(), ceil(canonical.height).toInt())
            layer.record(this, layoutDirection, recordedSize) {
                drawCommittedPage(page, canonical, skipBackground = backgroundPending, transparentPaper = page.pdfSource() != null)
            }
            strokes = page.strokes
            template = page.template
            paper = page.paperStyle
            pageSize = page.pageSize
            waitingForBackground = backgroundPending
        }
        withTransform({
            translate(view.left, view.top)
            scale(view.scale, view.scale, androidx.compose.ui.geometry.Offset.Zero)
        }) { drawLayer(layer) }
    }
}
