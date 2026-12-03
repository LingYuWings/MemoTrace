package com.lingyuwings.memotrace.ui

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
}
