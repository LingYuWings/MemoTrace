package com.lingyuwings.memotrace.map

import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.ln1p
import kotlin.math.log2
import kotlin.math.pow

internal const val PLAYBACK_OVERVIEW_DURATION_MS = 950L
private const val MAX_DETAIL_ABOVE_OVERVIEW = 3.2
private const val EARTH_CIRCUMFERENCE_METERS = 40_075_016.686

internal data class PlaybackCameraState(
    val latitude: Double,
    val longitude: Double,
    val zoom: Double,
)

/** Zero velocity and acceleration at both ends, including when joining a stationary hold. */
internal fun smoothCameraProgress(value: Double): Double {
    val t = value.coerceIn(0.0, 1.0)
    return t * t * t * (10.0 + t * (6.0 * t - 15.0))
}

/**
 * Plan each leg once for this viewport. Both renderers and the scrubber sample the same
 * timeline. Using the clock here, rather than the already eased distance, opens the view
 * before the head accelerates and keeps it wide while the head moves fastest.
 */
internal class PlaybackCameraTrack(
    schedule: PlaybackSchedule,
    overviewZoom: Double,
    viewportWidthPx: Double,
    viewportHeightPx: Double,
    tileSizePx: Double,
) {
    private val entries = schedule.entries
    private val totalMs = schedule.totalDurationMs
    private val tileWidthRatio = tileSizePx / viewportWidthPx.coerceAtLeast(1.0)
    private val tileHeightRatio = tileSizePx / viewportHeightPx.coerceAtLeast(1.0)
    private val cruise = DoubleArray(entries.size)
    private val stops = DoubleArray(entries.size + 1) { playbackZoomLimit(overviewZoom) }

    init {
        for ((index, leg) in entries.withIndex()) {
            val wide = playbackTargetZoomForLeg(
                leg.distanceMeters, overviewZoom, leg.midpoint.latitude,
                leg.viewportSpan(viewportWidthPx, viewportHeightPx), tileSizePx,
            )
            cruise[index] = wide
            // Walking between nearby photos needs no zoom cycle. Bound the change by travel
            // time too, since the schedule compresses long trips with many stops.
            val pullback = 0.32 * ln1p((leg.distanceMeters - 350.0).coerceAtLeast(0.0) / 1_300.0)
            val near = wide + minOf(pullback, 2.25, leg.travelDurationMs * 0.00053)
            stops[index] = minOf(stops[index], near)
            stops[index + 1] = minOf(stops[index + 1], near)
        }
        // Both legs share a stop. Spread a large scale change across adjacent short legs
        // instead of zooming all the way in and out again on a brief walk between trains.
        for (i in entries.indices) {
            stops[i + 1] = minOf(stops[i + 1], stops[i] + entries[i].travelDurationMs * 0.0008)
        }
        for (i in entries.indices.reversed()) {
            stops[i] = minOf(stops[i], stops[i + 1] + entries[i].travelDurationMs * 0.0008)
        }
    }

    /**
     * Advance by playback time. Scrubbing and reduced motion go straight to the keyed
     * frame, while normal playback glides from the camera the user left on screen.
     */
    fun follow(frame: TrailPlaybackFrame, previousMs: Long, current: PlaybackCameraState): PlaybackCameraState {
        // Replay starts from the overview. Only an explicit scrub should jump to stop one.
        val previous = if (previousMs == totalMs && frame.elapsedMs == 0L) -1L else previousMs
        val seek = frame.isSeekFrom(previous) || (previous < 0L && frame.elapsedMs > 120L)
        val deltaMs = frame.elapsedMs - previous.coerceAtLeast(0L)
        if (!seek && deltaMs == 0L) return current
        val desired = target(frame)
        val next = if (seek) desired else stepPlaybackCamera(current, desired, deltaMs / 1000.0)
        val head = frame.headPoint ?: return next
        val entry = if (seek) 1.0 else smoothCameraProgress(frame.elapsedMs / 320.0)
        return keepHeadVisible(head, next, entry)
    }

    /**
     * A continent can still exceed the viewport at a provider's minimum zoom. Ease
     * the camera toward the head near the edges in projected pixels, including
     * across the date line. Leave the inner half of the viewport unchanged.
     */
    private fun keepHeadVisible(head: RoutePoint, camera: PlaybackCameraState, entry: Double): PlaybackCameraState {
        val tip = wgs84ToWorldPixel(Wgs84(head.latitude, head.longitude), 0.0, 1.0)
        val center = wgs84ToWorldPixel(Wgs84(camera.latitude, camera.longitude), 0.0, 1.0)
        val dx = wrapLongitude(camera.longitude - head.longitude) / 360.0
        val dy = center.y - tip.y
        val offset = maxOf(abs(dx) * tileWidthRatio, abs(dy) * tileHeightRatio) * 2.0.pow(camera.zoom)
        if (offset <= 0.25) return camera

        // Compress the excess smoothly into the next 8% of the screen, leaving
        // space for the head marker instead of an abrupt stop at the viewport edge.
        val edge = 0.25 + 0.08 * (1.0 - exp(-(offset - 0.25) / 0.08))
        val remain = 1.0 - (1.0 - edge / offset) * entry
        val focus = worldPixelToWgs84(WorldPixel(tip.x + dx * remain, tip.y + dy * remain), 0.0, 1.0)
        return PlaybackCameraState(focus.latitude, focus.longitude, camera.zoom)
    }

    fun target(frame: TrailPlaybackFrame): PlaybackCameraState {
        val index = frame.currentLegIndex
        val leg = entries[index]
        val head = frame.headPoint ?: leg.midpoint
        val t = ((frame.elapsedMs - leg.startMs).toDouble() / leg.travelDurationMs).coerceIn(0.0, 1.0)
        val opening = smoothCameraProgress(minOf(t, 1.0 - t) / 0.46)
        val from = stops[index]
        val to = stops[index + 1]
        val wide = cruise[index]
        val zoom = if (wide < minOf(from, to)) {
            val near = if (t < 0.5) from else to
            near + (wide - near) * opening
        } else {
            from + (to - from) * smoothCameraProgress(t)
        }
        // Aim slightly toward the middle only in flight. Stops stay centered on the photo
        // even if the following leg reverses direction or crosses the antimeridian.
        val bias = 0.42 * opening
        return PlaybackCameraState(
            head.latitude + (leg.midpoint.latitude - head.latitude) * bias,
            interpolateLongitude(head.longitude, leg.midpoint.longitude, bias),
            zoom,
        )
    }
}

