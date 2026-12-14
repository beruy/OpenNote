package com.opennote.app

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import java.io.ByteArrayOutputStream
import java.io.File
import org.junit.*
import org.junit.Assert.*

class ShapePatternRenderingDeviceTest {
    @get:Rule val compose = createComposeRule()
    private val page = PageSize(900f,1200f)
    private val styles = ShapeLineStyle.entries
    @Test fun filledThreeDimensionalShapesExportVisibleInteriorColors() {
        val kinds=ShapeKind.entries.filter {it.isThreeDimensional}
        val inks=kinds.mapIndexed { i,kind ->
            val x=(i%2)*.5f;val y=(i/2)*.25f
            val spec=ShapeSpec(kind,listOf(InkPoint(x+.07f,y+.035f),InkPoint(x+.43f,y+.215f)),rotation=.12f)
            ShapeStyle(border=0xFF2456D9.toInt(),fill=0x8039C86B.toInt()).apply(
                Ink(spec.outline(4f,page),0,4f,InkTool.SHAPE,spec),page)
        }
        val bytes=ByteArrayOutputStream().also {NoteFiles.exportPng(NoteDocument(strokes=inks,pageSize=page),it)}.toByteArray()
        val bitmap=BitmapFactory.decodeByteArray(bytes,0,bytes.size)
        try {
            kinds.forEachIndexed { i,kind ->
                var green=0
                for(y in (i/2)*bitmap.height/4 until (i/2+1)*bitmap.height/4)
                    for(x in (i%2)*bitmap.width/2 until (i%2+1)*bitmap.width/2) {
                        val p=bitmap.getPixel(x,y)
                        if(android.graphics.Color.green(p)>android.graphics.Color.red(p)+25 && android.graphics.Color.green(p)>android.graphics.Color.blue(p)+25) green++
                    }
                assertTrue("Missing solid fill for ${kind.label}",green>1000)
            }
            File(InstrumentationRegistry.getInstrumentation().targetContext.cacheDir,"geometry-solid-fills.png").outputStream().use {
                bitmap.compress(Bitmap.CompressFormat.PNG,100,it)
            }
        } finally {bitmap.recycle()}
    }
    private fun strokes(width: Float): List<Ink> = styles.flatMapIndexed { row, style ->
        listOf(ShapeKind.RECTANGLE,ShapeKind.ELLIPSE,ShapeKind.STAR).mapIndexed { col, kind ->
            val x = col / 3f; val y = row / 6f
            val spec = ShapeSpec(kind,listOf(InkPoint(x+.055f,y+.035f),InkPoint(x+.275f,y+.13f)),rounding=.5f)
            Ink(spec.outline(width,page),0xFF2456D9.toInt(),width,InkTool.SHAPE,spec,lineStyle=style)
        }
    }
    private fun verify(bitmap: Bitmap) {
        for (row in 0..5) for (col in 0..2) {
            var colored = 0
            for (y in row*bitmap.height/6 until (row+1)*bitmap.height/6)
                for (x in col*bitmap.width/3 until (col+1)*bitmap.width/3) {
                    val p = bitmap.getPixel(x,y)
                    if (android.graphics.Color.blue(p)>130 && android.graphics.Color.red(p)<100) colored++
                }
            assertTrue("Missing shape: ${styles[row]} column $col",colored>30)
        }
    }
    @Test fun hardwareCanvasKeepsThickDottedAndDashedShapesVisible() {
        var width by mutableFloatStateOf(4f)
        compose.setContent { Canvas(Modifier.fillMaxWidth().aspectRatio(.75f).testTag("pattern-matrix")) {
            drawRect(Color.White)
            val view = PageViewport(size.width,size.height,pageSize=page,edgeToEdge=true)
            strokes(width).forEach { drawPageInk(it,view) }
        } }
        for (value in listOf(4f,20f,40f)) {
            compose.runOnIdle { width=value }
            val bitmap=compose.onNodeWithTag("pattern-matrix").captureToImage().asAndroidBitmap()
            try {
                verify(bitmap)
                if(value==40f) File(InstrumentationRegistry.getInstrumentation().targetContext.cacheDir,"shape-pattern-matrix.png")
                    .outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG,100,it) }
            } finally { bitmap.recycle() }
        }
    }
    @Test fun exportedShapesKeepAllPatternsAtMaximumThickness() {
        val output=ByteArrayOutputStream().also { NoteFiles.exportPng(NoteDocument(strokes=strokes(40f),pageSize=page),it) }.toByteArray()
        val bitmap=BitmapFactory.decodeByteArray(output,0,output.size)
        try { verify(bitmap) } finally { bitmap.recycle() }
    }
    @Test fun overlappingDashCapsKeepTheChosenOpacity() {
        val inks = strokes(40f).map { it.copy(color=0x802456D9.toInt()) }
        val output=ByteArrayOutputStream().also { NoteFiles.exportPng(NoteDocument(strokes=inks,pageSize=page),it) }.toByteArray()
        val bitmap=BitmapFactory.decodeByteArray(output,0,output.size)
        try {
            var minRed=255
            for(y in 0 until bitmap.height) for(x in 0 until bitmap.width) minRed=minOf(minRed,android.graphics.Color.red(bitmap.getPixel(x,y)))
            assertTrue("Repeated caps darkened the stroke: $minRed",minRed>=140)
            assertTrue("No translucent stroke was rendered",minRed<160)
        } finally { bitmap.recycle() }
    }
}
