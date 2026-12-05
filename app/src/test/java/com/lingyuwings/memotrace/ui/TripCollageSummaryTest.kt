package com.lingyuwings.memotrace.ui

import com.lingyuwings.memotrace.photo.TripPhotoPreview
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate

class TripCollageSummaryTest {
    @Test
    fun returnsAllThumbnailsWhenAtOrBelowLimit() {
        assertEquals(emptyList<String>(), pickCollageThumbnails(emptyList()))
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
    fun formatsSingleDaySameYearAndCrossYearRanges() {
        assertNull(formatTripDateRange(null, null))
        assertEquals(
            "2026年10月18日",
            formatTripDateRange(LocalDate.of(2026, 10, 18), LocalDate.of(2026, 10, 18)),
        )
        assertEquals(
            "2026年10月18日 – 10月22日",
            formatTripDateRange(LocalDate.of(2026, 10, 18), LocalDate.of(2026, 10, 22)),
        )
        assertEquals(
            "2025年12月30日 – 2026年1月3日",
            formatTripDateRange(LocalDate.of(2025, 12, 30), LocalDate.of(2026, 1, 3)),
        )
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
        assertEquals("2026年10月18日 – 10月19日", summaries[1L]?.dateRangeText)

        assertEquals(1, summaries[2L]?.photoCount)
        assertEquals(listOf("t2_a.jpg"), summaries[2L]?.collageThumbnails)
        assertNull(summaries[2L]?.dateRangeText)
    }
}
