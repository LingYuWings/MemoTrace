package com.lingyuwings.memotrace.ui

import com.lingyuwings.memotrace.map.buildPhotoPlaceGroups
import com.lingyuwings.memotrace.photo.TripPhoto
import com.lingyuwings.memotrace.photo.TripPhotoPreview
import com.lingyuwings.memotrace.trip.PlaceGroupLabel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class JournalTest {
    private val original = TripPhoto(
        1, "", "hash", "a.jpg", 0, "1970-01-01 08:00:00", "EXIF", "+08:00",
        0.0, 0.0, id = 4,
    )

    @Test
    fun stayUsesFirstAndLastKnownTimesAndKeepsNoteWithoutName() {
        val earlier = original.copy(id = 8, capturedAtMillis = -32_400_000, capturedAtText = "1969-12-31 23:00:00")
        val unknown = original.copy(id = 12, capturedAtMillis = null, capturedAtText = null)
        val photos = listOf(original, earlier, unknown)
        val label = PlaceGroupLabel(1, "group-4", "", 0.0, 0.0, note = "停留")
        val group = buildPhotoPlaceGroups(photos, listOf(label)).single()
        assertEquals(8L, group.coverPhoto.id)
        assertEquals("停留", group.note)
        assertNull(group.customName)
        assertEquals("1969-12-31 23:00:00", group.stay?.start)
        assertEquals("1970-01-01 08:00:00", group.stay?.end)
        assertEquals(540L, group.stay?.minutes)
        assertNull(buildPhotoPlaceGroups(listOf(original, unknown)).single().stay)
    }

    @Test
    fun missingOrSingleTimestampDoesNotImplyAStay() {
        val missing = original.copy(id = 5, capturedAtMillis = null, capturedAtText = null)
        assertNull(buildPhotoPlaceGroups(listOf(missing)).single().stay)
        assertNull(buildPhotoPlaceGroups(listOf(original)).single().stay)
        val sameSecond = original.copy(id = 6)
        assertEquals(0L, buildPhotoPlaceGroups(listOf(original, sameSecond)).single().stay?.minutes)
    }

    @Test
    fun customCoverFallsBackToCollageWhenRemoved() {
        val a = TripPhotoPreview(1, 1, "a", null, null)
        val b = TripPhotoPreview(1, 2, "b", null, null, isCover = true)
        val summaries = buildTripCardSummaries(listOf(a, b, a.copy(tripId = 2, id = 3)))
        assertEquals(listOf("b"), summaries[1L]?.collageThumbnails)
        assertEquals(2, summaries[1L]?.photoCount)
        assertEquals(listOf("a"), summaries[2L]?.collageThumbnails)
        assertEquals(listOf("a"), buildTripCardSummaries(listOf(a))[1L]?.collageThumbnails)
    }
}
