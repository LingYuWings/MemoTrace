package com.lingyuwings.memotrace.map

import com.lingyuwings.memotrace.photo.TripPhoto
import com.lingyuwings.memotrace.photo.inCaptureOrder
import com.lingyuwings.memotrace.trip.PlaceGroupLabel
import kotlin.math.PI
import kotlin.math.atan
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.ln
import kotlin.math.log2
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sinh

internal data class PlaceStay(val start: String, val end: String, val minutes: Long)

internal const val PLACE_GROUP_RADIUS_METERS = 150.0
internal const val DEFAULT_TILE_SIZE_PX = 256.0
internal const val MAX_MERCATOR_LAT = 85.05112878

/**
 * Photos taken within [PLACE_GROUP_RADIUS_METERS] of each other merged into one place group.
 *
 * @property key Stable group identifier used for navigation and persistence.
 * @property index 1-based chronological order of appearance in the trip.
 * @property customName User-assigned label stored in Room, or null when using the default name.
 * @property center Representative WGS84 center of the grouped photos.
 * @property photos Grouped photos in chronological (oldest to newest) order.
 */
internal data class PhotoPlaceGroup(
    val key: String,
    val index: Int,
    val customName: String?,
    val center: Wgs84,
    val photos: List<TripPhoto>,
    val routeAnchor: Wgs84 = center,
    val note: String? = null,
) {
    val coverPhoto: TripPhoto get() = photos.first()

    val stay: PlaceStay?
        get() {
            // Group members are chronological. Unknown times do not establish a stay.
            val first = photos.firstOrNull { it.capturedAtMillis != null && !it.capturedAtText.isNullOrBlank() }
                ?: return null
            val last = photos.lastOrNull { it.capturedAtMillis != null && !it.capturedAtText.isNullOrBlank() }
                ?: return null
            if (first === last) return null
            val start = first.capturedAtMillis ?: return null
            val end = last.capturedAtMillis ?: return null
            return PlaceStay(first.capturedAtText.orEmpty(), last.capturedAtText.orEmpty(), (end - start) / 60_000)
        }
}

/**
 * Resolved origin/destination WGS84 endpoints for planning a route between two photo place groups.
 * Prefers the actual chronological leave-A -> arrive-B photo segment when one exists, otherwise
 * uses each group's real photographed medoid anchor rather than an empty geometric centroid.
 */
internal data class ResolvedGroupEndpoints(
    val from: Wgs84,
    val to: Wgs84,
    val matchingSegment: PhotoSegment?,
)

internal fun resolveGroupPairEndpoints(
    fromGroup: PhotoPlaceGroup,
    toGroup: PhotoPlaceGroup,
    segments: List<PhotoSegment>,
): ResolvedGroupEndpoints {
    val fromIds = fromGroup.photos.mapTo(HashSet()) { it.id }
    val toIds = toGroup.photos.mapTo(HashSet()) { it.id }
    val direct = segments.firstOrNull { it.fromId in fromIds && it.toId in toIds }
    if (direct != null) {
        return ResolvedGroupEndpoints(from = direct.from, to = direct.to, matchingSegment = direct)
    }
    return ResolvedGroupEndpoints(
        from = fromGroup.routeAnchor,
        to = toGroup.routeAnchor,
        matchingSegment = null,
    )
}

/** One or more [PhotoPlaceGroup]s merged on screen at a given map zoom level. */
internal data class MapGroupCluster(
    val id: String,
    val groups: List<PhotoPlaceGroup>,
    val center: Wgs84,
) {
    val isCluster: Boolean get() = groups.size > 1
    val coverPhoto: TripPhoto get() = groups.first().coverPhoto
    val totalPhotos: Int get() = groups.sumOf { it.photos.size }
    val singleGroup: PhotoPlaceGroup? get() = groups.singleOrNull()
}

internal data class WorldPixel(val x: Double, val y: Double)

internal data class MapCameraTarget(val center: Wgs84, val zoom: Double)

/**
 * Groups located photos within [radiusMeters] into spatial place groups ordered chronologically
 * from oldest (furthest from now) to newest (closest to now), attaching saved custom names.
 */
