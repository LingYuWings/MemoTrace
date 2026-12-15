package com.lingyuwings.memotrace.map

import kotlin.math.hypot
import kotlin.math.max

/**
 * Filters raw photo-to-photo segments for cleaner map display by suppressing unplanned
 * intra-group zigzags (photos within the same 150 m place group), while always preserving
 * group-to-group transitions and any segment that already has a planned reference route.
 */
internal fun filterMapDisplaySegments(
    segments: List<PhotoSegment>,
    groups: List<PhotoPlaceGroup>,
    plannedSegments: Set<PhotoSegment>,
): List<PhotoSegment> {
    if (segments.isEmpty()) return emptyList()
    val groupByPhotoId = buildMap {
        for (group in groups) {
            for (photo in group.photos) {
                put(photo.id, group)
            }
        }
    }
    return segments.mapNotNull { segment ->
        if (segment in plannedSegments) return@mapNotNull segment
        val fromGroup = groupByPhotoId[segment.fromId]
        val toGroup = groupByPhotoId[segment.toId]
        if (fromGroup != null && fromGroup.key == toGroup?.key) return@mapNotNull null
        // Consecutive legs often arrive and depart via different photos at the same stop.
        // Keep the photo IDs for chronology, but join both ends at the visible marker.
        val from = fromGroup?.center ?: segment.from
        val to = toGroup?.center ?: segment.to
        if (from == to) null else segment.copy(from = from, to = to, distanceMeters = distanceBetween(from, to))
    }
}

internal fun wrapLongitude(degrees: Double): Double {
    val value = degrees % 360.0
    return when {
        value > 180.0 -> value - 360.0
        value < -180.0 -> value + 360.0
        else -> value
    }
}

internal fun interpolateLongitude(from: Double, to: Double, fraction: Double): Double =
    wrapLongitude(from + wrapLongitude(to - from) * fraction)

/**
 * Generates a gentle quadratic Bezier arc between [from] and [to] in coordinate space so
 * unplanned connections look smooth and outgoing vs. returning legs bow apart naturally.
 */
internal fun buildCurvedArc(
    from: RoutePoint,
    to: RoutePoint,
    steps: Int = 20,
    curvature: Double = 0.14,
): List<RoutePoint> {
    if (from == to || steps < 2) return listOf(from, to)
    val dLat = to.latitude - from.latitude
    val dLon = wrapLongitude(to.longitude - from.longitude)
    val chord = hypot(dLat, dLon)
    if (chord <= 1e-7) return listOf(from, to)

    val midLat = (from.latitude + to.latitude) / 2.0
    val midLon = from.longitude + dLon / 2.0
    // Perpendicular normal bowed consistently to the left of travel direction.
    val ctrlLat = (midLat - dLon * curvature).coerceIn(-85.0, 85.0)
    val ctrlLon = midLon + dLat * curvature

    return List(steps + 1) { i ->
        if (i == 0) return@List from
        if (i == steps) return@List to
        val t = i.toDouble() / steps.toDouble()
        val u = 1.0 - t
        val lat = u * u * from.latitude + 2.0 * u * t * ctrlLat + t * t * to.latitude
        val lon = u * u * from.longitude + 2.0 * u * t * ctrlLon + t * t * (from.longitude + dLon)
        RoutePoint(lat, wrapLongitude(lon))
    }
}

/**
 * Simplifies dense road polylines with Douglas-Peucker and applies Chaikin corner-cutting
 * so rendered routes look smooth without losing road fidelity or shifting start/end anchors.
 */
internal fun smoothRoutePolyline(
    points: List<RoutePoint>,
    epsilonDegrees: Double = 0.00004,
    chaikinIterations: Int = 1,
): List<RoutePoint> {
    val deduped = mutableListOf<RoutePoint>()
    for (p in points) {
        if (p.latitude !in -90.0..90.0 || p.longitude !in -180.0..180.0) continue
        if (deduped.lastOrNull() != p) deduped.add(p)
    }
    if (deduped.size <= 2) return deduped

    val simplified = if (epsilonDegrees > 0.0) douglasPeucker(deduped, epsilonDegrees) else deduped
    if (simplified.size <= 2 || chaikinIterations <= 0) return simplified

    var current = simplified
    repeat(chaikinIterations.coerceAtMost(3)) {
        if (current.size <= 2) return@repeat
        val next = ArrayList<RoutePoint>(current.size * 2)
        next.add(current.first())
        for (i in 0 until current.lastIndex) {
            val a = current[i]
            val b = current[i + 1]
            val q = RoutePoint(0.75 * a.latitude + 0.25 * b.latitude, 0.75 * a.longitude + 0.25 * b.longitude)
            val r = RoutePoint(0.25 * a.latitude + 0.75 * b.latitude, 0.25 * a.longitude + 0.75 * b.longitude)
            if (i > 0) next.add(q)
            if (i < current.lastIndex - 1) next.add(r)
        }
        next.add(current.last())
        current = next
    }
    return current
}

private fun douglasPeucker(points: List<RoutePoint>, epsilon: Double): List<RoutePoint> {
    if (points.size <= 2) return points
    var maxDist = -1.0
    var maxIndex = 0
    val start = points.first()
    val end = points.last()
    for (i in 1 until points.lastIndex) {
        val d = perpendicularDistance(points[i], start, end)
        if (d > maxDist) {
            maxDist = d
            maxIndex = i
        }
    }
    return if (maxDist > epsilon) {
        val left = douglasPeucker(points.subList(0, maxIndex + 1), epsilon)
        val right = douglasPeucker(points.subList(maxIndex, points.size), epsilon)
        left.dropLast(1) + right
    } else {
        listOf(start, end)
    }
}

private fun perpendicularDistance(p: RoutePoint, a: RoutePoint, b: RoutePoint): Double {
    val dx = b.longitude - a.longitude
    val dy = b.latitude - a.latitude
    val lenSq = dx * dx + dy * dy
    if (lenSq <= 1e-18) return hypot(p.longitude - a.longitude, p.latitude - a.latitude)
    val t = (((p.longitude - a.longitude) * dx + (p.latitude - a.latitude) * dy) / lenSq).coerceIn(0.0, 1.0)
    val projLon = a.longitude + t * dx
    val projLat = a.latitude + t * dy
    return hypot(p.longitude - projLon, p.latitude - projLat)
}

internal fun formatRouteDuration(seconds: Int): String {
    val mins = max(1, (seconds + 30) / 60)
    val hours = mins / 60
    val remMins = mins % 60
    return when {
        hours <= 0 -> "${mins} 分钟"
        remMins == 0 -> "${hours} 小时"
        else -> "${hours} 小时 ${remMins} 分钟"
    }
}

internal fun formatRouteDistance(meters: Int): String = when {
    meters < 1_000 -> "${max(1, meters)} 米"
    else -> "%.1f 公里".format(meters / 1_000.0)
}
