package com.opennote.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

/** Real panel and head pickers, in-memory document: never opens or modifies personal notes. */
class ShapeInteractionPreviewActivity: ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {MaterialTheme {InteractionPreview()}}
    }
}

@Composable
private fun InteractionPreview() {
    var document by remember {mutableStateOf(run {
        val spec=ShapeSpec(ShapeKind.ARROW,listOf(InkPoint(0.2f,0.3f),InkPoint(0.8f,0.6f)))
        NoteDocument(strokes=listOf(Ink(spec.outline(4f),0xFF2456D9.toInt(),4f,InkTool.SHAPE,spec)),undo=emptyList())
    })}
    var open by remember {mutableStateOf(false)}
    var anchor by remember {mutableStateOf<IntRect?>(null)}
    val ink=document.strokes.single();val spec=ink.shape!!;val style=ShapeStyle.from(ink)
    if(open) ShapePanel(spec.kind,style,spec,spec.detail,spec.corners,spec.rotation,{open=false},{kind,next,detail,corners,rotation ->
        val box=listOf(InkPoint(0.2f,0.3f),InkPoint(0.8f,0.6f))
        val updated=if(kind==spec.kind && kind.editsPoints) spec else shapeSpecFromFrame(kind,box,rotation,detail,corners)
        document=document.replace(mapOf(0 to next.apply(ink.copy(shape=updated))))
        open=false
    },anchor=anchor)
    Surface(Modifier.fillMaxSize()) {
        Column(Modifier.statusBarsPadding()) {
            Text("Shape interaction preview: disposable data")
            Row(Modifier.fillMaxWidth().height(54.dp),horizontalArrangement=Arrangement.End) {
                TextButton(onClick={open=true}) {Text("Open shape panel")}
            }
            Row(Modifier.height(48.dp).onGloballyPositioned {
                val b=it.boundsInWindow();anchor=IntRect(b.left.roundToInt(),b.top.roundToInt(),b.right.roundToInt(),b.bottom.roundToInt())
            }) {
                ShapeHeadButton(true,spec.kind,style) {document=document.replace(mapOf(0 to it.apply(ink)))}
                ShapeHeadButton(false,spec.kind,style) {document=document.replace(mapOf(0 to it.apply(ink)))}
                TextButton(onClick={document=document.undoLast()},enabled=document.undo.isNotEmpty()) {Text("Undo")}
            }
            Text("Undo steps: ${document.undo.size}; ${spec.kind.label}; ${style.effectiveHead(spec.kind,true).label} / ${style.effectiveHead(spec.kind,false).label}")
            Canvas(Modifier.fillMaxWidth().weight(1f).background(Color(0xFFF1F3F6))) {
                drawPageInk(ink,PageViewport(size.width,size.height,pageSize=document.pageSize))
            }
        }
    }
}
