package com.opennote.app

import android.widget.VideoView
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.delay
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.roundToInt

/** Native playback occupies the video's page box; later layers are composited above the surface. */
@Composable
fun BoxScope.VideoCanvasOverlay(document: NoteDocument, view: PageViewport, enabled: Boolean, live: Ink? = null) {
    val context = LocalContext.current
    val density = LocalDensity.current
    val owner = LocalLifecycleOwner.current
    // Playback follows the video (by its file): writing on the page or moving the box keeps it playing;
    // deleting the video (or undoing its insertion) closes it.
    var playingFile by remember { mutableStateOf<String?>(null) }
    val playing = playingFile?.let { name -> document.strokes.indexOfLast { it.tool == InkTool.VIDEO && it.text == name }.takeIf { it >= 0 } }
    LaunchedEffect(enabled) { if (!enabled) playingFile = null }
    val hidden = remember(document.strokes) { hiddenByFoldedStickies(document.strokes) }
    val videos = document.strokes.withIndex().filter { (i, ink) ->
        ink.tool == InkTool.VIDEO && ink.points.size >= 4 && i !in hidden
    }
    if (enabled && playing == null) videos.forEach { (index, ink) ->
        if (VideoMedia.file(ink.text) != null) {
            val center = InkPoint(ink.points.take(4).map { it.x }.average().toFloat(),
                ink.points.take(4).map { it.y }.average().toFloat())
            val at = view.toScreen(InkPoint(center.x * view.pageSize.width, center.y * view.pageSize.height))
            val radius = with(density) { 24.dp.toPx() }
            Box(Modifier.offset { IntOffset((at.x - radius).roundToInt(), (at.y - radius).roundToInt()) }
                .size(48.dp).clickable { playingFile = ink.text }
                .semantics { contentDescription = "Play video" })
        }
    }
    val index = playing ?: return
    val ink = document.strokes.getOrNull(index) ?: return
    val source = VideoMedia.file(ink.text) ?: return
    val corners = ink.points.take(4).map { view.toScreen(InkPoint(it.x * view.pageSize.width, it.y * view.pageSize.height)) }
    val a = corners[0]; val b = corners[1]; val d = corners[3]
    val width = hypot(b.x - a.x, b.y - a.y)
    val height = hypot(d.x - a.x, d.y - a.y)
    if (width < 1f || height < 1f) return
    var player by remember(source) { mutableStateOf<VideoView?>(null) }
    var ready by remember(source) { mutableStateOf(false) }
    var running by remember(source) { mutableStateOf(true) }
    var position by remember(source) { mutableFloatStateOf(0f) }
    var duration by remember(source) { mutableFloatStateOf(1f) }
    var seeking by remember(source) { mutableStateOf(false) }
    var failed by remember(source) { mutableStateOf(false) }
    DisposableEffect(source, owner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) { player?.pause(); running = false }
        }
        owner.lifecycle.addObserver(observer)
        onDispose {
            owner.lifecycle.removeObserver(observer)
            player?.stopPlayback()
            player = null
        }
    }
    LaunchedEffect(player, ready) {
        while (ready) {
            if (!seeking) position = (player?.currentPosition ?: 0).toFloat().coerceIn(0f, duration)
            delay(250)
        }
    }
    // Clipping at the page edge also keeps the player inside continuous-page canvases.
    Box(Modifier.fillMaxSize().clipToBounds()) {
        Box(Modifier.offset { IntOffset(a.x.roundToInt(), a.y.roundToInt()) }
            .size(with(density) { width.toDp() }, with(density) { height.toDp() })
            .graphicsLayer {
                transformOrigin = TransformOrigin(0f, 0f)
                rotationZ = Math.toDegrees(atan2(b.y - a.y, b.x - a.x).toDouble()).toFloat()
                clip = true
            }.background(Color.Black)) {
            AndroidView(factory = {
                VideoView(context).apply {
                    player = this
                    setOnPreparedListener { media ->
                        duration = media.duration.toFloat().coerceAtLeast(1f)
                        ready = true
                        if (running) start()
                    }
                    setOnCompletionListener { running = false; position = duration }
                    setOnErrorListener { _, _, _ -> failed = true; running = false; true }
                    setVideoPath(source.absolutePath)
                }
            }, modifier = Modifier.fillMaxSize(), onRelease = { it.stopPlayback() })
        }
        // Only redraw over the player's footprint: redrawing translucent strokes outside it
        // would incorrectly darken annotations already rendered by the main canvas.
        Canvas(Modifier.fillMaxSize()) {
            val outline = Path().apply {
                corners.forEachIndexed { i, p -> if (i == 0) moveTo(p.x, p.y) else lineTo(p.x, p.y) }
                close()
            }
            clipRect(view.left, view.top, view.left + view.pageSize.width * view.scale,
                view.top + view.pageSize.height * view.scale) {
                clipPath(outline) {
                    videoAnnotationLayers(document.strokes, index).forEach { drawPageInk(it, view) }
                    // The stroke being written right now, so writing over a playing video shows at once.
                    live?.let { drawPageInk(it, view) }
                }
            }
        }
        // Controls stay above the annotation compositing layer. Close ends playback
        // and returns input to the canvas without changing the selected editor tool.
        Column(Modifier.offset { IntOffset(a.x.roundToInt(), a.y.roundToInt()) }
            .width(with(density) { width.toDp() })
            .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.94f)).padding(horizontal = 8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                TextButton(enabled = ready && !failed, onClick = {
                    if (running) player?.pause() else {
                        if (position >= duration) player?.seekTo(0)
                        player?.start()
                    }
                    running = !running
                }) { AppActionLabel(if (running) AppIcon.PAUSE else AppIcon.PLAY, if (running) "Pause" else "Play") }
                Text(if (failed) "Cannot play this video" else "${(position / 1000).toInt()} / ${(duration / 1000).toInt()} s · ${sliderPercentText(position, 0f..duration)}",
                    Modifier.weight(1f), style = MaterialTheme.typography.labelSmall)
                TextButton(onClick = { playingFile = null }) { AppActionLabel(AppIcon.CLOSE, "Close") }
            }
            StandardSlider(value = position.coerceIn(0f, duration), onValueChange = { seeking = true; position = it },
                onValueChangeFinished = { player?.seekTo(position.toInt()); seeking = false },
                valueRange = 0f..duration, enabled = ready && !failed)
        }
    }
}
