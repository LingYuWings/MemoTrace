package com.lingyuwings.memotrace.ui

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.lingyuwings.memotrace.R
import com.lingyuwings.memotrace.photo.TripPhoto
import com.lingyuwings.memotrace.photo.PENDING_THUMBNAIL
import com.lingyuwings.memotrace.photo.photoThumbnailFile
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext

private enum class PhotoFilter { All, Located, Unlocated }

@Composable
internal fun PhotoTimeline(
    journal: PhotoJournalActions,
    photos: List<TripPhoto>,
    onEditLocation: (TripPhoto) -> Unit,
    onBatchEditLocation: ((List<Long>) -> Unit)? = null,
    onClearLocations: (suspend (List<Long>) -> Unit)? = null,
    onDeletePhotos: (suspend (List<Long>) -> Unit)? = null,
    onShowMessage: (String) -> Unit = {},
    showFilterBar: Boolean = true,
    selectionResetNonce: Int = 0,
    gridState: LazyGridState = rememberLazyGridState(),
    onManagingChange: (Boolean) -> Unit = {},
    headerContent: (@Composable () -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    if (photos.isEmpty()) {
        if (headerContent != null) {
            Column(modifier.fillMaxSize()) { headerContent() }
            return
        }
        JournalEmptyState(
            icon = R.drawable.ic_photo,
            title = R.string.trip_timeline_empty,
            description = stringResource(R.string.photo_empty_description),
            modifier = modifier,
        )
        return
    }

    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var filterName by rememberSaveable { mutableStateOf(PhotoFilter.All.name) }
    var managing by rememberSaveable { mutableStateOf(false) }
    var selectedIds by rememberSaveable { mutableStateOf(emptyList<Long>()) }
    var viewingPhotoId by rememberSaveable { mutableStateOf<Long?>(null) }
    var pendingDeleteIds by remember { mutableStateOf<List<Long>?>(null) }
    var pendingClearIds by remember { mutableStateOf<List<Long>?>(null) }
    var busy by remember { mutableStateOf(false) }

    LaunchedEffect(selectionResetNonce) {
        if (selectionResetNonce > 0) {
            managing = false
            selectedIds = emptyList()
        }
    }

    DisposableEffect(managing) {
        onManagingChange(managing)
        onDispose { if (managing) onManagingChange(false) }
    }
    BackHandler(enabled = managing) {
        if (!busy) {
            managing = false
            selectedIds = emptyList()
        }
    }

    val locatedCount = remember(photos, showFilterBar) {
        if (showFilterBar) photos.count { it.latitude != null && it.longitude != null } else photos.size
    }
    val unlocatedCount = photos.size - locatedCount
    val requestedFilter = PhotoFilter.entries.firstOrNull { it.name == filterName } ?: PhotoFilter.All
    val filter = when {
        !showFilterBar -> PhotoFilter.All
        requestedFilter == PhotoFilter.Unlocated && unlocatedCount == 0 -> PhotoFilter.All
        else -> requestedFilter
    }
    val filterScroll = rememberScrollState()
    LaunchedEffect(filter, requestedFilter) {
        if (requestedFilter != filter) {
            filterName = filter.name
            filterScroll.scrollTo(0)
        }
    }
    val visiblePhotos = remember(photos, filter) {
        when (filter) {
            PhotoFilter.All -> photos
            PhotoFilter.Located -> photos.filter { it.latitude != null && it.longitude != null }
            PhotoFilter.Unlocated -> photos.filter { it.latitude == null || it.longitude == null }
        }
    }
    val dates = rememberJournalDates()
    val groups = remember(visiblePhotos) { groupPhotosByDay(visiblePhotos) }
    val orderedVisiblePhotos by remember(groups) {
        lazy(LazyThreadSafetyMode.NONE) { groups.flatMap { it.photos } }
    }
    val selectionIndex = remember(managing, visiblePhotos) {
        if (managing) visiblePhotos.associateBy { it.id } else emptyMap()
    }
    val activeSelection = remember(selectedIds, selectionIndex) { selectedIds.filter { it in selectionIndex } }
    val selectedSet = remember(activeSelection) { activeSelection.toSet() }
    val canManage = onBatchEditLocation != null || onDeletePhotos != null || onClearLocations != null

    Column(modifier.fillMaxSize()) {
        if (managing && canManage) {
            val allSelected = visiblePhotos.isNotEmpty() && activeSelection.size == visiblePhotos.size
            val selectedLocatedIds = remember(activeSelection, selectionIndex) {
                activeSelection.filter { id ->
                    val photo = selectionIndex.getValue(id)
                    photo.latitude != null && photo.longitude != null
                }
            }
            Surface(
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                tonalElevation = 2.dp,
                modifier = Modifier.fillMaxWidth(),
            ) {
                FlowRow(
                    modifier = Modifier.fillMaxWidth().padding(4.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    itemVerticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconButton(
                            enabled = !busy,
                            onClick = {
                                managing = false
                                selectedIds = emptyList()
                            },
                        ) {
                            Icon(
                                painterResource(R.drawable.ic_close),
                                contentDescription = stringResource(R.string.photo_manage_done),
                            )
                        }
                        Text(
                            text = stringResource(R.string.photo_selected_count, activeSelection.size),
                            style = MaterialTheme.typography.titleMedium,
                        )
                    }
                    TextButton(
                        enabled = !busy && visiblePhotos.isNotEmpty(),
                        onClick = {
                            selectedIds = if (allSelected) emptyList() else orderedVisiblePhotos.map { it.id }
                        },
                    ) {
                        Text(stringResource(if (allSelected) R.string.photo_deselect_all else R.string.photo_select_all))
                    }
                    Row {
                        if (onBatchEditLocation != null) {
                            IconButton(
                                enabled = !busy && activeSelection.isNotEmpty(),
                                onClick = { onBatchEditLocation(activeSelection) },
                            ) {
                                Icon(
                                    painterResource(R.drawable.ic_location),
                                    contentDescription = stringResource(R.string.photo_batch_set_location),
                                )
                            }
                        }
                        if (onClearLocations != null) {
                            IconButton(
                                enabled = !busy && selectedLocatedIds.isNotEmpty(),
                                onClick = { pendingClearIds = selectedLocatedIds },
                            ) {
                                Icon(
                                    painterResource(R.drawable.ic_location_off),
                                    contentDescription = stringResource(R.string.photo_clear_location),
                                )
                            }
                        }
                        if (onDeletePhotos != null) {
                            IconButton(
                                enabled = !busy && activeSelection.isNotEmpty(),
                                onClick = { pendingDeleteIds = activeSelection },
                            ) {
                                Icon(
                                    painterResource(R.drawable.ic_delete),
                                    contentDescription = stringResource(R.string.photo_delete),
                                    tint = if (activeSelection.isNotEmpty()) {
                                        MaterialTheme.colorScheme.error
                                    } else {
                                        MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f)
                                    },
                                )
                            }
                        }
                    }
                }
            }
        } else if (showFilterBar || canManage) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                if (showFilterBar) {
                    Row(
                        modifier = Modifier.weight(1f).horizontalScroll(filterScroll),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        FilterChip(
                            selected = filter == PhotoFilter.All,
                            onClick = { filterName = PhotoFilter.All.name },
                            label = { Text(stringResource(R.string.photo_filter_all, photos.size)) },
                        )
                        FilterChip(
                            selected = filter == PhotoFilter.Located,
                            onClick = { filterName = PhotoFilter.Located.name },
                            label = { Text(stringResource(R.string.photo_filter_located, locatedCount)) },
                        )
                        if (unlocatedCount > 0) {
                            FilterChip(
                                selected = filter == PhotoFilter.Unlocated,
                                onClick = { filterName = PhotoFilter.Unlocated.name },
                                label = { Text(stringResource(R.string.photo_filter_unlocated, unlocatedCount)) },
                            )
                        }
                    }
                } else {
                    Box(Modifier.weight(1f))
                }
                if (canManage) {
                    TextButton(
                        onClick = {
                            managing = true
                            selectedIds = emptyList()
                        },
                    ) {
                        Text(stringResource(R.string.photo_select))
                    }
                }
            }
        }

        if (visiblePhotos.isEmpty()) {
            Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
                Text(stringResource(R.string.photo_filter_empty), color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        } else {
            LazyVerticalGrid(
                columns = GridCells.Adaptive(minSize = 88.dp),
                state = gridState,
                modifier = Modifier.weight(1f).fillMaxWidth(),
                contentPadding = PaddingValues(bottom = if (managing) 16.dp else journalBottomPadding()),
                horizontalArrangement = Arrangement.spacedBy(2.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                if (headerContent != null) {
                    item(
                        key = "timeline_header",
                        span = { GridItemSpan(maxLineSpan) },
                        contentType = "timeline_header",
                    ) {
                        headerContent()
                    }
                }
                groups.forEachIndexed { index, group ->
                    item(
                        key = "day-${group.date?.toString() ?: "unknown"}",
                        span = { GridItemSpan(maxLineSpan) },
                        contentType = "day_header",
                    ) {
                        val groupAllSelected = managing && selectedSet.isNotEmpty() && group.photos.all { it.id in selectedSet }
                        DaySectionHeader(
                            title = group.date?.let { dates.heading(it) } ?: stringResource(R.string.photo_date_unknown),
                            count = group.photos.size,
                            topPadding = if (index == 0) 8.dp else 20.dp,
                            managing = managing,
                            allSelected = groupAllSelected,
                            onToggleDaySelection = {
                                val groupIds = group.photos.map { it.id }
                                selectedIds = if (groupAllSelected) {
                                    activeSelection - groupIds.toSet()
                                } else {
                                    (activeSelection + groupIds).distinct()
                                }
                            },
                        )
                    }
                    items(
                        items = group.photos,
                        key = { it.id },
                        contentType = { "photo_tile" },
                    ) { photo ->
                        val isSelected = photo.id in selectedSet
                        GooglePhotosTile(
                            photo = photo,
                            dates = dates,
                            managing = managing,
                            selected = isSelected,
                            onClick = {
                                if (managing) {
                                    selectedIds = if (isSelected) activeSelection - photo.id else activeSelection + photo.id
                                } else {
                                    viewingPhotoId = photo.id
                                }
                            },
                            onLongClick = {
                                if (canManage && !managing) {
                                    managing = true
                                    selectedIds = listOf(photo.id)
                                }
                            },
                        )
                    }
                }
            }
        }
    }

    val openViewerId = viewingPhotoId
    if (openViewerId != null && orderedVisiblePhotos.any { it.id == openViewerId }) {
        PhotoViewerDialog(
            journal = journal,
            photos = orderedVisiblePhotos,
            initialPhotoId = openViewerId,
            onDismiss = { viewingPhotoId = null },
            onEditLocation = { target -> onEditLocation(target) },
            onRequestClearLocation = if (onClearLocations != null) {
                { target -> pendingClearIds = listOf(target.id) }
            } else {
                null
            },
            onRequestDelete = if (onDeletePhotos != null) {
                { target -> pendingDeleteIds = listOf(target.id) }
            } else {
                null
            },
        )
    }

    val deleteTargets = pendingDeleteIds
    if (deleteTargets != null && onDeletePhotos != null) {
        AlertDialog(
            onDismissRequest = { if (!busy) pendingDeleteIds = null },
            title = { Text(stringResource(R.string.photo_delete_confirm_title)) },
            text = {
                Text(
                    if (deleteTargets.size == 1) stringResource(R.string.photo_delete_confirm_single)
                    else stringResource(
                        R.string.photo_delete_confirm_multiple,
                        pluralStringResource(R.plurals.home_photo_count, deleteTargets.size, deleteTargets.size),
                    ),
                )
            },
            confirmButton = {
                Button(
                    enabled = !busy,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError,
                    ),
                    onClick = {
                        busy = true
                        scope.launch {
                            try {
                                val deletedSet = deleteTargets.toSet()
                                val currentViewing = viewingPhotoId
                                val nextViewing = if (currentViewing != null && currentViewing in deletedSet) {
                                    val idx = orderedVisiblePhotos.indexOfFirst { it.id == currentViewing }
                                    val remaining = orderedVisiblePhotos.filterNot { it.id in deletedSet }
                                    remaining.getOrNull(idx.coerceAtMost(remaining.lastIndex))?.id
                                } else {
                                    currentViewing
                                }
                                onDeletePhotos(deleteTargets)
                                viewingPhotoId = nextViewing
                                selectedIds = activeSelection - deletedSet
                                if (selectedIds.isEmpty()) managing = false
                                pendingDeleteIds = null
                            } catch (cancelled: CancellationException) {
                                throw cancelled
                            } catch (_: Exception) {
                                onShowMessage(context.getString(R.string.photo_action_failed))
                            } finally {
                                busy = false
                            }
                        }
                    },
                ) {
                    Text(stringResource(R.string.photo_delete_short))
                }
            },
            dismissButton = {
                TextButton(enabled = !busy, onClick = { pendingDeleteIds = null }) {
                    Text(stringResource(R.string.cancel))
                }
            },
        )
    }

    val clearTargets = pendingClearIds
    if (clearTargets != null && onClearLocations != null) {
        AlertDialog(
            onDismissRequest = { if (!busy) pendingClearIds = null },
            title = { Text(stringResource(R.string.photo_clear_location_confirm_title)) },
            text = {
                Text(
                    if (clearTargets.size == 1) stringResource(R.string.photo_clear_location_confirm_single)
                    else stringResource(
                        R.string.photo_clear_location_confirm_multiple,
                        pluralStringResource(R.plurals.home_photo_count, clearTargets.size, clearTargets.size),
                    ),
                )
            },
            confirmButton = {
                Button(
                    enabled = !busy,
                    onClick = {
                        busy = true
                        scope.launch {
                            try {
                                onClearLocations(clearTargets)
                                selectedIds = emptyList()
                                managing = false
                                pendingClearIds = null
                            } catch (cancelled: CancellationException) {
                                throw cancelled
                            } catch (_: Exception) {
                                onShowMessage(context.getString(R.string.photo_action_failed))
                            } finally {
                                busy = false
                            }
                        }
                    },
                ) {
                    Text(stringResource(R.string.photo_clear_location))
                }
            },
            dismissButton = {
                TextButton(enabled = !busy, onClick = { pendingClearIds = null }) {
                    Text(stringResource(R.string.cancel))
                }
            },
        )
    }
}

