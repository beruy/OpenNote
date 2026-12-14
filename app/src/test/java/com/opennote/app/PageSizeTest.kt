package com.opennote.app

import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import org.junit.Assert.*
import org.junit.Test

class PageSizeTest {
    private val landscape = PageSize().landscape()
    private fun reload(note: NoteDocument): NoteDocument {
        val bytes = ByteArrayOutputStream().also { NoteCodec.write(note,it) }.toByteArray()
        return NoteCodec.read(bytes.inputStream())
    }
    @Test fun geometryPersistsAndLegacyVersionTenUsesOriginalPortraitPage() {
        val note = NoteDocument(pageSize = PageSize.millimeters(300f,200f))
        assertEquals(note,reload(note))
        val bytes = ByteArrayOutputStream()
        DataOutputStream(bytes).apply {
            writeInt(0x4F4E4F54);writeInt(10);writeInt(123);writeFloat(3f)
            writeInt(DEFAULT_HIGHLIGHTER_COLOR);writeByte(0);writeBoolean(false)
            writeInt(-1);writeInt(0xFFC9D6EA.toInt());writeFloat(1f)
            repeat(4) { writeInt(0) }
        }
        assertEquals(PageSize(),NoteCodec.read(bytes.toByteArray().inputStream()).pageSize)
    }
    @Test fun landscapeViewportHasUniformScaleAndAccurateHitCoordinates() {
        val view = PageViewport(1600f,1000f,pageSize = landscape)
        val point = InkPoint(0.8f,0.6f)
        val screen = view.toScreen(InkPoint(point.x*landscape.width,point.y*landscape.height))
        val roundTrip = view.normalized(screen)
        assertEquals(point.x,roundTrip.x,0.00001f);assertEquals(point.y,roundTrip.y,0.00001f)
        assertTrue(view.contains(screen));assertFalse(view.contains(InkPoint(-1f,-1f)))
        val center = InkPoint(800f,500f)
        val zoomed = view.transform(center,center,2f)
        assertEquals(view.toPage(center).x,zoomed.toPage(center).x,0.0001f)
        assertEquals(landscape,zoomed.resized(1000f,1600f).pageSize)
    }
    @Test fun resizingPreservesShapesMediaLocksAndBothHistoriesWithoutStretching() {
        val spec = ShapeSpec(ShapeKind.ELLIPSE,listOf(InkPoint(0.2f,0.2f),InkPoint(0.6f,0.5f)),0.3f)
        val shape = Ink(spec.outline(3f),123,3f,InkTool.SHAPE,shape = spec)
        val image = Ink(listOf(InkPoint(0.1f,0.1f),InkPoint(0.8f,0.1f),InkPoint(0.8f,0.8f),InkPoint(0.1f,0.8f)),
            0,1f,InkTool.IMAGE,image = "cG5n",locked = true,isBackground = true)
        val original = NoteDocument().add(image).add(shape).add(shape.copy(color = 5)).undoLast()
        val resized = original.withPageSize(landscape)
        assertEquals(resized,reload(resized))
        assertTrue(resized.strokes.first().isBackground)
        assertEquals(resized.strokes,reload(resized).redoLast().undoLast().strokes)
        val moved = resized.strokes[1]
        moved.points.zip(moved.shape!!.outline(moved.width,landscape)).forEach { (a,b) ->
            assertEquals(a.x,b.x,0.00001f);assertEquals(a.y,b.y,0.00001f)
        }
        val scale = minOf(landscape.width/PageSize().width,landscape.height/PageSize().height)
        assertEquals(shape.width*scale,moved.width,0.00001f)
        assertEquals(landscape,Notebook(listOf(resized)).insertPage(0).page.pageSize)
    }
    @Test fun landscapeCircleRecognitionAndHandleEditingUsePhysicalPageUnits() {
        val center = InkPoint(700f,500f)
        val circle = (0..72).map { index ->
            val angle = index*Math.PI/36
            InkPoint((center.x+150*kotlin.math.cos(angle).toFloat())/landscape.width,
                (center.y+150*kotlin.math.sin(angle).toFloat())/landscape.height)
        }
        val spec = recognizeShapeSpec(circle,pageSize = landscape)!!
        val dx = kotlin.math.abs(spec.controls[1].x-spec.controls[0].x)*landscape.width
        val dy = kotlin.math.abs(spec.controls[1].y-spec.controls[0].y)*landscape.height
        assertEquals(dx,dy,0.01f)
        val moved = spec.moveHandle(1,InkPoint(0.9f,0.8f),3f,landscape)
        assertTrue(moved.outline(3f,landscape).all { it.x in 0f..1f && it.y in 0f..1f })
    }
    @Test fun landscapeRotationEraserAndRulerUseTheSameGeometry() {
        val line = Ink(listOf(InkPoint(0.2f,0.5f),InkPoint(0.8f,0.5f)),123,3f)
        val fragments = line.eraseSegment(InkPoint(700f,400f),InkPoint(700f,600f),20f,landscape)
        assertEquals(2,fragments.size)
        val note = NoteDocument(pageSize = landscape).add(line)
        val rotated = note.rotateObjects(setOf(0),90f)
        assertNotEquals(note,rotated)
        assertEquals(note.strokes,rotated.undoLast().strokes)
        val guided = projectToRuler(InkPoint(0.8f,0.3f),45f,0.5f,landscape)
        assertEquals((guided.x-0.5f)*landscape.width,(guided.y-0.5f)*landscape.height,0.001f)
    }
    @Test fun exportDimensionsAndSizeValidationAreBounded() {
        assertEquals(1600 to 2262,rasterDimensions(PageSize()))
        assertEquals(2262 to 1600,rasterDimensions(landscape))
        assertEquals(2262 to 2262,rasterDimensions(PageSize(1000f,1000f)))
        assertThrows(IllegalArgumentException::class.java) { PageSize(Float.NaN,1000f) }
        assertThrows(IllegalArgumentException::class.java) { PageSize.millimeters(0f,210f) }
        assertThrows(IllegalArgumentException::class.java) { rasterDimensions(PageSize(),10000) }
    }
}
