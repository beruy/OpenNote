package com.opennote.app

import android.app.Application
import android.content.Context
import android.content.SharedPreferences
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.lifecycle.ViewModelStore
import androidx.test.platform.app.InstrumentationRegistry
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import java.util.UUID
import kotlin.math.*
import org.junit.*
import org.junit.Assert.*

/** Temporary notebook files and preferences, with evidence retained only in the review app cache. */
class BrushShapesDeviceTest {
    @get:Rule val compose = createComposeRule()
    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private val store = ViewModelStore()
    private lateinit var notes: NoteViewModel
    private lateinit var directory: File
    private lateinit var application: TestApplication
    private val evidence get() = File(instrumentation.targetContext.cacheDir, "brush-shapes-evidence").apply { mkdirs() }

    @Before fun setup() {
        directory = Files.createTempDirectory(instrumentation.targetContext.cacheDir.toPath(), "brush-shapes-").toFile()
        application = TestApplication(instrumentation.targetContext, directory)
        instrumentation.runOnMainSync { notes = NoteViewModel(application); store.put("notes", notes) }
        compose.waitUntil(15000) { notes.ready }
        compose.runOnIdle {
            notes.createNotebook("Brush shapes test")
            notes.selectStylusOnly(false); notes.selectPalmRejection(false)
            notes.selectHoldToShape(true); notes.selectAutoShapes(false)
            notes.selectAutoEditPenShape(true); notes.selectCircleToLasso(false)
        }
    }
    @After fun cleanup() {
        compose.waitUntil(15000) { !notes.operationBusy && !notes.status.startsWith("Saving") }
        instrumentation.runOnMainSync { store.clear() }
        application.clearPreferences(); directory.deleteRecursively()
    }
    private fun showCanvas(style: PenStyle) {
        compose.runOnIdle {
            notes.selectPenStyle(style); notes.selectStabilization(0)
            notes.selectPenColor(0xFF2456D9.toInt())
        }
        compose.setContent { MaterialTheme {
            NoteCanvas(notes, EditorTool.PEN, false, 6f, {}, Modifier.fillMaxSize().testTag("brush paper"))
        } }
    }
    private fun screen(point: InkPoint): Offset {
        val view = notes.viewportState.value
        val p = view.toScreen(InkPoint(point.x * view.pageSize.width, point.y * view.pageSize.height))
        return Offset(p.x, p.y)
    }
    private fun draw(points: List<InkPoint>, held: Boolean) {
        compose.onNodeWithTag("brush paper").performTouchInput {
            down(screen(points.first())); points.drop(1).forEach { moveTo(screen(it), 16) }
        }
        if (held) { Thread.sleep(1100); compose.mainClock.advanceTimeBy(1200) }
        compose.onNodeWithTag("brush paper").performTouchInput { up() }
        compose.waitForIdle()
    }
    private fun render(ink: Ink): Bitmap {
        val bytes = ByteArrayOutputStream().also { NoteFiles.exportPng(NoteDocument(strokes = listOf(ink)), it) }.toByteArray()
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
    }
    private fun assertTexture(ink: Ink, name: String) {
        val actual = render(ink)
        val plain = render(ink.copy(tool = InkTool.SHAPE))
        try {
            var changed = 0
            for (y in 0 until actual.height step 3) for (x in 0 until actual.width step 3)
                if (actual.getPixel(x,y) != plain.getPixel(x,y)) changed++
            assertTrue("Brush texture was flattened for ${ink.penStyle}", changed > 100)
            File(evidence, "$name.png").outputStream().use { actual.compress(Bitmap.CompressFormat.PNG, 100, it) }
        } finally { actual.recycle(); plain.recycle() }
    }
    private fun exportAndRenderPdf(document: NoteDocument, name: String) {
        val file = File(evidence, "$name.pdf")
        file.outputStream().use { NoteFiles.exportPdf(Notebook(listOf(document)), it) }
        PdfRenderer(ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)).use { renderer ->
            assertEquals(1, renderer.pageCount)
            renderer.openPage(0).use { page ->
                val bitmap = Bitmap.createBitmap(800, (800f * page.height / page.width).roundToInt(), Bitmap.Config.ARGB_8888)
                try {
                    bitmap.eraseColor(android.graphics.Color.WHITE)
                    page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                    var colored = 0
                    for (y in 0 until bitmap.height step 2) for (x in 0 until bitmap.width step 2) {
                        val pixel = bitmap.getPixel(x,y)
                        if (android.graphics.Color.blue(pixel) > android.graphics.Color.red(pixel) + 15) colored++
                    }
                    assertTrue("Export lost the blue brush geometry", colored > 100)
                    File(evidence, "$name-pdf.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
                } finally { bitmap.recycle() }
            }
        }
    }
    private fun exercise(style: PenStyle) {
        showCanvas(style)
        val page = notes.document.pageSize
        fun point(x: Float,y: Float) = page.control(InkPoint(x,y))
        val corners = listOf(point(220f,450f), point(520f,450f), point(520f,700f), point(220f,700f), point(220f,450f))
        val rectangle = corners.zipWithNext { a,b -> List(21) { i -> InkPoint(a.x+(b.x-a.x)*i/20,a.y+(b.y-a.y)*i/20) } }.flatten()
        draw(rectangle, held = true)
        lateinit var original: Ink
        compose.runOnIdle {
            original = notes.document.strokes.single()
            assertEquals(InkTool.PEN, original.tool); assertEquals(style, original.penStyle)
            assertEquals(ShapeKind.RECTANGLE, original.shape!!.kind)
            assertEquals(setOf(0), notes.selection)
        }
        compose.onNodeWithContentDescription("Border color").assertExists()
        val handle = original.shape!!.handles(original.width,page).single { it.index == 2 }
        compose.onNodeWithTag("brush paper").performTouchInput {
            down(screen(handle.point)); moveTo(screen(point(580f,780f)),250); up()
        }
        lateinit var resized: Ink
        lateinit var resizedDocument: NoteDocument
        compose.runOnIdle {
            resized = notes.document.strokes.single(); resizedDocument = notes.document
            assertNotEquals(original.shape, resized.shape)
            assertEquals(InkTool.PEN, resized.tool); assertEquals(style, resized.penStyle)
            assertTrue(resized.points.size > 20)
        }
        assertTexture(resized, "${style.name.lowercase()}-resized")
        exportAndRenderPdf(resizedDocument, "${style.name.lowercase()}-resized")
        compose.runOnIdle {
            notes.undo(); assertEquals(original, notes.document.strokes.single())
            notes.select(emptySet()); notes.selectAutoShapes(true)
        }
        val circle = List(101) { i ->
            val a = 2 * PI * i / 100
            point(760f+110f*cos(a).toFloat(),650f+110f*sin(a).toFloat())
        }
        draw(circle, held = false)
        lateinit var result: Ink
        lateinit var document: NoteDocument
        compose.runOnIdle {
            assertEquals(2,notes.document.strokes.size)
            result = notes.document.strokes.last(); document = notes.document
            assertEquals(InkTool.PEN,result.tool); assertEquals(style,result.penStyle)
            assertEquals(ShapeKind.ELLIPSE,result.shape!!.kind)
        }
        assertTexture(result, "${style.name.lowercase()}-circle")
        exportAndRenderPdf(document, "${style.name.lowercase()}-shapes")
    }

