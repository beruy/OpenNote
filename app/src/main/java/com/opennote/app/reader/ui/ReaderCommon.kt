package com.opennote.app.reader.ui

import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.opennote.app.reader.core.Strings

/** Scrolls by a fraction of the visible height (positive = forward). */
suspend fun LazyListState.pageBy(fraction: Float) {
    val height = layoutInfo.viewportSize.height
    if (height > 0) animateScrollBy(height * fraction)
}

/**
 * Reading taps: the left fifth of the screen goes back a screen, the right fifth goes forward,
 * the middle shows or hides the toolbars.
 */
@Composable
fun Modifier.readerTaps(
    onBack: () -> Unit,
    onForward: () -> Unit,
    onToggleBars: () -> Unit,
    onDoubleTap: (() -> Unit)? = null,
): Modifier {
    val back by rememberUpdatedState(onBack)
    val forward by rememberUpdatedState(onForward)
    val toggle by rememberUpdatedState(onToggleBars)
    val double by rememberUpdatedState(onDoubleTap)
    val doubleHandler: ((Offset) -> Unit)? = if (onDoubleTap != null) { _: Offset -> double?.invoke() } else null
    return this.pointerInput(onDoubleTap != null) {
        detectTapGestures(
            onDoubleTap = doubleHandler,
            onTap = { offset ->
                val w = size.width
                when {
                    offset.x < w * 0.2f -> back()
                    offset.x > w * 0.8f -> forward()
                    else -> toggle()
                }
            },
        )
    }
}

/** Two-finger pinch; one-finger drags are left alone so the page list still scrolls. */
@Composable
fun Modifier.pinchZoom(onZoom: (Float) -> Unit): Modifier {
    val zoom by rememberUpdatedState(onZoom)
    return this.pointerInput(Unit) {
        awaitEachGesture {
            awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            do {
                val event = awaitPointerEvent(PointerEventPass.Initial)
                if (event.changes.count { it.pressed } >= 2) {
                    val change = event.calculateZoom()
                    if (change != 1f) zoom(change)
                    event.changes.forEach { it.consume() }
                }
            } while (event.changes.any { it.pressed })
        }
    }
}

/** Keyboard reading for a tablet keyboard cover: page keys, arrows, space, Ctrl +/-. */
@Composable
fun Modifier.readerKeys(
    onPage: (forward: Boolean) -> Unit,
    onLine: (forward: Boolean) -> Unit,
    onHomeEnd: (end: Boolean) -> Unit,
    onZoom: ((Boolean) -> Unit)? = null,
): Modifier {
    val page by rememberUpdatedState(onPage)
    val line by rememberUpdatedState(onLine)
    val homeEnd by rememberUpdatedState(onHomeEnd)
    val zoom by rememberUpdatedState(onZoom)
    return this.onPreviewKeyEvent { event ->
        if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
        when {
            event.isCtrlPressed && (event.key == Key.Equals || event.key == Key.Plus || event.key == Key.NumPadAdd) ->
                zoom?.invoke(true) != null
            event.isCtrlPressed && (event.key == Key.Minus || event.key == Key.NumPadSubtract) ->
                zoom?.invoke(false) != null
            event.key == Key.PageDown || event.key == Key.DirectionRight -> { page(true); true }
            event.key == Key.PageUp || event.key == Key.DirectionLeft -> { page(false); true }
            event.key == Key.Spacebar -> { page(!event.isShiftPressed); true }
            event.key == Key.DirectionDown -> { line(true); true }
            event.key == Key.DirectionUp -> { line(false); true }
            event.key == Key.MoveHome -> { homeEnd(false); true }
            event.key == Key.MoveEnd -> { homeEnd(true); true }
            else -> false
        }
    }
}

@Composable
fun ReaderTopBar(title: String, subtitle: String?, onBack: () -> Unit, actions: @Composable RowScope.() -> Unit) {
    Surface(color = MaterialTheme.colorScheme.surfaceContainer, shadowElevation = 4.dp) {
        Row(
            Modifier.fillMaxWidth().statusBarsPadding().height(60.dp).padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onBack) { Icon(AppIcons.Back, Strings.back) }
            androidx.compose.foundation.layout.Column(Modifier.weight(1f).padding(horizontal = 4.dp)) {
                Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.SemiBold)
                if (!subtitle.isNullOrBlank()) {
                    Text(subtitle, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            actions()
        }
    }
}

@Composable
fun ReaderBottomBar(content: @Composable RowScope.() -> Unit) {
    Surface(color = MaterialTheme.colorScheme.surfaceContainer, shadowElevation = 4.dp) {
        Row(
            Modifier.fillMaxWidth().navigationBarsPadding().height(64.dp).padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            content = content,
        )
    }
}
