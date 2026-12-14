package com.opennote.app

import org.junit.Assert.*
import org.junit.Test

class StandardSliderTest {
    @Test fun physicalRangesMapToExactlyZeroAndOneHundredIncludingNegativeAnglesAndSeekTime() {
        for (range in listOf(.5f..2f, 1f..40f, .01f..1f, -180f..180f, 0f..360f, 0f..123456f, .2f.. .91f)) {
            assertEquals(0f, sliderPercent(range.start,range),0f)
            assertEquals(100f, sliderPercent(range.endInclusive,range),0f)
            assertEquals(range.start,sliderValue(0f,range),0f)
            assertEquals(range.endInclusive,sliderValue(100f,range),0f)
            val middle = (range.start+range.endInclusive)/2
            assertEquals(50f,sliderPercent(middle,range),.0001f)
            assertEquals(middle,sliderValue(50f,range),.01f)
        }
    }
    @Test fun normalizationPreservesExportSizeAndMapsSeekBackToMilliseconds() {
        assertEquals(1f,sliderValue(sliderPercent(1f,.5f..2f),.5f..2f),.00001f)
        assertEquals("37%",sliderPercentText(1.05f,.5f..2f))
        assertEquals(90_000f,sliderValue(75f,0f..120_000f),0f)
    }
    @Test fun endpointsClampAndZeroLengthDurationCannotProduceNan() {
        assertEquals(0f,sliderPercent(Float.NaN),0f)
        assertEquals(0f,sliderPercent(0f,0f..0f),0f)
        assertEquals(0f,sliderValue(99f,0f..0f),0f)
        assertEquals(4f,sliderValue(-10f,4f..40f),0f)
        assertEquals(40f,sliderValue(120f,4f..40f),0f)
        assertEquals(100f,sliderPercent(999f,4f..40f),0f)
    }
}