@Composable
private fun DaySectionHeader(
    title: String,
    count: Int,
    topPadding: Dp,
    managing: Boolean,
    allSelected: Boolean,
    onToggleDaySelection: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .then(
                if (managing) {
                    Modifier
                        .heightIn(min = 48.dp)
                        .clickable(role = Role.Checkbox, onClick = onToggleDaySelection)
                        .semantics { toggleableState = ToggleableState(allSelected) }
                } else {
                    Modifier
                },
            )
            .padding(start = 16.dp, end = 16.dp, top = topPadding, bottom = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (managing) {
            SelectionCheckCircle(
                selected = allSelected,
                contentDescription = stringResource(
                    if (allSelected) R.string.photo_day_deselect else R.string.photo_day_select,
                ),
            )
        }
        FlowRow(
            modifier = Modifier.weight(1f),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            itemVerticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                modifier = Modifier.semantics { heading() },
            )
            Text(
                text = pluralStringResource(R.plurals.photo_day_count, count, count),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun GooglePhotosTile(
    photo: TripPhoto,
    dates: JournalDates,
    managing: Boolean,
    selected: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
) {
    val hasLocation = photo.latitude != null && photo.longitude != null
    val timeDescription = remember(dates, photo.capturedAtText) {
        dates.capture(photo.capturedAtText, seconds = true)
    } ?: stringResource(R.string.photo_date_unknown)
    val description = stringResource(
        if (hasLocation) R.string.photo_tile_description_located else R.string.photo_tile_description_unlocated,
        timeDescription,
    )
    // Google Photos signature selection treatment: image shrinks inward with rounded corners.
    val inset by animateDpAsState(targetValue = if (selected) 10.dp else 0.dp, label = "photo tile inset")
    val corner by animateDpAsState(targetValue = if (selected) 12.dp else 0.dp, label = "photo tile corner")
    val imageShape = if (corner > 0.dp) RoundedCornerShape(corner) else RectangleShape

    Box(
        modifier = Modifier
            .aspectRatio(1f)
            .background(
                if (selected) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f)
                else MaterialTheme.colorScheme.surfaceContainerLow,
            )
            .combinedClickable(
                role = if (managing) Role.Checkbox else Role.Button,
                onClickLabel = if (managing) null else stringResource(R.string.photo_detail_open),
                onClick = onClick,
                onLongClick = onLongClick,
            )
            .semantics {
                contentDescription = description
                if (managing) toggleableState = ToggleableState(selected)
            },
    ) {
        PhotoThumbnail(
            photo = photo,
            modifier = Modifier.fillMaxSize().padding(inset),
            shape = imageShape,
        )

        if (managing) {
            Box(
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(6.dp),
            ) {
                SelectionCheckCircle(selected = selected, contentDescription = null)
            }
        } else if (!hasLocation) {
            Box(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(5.dp)
                    .size(20.dp)
                    .clip(CircleShape)
                    .background(Color.Black.copy(alpha = 0.56f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    painterResource(R.drawable.ic_location_off),
                    contentDescription = null,
                    tint = Color.White,
                    modifier = Modifier.size(12.dp),
                )
            }
        }
    }
}

@Composable
private fun SelectionCheckCircle(
    selected: Boolean,
    contentDescription: String?,
) {
    Box(
        modifier = Modifier
            .size(22.dp)
            .clip(CircleShape)
            .background(
                if (selected) MaterialTheme.colorScheme.primary
                else Color.Black.copy(alpha = 0.25f),
            )
            .border(
                width = 1.5.dp,
                color = if (selected) MaterialTheme.colorScheme.primary else Color.White,
                shape = CircleShape,
            )
            .let { mod ->
                if (contentDescription != null) mod.semantics { this.contentDescription = contentDescription } else mod
            },
        contentAlignment = Alignment.Center,
    ) {
        if (selected) {
            Icon(
                painterResource(R.drawable.ic_check),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onPrimary,
                modifier = Modifier.size(14.dp),
            )
        }
    }
}

private val photoThumbnailCache = object : LruCache<String, Bitmap>(32 * 1024 * 1024) {
    override fun sizeOf(key: String, value: Bitmap): Int = value.allocationByteCount
}

private val timelineThumbSemaphore = Semaphore(6)

@Composable
internal fun PhotoThumbnail(
    photo: TripPhoto,
    modifier: Modifier = Modifier,
    shape: Shape = MaterialTheme.shapes.medium,
    contentScale: ContentScale = ContentScale.Crop,
) {
    PhotoThumbnailFile(
        fileName = photo.thumbnailFileName,
        modifier = modifier,
        shape = shape,
        contentScale = contentScale,
    )
}

@Composable
internal fun PhotoThumbnailFile(
    fileName: String,
    modifier: Modifier = Modifier,
    shape: Shape = MaterialTheme.shapes.medium,
    contentScale: ContentScale = ContentScale.Crop,
) {
    val context = LocalContext.current
    if (fileName == PENDING_THUMBNAIL) {
        Box(
            modifier.size(88.dp).clip(shape).background(MaterialTheme.colorScheme.surfaceContainerHighest),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                painterResource(R.drawable.ic_photo),
                contentDescription = stringResource(R.string.backup_photo_pending),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(28.dp),
            )
        }
        return
    }
    val image by key(fileName) {
        produceState(
            initialValue = photoThumbnailCache.get(fileName)?.asImageBitmap(),
            fileName,
        ) {
            if (value == null) {
                value = withContext(Dispatchers.IO) {
                    timelineThumbSemaphore.withPermit {
                        photoThumbnailCache.get(fileName)?.let { return@withPermit it.asImageBitmap() }
                        val options = BitmapFactory.Options().apply {
                            if (fileName.endsWith(".jpg", ignoreCase = true) || fileName.endsWith(".jpeg", ignoreCase = true)) {
                                inPreferredConfig = Bitmap.Config.RGB_565
                            }
                        }
                        BitmapFactory.decodeFile(photoThumbnailFile(context, fileName).path, options)?.also {
                            photoThumbnailCache.put(fileName, it)
                        }?.asImageBitmap()
                    }
                }
            }
        }
    }
    Box(modifier.size(88.dp).clip(shape), contentAlignment = Alignment.Center) {
        val bitmap = image
        if (bitmap != null) {
            Image(bitmap, contentDescription = null, modifier = Modifier.fillMaxSize(), contentScale = contentScale)
        } else {
            Surface(color = MaterialTheme.colorScheme.surfaceVariant, modifier = Modifier.fillMaxSize()) {}
        }
    }
}

@Composable
internal fun PhotoImportStatus(state: PhotoImportState?, onCancel: () -> Unit) {
    val modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)
        .semantics { liveRegion = LiveRegionMode.Polite }
    when (state) {
        is PhotoImportState.Running -> Column(modifier.fillMaxWidth()) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                val label = when {
                    state.stopping -> stringResource(R.string.photo_import_stopping)
                    state.total > 0 -> stringResource(
                        R.string.photo_importing_progress, state.processed.coerceAtMost(state.total), state.total,
                    )
                    else -> stringResource(R.string.photo_importing)
                }
                Text(label, modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                TextButton(enabled = !state.stopping, onClick = onCancel) {
                    Text(stringResource(R.string.photo_import_cancel))
                }
            }
            if (state.total > 0 && !state.stopping) {
                LinearProgressIndicator(
                    progress = { (state.processed.toFloat() / state.total.toFloat()).coerceIn(0f, 1f) },
                    modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
                )
            } else {
                LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 6.dp))
            }
        }
        PhotoImportState.Cancelled -> Text(
            stringResource(R.string.photo_import_cancelled),
            modifier = modifier,
            style = MaterialTheme.typography.bodySmall,
        )
        is PhotoImportState.Completed -> {
            val result = state.result
            Column(modifier) {
                Text(
                    stringResource(R.string.photo_import_summary, result.added, result.skipped, result.failed),
                    style = MaterialTheme.typography.bodySmall,
                )
                if (result.reconnected > 0) Text(pluralStringResource(R.plurals.photo_import_reconnected, result.reconnected, result.reconnected))
                if (result.unsupported > 0) {
                    Text(pluralStringResource(R.plurals.photo_import_unsupported, result.unsupported, result.unsupported))
                }
                if (result.unreadable > 0) {
                    Text(pluralStringResource(R.plurals.photo_import_unreadable, result.unreadable, result.unreadable))
                }
                if (result.saveFailed > 0) {
                    Text(pluralStringResource(R.plurals.photo_import_save_failed, result.saveFailed, result.saveFailed))
                }
                if (result.locationRestricted > 0) {
                    Text(
                        pluralStringResource(R.plurals.photo_import_location_restricted, result.locationRestricted, result.locationRestricted),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
        PhotoImportState.Failed -> Text(
            stringResource(R.string.photo_import_failed),
            modifier = modifier,
            color = MaterialTheme.colorScheme.error,
        )
        null -> Unit
    }
}
