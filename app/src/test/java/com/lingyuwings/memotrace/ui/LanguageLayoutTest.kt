package com.lingyuwings.memotrace.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import com.lingyuwings.memotrace.AppLanguage
import com.lingyuwings.memotrace.R
import com.lingyuwings.memotrace.appLanguage
import com.lingyuwings.memotrace.descendants
import com.lingyuwings.memotrace.photo.TripPhoto
import com.lingyuwings.memotrace.renderCompactUi
import com.lingyuwings.memotrace.ui.theme.ThemeMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "en-rUS-w360dp-h640dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class LanguageLayoutTest {
    @Test fun allPhotoActionsStayReachableAtDoubleFontScale() {
        val photo = TripPhoto(1, "sample", "sample", "sample.png", 1, null, null, null, 0.0, 0.0, id = 1)
        renderCompactUi(ThemeMode.Dark, {
            Column { ViewerBottomBar(photo, {}, {}, {}, {}) }
        }) { activity, nodes ->
            val actions = listOf(
                R.string.photo_viewer_info, R.string.photo_viewer_location,
                R.string.photo_viewer_clear_location, R.string.photo_viewer_delete,
            ).map { res ->
                val label = activity.getString(res)
                nodes.single { node ->
                    node.config.getOrNull(SemanticsProperties.Text)?.any { it.text == label } == true
                }.touchBoundsInRoot
            }
            for ((index, rect) in actions.withIndex()) {
                assertTrue("$rect", rect.width >= 48 && rect.height >= 48 && rect.right <= 320 && rect.bottom <= 480)
                assertTrue("$actions", actions.drop(index + 1).none { it.overlaps(rect) })
            }
        }
    }

    @Test fun englishSelectionToolbarKeepsCountsAndActionsVisible() {
        val photo = TripPhoto(1, "sample", "sample", "sample.png", 1, "2026-10-18 09:42:15", null, null, null, null, id = 1)
        renderCompactUi(ThemeMode.Light, {
            PhotoTimeline(
                journal = PhotoJournalActions(null) { _, _, _ -> },
                photos = listOf(photo),
                onEditLocation = {},
                onBatchEditLocation = {},
                onDeletePhotos = {},
                onClearLocations = {},
            )
        }) { activity, initial ->
            fun SemanticsNode.hasText(label: String) =
                config.getOrNull(SemanticsProperties.Text)?.any { it.text == label } == true
            fun nodes() = descendants(initial.first())
            fun click(id: Int) {
                val action = nodes().singleOrNull { it.hasText(activity.getString(id)) }
                    ?: error("Missing " + activity.getString(id) + " in " + nodes().mapNotNull {
                        it.config.getOrNull(SemanticsProperties.Text)?.firstOrNull()?.text
                    })
                assertTrue(action.config[SemanticsActions.OnClick].action!!.invoke())
                advanceUiTime(300)
            }
            click(R.string.photo_select)
            click(R.string.photo_select_all)
            val count = nodes().single { it.hasText(activity.getString(R.string.photo_selected_count, 1)) }
            assertTrue("Selected count: " + count.boundsInRoot, count.boundsInRoot.width >= 80f)
            val buttons = listOf(
                R.string.photo_clear_location, R.string.photo_batch_set_location, R.string.photo_delete,
                R.string.photo_manage_done, R.string.photo_deselect_all,
            ).map { id ->
                val label = activity.getString(id)
                nodes().single {
                    it.hasText(label) || label in it.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty()
                }.touchBoundsInRoot
            }
            for ((i, area) in buttons.withIndex()) {
                assertTrue("$area", area.width >= 48 && area.height >= 48 && area.left >= 0 && area.right <= 320)
                assertTrue("$buttons", buttons.drop(i + 1).none { area.overlaps(it) })
            }
        }
    }

    @Test fun assigningTheLastMissingLocationRestoresAllPhotos() {
        val photo = TripPhoto(1, "sample", "sample", "sample.png", 1, "2026-10-18 09:42:15", null, null, null, null, id = 1)
        val photos = mutableStateOf(listOf(photo))
        renderCompactUi(ThemeMode.Light, {
            PhotoTimeline(PhotoJournalActions(null) { _, _, _ -> }, photos.value, onEditLocation = {})
        }, fontScale = 1f) { activity, initial ->
            fun chip(label: Int) = descendants(initial.first()).single { node ->
                node.config.getOrNull(SemanticsProperties.Text)?.any { it.text == activity.getString(label, 1) } == true
            }
            assertTrue(chip(R.string.photo_filter_unlocated).config[SemanticsActions.OnClick].action!!.invoke())
            advanceUiTime(300)
            assertTrue(chip(R.string.photo_filter_unlocated).config[SemanticsProperties.Selected])
            photos.value = listOf(photo.copy(manualLatitude = 0.0, manualLongitude = 0.0))
            advanceUiTime(300)
            assertTrue(chip(R.string.photo_filter_all).config[SemanticsProperties.Selected])
            photos.value = listOf(photo)
            advanceUiTime(300)
            assertTrue(chip(R.string.photo_filter_all).config[SemanticsProperties.Selected])
        }
    }

    @Test fun everyLanguageHasAnAccessibleRadioButtonAtDoubleFontScale() {
        renderCompactUi(ThemeMode.Light, { Column { LanguageSetting() } }) { activity, nodes ->
            val options = nodes.filter { it.config.getOrNull(SemanticsProperties.Role) == Role.RadioButton }
            assertEquals(3, options.size)
            assertEquals(
                listOf("System default", "简体中文", "English"),
                options.map { it.config[SemanticsProperties.Text].single().text },
            )
            assertEquals(listOf(true, false, false), options.map { it.config[SemanticsProperties.Selected] })
            for ((i, node) in options.withIndex()) {
                val area = node.touchBoundsInRoot
                assertTrue("$area", area.left >= 0 && area.right <= 320 && area.top >= 0 && area.bottom <= 480)
                assertTrue("$area", area.width >= 48 && area.height >= 48)
                assertTrue(options.drop(i + 1).none { area.overlaps(it.touchBoundsInRoot) })
            }
            assertTrue(options[1].config[SemanticsActions.OnClick].action!!.invoke())
            assertEquals(AppLanguage.Chinese, activity.appLanguage())
        }
    }
}
