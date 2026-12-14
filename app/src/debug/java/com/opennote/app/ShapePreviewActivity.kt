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
import androidx.compose.ui.unit.dp

/** Disposable visual checks use real shape rendering without accessing personal notebooks. */
class ShapePreviewActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val demo = intent.getStringExtra("demo") ?: "new"
        setContent { MaterialTheme { Preview(demo) } }
    }
}

@Composable
private fun Preview(demo: String) {
    var open by remember { mutableStateOf(false) }
    var kind by remember { mutableStateOf(ShapeKind.OPEN_ARC) }
    var style by remember { mutableStateOf(ShapeStyle()) }
    var detail by remember { mutableFloatStateOf(0.25f) }
    var corners by remember { mutableIntStateOf(5) }
    var rotation by remember { mutableFloatStateOf(0f) }
    if (open) ShapePanel(kind, style, null, detail, corners, rotation, { open = false }, { k,s,d,c,r ->
        kind=k;style=s;detail=d;corners=c;rotation=r;open=false
    })
    val controls = listOf(InkPoint(0.2f,0.2f),InkPoint(0.8f,0.75f))
    val examples: List<Pair<String,ShapeSpec>> = when (demo) {
        "heads" -> LineHead.entries.filter { it != LineHead.DEFAULT }.map {
            it.label to ShapeSpec(ShapeKind.LINE,controls,startHead=it,endHead=it,squareCaps=true)
        }
        "3d" -> listOf(ShapeKind.PRISM,ShapeKind.HEMISPHERE,ShapeKind.CUBE).flatMap { k ->
            listOf(true,false).map { show -> "${k.label}: ${if(show) "3D" else "outline"}" to ShapeSpec(k,controls,show3dLines=show) }
        }
        else -> ShapeKind.entries.drop(ShapeKind.ARC.ordinal).map { k ->
            k.label to shapeSpecFromFrame(k,controls,corners=if(k==ShapeKind.REGULAR_POLYGON) 12 else 5)
        }
    }
    Column(Modifier.fillMaxSize().background(Color(0xFFF4F6FA)).padding(12.dp)) {
        Text("Shape preview: disposable data",style=MaterialTheme.typography.titleLarge)
        TextButton(onClick={open=true}) { Text("Open shape panel") }
        Text("Draft: ${kind.label}, ${corners} corners, ${(detail*360).toInt()} degrees")
        examples.chunked(3).forEach { row ->
            Row(Modifier.fillMaxWidth().weight(1f)) {
                row.forEach { (label,spec) ->
                    Column(Modifier.weight(1f).padding(6.dp)) {
                        Text(label)
                        Canvas(Modifier.fillMaxWidth().weight(1f).background(Color.White)) {
                            val view=PageViewport(size.width,size.height,pageSize=PageSize(1000f,1000f))
                            val shape=Ink(spec.outline(6f,view.pageSize),0xFF2456D9.toInt(),6f,InkTool.SHAPE,spec)
                            drawPageInk(shape,view)
                        }
                    }
                }
                repeat(3-row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}
