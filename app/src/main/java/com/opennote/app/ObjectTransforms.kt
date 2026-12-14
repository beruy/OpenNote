package com.opennote.app

import kotlin.math.cos
import kotlin.math.sin

/** Corners of a rectangular object (text, image, audio, table), clockwise from the top left. */
fun objectPoints(left: Float, top: Float, right: Float, bottom: Float) = listOf(
    InkPoint(left, top), InkPoint(right, top), InkPoint(right, bottom), InkPoint(left, bottom))

/** Imported PDF backgrounds can never be unlocked through object controls. */
fun NoteDocument.lockObjects(indices: Set<Int>, locked: Boolean): NoteDocument = replace(
    indices.filter { it in strokes.indices && !strokes[it].isBackground }
        .associateWith { strokes[it].copy(locked = locked) })

fun Ink.flippedImage(horizontal: Boolean): Ink {
    if (tool != InkTool.IMAGE || locked || points.size < 4) return this
    val order = if (horizontal) listOf(1,0,3,2) else listOf(3,2,1,0)
    return copy(points = order.map { points[it] })
}

/**
 * Mirrors the unlocked objects left-right ([horizontal]) or top-bottom inside their shared bounds.
 * Ink and images are mirrored; shapes are mirrored and stay editable; text, tables and audio
 * clips only move to their mirrored place so they stay readable.
 */
fun NoteDocument.flipObjects(indices: Set<Int>, horizontal: Boolean): NoteDocument {
    val chosen = withFoldedContents(strokes, indices.filter { it in strokes.indices && !strokes[it].locked }.toSet()).filter { !strokes[it].locked }.toSet()
    val box = selectionFootprintBounds(strokes, chosen) ?: return this
    val sumX = box.minX + box.maxX; val sumY = box.minY + box.maxY
    fun mirror(p: InkPoint) = if (horizontal) p.copy(x = (sumX - p.x).coerceIn(0f, 1f)) else p.copy(y = (sumY - p.y).coerceIn(0f, 1f))
    return replace(chosen.associateWith { index ->
        val ink = strokes[index]
        val spec = ink.shape
        when {
            spec != null -> runCatching {
                val next = spec.copy(controls = spec.controls.map { if (horizontal) it.copy(x = sumX - it.x) else it.copy(y = sumY - it.y) },
                    rotation = -spec.rotation)
                ink.withShapeOutline(next, pageSize)
            }.getOrDefault(ink)
            ink.tool == InkTool.TEXT || ink.tool == InkTool.TABLE || ink.tool == InkTool.AUDIO || ink.tool == InkTool.STICKY || ink.tool == InkTool.VIDEO -> {
                val own = selectionFootprintBounds(listOf(ink), setOf(0)) ?: return@associateWith ink
                val dx = if (horizontal) sumX - own.minX - own.maxX else 0f
                val dy = if (horizontal) 0f else sumY - own.minY - own.maxY
                ink.copy(points = ink.points.map { it.copy(x = (it.x + dx).coerceIn(0f, 1f), y = (it.y + dy).coerceIn(0f, 1f)) })
            }
            else -> ink.copy(points = ink.points.map(::mirror))
        }
    })
}

/** Resizes the unlocked objects so their shared bounds become [target] (kept on the page). */
fun NoteDocument.resizeObjects(indices: Set<Int>, target: SelectionBounds): NoteDocument {
    val visible = indices.filter { it in strokes.indices && !strokes[it].locked }.toSet()
    val chosen = withFoldedContents(strokes, visible).filter { !strokes[it].locked }.toSet()
    val box = selectionBounds(strokes, visible) ?: return this
    if (listOf(target.minX, target.minY, target.maxX, target.maxY).any { !it.isFinite() || it < -1e-4f || it > 1.0001f }) return this
    if (target.maxX < target.minX || target.maxY < target.minY) return this
    // Reject a resize that would crop hidden writing or the unfolded paper.
    val footprint = selectionFootprintBounds(strokes, chosen) ?: return this
    val sx = if (box.maxX - box.minX > 1e-4f) (target.maxX - target.minX) / (box.maxX - box.minX) else 1f
    val sy = if (box.maxY - box.minY > 1e-4f) (target.maxY - target.minY) / (box.maxY - box.minY) else 1f
    val extents = listOf(target.minX + (footprint.minX - box.minX) * sx, target.minX + (footprint.maxX - box.minX) * sx,
        target.minY + (footprint.minY - box.minY) * sy, target.minY + (footprint.maxY - box.minY) * sy)
    if (extents.any { it < -1e-4f || it > 1.0001f }) return this
    return replace(chosen.associateWith { strokes[it].mapped(box, target) })
}

