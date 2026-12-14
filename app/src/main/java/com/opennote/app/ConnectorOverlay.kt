package com.opennote.app

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp

/** A separate gesture layer makes connector drawing identical with a pen, finger, or mouse. */
@Composable
fun BoxScope.ConnectorOverlay(notes: NoteViewModel, source: Int, view: PageViewport, onFinished: () -> Unit) {
    val ink = notes.document.strokes.getOrNull(source) ?: return
    val page = notes.document.pageSize
    val anchors = ink.connectorAnchors(page)
    val density = LocalDensity.current.density
    var start by remember(source) { mutableIntStateOf(-1) }
    var end by remember(source) { mutableStateOf<Offset?>(null) }
    var target by remember(source) { mutableStateOf<Pair<Int,Int>?>(null) }
    fun screen(p: InkPoint): Offset { val s=view.toScreen(InkPoint(p.x*page.width,p.y*page.height)); return Offset(s.x,s.y) }
    fun nearest(at: Offset, points: List<InkPoint>) = points.indices.minByOrNull { (screen(points[it])-at).getDistance() }
    Canvas(Modifier.matchParentSize().semantics { contentDescription = "Connector canvas: drag a blue anchor to another object" }
        .pointerInput(source,view,ink) {
            detectDragGestures(onDragStart = { at ->
                val side = nearest(at,anchors)
                start = side?.takeIf { (screen(anchors[it])-at).getDistance() <= 40f*density } ?: -1
                end = at
            }, onDragCancel = { start=-1;end=null;target=null }, onDragEnd = {
                val finish = end
                if (start >= 0 && finish != null) {
                    val p=view.normalized(InkPoint(finish.x,finish.y))
                    notes.addConnector(source,start,target?.first,target?.second ?: 0,p)
                    onFinished()
                }
                start=-1;end=null;target=null
            }) { change, _ ->
                change.consume()
                if (start >= 0) {
                    end=change.position
                    val hidden=hiddenByFoldedStickies(notes.document.strokes)
                    target=notes.document.strokes.indices.reversed().firstNotNullOfOrNull { i ->
                        val candidate=notes.document.strokes[i]
                        if (i==source || i in hidden || !candidate.canConnect || candidate.locked) null
                        else {
                            val points=candidate.connectorAnchors(page)
                            val side=nearest(change.position,points)
                            val p=view.toPage(InkPoint(change.position.x,change.position.y))
                            if (side != null && ((screen(points[side])-change.position).getDistance() < 32f*density ||
                                candidate.hitByEraser(p,p,page.width,page.height,0f))) i to side else null
                        }
                    }
                }
            }
        }) {
        val blue=Color(0xFF168FC3)
        if (start >= 0) end?.let { at ->
            val finish=target?.let { (i,s) -> screen(notes.document.strokes[i].connectorAnchors(page)[s]) } ?: at
            val from=screen(anchors[start])
            drawPath(Path().apply { moveTo(from.x,from.y);lineTo(finish.x,finish.y) },blue,style=Stroke(3.dp.toPx()))
        }
        anchors.forEach { p -> drawCircle(Color.White,8.dp.toPx(),screen(p));drawCircle(blue,8.dp.toPx(),screen(p),style=Stroke(2.dp.toPx())) }
        target?.let { (i,s) -> drawCircle(blue,10.dp.toPx(),screen(notes.document.strokes[i].connectorAnchors(page)[s])) }
    }
}
