package com.opennote.app

import android.app.Application
import android.content.Context
import android.content.SharedPreferences
import android.graphics.Paint
import android.graphics.pdf.PdfDocument
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import android.view.FrameMetrics
import android.view.Window
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.lifecycle.ViewModelStore
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import java.io.File
import java.nio.file.Files
import java.util.UUID
import org.junit.*
import org.junit.Assert.*

class ContinuousZoomDeviceTest {
    @get:Rule val compose = createComposeRule()
    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private val models = ViewModelStore()
    private lateinit var directory: File
    private lateinit var app: TemporaryApplication
    private lateinit var notes: NoteViewModel
    private val areas = mutableStateMapOf<Int, CanvasDropArea>()
    private var level by mutableFloatStateOf(1f)
    private var tool by mutableStateOf(EditorTool.PEN)
    private var typedAt: InkPoint? = null
    private val paper = PageSize(1400f, 650f)

    @Before fun setup() {
        directory = Files.createTempDirectory(instrumentation.targetContext.cacheDir.toPath(), "continuous-zoom-").toFile()
        app = TemporaryApplication(instrumentation.targetContext, directory)
        instrumentation.runOnMainSync {
            ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED).forEach {
                it.window.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                it.requestedOrientation = android.content.pm.ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
            }
        }
    }

    @After fun cleanup() {
        if (::notes.isInitialized) {
            compose.waitUntil(15000) { !notes.status.startsWith("Saving") }
            instrumentation.runOnMainSync { models.clear() }
        }
        app.clearPreferences()
        directory.deleteRecursively()
    }

    private fun show(book: Notebook = Notebook(List(12) { NoteDocument(pageSize = paper) }), continuous: Boolean = true) {
        LibraryStore(File(directory, "library")).write(NotebookLibrary(
            listOf(NamedNotebook("zoom-test", "Continuous zoom test", book)), "zoom-test"))
        instrumentation.runOnMainSync {
            notes = NoteViewModel(app)
            models.put("notes", notes)
            notes.selectStylusOnly(false)
            notes.selectPalmRejection(false)
        }
        compose.setContent { MaterialTheme {
            if (notes.ready && !continuous) NoteCanvas(notes, tool, notes.stylusOnly, 3f, { level = it },
                Modifier.fillMaxSize().testTag("single zoom page"))
            else if (notes.ready) ContinuousPages(notes, Modifier.fillMaxSize(), readOnly = tool == EditorTool.HAND,
                onZoomChange = { level = it }) { index, modifier ->
                NoteCanvas(notes, tool, notes.stylusOnly, 3f, {}, modifier, pageIndex = index,
                    onDropAreaChanged = { if (it == null) areas.remove(index) else areas[index] = it },
                    onTextTap = { at, _ -> typedAt = at
                        notes.editText(null, "At zoom", 18f, 0xFF14284C.toInt(), at = at)
                    })
            }
        } }
        compose.waitUntil(15000) { notes.ready && (!continuous || areas.values.any { it.visible.width > 0f }) }
    }

    @Test fun denseHandwritingPinchFramesInContinuousView() = measureDensePinch(true, false)
    @Test fun annotatedPdfPinchFramesInSinglePageView() = measureDensePinch(false, true)

    private fun measureDensePinch(continuous: Boolean, pdf: Boolean) {
        val background = if (!pdf) emptyList() else {
            val file = File(directory, "pinch.pdf")
            val document = PdfDocument()
            try {
                val page = document.startPage(PdfDocument.PageInfo.Builder(400, 560, 1).create())
                val text = Paint().apply { textSize = 15f; color = 0xFF0A2347.toInt() }
                repeat(25) { row -> page.canvas.drawText("PDF annotation test · line $row", 20f, 24f + row * 20, text) }
                document.finishPage(page)
                file.outputStream().use(document::writeTo)
            } finally { document.close() }
            NoteFiles.pdf(app, Uri.fromFile(file), includePageLinks = false).page.strokes
        }
        val strokes = List(640) { index ->
            val x = .035f + index % 16 * .058f
            val y = .035f + index / 16 * .023f
            Ink(List(40) { sample -> InkPoint(x + sample * .0011f,
                y + kotlin.math.sin(sample * .4f) * .007f, .65f) }, 0xFF192F60.toInt(), 2f, InkTool.PEN)
        }
        val page = NoteDocument(strokes = background + strokes, undo = emptyList())
        show(Notebook(List(if (continuous) 3 else 1) { page }), continuous)
        val node = compose.onNodeWithTag(if (continuous) "continuous pages" else "single zoom page")
        val bounds = node.fetchSemanticsNode().boundsInWindow
        val focus = bounds.center
        val samples = mutableListOf<Pair<Long, Long>>()
        val listener = Window.OnFrameMetricsAvailableListener { _, metrics, _ ->
            samples += metrics.getMetric(FrameMetrics.INTENDED_VSYNC_TIMESTAMP) to metrics.getMetric(FrameMetrics.TOTAL_DURATION)
        }
        val window = compose.runOnIdle {
            ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED).first().window.also {
                it.addOnFrameMetricsAvailableListener(listener, Handler(Looper.getMainLooper()))
            }
        }
        val moving = mutableListOf<Long>()
        val release = mutableListOf<Long>()
        try {
            repeat(7) { trial ->
                val downTime = SystemClock.uptimeMillis()
                fun send(action: Int, span: Float, pointers: Int = 2) {
                    val properties = Array(pointers) { i -> MotionEvent.PointerProperties().apply {
                        id = i; toolType = MotionEvent.TOOL_TYPE_FINGER
                    } }
                    val coords = Array(pointers) { i -> MotionEvent.PointerCoords().apply {
                        x = focus.x + if (i == 0) -span else span
                        y = focus.y; pressure = 1f; size = 1f
                    } }
                    val event = MotionEvent.obtain(downTime, SystemClock.uptimeMillis(), action, pointers,
                        properties, coords, 0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_TOUCHSCREEN, 0)
                    try { assertTrue(instrumentation.uiAutomation.injectInputEvent(event, true)) } finally { event.recycle() }
                }
                val start = if (trial % 2 == 0) 75f else 150f
                val end = if (trial % 2 == 0) 150f else 75f
                send(MotionEvent.ACTION_DOWN, start, 1)
                send(MotionEvent.ACTION_POINTER_DOWN or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT), start)
                val movingSince = System.nanoTime()
                repeat(30) { step ->
                    send(MotionEvent.ACTION_MOVE, start + (end - start) * (step + 1) / 30)
                    SystemClock.sleep(16)
                }
                val releasedAt = System.nanoTime()
                send(MotionEvent.ACTION_POINTER_UP or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT), end)
                send(MotionEvent.ACTION_UP, end, 1)
                compose.waitForIdle()
                SystemClock.sleep(150)
                val settledAt = System.nanoTime()
                if (trial > 0) compose.runOnIdle {
                    moving += samples.filter { it.first in movingSince until releasedAt }.map { it.second }
                    release += samples.filter { it.first in releasedAt..settledAt }.map { it.second }
                }
                compose.runOnIdle { samples.clear() }
            }
        } finally { compose.runOnIdle { window.removeOnFrameMetricsAvailableListener(listener) } }
        assertTrue("Pinch must produce frame samples", moving.size >= 10)
        val sorted = moving.sorted()
        instrumentation.sendStatus(0, Bundle().apply {
            putString("stream", "\nPinch ${android.os.Build.MODEL} continuous=$continuous pdf=$pdf " +
                "frames=${sorted.size} p95_ms=${sorted[(sorted.lastIndex * .95).toInt()] / 1e6} " +
                "p99_ms=${sorted[(sorted.lastIndex * .99).toInt()] / 1e6} release_max_ms=${(release.maxOrNull() ?: 0L) / 1e6}\n")
        })
    }

    private fun list() = compose.onNodeWithTag("continuous pages")
    private fun listOrigin() = list().fetchSemanticsNode().boundsInRoot.topLeft
    private fun pagePoint(page: Int, screen: Offset) =
        compose.runOnIdle { requireNotNull(areas[page]?.normalizedAt(screen)) }
    private fun area(page: Int) = compose.runOnIdle { requireNotNull(areas[page]) }

    private fun pinch(at: Offset, gain: Float) {
        list().performTouchInput {
            val span = minOf(52f, width * .1f)
            down(0, at - Offset(span, 0f)); down(1, at + Offset(span, 0f))
            for (step in 1..10) {
                val distance = span * (1f + (gain - 1f) * step / 10)
                updatePointerTo(0, at - Offset(distance, 0f))
                updatePointerTo(1, at + Offset(distance, 0f))
                move()
            }
            up(0); up(1)
        }
        compose.waitForIdle()
    }

    @Test fun pinchAcrossGapScalesNeighbourPagesAndKeepsZoomAtPageTen() {
        show()
        val before = area(0)
        val second = area(1)
        val focus = Offset(before.visible.center.x, (before.visible.bottom + second.visible.top) / 2) - listOrigin()
        pinch(focus, 1.7f)
        val zoom = compose.runOnIdle { level }
        assertTrue("Shared zoom = $zoom", zoom in 1.60f..1.80f)
        val after = area(0)
        val afterSecond = area(1)
        assertEquals(focus.y + listOrigin().y, (after.visible.bottom + afterSecond.visible.top) / 2, 4f)
        assertEquals(before.viewport.scale * zoom, after.viewport.scale, .004f)
        assertEquals(after.viewport.scale, afterSecond.viewport.scale, .004f)
        list().performScrollToIndex(2)
        assertEquals(after.viewport.scale, area(2).viewport.scale, .004f)
        list().performScrollToIndex(9)
        assertEquals(after.viewport.scale, area(9).viewport.scale, .004f)
        compose.runOnIdle { assertEquals(zoom, level, .001f) }
    }

    @Test fun pinchOutShowsNeighbourBeforeLiftAndDoesNotJumpAtTheEdge() {
        show()
        compose.runOnIdle { notes.selectZoomLevel(3f) }
        compose.waitUntil(5000) { level == 3f }
        list().performScrollToIndex(0)
        list().performTouchInput {
            val focus = Offset(width * .52f, height * .22f)
            val span = width * .29f
            down(0, focus - Offset(span, 0f)); down(1, focus + Offset(span, 0f))
            repeat(16) { index ->
                val current = span * (1f - .75f * (index + 1) / 16)
                updatePointerTo(0, focus - Offset(current, 0f))
                updatePointerTo(1, focus + Offset(current, 0f))
                move()
            }
        }
        val beforeLift = area(0)
        val beforeLevel = compose.runOnIdle { level }
        assertEquals(.75f, beforeLevel, .04f)
        assertTrue("The adjacent page must already be visible while zooming out", area(1).visible.height > 0f)
        list().performTouchInput {
            // Adding a third finger reseeds the span without changing the requested zoom.
            down(2, center)
            up(0); up(2); up(1)
        }
        val afterLift = area(0)
        compose.runOnIdle { assertEquals(beforeLevel, level, .001f) }
        assertEquals(beforeLift.origin.x, afterLift.origin.x, 1f)
        assertEquals(beforeLift.origin.y, afterLift.origin.y, 1f)
        assertEquals(beforeLift.viewport.scale, afterLift.viewport.scale, .001f)
    }

    @Test fun inkEraserAndTextUseTheSameSheetAtThreeHundredPercent() {
        show()
        compose.runOnIdle { notes.selectZoomLevel(3f) }
        compose.waitUntil(5000) { level == 3f }
        list().performScrollToIndex(0)
        val centre = area(0).visible.center
        val start = centre - Offset(60f, 24f)
        val end = centre + Offset(60f, -24f)
        val first = pagePoint(0, start)
        val last = pagePoint(0, end)
        val shift = Offset(42f, 25f)
        val origin = listOrigin()
        list().performTouchInput { swipe(start - origin, end - origin, 350) }
        compose.runOnIdle {
            val stroke = notes.document.strokes.single()
            assertEquals(first.x, stroke.points.first().x, .002f)
            assertEquals(first.y, stroke.points.first().y, .002f)
            assertEquals(last.x, stroke.points.last().x, .002f)
            assertEquals(last.y, stroke.points.last().y, .002f)
            notes.selectShapeSnapAlign(false)
            notes.selectSnapObjectAlign(false)
            notes.select(setOf(0))
            tool = EditorTool.LASSO
        }
        val shifted = pagePoint(0, start + shift)
        list().performTouchInput { swipe(centre - origin, centre + shift - origin, 250) }
        compose.runOnIdle {
            val moved = notes.document.strokes.single().points.first()
            assertEquals(shifted.x, moved.x, .002f)
            assertEquals(shifted.y, moved.y, .002f)
            tool = EditorTool.ERASER
        }
        list().performTouchInput { click(centre + shift - origin) }
        compose.runOnIdle { assertTrue(notes.document.strokes.isEmpty()); tool = EditorTool.TEXT }
        val expectedText = pagePoint(0, centre)
        list().performTouchInput { click(centre - origin) }
        compose.runOnIdle {
            assertEquals(expectedText.x, typedAt!!.x, .002f)
            assertEquals(expectedText.y, typedAt!!.y, .002f)
            assertEquals("At zoom", notes.document.strokes.single().text)
        }
    }

    @Test fun pullingPastTheLastZoomedPageAddsOnePageAndKeepsTheLevel() {
        show()
        compose.runOnIdle { tool = EditorTool.HAND; notes.goToPage(11); notes.selectZoomLevel(2f) }
        compose.waitUntil(5000) { level == 2f && areas[11] != null }
        list().performScrollToIndex(11)
        repeat(3) {
            if (compose.runOnIdle { notes.notebook.pages.size == 12 }) list().performTouchInput {
                down(Offset(center.x, height * .85f))
                moveTo(Offset(center.x, height * .18f), 600)
                advanceEventTime(250)
                up()
            }
        }
        compose.runOnIdle {
            assertEquals(13, notes.notebook.pages.size)
            assertEquals(2f, level, 0f)
        }
    }

    @Test fun zoomLockDoubleTapNavigationFitAndHorizontalSpreadsUseTheSharedLevel() {
        show()
        compose.runOnIdle { tool = EditorTool.HAND; notes.selectDoubleTapZoom(true) }
        val centre = area(0).visible.center - listOrigin()
        list().performTouchInput { doubleClick(centre) }
        compose.waitUntil(5000) { level == 2f }
        compose.runOnIdle { notes.toggleZoomLock(level) }
        pinch(centre, 1.5f)
        compose.runOnIdle { assertEquals(2f, level, 0f); notes.goToPage(9) }
        compose.waitUntil(5000) { areas[9] != null }
        compose.runOnIdle { assertEquals(2f, level, 0f); notes.toggleZoomLock(level); notes.fitPage() }
        compose.waitUntil(5000) { level == 1f }
        compose.runOnIdle { notes.goToPage(0); notes.selectHorizontalPages(true); notes.selectTwoPageLayout(true) }
        compose.waitUntil(5000) { areas[0] != null && areas[1] != null }
        assertTrue(area(1).origin.x > area(0).origin.x)
        val scale = area(0).viewport.scale
        compose.runOnIdle { notes.selectZoomLevel(2f) }
        compose.waitUntil(5000) { level == 2f && areas[0]?.viewport?.scale?.let { it > scale * 1.9f } == true }
        assertEquals(area(0).viewport.scale, area(1).viewport.scale, .004f)
    }

    @Test fun zoomedPdfScrollsAcrossNinetyPagesWithoutFullPageBitmaps() {
        val file = File(directory, "ninety-pages.pdf")
        val pdf = PdfDocument()
        try {
            val text = Paint().apply { textSize = 14f; color = 0xFF0A2347.toInt() }
            repeat(90) { index ->
                val page = pdf.startPage(PdfDocument.PageInfo.Builder(320, 440, index + 1).create())
                repeat(18) { row -> page.canvas.drawText("Page ${index + 1} · practice line ${row + 1}", 24f, 24f + row * 20, text) }
                pdf.finishPage(page)
            }
            file.outputStream().use(pdf::writeTo)
        } finally { pdf.close() }
        val book = NoteFiles.pdf(app, Uri.fromFile(file), includePageLinks = false)
        assertEquals(90, book.pages.size)
        show(book)
        compose.runOnIdle { tool = EditorTool.HAND; notes.selectZoomLevel(4f) }
        compose.waitUntil(5000) { level == 4f }
        val frames = mutableListOf<Long>()
        val components = mutableListOf<List<Long>>()
        val metrics = listOf(FrameMetrics.DRAW_DURATION, FrameMetrics.LAYOUT_MEASURE_DURATION,
            FrameMetrics.SYNC_DURATION, FrameMetrics.COMMAND_ISSUE_DURATION, FrameMetrics.SWAP_BUFFERS_DURATION,
            FrameMetrics.UNKNOWN_DELAY_DURATION, FrameMetrics.GPU_DURATION)
        val listener = Window.OnFrameMetricsAvailableListener { _, metrics, _ ->
            frames += metrics.getMetric(FrameMetrics.TOTAL_DURATION)
            components += listOf(FrameMetrics.DRAW_DURATION, FrameMetrics.LAYOUT_MEASURE_DURATION,
                FrameMetrics.SYNC_DURATION, FrameMetrics.COMMAND_ISSUE_DURATION, FrameMetrics.SWAP_BUFFERS_DURATION,
                FrameMetrics.UNKNOWN_DELAY_DURATION, FrameMetrics.GPU_DURATION).map(metrics::getMetric)
        }
        val window = compose.runOnIdle {
            ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED)
                .firstOrNull()?.window?.also { it.addOnFrameMetricsAvailableListener(listener, Handler(Looper.getMainLooper())) }
        }
        val start = android.os.SystemClock.elapsedRealtime()
        var scrollingFrames = emptyList<Long>()
        val frameTimes = try {
            for (index in 0..89 step 3) {
                list().performScrollToIndex(index)
                assertTrue(area(index).viewport.height * area(index).viewport.width > 8_000_000f)
                awaitPdf(index)
                list().performTouchInput { swipeUp(durationMillis = 135) }
            }
            list().performScrollToIndex(89)
            assertTrue(area(89).visible.height > 0f)
            val allFrames = compose.runOnIdle { assertEquals(4f, level, 0f); frames.filter { it > 0 }.sorted() }
            val coldComponents = compose.runOnIdle { components.toList() }
            reportFrameComponents("cold", metrics, coldComponents)
            if (InstrumentationRegistry.getArguments().getString("traceColdOnly") == "true") return
            compose.runOnIdle { frames.clear() }
            // Pace real touchscreen events in wall-clock time, separating scroll rendering from cold jumps.
            val bounds = list().fetchSemanticsNode().boundsInWindow
            val beforeScroll = area(89).origin.y
            repeat(7) { trial ->
                val downTime = SystemClock.uptimeMillis()
                val from = bounds.topLeft + Offset(bounds.width * .5f, bounds.height * .65f)
                fun send(action: Int, positionY: Float) {
                    val properties = MotionEvent.PointerProperties().apply { id = 0; toolType = MotionEvent.TOOL_TYPE_FINGER }
                    val coordinates = MotionEvent.PointerCoords().apply { x = from.x; y = positionY; pressure = 1f; size = 1f }
                    val event = MotionEvent.obtain(downTime, SystemClock.uptimeMillis(), action, 1,
                        arrayOf(properties), arrayOf(coordinates), 0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_TOUCHSCREEN, 0)
                    try { assertTrue(instrumentation.uiAutomation.injectInputEvent(event, true)) } finally { event.recycle() }
                }
                send(MotionEvent.ACTION_DOWN, from.y)
                try {
                    for (step in 1..24) {
                        send(MotionEvent.ACTION_MOVE, from.y - bounds.height * .2f * step / 24f)
                        compose.mainClock.advanceTimeByFrame()
                        compose.waitForIdle()
                        SystemClock.sleep(16)
                    }
                    SystemClock.sleep(80)
                    send(MotionEvent.ACTION_UP, from.y - bounds.height * .2f)
                } catch (failure: Throwable) {
                    send(MotionEvent.ACTION_CANCEL, from.y)
                    throw failure
                }
                compose.waitForIdle()
                if (trial == 0) compose.runOnIdle { frames.clear() }
            }
            assertTrue("Paced gestures must scroll more than half a screen",
                beforeScroll - area(89).origin.y > bounds.height * .5f)
            scrollingFrames = compose.runOnIdle { frames.filter { it > 0 }.sorted() }
            assertTrue("Paced rendering needs a representative sample", scrollingFrames.size >= 72)
            allFrames
        } finally {
            compose.runOnIdle { window?.removeOnFrameMetricsAvailableListener(listener) }
        }
        val p95 = frameTimes.getOrNull((frameTimes.lastIndex * .95).toInt())?.div(1_000_000f)
        val p99 = frameTimes.getOrNull((frameTimes.lastIndex * .99).toInt())?.div(1_000_000f)
        val scrollP95 = scrollingFrames.getOrNull((scrollingFrames.lastIndex * .95).toInt())?.div(1_000_000f)
        val scrollP99 = scrollingFrames.getOrNull((scrollingFrames.lastIndex * .99).toInt())?.div(1_000_000f)
        instrumentation.sendStatus(0, Bundle().apply {
            putString("stream", "90 PDF pages at 400%, 30 scroll/jump steps, one warm-up and six paced swipes in ${android.os.SystemClock.elapsedRealtime() - start}" +
                " ms; frames=${frameTimes.size}, p95 frame ms=$p95, p99 frame ms=$p99; " +
                "paced scroll frames=${scrollingFrames.size}, paced scroll p95 ms=$scrollP95, paced scroll p99 ms=$scrollP99\n")
            putString("cold_ns", frameTimes.joinToString(","))
            putString("scroll_ns", scrollingFrames.joinToString(","))
        })
        if (InstrumentationRegistry.getArguments().getString("verifyPdf") == "true") {
            verifyPdfAppearanceAndMemory()
        }
    }

    private fun awaitPdf(page: Int) {
        if (InstrumentationRegistry.getArguments().getString("pdfAsync") == "true") {
            val image = notes.notebook.pages[page].strokes.first().image
            compose.waitUntil(5000) { cachedImageBitmap(image) != null }
        }
        compose.waitForIdle()
    }

    private fun reportFrameComponents(phase: String, metrics: List<Int>, values: List<List<Long>>) {
        instrumentation.sendStatus(0, Bundle().apply {
            putString("stream", "$phase component p95 ms " + metrics.indices.joinToString { index ->
                val sorted = values.map { it[index] }.filter { it >= 0 }.sorted()
                "${metrics[index]}=" + sorted.getOrNull((sorted.lastIndex * .95).toInt())?.div(1_000_000f)
            } + "\n")
        })
    }

    private fun verifyPdfAppearanceAndMemory() {
        val arrival = mutableListOf<Long>()
        for (index in listOf(4,44,84)) {
            val start = SystemClock.elapsedRealtime()
            list().performScrollToIndex(index)
            awaitPdf(index)
            arrival += SystemClock.elapsedRealtime() - start
            val shown = area(index)
            val bottom = shown.viewport.normalized(InkPoint(shown.visible.right-shown.origin.x,shown.visible.bottom-shown.origin.y))
            val redY = minOf(.12f,bottom.y*.72f)
            compose.runOnIdle {
                notes.activateCanvasPage(index)
                notes.add(Ink(listOf(InkPoint(.39f,.046f),InkPoint(.61f,.046f)),0x70FFF032,10f,InkTool.HIGHLIGHTER))
                notes.add(Ink(listOf(InkPoint(.43f,redY),InkPoint(.57f,redY)),0xFFE02A35.toInt(),4f,InkTool.PEN))
            }
            compose.waitForIdle()
            savePdfScreenshot("pdf-400-annotations.png")
            val image = list().captureToImage().asAndroidBitmap()
            try {
                val current = area(index)
                val point = current.viewport.toScreen(InkPoint(.5f*current.viewport.pageSize.width,redY*current.viewport.pageSize.height))
                val at = current.origin - listOrigin() + Offset(point.x,point.y)
                assertTrue("The sample must be inside the visible image",at.x in 0f..(image.width-1f) && at.y in 0f..(image.height-1f))
                val pixel = image.getPixel(at.x.toInt(),at.y.toInt())
                instrumentation.sendStatus(0,Bundle().apply {
                    putString("stream","Annotation page=$index current=${notes.notebook.current} image=${image.width}x${image.height}" +
                        " point=$at pixel=${Integer.toHexString(pixel)} area=$current\n")
                })
                assertTrue("The annotation must stay at the expected PDF location",
                    android.graphics.Color.red(pixel)>180 && android.graphics.Color.green(pixel)<100)
            } finally { image.recycle() }
            if (index == 84) savePdfScreenshot("pdf-400-annotations.png")
        }
        assertTrue("Distant PDF pages must appear in less than a second",arrival.all { it < 1000 })
        instrumentation.sendStatus(0,Bundle().apply { putString("stream","PDF arrival ms=$arrival\n") })
        for (zoom in listOf(1f,4f)) {
            compose.runOnIdle { notes.selectZoomLevel(zoom) }
            compose.waitUntil(5000) { level == zoom }
            for (index in 0..34) {
                list().performScrollToIndex(index)
                awaitPdf(index)
                list().performTouchInput { swipeUp(durationMillis = 100) }
                if (index % 5 == 0 || index == 34) {
                    val memory = android.os.Debug.MemoryInfo()
                    android.os.Debug.getMemoryInfo(memory)
                    val runtime = Runtime.getRuntime()
                    instrumentation.sendStatus(0,Bundle().apply {
                        putString("stream","PDF memory zoom=$zoom page=$index pssKB=${memory.totalPss}" +
                            " javaUsedBytes=${runtime.totalMemory()-runtime.freeMemory()}" +
                            " nativeBytes=${android.os.Debug.getNativeHeapAllocatedSize()}\n")
                    })
                }
            }
        }
        compose.runOnIdle { notes.selectZoomLevel(1f) }
        list().performScrollToIndex(84)
        awaitPdf(84)
        savePdfScreenshot("pdf-100-annotations.png")
    }

    private fun savePdfScreenshot(name: String) {
        val target = File(instrumentation.targetContext.cacheDir,name)
        compose.mainClock.advanceTimeByFrame()
        compose.waitForIdle()
        SystemClock.sleep(100)
        instrumentation.uiAutomation.takeScreenshot()?.let { image ->
            try { target.outputStream().use { image.compress(android.graphics.Bitmap.CompressFormat.PNG,100,it) } }
            finally { image.recycle() }
        } ?: error("No screenshot available")
    }

    @Test fun translucentInkRendersInTilesAwayFromThePageOriginAndTilesAreReused() {
        val paper = PageSize(1000f, 1000f)
        val view = PageViewport(4000f, 4000f, pageSize = paper, edgeToEdge = true)
        val ink = Ink(listOf(InkPoint(.4f, .4f), InkPoint(.5f, .4f)), 0x80000000.toInt(), 8f, penStyle = PenStyle.BALL)
        val page = NoteDocument(strokes = listOf(ink), pageSize = paper)
        val cache = VisiblePageCache()
        val region = Rect(1650f, 1570f, 1900f, 1730f)
        val tile = cache.obtain(page, view, region, Density(1f), LayoutDirection.Ltr)!!.single()
        val pixel = tile.image.asAndroidBitmap().getPixel(1800 - tile.offset.x, 1600 - tile.offset.y)
        assertTrue("Translucent ink should tint the white paper", android.graphics.Color.red(pixel) in 110..170)
        assertSame(tile.image, cache.obtain(page, view, region.translate(4f, 4f), Density(1f),
            LayoutDirection.Ltr)!!.single().image)
        assertTrue(tile.image.width <= 512 && tile.image.height <= 512)
    }

    private class TemporaryApplication(context: Context, private val directory: File) : Application() {
        private val prefix = "continuous-test-${UUID.randomUUID()}-"
        private val preferences = mutableSetOf<String>()
        init { attachBaseContext(context) }
        override fun getFilesDir() = directory
        override fun getSharedPreferences(name: String, mode: Int): SharedPreferences {
            preferences += prefix + name
            return baseContext.getSharedPreferences(prefix + name, mode)
        }
        fun clearPreferences() { preferences.forEach(baseContext::deleteSharedPreferences) }
    }
}
