package com.lingyuwings.memotrace.map

import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.roundToLong

internal const val MIN_LEG_DURATION_MS = 650L
internal const val MAX_LEG_DURATION_MS = 5_200L
private const val SCALED_MIN_LEG_DURATION_MS = 500L
private const val MIN_PAUSE_BETWEEN_LEGS_MS = 700L
private const val MAX_PAUSE_BETWEEN_LEGS_MS = 1_100L
private const val SCALED_MIN_PAUSE_MS = 420L
private const val MAX_TOTAL_PLAYBACK_MS = 40_000L
private const val EARTH_CIRCUMFERENCE_METERS = 40_075_016.686

internal data class PlaybackLeg(
    val segment: PhotoSegment,
    val points: List<RoutePoint>,
    val fromLabel: String,
    val toLabel: String,
) {
    val path = MeasuredPolyline(points)
}

internal data class ScheduledPlaybackLeg(
    val leg: PlaybackLeg,
    val distanceMeters: Double,
    val midpoint: RoutePoint,
    val startMs: Long,
    val travelDurationMs: Long,
    val pauseDurationMs: Long,
    val endMs: Long,
)

internal data class PlaybackSchedule(
    val entries: List<ScheduledPlaybackLeg>,
    val totalDurationMs: Long,
) {
    val lines = entries.map { it.leg.points }
    // subList is a view. Reusing the same view also avoids a deep list comparison on every frame.
    val completedBefore = entries.indices.map { lines.subList(0, it) }

    fun nextStopMs(elapsedMs: Long): Long {
        if (entries.isEmpty() || elapsedMs >= totalDurationMs) return 0L
        val index = legIndexAt(elapsedMs.coerceAtLeast(0L))
        val current = entries[index]
        val arrival = current.startMs + current.travelDurationMs
        if (elapsedMs < arrival) return arrival
        val next = entries.getOrNull(index + 1) ?: return totalDurationMs
        return next.startMs + next.travelDurationMs
    }

    fun legIndexAt(elapsedMs: Long): Int {
        val found = entries.binarySearchBy(elapsedMs) { it.startMs }
        return if (found >= 0) found else -found - 2
    }
}

internal data class TrailPlaybackFrame(
    val completedLines: List<List<RoutePoint>>,
    val activeLine: List<RoutePoint>,
    val headPoint: RoutePoint?,
    val legMidpoint: RoutePoint?,
    val legDistanceMeters: Double,
    val legProgress: Float,
    val elapsedMs: Long,
    val currentLegIndex: Int,
    val totalLegs: Int,
    val overallProgress: Float,
    val fromLabel: String,
    val toLabel: String,
    val finished: Boolean,
    val stationPhotoId: Long,
    val atStop: Boolean,
    val seeking: Boolean = false,
    val reducedMotion: Boolean = false,
) {
    fun isSeekFrom(previousMs: Long): Boolean =
        reducedMotion || seeking || (previousMs >= 0 && (elapsedMs < previousMs || elapsedMs - previousMs > 120L))
}

internal data class PlaybackCameraState(
    val latitude: Double,
    val longitude: Double,
    val zoom: Double,
)

/**
 * Smooth non-linear cubic ease-in-out curve: accelerates gracefully out of the start stop,
 * glides smoothly through the middle of the leg, and eases softly into the destination stop.
 */
internal fun easeInOutCubic(t: Float): Float {
    val x = t.coerceIn(0f, 1f)
    return if (x < 0.5f) {
        4f * x * x * x
    } else {
        1f - (-2f * x + 2f).pow(3) / 2f
    }
}

/** Compute distances only once per path, then seek by distance without walking previous legs. */
internal class MeasuredPolyline(private val points: List<RoutePoint>) {
    private val cumulative = DoubleArray(points.size).also { lengths ->
        for (i in 1 until points.size) {
            val a = points[i - 1]
            val b = points[i]
            lengths[i] = lengths[i - 1] + distanceBetween(
                Wgs84(a.latitude, a.longitude), Wgs84(b.latitude, b.longitude),
            )
        }
    }
    val lengthMeters = cumulative.lastOrNull() ?: 0.0