    @Test fun watercolorHoldAutoResizeUndoAndPdfKeepTheTexture() = exercise(PenStyle.WATERCOLOR)
    @Test fun comicsHoldAutoResizeUndoAndPdfKeepTheTexture() = exercise(PenStyle.COMICS)
    @Test fun dotsHoldAutoResizeUndoAndPdfKeepTheTexture() = exercise(PenStyle.DOTS)

    @Test fun brushPanelExposesSharedRecognitionSettingsWithoutScribbleErase() {
        compose.runOnIdle { notes.selectPenStyle(PenStyle.WATERCOLOR) }
        compose.setContent { MaterialTheme { PenPanel(notes, emptyList(), {}, {}) } }
        compose.onNodeWithContentDescription("Hold to draw shape").performScrollTo().assertIsDisplayed().performClick()
        compose.onNodeWithContentDescription("Auto shapes while writing").performScrollTo().assertIsDisplayed().performClick()
        compose.onNodeWithContentDescription("Scribble to erase").assertDoesNotExist()
        compose.runOnIdle {
            assertFalse(notes.holdToShape); assertTrue(notes.autoShapes)
            notes.selectPenStyle(PenStyle.BALL)
            assertFalse(notes.holdToShape); assertTrue(notes.autoShapes)
        }
        compose.onNodeWithContentDescription("Hold to draw shape").performScrollTo().assertIsOff()
        compose.onNodeWithContentDescription("Auto shapes while writing").performScrollTo().assertIsOn()
    }

