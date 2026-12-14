package com.opennote.app

internal enum class InstrumentKind { RULER, PROTRACTOR, SET_SQUARE }

/** Only visible instruments are kept in the editor. Each owns its own placement. */
internal data class DrawingInstrument(
    val kind: InstrumentKind,
    val x: Float,
    val y: Float,
    val rawAngle: Float = 0f,
    val size: Float = 1f,
    val rulerKind: RulerKind = RulerKind.STRAIGHT,
) {
    val angle get() = snapRulerAngle(rawAngle)
    val ruler get() = RulerState(x, y, angle, size, rulerKind)
    val protractor get() = ProtractorState(x, y, angle, size * PROTRACTOR_RADIUS)

    fun contains(point: InkPoint, page: PageSize) = when (kind) {
        InstrumentKind.PROTRACTOR -> insideProtractor(point, protractor, page)
        else -> insideRuler(point, ruler, page)
    }

    fun edgeNear(point: InkPoint, page: PageSize, reach: Float) = when (kind) {
        InstrumentKind.PROTRACTOR -> protractorEdgeNear(point, protractor, page, reach)
        else -> rulerEdgeNear(point, ruler, page, reach)
    }

    fun project(point: InkPoint, edge: Int, page: PageSize) = when (kind) {
        InstrumentKind.PROTRACTOR -> projectToProtractorEdge(point, protractor, edge, page)
        else -> projectToRulerEdge(point, ruler, edge, page)
    }

    fun transform(dx: Float, dy: Float, turn: Float, factor: Float): DrawingInstrument {
        val range = when (kind) {
            InstrumentKind.PROTRACTOR -> (PROTRACTOR_MIN_RADIUS / PROTRACTOR_RADIUS)..(PROTRACTOR_MAX_RADIUS / PROTRACTOR_RADIUS)
            else -> RULER_MIN_SIZE..RULER_MAX_SIZE
        }
        return copy(x = (x + dx).coerceIn(-.3f, 1.3f), y = (y + dy).coerceIn(-.1f, 1.1f),
            rawAngle = (rawAngle + turn) % 360f, size = (size * factor).coerceIn(range))
    }
}

internal data class InstrumentEdge(val instrument: DrawingInstrument, val edge: Int) {
    fun project(point: InkPoint, page: PageSize) = instrument.project(point, edge, page)
}

/** At an intersection choose the nearest edge, using visual stacking order to break ties. */
internal fun nearestInstrumentEdge(instruments: List<DrawingInstrument>, start: InkPoint, page: PageSize, reach: Float): InstrumentEdge? {
    val normalized = page.normalized(start)
    return instruments.asReversed().mapNotNull { instrument ->
        instrument.edgeNear(start, page, reach).takeIf { it != 0 }?.let { InstrumentEdge(instrument, it) }
    }.minByOrNull { edge ->
        val projected = edge.project(normalized, page)
        kotlin.math.hypot(projected.x * page.width - start.x, projected.y * page.height - start.y)
    }
}
