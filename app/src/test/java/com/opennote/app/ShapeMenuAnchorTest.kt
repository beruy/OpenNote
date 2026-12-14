package com.opennote.app

import org.junit.Assert.*
import org.junit.Test

class ShapeMenuAnchorTest {
    @Test fun menuFrameIsIndependentOfCornerRadiusForRotatedAndUnrotatedShapes() {
        val frame = listOf(InkPoint(.2f,.35f), InkPoint(.55f,.7f))
        for (kind in listOf(ShapeKind.STAR, ShapeKind.TRIANGLE, ShapeKind.RECTANGLE)) {
            for (rotation in listOf(0f, .7f)) {
                val spec = ShapeSpec(kind, frame, rotation)
                for (radius in listOf(0f,.01f,.38f,.46f,.99f,1f)) {
                    assertEquals(spec.menuBounds(), spec.copy(rounding = radius).menuBounds())
                }
            }
        }
    }
    @Test fun radiusChangesRenderedBoundsWhileTheMenuStillFollowsActualFrameTransforms() {
        val spec = ShapeSpec(ShapeKind.STAR, listOf(InkPoint(.2f,.3f), InkPoint(.6f,.7f)))
        fun rendered(s: ShapeSpec) = selectionBounds(listOf(Ink(s.outline(4f), 0, 4f, InkTool.SHAPE, s)), setOf(0))
        assertNotEquals(rendered(spec), rendered(spec.copy(rounding = .8f)))
        val moved = spec.copy(controls = spec.controls.map { it.copy(x = it.x + .1f, y = it.y + .1f) })
        assertNotEquals(spec.menuBounds(), moved.menuBounds())
        assertNotEquals(spec.menuBounds(), spec.copy(rotation = .5f).menuBounds())
    }
}