    fun prefix(fraction: Float): List<RoutePoint> {
        if (points.size <= 1 || fraction >= 1f) return points
        if (fraction <= 0f || lengthMeters == 0.0) return listOf(points.first())
        val target = lengthMeters * fraction
        val found = cumulative.binarySearch(target)
        if (found >= 0) return points.subList(0, found + 1)
        val i = -found - 1
        val t = (target - cumulative[i - 1]) / (cumulative[i] - cumulative[i - 1])
        val a = points[i - 1]
        val b = points[i]
        return points.subList(0, i) + RoutePoint(
            latitude = a.latitude + (b.latitude - a.latitude) * t,
            longitude = interpolateLongitude(a.longitude, b.longitude, t),
        )
    }
}

/**
 * Maps a leg's traveled distance in meters to a perceptually smooth animation duration.
 * Uses a continuous logarithmic scale so short local hops stay brisk (~0.7-1.4s),
 * inter-city legs glide comfortably (~2.5-4.0s), and long-haul legs never jump across the map (~4.5-5.2s).
 */
internal fun legTravelDurationMs(distanceMeters: Double): Long {
    val km = (distanceMeters / 1_000.0).coerceAtLeast(0.0)
    val raw = (650.0 + 560.0 * ln(1.0 + km * 1.8)).roundToLong()
    return raw.coerceIn(MIN_LEG_DURATION_MS, MAX_LEG_DURATION_MS)
}

internal fun legPauseDurationMs(distanceMeters: Double): Long {
    val km = (distanceMeters / 1_000.0).coerceAtLeast(0.0)
    val raw = (700.0 + 50.0 * ln(1.0 + km * 1.8)).roundToLong()
    return raw.coerceIn(MIN_PAUSE_BETWEEN_LEGS_MS, MAX_PAUSE_BETWEEN_LEGS_MS)
}

/**
 * Builds a complete distance-proportional playback schedule across all [legs].
 * Very long multi-stop trips are gently scaled down proportionally so total playback
 * stays comfortable while strictly preserving relative long-vs-short leg timing.
 */
internal fun buildPlaybackSchedule(legs: List<PlaybackLeg>): PlaybackSchedule {
    if (legs.isEmpty()) return PlaybackSchedule(emptyList(), 0L)

    val distances = legs.map { leg ->
        val polyMeters = leg.path.lengthMeters
        if (polyMeters > 0.0) polyMeters else leg.segment.distanceMeters.coerceAtLeast(0.0)
    }
    val rawTravels = distances.map(::legTravelDurationMs)
    val rawPauses = distances.mapIndexed { index, dist ->
        if (index == legs.lastIndex) 0L else legPauseDurationMs(dist)
    }
    val rawTotal = rawTravels.sum() + rawPauses.sum()
    val scale = if (rawTotal > MAX_TOTAL_PLAYBACK_MS && rawTotal > 0L) {
        (MAX_TOTAL_PLAYBACK_MS.toDouble() / rawTotal.toDouble()).coerceIn(0.45, 1.0)
    } else {
        1.0
    }

    var cursor = 0L
    val entries = legs.mapIndexed { index, leg ->
        val travel = if (scale < 1.0) {
            (rawTravels[index] * scale).roundToLong().coerceAtLeast(SCALED_MIN_LEG_DURATION_MS)
        } else {
            rawTravels[index]
        }
        val pause = if (index == legs.lastIndex) {
            0L
        } else if (scale < 1.0) {
            (rawPauses[index] * scale).roundToLong().coerceAtLeast(SCALED_MIN_PAUSE_MS)
        } else {
            rawPauses[index]
        }
        val start = cursor
        val end = start + travel + pause
        cursor = end
        ScheduledPlaybackLeg(
            leg = leg,
            distanceMeters = distances[index],
            midpoint = leg.path.prefix(0.5f).lastOrNull() ?: RoutePoint(0.0, 0.0),
            startMs = start,
            travelDurationMs = travel,
            pauseDurationMs = pause,
            endMs = end,
        )
    }
    return PlaybackSchedule(entries = entries, totalDurationMs = cursor)
}

