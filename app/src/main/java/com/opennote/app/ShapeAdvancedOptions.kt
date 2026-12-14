package com.opennote.app

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp

fun ShapeStyle.effectiveHead(kind: ShapeKind, start: Boolean): LineHead {
    val head=if(start) startHead else endHead
    return if(head != LineHead.DEFAULT) head else if(!start && kind in setOf(ShapeKind.ARROW,ShapeKind.VECTOR)) LineHead.ARROW else LineHead.NONE
}
fun ShapeStyle.withHead(start: Boolean, head: LineHead): ShapeStyle = if(start) copy(startHead=head) else copy(endHead=head)
fun ShapeStyle.swappedHeads(kind: ShapeKind): ShapeStyle = copy(startHead=effectiveHead(kind,false),endHead=effectiveHead(kind,true))

/** Shared by the anchored panel and the selected object's quick menu. */
@Composable
fun ShapeHeadButton(start: Boolean, kind: ShapeKind, style: ShapeStyle, onChange: (ShapeStyle)->Unit) {
    var open by remember { mutableStateOf(false) }
    val head=style.effectiveHead(kind,start)
    val label=if(start) "Start head" else "End head"
    val tint=MaterialTheme.colorScheme.onSurface
    Box {
        IconButton(onClick={open=true},modifier=Modifier.size(40.dp).semantics { contentDescription="$label: ${head.label}" }) {
            LineHeadGlyph(head,start,tint)
        }
        DropdownMenu(open,{open=false}) {
            Text(label,Modifier.padding(horizontal=16.dp),style=MaterialTheme.typography.labelMedium)
            LineHead.entries.filter { it != LineHead.DEFAULT }.forEach { candidate ->
                DropdownMenuItem(leadingIcon={LineHeadGlyph(candidate,start,tint)},text={Text(candidate.label)},
                    trailingIcon={if(candidate==head) AppGlyph(AppIcon.CHECK)},
                    onClick={onChange(style.withHead(start,candidate));open=false})
            }
        }
    }
}

@Composable
fun ShapeLineHeadControls(kind: ShapeKind, style: ShapeStyle, onChange: (ShapeStyle)->Unit) {
    if(!kind.hasLineHeads) return
    Row(Modifier.fillMaxWidth().height(44.dp),verticalAlignment=Alignment.CenterVertically) {
        Text("Start / End",Modifier.weight(1f),style=MaterialTheme.typography.labelLarge)
        ShapeHeadButton(true,kind,style,onChange)
        IconButton(onClick={onChange(style.swappedHeads(kind))},modifier=Modifier.size(32.dp)) {
            AppGlyph(AppIcon.FLIP_HORIZONTAL,description="Swap start and end")
        }
        ShapeHeadButton(false,kind,style,onChange)
    }
}

@Composable
fun LineHeadGlyph(head: LineHead, start: Boolean, color: Color) {
    Canvas(Modifier.size(28.dp,20.dp)) {
        val a=Offset(size.width*0.12f,size.height/2);val b=Offset(size.width*0.88f,size.height/2)
        val tip=if(start) a else b;val other=if(start) b else a
        drawLine(color,a,b,1.8.dp.toPx(),StrokeCap.Round)
        if(head==LineHead.NONE || head==LineHead.DEFAULT) drawCircle(color,2.dp.toPx(),tip)
        else {
            val outline=lineHeadOutline(head,InkPoint(tip.x,tip.y),InkPoint(other.x,other.y),1.8.dp.toPx())
            val path=Path().apply { outline.forEachIndexed { i,p -> if(i==0) moveTo(p.x,p.y) else lineTo(p.x,p.y) } }
            if(head!=LineHead.ARROW) drawPath(path,color)
            drawPath(path,color,style=Stroke(1.8.dp.toPx(),cap=StrokeCap.Round))
        }
    }
}
