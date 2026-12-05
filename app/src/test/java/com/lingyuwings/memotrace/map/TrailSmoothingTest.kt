package com.lingyuwings.memotrace.map

import com.lingyuwings.memotrace.photo.TripPhoto
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TrailSmoothingTest {
    @Test
    fun filtersIntraGroupZigzagsWhileKeepingInterGroupAndPlannedSegments() {
        val photos = listOf(
            samplePhoto(1, 1_000L, 30.25900, 120.14800),
            samplePhoto(2, 2_000L, 30.25930, 120.14810), // Same group as 1 (~35m)
            samplePhoto(3, 3_000L, 30.24500, 120.14800), // Different group (~1.5km)
            samplePhoto(4, 4_000L, 30.24520, 120.14810), // Same group as 3 (~25m)
        )
        val groups = buildPhotoPlaceGroups(photos)
        val trail = buildPhotoTrail(
            photos.map { TrailPhoto(it.id, it.capturedAtMillis, Wgs84.from(it.latitude, it.longitude)) },
        )
        assertEquals(3, trail.segments.size)

        val unplannedDisplay = filterMapDisplaySegments(trail.segments, groups, emptySet())
        assertEquals(1, unplannedDisplay.size)
        assertEquals(2L, unplannedDisplay.single().fromId)
        assertEquals(3L, unplannedDisplay.single().toId)

        // Explicitly planned intra-group segment must still be displayed.
        val intraSegment = trail.segments.first()
        val withPlanned = filterMapDisplaySegments(trail.segments, groups, setOf(intraSegment))
        assertEquals(2, withPlanned.size)
        assertTrue(intraSegment in withPlanned)
    }

    @Test
    fun curvedArcAnchorsEndpointsAndBowsOppositelyOnReturn() {
        val a = RoutePoint(30.25, 120.14)
        val b = RoutePoint(30.26, 120.18)

        val forward = buildCurvedArc(a, b, steps = 10, curvature = 0.14)
        val reverse = buildCurvedArc(b, a, steps = 10, curvature = 0.14)

        assertEquals(11, forward.size)
        assertEquals(a, forward.first())
        assertEquals(b, forward.last())
        assertNotEquals(forward[5], reverse[5])
    }

    @Test
    fun smoothRoutePolylineSimplifiesNoiseAndPreservesEndpoints() {
        val start = RoutePoint(30.2500, 120.1400)
        val midCorner = RoutePoint(30.2550, 120.1450)
        val end = RoutePoint(30.2550, 120.1550)
        val noisy = listOf(
            start,
            RoutePoint(30.2510, 120.1410),
            RoutePoint(30.2520, 120.1420),
            RoutePoint(30.2530, 120.1430),
            midCorner,
            RoutePoint(30.2550, 120.1480),
            RoutePoint(30.2550, 120.1510),
            end,
        )

        val smoothed = smoothRoutePolyline(noisy, epsilonDegrees = 0.0001, chaikinIterations = 1)

        assertEquals(start, smoothed.first())
        assertEquals(end, smoothed.last())
        assertTrue(smoothed.size in 4..6)
    }

    @Test
    fun formatsRouteDurationAndDistance() {
        assertEquals("1 分钟", formatRouteDuration(20))
        assertEquals("25 分钟", formatRouteDuration(1_500))
        assertEquals("1 小时", formatRouteDuration(3_600))
        assertEquals("1 小时 15 分钟", formatRouteDuration(4_500))
        assertEquals("420 米", formatRouteDistance(420))
        assertEquals("3.5 公里", formatRouteDistance(3_500))
    }

    private fun samplePhoto(id: Long, millis: Long, lat: Double, lon: Double) = TripPhoto(
        tripId = 1L,
        sourceUri = "content://media/$id",
        contentHash = "hash-$id",
        thumbnailFileName = "$id.jpg",
        capturedAtMillis = millis,
        capturedAtText = "2026-10-01 09:00:0$id",
        captureTimeSource = "EXIF",
        captureOffset = "+08:00",
        originalLatitude = lat,
        originalLongitude = lon,
        id = id,
    )
}
