package com.lingyuwings.memotrace.map

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TrailPlaybackTest {
    @Test
    fun easeInOutCubicIsNonLinearSymmetricAndBounded() {
        assertEquals(0f, easeInOutCubic(0f), 1e-5f)
        assertEquals(0.5f, easeInOutCubic(0.5f), 1e-5f)
        assertEquals(1f, easeInOutCubic(1f), 1e-5f)
        // Slower than linear near start, faster across middle, slower near end.
        assertTrue(easeInOutCubic(0.25f) < 0.25f)
        assertTrue(easeInOutCubic(0.75f) > 0.75f)
        assertEquals(1f, easeInOutCubic(0.25f) + easeInOutCubic(0.75f), 1e-5f)
    }

    @Test
    fun slicesPolylineSmoothlyByArcLength() {
        val line = listOf(
            RoutePoint(30.0, 120.0),
            RoutePoint(30.0, 121.0),
            RoutePoint(30.0, 122.0),
        )
        val half = slicePolyline(line, 0.5f)
        assertEquals(2, half.size)
        assertEquals(121.0, half.last().longitude, 1e-5)

        val quarter = slicePolyline(line, 0.25f)
        assertEquals(2, quarter.size)
        assertEquals(120.5, quarter.last().longitude, 1e-5)
    }

    @Test
    fun samplesMultiLegPlaybackFramesAndFinishesCleanly() {
        val seg1 = PhotoSegment(1L, Wgs84(30.0, 120.0), 2L, Wgs84(30.1, 120.1), 1000.0)
        val seg2 = PhotoSegment(2L, Wgs84(30.1, 120.1), 3L, Wgs84(30.2, 120.2), 1000.0)
        val legs = listOf(
            PlaybackLeg(seg1, listOf(RoutePoint(30.0, 120.0), RoutePoint(30.1, 120.1)), "地点 1", "地点 2"),
            PlaybackLeg(seg2, listOf(RoutePoint(30.1, 120.1), RoutePoint(30.2, 120.2)), "地点 2", "地点 3"),
        )

        val midFirst = samplePlaybackFrame(legs, elapsedMs = 750L, legDurationMs = 1500L, pauseBetweenLegsMs = 200L)
        assertNotNull(midFirst)
        assertFalse(midFirst!!.finished)
        assertEquals(0, midFirst.currentLegIndex)
        assertEquals(0, midFirst.completedLines.size)
        assertEquals(30.05, midFirst.headPoint!!.latitude, 1e-4)

        val midSecond = samplePlaybackFrame(legs, elapsedMs = 2450L, legDurationMs = 1500L, pauseBetweenLegsMs = 200L)
        assertNotNull(midSecond)
        assertEquals(1, midSecond!!.currentLegIndex)
        assertEquals(1, midSecond.completedLines.size)
        assertEquals(30.15, midSecond.headPoint!!.latitude, 1e-4)

        val total = totalPlaybackDurationMs(legs.size, 1500L, 200L)
        val end = samplePlaybackFrame(legs, elapsedMs = total, legDurationMs = 1500L, pauseBetweenLegsMs = 200L)
        assertTrue(end!!.finished)
        assertEquals(2, end.completedLines.size)
        assertEquals(1f, end.overallProgress, 1e-5f)
    }
}