internal fun buildFixedPlaybackSchedule(
    legs: List<PlaybackLeg>,
    legDurationMs: Long,
    pauseBetweenLegsMs: Long,
): PlaybackSchedule {
    if (legs.isEmpty()) return PlaybackSchedule(emptyList(), 0L)
    val safeTravel = legDurationMs.coerceAtLeast(1L)
    val safePause = pauseBetweenLegsMs.coerceAtLeast(0L)
    var cursor = 0L
    val entries = legs.mapIndexed { index, leg ->
        val polyMeters = leg.path.lengthMeters
        val dist = if (polyMeters > 0.0) polyMeters else leg.segment.distanceMeters.coerceAtLeast(0.0)
        val pause = if (index == legs.lastIndex) 0L else safePause
        val start = cursor
        val end = start + safeTravel + pause
        cursor = end
        ScheduledPlaybackLeg(
            leg = leg,
            distanceMeters = dist,
            midpoint = leg.path.prefix(0.5f).lastOrNull() ?: RoutePoint(0.0, 0.0),
            startMs = start,
            travelDurationMs = safeTravel,
            pauseDurationMs = pause,
            endMs = end,
        )
    }
    return PlaybackSchedule(entries = entries, totalDurationMs = cursor)
}

/**
 * Returns the prefix of [points] covering [fraction] (0..1) of the polyline's total
 * latitude-corrected arc length, linearly interpolating the leading tip for jitter-free animation.
 */
internal fun slicePolyline(points: List<RoutePoint>, fraction: Float): List<RoutePoint> =
    MeasuredPolyline(points).prefix(fraction)

internal fun samplePlaybackFrame(
    schedule: PlaybackSchedule,
    elapsedMs: Long,
): TrailPlaybackFrame? {
    val entries = schedule.entries
    if (entries.isEmpty()) return null
    val totalMs = schedule.totalDurationMs.coerceAtLeast(1L)
    val clampedElapsed = elapsedMs.coerceIn(0L, totalMs)
    if (clampedElapsed >= totalMs) {
        val last = entries.last()
        return TrailPlaybackFrame(
            completedLines = schedule.lines,
            activeLine = emptyList(),
            headPoint = last.leg.points.lastOrNull(),
            legMidpoint = last.midpoint,
            legDistanceMeters = last.distanceMeters,
            legProgress = 1f,
            elapsedMs = totalMs,
            currentLegIndex = entries.lastIndex,
            totalLegs = entries.size,
            overallProgress = 1f,
            fromLabel = last.leg.fromLabel,
            toLabel = last.leg.toLabel,
            finished = true,
            stationPhotoId = last.leg.segment.toId,
            atStop = true,
        )
    }

    val legIndex = schedule.legIndexAt(clampedElapsed)
    val scheduled = entries[legIndex]
    val localMs = (clampedElapsed - scheduled.startMs).coerceAtLeast(0L)
    val rawT = (localMs.toFloat() / scheduled.travelDurationMs.toFloat()).coerceIn(0f, 1f)
    val easedT = easeInOutCubic(rawT)

    val completed = schedule.completedBefore[legIndex]
    val activeLine = scheduled.leg.path.prefix(easedT)

    return TrailPlaybackFrame(
        completedLines = completed,
        activeLine = activeLine,
        headPoint = activeLine.lastOrNull(),
        legMidpoint = scheduled.midpoint,
        legDistanceMeters = scheduled.distanceMeters,
        legProgress = easedT,
        elapsedMs = clampedElapsed,
        currentLegIndex = legIndex,
        totalLegs = entries.size,
        overallProgress = (clampedElapsed.toFloat() / totalMs.toFloat()).coerceIn(0f, 1f),
        fromLabel = scheduled.leg.fromLabel,
        toLabel = scheduled.leg.toLabel,
        finished = false,
        stationPhotoId = if (rawT < 0.5f) scheduled.leg.segment.fromId else scheduled.leg.segment.toId,
        atStop = localMs == 0L || localMs >= scheduled.travelDurationMs,
    )
}

internal fun samplePlaybackFrame(
    legs: List<PlaybackLeg>,
    elapsedMs: Long,
): TrailPlaybackFrame? = samplePlaybackFrame(buildPlaybackSchedule(legs), elapsedMs)

