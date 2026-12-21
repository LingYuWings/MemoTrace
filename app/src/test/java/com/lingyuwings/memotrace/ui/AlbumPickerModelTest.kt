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
}
