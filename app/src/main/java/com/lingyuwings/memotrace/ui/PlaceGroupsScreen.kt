package com.lingyuwings.memotrace.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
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
    onRenameGroup: suspend (PhotoPlaceGroup, String) -> Unit,
    onLocateOnMap: (PhotoPlaceGroup) -> Unit,
    onEditLocation: (TripPhoto) -> Unit,
    onBatchEditLocation: ((List<Long>) -> Unit)? = null,
    onClearLocations: suspend (List<Long>) -> Unit,
    onDeletePhotos: suspend (List<Long>) -> Unit,
    onOpenTimeline: () -> Unit,
    modifier: Modifier = Modifier,
    onShowMessage: (String) -> Unit = {},
    selectionResetNonce: Int = 0,
) {
    val context = LocalContext.current
    var renamingKey by rememberSaveable { mutableStateOf<String?>(null) }
    var clearingGroupKey by rememberSaveable { mutableStateOf<String?>(null) }
    var clearing by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val selectedGroup = groups.firstOrNull { it.key == selectedGroupKey }

    if (groups.isEmpty()) {
        Box(modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(stringResource(R.string.place_groups_empty_title), style = MaterialTheme.typography.titleLarge)
                Text(
                    stringResource(R.string.place_groups_empty_description),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )
                if (unlocatedCount > 0) {
                    TextButton(onClick = onOpenTimeline) {
                        Text(stringResource(R.string.amap_open_timeline))
                    }
                }
            }
        }
        return
    }

    if (selectedGroup != null) {
        PlaceGroupDetailView(
            group = selectedGroup,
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
            modifier = modifier,
        )
    } else {
        LazyColumn(
            modifier = modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 16.dp, top = 16.dp, end = 16.dp, bottom = 88.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            items(groups, key = { it.key }) { group ->
                PlaceGroupCard(
                    group = group,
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
                                text = stringResource(R.string.place_groups_unlocated_hint, unlocatedCount),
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

    val renamingGroup = groups.firstOrNull { it.key == renamingKey }
    if (renamingGroup != null) {
        PlaceGroupRenameDialog(
            group = renamingGroup,
            onDismiss = { renamingKey = null },
            onSave = { name -> onRenameGroup(renamingGroup, name) },
        )
    }

    val clearingGroup = groups.firstOrNull { it.key == clearingGroupKey }
    if (clearingGroup != null) {
        val displayName = clearingGroup.customName ?: stringResource(R.string.place_group_default_name, clearingGroup.index)
        AlertDialog(
            onDismissRequest = { if (!clearing) clearingGroupKey = null },
            title = { Text(stringResource(R.string.place_group_clear_location)) },
            text = {
                Text(stringResource(R.string.place_group_clear_location_confirm, displayName, clearingGroup.photos.size))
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
    onOpen: () -> Unit,
    onRename: () -> Unit,
) {
    val displayName = group.customName ?: stringResource(R.string.place_group_default_name, group.index)
    val firstDate = group.photos.firstNotNullOfOrNull { it.capturedAtText }
    Card(
        onClick = onOpen,
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(12.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            PhotoThumbnail(
                photo = group.coverPhoto,
                modifier = Modifier.size(72.dp),
                shape = MaterialTheme.shapes.medium,
            )
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                Text(
                    text = displayName,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = listOfNotNull(
                        stringResource(R.string.place_group_photo_count, group.photos.size),
                        firstDate?.take(10),
                    ).joinToString(" · "),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    text = stringResource(R.string.photo_coordinates, group.center.latitude, group.center.longitude),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            TextButton(onClick = onRename) {
                Text(stringResource(R.string.place_group_rename))
            }
        }
    }
}

@Composable
private fun PlaceGroupDetailView(
    group: PhotoPlaceGroup,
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
    modifier: Modifier = Modifier,
) {
    val displayName = group.customName ?: stringResource(R.string.place_group_default_name, group.index)
    Column(modifier.fillMaxSize()) {
        Surface(
            color = MaterialTheme.colorScheme.surfaceContainer,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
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
                        stringResource(R.string.place_group_photo_count, group.photos.size),
                        stringResource(R.string.photo_coordinates, group.center.latitude, group.center.longitude),
                    ).joinToString(" · "),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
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
            onEditLocation = onEditLocation,
            onBatchEditLocation = onBatchEditLocation,
            onClearLocations = onClearLocations,
            onDeletePhotos = onDeletePhotos,
            onShowMessage = onShowMessage,
            showFilterBar = false,
            selectionResetNonce = selectionResetNonce,
        )
    }
}

@Composable
private fun PlaceGroupRenameDialog(
    group: PhotoPlaceGroup,
    onDismiss: () -> Unit,
    onSave: suspend (String) -> Unit,
) {
    var draft by rememberSaveable(group.key) { mutableStateOf(group.customName.orEmpty()) }
    var saving by remember(group.key) { mutableStateOf(false) }
    var failed by rememberSaveable(group.key) { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    AlertDialog(
        onDismissRequest = { if (!saving) onDismiss() },
        title = { Text(stringResource(R.string.place_group_rename_dialog_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = draft,
                    onValueChange = { draft = it },
                    label = { Text(stringResource(R.string.place_group_rename_label)) },
                    placeholder = { Text(stringResource(R.string.place_group_rename_hint)) },
                    singleLine = true,
                    enabled = !saving,
                    modifier = Modifier.fillMaxWidth(),
                )
                if (!group.customName.isNullOrBlank()) {
                    TextButton(
                        enabled = !saving,
                        onClick = {
                            saving = true
                            failed = false
                            scope.launch {
                                try {
                                    onSave("")
                                    onDismiss()
                                } catch (cancelled: CancellationException) {
                                    throw cancelled
                                } catch (_: Exception) {
                                    failed = true
                                } finally {
                                    saving = false
                                }
                            }
                        },
                    ) {
                        Text(stringResource(R.string.place_group_rename_clear))
                    }
                }
                if (failed) {
                    Text(
                        stringResource(R.string.place_group_rename_failed),
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
        },
        confirmButton = {
            Button(
                enabled = !saving,
                onClick = {
                    if (!saving) {
                        saving = true
                        failed = false
                        scope.launch {
                            try {
                                onSave(draft)
                                onDismiss()
                            } catch (cancelled: CancellationException) {
                                throw cancelled
                            } catch (_: Exception) {
                                failed = true
                            } finally {
                                saving = false
                            }
                        }
                    }
                },
            ) {
                Text(stringResource(R.string.save))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, enabled = !saving) {
                Text(stringResource(R.string.cancel))
            }
        },
    )
}
