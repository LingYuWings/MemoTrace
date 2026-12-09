package com.lingyuwings.memotrace.map

import com.lingyuwings.memotrace.photo.TripPhoto
import com.lingyuwings.memotrace.trip.PlaceGroupLabel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaceGroupsTest {
    @Test
    fun mergesNearbyPhotosWithinThresholdAndSeparatesFarPhotos() {
        val photos = listOf(
            // Spot A (two photos ~55m apart)
            photo(id = 1, millis = 1_000L, lat = 30.25900, lon = 120.14800),
            photo(id = 2, millis = 2_000L, lat = 30.25945, lon = 120.14820),
            // Unlocated photo (should be excluded from place groups)
            photo(id = 3, millis = 2_500L, lat = null, lon = null),
            // Spot B (~1.5km away)
            photo(id = 4, millis = 3_000L, lat = 30.24500, lon = 120.14800),
        )

        val groups = buildPhotoPlaceGroups(photos)

        assertEquals(2, groups.size)
        assertEquals(1, groups[0].index)
        assertEquals(listOf(1L, 2L), groups[0].photos.map { it.id })
        assertEquals(1L, groups[0].coverPhoto.id)
        assertEquals(2, groups[1].index)
        assertEquals(listOf(4L), groups[1].photos.map { it.id })
    }

    @Test
    fun attachesCustomGroupNamesByKeyAndSpatialFallback() {
        val photos = listOf(
            photo(id = 10, millis = 1_000L, lat = 30.25900, lon = 120.14800),
            photo(id = 20, millis = 2_000L, lat = 30.24500, lon = 120.14800),
        )
        val labels = listOf(
            PlaceGroupLabel(
                id = 1,
                tripId = 1,
                groupKey = "group-10",
                name = "断桥",
                anchorLatitude = 30.25900,
                anchorLongitude = 120.14800,
            ),
            PlaceGroupLabel(
                id = 2,
                tripId = 1,
                groupKey = "group-old-id",
                name = "雷峰塔",
                anchorLatitude = 30.24510,
                anchorLongitude = 120.14810,
            ),
        )

        val groups = buildPhotoPlaceGroups(photos, labels)

        assertEquals(2, groups.size)
        assertEquals("断桥", groups[0].customName)
        assertEquals("group-10", groups[0].key)
        assertEquals("雷峰塔", groups[1].customName)
        assertEquals("group-old-id", groups[1].key)
    }

    @Test
    fun leavesUnnamedGroupsWithNullCustomName() {
        val groups = buildPhotoPlaceGroups(listOf(photo(id = 1, millis = 1_000L, lat = 30.25, lon = 120.15)))
        assertEquals(1, groups.size)
        assertNull(groups[0].customName)
    }

    @Test
    fun clustersGroupsWhenZoomedOutAndSplitsWhenZoomedIn() {
        val groups = buildPhotoPlaceGroups(
            listOf(
                photo(id = 1, millis = 1_000L, lat = 30.2590, lon = 120.1480),
                photo(id = 2, millis = 2_000L, lat = 30.2450, lon = 120.1480), // ~1.5 km south
            ),
        )
        assertEquals(2, groups.size)

        // At zoom 6, 1.5 km is well under 68 px -> should merge into 1 cluster.
        val zoomedOut = clusterMapGroups(groups, zoom = 6.0, clusterRadiusPx = 68.0)
        assertEquals(1, zoomedOut.size)
        assertTrue(zoomedOut[0].isCluster)
        assertEquals(2, zoomedOut[0].groups.size)

        // At zoom 15, 1.5 km is > 300 px -> should split into 2 separate markers.
        val zoomedIn = clusterMapGroups(groups, zoom = 15.0, clusterRadiusPx = 68.0)
        assertEquals(2, zoomedIn.size)
        assertFalse(zoomedIn[0].isCluster)
        assertFalse(zoomedIn[1].isCluster)
    }

    @Test
    fun clusterZoomTargetBoostsZoomToSeparateMergedGroups() {
        val groups = buildPhotoPlaceGroups(
            listOf(
                photo(id = 1, millis = 1_000L, lat = 30.2590, lon = 120.1480),
                photo(id = 2, millis = 2_000L, lat = 30.2520, lon = 120.1550),
            ),
        )
        val cluster = clusterMapGroups(groups, zoom = 6.0, clusterRadiusPx = 68.0).single()
        val target = computeClusterZoomTarget(
            cluster = cluster,
            currentZoom = 6.0,
            viewportWidthPx = 1080.0,
            viewportHeightPx = 1200.0,
        )

        assertTrue(target.zoom >= 8.0)
        val afterZoom = clusterMapGroups(groups, zoom = target.zoom, clusterRadiusPx = 68.0)
        assertEquals(2, afterZoom.size)
    }

    @Test
    fun mercatorRoundTripPreservesCoordinates() {
        val original = Wgs84(30.2591, 120.1489)
        val pixel = wgs84ToWorldPixel(original, zoom = 14.0)
        val roundTrip = worldPixelToWgs84(pixel, zoom = 14.0)

        assertEquals(original.latitude, roundTrip.latitude, 1e-6)
        assertEquals(original.longitude, roundTrip.longitude, 1e-6)
    }

    @Test
    fun groupEndpointsPreferChronologicalTransitionAndRealMedoidAnchor() {
        val p1 = photo(id = 1, millis = 1_000L, lat = 30.25900, lon = 120.14800)
        val p2 = photo(id = 2, millis = 2_000L, lat = 30.25940, lon = 120.14820)
        val p3 = photo(id = 3, millis = 3_000L, lat = 30.24500, lon = 120.14800)
        val p4 = photo(id = 4, millis = 4_000L, lat = 30.23000, lon = 120.14800)
        val photos = listOf(p1, p2, p3, p4)
        val groups = buildPhotoPlaceGroups(photos)
        val trail = buildPhotoTrail(
            photos.map { TrailPhoto(it.id, it.capturedAtMillis, Wgs84.from(it.latitude, it.longitude)) },
        )

        // Group 0's routeAnchor must be an actual photo coordinate, not an empty geometric midpoint.
        val g0Coords = setOf(Wgs84(30.25900, 120.14800), Wgs84(30.25940, 120.14820))
        assertTrue(groups[0].routeAnchor in g0Coords)

        // Adjacent chronological groups 0 -> 1 use the exact leave-0 (p2) -> arrive-1 (p3) segment.
        val adjacent = resolveGroupPairEndpoints(groups[0], groups[1], trail.segments)
        assertEquals(Wgs84(30.25940, 120.14820), adjacent.from)
        assertEquals(Wgs84(30.24500, 120.14800), adjacent.to)
        assertEquals(2L, adjacent.matchingSegment?.fromId)
        assertEquals(3L, adjacent.matchingSegment?.toId)

        // Non-adjacent groups 0 -> 2 have no direct transition segment and use each group's real routeAnchor.
        val nonAdjacent = resolveGroupPairEndpoints(groups[0], groups[2], trail.segments)
        assertNull(nonAdjacent.matchingSegment)
        assertEquals(groups[0].routeAnchor, nonAdjacent.from)
        assertEquals(groups[2].routeAnchor, nonAdjacent.to)
    }

    private fun photo(id: Long, millis: Long?, lat: Double?, lon: Double?) = TripPhoto(
        tripId = 1L,
        sourceUri = "content://media/$id",
        contentHash = "hash-$id",
        thumbnailFileName = "$id.jpg",
        capturedAtMillis = millis,
        capturedAtText = millis?.let { "2026-10-01 09:00:0$id" },
        captureTimeSource = if (millis != null) "EXIF" else null,
        captureOffset = "+08:00",
        originalLatitude = lat,
        originalLongitude = lon,
        id = id,
    )
}
