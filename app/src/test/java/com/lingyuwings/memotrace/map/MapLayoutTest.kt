package com.lingyuwings.memotrace.map

import android.os.Looper
import android.view.View
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.lingyuwings.memotrace.R
import com.lingyuwings.memotrace.photo.TripPhoto
import com.lingyuwings.memotrace.ui.theme.MemoTraceTheme
import com.lingyuwings.memotrace.ui.theme.ThemeMode
import java.time.Duration
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowChoreographer

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "zh-rCN-w360dp-h640dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@OptIn(InternalComposeUiApi::class)
class MapLayoutTest {
    private fun descendants(node: SemanticsNode): List<SemanticsNode> =
        listOf(node) + node.children.flatMap(::descendants)

    private fun render(mode: ThemeMode, content: @Composable () -> Unit, verify: (ComponentActivity, List<SemanticsNode>) -> Unit) {
        val controller = Robolectric.buildActivity(ComponentActivity::class.java).setup()
        try {
            val activity = controller.get()
            val view = ComposeView(activity).apply {
                setContent {
                    CompositionLocalProvider(LocalDensity provides Density(1f, 2f)) {
                        MemoTraceTheme(mode) {
                            Surface(Modifier.width(320.dp).height(480.dp)) { content() }
                        }
                    }
                }
            }
            activity.setContentView(view)
            shadowOf(Looper.getMainLooper()).idleFor(300, TimeUnit.MILLISECONDS)
            view.measure(
                View.MeasureSpec.makeMeasureSpec(320, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(480, View.MeasureSpec.EXACTLY),
            )
            view.layout(0, 0, 320, 480)
            val root = (view.getChildAt(0) as RootForTest).semanticsOwner.rootSemanticsNode
            verify(activity, descendants(root))
        } finally {
            controller.pause().stop().destroy()
        }
    }

    @Test fun compactPlaybackBarKeepsIndependentAccessibleControlsAtDoubleFontScale() {
        val leg = PlaybackLeg(
            PhotoSegment(1, Wgs84(0.0, 0.0), 2, Wgs84(0.0, 1.0), 1000.0),
            listOf(RoutePoint(0.0, 0.0), RoutePoint(0.0, 1.0)), "很长的出发地点名称", "很长的抵达地点名称",
        )
        val frame = samplePlaybackFrame(listOf(leg), 500)!!
        render(ThemeMode.Dark, {
            Column {
                PlaybackHudBar(frame, true, 1f, null, null, {}, {}, {}, {}, {})
            }
        }) { activity, nodes ->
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

    @Test fun compactOfflineMapKeepsControlsClearOfAttributionAtDoubleFontScale() {
        val photos = (1L..2L).map { id ->
            TripPhoto(
                1, "sample", "sample-$id", "$id.png", id, "2026-01-01 00:00:00", null, null,
                0.0, id.toDouble(), id = id,
            )
        }
        val groups = buildPhotoPlaceGroups(photos)
        render(ThemeMode.Light, {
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
        // Run the Compose clock at display cadence instead of dispatching frames without delay.
        ShadowChoreographer.setPaused(true)
        ShadowChoreographer.setFrameDelay(Duration.ofMillis(16))
        val photos = (1L..3L).map { id ->
            TripPhoto(
                1, "sample-$id", "sample-$id", "$id.png", id, "2026-01-01 00:00:00", null, null,
                0.0, id.toDouble(), id = id,
            )
        }
        val groups = buildPhotoPlaceGroups(photos).map { it.copy(customName = "站${it.index}", note = "备注${it.index}") }
        render(ThemeMode.Dark, {
            TrailMapScreen(photos, groups, false, "", {})
        }) { activity, initial ->
            val main = shadowOf(Looper.getMainLooper())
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
                main.idleFor(80, TimeUnit.MILLISECONDS)
            }
            fun slider() = nodes().single { it.config.contains(SemanticsActions.SetProgress) }
            fun seek(progress: Float) {
                val from = slider().config[SemanticsProperties.ProgressBarRangeInfo].current
                assertTrue("Seek $from -> $progress", slider().config[SemanticsActions.SetProgress].action!!.invoke(progress))
                main.idleFor(200, TimeUnit.MILLISECONDS)
                assertEquals(progress, slider().config[SemanticsProperties.ProgressBarRangeInfo].current, 0.001f)
            }
            click(R.string.map_playback_play)
            click(R.string.map_playback_pause)
            seek(0.25f)
            seek(1f)
            assertTrue(nodes().any { it.hasText(activity.getString(R.string.map_playback_finished, 2)) })
            seek(0.5f)
            assertTrue(nodes().any { it.hasText(activity.getString(R.string.map_playback_arrival, "站2")) })
            assertTrue(nodes().any { it.hasText("备注2") })
            click(R.string.map_playback_stop)
            assertTrue(nodes().none { it.config.contains(SemanticsActions.SetProgress) })
        }
    }

    @Test fun markerTipStaysAtItsCoordinateForDifferentMeasuredHeights() {
        render(ThemeMode.Light, {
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
