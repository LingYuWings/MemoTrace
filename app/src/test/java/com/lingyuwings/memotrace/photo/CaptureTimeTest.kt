package com.lingyuwings.memotrace.photo

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId

class CaptureTimeTest {
    private val shanghai = ZoneId.of("Asia/Shanghai")

    @Test
    fun exifOffsetSortsByInstantWhileDisplayKeepsLocalTime() {
        val newYork = checkNotNull(parseCaptureTime("2025:01:01 09:00:00", "-05:00", null, shanghai))
        val china = checkNotNull(parseCaptureTime("2025:01:01 20:00:00", "+08:00", null, shanghai))

        assertTrue(china.millis < newYork.millis)
        assertEquals("2025-01-01 09:00:00", newYork.text)
        assertEquals("-05:00", newYork.exifOffset)
    }

    @Test
    fun missingOffsetUsesTripZoneForSortKey() {
        val capture = checkNotNull(parseCaptureTime("2025:01:01 08:00:00", null, null, shanghai))

        assertEquals(1735689600000L, capture.millis)
        assertEquals("2025-01-01 08:00:00", capture.text)
        assertNull(capture.exifOffset)
    }

    @Test
    fun invalidOffsetKeepsOtherwiseValidOriginalTime() {
        val capture = checkNotNull(parseCaptureTime("2025:01:01 08:00:00", "+25:00", null, shanghai))

        assertEquals(1735689600000L, capture.millis)
        assertNull(capture.exifOffset)
    }

    @Test
    fun invalidExifDateCanFallBackToExplicitSystemCaptureDate() {
        val capture = checkNotNull(
            parseCaptureTime("2025:02:29 01:00:00", "+08:00", 1735689600000L, shanghai),
        )

        assertEquals("2025-01-01 08:00:00", capture.text)
        assertEquals(CaptureTimeSource.MEDIA, capture.source)
    }

    @Test
    fun absentMetadataLeavesCaptureTimeUnknown() {
        assertNull(parseCaptureTime("0000:00:00 00:00:00", null, null, shanghai))
    }
}