internal fun buildPhotoPlaceGroups(
    photos: List<TripPhoto>,
    labels: List<PlaceGroupLabel> = emptyList(),
    radiusMeters: Double = PLACE_GROUP_RADIUS_METERS,
): List<PhotoPlaceGroup> {
    if (photos.isEmpty()) return emptyList()

    class MutableGroup(val order: Int, firstPhoto: TripPhoto, firstCoord: Wgs84) {
        val members = ArrayList<TripPhoto>(1).apply { add(firstPhoto) }
        val coords = ArrayList<Wgs84>(1).apply { add(firstCoord) }
        private var mean: SphericalMean? = null
        var center: Wgs84 = firstCoord

        fun add(photo: TripPhoto, coord: Wgs84) {
            members.add(photo)
            coords.add(coord)
            val sum = mean ?: SphericalMean(center).also { mean = it }
            sum.add(coord)
            center = sum.center()
        }
    }

    val clusters = mutableListOf<MutableGroup>()
    val grid = MovingCenterGrid(clusters, MutableGroup::center, geographicCells(radiusMeters))
    val latitudeLimit = radiusMeters / 110_000.0
    for (photo in photos.inCaptureOrder()) {
        val coord = Wgs84.from(photo.latitude, photo.longitude) ?: continue
        var nearest: MutableGroup? = null
        var shortest = Double.POSITIVE_INFINITY
        val cell = grid.forEachNear(coord) { candidate ->
            if (kotlin.math.abs(candidate.center.latitude - coord.latitude) > latitudeLimit) return@forEachNear
            val distance = distanceBetween(candidate.center, coord)
            if (distance <= radiusMeters &&
                (distance < shortest || (distance == shortest && candidate.order < (nearest?.order ?: Int.MAX_VALUE)))
            ) {
                nearest = candidate
                shortest = distance
            }
        }
        val match = nearest
        if (match == null) {
            val group = MutableGroup(clusters.size, photo, coord)
            clusters.add(group)
            grid.insert(group, cell)
        } else {
            val previous = match.center
            match.add(photo, coord)
            grid.move(match, previous)
        }
    }

    // Reserve exact matches before spatial fallback. A moved place's old anchor may be near an
    // earlier group, which would otherwise steal its key and hide the transition between them.
    val keys = clusters.map { group -> "group-${group.members.minOf { it.id }}" }
    val labelsByKey = labels.associateBy { it.groupKey }
    val unmatched = labelsByKey.toMutableMap().apply { keys.forEach { remove(it) } }
    return clusters.mapIndexed { idx, group ->
        val defaultKey = keys[idx]
        val nearbyLabel = labelsByKey[defaultKey] ?: unmatched.takeIf { it.isNotEmpty() }?.values?.asSequence()
            ?.mapNotNull { label ->
                val anchor = Wgs84.from(label.anchorLatitude, label.anchorLongitude) ?: return@mapNotNull null
                val dist = distanceBetween(group.center, anchor)
                if (dist <= radiusMeters) label to dist else null
            }
            ?.minByOrNull { it.second }?.first?.also { unmatched.remove(it.groupKey) }
        val anchor = group.coords.minByOrNull { distanceBetween(it, group.center) } ?: group.center
        PhotoPlaceGroup(
            key = nearbyLabel?.groupKey ?: defaultKey,
            index = idx + 1,
            customName = nearbyLabel?.name?.takeIf { it.isNotBlank() },
            center = group.center,
            photos = group.members,
            routeAnchor = anchor,
            note = nearbyLabel?.note,
        )
    }
}

/**
 * Merges nearby [PhotoPlaceGroup] markers whose projected screen-pixel distance at [zoom]
 * falls below [clusterRadiusPx], so zoomed-out maps avoid overlapping thumbnails.
 */
