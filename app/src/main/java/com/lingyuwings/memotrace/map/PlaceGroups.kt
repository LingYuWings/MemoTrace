package com.lingyuwings.memotrace.map

import com.lingyuwings.memotrace.photo.TripPhoto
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
    val located = photos
        .mapNotNull { photo -> Wgs84.from(photo.latitude, photo.longitude)?.let { photo to it } }
        .sortedWith(
            compareBy<Pair<TripPhoto, Wgs84>>(
                { it.first.capturedAtMillis == null },
                { it.first.capturedAtMillis },
                { it.first.id },
            ),
        )
    if (located.isEmpty()) return emptyList()

    class MutableGroup(firstPhoto: TripPhoto, firstCoord: Wgs84) {
        val members = mutableListOf(firstPhoto)
        val coords = mutableListOf(firstCoord)
        var center: Wgs84 = firstCoord

        fun add(photo: TripPhoto, coord: Wgs84) {
            members.add(photo)
            coords.add(coord)
            center = averageWgs84(coords)
        }
    }

    val clusters = mutableListOf<MutableGroup>()
    for ((photo, coord) in located) {
        val nearest = clusters
            .map { it to distanceBetween(it.center, coord) }
            .filter { it.second <= radiusMeters }
            .minByOrNull { it.second }
            ?.first
        if (nearest != null) {
            nearest.add(photo, coord)
        } else {
            clusters.add(MutableGroup(photo, coord))
        }
    }

    val usedLabelIds = HashSet<Long>()
    return clusters.mapIndexed { idx, group ->
        val defaultKey = "group-${group.members.minOf { it.id }}"
        val exactLabel = labels.firstOrNull { it.groupKey == defaultKey && it.id !in usedLabelIds }
        val nearbyLabel = if (exactLabel != null) {
            exactLabel
        } else {
            labels
                .asSequence()
                .filter { it.id !in usedLabelIds }
                .mapNotNull { label ->
                    val anchor = Wgs84.from(label.anchorLatitude, label.anchorLongitude) ?: return@mapNotNull null
                    val dist = distanceBetween(group.center, anchor)
                    if (dist <= radiusMeters) label to dist else null
                }
                .minByOrNull { it.second }
                ?.first
        }
        if (nearbyLabel != null) usedLabelIds.add(nearbyLabel.id)
        val anchor = group.coords.minByOrNull { distanceBetween(it, group.center) } ?: group.center
        PhotoPlaceGroup(
            key = nearbyLabel?.groupKey ?: defaultKey,
            index = idx + 1,
            customName = nearbyLabel?.name?.takeIf { it.isNotBlank() },
            center = group.center,
            photos = group.members.toList(),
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

    class MutableCluster(firstGroup: PhotoPlaceGroup, firstPixel: WorldPixel) {
        val items = mutableListOf(firstGroup)
        val pixels = mutableListOf(firstPixel)
        var pixelCenter: WorldPixel = firstPixel

        fun add(group: PhotoPlaceGroup, pixel: WorldPixel) {
            items.add(group)
            pixels.add(pixel)
            pixelCenter = WorldPixel(
                x = pixels.sumOf { it.x } / pixels.size,
                y = pixels.sumOf { it.y } / pixels.size,
            )
        }
    }

    val worldSize = tileSize * 2.0.pow(zoom)
    val merged = mutableListOf<MutableCluster>()
    for (group in groups) {
        val pixel = wgs84ToWorldPixel(group.center, zoom, tileSize)
        val nearest = merged
            .map { cluster -> cluster to wrappedWorldDistance(cluster.pixelCenter, pixel, worldSize) }
            .filter { it.second < clusterRadiusPx }
            .minByOrNull { it.second }
            ?.first
        if (nearest != null) {
            nearest.add(group, pixel)
        } else {
            merged.add(MutableCluster(group, pixel))
        }
    }

    return merged.map { cluster ->
        val center = averageWgs84(cluster.items.map { it.center })
        val id = if (cluster.items.size == 1) {
            cluster.items.single().key
        } else {
            "cluster-" + cluster.items.joinToString("_") { it.key }
        }
        MapGroupCluster(id = id, groups = cluster.items.toList(), center = center)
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
    val minX = z0.minOf { it.x }
    val maxX = z0.maxOf { it.x }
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

private fun averageWgs84(points: List<Wgs84>): Wgs84 {
    if (points.size == 1) return points.single()
    var x = 0.0
    var y = 0.0
    var z = 0.0
    for (point in points) {
        val latRad = Math.toRadians(point.latitude)
        val lonRad = Math.toRadians(point.longitude)
        val cosLat = cos(latRad)
        x += cosLat * cos(lonRad)
        y += cosLat * sin(lonRad)
        z += sin(latRad)
    }
    val count = points.size.toDouble()
    x /= count
    y /= count
    z /= count
    val hyp = hypot(x, y)
    val lat = Math.toDegrees(atan2(z, hyp)).coerceIn(-90.0, 90.0)
    val lon = Math.toDegrees(atan2(y, x)).coerceIn(-180.0, 180.0)
    return Wgs84.from(lat, lon) ?: points.first()
}
