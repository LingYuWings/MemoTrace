package com.lingyuwings.memotrace.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.height
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.WindowInfo
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.lingyuwings.memotrace.R
import com.lingyuwings.memotrace.descendants
import com.lingyuwings.memotrace.map.PhotoPlaceGroup
import com.lingyuwings.memotrace.map.Wgs84
import com.lingyuwings.memotrace.photo.TripPhoto
import com.lingyuwings.memotrace.renderCompactUi
import com.lingyuwings.memotrace.ui.theme.ThemeMode
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "en-rUS-w360dp-h640dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class JournalLayoutTest {
    private val journal = PhotoJournalActions(null) { _, _, _ -> }
    private val photo = TripPhoto(1, "mock", "demo", "pending", 1, "2026-10-18 09:42:15", null, null, 0.0, 0.0, id = 1)

    @Test fun toolbarActionsFollowTheActualWindowWhenResized() {
        val size = mutableStateOf(IntSize(900, 1000))
        var compact = false
        renderCompactUi(ThemeMode.Light, {
            val system = LocalWindowInfo.current
            val window = object : WindowInfo by system {
                override val containerSize: IntSize = size.value
            }
            CompositionLocalProvider(LocalWindowInfo provides window) {
                val useToolbar = useCompactJournalActions()
                SideEffect { compact = useToolbar }
            }
        }) { _, _ ->
            assertFalse(compact)
            size.value = IntSize(320, 640)
            advanceUiTime(64)
            assertTrue(compact)
            size.value = IntSize(900, 400)
            advanceUiTime(64)
            assertTrue(compact)
            size.value = IntSize(900, 1000)
            advanceUiTime(64)
            assertFalse(compact)
        }
    }

    @Test fun placeTitleAndEditActionFitAtDoubleFontScale() {
        val place = PhotoPlaceGroup("one", 1, "Old Town", Wgs84(0.0, 0.0), listOf(photo), note = "Coffee by the river.")
        renderCompactUi(ThemeMode.Light, {
            PlaceGroupsScreen(
                groups = listOf(place), unlocatedCount = 0, selectedGroupKey = null,
                onSelectGroup = {}, onEditGroup = { _, _, _ -> }, journal = journal, onLocateOnMap = {},
                onEditLocation = {}, onClearLocations = {}, onDeletePhotos = {}, onOpenTimeline = {},
            )
        }) { activity, nodes ->
            val editLabel = activity.getString(R.string.place_group_edit_named, "Old Town")
            val edit = nodes.single {
                editLabel in it.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty()
            }.touchBoundsInRoot
            assertTrue(edit.width >= 48 && edit.height >= 48 && edit.right <= 320)
            val layouts = mutableListOf<TextLayoutResult>()
            nodes.forEach { it.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.invoke(layouts) }
            val title = layouts.single { it.layoutInput.text.text == "Old Town" }
            assertFalse("width " + title.size.width + " line " + title.getLineRight(0), title.hasVisualOverflow)
            assertFalse(title.isLineEllipsized(title.lineCount - 1))
        }
    }

    @Test fun smallViewportCanScrollToTheEmptyStateAction() {
        var opened = false
        renderCompactUi(ThemeMode.Dark, {
            Box {
                Box(Modifier.height(228.dp)) {
                    PlaceGroupsScreen(
                        groups = emptyList(), unlocatedCount = 3, selectedGroupKey = null,
                        onSelectGroup = {}, onEditGroup = { _, _, _ -> }, journal = journal, onLocateOnMap = {},
                        onEditLocation = {}, onClearLocations = {}, onDeletePhotos = {}, onOpenTimeline = { opened = true },
                    )
                }
            }
        }) { activity, initial ->
            val scroll = initial.single { it.config.contains(SemanticsActions.ScrollBy) }
            assertTrue(scroll.config[SemanticsActions.ScrollBy].action!!.invoke(0f, 1000f))
            advanceUiTime(1200)
            val action = descendants(initial.first()).single { node ->
                node.config.getOrNull(SemanticsProperties.Text)?.any {
                    it.text == activity.getString(R.string.amap_open_timeline)
                } == true
            }
            val bounds = action.touchBoundsInRoot
            assertTrue("$bounds", bounds.height >= 48 && bounds.width >= 48 && bounds.top >= 0 && bounds.bottom <= 228)
            assertTrue(action.config[SemanticsActions.OnClick].action!!.invoke())
            assertTrue(opened)
        }
    }

    @Test fun deniedAccessStillAllowsTheSystemPickerAtDoubleFontScale() {
        var opened = false
        renderCompactUi(ThemeMode.Dark, {
            AlbumPermissionRequest(denied = true, onGrant = {}, onOpenSettings = {}, onUseSystemPicker = { opened = true })
        }) { activity, initial ->
            val scroll = initial.single { it.config.contains(SemanticsActions.ScrollBy) }
            assertTrue(scroll.config[SemanticsActions.ScrollBy].action!!.invoke(0f, 3000f))
            advanceUiTime(1200)
            val label = activity.getString(R.string.album_use_system_picker)
            val picker = descendants(initial.first()).single { node ->
                node.config.getOrNull(SemanticsProperties.Text)?.any { it.text == label } == true
            }
            val bounds = picker.touchBoundsInRoot
            assertTrue("$bounds", bounds.height >= 48 && bounds.width >= 48 && bounds.top >= 0 && bounds.bottom <= 480)
            assertTrue(picker.config[SemanticsActions.OnClick].action!!.invoke())
            assertTrue(opened)
        }
    }

    @Test fun journalOnlyTripsUseNoteCountsAndMixedTripsIncludeBothCounts() {
        renderCompactUi(ThemeMode.Light, {
            Column {
                Text(tripContentLabel(TripCardSummary(0, emptyList(), null, null, 1)))
                Text(tripContentLabel(TripCardSummary(1, emptyList(), null, null, 2)))
            }
        }) { _, nodes ->
            val labels = nodes.flatMap { it.config.getOrNull(SemanticsProperties.Text).orEmpty() }.map { it.text }
            assertEquals(listOf("1 note", "1 photo · 2 notes"), labels)
        }
    }

    @Test fun placesAreComputedOnDemandReusedAndInvalidatedWithTheirPhotos() {
        val needed = mutableStateOf(false)
        val photos = mutableStateOf(listOf(photo))
        var snapshot: TripPlaces? = null
        renderCompactUi(ThemeMode.Light, {
            snapshot = rememberPlaces(photos.value, emptyList(), needed.value, Dispatchers.Unconfined)
        }) { _, _ ->
            assertNull(snapshot)
            needed.value = true
            advanceUiTime(128)
            val first = snapshot
            assertNotNull(first)
            assertEquals(1, first?.groups?.size)
            needed.value = false
            advanceUiTime(64)
            needed.value = true
            advanceUiTime(64)
            assertSame(first, snapshot)
            needed.value = false
            photos.value = listOf(photo.copy(originalLatitude = null))
            advanceUiTime(64)
            assertNull(snapshot)
            needed.value = true
            advanceUiTime(128)
            assertEquals(1, snapshot?.unlocatedCount)
            assertTrue(snapshot?.groups?.isEmpty() == true)
        }
    }
}
