package com.opennote.app

import java.io.DataInputStream
import java.io.DataOutputStream
import java.util.UUID
import kotlin.math.*

/** Persistent object identities keep connections independent of layer order and selection indices. */
enum class ConnectorRoute(val label: String) { STRAIGHT("Straight"), ELBOW("Elbow / zigzag"), CURVED("Curved") }
data class ConnectorAnchor(val objectId: String, val side: Int) {
    init { require(validConnectorId(objectId) && side in 0..3) }
}
data class ConnectorSpec(val route: ConnectorRoute = ConnectorRoute.STRAIGHT,
    val start: ConnectorAnchor? = null, val end: ConnectorAnchor? = null)
internal fun validConnectorId(id: String) = id.length == 36 && runCatching { UUID.fromString(id).toString() == id }.getOrDefault(false)

/** Four bounding-frame side anchors, in clockwise order, including a shape's rotation. */
fun Ink.connectorAnchors(page: PageSize): List<InkPoint> {
    val corners = shape?.takeIf { it.usesFrame() }?.frameCorners(page) ?: run {
        val b = selectionBounds(listOf(this), setOf(0)) ?: return emptyList()
        listOf(InkPoint(b.minX,b.minY), InkPoint(b.maxX,b.minY), InkPoint(b.maxX,b.maxY), InkPoint(b.minX,b.maxY))
    }
    return corners.indices.map { i -> val a = corners[i]; val b = corners[(i+1)%4]; InkPoint((a.x+b.x)/2, (a.y+b.y)/2) }
}
val Ink.canConnect: Boolean get() = !isBackground && stickyFoldOwner == null && shape?.connector == null &&
    (shape?.kind?.canFill == true || tool in setOf(InkTool.TEXT, InkTool.IMAGE, InkTool.TABLE, InkTool.STICKY))

internal fun connectorPath(a: InkPoint, b: InkPoint, connector: ConnectorSpec): List<InkPoint> {
    if (connector.route == ConnectorRoute.STRAIGHT) return listOf(a,b)
    val horizontal = connector.start?.let { it.side % 2 == 1 } ?: (abs(b.x-a.x) >= abs(b.y-a.y))
    val endHorizontal = connector.end?.let { it.side % 2 == 1 } ?: horizontal
    val c = when {
        horizontal != endHorizontal -> if (horizontal) InkPoint(b.x,a.y) else InkPoint(a.x,b.y)
        horizontal -> InkPoint((a.x+b.x)/2,a.y)
        else -> InkPoint(a.x,(a.y+b.y)/2)
    }
    val d = if (horizontal != endHorizontal) c else if (horizontal) InkPoint((a.x+b.x)/2,b.y) else InkPoint(b.x,(a.y+b.y)/2)
    return if (connector.route == ConnectorRoute.ELBOW) listOf(a,c,d,b).distinct()
        else cubicBezier(listOf(a,c,d,b))
}

private fun ShapeSpec.worldEnds(page: PageSize): List<InkPoint> {
    if (rotation == 0f) return controls
    val cx = (controls[0].x+controls[1].x)*page.width/2
    val cy = (controls[0].y+controls[1].y)*page.height/2
    return controls.map { p -> val x=p.x*page.width-cx; val y=p.y*page.height-cy
        InkPoint((cx+x*cos(rotation)-y*sin(rotation))/page.width, (cy+x*sin(rotation)+y*cos(rotation))/page.height) }
}

/** Rebuild affected lines in the same edit as their targets; missing targets leave a free endpoint. */
internal fun resolveConnectors(inks: List<Ink>, previous: List<Ink>, page: PageSize): List<Ink> {
    if (inks.none { it.shape?.connector != null }) return inks
    val objects = inks.filter { it.objectId != null && it.canConnect }.associateBy { it.objectId!! }
    val oldObjects = previous.filter { it.objectId != null }.associateBy { it.objectId!! }
    return inks.map { ink ->
        val shape = ink.shape ?: return@map ink
        val connector = shape.connector ?: return@map ink
        val ends = shape.worldEnds(page)
        val oldShape = ink.objectId?.let { oldObjects[it]?.shape }
        val oldEnds = oldShape?.worldEnds(page)
        fun attach(anchor: ConnectorAnchor?, endpoint: Int): Pair<ConnectorAnchor?, InkPoint> {
            val target = anchor?.let { objects[it.objectId] }
            if (anchor == null || target == null) return null to ends[endpoint]
            val oldTarget = oldObjects[anchor.objectId]
            val targetMoved = oldTarget != null && oldTarget.connectorAnchors(page) != target.connectorAnchors(page)
            // Dragging an endpoint or the entire line detaches it unless its target is moving too.
            val oldAnchor = if (endpoint == 0) oldShape?.connector?.start else oldShape?.connector?.end
            if (oldEnds != null && oldEnds[endpoint] != ends[endpoint] && oldAnchor == anchor && !targetMoved) return null to ends[endpoint]
            return anchor to target.connectorAnchors(page)[anchor.side]
        }
        val (start,a) = attach(connector.start,0); val (end,b) = attach(connector.end,1)
        val next = shape.copy(controls = listOf(a,b), rotation = 0f, connector = connector.copy(start=start,end=end))
        ink.copy(shape=next, points=next.outline(ink.width,page).map { it.copy(x=it.x.coerceIn(0f,1f), y=it.y.coerceIn(0f,1f)) })
    }
}

