package com.lingyuwings.memotrace.map

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PhotoTrailTest {
    @Test
    fun missingTimeKeepsMarkerAndSameLocationSharesMarker() {
        val trail = buildPhotoTrail(
            listOf(
                photo(4, 200, 0.018),
                photo(3, null, 0.009),
                photo(1, 100, 0.0),
                photo(2, 100, 0.0),
                TrailPhoto(5, 150, null),
            ),
        )

        assertEquals(listOf(listOf(1L, 2L), listOf(4L), listOf(3L)), trail.markers.values.toList())
        assertEquals(2, trail.excludedCount)
        assertEquals(listOf(2L to 4L), trail.segments.map { it.fromId to it.toId })
    }

    @Test
    fun segmentClassificationUsesUnroundedDistance() {
        val near = buildPhotoTrail(listOf(photo(1, 100, 0.0), photo(2, 200, 0.008992))).segments.single()
        val far = buildPhotoTrail(listOf(photo(1, 100, 0.0), photo(2, 200, 0.008994))).segments.single()

        assertTrue(near.isNearby)
        assertTrue(near.copy(distanceMeters = 1_000.0).isNearby)
        assertFalse(far.isNearby)
    }

    @Test
    fun segmentIdentityIncludesDirectionAndBothCoordinates() {
        val first = photo(1, 100, 0.0)
        val second = photo(2, 200, 0.01)
        val original = buildPhotoTrail(listOf(first, second)).segments.single()
        val reversed = buildPhotoTrail(listOf(first.copy(time = 300), second)).segments.single()
        val moved = buildPhotoTrail(listOf(first, photo(2, 200, 0.02))).segments.single()

        assertNotEquals(original.identity, reversed.identity)
        assertNotEquals(original.identity, moved.identity)
    }

    @Test
    fun canonicalCoordinatesAcceptZeroAndMergeEitherAntimeridian() {
        assertEquals(Wgs84(0.0, 0.0), Wgs84.from(-0.0, 0.0))
        assertEquals(Wgs84.from(10.0, 180.0), Wgs84.from(10.0, -180.0))
        assertEquals(null, Wgs84.from(91.0, 0.0))
        assertEquals(null, Wgs84.from(Double.NaN, 0.0))
    }

    private fun photo(id: Long, time: Long?, longitude: Double) =
        TrailPhoto(id, time, Wgs84(0.0, longitude))
}
