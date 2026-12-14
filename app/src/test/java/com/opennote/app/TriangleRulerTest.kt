package com.opennote.app

import androidx.compose.ui.geometry.Offset
import org.junit.Assert.*
import org.junit.Test
import kotlin.math.cos
import kotlin.math.sin

class TriangleRulerTest {
    private val page = PageSize(2000f, 2000f)
    private fun world(local: Offset, ruler: RulerState): InkPoint {
        val rad = Math.toRadians(ruler.angle.toDouble())
        val c = cos(rad).toFloat(); val s = sin(rad).toFloat()
        return InkPoint(ruler.x * page.width + local.x * c - local.y * s,
            ruler.y * page.height + local.x * s + local.y * c, .37f)
    }
    @Test fun triangleHitAreaFollowsRotationAndResizing() {
        for (size in listOf(.4f, 1f, 3f)) for (angle in listOf(0f, 45f, 90f, -150f)) {
            val ruler = RulerState(.5f,.5f,angle,size,RulerKind.TRIANGLE)
            val h = triangleRulerVertices(ruler)[0].y
            assertTrue(insideRuler(world(Offset(-h/2,h/2),ruler),ruler,page))
            assertFalse(insideRuler(world(Offset(h/2,-h/2),ruler),ruler,page))
            assertFalse(insideRuler(world(Offset(-h-10,0f),ruler),ruler,page))
        }
    }
    @Test fun everyEdgeSnapsWithPressureAtAnyAngleAndSize() {
        for (size in listOf(.4f,1f,2f)) for (angle in listOf(0f,30f,90f,-135f)) {
            val ruler = RulerState(.5f,.5f,angle,size,RulerKind.TRIANGLE)
            for (edge in -4..-2) {
                val (a,b) = triangleEdge(ruler,edge)
                val midpoint = (a+b)/2f
                assertEquals(edge,rulerEdgeNear(world(midpoint,ruler),ruler,page,2f))
                val off = world(midpoint + Offset(7f,-4f),ruler)
                val projected = projectToRulerEdge(InkPoint(off.x/page.width,off.y/page.height,off.pressure),ruler,edge,page)
                val local = rulerLocal(InkPoint(projected.x*page.width,projected.y*page.height),ruler,page)
                val ab = b-a; val ap = Offset(local.first,local.second)-a
                assertEquals(0f,ab.x*ap.y-ab.y*ap.x, .12f)
                assertEquals(.37f,projected.pressure,0f)
            }
        }
    }
    @Test fun edgeProjectionClampsToTriangleEndpointAndDoesNotSnapAwayFromRuler() {
        val ruler = RulerState(.5f,.5f,0f,1f,RulerKind.TRIANGLE)
        assertEquals(0,rulerEdgeNear(InkPoint(1800f,100f),ruler,page,10f))
        val result = projectToRulerEdge(InkPoint(0f,0f),ruler,-2,page)
        assertEquals(.38f,result.x,.0001f); assertEquals(.38f,result.y,.0001f)
    }
}
