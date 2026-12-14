package com.opennote.app

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.motionEventSpy
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp

/** Disposable input/rendering sandbox. Its synthetic strokes never reach disk or a ViewModel. */
@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
@Composable
internal fun InkSandbox(initialStyle: PenStyle = PenStyle.NATURAL, initialMarker: Boolean = false) {
    var style by remember { mutableStateOf(initialStyle) }
    var marker by remember { mutableStateOf(initialMarker) }
    var enabled by remember { mutableStateOf(false) }
    var committed by remember { mutableStateOf(emptyList<Ink>()) }
    val page = remember(committed) { NoteDocument(strokes = committed, template = PageTemplate.GRID) }
    var live by remember { mutableStateOf<Ink?>(null) }
    val cache = remember { CommittedPageCache() }
    val stats = remember { DrawStats() }
    var size by remember { mutableStateOf(IntSize(1, 1)) }
    val viewport = PageViewport(size.width.toFloat(), size.height.toFloat())
    val owner = LocalView.current
    Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()) {
        Text("Display-only ink sandbox: notebooks are not opened or saved", Modifier.padding(8.dp))
        Row(Modifier.horizontalScroll(rememberScrollState())) {
            PenStyle.entries.forEach { item ->
                TextButton(onClick = { style = item; marker = false }) { Text(item.label) }
            }
            TextButton(onClick = { marker = true }) { Text("Highlighter") }
        }
        Row {
            Switch(enabled, { enabled = it })
            Text("Low-latency ink", Modifier.padding(12.dp))
            Text(if (marker) "Highlighter" else style.label, Modifier.padding(12.dp))
        }
        Box(Modifier.fillMaxWidth().weight(1f)) {
            Canvas(Modifier.fillMaxSize().onSizeChanged { size = it }
                .motionEventSpy { requestImmediateStylusInput(it, owner, enabled, if (marker) EditorTool.HIGHLIGHTER else EditorTool.PEN) }
                .pointerInput(style, marker, size) {
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        fun point(x: Float, y: Float) = viewport.normalized(InkPoint(x, y)).copy(pressure = 0.7f)
                        live = Ink(listOf(point(down.position.x, down.position.y)),
                            if (marker) 0x66FFE400 else 0xFF2456D9.toInt(), if (marker) 28f else 6f,
                            if (marker) InkTool.HIGHLIGHTER else InkTool.PEN, penStyle = style)
                        down.consume()
                        while (true) {
                            val event = awaitPointerEvent()
                            val change = event.changes.firstOrNull { it.id == down.id }
                            if (change == null || !change.pressed) {
                                live?.let { committed = committed + it }; live = null
                                break
                            }
                            live = live?.let { it.copy(points = it.points + point(change.position.x, change.position.y)) }
                            change.consume()
                        }
                    }
                }) {
                val start = System.nanoTime()
                val bitmap = cache.obtain(page, viewport, size.width, size.height, this, layoutDirection)
                if (bitmap != null) drawImage(bitmap) else drawCommittedPage(page, viewport)
                live?.let { drawPageInk(it, viewport) }
                stats.drawNanos = System.nanoTime() - start; stats.frames++
            }
            DrawingStatsLabel(stats, committed)
        }
    }
}
