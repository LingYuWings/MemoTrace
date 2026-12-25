package com.lingyuwings.memotrace.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.lingyuwings.memotrace.R
import com.lingyuwings.memotrace.map.PhotoPlaceGroup
import com.lingyuwings.memotrace.photo.TripPhoto
import com.lingyuwings.memotrace.trip.TripNote
import java.time.LocalDate
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable
internal fun PlaceGroupsScreen(
    groups: List<PhotoPlaceGroup>,
    unlocatedCount: Int,
    selectedGroupKey: String?,
    onSelectGroup: (String?) -> Unit,
    onEditGroup: suspend (PhotoPlaceGroup, String, String) -> Unit,
    journal: PhotoJournalActions,
    onLocateOnMap: (PhotoPlaceGroup) -> Unit,
    onEditLocation: (TripPhoto) -> Unit,
    onClearLocations: suspend (List<Long>) -> Unit,
    onDeletePhotos: suspend (List<Long>) -> Unit,
    onOpenTimeline: () -> Unit,
    modifier: Modifier = Modifier,
    notes: List<TripNote> = emptyList(),
    selectedVisitDay: LocalDate? = null,
    onSelectVisit: ((String, LocalDate?) -> Unit)? = null,
    onCreateNote: (PhotoPlaceGroup?, LocalDate?) -> Unit = { _, _ -> },
    onConvertLegacyNote: ((PhotoPlaceGroup, LocalDate?) -> Unit)? = null,
    onOpenNote: (TripNote, PhotoPlaceGroup?) -> Unit = { _, _ -> },
    onClearLegacyNote: (suspend (PhotoPlaceGroup) -> Unit)? = null,
    onBatchEditLocation: ((List<Long>) -> Unit)? = null,
    onShowMessage: (String) -> Unit = {},
    selectionResetNonce: Int = 0,
    gridState: LazyGridState = rememberLazyGridState(),
    onManagingChange: (Boolean) -> Unit = {},
) {
    val context = LocalContext.current
    val dates = rememberJournalDates()
    var renamingKey by rememberSaveable { mutableStateOf<String?>(null) }
    var clearingGroupKey by rememberSaveable { mutableStateOf<String?>(null) }
    var clearing by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val resolvedNotes = remember(groups, notes) { resolvePlaceNotes(groups, notes) }
    val selectedGroup = selectedGroupKey?.let { key -> groups.firstOrNull { it.key == key } }

    if (groups.isEmpty() && notes.isEmpty()) {
        JournalEmptyState(
            icon = R.drawable.ic_location,
            title = R.string.place_groups_empty_title,
            description = if (unlocatedCount > 0) {
                pluralStringResource(R.plurals.place_groups_unlocated_hint, unlocatedCount, unlocatedCount)
            } else {
                stringResource(R.string.place_groups_empty_description)
            },
            modifier = modifier,
        ) {
            if (unlocatedCount > 0) {
                FilledTonalButton(onClick = onOpenTimeline) { Text(stringResource(R.string.amap_open_timeline)) }
                OutlinedButton(onClick = { onCreateNote(null, null) }) { Text(stringResource(R.string.notes_new)) }
            } else {
                FilledTonalButton(onClick = { onCreateNote(null, null) }) { Text(stringResource(R.string.notes_new)) }
            }
        }
        return
    }

    if (selectedGroup != null) {
        BackHandler { onSelectGroup(null) }
        val placeNotes = resolvedNotes.byGroupKey[selectedGroup.key].orEmpty()
        PlaceGroupDetailView(
            group = selectedGroup,
            placeNotes = placeNotes,
            selectedVisitDay = selectedVisitDay,
            journal = journal,
            onBackToList = { onSelectGroup(null) },
            onRename = { renamingKey = selectedGroup.key },
            onLocateOnMap = { onLocateOnMap(selectedGroup) },
            onClearGroupLocations = { clearingGroupKey = selectedGroup.key },
            onCreateNote = { day -> onCreateNote(selectedGroup, day) },
            onConvertLegacyNote = { day ->
                if (onConvertLegacyNote != null) onConvertLegacyNote(selectedGroup, day)
                else onCreateNote(selectedGroup, day)
            },
            onOpenNote = { note -> onOpenNote(note, selectedGroup) },
            onClearLegacyNote = {
                scope.launch {
                    try {
                        if (onClearLegacyNote != null) {
                            onClearLegacyNote(selectedGroup)
                        } else {
                            onEditGroup(selectedGroup, selectedGroup.customName.orEmpty(), "")
                        }
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        onShowMessage(context.getString(R.string.photo_action_failed))
                    }
                }
            },
            onEditLocation = onEditLocation,
            onBatchEditLocation = onBatchEditLocation,
            onClearLocations = onClearLocations,
            onDeletePhotos = onDeletePhotos,
            onShowMessage = onShowMessage,
            selectionResetNonce = selectionResetNonce,
            onManagingChange = onManagingChange,
            modifier = modifier,
        )
    } else {
        val sections = remember(groups, notes) { groupPlacesByDay(groups, notes) }
        val fontScale = LocalDensity.current.fontScale
        val minCardWidth = if (fontScale > 1.3f) 156.dp * fontScale else 156.dp
        LazyVerticalGrid(
            columns = GridCells.Adaptive(minSize = minCardWidth),
            state = gridState,
            modifier = modifier.fillMaxSize().wrapContentWidth().widthIn(max = 720.dp).fillMaxWidth(),
            contentPadding = PaddingValues(start = 16.dp, top = 12.dp, end = 16.dp, bottom = journalBottomPadding()),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            sections.forEachIndexed { sectionIndex, section ->
                item(
                    key = "day-${section.date?.toString() ?: "unknown"}",
                    span = { GridItemSpan(maxLineSpan) },
                    contentType = "place_day_header",
                ) {
                    val dayHeading = if (section.date != null && section.dayNumber != null) {
                        stringResource(R.string.place_day_heading, section.dayNumber, dates.heading(section.date))
                    } else {
                        stringResource(R.string.photo_date_unknown)
                    }
                    Text(
                        text = dayHeading,
                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier
                            .padding(top = if (sectionIndex == 0) 2.dp else 10.dp)
                            .semantics { heading() },
                    )
                }
                items(
                    items = section.visits,
                    key = { it.key },
                    contentType = { "place_visit_card" },
                ) { visit ->
                    PlaceGroupCard(
                        visit = visit,
                        onOpen = {
                            if (onSelectVisit != null) onSelectVisit(visit.group.key, visit.date)
                            else onSelectGroup(visit.group.key)
                        },
                        onRename = { renamingKey = visit.group.key },
                    )
                }
                items(
                    items = section.unlinkedNotes,
                    key = { "unlinked-note-${it.id}" },
                    span = { GridItemSpan(maxLineSpan) },
                    contentType = { "unlinked_note_card" },
                ) { note ->
                    UnlinkedTripNoteCard(
                        note = note,
                        onOpen = { onOpenNote(note, null) },
                    )
                }
            }
            if (unlocatedCount > 0) {
                item(
                    key = "unlocated_hint",
                    span = { GridItemSpan(maxLineSpan) },
                ) {
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceContainer,
                        shape = MaterialTheme.shapes.large,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Text(
                                text = pluralStringResource(R.plurals.place_groups_unlocated_hint, unlocatedCount, unlocatedCount),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            TextButton(onClick = onOpenTimeline) {
                                Text(stringResource(R.string.amap_open_timeline))
                            }
                        }
                    }
                }
            }
        }
    }

    val renamingGroup = renamingKey?.let { key -> groups.firstOrNull { it.key == key } }
    if (renamingGroup != null) {
        EditPlaceGroupDialog(
            group = renamingGroup,
            onDismiss = { renamingKey = null },
            onSave = { name -> onEditGroup(renamingGroup, name, renamingGroup.note.orEmpty()) },
        )
    }

    val clearingGroup = clearingGroupKey?.let { key -> groups.firstOrNull { it.key == key } }
    if (clearingGroup != null) {
        val displayName = clearingGroup.customName ?: stringResource(R.string.place_group_default_name, clearingGroup.index)
        AlertDialog(
            onDismissRequest = { if (!clearing) clearingGroupKey = null },
            title = { Text(stringResource(R.string.place_group_clear_location)) },
            text = {
                Text(pluralStringResource(R.plurals.place_group_clear_location_confirm, clearingGroup.photos.size, displayName, clearingGroup.photos.size))
            },
            confirmButton = {
                Button(
                    enabled = !clearing,
                    onClick = {
                        clearing = true
                        scope.launch {
                            try {
                                onClearLocations(clearingGroup.photos.map { it.id })
                                clearingGroupKey = null
                                onSelectGroup(null)
                            } catch (cancelled: CancellationException) {
                                throw cancelled
                            } catch (_: Exception) {
                                onShowMessage(context.getString(R.string.photo_action_failed))
                            } finally {
                                clearing = false
                            }
                        }
                    },
                ) {
                    Text(stringResource(R.string.photo_clear_location))
                }
            },
            dismissButton = {
                TextButton(enabled = !clearing, onClick = { clearingGroupKey = null }) {
                    Text(stringResource(R.string.cancel))
                }
            },
        )
    }
}

