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

class ThreeDimensionalLinesDeviceTest {
    @get:Rule val compose=createComposeRule()
    private val page=PageSize(900f,1200f)
    private val kinds=listOf(ShapeKind.SPHERE,ShapeKind.CONE,ShapeKind.CYLINDER,ShapeKind.CUBE,ShapeKind.PYRAMID,ShapeKind.PRISM,ShapeKind.HEMISPHERE)
    private fun inks(show: Boolean)=kinds.mapIndexed { i,kind ->
        val x=i%3/3f;val y=i/3/3f
        val spec=ShapeSpec(kind,listOf(InkPoint(x+.05f,y+.04f),InkPoint(x+.28f,y+.28f)),show3dLines=show)
        Ink(spec.outline(5f,page),0xFFCC1414.toInt(),5f,InkTool.SHAPE,spec)
    }
    private fun compare(on: Bitmap,off: Bitmap) {
        for(i in kinds.indices) {
            var changed=0;var retained=0
            for(y in (i/3)*on.height/3 until (i/3+1)*on.height/3)
                for(x in (i%3)*on.width/3 until (i%3+1)*on.width/3) {
                    if(on.getPixel(x,y)!=off.getPixel(x,y)) changed++
                    if(android.graphics.Color.green(off.getPixel(x,y))<100) retained++
                }
            assertTrue("No rear lines in ${kinds[i]}",changed>30)
            assertTrue("Visible edges lost in ${kinds[i]}",retained>100)
        }
    }
    @Test fun hardwareCanvasDrawsRearLinesAndToggleKeepsTheFrontEdges() {
        var show by mutableStateOf(true)
        compose.setContent { Canvas(Modifier.fillMaxWidth().aspectRatio(.75f).testTag("3d-matrix")) {
            drawRect(Color.White)
            inks(show).forEach { drawPageInk(it,PageViewport(size.width,size.height,pageSize=page,edgeToEdge=true)) }
        } }
        val on=compose.onNodeWithTag("3d-matrix").captureToImage().asAndroidBitmap()
        compose.runOnIdle { show=false }
        val off=compose.onNodeWithTag("3d-matrix").captureToImage().asAndroidBitmap()
        try {
            compare(on,off)
            File(InstrumentationRegistry.getInstrumentation().targetContext.cacheDir,"3d-lines-preview.png").outputStream().use {
                on.compress(Bitmap.CompressFormat.PNG,100,it)
            }
        } finally {on.recycle();off.recycle()}
    }
    @Test fun pngExportIncludesDashedRearLinesForEverySolid() {
        fun image(show: Boolean): Bitmap {
            val bytes=ByteArrayOutputStream().also {NoteFiles.exportPng(NoteDocument(strokes=inks(show),pageSize=page),it)}.toByteArray()
            return BitmapFactory.decodeByteArray(bytes,0,bytes.size)
        }
        val on=image(true);val off=image(false)
        try {compare(on,off)} finally {on.recycle();off.recycle()}
    }
}
