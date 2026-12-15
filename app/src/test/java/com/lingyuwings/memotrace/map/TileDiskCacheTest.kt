package com.lingyuwings.memotrace.map

import java.io.File
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class TileDiskCacheTest {
    @get:Rule val directory = TemporaryFolder()
    private val a = TileKey("osm-standard", 3, 0, 0)
    private val b = TileKey("osm-standard", 3, 1, 0)
    private val c = TileKey("esri-street", 3, 1, 0)
    private val payload = byteArrayOf(1, 2, 3)

    @Test fun evictsLeastRecentlyReadTileAcrossSourcesAndEnforcesLimitAfterRestart() {
        val cache = TileDiskCache(directory.root, 6)
        cache.put(a, payload)
        cache.put(b, payload)
        assertArrayEquals(payload, cache.read(a))
        cache.put(c, payload)
        assertEquals(6L, cache.sizeBytes())
        assertNull(cache.read(b))
        assertArrayEquals(payload, cache.read(a))
        assertArrayEquals(payload, cache.read(c))
        val restarted = TileDiskCache(directory.root, 3)
        assertEquals(3L, restarted.sizeBytes())
        assertEquals(1, directory.root.walkTopDown().count { it.extension == "tile" })
    }

    @Test fun clearInvalidatesInflightWritesAndAllowsRefetchWithoutTouchingOtherFiles() {
        val cache = TileDiskCache(directory.root, 8)
        val other = File(directory.root, "unrelated").apply { writeText("keep") }
        val epoch = cache.generation
        cache.put(a, payload)
        cache.clear()
        assertFalse(cache.put(b, payload, epoch))
        assertEquals(0L, cache.sizeBytes())
        assertNull(cache.read(a))
        assertTrue(cache.put(a, payload))
        assertArrayEquals(payload, cache.read(a))
        assertTrue(other.isFile)
    }

    @Test fun rejectsOversizeEntriesAndHandlesFilesRemovedByAndroid() {
        val cache = TileDiskCache(directory.root, 3)
        assertFalse(cache.put(a, ByteArray(4)))
        assertTrue(cache.put(a, payload))
        directory.root.walkTopDown().first { it.extension == "tile" }.delete()
        assertNull(cache.read(a))
        assertEquals(0L, cache.sizeBytes())
    }
}
