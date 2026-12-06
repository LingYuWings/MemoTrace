package com.lingyuwings.memotrace.map

import kotlin.math.hypot
import kotlin.math.pow

internal data class PlaybackLeg(
    val segment: PhotoSegment,
    val points: List<RoutePoint>,
    val fromLabel: String,
    val toLabel: String,
)

internal data class TrailPlaybackFrame(
    val completedLines: List<List<RoutePoint>>,
    val activeLine: List<RoutePoint>,
    val headPoint: RoutePoint?,
    val currentLegIndex: Int,
    val totalLegs: Int,
    val overallProgress: Float,
    val fromLabel: String,
    val toLabel: String,
    val finished: Boolean,
)

/**
 * Smooth non-linear cubic ease-in-out curve: accelerates gracefully out of the start stop,
 * glides swiftly through the middle of the leg, and eases softly into the destination stop.
 */
internal fun easeInOutCubic(t: Float): Float {
    val x = t.coerceIn(0f, 1f)
    return if (x < 0.5f) {
        4f * x * x * x
    } else {
        1f - (-2f * x + 2f).pow(3) / 2f
    }
}

/**
 * Returns the prefix of [points] covering [fraction] (0..1) of the polyline's total arc length,
 * linearly interpolating the leading tip point for jitter-free animation.
 */
internal fun slicePolyline(points: List<RoutePoint>, fraction: Float): List<RoutePoint> {
    if (points.isEmpty()) return emptyList()
    if (points.size == 1) return points
    val clamped = fraction.coerceIn(0f, 1f)
    if (clamped <= 0f) return listOf(points.first())
    if (clamped >= 1f) return points

    val cumulative = DoubleArray(points.size)
    var total = 0.0
    for (i in 1 until points.size) {
        val prev = points[i - 1]
        val curr = points[i]
        total += hypot(curr.latitude - prev.latitude, curr.longitude - prev.longitude)
        cumulative[i] = total
    }
    if (total <= 1e-12) return listOf(points.first(), points.last())

    val target = total * clamped.toDouble()
    val result = ArrayList<RoutePoint>(points.size)
    result.add(points.first())
    for (i in 1 until points.size) {
        if (cumulative[i] < target) {
            result.add(points[i])
        } else {
            val segStart = cumulative[i - 1]
            val segLen = cumulative[i] - segStart
            val localT = if (segLen > 1e-12) ((target - segStart) / segLen).coerceIn(0.0, 1.0) else 1.0
            val a = points[i - 1]
            val b = points[i]
            result.add(
                RoutePoint(
                    latitude = a.latitude + (b.latitude - a.latitude) * localT,
                    longitude = a.longitude + (b.longitude - a.longitude) * localT,
                ),
            )
            break
        }
    }
    return result
}

internal fun adaptiveLegDurationMs(legCount: Int): Long = when {
    legCount <= 6 -> 1_450L
    legCount >= 18 -> 700L
    else -> 1_450L - (legCount - 6) * 62L
}

internal fun adaptivePauseBetweenLegsMs(legCount: Int): Long = when {
    legCount <= 8 -> 240L
    legCount >= 18 -> 120L
    else -> 180L
}

internal fun totalPlaybackDurationMs(
    legCount: Int,
    legDurationMs: Long = adaptiveLegDurationMs(legCount),
    pauseBetweenLegsMs: Long = adaptivePauseBetweenLegsMs(legCount),
): Long {
    if (legCount <= 0) return 0L
    return legCount * legDurationMs + (legCount - 1) * pauseBetweenLegsMs
}

internal fun samplePlaybackFrame(
    legs: List<PlaybackLeg>,
    elapsedMs: Long,
    legDurationMs: Long = adaptiveLegDurationMs(legs.size),
    pauseBetweenLegsMs: Long = adaptivePauseBetweenLegsMs(legs.size),
): TrailPlaybackFrame? {
    if (legs.isEmpty()) return null
    val totalMs = totalPlaybackDurationMs(legs.size, legDurationMs, pauseBetweenLegsMs).coerceAtLeast(1L)
    val clampedElapsed = elapsedMs.coerceIn(0L, totalMs)
    if (clampedElapsed >= totalMs) {
        val last = legs.last()
        return TrailPlaybackFrame(
            completedLines = legs.map { it.points },
            activeLine = emptyList(),
            headPoint = last.points.lastOrNull(),
            currentLegIndex = legs.lastIndex,
            totalLegs = legs.size,
            overallProgress = 1f,
            fromLabel = last.fromLabel,
            toLabel = last.toLabel,
            finished = true,
        )
    }

    val stride = legDurationMs + pauseBetweenLegsMs
    val legIndex = (clampedElapsed / stride).toInt().coerceIn(0, legs.lastIndex)
    val localMs = clampedElapsed - legIndex * stride
    val rawT = (localMs.toFloat() / legDurationMs.toFloat()).coerceIn(0f, 1f)
    val easedT = easeInOutCubic(rawT)

    val completed = legs.take(legIndex).map { it.points }
    val activeLeg = legs[legIndex]
    val activeLine = slicePolyline(activeLeg.points, easedT)

    return TrailPlaybackFrame(
        completedLines = completed,
        activeLine = activeLine,
        headPoint = activeLine.lastOrNull(),
        currentLegIndex = legIndex,
        totalLegs = legs.size,
        overallProgress = (clampedElapsed.toFloat() / totalMs.toFloat()).coerceIn(0f, 1f),
        fromLabel = activeLeg.fromLabel,
        toLabel = activeLeg.toLabel,
        finished = false,
    )
}
