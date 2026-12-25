package com.lingyuwings.memotrace.map

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.ViewGroup
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.dp
import com.lingyuwings.memotrace.R
import com.lingyuwings.memotrace.descendants
import com.lingyuwings.memotrace.photo.PENDING_THUMBNAIL
import com.lingyuwings.memotrace.photo.TripPhoto
import com.lingyuwings.memotrace.renderCompactUi
import com.lingyuwings.memotrace.ui.MapCacheSetting
import com.lingyuwings.memotrace.ui.formatRouteDistance
import com.lingyuwings.memotrace.ui.theme.ThemeMode
import java.io.ByteArrayOutputStream
import kotlin.math.roundToInt
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "zh-rCN-w360dp-h640dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class MapLayoutTest {
    @get:Rule val tempDir = TemporaryFolder()

    @After fun cleanUpTileCache() {
        resetMapTileDiskCacheForTest(null)
    }
    @Test fun compactPlaybackBarKeepsIndependentAccessibleControlsAtDoubleFontScale() {
        verifyCompactPlaybackControls()
    }

    private fun verifyCompactPlaybackControls() {
        val leg = PlaybackLeg(
            PhotoSegment(1, Wgs84(0.0, 0.0), 2, Wgs84(0.0, 1.0), 1000.0),
            listOf(RoutePoint(0.0, 0.0), RoutePoint(0.0, 1.0)), "很长的出发地点名称", "很长的抵达地点名称",
        )
        val frame = samplePlaybackFrame(listOf(leg), 500)!!
        renderCompactUi(ThemeMode.Dark, {
            Column {
                PlaybackHudBar(frame, true, 1f, null, null, {}, {}, {}, {}, {})
            }
        }) { activity, nodes ->
            val distance = activity.resources.formatRouteDistance(frame.legDistanceMeters.roundToInt())
            assertTrue(nodes.any { node ->
                node.config.getOrNull(SemanticsProperties.Text)?.any { distance in it.text } == true
            })
            val descriptions = nodes.flatMap { it.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty() }
            for (id in listOf(R.string.map_playback_seek, R.string.map_playback_pause, R.string.map_playback_stop)) {
                assertTrue(activity.getString(id) in descriptions)
            }
            val controls = nodes.filter {
                it.config.contains(SemanticsActions.OnClick) || it.config.contains(SemanticsActions.SetProgress)
            }
            assertEquals(4, controls.size)
            controls.forEachIndexed { i, node ->
                val bounds = node.touchBoundsInRoot
                assertTrue(bounds.left >= 0 && bounds.right <= 320)
                assertTrue("Control $i: $bounds", bounds.width >= 48f && bounds.height >= 48f)
                assertTrue(
                    "Touch bounds: ${controls.map { it.touchBoundsInRoot }}",
                    controls.drop(i + 1).none { bounds.overlaps(it.touchBoundsInRoot) },
                )
            }
        }
    }

    @Test
    @Config(qualifiers = "en-rUS-w360dp-h640dp-mdpi")
    fun englishPlaybackControlsAtDoubleFontScale() {
        verifyCompactPlaybackControls()
    }

    @Test
    @Config(qualifiers = "en-rUS-w360dp-h640dp-mdpi")
    fun englishMapControlsAtDoubleFontScale() {
        verifyCompactOfflineMap()
    }

    @Test fun compactOfflineMapKeepsControlsClearOfAttributionAtDoubleFontScale() {
        verifyCompactOfflineMap()
    }

    private fun verifyCompactOfflineMap() {
        val photos = (1L..2L).map { id ->
            TripPhoto(
                1, "sample", "sample-$id", "$id.png", id, "2026-01-01 00:00:00", null, null,
                0.0, id.toDouble(), id = id,
            )
        }
        val groups = buildPhotoPlaceGroups(photos)
        renderCompactUi(ThemeMode.Light, {
            Column {
                TrailMapScreen(photos, groups, false, "", {}, modifier = Modifier.height(320.dp))
            }
        }) { activity, nodes ->
            val credit = nodes.single { node ->
                node.config.getOrNull(SemanticsProperties.Text)?.any {
                    it.text == activity.getString(R.string.osm_offline_canvas)
                } == true
            }.boundsInRoot
            val actions = listOf(R.string.map_zoom_in, R.string.map_zoom_out, R.string.map_fit_bounds, R.string.map_playback_play)
            for (id in actions) {
                val title = activity.getString(id)
                val button = nodes.single { node ->
                    title in node.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty() ||
                        node.config.getOrNull(SemanticsProperties.Text)?.any { it.text == title } == true
                }.touchBoundsInRoot
                assertTrue("$title $button", button.width >= 48f && button.height >= 48f)
                assertTrue("$title $button vs $credit", !button.overlaps(credit))
            }
        }
    }

    @Test fun seekFromTheEndBackToAnArrivalKeepsPlaybackPausedAndRestoresTheStation() {
        val photos = (1L..3L).map { id ->
            TripPhoto(
                1, "sample-$id", "sample-$id", "$id.png", id, "2026-01-01 00:00:00", null, null,
                0.0, id.toDouble(), id = id,
            )
        }
        val groups = buildPhotoPlaceGroups(photos).map { it.copy(customName = "站${it.index}", note = "备注${it.index}") }
        renderCompactUi(ThemeMode.Dark, {
            TrailMapScreen(photos, groups, false, "", {})
        }) { activity, initial ->
            fun nodes() = descendants(initial.first())
            fun SemanticsNode.hasText(text: String) =
                config.getOrNull(SemanticsProperties.Text)?.any { text in it.text } == true
            fun click(id: Int) {
                val text = activity.getString(id)
                val node = nodes().singleOrNull {
                    it.config.contains(SemanticsActions.OnClick) && (it.hasText(text) ||
                        text in it.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty())
                } ?: error("Missing $text. Controls: " +
                    nodes().flatMap { it.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty() })
                assertTrue(node.config[SemanticsActions.OnClick].action!!.invoke())
                advanceUiTime(80)
            }
            fun slider() = nodes().single { it.config.contains(SemanticsActions.SetProgress) }
            fun seek(progress: Float) {
                val from = slider().config[SemanticsProperties.ProgressBarRangeInfo].current
                assertTrue("Seek $from -> $progress", slider().config[SemanticsActions.SetProgress].action!!.invoke(progress))
                advanceUiTime(200)
                assertEquals(progress, slider().config[SemanticsProperties.ProgressBarRangeInfo].current, 0.001f)
            }
            click(R.string.map_playback_play)
            click(R.string.map_playback_pause)
            seek(0.25f)
            seek(1f)
            assertTrue(nodes().any { it.hasText(activity.resources.getQuantityString(R.plurals.map_playback_finished, 2, 2)) })
            seek(0.5f)
            assertTrue(nodes().any { it.hasText(activity.getString(R.string.map_playback_arrival, "站2")) })
            assertTrue(nodes().any { it.hasText("备注2") })
            click(R.string.map_playback_stop)
            assertTrue(nodes().none { it.config.contains(SemanticsActions.SetProgress) })
        }
    }

    @Test fun arrivalKeepsMapHeightStableWhenTheDistanceCaptionDisappears() {
        verifyStableMapHeight(1f)
        verifyStableMapHeight(2f)
    }

    private fun verifyStableMapHeight(fontScale: Float) {
        val segment = PhotoSegment(1, Wgs84(0.0, 0.0), 2, Wgs84(0.0, 2.0), 0.0)
        val leg = PlaybackLeg(segment, listOf(RoutePoint(0.0, 0.0), RoutePoint(0.0, 2.0)), "A", "B")
        val back = PlaybackLeg(PhotoSegment(2, segment.to, 1, segment.from, 0.0), leg.points.reversed(), "B", "A")
        val schedule = buildPlaybackSchedule(listOf(leg, back))
        val photo = TripPhoto(
            1, "sample", "sample", PENDING_THUMBNAIL, 1L, "2026-01-01 00:00:00", null, null,
            0.0, 0.0, id = 1L,
        )
        val travel = checkNotNull(samplePlaybackFrame(schedule, 150L))
        val arrival = checkNotNull(samplePlaybackFrame(schedule, schedule.entries.first().travelDurationMs))
        renderCompactUi(ThemeMode.Light, {
            Column {
                for (frame in listOf(travel, arrival)) {
                    Box(Modifier.testTag("hud")) {
                        PlaybackHudBar(frame, true, 1f, null, photo, {}, {}, {}, {}, {})
                    }
                }
            }
        }, fontScale = fontScale) { _, nodes ->
            val bars = nodes.filter { it.config.getOrNull(SemanticsProperties.TestTag) == "hud" }
            assertEquals(2, bars.size)
            assertEquals(bars[0].boundsInRoot.height, bars[1].boundsInRoot.height, 0.1f)
        }
    }

    @Test fun movingHeadStaysOnTheEquatorialTrailDuringContinuousZoom() {
        val photos = (0L..1L).map { i ->
            TripPhoto(
                1, "sample-$i", "sample-$i", PENDING_THUMBNAIL, i, "2026-01-01 00:00:00", null, null,
                0.0, 3.0 * i, id = i + 1,
            )
        }
        val groups = buildPhotoPlaceGroups(photos)
        val segment = PhotoSegment(1, groups.first().center, 2, groups.last().center, 0.0)
        val points = listOf(RoutePoint(0.0, 0.0), RoutePoint(0.0, 3.0))
        val schedule = buildPlaybackSchedule(listOf(PlaybackLeg(segment, points, "", "")))
        val elapsed = mutableLongStateOf(-1L)
        renderCompactUi(ThemeMode.Light, {
            Box {
                OsmTrailView(
                    groups, schedule, false, {}, Modifier.size(320.dp),
                    playbackFrame = elapsed.longValue.takeIf { it >= 0 }?.let { samplePlaybackFrame(schedule, it) },
                )
            }
        }, fontScale = 1f) { activity, _ ->
            val host = activity.findViewById<ViewGroup>(android.R.id.content).getChildAt(0)
            val bitmap = Bitmap.createBitmap(320, 320, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bitmap)
            val row = IntArray(320)
            // All vertices, the camera and the head are on the equator, so any scale
            // must paint the blue playback stroke at the vertical center of the map.
            for (ms in 0L until schedule.totalDurationMs step 32) {
                elapsed.longValue = ms
                advanceUiTime(16)
                if (ms < 64) continue
                host.draw(canvas)
                bitmap.getPixels(row, 0, row.size, 0, 160, row.size, 1)
                assertTrue("head left the trail at $ms ms", row.count { it == TrailLineStyle.Playback.argb } >= 7)
            }
        }
    }

    @Test fun markerTipStaysAtItsCoordinateForDifferentMeasuredHeights() {
        renderCompactUi(ThemeMode.Light, {
            Box(Modifier.size(320.dp)) {
                Box(Modifier.mapAnchor(Offset(100f, 140f), 4.dp)) {
                    Text("短", style = MaterialTheme.typography.labelSmall)
                }
                Box(Modifier.mapAnchor(Offset(210f, 230f), 4.dp)) {
                    Text("高\n标记", style = MaterialTheme.typography.titleLarge)
                }
            }
        }) { _, nodes ->
            val labels = nodes.filter { it.config.contains(SemanticsProperties.Text) }
            assertEquals(2, labels.size)
            val short = labels.first().boundsInRoot
            val tall = labels.last().boundsInRoot
            assertTrue(tall.height > short.height)
            assertEquals(140f, short.bottom - 4f, 1f)
            assertEquals(230f, tall.bottom - 4f, 1f)
            assertEquals(100f, short.center.x, 1f)
            assertEquals(210f, tall.center.x, 1f)
        }
    }

    @Test fun mapNoticeStripCanBeDismissedWhileKeepingAttributionVisible() {
        val photos = (1L..2L).map { id ->
            TripPhoto(
                1, "sample", "sample-$id", PENDING_THUMBNAIL, id, "2026-01-01 00:00:00", null, null,
                0.0, id.toDouble(), id = id,
            )
        }
        val groups = buildPhotoPlaceGroups(photos)
        renderCompactUi(ThemeMode.Light, {
            TrailMapScreen(photos, groups, onlineMapEnabled = false, apiKey = "", onOpenSettings = {})
        }) { activity, initial ->
            fun nodes() = descendants(initial.first())
            val noticeText = activity.getString(R.string.osm_banner_disabled)
            val dismissDesc = activity.getString(R.string.map_dismiss_notice)
            val offlineLabel = activity.getString(R.string.osm_offline_canvas)

            assertTrue(nodes().any { node ->
                node.config.getOrNull(SemanticsProperties.Text)?.any { it.text == noticeText } == true
            })
            val dismiss = nodes().single {
                dismissDesc in it.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty()
            }
            assertTrue(dismiss.touchBoundsInRoot.width >= 48f && dismiss.touchBoundsInRoot.height >= 48f)
            assertTrue(dismiss.config[SemanticsActions.OnClick].action!!.invoke())
            advanceUiTime(120)

            assertTrue(nodes().none { node ->
                node.config.getOrNull(SemanticsProperties.Text)?.any { it.text == noticeText } == true
            })
            assertTrue(nodes().any { node ->
                node.config.getOrNull(SemanticsProperties.Text)?.any { it.text == offlineLabel } == true
            })
        }
    }

    @Test fun attributionLabelsMatchEsriOsmGoogleAndOfflineModes() {
        val schedule = buildPlaybackSchedule(emptyList())
        val googleSession = GoogleTileSession(
            apiKey = "test-key",
            sessionToken = "test-token",
            expiryEpochSeconds = (System.currentTimeMillis() / 1000L) + 3600L,
            language = MapLabelLanguage.Chinese,
        )
        val cases = listOf(
            Triple(false, FreeMapTileSource.Esri, null) to R.string.osm_offline_canvas,
            Triple(true, FreeMapTileSource.Esri, null) to R.string.esri_attribution,
            Triple(true, FreeMapTileSource.OpenStreetMap, null) to R.string.osm_attribution,
            Triple(true, FreeMapTileSource.Esri, googleSession) to R.string.google_attribution,
        )
        for ((config, expectedRes) in cases) {
            val (online, source, google) = config
            renderCompactUi(ThemeMode.Light, {
                OsmTrailView(
                    groups = emptyList(),
                    schedule = schedule,
                    onlineTilesEnabled = online,
                    onGroupClick = {},
                    tileSource = source,
                    googleTileSession = google,
                    modifier = Modifier.size(320.dp),
                )
            }, fontScale = 1f) { activity, nodes ->
                val expected = activity.getString(expectedRes)
                assertTrue("Expected attribution: $expected", nodes.any { node ->
                    node.config.getOrNull(SemanticsProperties.Text)?.any { it.text == expected } == true
                })
            }
        }
    }

    @Test fun mapCacheSettingShowsUsageAndClearsCacheAtDoubleFontScale() {
        resetMapTileDiskCacheForTest(tempDir.root)
        val context = RuntimeEnvironment.getApplication()
        val pngBytes = ByteArrayOutputStream().use { out ->
            Bitmap.createBitmap(4, 4, Bitmap.Config.ARGB_8888).apply {
                eraseColor(android.graphics.Color.GREEN)
                compress(Bitmap.CompressFormat.PNG, 100, out)
            }
            out.toByteArray()
        }
        runBlocking {
            assertTrue(loadTileForCache(context, TileKey("esri-street", 5, 1, 2), currentMapCacheEpoch()) { pngBytes })
            assertTrue(mapCacheBytes(context) > 0L)
        }
        renderCompactUi(ThemeMode.Light, {
            MapCacheSetting()
        }) { activity, initial ->
            fun nodes() = descendants(initial.first())
            val clearLabel = activity.getString(R.string.map_cache_clear)
            advanceUiTime(160)
            val clearButton = nodes().single { node ->
                node.config.getOrNull(SemanticsProperties.Text)?.any { it.text == clearLabel } == true
            }
            assertTrue("clear touch height ${clearButton.touchBoundsInRoot}", clearButton.touchBoundsInRoot.height >= 48f)
            assertTrue("clear touch width ${clearButton.touchBoundsInRoot}", clearButton.touchBoundsInRoot.width >= 48f)
            assertFalse(clearButton.config.contains(SemanticsProperties.Disabled))
            assertTrue(clearButton.config[SemanticsActions.OnClick].action!!.invoke())
            advanceUiTime(240)
            runBlocking { assertEquals(0L, mapCacheBytes(activity)) }
            val afterClear = nodes().single { node ->
                node.config.getOrNull(SemanticsProperties.Text)?.any { it.text == clearLabel } == true
            }
            assertTrue(afterClear.config.contains(SemanticsProperties.Disabled))
        }
    }
}
