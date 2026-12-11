package com.lingyuwings.memotrace.ui

import com.lingyuwings.memotrace.map.Wgs84
import com.lingyuwings.memotrace.map.buildPhotoPlaceGroups
import com.lingyuwings.memotrace.photo.TripPhoto
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PhotoLocationInputTest {
    @Test
    fun originIsAValidCoordinate() {
        assertEquals(PhotoLocation(0.0, 0.0), parsePhotoLocation(" 0 ", "0"))
    }

    @Test
    fun malformedAndNonFiniteValuesAreRejected() {
        assertNull(parsePhotoLocation("NaN", "10"))
        assertNull(parsePhotoLocation("10", "Infinity"))
        assertNull(parsePhotoLocation("", "1"))
    }

    @Test
    fun latitudeAndLongitudeUseDifferentBounds() {
        assertEquals(PhotoLocation(-90.0, 180.0), parsePhotoLocation("-90", "180"))
        assertNull(parsePhotoLocation("90.01", "0"))
        assertNull(parsePhotoLocation("0", "-180.01"))
    }

    @Test
    fun formatsCoordinateToSixDecimalsWithDotSeparator() {
        assertEquals("30.259120", formatPhotoCoordinate(30.25912))
        assertEquals("-0.124625", formatPhotoCoordinate(-0.1246254))
    }

    @Test
    fun resolvesInitialPickerLocationByTargetThenNearestTimeThenGroup() {
        val locatedEarly = samplePhoto(id = 1, millis = 1_000_000L, lat = 30.2590, lon = 120.1480)
        val locatedLate = samplePhoto(id = 2, millis = 5_000_000L, lat = 35.6812, lon = 139.7671)
        val unlocatedNearLate = samplePhoto(id = 3, millis = 4_900_000L, lat = null, lon = null)
        val unlocatedNoTime = samplePhoto(id = 4, millis = null, lat = null, lon = null)
        val allPhotos = listOf(locatedEarly, locatedLate, unlocatedNearLate, unlocatedNoTime)
        val groups = buildPhotoPlaceGroups(allPhotos)

        // 1. Editing an already located target uses its own coordinate.
        assertEquals(
            Wgs84(35.6812, 139.7671),
            resolveInitialPickerLocation(listOf(locatedLate), allPhotos, groups),
        )

        // 2. Unlocated photo with timestamp picks the chronologically nearest located photo.
        assertEquals(
            Wgs84(35.6812, 139.7671),
            resolveInitialPickerLocation(listOf(unlocatedNearLate), allPhotos, groups),
        )

        // 3. Unlocated photo without timestamp falls back to first place group center.
        assertEquals(
            groups.first().center,
            resolveInitialPickerLocation(listOf(unlocatedNoTime), allPhotos, groups),
        )

        // 4. Trip with zero located photos returns null.
        assertNull(resolveInitialPickerLocation(listOf(unlocatedNoTime), listOf(unlocatedNoTime), emptyList()))
    }

    private fun samplePhoto(id: Long, millis: Long?, lat: Double?, lon: Double?) = TripPhoto(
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
