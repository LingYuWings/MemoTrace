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
    fun allocatesLongerDurationToLongerRoutesWithinBounds() {
        val walk200m = legTravelDurationMs(200.0)
        val city2km = legTravelDurationMs(2_000.0)
        val interCity45km = legTravelDurationMs(45_000.0)
        val regional120km = legTravelDurationMs(120_000.0)
        val rail500km = legTravelDurationMs(500_000.0)

        assertTrue(walk200m >= MIN_LEG_DURATION_MS)
        assertTrue(walk200m < city2km)
        assertTrue(city2km < interCity45km)
        assertTrue(interCity45km < regional120km)
        assertTrue(regional120km < rail500km)
        assertTrue(rail500km <= MAX_LEG_DURATION_MS)
        // 120km route should take dramatically more time than a 200m hop so it never jumps across the map.
        assertTrue(regional120km >= walk200m * 3)
    }

    @Test
    fun scheduleAllocatesVariableDurationsByPolylineLengthAndPreservesRatiosWhenScaled() {
        val shortSeg = PhotoSegment(1L, Wgs84(35.0, 135.75), 2L, Wgs84(35.002, 135.75), 220.0)
        val longSeg = PhotoSegment(2L, Wgs84(35.002, 135.75), 3L, Wgs84(34.83, 134.69), 100_000.0)
        val legs = listOf(
            PlaybackLeg(shortSeg, listOf(RoutePoint(35.0, 135.75), RoutePoint(35.002, 135.75)), "京都站", "清水寺"),
            PlaybackLeg(longSeg, listOf(RoutePoint(35.002, 135.75), RoutePoint(34.83, 134.69)), "清水寺", "姬路城"),
        )
        val schedule = buildPlaybackSchedule(legs)
        assertEquals(2, schedule.entries.size)
        val first = schedule.entries[0]
        val second = schedule.entries[1]
        assertTrue(second.travelDurationMs > first.travelDurationMs * 3)
        assertTrue(first.pauseDurationMs > 0L)
        assertEquals(0L, second.pauseDurationMs)
        assertEquals(second.endMs, schedule.totalDurationMs)

        // Midpoint of first leg lands inside leg 0; midpoint of second leg lands inside leg 1.
        val midFirst = samplePlaybackFrame(schedule, first.startMs + first.travelDurationMs / 2)
        assertNotNull(midFirst)
        assertEquals(0, midFirst!!.currentLegIndex)
        assertFalse(midFirst.finished)
        assertEquals(0.5f, midFirst.legProgress, 0.03f)

        // During pause after leg 0, active line stays complete at destination.
        val inPause = samplePlaybackFrame(schedule, first.startMs + first.travelDurationMs + first.pauseDurationMs / 2)
        assertNotNull(inPause)
        assertEquals(0, inPause!!.currentLegIndex)
        assertEquals(1f, inPause.legProgress, 1e-4f)

        val midSecond = samplePlaybackFrame(schedule, second.startMs + second.travelDurationMs / 2)
        assertNotNull(midSecond)
        assertEquals(1, midSecond!!.currentLegIndex)
        assertEquals(1, midSecond.completedLines.size)

        // Many-leg trip gets proportionally scaled down while preserving long > short duration ordering.
        val manyLegs = (0 until 24).map { i ->
            if (i % 2 == 0) legs[0] else legs[1]
        }
        val scaled = buildPlaybackSchedule(manyLegs)
        assertTrue(scaled.totalDurationMs <= 42_000L)
        assertTrue(scaled.entries[1].travelDurationMs > scaled.entries[0].travelDurationMs * 2)
    }

    @Test
    fun samplesFixedSchedulePlaybackFramesAndFinishesCleanly() {
        val seg1 = PhotoSegment(1L, Wgs84(30.0, 120.0), 2L, Wgs84(30.1, 120.1), 1000.0)
        val seg2 = PhotoSegment(2L, Wgs84(30.1, 120.1), 3L, Wgs84(30.2, 120.2), 1000.0)
        val legs = listOf(
            PlaybackLeg(seg1, listOf(RoutePoint(30.0, 120.0), RoutePoint(30.1, 120.1)), "地点 1", "地点 2"),
            PlaybackLeg(seg2, listOf(RoutePoint(30.1, 120.1), RoutePoint(30.2, 120.2)), "地点 2", "地点 3"),
        )
        val schedule = buildFixedPlaybackSchedule(legs, legDurationMs = 1500L, pauseBetweenLegsMs = 200L)

        val midFirst = samplePlaybackFrame(schedule, elapsedMs = 750L)
        assertNotNull(midFirst)
        assertFalse(midFirst!!.finished)
        assertEquals(0, midFirst.currentLegIndex)
        assertEquals(0, midFirst.completedLines.size)
        assertEquals(30.05, midFirst.headPoint!!.latitude, 1e-4)

        val midSecond = samplePlaybackFrame(schedule, elapsedMs = 2450L)
        assertNotNull(midSecond)
        assertEquals(1, midSecond!!.currentLegIndex)
        assertEquals(1, midSecond.completedLines.size)
        assertEquals(30.15, midSecond.headPoint!!.latitude, 1e-4)

        val end = samplePlaybackFrame(schedule, elapsedMs = schedule.totalDurationMs)
        assertTrue(end!!.finished)
        assertEquals(2, end.completedLines.size)
        assertEquals(1f, end.overallProgress, 1e-5f)
    }

    @Test
    fun playbackCameraTargetZoomFramesLongLegsWiderWithoutYoYo() {
        val overview = 8.6
        val zoomShort = playbackTargetZoomForLeg(
            legDistanceMeters = 800.0,
            tripOverviewZoom = overview,
            latitude = 35.0,
            viewportWidthPx = 1080.0,
            tileSizePx = 640.0,
        )
        val zoomMedium = playbackTargetZoomForLeg(
            legDistanceMeters = 35_000.0,
            tripOverviewZoom = overview,
            latitude = 35.0,
            viewportWidthPx = 1080.0,
            tileSizePx = 640.0,
        )
        val zoomLong = playbackTargetZoomForLeg(
            legDistanceMeters = 120_000.0,
            tripOverviewZoom = overview,
            latitude = 35.0,
            viewportWidthPx = 1080.0,
            tileSizePx = 640.0,
        )

        assertTrue(zoomShort >= zoomMedium)
        assertTrue(zoomMedium >= zoomLong)
        assertTrue(zoomLong >= overview - 1e-6)
        assertTrue(zoomShort <= overview + 3.2 + 1e-6)
    }

    @Test
    fun exponentialDampingIsRefreshRateIndependent() {
        // Two 120Hz steps (8.33ms each) must converge identically to one 60Hz step (16.67ms).
        val a60 = exponentialDampFactor(lambdaPerSec = 2.8, dtSec = 1.0 / 60.0)
        val a120 = exponentialDampFactor(lambdaPerSec = 2.8, dtSec = 1.0 / 120.0)
        val remaining60 = 1.0 - a60
        val remainingTwo120 = (1.0 - a120) * (1.0 - a120)
        assertEquals(remaining60, remainingTwo120, 1e-6)

        val start = PlaybackCameraState(35.0, 135.75, 13.0)
        val stepped = stepPlaybackCamera(
            current = start,
            head = RoutePoint(34.70, 135.50),
            legMidpoint = RoutePoint(34.85, 135.62),
            targetZoom = 9.0,
            dtSec = 1.0 / 60.0,
            viewportWidthPx = 1080.0,
            tileSizePx = 640.0,
        )
        // Camera moves gently toward target and widens zoom smoothly rather than snapping in one frame.
        assertTrue(stepped.zoom < start.zoom && stepped.zoom > 12.5)
        assertTrue(stepped.latitude < start.latitude && stepped.latitude > 34.98)
    }
}