internal fun clusterMapGroups(
    groups: List<PhotoPlaceGroup>,
    zoom: Double,
    clusterRadiusPx: Double,
    tileSize: Double = DEFAULT_TILE_SIZE_PX,
): List<MapGroupCluster> {
    if (groups.isEmpty()) return emptyList()
    if (groups.size == 1 || clusterRadiusPx <= 0.0) {
        return groups.map { MapGroupCluster(id = it.key, groups = listOf(it), center = it.center) }
    }

    val worldSize = tileSize * 2.0.pow(zoom)
    class MutableCluster(val order: Int, val first: PhotoPlaceGroup, firstPixel: WorldPixel) {
        var members: MutableList<PhotoPlaceGroup>? = null
        var pixelCenter: WorldPixel = firstPixel

        fun add(group: PhotoPlaceGroup, pixel: WorldPixel) {
            val items = members ?: mutableListOf(first).also { members = it }
            items.add(group)
            val dx = pixel.x - pixelCenter.x
            val nearestDx = dx - kotlin.math.round(dx / worldSize) * worldSize
            pixelCenter = WorldPixel(
                x = (pixelCenter.x + nearestDx / items.size + worldSize) % worldSize,
                y = pixelCenter.y + (pixel.y - pixelCenter.y) / items.size,
            )
        }
    }

    val merged = mutableListOf<MutableCluster>()
    val grid = pixelGrid(merged, worldSize, clusterRadiusPx, MutableCluster::pixelCenter)
    for (group in groups) {
        val pixel = wgs84ToWorldPixel(group.center, zoom, tileSize)
        var nearest: MutableCluster? = null
        var shortest = clusterRadiusPx
        val cell = grid.forEachNear(pixel) { candidate ->
            if (kotlin.math.abs(candidate.pixelCenter.y - pixel.y) > shortest) return@forEachNear
            val distance = wrappedWorldDistance(candidate.pixelCenter, pixel, worldSize)
            if (distance < shortest || (distance == shortest && candidate.order < (nearest?.order ?: -1))) {
                nearest = candidate
                shortest = distance
            }
        }
        val match = nearest
        if (match == null) {
            val cluster = MutableCluster(merged.size, group, pixel)
            merged.add(cluster)
            grid.insert(cluster, cell)
        } else {
            val previous = match.pixelCenter
            match.add(group, pixel)
            grid.move(match, previous)
        }
    }

    return merged.map { cluster ->
        val items = cluster.members
        if (items == null) {
            val group = cluster.first
            MapGroupCluster(group.key, listOf(group), group.center)
        } else {
            val mean = SphericalMean(cluster.first.center)
            for (i in 1 until items.size) mean.add(items[i].center)
            val id = "cluster-" + items.joinToString("_") { it.key }
            MapGroupCluster(id, items, mean.center())
        }
    }
}

internal fun wgs84ToWorldPixel(
    point: Wgs84,
    zoom: Double,
    tileSize: Double = DEFAULT_TILE_SIZE_PX,
): WorldPixel {
    val worldSize = tileSize * 2.0.pow(zoom)
    val clampedLat = point.latitude.coerceIn(-MAX_MERCATOR_LAT, MAX_MERCATOR_LAT)
    val sinLat = sin(Math.toRadians(clampedLat))
    val x = ((point.longitude + 180.0) / 360.0) * worldSize
    val y = (0.5 - ln((1.0 + sinLat) / (1.0 - sinLat)) / (4.0 * PI)) * worldSize
    return WorldPixel(x, y)
}

internal fun worldPixelToWgs84(
    pixel: WorldPixel,
    zoom: Double,
    tileSize: Double = DEFAULT_TILE_SIZE_PX,
): Wgs84 {
    val worldSize = tileSize * 2.0.pow(zoom)
    val wrappedX = ((pixel.x % worldSize) + worldSize) % worldSize
    val clampedY = pixel.y.coerceIn(0.0, worldSize)
    val lon = ((wrappedX / worldSize) * 360.0 - 180.0).coerceIn(-180.0, 180.0)
    val n = PI - 2.0 * PI * (clampedY / worldSize)
    val lat = Math.toDegrees(atan(sinh(n))).coerceIn(-MAX_MERCATOR_LAT, MAX_MERCATOR_LAT)
    return Wgs84(latitude = lat, longitude = lon)
}

