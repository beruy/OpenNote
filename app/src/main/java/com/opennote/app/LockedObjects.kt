package com.opennote.app

import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

private val LockBlue = Color(0xFF2456D9)

/** "Unlock objects…" mode: how many are chosen, and the actions. */
@Composable
internal fun UnlockModeBar(notes: NoteViewModel, modifier: Modifier = Modifier) {
    val chosen = notes.unlockChoices ?: return
    val total = notes.lockedObjectIndices.size
    Surface(modifier, shape = RoundedCornerShape(24.dp), tonalElevation = 3.dp, shadowElevation = 8.dp) {
        Row(Modifier.padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Tap or circle locked objects · ${chosen.size} of $total chosen", style = MaterialTheme.typography.labelLarge)
            TextButton(onClick = notes::chooseAllLocked, enabled = chosen.size < total) { Text("Select all") }
            TextButton(onClick = notes::unlockChosen, enabled = chosen.isNotEmpty()) { Text("Unlock chosen") }
            TextButton(onClick = notes::cancelUnlockMode) { Text("Cancel") }
        }
    }
}

/** After a lasso: locked objects inside it were left out of the selection. */
@Composable
internal fun SkippedLockedBar(notes: NoteViewModel, modifier: Modifier = Modifier) {
    val skipped = notes.skippedLocked
    if (skipped.isEmpty()) return
    Surface(modifier, shape = RoundedCornerShape(24.dp), tonalElevation = 3.dp, shadowElevation = 8.dp) {
        Row(Modifier.padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(if (skipped.size == 1) "1 locked object not selected" else "${skipped.size} locked objects not selected",
                style = MaterialTheme.typography.labelLarge)
            TextButton(onClick = notes::unlockSkipped) { Text("Unlock") }
            TextButton(onClick = notes::dismissSkippedLocked) { Text("Dismiss") }
        }
    }
}

/** A locked object tapped with the Lasso: a small button on it unlocks and selects it. */
@Composable
internal fun BoxScope.LockedObjectOffer(notes: NoteViewModel, index: Int, strokes: List<Ink>, view: PageViewport) {
    val box = selectionBounds(strokes, setOf(index)) ?: return
    val page = view.pageSize
    val corner = view.toScreen(InkPoint(box.minX * page.width, box.minY * page.height))
    val above = with(LocalDensity.current) { 52.dp.toPx() }
    Surface(Modifier.offset { IntOffset(corner.x.roundToInt().coerceAtLeast(0), (corner.y - above).roundToInt().coerceAtLeast(0)) },
        shape = RoundedCornerShape(20.dp), tonalElevation = 3.dp, shadowElevation = 6.dp) {
        Row(Modifier.padding(start = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            AppGlyph(AppIcon.LOCK, description = "Locked")
            TextButton(onClick = { notes.unlockObjects(setOf(index)) }) { Text("Unlock") }
        }
    }
}

/**
 * Lock badges on locked objects while the Lasso is active. In unlock mode every locked object is outlined,
 * and chosen ones are tinted. PDF/background pages are never marked.
 */
internal fun DrawScope.drawLockedMarks(strokes: List<Ink>, view: PageViewport, chosen: Set<Int>?) {
    val page = view.pageSize
    val dashes = PathEffect.dashPathEffect(floatArrayOf(6f * density, 4f * density))
    strokes.forEachIndexed { index, ink ->
        if (!ink.locked || ink.isBackground) return@forEachIndexed
        val box = selectionBounds(strokes, setOf(index)) ?: return@forEachIndexed
        val a = view.toScreen(InkPoint(box.minX * page.width, box.minY * page.height))
        val b = view.toScreen(InkPoint(box.maxX * page.width, box.maxY * page.height))
        if (chosen != null) {
            val pad = 4f * density
            val topLeft = Offset(a.x - pad, a.y - pad)
            val size = Size(b.x - a.x + 2 * pad, b.y - a.y + 2 * pad)
            if (index in chosen) drawRoundRect(LockBlue.copy(alpha = .14f), topLeft, size, CornerRadius(4f * density))
            drawRoundRect(LockBlue, topLeft, size, CornerRadius(4f * density),
                style = Stroke(if (index in chosen) 2.5f * density else 1.5f * density, pathEffect = if (index in chosen) null else dashes))
        }
        drawLockBadge(Offset(b.x, a.y), index in chosen.orEmpty())
    }
}

/** A small padlock in a white circle, centred at [at]. */
private fun DrawScope.drawLockBadge(at: Offset, open: Boolean) {
    val r = 9f * density
    drawCircle(Color.White, r, at)
    drawCircle(LockBlue, r, at, style = Stroke(1.5f * density))
    val bodyW = 8f * density; val bodyH = 6f * density
    drawRoundRect(LockBlue, Offset(at.x - bodyW / 2, at.y - bodyH / 2 + 1.5f * density), Size(bodyW, bodyH), CornerRadius(1.5f * density))
    val shackle = 5f * density
    // An open shackle (lifted to one side) marks objects chosen for unlocking.
    drawArc(LockBlue, 180f, 180f, false, Offset(at.x - shackle / 2 + if (open) 2f * density else 0f, at.y - shackle - 0.5f * density),
        Size(shackle, shackle), style = Stroke(1.5f * density))
}
