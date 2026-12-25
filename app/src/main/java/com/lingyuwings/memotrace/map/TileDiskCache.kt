package com.lingyuwings.memotrace.map

import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption

internal const val MAP_CACHE_LIMIT_MIB = 128
internal const val MAX_TILE_BYTES = 2 * 1024 * 1024
internal data class TileKey(val sourceId: String, val z: Int, val x: Int, val y: Int)

/** A single LRU budget for the app-managed raster sources. All file operations run on IO. */
internal class TileDiskCache(
    private val root: File,
    private val limit: Long = MAP_CACHE_LIMIT_MIB * 1024L * 1024L,
) {
    private val entries = LinkedHashMap<File, Long>(16, 0.75f, true)
    private var bytes = 0L
    private var indexed = false
    @Volatile var generation = 0L
        private set

    private fun file(key: TileKey) = File(root, "${key.sourceId}/${key.z}/${key.x}/${key.y}.tile")

    private fun loadIndex() {
        if (indexed) return
        root.walkTopDown().filter { it.isFile && it.extension == "tile" }
            .sortedBy { it.lastModified() }
            .forEach { tile ->
                val size = tile.length()
                if (size in 1L..MAX_TILE_BYTES.toLong()) {
                    entries[tile] = size
                    bytes += size
                } else {
                    tile.delete()
                }
            }
        trim()
        indexed = true
    }

    private fun pruneEmptyParents(file: File) {
        var dir = file.parentFile
        while (dir != null && dir != root) {
            if (!dir.delete()) break
            dir = dir.parentFile
        }
    }

    private fun trim() {
        val iterator = entries.iterator()
        while (bytes > limit && iterator.hasNext()) {
            val (tile, length) = iterator.next()
            if (tile.delete() || !tile.exists()) {
                iterator.remove()
                bytes -= length
                pruneEmptyParents(tile)
            }
        }
    }

    @Synchronized fun sizeBytes(): Long {
        loadIndex()
        return bytes
    }

    @Synchronized fun read(key: TileKey): ByteArray? {
        loadIndex()
        val tile = file(key)
        val expected = entries[tile] ?: return null
        if (tile.length() == expected) {
            try {
                val data = tile.readBytes()
                tile.setLastModified(System.currentTimeMillis())
                return data
            } catch (_: IOException) {
                // Android may evict a cache entry between lookup and read.
            }
        }
        remove(key)
        return null
    }

    @Synchronized fun remove(key: TileKey) {
        val tile = file(key)
        bytes -= entries.remove(tile) ?: 0L
        tile.delete()
        pruneEmptyParents(tile)
    }

    @Synchronized fun put(key: TileKey, data: ByteArray, requestedGeneration: Long = generation): Boolean {
        if (requestedGeneration != generation || data.size !in 1..MAX_TILE_BYTES || data.size > limit) return false
        loadIndex()
        val target = file(key)
        val dir = target.parentFile ?: return false
        if (!dir.mkdirs() && !dir.isDirectory) return false
        val temporary = File(dir, "${key.y}.tmp")
        try {
            temporary.writeBytes(data)
            Files.move(temporary.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
            val size = data.size.toLong()
            bytes += size - (entries.put(target, size) ?: 0L)
            trim()
            return target in entries
        } catch (_: IOException) {
            return false
        } finally {
            temporary.delete()
        }
    }

    @Synchronized fun clear() {
        generation++
        root.walkBottomUp().forEach { item ->
            when {
                item.isDirectory && item != root -> item.delete()
                item.extension == "tile" || item.extension == "tmp" -> item.delete()
            }
        }
        entries.clear()
        indexed = false
        bytes = 0L
    }
}
