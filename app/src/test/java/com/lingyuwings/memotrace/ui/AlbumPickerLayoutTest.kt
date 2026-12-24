package com.lingyuwings.memotrace.ui

import android.view.View
import android.view.ViewGroup
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import com.lingyuwings.memotrace.R
import com.lingyuwings.memotrace.descendants
import com.lingyuwings.memotrace.renderCompactUi
import com.lingyuwings.memotrace.ui.theme.ThemeMode
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowDialog

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "en-rUS-w360dp-h640dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class AlbumPickerLayoutTest {

    private fun List<SemanticsNode>.findByLabel(label: String): SemanticsNode = single { node ->
        node.config.getOrNull(SemanticsProperties.Text)?.any { it.text == label } == true ||
            label in node.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty()
    }

    private fun SemanticsNode.assertTouchTargetInCompactWidth(label: String, maxWidth: Float = 320f) {
        val bounds = touchBoundsInRoot
        assertTrue("$label width/height too small: $bounds", bounds.width >= 48f && bounds.height >= 48f)
        assertTrue("$label out of horizontal bounds: $bounds", bounds.left >= 0f && bounds.right <= maxWidth)
    }

    @OptIn(InternalComposeUiApi::class)
    private fun findDialogRoot(view: View?): RootForTest? {
        if (view == null) return null
        if (view is RootForTest) return view
        if (view is ViewGroup) {
            for (i in 0 until view.childCount) {
                findDialogRoot(view.getChildAt(i))?.let { return it }
            }
        }
        return null
    }

    @Test fun unfilteredSelectionBarOpensDateRangePickerAtDoubleFontScale() {
        var opened = false
        renderCompactUi(ThemeMode.Light, {
            AlbumSelectionBar(
                activeDateRange = null,
                canPickDateRange = true,
                selectedCount = 0,
                visiblePhotoCount = 12,
                rangeAllSelected = false,
                hasSelectionsOutsideRange = false,
                dates = rememberJournalDates(),
                onOpenDateRange = { opened = true },
                onClearDateRange = {},
                onToggleRangeSelection = {},
                onClearAllSelection = {},
            )
        }) { activity, nodes ->
            val dateButton = nodes.findByLabel(activity.getString(R.string.album_date_range_button))
            dateButton.assertTouchTargetInCompactWidth("date range button")
            assertFalse(dateButton.config.contains(SemanticsProperties.Disabled))
            assertTrue(dateButton.config[SemanticsActions.OnClick].action!!.invoke())
            assertTrue(opened)
        }
    }

    @Test @Config(qualifiers = "zh-rCN-w360dp-h640dp-mdpi")
    fun undatedAlbumDisablesDateRangeButtonAtDoubleFontScale() {
        renderCompactUi(ThemeMode.Dark, {
            AlbumSelectionBar(
                activeDateRange = null,
                canPickDateRange = false,
                selectedCount = 0,
                visiblePhotoCount = 5,
                rangeAllSelected = false,
                hasSelectionsOutsideRange = false,
                dates = rememberJournalDates(),
                onOpenDateRange = {},
                onClearDateRange = {},
                onToggleRangeSelection = {},
                onClearAllSelection = {},
            )
        }) { activity, nodes ->
            val dateButton = nodes.findByLabel(activity.getString(R.string.album_date_range_button))
            dateButton.assertTouchTargetInCompactWidth("disabled date range button")
            assertTrue(dateButton.config.contains(SemanticsProperties.Disabled))
        }
    }

    @Test fun activeCrossMonthRangeBarControlsAreAccessibleAndNonOverlapping() {
        val range = AlbumDateRange(LocalDate.of(2026, 4, 29), LocalDate.of(2026, 5, 3))
        var opened = false
        var cleared = false
        var toggled = false
        var clearedAll = false
        renderCompactUi(ThemeMode.Light, {
            val dates = rememberJournalDates()
            AlbumSelectionBar(
                activeDateRange = range,
                canPickDateRange = true,
                selectedCount = 4,
                visiblePhotoCount = 6,
                rangeAllSelected = false,
                hasSelectionsOutsideRange = true,
                dates = dates,
                onOpenDateRange = { opened = true },
                onClearDateRange = { cleared = true },
                onToggleRangeSelection = { toggled = true },
                onClearAllSelection = { clearedAll = true },
            )
        }) { activity, nodes ->
            val rangeLabel = JournalDates(activity.resources, true).range(range.start, range.end)!!
            val chip = nodes.findByLabel(activity.getString(R.string.album_date_range_change_description, rangeLabel))
            val clear = nodes.findByLabel(activity.getString(R.string.album_date_range_clear))
            val toggle = nodes.findByLabel(activity.getString(R.string.album_date_range_select_all))
            val deselectAll = nodes.findByLabel(activity.getString(R.string.photo_deselect_all))

            chip.assertTouchTargetInCompactWidth("range chip")
            clear.assertTouchTargetInCompactWidth("clear range")
            toggle.assertTouchTargetInCompactWidth("toggle range")
            deselectAll.assertTouchTargetInCompactWidth("deselect all")

            assertFalse("chip overlaps clear", chip.touchBoundsInRoot.overlaps(clear.touchBoundsInRoot))
            assertFalse("clear overlaps toggle", clear.touchBoundsInRoot.overlaps(toggle.touchBoundsInRoot))
            assertFalse("toggle overlaps deselectAll", toggle.touchBoundsInRoot.overlaps(deselectAll.touchBoundsInRoot))

            assertTrue(chip.config[SemanticsActions.OnClick].action!!.invoke())
            assertTrue(clear.config[SemanticsActions.OnClick].action!!.invoke())
            assertTrue(toggle.config[SemanticsActions.OnClick].action!!.invoke())
            assertTrue(deselectAll.config[SemanticsActions.OnClick].action!!.invoke())
            assertTrue(opened && cleared && toggled && clearedAll)
        }
    }

    @Test @Config(qualifiers = "zh-rCN-w360dp-h640dp-mdpi")
    fun activeRangeBarFitsInChineseDarkModeAtDoubleFontScale() {
        val range = AlbumDateRange(LocalDate.of(2025, 12, 31), LocalDate.of(2026, 1, 2))
        renderCompactUi(ThemeMode.Dark, {
            AlbumSelectionBar(
                activeDateRange = range,
                canPickDateRange = true,
                selectedCount = 12,
                visiblePhotoCount = 12,
                rangeAllSelected = true,
                hasSelectionsOutsideRange = false,
                dates = rememberJournalDates(),
                onOpenDateRange = {},
                onClearDateRange = {},
                onToggleRangeSelection = {},
                onClearAllSelection = {},
            )
        }) { activity, nodes ->
            val rangeLabel = JournalDates(activity.resources, true).range(range.start, range.end)!!
            val chip = nodes.findByLabel(activity.getString(R.string.album_date_range_change_description, rangeLabel))
            val clear = nodes.findByLabel(activity.getString(R.string.album_date_range_clear))
            val toggle = nodes.findByLabel(activity.getString(R.string.album_date_range_deselect_all))
            chip.assertTouchTargetInCompactWidth("zh range chip")
            clear.assertTouchTargetInCompactWidth("zh clear range")
            toggle.assertTouchTargetInCompactWidth("zh toggle range")
            assertFalse("chip overlaps clear", chip.touchBoundsInRoot.overlaps(clear.touchBoundsInRoot))
        }
    }

    @Test fun dateRangeSheetDisplaysCrossMonthClustersAndActions() {
        val cluster = DateClusterSuggestion(
            range = AlbumDateRange(LocalDate.of(2026, 4, 29), LocalDate.of(2026, 5, 3)),
            activeDays = 5,
            photoCount = 86,
        )
        var pickedCluster: DateClusterSuggestion? = null
        var customOpened = false
        var cleared = false
        var closed = false
        renderCompactUi(ThemeMode.Light, {
            AlbumDateRangeSheetContent(
                clusters = listOf(cluster),
                activeDateRange = cluster.range,
                dates = rememberJournalDates(),
                onSelectCluster = { pickedCluster = it },
                onOpenCustomPicker = { customOpened = true },
                onClearDateRange = { cleared = true },
                onClose = { closed = true },
            )
        }) { activity, nodes ->
            val rangeLabel = JournalDates(activity.resources, true).range(cluster.range.start, cluster.range.end)!!
            val clusterRow = nodes.single { node ->
                node.config.contains(SemanticsActions.OnClick) &&
                    node.config.getOrNull(SemanticsProperties.Text)?.any { it.text == rangeLabel } == true
            }
            val customButton = nodes.findByLabel(activity.getString(R.string.album_date_range_custom))
            val clearButton = nodes.findByLabel(activity.getString(R.string.album_date_range_clear))
            val closeButton = nodes.findByLabel(activity.getString(R.string.album_date_range_close))

            clusterRow.assertTouchTargetInCompactWidth("cluster row")
            customButton.assertTouchTargetInCompactWidth("custom picker button")
            clearButton.assertTouchTargetInCompactWidth("clear range button")
            closeButton.assertTouchTargetInCompactWidth("close button")

            assertTrue(clusterRow.config[SemanticsActions.OnClick].action!!.invoke())
            assertTrue(customButton.config[SemanticsActions.OnClick].action!!.invoke())
            assertTrue(clearButton.config[SemanticsActions.OnClick].action!!.invoke())
            assertTrue(closeButton.config[SemanticsActions.OnClick].action!!.invoke())

            assertEquals(cluster, pickedCluster)
            assertTrue(customOpened && cleared && closed)
        }
    }

    @OptIn(InternalComposeUiApi::class)
    @Test fun dateRangePickerDialogRendersInInputModeWithAccessibleActions() {
        val bounds = AlbumDateRange(LocalDate.of(2026, 4, 1), LocalDate.of(2026, 5, 10))
        val active = AlbumDateRange(LocalDate.of(2026, 4, 29), LocalDate.of(2026, 5, 3))
        var confirmed: AlbumDateRange? = null
        var dismissed = false
        renderCompactUi(ThemeMode.Light, {
            AlbumDateRangePickerDialog(
                dateBounds = bounds,
                activeDateRange = active,
                today = LocalDate.of(2026, 5, 10),
                dates = rememberJournalDates(),
                countInRange = { 12 },
                onConfirm = { confirmed = it },
                onDismiss = { dismissed = true },
            )
        }) { activity, _ ->
            advanceUiTime(128)
            val dialog = ShadowDialog.getLatestDialog()
            assertNotNull("Expected DatePickerDialog to be shown", dialog)
            val rootView = findDialogRoot(dialog.window?.decorView)
            assertNotNull("Expected RootForTest inside DatePickerDialog", rootView)
            val root = rootView!!.semanticsOwner.rootSemanticsNode
            val dialogNodes = descendants(root)

            val confirmLabel = activity.getString(R.string.album_date_range_select_count, 12)
            val cancelLabel = activity.getString(R.string.cancel)
            val confirm = dialogNodes.findByLabel(confirmLabel)
            val cancel = dialogNodes.findByLabel(cancelLabel)
            assertTrue("confirm touch height ${confirm.touchBoundsInRoot}", confirm.touchBoundsInRoot.height >= 48f)
            assertTrue("cancel touch height ${cancel.touchBoundsInRoot}", cancel.touchBoundsInRoot.height >= 48f)
            assertFalse("confirm overlaps cancel", confirm.touchBoundsInRoot.overlaps(cancel.touchBoundsInRoot))
            assertTrue(confirm.config[SemanticsActions.OnClick].action!!.invoke())
            assertEquals(active, confirmed)
            assertTrue(cancel.config[SemanticsActions.OnClick].action!!.invoke())
            assertTrue(dismissed)
        }
    }
}