/** Available pixels along the leg direction, including short landscape viewports. */
private fun ScheduledPlaybackLeg.viewportSpan(width: Double, height: Double): Double {
    val points = leg.points
    if (points.size < 2 || width <= 1.0 || height <= 1.0) return minOf(width, height)
    val a = points.first()
    val b = points.last()
    val dx = abs(wrapLongitude(b.longitude - a.longitude)) * cos(Math.toRadians(midpoint.latitude))
    val dy = abs(b.latitude - a.latitude)
    val span = maxOf(dx / width, dy / height)
    return if (span > 0.0) hypot(dx, dy) / span else minOf(width, height)
}

/**
 * Frame-rate-independent exponential smoothing factor so 60Hz, 90Hz, and 120Hz displays
 * exhibit identical camera motion without snapping.
 */
internal fun exponentialDampFactor(lambdaPerSec: Double, dtSec: Double): Double {
    if (dtSec <= 0.0 || lambdaPerSec <= 0.0) return 0.0
    return (1.0 - exp(-lambdaPerSec * dtSec.coerceIn(0.0, 0.1))).coerceIn(0.0, 1.0)
}

private fun playbackZoomLimit(overview: Double): Double =
    maxOf(overview, minOf(overview + MAX_DETAIL_ABOVE_OVERVIEW, 15.2))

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
    val overview = tripOverviewZoom.coerceIn(2.0, 16.5)
    val maxPlaybackZoom = playbackZoomLimit(overview)
    if (legDistanceMeters <= 1.0 || viewportWidthPx <= 1.0 || tileSizePx <= 1.0) {
        return maxPlaybackZoom
    }
    val cosLat = cos(Math.toRadians(latitude.coerceIn(-85.0, 85.0))).coerceAtLeast(0.087)
    val desiredWorldSpanMeters = legDistanceMeters / 0.45
    val ratio = (EARTH_CIRCUMFERENCE_METERS * cosLat * (viewportWidthPx / tileSizePx)) / desiredWorldSpanMeters
    val idealZoom = if (ratio > 0.0) log2(ratio) else overview
    return idealZoom.coerceIn(overview, maxPlaybackZoom)
}

/** Keep the first pan and manual camera changes gentle, even at a very different scale. */
internal fun stepPlaybackCamera(
    current: PlaybackCameraState,
    target: PlaybackCameraState,
    dtSec: Double,
): PlaybackCameraState {
    if (dtSec <= 0.0) return current
    val zoomGap = target.zoom - current.zoom
    // A manually selected street view can be more than ten levels away. Remove that
    // excess exponentially before applying the normal speed limit inside the track.
    val excess = maxOf(0.0, -zoomGap - 2.0, zoomGap - MAX_DETAIL_ABOVE_OVERVIEW)
    val maxChange = 2.65 * dtSec + excess * exponentialDampFactor(4.0, dtSec)
    val zoomStep = (zoomGap * exponentialDampFactor(9.0, dtSec)).coerceIn(-maxChange, maxChange)
    val panSpeed = (8.0 / (1.0 + 0.45 * abs(zoomGap))).coerceAtLeast(3.0)
    val pan = exponentialDampFactor(panSpeed, dtSec)
    return PlaybackCameraState(
        latitude = current.latitude + (target.latitude - current.latitude) * pan,
        longitude = interpolateLongitude(current.longitude, target.longitude, pan),
        zoom = current.zoom + zoomStep,
    )
}
