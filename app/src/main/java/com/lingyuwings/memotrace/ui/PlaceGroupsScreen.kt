package com.lingyuwings.memotrace.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.lingyuwings.memotrace.R
import com.lingyuwings.memotrace.map.PhotoPlaceGroup
import com.lingyuwings.memotrace.photo.TripPhoto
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
    onBatchEditLocation: ((List<Long>) -> Unit)? = null,
    onShowMessage: (String) -> Unit = {},
    selectionResetNonce: Int = 0,
    listState: LazyListState = rememberLazyListState(),
    onManagingChange: (Boolean) -> Unit = {},
) {
    val context = LocalContext.current
    val dates = rememberJournalDates()
    var renamingKey by rememberSaveable { mutableStateOf<String?>(null) }
    var clearingGroupKey by rememberSaveable { mutableStateOf<String?>(null) }
    var clearing by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val selectedGroup = selectedGroupKey?.let { key -> groups.firstOrNull { it.key == key } }

    if (groups.isEmpty()) {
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
            }
        }
        return
    }

    if (selectedGroup != null) {
        BackHandler { onSelectGroup(null) }
        PlaceGroupDetailView(
            group = selectedGroup,
            journal = journal,
            onBackToList = { onSelectGroup(null) },
            onRename = { renamingKey = selectedGroup.key },
            onLocateOnMap = { onLocateOnMap(selectedGroup) },
            onClearGroupLocations = { clearingGroupKey = selectedGroup.key },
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
        LazyColumn(
            state = listState,
            modifier = modifier.fillMaxSize().wrapContentWidth().widthIn(max = 640.dp).fillMaxWidth(),
            contentPadding = PaddingValues(start = 16.dp, top = 16.dp, end = 16.dp, bottom = journalBottomPadding()),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            items(groups, key = { it.key }) { group ->
                PlaceGroupCard(
                    group = group,
                    dates = dates,
                    onOpen = { onSelectGroup(group.key) },
                    onRename = { renamingKey = group.key },
                )
            }
            if (unlocatedCount > 0) {
                item(key = "unlocated_hint") {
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
            onSave = { name, note -> onEditGroup(renamingGroup, name, note) },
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
    group: PhotoPlaceGroup,
    dates: JournalDates,
    onOpen: () -> Unit,
    onRename: () -> Unit,
) {
    val displayName = group.customName ?: stringResource(R.string.place_group_default_name, group.index)
    val firstDate = remember(group.photos) {
        group.photos.firstNotNullOfOrNull { parsePhotoDate(it.capturedAtText) }
    }
    Card(
        onClick = onOpen,
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
    ) {
        Column(
            Modifier.fillMaxWidth().padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                PhotoThumbnail(
                    photo = group.coverPhoto,
                    modifier = Modifier.size(56.dp),
                    shape = MaterialTheme.shapes.medium,
                )
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = displayName,
                        modifier = Modifier.fillMaxWidth(),
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = pluralStringResource(R.plurals.place_group_photo_count, group.photos.size, group.photos.size),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                IconButton(onClick = onRename) {
                    Icon(
                        painterResource(R.drawable.ic_edit),
                        contentDescription = stringResource(R.string.place_group_edit_named, displayName),
                        tint = MaterialTheme.colorScheme.primary,
                    )
                }
            }
            group.note?.let {
                Text(it, style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                if (firstDate != null) {
                    Text(dates.date(firstDate), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
                }
                Text(
                    text = stringResource(R.string.photo_coordinates, group.center.latitude, group.center.longitude),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun PlaceGroupDetailView(
    group: PhotoPlaceGroup,
    journal: PhotoJournalActions,
    onBackToList: () -> Unit,
    onRename: () -> Unit,
    onLocateOnMap: () -> Unit,
    onClearGroupLocations: () -> Unit,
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
    BoxWithConstraints(modifier.fillMaxSize()) {
        val headerMaxHeight = maxHeight * 0.6f
        Column(Modifier.fillMaxSize()) {
            Surface(
                color = MaterialTheme.colorScheme.surfaceContainer,
                modifier = Modifier.fillMaxWidth().heightIn(max = headerMaxHeight),
            ) {
                Column(
                    modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState())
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
                    group.note?.let {
                        Text(it, style = MaterialTheme.typography.bodyMedium)
                    }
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
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = onRename) {
                            Text(stringResource(R.string.place_group_rename))
                        }
                        Button(onClick = onLocateOnMap) {
                            Text(stringResource(R.string.place_group_locate_on_map))
                        }
                        TextButton(onClick = onClearGroupLocations) {
                            Text(stringResource(R.string.place_group_clear_location))
                        }
                    }
                }
            }
            HorizontalDivider()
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
            )
        }
    }
}

@Composable
private fun EditPlaceGroupDialog(
    group: PhotoPlaceGroup,
    onDismiss: () -> Unit,
    onSave: suspend (String, String) -> Unit,
) {
    var note by rememberSaveable(group.key) { mutableStateOf(group.note.orEmpty()) }
    var draft by rememberSaveable(group.key) { mutableStateOf(group.customName.orEmpty()) }
    JournalDialog(
        title = stringResource(R.string.place_group_rename_dialog_title),
        dismiss = onDismiss,
        save = { onSave(draft, note) },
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
        NoteField(note, R.string.place_note, enabled) { note = it }
        if (draft.isNotEmpty()) {
            TextButton(enabled = enabled, onClick = { draft = "" }) {
                Text(stringResource(R.string.place_group_rename_clear))
            }
        }
    }
}
