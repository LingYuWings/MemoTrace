package com.lingyuwings.memotrace.ui

import com.lingyuwings.memotrace.photo.TripPhotoPreview
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TripCollageSummaryTest {
    @Test
    fun returnsAllThumbnailsWhenAtOrBelowLimit() {
        assertEquals(emptyList<String>(), pickCollageThumbnails(emptyList<String>()))
        assertEquals(listOf("a.jpg"), pickCollageThumbnails(listOf("a.jpg")))
        assertEquals(
            listOf("a.jpg", "b.jpg", "c.jpg", "d.jpg"),
            pickCollageThumbnails(listOf("a.jpg", "b.jpg", "c.jpg", "d.jpg")),
        )
    }

    @Test
    fun spreadsThumbnailsEvenlyAcrossLongTrip() {
        val files = (0 until 10).map { "p$it.jpg" }
        assertEquals(listOf("p0.jpg", "p3.jpg", "p6.jpg", "p9.jpg"), pickCollageThumbnails(files, 4))
    }

    @Test
    fun usesLocalDateExtremesAndKeepsTheCoverWhenTripsAreInterleaved() {
        val photos = (0L..9L).flatMap { i ->
            listOf(
                TripPhotoPreview(1, i, "a$i", i, "2024-03-01 00:01:00", isCover = i == 7L),
                TripPhotoPreview(2, i + 10, "b$i", i, "2024-02-29 00:02:00"),
            )
        } + listOf(
            TripPhotoPreview(1, 21, "unknown", null, "2024-01-01"),
            TripPhotoPreview(1, 22, "invalid", 11, "2024-02-30"),
            TripPhotoPreview(1, 23, "early", 12, "2024-02-29 23:50:00"),
        )
        val summaries = buildTripCardSummaries(photos)
        assertEquals(
            TripCardSummary(13, listOf("a7"), LocalDate.of(2024, 2, 29), LocalDate.of(2024, 3, 1)),
            summaries[1L],
        )
        assertEquals(listOf("b0", "b3", "b6", "b9"), summaries[2L]?.collageThumbnails)
    }

    @Test
    fun buildsSummariesPerTrip() {
        val previews = listOf(
            TripPhotoPreview(1L, 1L, "t1_a.jpg", 1000L, "2026-10-18 09:00:00"),
            TripPhotoPreview(1L, 2L, "t1_b.jpg", 2000L, "2026-10-19 18:30:00"),
            TripPhotoPreview(2L, 3L, "t2_a.jpg", null, null),
        )
        val summaries = buildTripCardSummaries(previews)
        assertEquals(2, summaries[1L]?.photoCount)
        assertEquals(listOf("t1_a.jpg", "t1_b.jpg"), summaries[1L]?.collageThumbnails)
        assertEquals(LocalDate.of(2026, 10, 18), summaries[1L]?.firstDate)
        assertEquals(LocalDate.of(2026, 10, 19), summaries[1L]?.lastDate)

        assertEquals(1, summaries[2L]?.photoCount)
        assertEquals(listOf("t2_a.jpg"), summaries[2L]?.collageThumbnails)
        assertNull(summaries[2L]?.firstDate)
        assertNull(summaries[2L]?.lastDate)
    }
}