/**
 * Frame-rate-independent exponential smoothing factor so 60Hz, 90Hz, and 120Hz displays
 * exhibit identical camera motion without snapping.
 */
internal fun exponentialDampFactor(lambdaPerSec: Double, dtSec: Double): Double {
    if (dtSec <= 0.0 || lambdaPerSec <= 0.0) return 0.0
    return (1.0 - exp(-lambdaPerSec * dtSec.coerceIn(0.0, 0.1))).coerceIn(0.0, 1.0)
}

/**
 * Computes a comfortable Web Mercator zoom level for the active leg so the route fits nicely
 * (~45% of viewport width) without erratic yo-yo zooming between short hops and long inter-city legs.
 */
internal fun playbackTargetZoomForLeg(
    legDistanceMeters: Double,
    tripOverviewZoom: Double,
    latitude: Double,
    viewportWidthPx: Double,
    tileSizePx: Double,
): Double {
    val overview = tripOverviewZoom.coerceIn(2.5, 16.0)
    val maxPlaybackZoom = (overview + 3.2).coerceAtMost(15.2)
    val minPlaybackZoom = overview.coerceAtMost(maxPlaybackZoom)
    if (legDistanceMeters <= 1.0 || viewportWidthPx <= 1.0 || tileSizePx <= 1.0) {
        return maxPlaybackZoom
    }
    val cosLat = cos(Math.toRadians(latitude.coerceIn(-85.0, 85.0))).coerceAtLeast(0.15)
    val desiredWorldSpanMeters = legDistanceMeters / 0.45
    val ratio = (EARTH_CIRCUMFERENCE_METERS * cosLat * (viewportWidthPx / tileSizePx)) / desiredWorldSpanMeters
    val idealZoom = if (ratio > 0.0) ln(ratio) / ln(2.0) else overview
    return idealZoom.coerceIn(minPlaybackZoom, maxPlaybackZoom)
}

/**
 * Advances the playback camera one time-step using frame-rate-independent exponential damping.
 * When transitioning to a longer leg (zooming out), prioritizes widening the view gently before
 * panning rapidly so the map glides smoothly instead of jumping across tiles.
 */
internal fun stepPlaybackCamera(
    current: PlaybackCameraState,
    head: RoutePoint,
    legMidpoint: RoutePoint?,
    targetZoom: Double,
    dtSec: Double,
    viewportWidthPx: Double,
    tileSizePx: Double,
): PlaybackCameraState {
    val mid = legMidpoint ?: head
    val focusLat = head.latitude * 0.68 + mid.latitude * 0.32
    val focusLon = interpolateLongitude(head.longitude, mid.longitude, 0.32)

    val zoomingOut = targetZoom < current.zoom - 0.30
    val lambdaZoom = if (zoomingOut) 3.0 else 1.8

    val cosLat = cos(Math.toRadians(current.latitude.coerceIn(-85.0, 85.0))).coerceAtLeast(0.15)
    val viewportSpanMeters = if (tileSizePx > 0.0) {
        (EARTH_CIRCUMFERENCE_METERS * cosLat / 2.0.pow(current.zoom)) * (viewportWidthPx / tileSizePx)
    } else {
        10_000.0
    }
    val distToFocusMeters = distanceBetween(
        Wgs84(current.latitude, current.longitude),
        Wgs84(focusLat, focusLon),
    )
    val comfortRadiusMeters = (viewportSpanMeters * 0.18).coerceAtLeast(150.0)
    val lambdaPos = when {
        zoomingOut -> 1.9
        distToFocusMeters < comfortRadiusMeters -> 1.5
        else -> 2.8
    }

    val zoomAlpha = exponentialDampFactor(lambdaZoom, dtSec)
    val posAlpha = exponentialDampFactor(lambdaPos, dtSec)

    return PlaybackCameraState(
        latitude = current.latitude + (focusLat - current.latitude) * posAlpha,
        longitude = interpolateLongitude(current.longitude, focusLon, posAlpha),
        zoom = current.zoom + (targetZoom - current.zoom) * zoomAlpha,
    )
}
