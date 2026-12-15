package com.lingyuwings.memotrace.map

import com.lingyuwings.memotrace.photo.TripPhoto
import com.lingyuwings.memotrace.trip.PlaceGroupLabel
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TrailItineraryTest {
    @Test fun thousandsOfPhotosWithinOneStopKeepItsCenterAndChronologicalCover() {
        val photos = (1L..5000L).map { id ->
            photo(id, "2026-02-02", if (id % 2 == 0L) 0.0001 else -0.0001)
        }
        val group = buildPhotoPlaceGroups(photos.reversed()).single()
        assertTrue(kotlin.math.abs(group.center.longitude) < 1e-9)
        assertEquals(1L, group.coverPhoto.id)
        assertEquals(5000, group.photos.size)
    }

    @Test fun longItineraryCanSeekToEveryLegWithoutRebuildingTheCompletedPaths() {
        val legs = (1L..2000L).map { id ->
            val a = Wgs84(0.0, (id % 2).toDouble())
            val b = Wgs84(0.0, 1.0 - a.longitude)
            val segment = PhotoSegment(id, a, id + 1, b, distanceBetween(a, b))
            PlaybackLeg(segment, listOf(RoutePoint(0.0, a.longitude), RoutePoint(0.0, b.longitude)), "", "")
        }
        val schedule = buildPlaybackSchedule(legs)
        for (i in schedule.entries.indices.reversed()) {
            val t = schedule.entries[i].startMs
            val a = samplePlaybackFrame(schedule, t)!!
            val b = samplePlaybackFrame(schedule, t + 1)!!
            assertEquals(i, a.currentLegIndex)
            assertEquals(i, a.completedLines.size)
            assertTrue(a.completedLines === b.completedLines)
            if (i > 0) assertTrue(a.completedLines.last().last() == a.headPoint)
        }
    }

    private fun photo(id: Long, date: String?, x: Double?) = TripPhoto(
        tripId = 1, id = id, sourceUri = "sample", contentHash = "sample-$id", thumbnailFileName = "$id.png",
        capturedAtMillis = date?.let { id }, capturedAtText = date?.let { "$it 01:00:00" },
        captureTimeSource = null, captureOffset = null, originalLatitude = x?.let { 0.0 }, originalLongitude = x,
    )

    @Test fun dayFilterDoesNotConnectAcrossMidnightAndKeepsExistingPlaceIdentity() {
        val first = "2026-01-01"
        val second = "2026-01-02"
        val photos = listOf(
            photo(1, first, 0.0), photo(2, first, null), photo(3, first, 1.0),
            photo(4, second, 1.0), photo(5, second, 2.0), photo(6, null, 3.0),
        )
        val groups = buildPhotoPlaceGroups(photos).map { it.copy(customName = "地点${it.index}", note = "备注") }
        val all = buildTrailItinerary(photos, groups, null)
        val day = buildTrailItinerary(photos, groups, LocalDate.parse(second))
        assertEquals(2, all.segments.size)
        assertEquals(2, all.excludedCount)
        assertEquals(1, day.segments.size)
        assertEquals(4L, day.segments.single().fromId)
        assertEquals(5L, day.segments.single().toId)
        assertEquals(groups[1].key, day.groups.first().key)
        assertEquals("备注", day.groups.first().note)
        assertEquals(4L, day.groups.first().coverPhoto.id)
        assertEquals(0, day.excludedCount)
        assertEquals(1, buildTrailItinerary(photos, groups, LocalDate.parse(first)).excludedCount)
    }

    @Test fun singleStopHasMarkerAndNoPhantomLeg() {
        val photos = listOf(photo(1, "2026-02-02", 0.0), photo(2, "2026-02-03", 1.0))
        val day = buildTrailItinerary(photos, buildPhotoPlaceGroups(photos), LocalDate.of(2026, 2, 2))
        assertEquals(1, day.groups.size)
        assertTrue(day.segments.isEmpty())
        assertNull(samplePlaybackFrame(buildPlaybackSchedule(emptyList()), 0))
    }

    @Test fun aMovedPlaceKeepsItsLabelAndCannotLoseALegToAnEarlierNearbyPhoto() {
        val photos = listOf(
            photo(1, "2026-02-02", 0.0),
            photo(2, "2026-02-02", 1.0),
            photo(3, "2026-02-02", 2.0),
        )
        // The user moves the named second stop. Its previous anchor now matches the first.
        val label = PlaceGroupLabel(1, "group-2", "第二站", 0.0, 0.0, id = 12)
        val groups = buildPhotoPlaceGroups(photos, listOf(label))
        assertEquals(listOf("group-1", "group-2", "group-3"), groups.map { it.key })
        assertEquals("第二站", groups[1].customName)
        assertEquals(2, buildTrailItinerary(photos, groups, null).segments.size)
    }

    @Test fun reducedMotionAdvancesToExactArrivalsAndSeekingBackRestoresTheRightStop() {
        val points = (0..3).map { RoutePoint(0.0, it.toDouble()) }
        val legs = points.zipWithNext().mapIndexed { i, (a, b) ->
            val segment = PhotoSegment(i.toLong(), Wgs84(0.0, a.longitude), i + 1L, Wgs84(0.0, b.longitude), 1.0)
            PlaybackLeg(segment, listOf(a, b), "from$i", "to$i")
        }
        val schedule = buildFixedPlaybackSchedule(legs, 1000, 200)
        assertEquals(1000L, schedule.nextStopMs(0))
        assertEquals(2200L, schedule.nextStopMs(1000))
        assertEquals(3400L, schedule.nextStopMs(2399))
        assertEquals(0L, schedule.nextStopMs(3400))
        val arrived = samplePlaybackFrame(schedule, schedule.nextStopMs(1000))!!
        assertEquals(2L, arrived.stationPhotoId)
        assertTrue(arrived.atStop)
        assertTrue(arrived.headPoint == points[2])
        val rewind = samplePlaybackFrame(schedule, 150)!!
        assertTrue(rewind.isSeekFrom(arrived.elapsedMs))
        assertTrue(rewind.completedLines.isEmpty())
        assertEquals(0L, samplePlaybackFrame(schedule, 0)!!.stationPhotoId)
        assertEquals(3L, samplePlaybackFrame(schedule, 3400)!!.stationPhotoId)
    }
}