    @Test fun zoomWritingHoldKeepsBrushCornersWhenStabilizationIsEnabled() {
        compose.runOnIdle {
            notes.selectPenStyle(PenStyle.COMICS); notes.selectStabilization(5)
            notes.selectAutoShapes(true)
        }
        compose.setContent { MaterialTheme { ZoomWritingPanel(notes, EditorTool.PEN) } }
        val area = compose.onNodeWithTag("zoom writing canvas")
        area.performTouchInput {
            val corners = listOf(Offset(width*.2f,height*.25f),Offset(width*.65f,height*.25f),
                Offset(width*.65f,height*.75f),Offset(width*.2f,height*.75f),Offset(width*.2f,height*.25f))
            down(corners.first())
            corners.zipWithNext().forEach { (a,b) -> repeat(20) { i -> moveTo(a+(b-a)*((i+1)/20f),16) } }
        }
        Thread.sleep(1100); compose.mainClock.advanceTimeBy(1200)
        area.performTouchInput { up() }
        compose.runOnIdle {
            val ink = notes.document.strokes.single()
            assertEquals(InkTool.PEN,ink.tool); assertEquals(PenStyle.COMICS,ink.penStyle)
            assertEquals(ShapeKind.RECTANGLE,ink.shape!!.kind)
            val outline = ink.shape.outline(ink.width,notes.document.pageSize)
            assertTrue(outline.all { vertex -> ink.points.any { it.x==vertex.x && it.y==vertex.y } })
        }
    }

    @Test fun sparseBrushShapeCornersStaySharpAndContoursAreNeverBridged() {
        val page = PageSize(1000f,1000f)
        val view = PageViewport(800f,800f,zoom=1f/.96f,pageSize=page)
        fun render(ink: Ink): Bitmap {
            val bitmap = Bitmap.createBitmap(800,800,Bitmap.Config.ARGB_8888)
            CanvasDrawScope().draw(Density(1f),LayoutDirection.Ltr,Canvas(android.graphics.Canvas(bitmap)),Size(800f,800f)) {
                drawPageInk(ink,view)
            }
            return bitmap
        }
        val spec = ShapeSpec(ShapeKind.RECTANGLE,listOf(InkPoint(.2f,.3f),InkPoint(.7f,.7f)))
        val ink = Ink(spec.outline(20f,page),0xFF2456D9.toInt(),20f,shape=spec,penStyle=PenStyle.COMICS)
        val sharp = render(ink); val rounded = render(ink.copy(shape=null))
        try {
            assertTrue(sharp.getPixel(560,240) ushr 24 > 0)
            assertEquals(0,rounded.getPixel(560,240) ushr 24)
        } finally { sharp.recycle(); rounded.recycle() }
        val reciprocal = ShapeSpec(ShapeKind.RECIPROCAL,listOf(InkPoint(.2f,.2f),InkPoint(.8f,.8f)))
        val separated = render(ink.withShapeOutline(reciprocal,page))
        try { assertEquals(0,separated.getPixel(400,400) ushr 24) } finally { separated.recycle() }
    }

    private class TestApplication(context: Context, private val directory: File): Application() {
        private val prefix = "brush-shapes-${UUID.randomUUID()}-"
        private val names = mutableSetOf<String>()
        init { attachBaseContext(context) }
        override fun getFilesDir() = directory
        override fun getSharedPreferences(name: String, mode: Int): SharedPreferences {
            names += prefix+name; return baseContext.getSharedPreferences(prefix+name,mode)
        }
        fun clearPreferences() { names.forEach(baseContext::deleteSharedPreferences) }
    }
}