/** Both assigned identities and the new arrow belong to a single undoable operation. */
fun NoteDocument.connect(source: Int, side: Int, destination: Int?, destinationSide: Int, end: InkPoint,
    route: ConnectorRoute = ConnectorRoute.STRAIGHT): NoteDocument {
    val from = strokes.getOrNull(source)?.takeIf { it.canConnect && !it.locked } ?: return this
    if (side !in 0..3 || destination == source || destinationSide !in 0..3) return this
    val to = destination?.let { strokes.getOrNull(it)?.takeIf { target -> target.canConnect && !target.locked } ?: return this }
    val fromId = from.objectId ?: UUID.randomUUID().toString()
    val toId = to?.objectId ?: if (to != null) UUID.randomUUID().toString() else null
    if (!end.x.isFinite() || !end.y.isFinite()) return this
    val a = from.connectorAnchors(pageSize)[side]
    val b = to?.connectorAnchors(pageSize)?.get(destinationSide) ?: end.copy(x=end.x.coerceIn(0f,1f),y=end.y.coerceIn(0f,1f))
    if (hypot((b.x-a.x)*pageSize.width,(b.y-a.y)*pageSize.height) < MIN_SHAPE_SIZE) return this
    val spec = ShapeSpec(ShapeKind.LINE, listOf(a,b), startHead=LineHead.NONE,endHead=LineHead.ARROW,
        connector=ConnectorSpec(route,ConnectorAnchor(fromId,side),toId?.let { ConnectorAnchor(it,destinationSide) }))
    val line = Ink(spec.outline(3f,pageSize).map { it.copy(x=it.x.coerceIn(0f,1f),y=it.y.coerceIn(0f,1f)) },
        from.color,3f,InkTool.SHAPE,spec,objectId=UUID.randomUUID().toString())
    val changed = mutableMapOf(source to from.copy(objectId=fromId))
    if (to != null) changed[destination] = to.copy(objectId=toId)
    return exchange(emptySet(), changed, listOf(line))
}

/** Endpoint handles can attach to a different object, or become free when dragged away. */
internal fun NoteDocument.replaceConnectorShape(index: Int, ink: Ink): NoteDocument {
    val old=strokes.getOrNull(index)?.shape ?: return replace(mapOf(index to ink))
    val shape=ink.shape ?: return replace(mapOf(index to ink))
    val connector=shape.connector ?: return replace(mapOf(index to ink))
    val oldEnds=old.worldEnds(pageSize); val ends=shape.worldEnds(pageSize)
    val changes=mutableMapOf<Int,Ink>()
    val hidden=hiddenByFoldedStickies(strokes)
    fun anchor(endpoint: Int, current: ConnectorAnchor?): ConnectorAnchor? {
        if (oldEnds[endpoint] == ends[endpoint]) return current
        val p=ends[endpoint]
        val hit=strokes.indices.reversed().firstNotNullOfOrNull { i ->
            val target=strokes[i]
            if (i == index || i in hidden || !target.canConnect || target.locked) null else {
                val anchors=target.connectorAnchors(pageSize)
                val side=anchors.indices.minByOrNull { s -> hypot((anchors[s].x-p.x)*pageSize.width,(anchors[s].y-p.y)*pageSize.height) }!!
                val distance=hypot((anchors[side].x-p.x)*pageSize.width,(anchors[side].y-p.y)*pageSize.height)
                if (distance <= 24f) i to side else null
            }
        } ?: return null
        val target=changes[hit.first] ?: strokes[hit.first]
        val id=target.objectId ?: UUID.randomUUID().toString()
        changes[hit.first]=target.copy(objectId=id)
        return ConnectorAnchor(id,hit.second)
    }
    val next=shape.copy(connector=connector.copy(start=anchor(0,connector.start),end=anchor(1,connector.end)))
    changes[index]=ink.copy(shape=next)
    return replace(changes)
}

internal fun writeConnector(out: DataOutputStream, spec: ConnectorSpec?) {
    out.writeBoolean(spec != null)
    if (spec == null) return
    out.writeByte(spec.route.ordinal)
    listOf(spec.start,spec.end).forEach { anchor -> out.writeBoolean(anchor != null)
        anchor?.let { out.writeUTF(it.objectId); out.writeByte(it.side) } }
}
internal fun readConnector(input: DataInputStream): ConnectorSpec? {
    if (!input.readBoolean()) return null
    val route = requireNotNull(ConnectorRoute.entries.getOrNull(input.readUnsignedByte()))
    fun anchor() = if (input.readBoolean()) ConnectorAnchor(input.readUTF(),input.readUnsignedByte()) else null
    return ConnectorSpec(route,anchor(),anchor())
}
