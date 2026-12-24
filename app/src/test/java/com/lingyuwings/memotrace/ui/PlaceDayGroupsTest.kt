package com.lingyuwings.memotrace.ui

import com.lingyuwings.memotrace.map.buildPhotoPlaceGroups
import com.lingyuwings.memotrace.photo.TripPhoto
import com.lingyuwings.memotrace.trip.TripNote
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaceDayGroupsTest {
    private val zone = ZoneId.of("Asia/Shanghai")

    private fun photo(
        id: Long,
        date: LocalDate?,
        hour: Int = 9,
        minute: Int = 0,
        lat: Double = 30.25900,
        lon: Double = 120.14800,
        thumb: String = "p$id.jpg",
    ): TripPhoto {
        val millis = date?.let {
            ZonedDateTime.of(it.year, it.monthValue, it.dayOfMonth, hour, minute, 0, 0, zone)
                .toInstant()
                .toEpochMilli()
        }
        val text = date?.let { "%s %02d:%02d:00".format(it, hour, minute) }
        return TripPhoto(
            tripId = 1,
            sourceUri = "content://mock/$id",
            contentHash = id.toString().padStart(64, '0'),
            thumbnailFileName = thumb,
            capturedAtMillis = millis,
            capturedAtText = text,
            captureTimeSource = if (date != null) "EXIF" else null,
            captureOffset = if (date != null) "+08:00" else null,
            originalLatitude = lat,
            originalLongitude = lon,
            id = id,
        )
    }

    @Test
    fun groupsPlacesAscendingByDayWithUnknownDateLastAndStrategyARevisit() {
        val day1 = LocalDate.of(2026, 10, 1)
        val day2 = LocalDate.of(2026, 10, 2)
        // Hotel revisited on Day 1 evening and Day 2 morning; Temple visited Day 1 morning.
        val photos = listOf(
            photo(1, day1, hour = 9, lat = 30.24000, lon = 120.14000), // Temple
            photo(2, day1, hour = 18, lat = 30.25900, lon = 120.14800), // Hotel D1 a
            photo(3, day1, hour = 19, lat = 30.25910, lon = 120.14810), // Hotel D1 b
            photo(4, day2, hour = 8, lat = 30.25905, lon = 120.14805), // Hotel D2 a
            photo(5, day2, hour = 11, lat = 30.28000, lon = 120.17000), // Park D2
            photo(6, null, lat = 30.30000, lon = 120.20000), // Undated spot
        )
        val groups = buildPhotoPlaceGroups(photos)
        assertEquals(4, groups.size)

        val hotelKey = groups.first { it.photos.any { p -> p.id == 2L } }.key
        val hotelNoteD1 = TripNote(1, day1.toString(), "入住很安静", id = 1, placeGroupKey = hotelKey)
        val hotelNoteD2 = TripNote(1, day2.toString(), "早餐不错", id = 2, placeGroupKey = hotelKey)
        val unlinkedDay3 = TripNote(1, LocalDate.of(2026, 10, 3).toString(), "返程随笔", id = 3)

        val sections = groupPlacesByDay(groups, listOf(hotelNoteD2, hotelNoteD1, unlinkedDay3))
        assertEquals(4, sections.size)

        // Day 1: Temple (09:00) -> Hotel (18:00, 19:00)
        assertEquals(day1, sections[0].date)
        assertEquals(1, sections[0].dayNumber)
        assertEquals(listOf(listOf(1L), listOf(2L, 3L)), sections[0].visits.map { v -> v.dayPhotos.map { it.id } })
        assertEquals(listOf("p2.jpg", "p3.jpg"), sections[0].visits[1].collageThumbnails)
        assertEquals(60L, sections[0].visits[1].dayStay?.minutes)
        assertEquals(listOf(hotelNoteD1), sections[0].visits[1].notesForDay)
        assertEquals(2, sections[0].visits[1].totalPlaceNotes)

        // Day 2: Hotel (08:00) -> Park (11:00)
        assertEquals(day2, sections[1].date)
        assertEquals(2, sections[1].dayNumber)
        assertEquals(listOf(listOf(4L), listOf(5L)), sections[1].visits.map { v -> v.dayPhotos.map { it.id } })
        assertEquals(listOf("p4.jpg"), sections[1].visits[0].collageThumbnails)
        assertNull(sections[1].visits[0].dayStay)
        assertEquals(listOf(hotelNoteD2), sections[1].visits[0].notesForDay)
        assertEquals(2, sections[1].visits[0].totalPlaceNotes)

        // Day 3: unlinked trip note only
        assertEquals(LocalDate.of(2026, 10, 3), sections[2].date)
        assertEquals(3, sections[2].dayNumber)
        assertTrue(sections[2].visits.isEmpty())
        assertEquals(listOf(unlinkedDay3), sections[2].unlinkedNotes)

        // Unknown date section placed last
        assertNull(sections[3].date)
        assertNull(sections[3].dayNumber)
        assertEquals(listOf(6L), sections[3].visits.single().dayPhotos.map { it.id })
    }

    @Test
    fun resolvesNotesByExactKeyThenSpatialFallbackAndLeavesUnmatchedUnlinked() {
        val day = LocalDate.of(2026, 10, 1)
        val groupA = buildPhotoPlaceGroups(listOf(photo(10, day, lat = 30.25900, lon = 120.14800))).single()
        val exact = TripNote(1, day.toString(), "exact", id = 1, placeGroupKey = groupA.key)
        // Old group key no longer exists, but anchor is ~30m away -> spatial fallback attaches to groupA.
        val spatial = TripNote(
            1,
            day.toString(),
            "spatial",
            id = 2,
            placeGroupKey = "group-deleted",
            anchorLatitude = 30.25920,
            anchorLongitude = 120.14815,
        )
        val farAway = TripNote(
            1,
            day.toString(),
            "far",
            id = 3,
            placeGroupKey = "group-gone",
            anchorLatitude = 31.23000,
            anchorLongitude = 121.47000,
        )
        val plain = TripNote(1, day.toString(), "plain", id = 4)

        val resolved = resolvePlaceNotes(listOf(groupA), listOf(farAway, spatial, plain, exact))
        assertEquals(listOf(exact, spatial), resolved.byGroupKey[groupA.key])
        assertEquals(listOf(farAway, plain), resolved.unlinked)
    }
}