internal fun computeFitCamera(
    points: List<Wgs84>,
    viewportWidthPx: Double,
    viewportHeightPx: Double,
    paddingPx: Double = 96.0,
    minZoom: Double = 2.0,
    maxZoom: Double = 18.0,
    tileSize: Double = DEFAULT_TILE_SIZE_PX,
): MapCameraTarget {
    if (points.isEmpty()) return MapCameraTarget(Wgs84(30.25, 120.15), 4.0)
    if (points.size == 1) return MapCameraTarget(points.single(), 15.0.coerceIn(minZoom, maxZoom))

    val z0 = points.map { wgs84ToWorldPixel(it, zoom = 0.0, tileSize = tileSize) }
    // Fit the smallest circular interval, even when the trip straddles the date line.
    val xs = z0.map { it.x }.sorted()
    var minX = xs.first()
    var maxX = xs.last()
    var largestGap = tileSize - (maxX - minX)
    for (i in 1..xs.lastIndex) {
        val gap = xs[i] - xs[i - 1]
        if (gap > largestGap) {
            largestGap = gap
            minX = xs[i]
            maxX = xs[i - 1] + tileSize
        }
    }
    val minY = z0.minOf { it.y }
    val maxY = z0.maxOf { it.y }
    val spanX = maxX - minX
    val spanY = maxY - minY
    val center = worldPixelToWgs84(WorldPixel((minX + maxX) / 2.0, (minY + maxY) / 2.0), zoom = 0.0, tileSize = tileSize)

    if (spanX <= 1e-9 && spanY <= 1e-9) {
        return MapCameraTarget(center, 16.0.coerceIn(minZoom, maxZoom))
    }

    val usableW = (viewportWidthPx - paddingPx * 2.0).coerceAtLeast(64.0)
    val usableH = (viewportHeightPx - paddingPx * 2.0).coerceAtLeast(64.0)
    val zoomX = if (spanX > 1e-9) log2(usableW / spanX) else maxZoom
    val zoomY = if (spanY > 1e-9) log2(usableH / spanY) else maxZoom
    val zoom = min(zoomX, zoomY).coerceIn(minZoom, maxZoom)
    return MapCameraTarget(center, zoom)
}

/**
 * Computes a zoomed-in camera target to separate a merged [cluster] when the user taps it.
 * Always increases zoom by at least +2.0 levels (clamped to [maxZoom]) so overlapping groups split.
 */
internal fun computeClusterZoomTarget(
    cluster: MapGroupCluster,
    currentZoom: Double,
    viewportWidthPx: Double,
    viewportHeightPx: Double,
    paddingPx: Double = 96.0,
    maxZoom: Double = 18.0,
    tileSize: Double = DEFAULT_TILE_SIZE_PX,
): MapCameraTarget {
    val fit = computeFitCamera(
        points = cluster.groups.map { it.center },
        viewportWidthPx = viewportWidthPx,
        viewportHeightPx = viewportHeightPx,
        paddingPx = paddingPx,
        minZoom = 2.0,
        maxZoom = maxZoom,
        tileSize = tileSize,
    )
    val boostedZoom = maxOf(fit.zoom, currentZoom + 2.0).coerceAtMost(maxZoom)
    return MapCameraTarget(fit.center, boostedZoom)
}

private fun wrappedWorldDistance(a: WorldPixel, b: WorldPixel, worldSize: Double): Double {
    val rawDx = kotlin.math.abs(a.x - b.x)
    val dx = min(rawDx, worldSize - rawDx)
    val dy = a.y - b.y
    return hypot(dx, dy)
}

/** Maintain the vector sum as photos arrive instead of projecting the entire stop again. */
private class SphericalMean(private val first: Wgs84) {
    private var x = 0.0
    private var y = 0.0
    private var z = 0.0
    private var count = 0

    init { add(first) }

    fun add(point: Wgs84) {
        val latRad = Math.toRadians(point.latitude)
        val lonRad = Math.toRadians(point.longitude)
        val cosLat = cos(latRad)
        x += cosLat * cos(lonRad)
        y += cosLat * sin(lonRad)
        z += sin(latRad)
        count++
    }

    fun center(): Wgs84 {
        val hyp = hypot(x / count, y / count)
        val lat = Math.toDegrees(atan2(z / count, hyp)).coerceIn(-90.0, 90.0)
        val lon = Math.toDegrees(atan2(y / count, x / count)).coerceIn(-180.0, 180.0)
        return Wgs84.from(lat, lon) ?: first
    }
}