@Composable
private fun PlaceGroupCard(
    visit: PlaceDayVisit,
    onOpen: () -> Unit,
    onRename: () -> Unit,
) {
    val group = visit.group
    val displayName = group.customName ?: stringResource(R.string.place_group_default_name, group.index)
    val photoCountText = pluralStringResource(
        R.plurals.place_group_photo_count,
        visit.dayPhotos.size,
        visit.dayPhotos.size,
    )
    val metaLine = if (visit.totalPlaceNotes > 0) {
        val noteCountText = pluralStringResource(
            R.plurals.home_note_count,
            visit.totalPlaceNotes,
            visit.totalPlaceNotes,
        )
        "$photoCountText · $noteCountText"
    } else {
        photoCountText
    }
    val previewNote = visit.notesForDay.firstOrNull()?.body
        ?: group.note?.takeIf { it.isNotBlank() }

    Card(
        onClick = onOpen,
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
    ) {
        Column(Modifier.fillMaxWidth()) {
            TripCollageCover(
                thumbnails = visit.collageThumbnails,
                totalPhotoCount = visit.dayPhotos.size,
                modifier = Modifier.fillMaxWidth().aspectRatio(1f),
                showOverflowBadge = true,
            )
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 12.dp, top = 8.dp, end = 4.dp, bottom = 10.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = displayName,
                        modifier = Modifier.weight(1f),
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    IconButton(onClick = onRename) {
                        Icon(
                            painterResource(R.drawable.ic_edit),
                            contentDescription = stringResource(R.string.place_group_edit_named, displayName),
                            tint = MaterialTheme.colorScheme.primary,
                        )
                    }
                }
                Text(
                    text = metaLine,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(end = 8.dp),
                )
                if (!previewNote.isNullOrBlank()) {
                    Text(
                        text = remember(previewNote) { previewNote.trim().take(120) },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(end = 8.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun UnlinkedTripNoteCard(
    note: TripNote,
    onOpen: () -> Unit,
) {
    Card(
        onClick = onOpen,
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(
                text = stringResource(R.string.place_unlinked_note_tag),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.primary,
            )
            Text(
                text = remember(note.body) { note.body.trim().take(512) },
                style = MaterialTheme.typography.bodyLarge,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun PlaceGroupDetailView(
    group: PhotoPlaceGroup,
    placeNotes: List<TripNote>,
    selectedVisitDay: LocalDate?,
    journal: PhotoJournalActions,
    onBackToList: () -> Unit,
    onRename: () -> Unit,
    onLocateOnMap: () -> Unit,
    onClearGroupLocations: () -> Unit,
    onCreateNote: (LocalDate?) -> Unit,
    onConvertLegacyNote: (LocalDate?) -> Unit,
    onOpenNote: (TripNote) -> Unit,
    onClearLegacyNote: () -> Unit,
    onEditLocation: (TripPhoto) -> Unit,
    onBatchEditLocation: ((List<Long>) -> Unit)?,
    onClearLocations: suspend (List<Long>) -> Unit,
    onDeletePhotos: suspend (List<Long>) -> Unit,
    onShowMessage: (String) -> Unit,
    selectionResetNonce: Int,
    onManagingChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    val displayName = group.customName ?: stringResource(R.string.place_group_default_name, group.index)
    val dates = rememberJournalDates()
    val defaultNoteDay = remember(selectedVisitDay, group.photos) {
        selectedVisitDay ?: group.photos.firstNotNullOfOrNull { parsePhotoDate(it.capturedAtText) }
    }
    PhotoTimeline(
        photos = group.photos,
        journal = journal,
        onEditLocation = onEditLocation,
        onBatchEditLocation = onBatchEditLocation,
        onClearLocations = onClearLocations,
        onDeletePhotos = onDeletePhotos,
        onShowMessage = onShowMessage,
        showFilterBar = false,
        selectionResetNonce = selectionResetNonce,
        onManagingChange = onManagingChange,
        modifier = modifier,
        headerContent = {
            Column(Modifier.fillMaxWidth()) {
                Surface(
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        TextButton(
                            onClick = onBackToList,
                            modifier = Modifier.heightIn(min = 48.dp),
                            contentPadding = PaddingValues(horizontal = 0.dp, vertical = 8.dp),
                        ) {
                            Text(stringResource(R.string.place_group_back_to_list))
                        }
                        Text(
                            text = displayName,
                            style = MaterialTheme.typography.titleLarge,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = listOf(
                                pluralStringResource(R.plurals.place_group_photo_count, group.photos.size, group.photos.size),
                                stringResource(R.string.photo_coordinates, group.center.latitude, group.center.longitude),
                            ).joinToString(" · "),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        group.stay?.let { stay ->
                            Text(
                                stringResource(
                                    R.string.place_stay,
                                    dates.capture(stay.start, seconds = true) ?: stringResource(R.string.photo_date_unknown),
                                    dates.capture(stay.end, seconds = true) ?: stringResource(R.string.photo_date_unknown),
                                    LocalContext.current.resources.formatStayDuration(stay.minutes),
                                ),
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                        val legacyNote = group.note?.takeIf { it.isNotBlank() }
                        if (legacyNote != null) {
                            Surface(
                                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                shape = MaterialTheme.shapes.medium,
                                modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                            ) {
                                Column(
                                    modifier = Modifier.padding(12.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    Text(
                                        text = stringResource(R.string.place_legacy_note_label),
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.primary,
                                    )
                                    Text(legacyNote, style = MaterialTheme.typography.bodyMedium)
                                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        TextButton(
                                            onClick = { onConvertLegacyNote(defaultNoteDay) },
                                            modifier = Modifier.heightIn(min = 48.dp),
                                        ) {
                                            Text(stringResource(R.string.place_legacy_note_convert))
                                        }
                                        TextButton(
                                            onClick = onClearLegacyNote,
                                            modifier = Modifier.heightIn(min = 48.dp),
                                        ) {
                                            Text(stringResource(R.string.place_legacy_note_clear))
                                        }
                                    }
                                }
                            }
                        }
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Button(
                                onClick = { onCreateNote(defaultNoteDay) },
                                modifier = Modifier.heightIn(min = 48.dp),
                            ) {
                                Text(stringResource(R.string.notes_new))
                            }
                            OutlinedButton(
                                onClick = onRename,
                                modifier = Modifier.heightIn(min = 48.dp),
                            ) {
                                Text(stringResource(R.string.place_group_rename))
                            }
                            OutlinedButton(
                                onClick = onLocateOnMap,
                                modifier = Modifier.heightIn(min = 48.dp),
                            ) {
                                Text(stringResource(R.string.place_group_locate_on_map))
                            }
                            TextButton(
                                onClick = onClearGroupLocations,
                                modifier = Modifier.heightIn(min = 48.dp),
                            ) {
                                Text(stringResource(R.string.place_group_clear_location))
                            }
                        }
                    }
                }
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = stringResource(R.string.trip_notes),
                            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                            modifier = Modifier.weight(1f).semantics { heading() },
                        )
                        if (placeNotes.isNotEmpty()) {
                            TextButton(
                                onClick = { onCreateNote(defaultNoteDay) },
                                modifier = Modifier.heightIn(min = 48.dp),
                            ) {
                                Text(stringResource(R.string.notes_new))
                            }
                        }
                    }
                    if (placeNotes.isEmpty()) {
                        Surface(
                            color = MaterialTheme.colorScheme.surfaceContainer,
                            shape = MaterialTheme.shapes.large,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column(
                                modifier = Modifier.padding(14.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Text(
                                    text = stringResource(R.string.place_notes_empty_hint),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                TextButton(
                                    onClick = { onCreateNote(defaultNoteDay) },
                                    modifier = Modifier.heightIn(min = 48.dp),
                                ) {
                                    Text(stringResource(R.string.notes_new))
                                }
                            }
                        }
                    } else {
                        placeNotes.forEach { note ->
                            Card(
                                onClick = { onOpenNote(note) },
                                modifier = Modifier.fillMaxWidth(),
                                shape = MaterialTheme.shapes.large,
                                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
                            ) {
                                Column(
                                    modifier = Modifier.padding(14.dp),
                                    verticalArrangement = Arrangement.spacedBy(4.dp),
                                ) {
                                    Text(
                                        text = dates.heading(LocalDate.parse(note.day)),
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.primary,
                                    )
                                    Text(
                                        text = remember(note.body) { note.body.trim().take(512) },
                                        style = MaterialTheme.typography.bodyLarge,
                                        maxLines = 4,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        }
                    }
                }
                HorizontalDivider()
            }
        },
    )
}

@Composable
private fun EditPlaceGroupDialog(
    group: PhotoPlaceGroup,
    onDismiss: () -> Unit,
    onSave: suspend (String) -> Unit,
) {
    var draft by rememberSaveable(group.key) { mutableStateOf(group.customName.orEmpty()) }
    JournalDialog(
        title = stringResource(R.string.place_group_rename_dialog_title),
        dismiss = onDismiss,
        save = { onSave(draft) },
    ) { enabled ->
        OutlinedTextField(
            value = draft,
            onValueChange = { draft = it.take(40) },
            label = { Text(stringResource(R.string.place_group_rename_label)) },
            placeholder = { Text(stringResource(R.string.place_group_rename_hint)) },
            singleLine = true,
            enabled = enabled,
            modifier = Modifier.fillMaxWidth(),
        )
        if (draft.isNotEmpty()) {
            TextButton(enabled = enabled, onClick = { draft = "" }) {
                Text(stringResource(R.string.place_group_rename_clear))
            }
        }
    }
}
