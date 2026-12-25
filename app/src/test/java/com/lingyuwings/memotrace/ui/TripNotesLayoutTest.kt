package com.lingyuwings.memotrace.ui

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.room.Room
import com.lingyuwings.memotrace.R
import com.lingyuwings.memotrace.map.PhotoPlaceGroup
import com.lingyuwings.memotrace.map.Wgs84
import com.lingyuwings.memotrace.photo.TripPhoto
import com.lingyuwings.memotrace.renderCompactUi
import com.lingyuwings.memotrace.trip.TripDatabase
import com.lingyuwings.memotrace.trip.TripNote
import com.lingyuwings.memotrace.ui.theme.ThemeMode
import java.time.LocalDate
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "en-rUS-w360dp-h640dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class TripNotesLayoutTest {
    private val db = Room.inMemoryDatabaseBuilder(RuntimeEnvironment.getApplication(), TripDatabase::class.java).build()
    private val scope = CoroutineScope(Job())
    private val editor = NoteEditor(1, db.tripNoteDao(), scope)

    @After fun close() {
        scope.cancel()
        db.close()
    }

    private fun List<SemanticsNode>.control(label: String): SemanticsNode = single {
        it.config.getOrNull(SemanticsProperties.Text)?.any { text -> text.text == label } == true ||
            label in it.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty()
    }.also {
        val bounds = it.touchBoundsInRoot
        assertTrue("$label $bounds", bounds.width >= 48 && bounds.height >= 48)
        assertTrue("$label $bounds", bounds.top >= 0 && bounds.bottom <= 480 && bounds.left >= 0 && bounds.right <= 320)
    }

    @Test fun longDraftKeepsDateBodyAndSaveControlsAtDoubleFontSize() {
        editor.create(LocalDate.of(2024, 2, 29))
        editor.changeBody("Travel diary. ".repeat(500))
        renderCompactUi(ThemeMode.Light, {
            TripNoteScreen(editor.panel!!, editor)
        }) { activity, nodes ->
            val save = nodes.control(activity.getString(R.string.save))
            val date = nodes.control(activity.getString(R.string.notes_change_day))
            val input = nodes.single { it.config.contains(SemanticsActions.SetText) }
            assertTrue(input.boundsInRoot.height > 48)
            assertTrue(!save.touchBoundsInRoot.overlaps(date.touchBoundsInRoot))
            assertTrue(nodes.control(activity.getString(R.string.back)).config[SemanticsActions.OnClick].action!!.invoke())
            assertEquals(NotePrompt.DISCARD, editor.panel!!.prompt)
        }
    }

    @Test @Config(qualifiers = "zh-rCN-w360dp-h640dp-mdpi")
    fun emptyPlacesAllowsCreatingTripNoteWithoutPhotos() {
        var created = false
        renderCompactUi(ThemeMode.Dark, {
            PlaceGroupsScreen(
                groups = emptyList(),
                unlocatedCount = 0,
                selectedGroupKey = null,
                onSelectGroup = {},
                onEditGroup = { _, _, _ -> },
                journal = PhotoJournalActions(null) { _, _, _ -> },
                onLocateOnMap = {},
                onEditLocation = {},
                onClearLocations = {},
                onDeletePhotos = {},
                onOpenTimeline = {},
                onCreateNote = { place, _ -> created = place == null },
            )
        }) { activity, nodes ->
            val label = activity.getString(R.string.notes_new)
            val button = nodes.single {
                it.config.getOrNull(SemanticsProperties.Text)?.any { text -> text.text == label } == true
            }
            assertTrue(button.config[SemanticsActions.OnClick].action!!.invoke())
            assertTrue(created)
        }
    }

    @Test fun placeDetailDisplaysLinkedNoteAndAllowsCreatingNoteAtDoubleFontScale() {
        val photo = TripPhoto(1, "mock", "demo", "pending", 1, "2024-02-29 10:00:00", null, null, 30.25, 120.15, id = 1)
        val place = PhotoPlaceGroup("group-1", 1, "West Lake", Wgs84(30.25, 120.15), listOf(photo))
        val linked = TripNote(1, "2024-02-29", "Morning mist over the bridge.", id = 1, placeGroupKey = "group-1")
        var openedNote: TripNote? = null
        renderCompactUi(ThemeMode.Light, {
            PlaceGroupsScreen(
                groups = listOf(place),
                unlocatedCount = 0,
                notes = listOf(linked),
                selectedGroupKey = place.key,
                onSelectGroup = {},
                onEditGroup = { _, _, _ -> },
                journal = PhotoJournalActions(null) { _, _, _ -> },
                onLocateOnMap = {},
                onEditLocation = {},
                onClearLocations = {},
                onDeletePhotos = {},
                onOpenTimeline = {},
                onOpenNote = { note, _ -> openedNote = note },
            )
        }) { _, nodes ->
            val noteCard = nodes.single { node ->
                node.config.contains(SemanticsActions.OnClick) &&
                    node.config.getOrNull(SemanticsProperties.Text)?.any { it.text == linked.body } == true
            }
            assertTrue(noteCard.config[SemanticsActions.OnClick].action!!.invoke())
            assertEquals(linked, openedNote)
        }
    }

    @Test fun editingNoteShowsLinkedPlaceControlAtDoubleFontScale() {
        val photo = TripPhoto(1, "mock", "demo", "pending", 1, "2024-02-29 10:00:00", null, null, 30.25, 120.15, id = 1)
        val place = PhotoPlaceGroup("group-1", 1, "West Lake", Wgs84(30.25, 120.15), listOf(photo))
        editor.create(LocalDate.of(2024, 2, 29), place = NotePlaceAnchor(place.key, 30.25, 120.15))
        renderCompactUi(ThemeMode.Light, {
            TripNoteScreen(editor.panel!!, editor, places = listOf(place))
        }) { activity, nodes ->
            val placeBtn = nodes.control("West Lake")
            val dateBtn = nodes.control(activity.getString(R.string.notes_change_day))
            assertFalse(placeBtn.touchBoundsInRoot.overlaps(dateBtn.touchBoundsInRoot))
        }
    }

    @Test fun readingLongTextKeepsEditAndDeleteAccessible() {
        editor.open(TripNote(1, "2024-02-29", "Notes\n".repeat(200), 1))
        renderCompactUi(ThemeMode.Dark, {
            TripNoteScreen(editor.panel!!, editor)
        }) { activity, nodes ->
            val edit = nodes.control(activity.getString(R.string.notes_edit))
            val delete = nodes.control(activity.getString(R.string.notes_delete))
            assertTrue(!edit.touchBoundsInRoot.overlaps(delete.touchBoundsInRoot))
            assertTrue(delete.config[SemanticsActions.OnClick].action!!.invoke())
            assertEquals(NotePrompt.DELETE, editor.panel!!.prompt)
        }
    }
}
