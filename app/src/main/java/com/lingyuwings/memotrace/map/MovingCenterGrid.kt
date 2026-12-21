package com.lingyuwings.memotrace.map

import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.sin

private const val MIN_INDEX_SIZE = 64

internal data class GridCell(var x: Int, var y: Int, var z: Int = 0)

/**
 * Limit nearest-center searches to adjacent cells. Build the index only after enough distinct
 * centers exist to justify it, so small trips and single-place bursts still use the cheap scan.
 * Entries use identity equality and move between buckets whenever their center crosses an edge.
 */
internal class MovingCenterGrid<T : Any, P : Any>(
    private val items: List<T>,
    private val center: (T) -> P,
    private val cell: ((P) -> GridCell)?,
    private val wrapColumns: Int = 0,
) {
    private val buckets = HashMap<GridCell, MutableList<T>>()
    // Never inserted into the map. Reuse a single lookup key instead of allocating 27 per photo.
    private val lookup = GridCell(0, 0)

    /** Return the projected cell so a newly created center can reuse the query's projection. */
    inline fun forEachNear(point: P, visit: (T) -> Unit): GridCell? {
        if (items.size < MIN_INDEX_SIZE || cell == null) {
            for (i in items.indices) visit(items[i])
            return null
        }
        if (buckets.isEmpty()) {
            for (item in items) insert(item, cell(center(item)))
        }
        val target = cell(point)
        val depth = if (wrapColumns == 0) 1 else 0
        for (col in target.x - 1..target.x + 1) {
            lookup.x = if (wrapColumns == 0) col else Math.floorMod(col, wrapColumns)
            for (y in target.y - 1..target.y + 1) {
                lookup.y = y
                for (z in target.z - depth..target.z + depth) {
                    lookup.z = z
                    val bucket = buckets[lookup] ?: continue
                    for (i in bucket.indices) visit(bucket[i])
                }
            }
        }
        return target
    }

    fun move(item: T, previous: P) {
        if (buckets.isEmpty() || cell == null) return
        val old = cell(previous)
        val next = cell(center(item))
        if (old == next) return
        val bucket = buckets.getValue(old)
        bucket.remove(item)
        if (bucket.isEmpty()) buckets.remove(old)
        insert(item, next)
    }

    fun insert(item: T, key: GridCell?) {
        if (key != null) buckets.getOrPut(key) { ArrayList(1) }.add(item)
    }
}

/** A sphere chord cannot exceed its arc. This works at the poles and across the date line. */
internal fun geographicCells(radiusMeters: Double): ((Wgs84) -> GridCell)? {
    val scale = EarthRadiusMeters / radiusMeters
    if (scale !in 0.0..(Int.MAX_VALUE - 2).toDouble()) return null
    return { point ->
        val lat = Math.toRadians(point.latitude)
        val lon = Math.toRadians(point.longitude)
        val horizontal = scale * cos(lat)
        GridCell(
            floor(horizontal * cos(lon)).toInt(),
            floor(horizontal * sin(lon)).toInt(),
            floor(scale * sin(lat)).toInt(),
        )
    }
}

/** Use equally wide columns so the last cell across the date line is at least one radius wide. */
internal fun <T : Any> pixelGrid(
    items: List<T>,
    worldSize: Double,
    radius: Double,
    center: (T) -> WorldPixel,
): MovingCenterGrid<T, WorldPixel> {
    val columns = (worldSize / radius).toInt()
    if (columns < 3 || columns == Int.MAX_VALUE) return MovingCenterGrid(items, center, null)
    val width = worldSize / columns
    return MovingCenterGrid(
        items, center,
        cell = { point -> GridCell(floor(point.x / width).toInt() % columns, floor(point.y / width).toInt()) },
        wrapColumns = columns,
    )
}
