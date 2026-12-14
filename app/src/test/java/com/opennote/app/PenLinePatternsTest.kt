package com.opennote.app

import org.junit.Assert.*
import org.junit.Test

class PenLinePatternsTest {
    @Test fun dashPhaseDoesNotRestartAtInputSamplesAndInterpolatesPressure() {
        val ink = Ink(listOf(InkPoint(0f, 0f, 0f), InkPoint(0.04f, 0f, 0.4f), InkPoint(0.2f, 0f, 1f)), 0, 10f,
            lineStyle = ShapeLineStyle.DASHED)
        val dashes = patternedPenStrokes(ink, PageSize(1000f, 1000f))
        assertEquals(3, dashes.size)
        assertEquals(0.05f, dashes[0].points.last().x, 0.00001f)
        assertEquals(0.08f, dashes[1].points.first().x, 0.00001f)
        assertEquals(0.13f, dashes[1].points.last().x, 0.00001f)
        assertEquals(0.4375f, dashes[0].points.last().pressure, 0.00001f)
        assertTrue(dashes.all { it.lineStyle == ShapeLineStyle.SOLID })
    }
    @Test fun verticalAndHorizontalPatternsUsePhysicalDistanceAndKeepStyleMetadata() {
        val ink = Ink(listOf(InkPoint(0.1f, 0f), InkPoint(0.1f, 0.2f)), 123, 10f, lineStyle = ShapeLineStyle.SHORT_DASH,
            penStyle = PenStyle.CALLIGRAPHY, groupId = "group")
        val dashed = patternedPenStrokes(ink, PageSize(1000f, 2000f))
        assertEquals(0.01f, dashed.first().points.last().y, 0.00001f)
        assertEquals(PenStyle.CALLIGRAPHY, dashed.first().penStyle)
        assertEquals("group", dashed.first().groupId)
        assertEquals(123, dashed.first().color)
    }
    @Test fun oldLineOrdinalsStayFixedAndAllNewIntervalsArePositive() {
        assertEquals(listOf("SOLID", "DOTTED", "DASHED", "DASH_DOT"), ShapeLineStyle.entries.take(4).map { it.name })
        for (style in ShapeLineStyle.entries.drop(1)) assertTrue(lineStyleIntervals(style, 0f)!!.all { it > 0 })
        val dot = Ink(listOf(InkPoint(0.2f, 0.2f)), 0, 4f, lineStyle = ShapeLineStyle.DOTTED)
        assertEquals(1, patternedPenStrokes(dot, PageSize()).size)
    }
    @Test fun patternedTapWithRepeatedCoordinatesStillLeavesOneMark() {
        val point = InkPoint(.3f, .4f)
        val tap = Ink(listOf(point, point.copy(pressure = .5f)), 0, 4f, lineStyle = ShapeLineStyle.DOTTED)
        assertEquals(tap.copy(points = listOf(point), lineStyle = ShapeLineStyle.SOLID),
            patternedPenStrokes(tap, PageSize()).single())
    }

    @Test fun oldFavoritesDefaultToSolidAndNewFavoritesKeepTheirLineType() {
        assertEquals(ShapeLineStyle.SOLID, decodePenPreset("-16777216,4.0,1")!!.lineStyle)
        val preset = PenPreset(-1, 4f, PenStyle.BALL, ShapeLineStyle.MIXED_DASH)
        assertEquals(preset, decodePenPreset(encodePenPreset(preset)))
        assertNull(decodePenPreset("-1,NaN,1"))
        assertNull(decodePenPreset("-1,4,999,0"))
        val wideBrush = PenPreset(-1, 30f, PenStyle.BRUSH)
        assertEquals(wideBrush, decodePenPreset(encodePenPreset(wideBrush)))
        assertNull(decodePenPreset(encodePenPreset(wideBrush.copy(style = PenStyle.BALL))))
    }

    @Test fun favoritesPreservePressureAndStabilizationAndAcceptOlderEntries() {
        for (style in PenStyle.entries) {
            val preset = PenPreset(-1, 4f, style, ShapeLineStyle.DASHED,
                pressureSensitivity = .35f.takeIf { style.usesPressure }, stabilization = 7)
            assertEquals(preset, decodePenPreset(encodePenPreset(preset)))
        }
        val older = decodePenPreset("-1,4,0,2")!!
        assertNull(older.pressureSensitivity)
        assertNull(older.stabilization)
        assertNull(decodePenPreset("-1,4,0,2,NaN,7"))
        assertNull(decodePenPreset("-1,4,0,2,0.35,11"))
    }
}
