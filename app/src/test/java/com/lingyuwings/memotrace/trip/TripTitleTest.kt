package com.lingyuwings.memotrace.trip

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TripTitleTest {
    @Test
    fun blankTitleCannotBeSaved() {
        assertNull(normalizeTripTitle("  \n\t　"))
    }

    @Test
    fun titleKeepsInteriorSpaces() {
        assertEquals("杭州 周末", normalizeTripTitle("　杭州 周末  "))
    }
}
