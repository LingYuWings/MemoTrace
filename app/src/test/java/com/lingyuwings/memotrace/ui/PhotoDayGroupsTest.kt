package com.lingyuwings.memotrace.ui

import com.lingyuwings.memotrace.photo.TripPhoto
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PhotoDayGroupsTest {
    @Test
    fun groupsByDayFromOldestToNewestWithUnknownTimeLast() {
        val photos = listOf(
            samplePhoto(id = 1, millis = 1_790_991_000_000L, text = "2026-10-03 09:30:00"),
            samplePhoto(id = 2, millis = null, text = null),
            samplePhoto(id = 3, millis = 1_790_834_400_000L, text = "2026-10-01 14:00:00"),
            samplePhoto(id = 4, millis = 1_790_816_400_000L, text = "2026-10-01 09:00:00"),
            samplePhoto(id = 5, millis = 1_790_910_000_000L, text = "2026-10-02 11:00:00"),
            samplePhoto(id = 6, millis = null, text = null),
        )

        val groups = groupPhotosByDay(photos)

        assertEquals(4, groups.size)
        assertEquals(LocalDate.of(2026, 10, 1), groups[0].date)
        assertEquals(listOf(4L, 3L), groups[0].photos.map { it.id })
        assertEquals(LocalDate.of(2026, 10, 2), groups[1].date)
        assertEquals(listOf(5L), groups[1].photos.map { it.id })
        assertEquals(LocalDate.of(2026, 10, 3), groups[2].date)
        assertEquals(listOf(1L), groups[2].photos.map { it.id })
        assertNull(groups[3].date)
        assertEquals(listOf(2L, 6L), groups[3].photos.map { it.id })
    }

    @Test
    fun breaksIdenticalTimestampsByImportOrder() {
        val photos = listOf(
            samplePhoto(id = 12, millis = 1_790_816_400_000L, text = "2026-10-01 09:00:00"),
            samplePhoto(id = 5, millis = 1_790_816_400_000L, text = "2026-10-01 09:00:00"),
            samplePhoto(id = 9, millis = 1_790_816_400_000L, text = "2026-10-01 09:00:00"),
        )

        val groups = groupPhotosByDay(photos)

        assertEquals(1, groups.size)
        assertEquals(listOf(5L, 9L, 12L), groups[0].photos.map { it.id })
    }

    @Test
    fun ordersCrossTimezonePhotosOnSameLocalDateByAbsoluteInstant() {
        val newYork = samplePhoto(
            id = 1,
            millis = 1_735_740_000_000L, // 2025-01-01 09:00:00 -05:00 (UTC 14:00)
            text = "2025-01-01 09:00:00",
        )
        val shanghai = samplePhoto(
            id = 2,
            millis = 1_735_732_800_000L, // 2025-01-01 20:00:00 +08:00 (UTC 12:00)
            text = "2025-01-01 20:00:00",
        )

        val groups = groupPhotosByDay(listOf(newYork, shanghai))

        assertEquals(1, groups.size)
        assertEquals(LocalDate.of(2025, 1, 1), groups[0].date)
        assertEquals(listOf(2L, 1L), groups[0].photos.map { it.id })
    }

    @Test
    fun preservesInstantOrderAcrossDayChangesAndKeepsMalformedDatesInUnknownGroup() {
        val photos = listOf(
            samplePhoto(5, 5, "2025-03-01 10:00:00"),
            samplePhoto(1, 1, " 2025-03-01 01:02:03 "),
            samplePhoto(2, 2, "2025-02-28 23:00:00"),
            samplePhoto(7, null, "2025-02-28"),
            samplePhoto(3, 3, "2025-02-29"),
            samplePhoto(9, 9, "bad"),
            samplePhoto(4, 4, "2025-02-28 23:05:06"),
        )

        val groups = groupPhotosByDay(photos)
        assertEquals(listOf(LocalDate.of(2025, 3, 1), LocalDate.of(2025, 2, 28), null), groups.map { it.date })
        assertEquals(listOf(listOf(1L, 5L), listOf(2L, 4L), listOf(7L, 3L, 9L)), groups.map { it.photos.map { p -> p.id } })
    }

    private fun samplePhoto(id: Long, millis: Long?, text: String?) = TripPhoto(
        tripId = 1L,
        sourceUri = "content://media/$id",
        contentHash = "hash-$id",
        thumbnailFileName = "$id.jpg",
        capturedAtMillis = millis,
        capturedAtText = text,
        captureTimeSource = if (millis != null) "EXIF" else null,
        captureOffset = null,
        originalLatitude = null,
        originalLongitude = null,
        id = id,
    )
}
