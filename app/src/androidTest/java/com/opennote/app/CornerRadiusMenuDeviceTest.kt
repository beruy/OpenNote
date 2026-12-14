package com.opennote.app

import android.app.Application
import android.content.Context
import android.content.SharedPreferences
import android.graphics.Rect
import android.view.inspector.WindowInspector
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.unit.dp
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.lifecycle.ViewModelStore
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.nio.file.Files
import java.util.UUID
import org.junit.*
import org.junit.Assert.*

@SdkSuppress(minSdkVersion = 29)
class CornerRadiusMenuDeviceTest {
    @get:Rule val compose = createComposeRule()
    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private val store = ViewModelStore()
    private lateinit var notes: NoteViewModel
    private lateinit var app: IsolatedApplication
    private lateinit var directory: File

    @Before fun setup() {
        directory = Files.createTempDirectory(instrumentation.targetContext.cacheDir.toPath(), "corner-menu-").toFile()
        app = IsolatedApplication(instrumentation.targetContext, directory)
        instrumentation.runOnMainSync { notes = NoteViewModel(app); store.put("notes", notes) }
        compose.waitUntil(15000) { notes.ready }
        compose.runOnIdle { notes.createNotebook("Corner menu test") }
    }
    @After fun close() {
        compose.waitUntil(15000) { !notes.operationBusy && !notes.status.startsWith("Saving") }
        instrumentation.runOnMainSync { store.clear() }
        app.cleanPreferences(); directory.deleteRecursively()
    }
    private fun popupBounds(): Rect {
        var result: Rect? = null
        instrumentation.runOnMainSync {
            val popup = WindowInspector.getGlobalWindowViews().single { it.isShown && it.javaClass.name.contains("Popup") }
            val at = IntArray(2); popup.getLocationOnScreen(at)
            result = Rect(at[0], at[1], at[0] + popup.width, at[1] + popup.height)
        }
        return requireNotNull(result)
    }
    private fun verifyStable(kind: ShapeKind, rotation: Float) {
        compose.runOnIdle {
            val spec = ShapeSpec(kind, listOf(InkPoint(.25f,.45f), InkPoint(.6f,.7f)), rotation)
            notes.add(Ink(spec.outline(8f), 0xFF2456D9.toInt(), 8f, InkTool.SHAPE, spec))
            notes.select(setOf(0))
        }
        compose.setContent { MaterialTheme { BoxWithConstraints(Modifier.fillMaxSize()) {
            ShapeQuickMenu(notes, 0, PageViewport(constraints.maxWidth.toFloat(), constraints.maxHeight.toFloat()), {}, {})
        } } }
        val anchor = compose.onNodeWithContentDescription("Corner radius").fetchSemanticsNode().boundsInRoot
        compose.onNodeWithContentDescription("Corner radius").performClick()
        compose.waitForIdle()
        val popup = popupBounds()
        for (value in listOf(.01f,.38f,.46f,.99f,1f,0f)) {
            compose.onNodeWithContentDescription("Corner radius value").performSemanticsAction(SemanticsActions.SetProgress) { it(value * 100f) }
            compose.waitForIdle()
            assertEquals("Popup moved at radius $value", popup, popupBounds())
            assertEquals("Shape menu moved at radius $value", anchor,
                compose.onNodeWithContentDescription("Corner radius").fetchSemanticsNode().boundsInRoot)
            compose.runOnIdle { assertEquals(value, notes.document.strokes.single().shape!!.rounding, .001f) }
        }
        compose.onNodeWithContentDescription("Increase").performClick()
        compose.waitForIdle(); assertEquals(popup, popupBounds())
        compose.onNodeWithContentDescription("Decrease").performClick()
        compose.waitForIdle(); assertEquals(popup, popupBounds())
    }
    @Test fun rotatedStarMenuDoesNotMoveWhileRoundingChanges() = verifyStable(ShapeKind.STAR, .65f)
    @Test fun triangleMenuDoesNotMoveWhileRoundingChanges() = verifyStable(ShapeKind.TRIANGLE, 0f)
    @Test fun threeDimensionalLinesSwitchAppliesToSelectedSphereAndCanBeUndone() {
        val spec=ShapeSpec(ShapeKind.SPHERE,listOf(InkPoint(.25f,.3f),InkPoint(.75f,.7f)))
        compose.runOnIdle {
            notes.add(Ink(spec.outline(5f),0xFFCC1414.toInt(),5f,InkTool.SHAPE,spec))
            notes.select(setOf(0))
        }
        compose.setContent { MaterialTheme {
            ShapePanel(spec.kind,ShapeStyle.from(notes.document.strokes[0]),spec,spec.detail,spec.corners,0f,{},
                { _,style,_,_,_ -> notes.replaceShape(0,style.apply(notes.document.strokes[0],notes.document.pageSize)) })
        } }
        compose.onNodeWithContentDescription("Show 3D lines").performScrollTo().assertIsOn().performClick()
        compose.onNodeWithText("Apply").performClick()
        compose.runOnIdle {
            assertFalse(notes.document.strokes[0].shape!!.show3dLines)
            assertTrue(notes.document.strokes[0].shape!!.threeDimensionalContours().none {it.hidden})
            notes.undo()
            assertTrue(notes.document.strokes[0].shape!!.show3dLines)
        }
    }
    @Test fun rotationGestureKeepsSphereFrameWithTheLiveShape() {
        val page=notes.document.pageSize
        val spec=ShapeSpec(ShapeKind.SPHERE,listOf(InkPoint(.3f,.3f),InkPoint(.65f,.6f)),rotation=.4f)
        compose.runOnIdle {
            notes.add(Ink(spec.outline(5f,page),0xFF853AC7.toInt(),5f,InkTool.SHAPE,spec))
            notes.select(setOf(0))
        }
        compose.setContent { MaterialTheme { NoteCanvas(notes,EditorTool.LASSO,false,4f,{},Modifier.fillMaxSize()) } }
        val bounds=compose.onRoot().fetchSemanticsNode().boundsInRoot
        val view=PageViewport(bounds.width,bounds.height,pageSize=page)
        val density=instrumentation.targetContext.resources.displayMetrics.density
        val knob=spec.rotationKnob(page,34f*density/view.scale).second
        val start=view.toScreen(InkPoint(knob.x*page.width,knob.y*page.height))
        val pivot=selectionRotationCenter(notes.document.strokes,setOf(0))!!
        val center=view.toScreen(InkPoint(pivot.x*page.width,pivot.y*page.height))
        val dx=start.x-center.x;val dy=start.y-center.y
        val c=kotlin.math.cos(Math.PI/4).toFloat();val s=kotlin.math.sin(Math.PI/4).toFloat()
        val end=androidx.compose.ui.geometry.Offset(center.x+dx*c-dy*s,center.y+dx*s+dy*c)
        val before=notes.document
        compose.onRoot().performTouchInput {down(androidx.compose.ui.geometry.Offset(start.x,start.y));moveTo(end,300)}
        val expected=before.rotateObjects(setOf(0),45f).strokes[0].shape!!
        val image=compose.onRoot().captureToImage().asAndroidBitmap()
        try {
            expected.frameCorners(page).forEach {corner->
                val at=view.toScreen(InkPoint(corner.x*page.width,corner.y*page.height))
                var blue=0;val radius=(12*density).toInt()
                for(y in (at.y.toInt()-radius).coerceAtLeast(0)..(at.y.toInt()+radius).coerceAtMost(image.height-1))
                    for(x in (at.x.toInt()-radius).coerceAtLeast(0)..(at.x.toInt()+radius).coerceAtMost(image.width-1)) {
                        val pixel=image.getPixel(x,y)
                        if(android.graphics.Color.blue(pixel)>180 && android.graphics.Color.red(pixel)<100 && android.graphics.Color.green(pixel)<150) blue++
                    }
                assertTrue("Preview frame detached at $corner",blue>10)
            }
            java.io.File(instrumentation.targetContext.cacheDir,"rotation-frame-preview.png").outputStream().use {
                image.compress(android.graphics.Bitmap.CompressFormat.PNG,100,it)
            }
        } finally {image.recycle()}
        compose.runOnIdle {assertEquals(before,notes.document)}
        compose.onRoot().performTouchInput {up()}
        compose.runOnIdle {
            assertEquals(expected.rotation,notes.document.strokes[0].shape!!.rotation,.001f)
            notes.undo();assertEquals(before.strokes,notes.document.strokes)
        }
    }
    @Test fun compactRotationPanelAnchorsToItsButtonAndUsesEvenPresets() {
        val spec=ShapeSpec(ShapeKind.RECTANGLE,listOf(InkPoint(.3f,.3f),InkPoint(.6f,.6f)))
        compose.runOnIdle {notes.add(Ink(spec.outline(4f),0,4f,InkTool.SHAPE,spec));notes.select(setOf(0))}
        var open by mutableStateOf(false)
        var anchor by mutableStateOf<androidx.compose.ui.unit.IntRect?>(null)
        val recorder:(String,androidx.compose.ui.unit.IntRect)->Unit={_,bounds->anchor=bounds}
        compose.setContent {MaterialTheme {
            CompositionLocalProvider(LocalToolAnchorRecorder provides recorder,LocalToolPanelAnchor provides anchor) {
                Column(Modifier.fillMaxSize()) {
                    Spacer(Modifier.height(100.dp))
                    Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.Center) {
                        QuickText("Rotate",anchorName="Rotate selection") {open=true}
                    }
                }
                if(open) RotationDialog(notes) {open=false}
            }
        } }
        compose.onNodeWithText("Rotate").performClick()
        compose.onNodeWithText("Rotate selection").assertIsDisplayed()
        compose.waitForIdle()
        val popup=popupBounds();val density=instrumentation.targetContext.resources.displayMetrics.density
        assertTrue(popup.width()<=301*density)
        assertTrue(kotlin.math.abs(anchor!!.bottom+(8*density).toInt()-popup.top)<=2)
        assertTrue(kotlin.math.abs((anchor!!.left+anchor!!.right)/2-popup.centerX())<=2)
        val centers=listOf("-180°","-90°","0°","90°","180°").map {label->
            compose.onNode(hasText(label) and hasClickAction()).fetchSemanticsNode().boundsInRoot.center.x
        }
        val step=centers[1]-centers[0]
        centers.zipWithNext().forEach {(a,b)->assertEquals(step,b-a,2f)}
        val image=compose.onNode(isPopup()).captureToImage().asAndroidBitmap()
        try {java.io.File(instrumentation.targetContext.cacheDir,"compact-rotation-panel.png").outputStream().use {
            image.compress(android.graphics.Bitmap.CompressFormat.PNG,100,it)
        }} finally {image.recycle()}
        compose.onNode(hasText("90°") and hasClickAction()).performClick()
        compose.onNodeWithText("Apply").performClick()
        compose.runOnIdle {assertEquals((Math.PI/2).toFloat(),notes.document.strokes[0].shape!!.rotation,.001f)}
    }

    private class IsolatedApplication(private val context: Context, private val directory: File) : Application() {
        private val prefix = "corner-menu-${UUID.randomUUID()}-"
        private val names = mutableSetOf<String>()
        init { attachBaseContext(context) }
        override fun getFilesDir(): File = directory
        override fun getSharedPreferences(name: String, mode: Int): SharedPreferences {
            names += prefix + name; return context.getSharedPreferences(prefix + name, mode)
        }
        fun cleanPreferences() { names.forEach(context::deleteSharedPreferences) }
    }
}