/** Rotate in physical page units, preserving media corners and editable shape definitions. */
fun selectionRotationCenter(strokes: List<Ink>, indices: Set<Int>): InkPoint? {
    val spec=indices.singleOrNull()?.let {strokes.getOrNull(it)?.shape}?.takeIf {it.usesFrame()}
    if(spec!=null) return InkPoint((spec.controls[0].x+spec.controls[1].x)/2,(spec.controls[0].y+spec.controls[1].y)/2)
    val box=selectionBounds(strokes,indices) ?: return null
    return InkPoint((box.minX+box.maxX)/2,(box.minY+box.maxY)/2)
}

fun NoteDocument.rotateObjects(indices: Set<Int>, degrees: Float): NoteDocument {
    if (!degrees.isFinite()) return this
    val visible = indices.filter { it in strokes.indices && !strokes[it].locked }.toSet()
    val chosen = withFoldedContents(strokes, visible).filter { !strokes[it].locked }.toSet()
    val pivot = selectionRotationCenter(strokes,visible) ?: return this
    val angle = Math.toRadians(degrees.toDouble()).toFloat()
    val c = cos(angle); val s = sin(angle)
    val cx = pivot.x*pageSize.width; val cy = pivot.y*pageSize.height
    fun turn(p: InkPoint): InkPoint {
        val x = p.x*pageSize.width-cx; val y = p.y*pageSize.height-cy
        return InkPoint((cx+x*c-y*s)/pageSize.width,(cy+x*s+y*c)/pageSize.height,p.pressure)
    }
    val turned = chosen.associateWith { strokes[it].points.map(::turn) }
    val points = turned.values.flatten() + chosen.filter { strokes[it].isFoldedSticky }.flatMap { strokes[it].stickyArea().map(::turn) }
    val minX = points.minOf { it.x };val maxX = points.maxOf { it.x }
    val minY = points.minOf { it.y };val maxY = points.maxOf { it.y }
    if (maxX-minX > 1.00001f || maxY-minY > 1.00001f) return this
    val dx = if (minX < 0) -minX else if (maxX > 1) 1-maxX else 0f
    val dy = if (minY < 0) -minY else if (maxY > 1) 1-maxY else 0f
    fun shift(p: InkPoint) = p.copy(x = (p.x+dx).coerceIn(0f,1f),y = (p.y+dy).coerceIn(0f,1f))
    val changes = chosen.associateWith { index ->
        val ink = strokes[index]
        val spec = ink.shape?.let { old ->
            if (old.kind.editsPoints) old.copy(controls = old.controls.map { shift(turn(it)) })
            else {
                val center = InkPoint((old.controls[0].x+old.controls[1].x)/2,(old.controls[0].y+old.controls[1].y)/2)
                val next = turn(center)
                val controls = old.controls.map { it.copy(x = it.x+next.x-center.x+dx,y = it.y+next.y-center.y+dy) }
                if (controls.any { it.x !in CONTROL_MIN..CONTROL_MAX || it.y !in CONTROL_MIN..CONTROL_MAX }) return this
                old.copy(controls = controls,rotation = old.rotation+angle)
            }
        }
        ink.withMappedStickyFrame(ink.copy(points = turned.getValue(index).map(::shift),shape = spec)) { shift(turn(it)) }
    }
    return replace(changes)
}

/** The object moved so that its centre is at [center] (normalized), kept on the page. */
fun Ink.centeredAt(center: InkPoint): Ink {
    if (points.isEmpty()) return this
    val minX = points.minOf { it.x }; val maxX = points.maxOf { it.x }
    val minY = points.minOf { it.y }; val maxY = points.maxOf { it.y }
    val dx = (center.x - (minX + maxX) / 2).coerceIn(-minX, 1f - maxX)
    val dy = (center.y - (minY + maxY) / 2).coerceIn(-minY, 1f - maxY)
    return copy(points = points.map { it.copy(x = it.x + dx, y = it.y + dy) })
}
