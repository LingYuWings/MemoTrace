package com.lingyuwings.memotrace.map

import com.lingyuwings.memotrace.photo.TripPhoto
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TrailSmoothingTest {
    @Test
    fun enteringAndLeavingOneStopWithDifferentPhotosUsesTheSameMarkerAndPlaybackPoint() {
        val photos = listOf(
            samplePhoto(1, 10, 0.0, 0.0),
            samplePhoto(2, 20, 0.0, 0.01),
            samplePhoto(3, 30, 0.0, 0.011),
            samplePhoto(4, 40, 0.0, 0.02),
            samplePhoto(5, 50, 0.0, 0.01),
            samplePhoto(6, 60, 0.0, 0.0),
        )
        val groups = buildPhotoPlaceGroups(photos)
        val trail = buildPhotoTrail(photos.reversed().map {
            TrailPhoto(it.id, it.capturedAtMillis, Wgs84.from(it.latitude, it.longitude))
        })
        val segments = filterMapDisplaySegments(trail.segments, groups, emptySet())
        assertEquals(4, segments.size)
        assertTrue(segments.zipWithNext().all { (a, b) -> a.to == b.from })
        assertTrue(segments[0].to == groups[1].center && segments[2].to == groups[1].center)
        assertTrue(segments.all { it.distanceMeters == distanceBetween(it.from, it.to) })
        val legs = segments.map { segment ->
            PlaybackLeg(
                segment,
                buildCurvedArc(
                    RoutePoint(segment.from.latitude, segment.from.longitude),
                    RoutePoint(segment.to.latitude, segment.to.longitude),
                ),
                "", "",
            )
        }
        val schedule = buildPlaybackSchedule(legs)
        for (entry in schedule.entries.dropLast(1)) {
            val arrived = samplePlaybackFrame(schedule, entry.endMs - 1)!!
            val departing = samplePlaybackFrame(schedule, entry.endMs)!!
            assertTrue(arrived.headPoint == departing.headPoint)
            assertTrue(departing.completedLines.last().last() == departing.activeLine.first())
        }
    }

    @Test
    fun dateLineCrossingsUseTheShortArcForDrawingPlaybackAndCamera() {
        val start = RoutePoint(0.0, 179.0)
        val end = RoutePoint(0.0, -179.0)
        val arc = buildCurvedArc(start, end)
        assertTrue(arc.all { kotlin.math.abs(it.longitude) >= 179.0 })
        assertTrue(kotlin.math.abs(slicePolyline(listOf(start, end), 0.5f).last().longitude) > 179.9)
        val points = listOf(Wgs84(0.0, start.longitude), Wgs84(0.0, end.longitude))
        val fit = computeFitCamera(points, 1080.0, 720.0)
        assertTrue(kotlin.math.abs(fit.center.longitude) > 179.9)
        val camera = stepPlaybackCamera(
            PlaybackCameraState(0.0, start.longitude, 7.0), end, start, 7.0, 0.05, 1080.0, 256.0,
        )
        assertTrue(camera.longitude > start.longitude)
    }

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
