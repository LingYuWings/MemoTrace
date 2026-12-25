package com.lingyuwings.memotrace.map

import kotlin.math.abs
import kotlin.math.pow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaybackCameraTest {
    private fun route(vararg steps: Double): PlaybackSchedule {
        var x = 0.0
        return buildPlaybackSchedule(steps.mapIndexed { index, step ->
            val from = RoutePoint(0.0, x)
            x = wrapLongitude(x + step)
            val to = RoutePoint(0.0, x)
            val leg = PhotoSegment(index.toLong(), Wgs84(0.0, from.longitude), index + 1L, Wgs84(0.0, x), 0.0)
            PlaybackLeg(leg, buildCurvedArc(from, to, steps = 36), "", "")
        })
    }

    private class Shot(val schedule: PlaybackSchedule, val overview: Double = 5.0) {
        private val track = PlaybackCameraTrack(schedule, overview, 960.0, 640.0, 512.0)

        fun at(ms: Long) = track.target(checkNotNull(samplePlaybackFrame(schedule, ms)))

        fun follow(
            ms: Long,
            previous: Long,
            current: PlaybackCameraState,
            seeking: Boolean = false,
            reducedMotion: Boolean = false,
        ): PlaybackCameraState {
            val frame = checkNotNull(samplePlaybackFrame(schedule, ms)).copy(seeking = seeking, reducedMotion = reducedMotion)
            return track.follow(frame, previous, current)
        }

        fun sample(fraction: Double, leg: Int = 0): PlaybackCameraState {
            val entry = schedule.entries[leg]
            return at(entry.startMs + (entry.travelDurationMs * fraction).toLong())
        }

        fun pullback() = sample(0.0).zoom - sample(0.5).zoom
    }

    @Test fun localHopsStaySteadyAndLongerLegsRevealMoreOfTheRoute() {
        val walk = Shot(route(0.002), 14.5)
        val city = Shot(route(0.045), 10.5)
        val rail = Shot(route(2.0), 5.5)
        assertEquals(0.0, walk.pullback(), 0.03)
        assertTrue("city pullback ${city.pullback()}", city.pullback() in 0.15..0.95)
        assertTrue("rail pullback ${rail.pullback()}", rail.pullback() > city.pullback() + 0.6)
        assertTrue(rail.pullback() <= 2.6)
        assertTrue(rail.sample(0.5).zoom >= rail.overview)
    }

    @Test fun openingAndArrivalEaseIntoAStableCruiseOnPlaybackTime() {
        val shot = Shot(route(5.0))
        val start = shot.sample(0.0).zoom
        val cruise = shot.sample(0.5).zoom
        assertTrue(start > cruise + 1.0)
        assertTrue(start - shot.sample(0.04).zoom < 0.06)
        assertTrue(shot.sample(0.32).zoom < start - (start - cruise) * 0.6)
        assertEquals(cruise, shot.sample(0.46).zoom, 0.015)
        assertEquals(cruise, shot.sample(0.54).zoom, 0.015)
        assertEquals(start, shot.sample(1.0).zoom, 1e-8)
        for (i in 1..50) {
            val progress = i / 100.0
            assertTrue(shot.sample(progress).zoom <= shot.sample(progress - 0.01).zoom + 1e-8)
            assertEquals(shot.sample(progress).zoom, shot.sample(1.0 - progress).zoom, 0.01)
        }
    }

    @Test fun connectedLegsHoldTheSameCameraThroughEachPauseAndAtDeparture() {
        val shot = Shot(route(4.0, 0.002, -3.0, 0.02))
        shot.schedule.entries.zipWithNext().forEach { (leg, next) ->
            val arrival = shot.at(leg.startMs + leg.travelDurationMs)
            assertEquals(arrival, shot.at(next.startMs - 1))
            assertEquals(arrival, shot.at(next.startMs))
            assertEquals(arrival.zoom, shot.at(next.startMs + 16).zoom, 0.015)
            assertEquals(leg.leg.points.last().longitude, arrival.longitude, 1e-8)
        }
        val start = shot.sample(0.0, 1).zoom
        val end = shot.sample(1.0, 1).zoom
        assertTrue(shot.sample(0.5, 1).zoom in minOf(start, end) - 1e-8..maxOf(start, end) + 1e-8)
    }

    @Test fun scaledTripsKeepZoomVelocityBoundedAcrossShortAndLongLegs() {
        val shot = Shot(route(*DoubleArray(36) { if (it % 2 == 0) 6.0 else -0.002 }))
        var previous = shot.at(0)
        for (t in 16L..shot.schedule.totalDurationMs step 16) {
            val state = shot.at(t)
            assertTrue("zoom at $t", state.zoom in shot.overview..shot.overview + 3.2)
            assertTrue("abrupt change at $t", abs(previous.zoom - state.zoom) < 0.045)
            previous = state
        }
    }

    @Test fun followingUsesPlaybackTimeAtBothSpeedsWithoutLosingTheZoomAtCruise() {
        val shot = Shot(route(5.0))
        val leg = shot.schedule.entries.single()
        fun run(stepMs: Long, until: Long): PlaybackCameraState {
            var previous = 0L
            var current = PlaybackCameraState(0.0, 2.5, shot.overview)
            while (previous < until) {
                val time = minOf(previous + stepMs, until)
                val next = shot.follow(time, previous, current)
                assertTrue(abs(next.zoom - current.zoom) <= 2.9 * (time - previous) / 1000.0)
                current = next
                previous = time
            }
            return current
        }
        val cruise = leg.travelDurationMs / 2
        assertEquals(shot.at(cruise).zoom, run(16, cruise).zoom, 0.09)
        assertTrue(run(16, leg.travelDurationMs).zoom > run(16, cruise).zoom + 1.1)
        for (progress in listOf(0.1, 0.25, 0.5, 0.75, 1.0)) {
            val time = (progress * leg.travelDurationMs).toLong()
            val slow = run(32, time)
            val fast = run(8, time)
            assertEquals(slow.zoom, fast.zoom, 0.05)
            assertEquals(slow.longitude, fast.longitude, 0.08)
        }
    }

    @Test fun seekAndReducedMotionSnapToTheRequestedTimeWithoutDriftingWhilePaused() {
        val shot = Shot(route(5.0))
        val current = PlaybackCameraState(0.0, -2.0, 15.0)
        val ms = shot.schedule.totalDurationMs / 3
        assertEquals(current, shot.follow(ms, ms, current))
        assertEquals(shot.at(ms), shot.follow(ms, ms - 12, current, seeking = true))
        assertEquals(shot.at(ms), shot.follow(ms, ms + 3, current))
        assertEquals(shot.at(0), shot.follow(0, -1, current, reducedMotion = true))
    }

    @Test fun replayStartsFromTheOverviewWithoutBeingMistakenForABackwardSeek() {
        val shot = Shot(route(4.0))
        val overview = PlaybackCameraState(0.0, 2.0, shot.overview)
        assertEquals(overview, shot.follow(0L, shot.schedule.totalDurationMs, overview))
        assertEquals(shot.at(0), shot.follow(0L, shot.schedule.totalDurationMs, overview, seeking = true))
    }

    @Test fun enteringALongTripFromStreetLevelReframesBeforeTheFastPart() {
        val shot = Shot(route(5.0))
        var current = PlaybackCameraState(0.0, 0.0, 18.0)
        val middle = shot.schedule.totalDurationMs / 2
        for (t in 16L..middle step 16) current = shot.follow(t, t - 16L, current)
        assertEquals(shot.at(middle).zoom, current.zoom, 0.25)
    }

    @Test fun cameraUsesTheTravelAxisAndHonorsTheViewportAcrossDensities() {
        val schedule = route(1.0)
        val frame = checkNotNull(samplePlaybackFrame(schedule, schedule.totalDurationMs / 2))
        fun cruise(w: Double, h: Double, tile: Double) =
            PlaybackCameraTrack(schedule, 5.0, w, h, tile).target(frame).zoom
        val portrait = cruise(320.0, 640.0, 256.0)
        val landscape = cruise(640.0, 320.0, 256.0)
        assertTrue(landscape > portrait + 0.4)
        assertEquals(portrait, cruise(640.0, 1280.0, 512.0), 1e-8)
        assertEquals(portrait, cruise(320.0, 180.0, 256.0), 1e-8)
    }

    @Test fun highLatitudeDateLineTripKeepsTheHeadInView() {
        val a = Wgs84(76.0, 178.0)
        val b = Wgs84(77.0, -178.0)
        val segment = PhotoSegment(1, a, 2, b, distanceBetween(a, b))
        val arc = buildCurvedArc(RoutePoint(a.latitude, a.longitude), RoutePoint(b.latitude, b.longitude))
        val schedule = buildPlaybackSchedule(listOf(PlaybackLeg(segment, arc, "", "")))
        val fit = computeFitCamera(listOf(a, b), 640.0, 320.0, paddingPx = 64.0)
        val track = PlaybackCameraTrack(schedule, fit.zoom, 640.0, 320.0, DEFAULT_TILE_SIZE_PX)
        var camera = PlaybackCameraState(fit.center.latitude, fit.center.longitude, fit.zoom)
        for (ms in 16L..schedule.totalDurationMs step 16) {
            val frame = checkNotNull(samplePlaybackFrame(schedule, ms))
            camera = track.follow(frame, ms - 16, camera)
            assertTrue(abs(camera.longitude) >= 177.0)
            assertTrue(camera.zoom in fit.zoom..fit.zoom + 3.2)
            val head = checkNotNull(frame.headPoint)
            val position = wgs84ToWorldPixel(Wgs84(camera.latitude, camera.longitude), camera.zoom)
            val point = wgs84ToWorldPixel(Wgs84(head.latitude, head.longitude), camera.zoom)
            val world = DEFAULT_TILE_SIZE_PX * 2.0.pow(camera.zoom)
            val dx = abs(point.x - position.x)
            assertTrue("horizontal framing at $ms", minOf(dx, world - dx) < 320.0)
            assertTrue("vertical framing at $ms", abs(point.y - position.y) < 160.0)
        }
    }

    @Test fun theHeadStaysVisibleEvenWhenTheWholeArcCannotFitAtMinimumZoom() {
        val a = Wgs84(-75.0, 0.0)
        val b = Wgs84(75.0, 0.0)
        val segment = PhotoSegment(1, a, 2, b, distanceBetween(a, b))
        val arc = buildCurvedArc(RoutePoint(a.latitude, a.longitude), RoutePoint(b.latitude, b.longitude))
        val schedule = buildPlaybackSchedule(listOf(PlaybackLeg(segment, arc, "", "")))
        val track = PlaybackCameraTrack(schedule, 3.0, 640.0, 180.0, DEFAULT_TILE_SIZE_PX)
        var camera = PlaybackCameraState(0.0, 0.0, 3.0)
        for (ms in 16L..schedule.totalDurationMs step 16) {
            val frame = checkNotNull(samplePlaybackFrame(schedule, ms))
            camera = track.follow(frame, ms - 16, camera)
            if (ms < 320) continue
            val head = checkNotNull(frame.headPoint)
            val headY = wgs84ToWorldPixel(Wgs84(head.latitude, head.longitude), camera.zoom).y
            val centerY = wgs84ToWorldPixel(Wgs84(camera.latitude, camera.longitude), camera.zoom).y
            assertTrue("head outside the short viewport at $ms", abs(headY - centerY) < 70.0)
        }
    }
}
