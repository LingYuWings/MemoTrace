package com.lingyuwings.memotrace.map

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import kotlin.math.floor
import kotlin.math.roundToInt

/** The trail and location picker share the same world origin, grid and raster cache. */
internal fun DrawScope.drawMapBackdrop(
    topLeftX: Double,
    topLeftY: Double,
    tileZoom: Int,
    tileScale: Double,
    drawnTilePx: Double,
    gridColor: Color,
    sourceId: String?,
    filter: ColorFilter?,
) {
    // Subdivide world tiles so the same geographic lines stay under the trail at any
    // fractional zoom. At the next integer level today's minor lines become major lines.
    val spacing = drawnTilePx / 8.0
    val minor = gridColor.copy(alpha = gridColor.alpha * smoothCameraProgress(tileScale - 1.0).toFloat())
    val startX = floor(topLeftX / spacing).toInt()
    val endX = floor((topLeftX + size.width) / spacing).toInt()
    for (i in startX..endX) {
        val x = (i * spacing - topLeftX).toFloat()
        drawLine(if (i % 2 == 0) gridColor else minor, Offset(x, 0f), Offset(x, size.height), strokeWidth = 1f)
    }
    val startY = floor(topLeftY / spacing).toInt()
    val endY = floor((topLeftY + size.height) / spacing).toInt()
    for (i in startY..endY) {
        val y = (i * spacing - topLeftY).toFloat()
        drawLine(if (i % 2 == 0) gridColor else minor, Offset(0f, y), Offset(size.width, y), strokeWidth = 1f)
    }

    if (sourceId == null) return
    val tileCount = 1 shl tileZoom
    val minTileX = floor(topLeftX / drawnTilePx).toInt()
    val maxTileX = floor((topLeftX + size.width) / drawnTilePx).toInt()
    val minTileY = floor(topLeftY / drawnTilePx).toInt().coerceAtLeast(0)
    val maxTileY = floor((topLeftY + size.height) / drawnTilePx).toInt().coerceAtMost(tileCount - 1)
    val dstSize = IntSize(drawnTilePx.roundToInt() + 1, drawnTilePx.roundToInt() + 1)
    for (tx in minTileX..maxTileX) {
        val wrappedX = ((tx % tileCount) + tileCount) % tileCount
        val screenX = (tx * drawnTilePx - topLeftX).roundToInt()
        for (ty in minTileY..maxTileY) {
            val screenY = (ty * drawnTilePx - topLeftY).roundToInt()
            val key = TileKey(sourceId, tileZoom, wrappedX, ty)
            drawCachedTile(key, IntOffset(screenX, screenY), dstSize, filter)
        }
    }
}

/** Bridge level changes from memory only. Keep the source/language and request set unchanged. */
private fun DrawScope.drawCachedTile(key: TileKey, offset: IntOffset, dst: IntSize, filter: ColorFilter?) {
    val exact = osmTileMemoryCache.get(key)
    if (exact != null) {
        drawImage(exact.asImageBitmap(), dstOffset = offset, dstSize = dst, colorFilter = filter)
        return
    }
    // Zooming in: crop the matching part of a coarser tile without creating a bitmap.
    for (level in 1..minOf(2, key.z - 2)) {
        val divisions = 1 shl level
        val parent = TileKey(key.sourceId, key.z - level, key.x / divisions, key.y / divisions)
        val image = osmTileMemoryCache.get(parent) ?: continue
        val w = image.width / divisions
        val h = image.height / divisions
        if (w == 0 || h == 0) continue
        drawImage(
            image.asImageBitmap(),
            srcOffset = IntOffset(key.x % divisions * w, key.y % divisions * h),
            srcSize = IntSize(w, h),
            dstOffset = offset,
            dstSize = dst,
            colorFilter = filter,
        )
        return
    }
    // Zooming out: keep the visible quadrants of the previous level until their parent loads.
    if (key.z >= 18) return
    val half = dst.width / 2
    for (x in 0..1) for (y in 0..1) {
        val child = TileKey(key.sourceId, key.z + 1, key.x * 2 + x, key.y * 2 + y)
        val image = osmTileMemoryCache.get(child) ?: continue
        drawImage(
            image.asImageBitmap(),
            dstOffset = IntOffset(offset.x + x * half, offset.y + y * half),
            dstSize = IntSize(dst.width - half, dst.height - half),
            colorFilter = filter,
        )
    }
}
