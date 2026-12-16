package com.lingyuwings.memotrace.map

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.dp
import com.lingyuwings.memotrace.R
import com.lingyuwings.memotrace.descendants
import com.lingyuwings.memotrace.photo.TripPhoto
import com.lingyuwings.memotrace.renderCompactUi
import com.lingyuwings.memotrace.ui.formatRouteDistance
import com.lingyuwings.memotrace.ui.theme.ThemeMode
import kotlin.math.roundToInt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "zh-rCN-w360dp-h640dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class MapLayoutTest {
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
}
