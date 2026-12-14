package com.opennote.app

import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import kotlin.math.roundToInt

data class NotebookAudioClip(val page: Int, val stroke: Int, val title: String) {
    val key: String get() = "$page:$stroke"
}
fun notebookAudioClips(notebook: Notebook): List<NotebookAudioClip> = notebook.pages.flatMapIndexed { page, document ->
    document.strokes.mapIndexedNotNull { index, ink ->
        if (ink.tool == InkTool.AUDIO) NotebookAudioClip(page, index, ink.text.ifBlank { "Recording ${index + 1}" }.take(100)) else null
    }
}
private fun playerTime(millis: Int): String = "%d:%02d".format(millis.coerceAtLeast(0) / 60000, millis.coerceAtLeast(0) / 1000 % 60)

/** A non-focusable popup leaves the canvas available while audio continues playing. */
@Composable
fun FloatingAudioPlayer(title: String, clips: List<NotebookAudioClip>, activeKey: String?,
    position: Int, duration: Int, paused: Boolean, speed: Float, onPause: () -> Unit,
    onSeek: (Int) -> Unit, onSpeed: (Float) -> Unit, onSelect: (NotebookAudioClip) -> Unit, onClose: () -> Unit) {
    val density = LocalDensity.current
    val screen = LocalWindowInfo.current.containerSize
    var offset by remember { mutableStateOf(with(density) { IntOffset(16.dp.roundToPx(), 100.dp.roundToPx()) }) }
    var measured by remember { mutableStateOf(IntSize.Zero) }
    val bounded = IntOffset(offset.x.coerceIn(0, (screen.width - measured.width).coerceAtLeast(0)),
        offset.y.coerceIn(0, (screen.height - measured.height).coerceAtLeast(0)))
    var seeking by remember { mutableStateOf(false) }
    var seek by remember(activeKey) { mutableFloatStateOf(position.toFloat()) }
    Popup(alignment = Alignment.TopStart, offset = bounded, properties = PopupProperties(focusable = false)) {
        Surface(Modifier.widthIn(max = with(density) { (screen.width - 24).coerceAtLeast(1).toDp() }).width(320.dp)
            .heightIn(max = with(density) { (screen.height - 24).coerceAtLeast(1).toDp() }).onSizeChanged { measured = it },
            shape = RoundedCornerShape(18.dp), tonalElevation = 4.dp, shadowElevation = 8.dp) {
            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(Modifier.fillMaxWidth().semantics { contentDescription = "Move audio player" }.pointerInput(Unit) {
                    detectDragGestures { change, delta ->
                        change.consume(); offset = IntOffset(
                            (offset.x + delta.x.roundToInt()).coerceIn(0, (screen.width - measured.width).coerceAtLeast(0)),
                            (offset.y + delta.y.roundToInt()).coerceIn(0, (screen.height - measured.height).coerceAtLeast(0)))
                    }
                }, verticalAlignment = Alignment.CenterVertically) {
                    Text(title, Modifier.weight(1f), maxLines = 2, style = MaterialTheme.typography.titleSmall)
                    IconButton(onClick = onClose) { AppGlyph(AppIcon.CLOSE, description = "Close audio player") }
                }
                Text("${playerTime(if (seeking) seek.toInt() else position)} / ${playerTime(duration)} · ${sliderPercentText(if (seeking) seek else position.toFloat(), 0f..duration.coerceAtLeast(1).toFloat())}", style = MaterialTheme.typography.labelMedium)
                StandardSlider((if (seeking) seek else position.toFloat()).coerceIn(0f, duration.coerceAtLeast(1).toFloat()),
                    { seeking = true; seek = it }, enabled = duration > 0, valueRange = 0f..duration.coerceAtLeast(1).toFloat(),
                    onValueChangeFinished = { onSeek(seek.toInt()); seeking = false },
                    modifier = Modifier.semantics { contentDescription = "Audio position" })
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                    TextButton(onClick = { onSeek((position - 10000).coerceAtLeast(0)) }) { Text("−10 s") }
                    TextButton(onClick = onPause) { AppActionLabel(if (paused) AppIcon.PLAY else AppIcon.PAUSE, if (paused) "Resume" else "Pause") }
                    TextButton(onClick = { onSeek((position + 10000).coerceAtMost(duration)) }) { Text("+10 s") }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    listOf(.5f, 1f, 1.5f, 2f).forEach { value ->
                        FilterChip(speed == value, { onSpeed(value) }, label = { Text("$value×") })
                    }
                }
                if (clips.isNotEmpty()) {
                    HorizontalDivider()
                    LazyColumn(Modifier.heightIn(max = 160.dp)) {
                        items(clips, key = { it.key }) { clip ->
                            Row(Modifier.fillMaxWidth().clickable { onSelect(clip) }
                                .semantics { contentDescription = "Play recording ${clip.key}" }.padding(vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically) {
                                AppGlyph(if (clip.key == activeKey && !paused) AppIcon.PAUSE else AppIcon.PLAY)
                                Column(Modifier.weight(1f).padding(start = 8.dp)) {
                                    Text(clip.title, maxLines = 1, style = MaterialTheme.typography.bodySmall)
                                    Text("Page ${clip.page + 1}", style = MaterialTheme.typography.labelSmall)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
