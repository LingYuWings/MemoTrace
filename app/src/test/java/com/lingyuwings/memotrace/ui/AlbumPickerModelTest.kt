package com.lingyuwings.memotrace.ui

import com.lingyuwings.memotrace.R
import com.lingyuwings.memotrace.photo.LibraryImage
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AlbumPickerModelTest {
    private val zone = ZoneId.of("Asia/Shanghai")

    private fun image(
        id: Long,
        date: LocalDate?,
        hour: Int = 12,
        bucketId: String? = "b1",
        bucketName: String? = "Camera",
    ): LibraryImage {
        val millis = date?.let {
            ZonedDateTime.of(it.year, it.monthValue, it.dayOfMonth, hour, 0, 0, 0, zone)
                .toInstant()
                .toEpochMilli()
        }
        return LibraryImage(
            id = id,
            contentUri = "content://media/external/images/media/$id",
            takenAtMillis = millis,
            bucketId = bucketId,
            bucketName = bucketName,
        )
    }

    @Test
    fun groupsLibraryImagesNewestToOldestWithUnknownLast() {
        val d1 = LocalDate.of(2026, 12, 1)
        val d2 = LocalDate.of(2026, 12, 6)
        val input = listOf(
            image(1L, d1, hour = 9),
            image(2L, null),
            image(3L, d2, hour = 10),
            image(4L, d2, hour = 18),
            image(5L, d1, hour = 15),
        )
        val groups = LibraryCatalog(input) { it.toString() }.gridFor(ALL_ALBUMS_KEY, zone).days
        assertEquals(3, groups.size)
        assertEquals(d2, groups[0].date)
        assertEquals(listOf(4L, 3L), groups[0].images.map { it.id })
        assertEquals(d1, groups[1].date)
        assertEquals(listOf(5L, 1L), groups[1].images.map { it.id })
        assertNull(groups[2].date)
        assertEquals(listOf(2L), groups[2].images.map { it.id })
    }

    @Test
    fun buildsAlbumsWithAllFirstAndCameraPrioritized() {
        val d = LocalDate.of(2026, 12, 6)
        val list = listOf(
            image(1L, d, 10, "wx", "WeiXin"),
            image(2L, d, 11, "wx", "WeiXin"),
            image(3L, d, 12, "wx", "WeiXin"),
            image(4L, d, 13, "cam", "Camera"),
            image(5L, d, 14, "jp", "日本旅行"),
        )
        val labels = mapOf(
            R.string.album_all_photos to "全部照片",
            R.string.album_camera to "相机",
            R.string.album_wechat to "微信",
        )
        val catalog = LibraryCatalog(list, labels::getValue)
        val albums = catalog.albums
        assertEquals(4, albums.size)
        assertEquals(ALL_ALBUMS_KEY, albums[0].key)
        assertEquals("全部照片", albums[0].displayName)
        assertEquals(5, albums[0].count)
        assertEquals(5L, albums[0].coverImage?.id)

        // Camera album prioritized right after All Photos even with fewer items than WeChat.
        assertEquals("cam", albums[1].key)
        assertEquals("相机", albums[1].displayName)
        assertEquals("wx", albums[2].key)
        assertEquals("微信", albums[2].displayName)
        assertEquals("jp", albums[3].key)
        assertEquals("日本旅行", albums[3].displayName)

        assertEquals(3, catalog.gridFor("wx", zone).orderedIds.size)
        assertEquals(5, catalog.gridFor(ALL_ALBUMS_KEY, zone).orderedIds.size)
    }

    @Test
    fun folderOrderAndDragIndicesStayStableWithTiesAndUndatedPhotos() {
        val day = LocalDate.of(2026, 12, 6)
        val images = listOf(
            image(1, null, bucketId = null),
            image(2, day, bucketId = null),
            image(3, day, bucketId = "cam"),
            image(4, day, bucketId = null),
            image(5, null, bucketId = null),
        )
        val catalog = LibraryCatalog(images) { it.toString() }
        val grid = catalog.gridFor(UNKNOWN_ALBUM_KEY, zone)
        val ordered = grid.orderedIds
        assertEquals(listOf(4L, 3L, 2L, 5L, 1L), catalog.byId.keys.toList())
        assertEquals(2, grid.indexById[5L])
        assertTrue(catalog.gridFor("absent", zone).days.isEmpty())
        assertEquals(listOf(4L, 2L, 5L, 1L), ordered)
        assertEquals(listOf(3L, 1L, 5L, 2L), applyDragSelectionRange(ordered, listOf(3), 3, 1, true).selectedIds)
    }

    @Test
    fun appliesDragSelectionForwardBackwardDeselectAndRespectsCap() {
        val ordered = listOf(10L, 20L, 30L, 40L, 50L)

        val forward = applyDragSelectionRange(
            orderedIds = ordered,
            initialSelection = listOf(10L),
            anchorIndex = 1,
            currentIndex = 3,
            selectMode = true,
            maxSelection = 10,
        )
        assertEquals(listOf(10L, 20L, 30L, 40L), forward.selectedIds)
        assertFalse(forward.hitLimit)

        // Sliding upward (reverse) respects cap starting from anchor toward current.
        val reverseCapped = applyDragSelectionRange(
            orderedIds = ordered,
            initialSelection = emptyList(),
            anchorIndex = 4,
            currentIndex = 1,
            selectMode = true,
            maxSelection = 2,
        )
        assertEquals(listOf(50L, 40L), reverseCapped.selectedIds)
        assertTrue(reverseCapped.hitLimit)

        // Deselect mode removes inclusive range without touching items outside range.
        val deselect = applyDragSelectionRange(
            orderedIds = ordered,
            initialSelection = listOf(10L, 20L, 30L, 40L, 50L),
            anchorIndex = 3,
            currentIndex = 1,
            selectMode = false,
            maxSelection = 10,
        )
        assertEquals(listOf(10L, 50L), deselect.selectedIds)
        assertFalse(deselect.hitLimit)

        // Default maxSelection is unlimited so trips can select > 200 photos cleanly.
        val manyIds = (1L..350L).toList()
        val unlimited = applyDragSelectionRange(
            orderedIds = manyIds,
            initialSelection = emptyList(),
            anchorIndex = 0,
            currentIndex = manyIds.lastIndex,
            selectMode = true,
        )
        assertEquals(350, unlimited.selectedIds.size)
        assertFalse(unlimited.hitLimit)
    }

    @Test
    fun filtersCrossMonthCrossYearLeapYearAndSingleDayRanges() {
        val images = listOf(
            image(1L, LocalDate.of(2024, 2, 28), hour = 10),
            image(2L, LocalDate.of(2024, 2, 29), hour = 12),
            image(3L, LocalDate.of(2024, 3, 1), hour = 14),
            image(4L, LocalDate.of(2025, 12, 31), hour = 18),
            image(5L, LocalDate.of(2026, 1, 1), hour = 9),
            image(6L, LocalDate.of(2026, 1, 2), hour = 20),
            image(7L, LocalDate.of(2026, 4, 29), hour = 10),
            image(8L, LocalDate.of(2026, 5, 1), hour = 10),
            image(9L, LocalDate.of(2026, 5, 3), hour = 10),
            image(10L, null),
        )
        val grid = LibraryCatalog(images) { it.toString() }.gridFor(ALL_ALBUMS_KEY, zone)
        assertEquals(AlbumDateRange(LocalDate.of(2024, 2, 28), LocalDate.of(2026, 5, 3)), grid.dateBounds)

        // Reverse argument order normalizes cleanly.
        val crossMonth = AlbumDateRange.of(LocalDate.of(2026, 5, 3), LocalDate.of(2026, 4, 29))
        assertEquals(3, grid.countInRange(crossMonth))
        assertEquals(listOf(9L, 8L, 7L), grid.photoIdsInRange(crossMonth))
        assertEquals(listOf(9L, 8L, 7L), grid.filterByDateRange(crossMonth).orderedIds)

        val crossYear = AlbumDateRange(LocalDate.of(2025, 12, 31), LocalDate.of(2026, 1, 2))
        assertEquals(listOf(6L, 5L, 4L), grid.filterByDateRange(crossYear).orderedIds)

        val leapYear = AlbumDateRange(LocalDate.of(2024, 2, 28), LocalDate.of(2024, 3, 1))
        assertEquals(listOf(3L, 2L, 1L), grid.filterByDateRange(leapYear).orderedIds)

        val singleDay = AlbumDateRange(LocalDate.of(2024, 2, 29), LocalDate.of(2024, 2, 29))
        assertEquals(1, grid.countInRange(singleDay))
        assertEquals(listOf(2L), grid.filterByDateRange(singleDay).orderedIds)

        // Unfiltered returns the grid unchanged.
        assertEquals(grid.orderedIds, grid.filterByDateRange(null).orderedIds)
    }

    @Test
    fun handlesUndatedAndMixedAlbumsWithoutLosingExistingSelections() {
        val undatedOnly = LibraryCatalog(
            listOf(image(1L, null), image(2L, null)),
        ) { it.toString() }.gridFor(ALL_ALBUMS_KEY, zone)
        assertNull(undatedOnly.dateBounds)
        assertTrue(undatedOnly.consecutiveDateClusters.isEmpty())
        val emptyFiltered = undatedOnly.filterByDateRange(
            AlbumDateRange(LocalDate.of(2026, 5, 1), LocalDate.of(2026, 5, 3)),
        )
        assertTrue(emptyFiltered.days.isEmpty())
        assertTrue(emptyFiltered.orderedIds.isEmpty())

        val mixed = LibraryCatalog(
            listOf(
                image(1L, LocalDate.of(2026, 5, 1)),
                image(2L, LocalDate.of(2026, 5, 2)),
                image(3L, null),
            ),
        ) { it.toString() }.gridFor(ALL_ALBUMS_KEY, zone)
        val range = AlbumDateRange(LocalDate.of(2026, 5, 1), LocalDate.of(2026, 5, 2))
        val rangeIds = mixed.photoIdsInRange(range)
        assertEquals(listOf(2L, 1L), rangeIds)

        // Adding and removing a range preserves the previously chosen undated photo.
        val added = applyDateRangeSelection(rangeIds, listOf(3L, 1L), select = true)
        assertEquals(listOf(3L, 1L, 2L), added)
        val removed = applyDateRangeSelection(rangeIds, added, select = false)
        assertEquals(listOf(3L), removed)
    }

    @Test
    fun detectsConsecutiveDateClustersAcrossMonthsNewestFirstWithCap() {
        val images = buildList {
            var nextId = 1L
            // Generate 7 separated 2-day clusters to verify limit = 6 and newest-first order.
            val bases = listOf(
                LocalDate.of(2026, 12, 1),
                LocalDate.of(2026, 11, 1),
                LocalDate.of(2026, 10, 1),
                LocalDate.of(2026, 9, 1),
                LocalDate.of(2026, 8, 1),
                LocalDate.of(2026, 4, 30), // crosses into May 1
                LocalDate.of(2025, 12, 31), // crosses into 2026-01-01
            )
            for (start in bases) {
                add(image(nextId++, start))
                add(image(nextId++, start.plusDays(1)))
            }
            // Isolated single day should not form a cluster.
            add(image(nextId++, LocalDate.of(2026, 6, 15)))
            // Undated photo should be ignored safely.
            add(image(nextId, null))
        }
        val grid = LibraryCatalog(images) { it.toString() }.gridFor(ALL_ALBUMS_KEY, zone)
        val clusters = grid.consecutiveDateClusters
        assertEquals(6, clusters.size)
        assertEquals(AlbumDateRange(LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 2)), clusters[0].range)
        assertEquals(2, clusters[0].activeDays)
        assertEquals(2, clusters[0].photoCount)
        assertEquals(AlbumDateRange(LocalDate.of(2026, 4, 30), LocalDate.of(2026, 5, 1)), clusters[5].range)

        // Increasing limit includes the cross-year cluster too.
        val allClusters = detectConsecutiveDateClusters(grid.days, limit = 10)
        assertEquals(7, allClusters.size)
        assertEquals(AlbumDateRange(LocalDate.of(2025, 12, 31), LocalDate.of(2026, 1, 1)), allClusters[6].range)
    }

    @Test
    fun partialAccessAndAlbumIntersectionWithActiveRangeWorkCleanly() {
        val singlePhoto = LibraryCatalog(listOf(image(1L, LocalDate.of(2026, 5, 1)))) { it.toString() }
            .gridFor(ALL_ALBUMS_KEY, zone)
        assertTrue(singlePhoto.consecutiveDateClusters.isEmpty())
        assertEquals(AlbumDateRange(LocalDate.of(2026, 5, 1), LocalDate.of(2026, 5, 1)), singlePhoto.dateBounds)

        val scattered = LibraryCatalog(
            listOf(image(1L, LocalDate.of(2026, 5, 1)), image(2L, LocalDate.of(2026, 5, 3))),
        ) { it.toString() }.gridFor(ALL_ALBUMS_KEY, zone)
        assertTrue(scattered.consecutiveDateClusters.isEmpty())

        val twoConsecutive = LibraryCatalog(
            listOf(image(1L, LocalDate.of(2026, 5, 1)), image(2L, LocalDate.of(2026, 5, 2))),
        ) { it.toString() }.gridFor(ALL_ALBUMS_KEY, zone)
        assertEquals(1, twoConsecutive.consecutiveDateClusters.size)

        val multiAlbum = LibraryCatalog(
            listOf(
                image(1L, LocalDate.of(2026, 5, 1), bucketId = "cam", bucketName = "Camera"),
                image(2L, LocalDate.of(2026, 5, 2), bucketId = "wx", bucketName = "WeiXin"),
            ),
        ) { it.toString() }
        val mayFirstOnly = AlbumDateRange(LocalDate.of(2026, 5, 1), LocalDate.of(2026, 5, 1))
        assertEquals(listOf(1L), multiAlbum.gridFor("cam", zone).filterByDateRange(mayFirstOnly).orderedIds)
        assertTrue(multiAlbum.gridFor("wx", zone).filterByDateRange(mayFirstOnly).days.isEmpty())
    }

    @Test
    fun dragSelectionOnFilteredGridPreservesSelectionsOutsideRange() {
        val images = listOf(
            image(1L, LocalDate.of(2026, 4, 28)),
            image(2L, LocalDate.of(2026, 4, 29)),
            image(3L, LocalDate.of(2026, 4, 30)),
            image(4L, LocalDate.of(2026, 5, 1)),
            image(5L, LocalDate.of(2026, 5, 2)),
        )
        val filtered = LibraryCatalog(images) { it.toString() }
            .gridFor(ALL_ALBUMS_KEY, zone)
            .filterByDateRange(AlbumDateRange(LocalDate.of(2026, 4, 29), LocalDate.of(2026, 5, 1)))
        // Newest-first order inside range: 4, 3, 2
        assertEquals(listOf(4L, 3L, 2L), filtered.orderedIds)
        assertEquals(0, filtered.indexById[4L])
        assertEquals(2, filtered.indexById[2L])

        // Existing selection contains out-of-range IDs 1 and 5.
        val initial = listOf(1L, 5L)
        val draggedSelect = applyDragSelectionRange(
            orderedIds = filtered.orderedIds,
            initialSelection = initial,
            anchorIndex = 0,
            currentIndex = 1,
            selectMode = true,
        )
        assertEquals(listOf(1L, 5L, 4L, 3L), draggedSelect.selectedIds)

        val draggedDeselect = applyDragSelectionRange(
            orderedIds = filtered.orderedIds,
            initialSelection = draggedSelect.selectedIds,
            anchorIndex = 0,
            currentIndex = 2,
            selectMode = false,
        )
        assertEquals(listOf(1L, 5L), draggedDeselect.selectedIds)
    }
}
