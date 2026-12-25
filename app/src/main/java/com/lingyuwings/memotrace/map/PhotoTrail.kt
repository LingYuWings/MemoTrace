package com.lingyuwings.memotrace.map

import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

private const val NearbyDistanceMeters = 1_000.0
internal const val EarthRadiusMeters = 6_371_008.8

internal data class Wgs84(val latitude: Double, val longitude: Double) {
    companion object {
        fun from(latitude: Double?, longitude: Double?): Wgs84? {
            if (latitude == null || latitude !in -90.0..90.0 ||
                longitude == null || longitude !in -180.0..180.0
            ) return null

            return Wgs84(
                latitude = if (latitude == 0.0) 0.0 else latitude,
                longitude = when {
                    longitude == 0.0 || latitude == 90.0 || latitude == -90.0 -> 0.0
                    longitude == 180.0 -> -180.0
                    else -> longitude
                },
            )
        }
    }
}

internal data class TrailPhoto(val id: Long, val time: Long?, val coordinate: Wgs84?)

internal data class PhotoTrail(
    val markers: Map<Wgs84, List<Long>>,
    val segments: List<PhotoSegment>,
    val excludedCount: Int,
)

internal data class PhotoSegment(
    val fromId: Long,
    val from: Wgs84,
    val toId: Long,
    val to: Wgs84,
    val distanceMeters: Double,
) {
    val isNearby: Boolean get() = distanceMeters <= NearbyDistanceMeters

    val identity: String
        get() = "$fromId/${from.latitude}/${from.longitude}/$toId/${to.latitude}/${to.longitude}"
}

internal fun buildPhotoTrail(photos: List<TrailPhoto>): PhotoTrail {
    val ordered = photos.sortedWith(compareBy<TrailPhoto> { it.time == null }.thenBy { it.time }.thenBy { it.id })
    val eligible = ordered.filter { it.time != null && it.coordinate != null }
    return PhotoTrail(
        markers = ordered.filter { it.coordinate != null }.groupBy({ checkNotNull(it.coordinate) }, { it.id }),
        segments = eligible.zipWithNext().mapNotNull { (first, second) ->
            val from = checkNotNull(first.coordinate)
            val to = checkNotNull(second.coordinate)
            if (from == to) null else PhotoSegment(first.id, from, second.id, to, distanceBetween(from, to))
        },
        excludedCount = photos.size - eligible.size,
    )
}

internal fun distanceBetween(from: Wgs84, to: Wgs84): Double {
    val fromLatitude = Math.toRadians(from.latitude)
    val toLatitude = Math.toRadians(to.latitude)
    val latitudeDiff = toLatitude - fromLatitude
    val longitudeDiff = Math.toRadians(to.longitude - from.longitude)
    val haversine = (
        sin(latitudeDiff / 2) * sin(latitudeDiff / 2) +
            cos(fromLatitude) * cos(toLatitude) * sin(longitudeDiff / 2) * sin(longitudeDiff / 2)
        ).coerceIn(0.0, 1.0)
    return 2 * EarthRadiusMeters * atan2(sqrt(haversine), sqrt(1 - haversine))
}
