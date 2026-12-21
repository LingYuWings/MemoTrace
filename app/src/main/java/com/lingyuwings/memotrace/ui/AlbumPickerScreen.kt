package com.lingyuwings.memotrace.ui

import android.content.ActivityNotFoundException
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.SystemClock
import android.provider.Settings
import android.util.LruCache
import android.util.Size
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.scrollBy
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
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.lingyuwings.memotrace.R
import com.lingyuwings.memotrace.photo.LibraryAccess
import com.lingyuwings.memotrace.photo.LibraryImage
import com.lingyuwings.memotrace.photo.MediaAccess
import com.lingyuwings.memotrace.photo.loadLibraryImages
import java.io.IOException
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.abs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext

/**
 * In-app photo library browser. Unlike the system photo picker, URIs selected here are
 * MediaStore items that the importer can open with setRequireOriginal() to keep EXIF GPS.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AlbumPickerScreen(
    onConfirm: (List<Uri>) -> Unit,
    onUseSystemPicker: () -> Unit,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    val scrollBehavior = TopAppBarDefaults.pinnedScrollBehavior()
    val snackbarHostState = remember { SnackbarHostState() }
    var access by remember { mutableStateOf(MediaAccess.libraryAccess(context)) }
    var locationGranted by remember { mutableStateOf(MediaAccess.canReadOriginalLocation(context)) }
    var reloadKey by remember { mutableIntStateOf(0) }
    var requested by rememberSaveable { mutableStateOf(false) }
    var denied by rememberSaveable { mutableStateOf(false) }
    var selected by rememberSaveable { mutableStateOf(emptyList<Long>()) }
    var activeAlbumKey by rememberSaveable { mutableStateOf(ALL_ALBUMS_KEY) }
    var showAlbumSheet by rememberSaveable { mutableStateOf(false) }

    fun refreshAccess() {
        access = MediaAccess.libraryAccess(context)
        locationGranted = MediaAccess.canReadOriginalLocation(context)
        reloadKey++
    }

    fun showMessage(message: String) {
        scope.launch {
            snackbarHostState.currentSnackbarData?.dismiss()
            snackbarHostState.showSnackbar(message)
        }
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) {
        refreshAccess()
        denied = access == LibraryAccess.None
    }
    val requestAccess: () -> Unit = {
        requested = true
        permissionLauncher.launch(MediaAccess.requestedPermissions())
    }
    val openSettings: () -> Unit = {
        val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null))
        try {
            context.startActivity(intent)
        } catch (_: ActivityNotFoundException) {
            showMessage(context.getString(R.string.album_permission_denied))
        }
    }

    // Pick up permission changes made in system settings or the partial-access selector.
    LifecycleResumeEffect(Unit) {
        refreshAccess()
        onPauseOrDispose {}
    }
    LaunchedEffect(Unit) {
        if (!requested && !MediaAccess.hasAllAccess(context)) requestAccess()
    }

    val allPhotosLabel = stringResource(R.string.album_all_photos)
    val dates = rememberJournalDates()
    // A permissions change invalidates the old catalog immediately, including the confirmation action.
    val catalog by key(access, reloadKey, allPhotosLabel) {
        produceState<LibraryCatalog?>(null) {
            if (access == LibraryAccess.None) return@produceState
            val images = loadLibraryImages(context)
            value = withContext(Dispatchers.Default) { LibraryCatalog(images, context::getString) }
        }
    }
    val albums = catalog?.albums.orEmpty()
    val activeAlbum = remember(albums, activeAlbumKey) {
        albums.firstOrNull { it.key == activeAlbumKey } ?: albums.firstOrNull()
    }
    val effectiveAlbumKey = activeAlbum?.key ?: ALL_ALBUMS_KEY
    val grid by key(catalog, effectiveAlbumKey) {
        produceState<LibraryGrid?>(null) {
            val source = catalog ?: return@produceState
            value = withContext(Dispatchers.Default) { source.gridFor(effectiveAlbumKey) }
        }
    }
    val dayGroups = grid?.days.orEmpty()
    val orderedIds = grid?.orderedIds.orEmpty()
    val indexById = grid?.indexById.orEmpty()

    // Preserve selections across album switches. Only the full catalog determines availability.
    val chosen = remember(selected, catalog) {
        val available = catalog?.byId
        if (available == null) emptyList() else selected.filter { it in available }
    }
    val chosenOrderMap = remember(chosen) {
        buildMap(chosen.size) { chosen.forEachIndexed { index, id -> put(id, index + 1) } }
    }

    val gridState = rememberLazyGridState()
    val today = remember(reloadKey) { LocalDate.now() }

    // Drag-to-multi-select state kept stable via rememberUpdatedState so updating `selected` never cancels the drag.
    val latestChosen by rememberUpdatedState(chosen)
    val latestOrderedIds by rememberUpdatedState(orderedIds)
    val latestIndexById by rememberUpdatedState(indexById)

    var dragActive by remember { mutableStateOf(false) }
    var dragInitialSelection by remember { mutableStateOf(emptyList<Long>()) }
    var dragAnchorIndex by remember { mutableIntStateOf(-1) }
    var dragLastIndex by remember { mutableIntStateOf(-1) }
    var dragSelectMode by remember { mutableStateOf(true) }
    var dragPointerPos by remember { mutableStateOf(Offset.Zero) }
    var autoScrollSpeedPxPerSec by remember { mutableFloatStateOf(0f) }
    var lastDragEndUptimeMs by remember { mutableLongStateOf(0L) }

    fun updateDragToIndex(targetIndex: Int) {
        if (!dragActive || dragAnchorIndex < 0 || targetIndex == dragLastIndex) return
        dragLastIndex = targetIndex
        val result = applyDragSelectionRange(
            orderedIds = latestOrderedIds,
            initialSelection = dragInitialSelection,
            anchorIndex = dragAnchorIndex,
            currentIndex = targetIndex,
            selectMode = dragSelectMode,
        )
        selected = result.selectedIds
    }

    LaunchedEffect(dragActive, autoScrollSpeedPxPerSec) {
        if (!dragActive || autoScrollSpeedPxPerSec == 0f) return@LaunchedEffect
        var lastNanos = withFrameNanos { it }
        while (dragActive && autoScrollSpeedPxPerSec != 0f) {
            val now = withFrameNanos { it }
            val dtSec = ((now - lastNanos) / 1_000_000_000f).coerceIn(0f, 0.05f)
            lastNanos = now
            val delta = autoScrollSpeedPxPerSec * dtSec
            val scrolled = gridState.scrollBy(delta)
            if (abs(scrolled) > 0.5f) {
                val hitId = findPhotoIdAtPointer(gridState, dragPointerPos)
                val hitIdx = hitId?.let { latestIndexById[it] }
                if (hitIdx != null) updateDragToIndex(hitIdx)
            }
        }
    }

    val edgeZonePx = with(density) { 68.dp.toPx() }
    val maxAutoScrollSpeed = with(density) { 520.dp.toPx() }

    Scaffold(
        modifier = Modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        topBar = {
            TopAppBar(
                title = {
                    if (access != LibraryAccess.None && albums.isNotEmpty()) {
                        Surface(
                            onClick = { showAlbumSheet = true },
                            shape = CircleShape,
                            color = MaterialTheme.colorScheme.surfaceContainerHigh,
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .semantics {
                                    contentDescription = context.getString(R.string.album_switch_description)
                                },
                        ) {
                            Row(
                                modifier = Modifier.padding(start = 16.dp, end = 10.dp, top = 8.dp, bottom = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(2.dp),
                            ) {
                                Text(
                                    text = activeAlbum?.displayName ?: allPhotosLabel,
                                    style = MaterialTheme.typography.titleMedium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f, fill = false),
                                )
                                Icon(
                                    painterResource(R.drawable.ic_expand_more),
                                    contentDescription = null,
                                    modifier = Modifier.size(20.dp),
                                )
                            }
                        }
                    } else {
                        Text(
                            if (chosen.isEmpty()) stringResource(R.string.album_title)
                            else stringResource(R.string.album_selected, chosen.size),
                        )
                    }
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(painterResource(R.drawable.ic_back), contentDescription = stringResource(R.string.back))
                    }
                },
                actions = {
                    TextButton(
                        onClick = {
                            val byId = catalog?.byId ?: return@TextButton
                            onConfirm(chosen.mapNotNull { byId[it]?.uri })
                        },
                        enabled = chosen.isNotEmpty(),
                    ) {
                        Text(
                            if (chosen.isEmpty()) stringResource(R.string.album_add)
                            else stringResource(R.string.album_add_count, chosen.size),
                        )
                    }
                },
                scrollBehavior = scrollBehavior,
            )
        },
        snackbarHost = { SnackbarHost(snackbarHostState) },
    ) { insets ->
        Column(Modifier.padding(insets).fillMaxSize()) {
            if (access == LibraryAccess.None) {
                AlbumPermissionRequest(
                    denied = denied,
                    onGrant = requestAccess,
                    onOpenSettings = openSettings,
                    onUseSystemPicker = onUseSystemPicker,
                )
                return@Column
            }
            val showNotices = access == LibraryAccess.Partial || !locationGranted
            val accessNotices: @Composable () -> Unit = {
                if (access == LibraryAccess.Partial) {
                    AccessNotice(stringResource(R.string.album_partial), stringResource(R.string.album_partial_action), requestAccess)
                }
                if (!locationGranted) {
                    AccessNotice(
                        stringResource(R.string.album_location_missing),
                        stringResource(R.string.album_location_action),
                        if (requested) openSettings else requestAccess,
                    )
                }
            }
            when {
                grid == null -> Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        CircularProgressIndicator()
                        Text(stringResource(R.string.album_loading), modifier = Modifier.padding(top = 12.dp))
                    }
                }
                dayGroups.isEmpty() -> Column(
                    Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    accessNotices()
                    Text(
                        stringResource(if (albums.isEmpty()) R.string.album_empty else R.string.album_folder_empty),
                        modifier = Modifier.padding(24.dp),
                        textAlign = TextAlign.Center,
                    )
                }
                else -> {
                    // Compact status & slide-select discoverability bar.
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .padding(start = 16.dp, end = 8.dp, top = 2.dp, bottom = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = if (chosen.isEmpty()) {
                                stringResource(R.string.album_drag_select_hint)
                            } else {
                                stringResource(R.string.album_selected, chosen.size)
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.weight(1f),
                        )
                        if (chosen.isNotEmpty()) {
                            TextButton(
                                onClick = { selected = emptyList() },
                                modifier = Modifier.heightIn(min = 48.dp),
                            ) {
                                Text(stringResource(R.string.photo_deselect_all))
                            }
                        }
                    }

                    LazyVerticalGrid(
                        state = gridState,
                        columns = GridCells.Adaptive(minSize = 88.dp),
                        contentPadding = PaddingValues(bottom = 16.dp),
                        horizontalArrangement = Arrangement.spacedBy(2.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                            .pointerInput(gridState, edgeZonePx) {
                                detectDragGesturesAfterLongPress(
                                    onDragStart = { startOffset ->
                                        val hitId = findPhotoIdAtPointer(gridState, startOffset, allowNearest = false) ?: return@detectDragGesturesAfterLongPress
                                        val anchorIdx = latestIndexById[hitId] ?: return@detectDragGesturesAfterLongPress
                                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                        val snapshot = latestChosen
                                        val shouldSelect = hitId !in snapshot
                                        dragInitialSelection = snapshot
                                        dragAnchorIndex = anchorIdx
                                        dragLastIndex = -1
                                        dragSelectMode = shouldSelect
                                        dragPointerPos = startOffset
                                        autoScrollSpeedPxPerSec = 0f
                                        dragActive = true
                                        updateDragToIndex(anchorIdx)
                                    },
                                    onDrag = { change, _ ->
                                        if (!dragActive) return@detectDragGesturesAfterLongPress
                                        change.consume()
                                        val pos = change.position
                                        dragPointerPos = pos
                                        val viewportHeight = gridState.layoutInfo.viewportSize.height.toFloat()
                                        autoScrollSpeedPxPerSec = when {
                                            viewportHeight <= 0f -> 0f
                                            pos.y < edgeZonePx -> {
                                                val factor = ((edgeZonePx - pos.y) / edgeZonePx).coerceIn(0f, 1f)
                                                -maxAutoScrollSpeed * factor
                                            }
                                            pos.y > viewportHeight - edgeZonePx -> {
                                                val factor = ((pos.y - (viewportHeight - edgeZonePx)) / edgeZonePx).coerceIn(0f, 1f)
                                                maxAutoScrollSpeed * factor
                                            }
                                            else -> 0f
                                        }
                                        val hitId = findPhotoIdAtPointer(gridState, pos)
                                        val hitIdx = hitId?.let { latestIndexById[it] }
                                        if (hitIdx != null) updateDragToIndex(hitIdx)
                                    },
                                    onDragEnd = {
                                        dragActive = false
                                        lastDragEndUptimeMs = SystemClock.uptimeMillis()
                                        autoScrollSpeedPxPerSec = 0f
                                        dragAnchorIndex = -1
                                        dragLastIndex = -1
                                    },
                                    onDragCancel = {
                                        dragActive = false
                                        lastDragEndUptimeMs = SystemClock.uptimeMillis()
                                        autoScrollSpeedPxPerSec = 0f
                                        dragAnchorIndex = -1
                                        dragLastIndex = -1
                                    },
                                )
                            },
                    ) {
                        if (showNotices) {
                            item(key = "access", span = { GridItemSpan(maxLineSpan) }) {
                                Column { accessNotices() }
                            }
                        }
                        dayGroups.forEachIndexed { groupIndex, group ->
                            item(
                                key = "day-${group.date?.toString() ?: "unknown"}",
                                span = { GridItemSpan(maxLineSpan) },
                                contentType = "gallery_day_header",
                            ) {
                                val dayAllSelected = chosenOrderMap.isNotEmpty() && group.images.all { it.id in chosenOrderMap }
                                GalleryDayHeader(
                                    title = group.date?.let { dates.galleryHeading(it, today) }
                                        ?: stringResource(R.string.album_date_unknown),
                                    count = group.images.size,
                                    allSelected = dayAllSelected,
                                    topPadding = if (groupIndex == 0) 6.dp else 18.dp,
                                    onToggleAll = {
                                        val dayIds = group.images.map { it.id }
                                        if (dayAllSelected) {
                                            val removeSet = dayIds.toHashSet()
                                            selected = chosen.filterNot { it in removeSet }
                                        } else {
                                            val res = applyDragSelectionRange(
                                                orderedIds = dayIds,
                                                initialSelection = chosen,
                                                anchorIndex = 0,
                                                currentIndex = dayIds.lastIndex,
                                                selectMode = true,
                                            )
                                            selected = res.selectedIds
                                        }
                                    },
                                )
                            }
                            items(
                                items = group.images,
                                key = { it.id },
                                contentType = { "gallery_photo_tile" },
                            ) { image ->
                                val orderNumber = chosenOrderMap[image.id]
                                AlbumCell(
                                    image = image,
                                    selectionOrder = orderNumber,
                                    dates = dates,
                                    onToggle = {
                                        if (dragActive || SystemClock.uptimeMillis() - lastDragEndUptimeMs < 120L) {
                                            return@AlbumCell
                                        }
                                        selected = if (orderNumber != null) {
                                            chosen - image.id
                                        } else {
                                            chosen + image.id
                                        }
                                    },
                                )
                            }
                        }
                    }
                }
            }
            TextButton(
                onClick = onUseSystemPicker,
                modifier = Modifier.padding(horizontal = 8.dp),
            ) { Text(stringResource(R.string.album_use_system_picker)) }
        }
    }

    if (showAlbumSheet && albums.isNotEmpty()) {
        ModalBottomSheet(
            onDismissRequest = { showAlbumSheet = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        ) {
            AlbumFolderSheetContent(
                albums = albums,
                activeAlbumKey = effectiveAlbumKey,
                onSelectAlbum = { album ->
                    activeAlbumKey = album.key
                    showAlbumSheet = false
                    scope.launch { gridState.scrollToItem(0) }
                },
            )
        }
    }
}

/**
 * Finds the photo ID (Long key) directly under [pointer], falling back to the nearest photo tile
 * when the pointer sweeps across inter-tile gaps or day headers so cross-day drag-select stays fluid.
 */
private fun findPhotoIdAtPointer(gridState: LazyGridState, pointer: Offset, allowNearest: Boolean = true): Long? {
    val photoItems = gridState.layoutInfo.visibleItemsInfo.filter { it.key is Long }
    if (photoItems.isEmpty()) return null
    val exact = photoItems.firstOrNull { item ->
        val left = item.offset.x.toFloat()
        val top = item.offset.y.toFloat()
        val right = left + item.size.width
        val bottom = top + item.size.height
        pointer.x in left..right && pointer.y in top..bottom
    }
    if (exact != null) return exact.key as Long
    if (!allowNearest) return null

    // Nearest tile by clamped box distance when sliding across a 2dp gap or a day section header.
    val nearest = photoItems.minByOrNull { item ->
        val left = item.offset.x.toFloat()
        val top = item.offset.y.toFloat()
        val right = left + item.size.width
        val bottom = top + item.size.height
        val dx = when {
            pointer.x < left -> left - pointer.x
            pointer.x > right -> pointer.x - right
            else -> 0f
        }
        val dy = when {
            pointer.y < top -> top - pointer.y
            pointer.y > bottom -> pointer.y - bottom
            else -> 0f
        }
        dx * dx + dy * dy
    }
    return nearest?.key as? Long
}

@Composable
private fun GalleryDayHeader(
    title: String,
    count: Int,
    allSelected: Boolean,
    topPadding: Dp,
    onToggleAll: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 16.dp, end = 8.dp, top = topPadding, bottom = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        FlowRow(
            modifier = Modifier.weight(1f),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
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
                modifier = Modifier.align(Alignment.CenterVertically),
            )
        }
        TextButton(
            onClick = onToggleAll,
            modifier = Modifier.heightIn(min = 48.dp),
        ) {
            Text(
                text = stringResource(if (allSelected) R.string.album_day_selected_all else R.string.album_day_select_all),
                style = MaterialTheme.typography.labelLarge,
            )
        }
    }
}

@Composable
private fun AlbumFolderSheetContent(
    albums: List<LibraryAlbum>,
    activeAlbumKey: String,
    onSelectAlbum: (LibraryAlbum) -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(bottom = 20.dp),
    ) {
        Text(
            text = stringResource(R.string.album_choose_sheet_title),
            style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.SemiBold),
            modifier = Modifier.padding(horizontal = 20.dp, vertical = 12.dp),
        )
        HorizontalDivider()
        LazyColumn(
            modifier = Modifier.fillMaxWidth().heightIn(max = 460.dp),
            contentPadding = PaddingValues(vertical = 8.dp),
        ) {
            items(albums, key = { it.key }) { album ->
                val isCurrent = album.key == activeAlbumKey
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 64.dp)
                        .clickable(role = Role.RadioButton) { onSelectAlbum(album) }
                        .padding(horizontal = 20.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    val cover = album.coverImage
                    if (cover != null) {
                        LibraryThumb(
                            image = cover,
                            modifier = Modifier.size(56.dp),
                            shape = MaterialTheme.shapes.small,
                        )
                    } else {
                        Surface(
                            color = MaterialTheme.colorScheme.surfaceVariant,
                            shape = MaterialTheme.shapes.small,
                            modifier = Modifier.size(56.dp),
                        ) {}
                    }
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        Text(
                            text = album.displayName,
                            style = MaterialTheme.typography.bodyLarge.copy(
                                fontWeight = if (isCurrent) FontWeight.SemiBold else FontWeight.Normal,
                            ),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = pluralStringResource(R.plurals.photo_day_count, album.count, album.count),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    if (isCurrent) {
                        Icon(
                            painterResource(R.drawable.ic_check),
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                        )
                    }
                }
            }
        }
    }
}

@Composable
internal fun AlbumPermissionRequest(
    denied: Boolean,
    onGrant: () -> Unit,
    onOpenSettings: () -> Unit,
    onUseSystemPicker: () -> Unit,
) {
    JournalEmptyState(
        icon = R.drawable.ic_photo,
        title = R.string.album_permission_title,
        description = stringResource(R.string.album_permission_description),
        hasFloatingButton = false,
    ) {
        if (denied) {
            Text(
                stringResource(R.string.album_permission_denied),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.error,
                textAlign = TextAlign.Center,
            )
        }
        Button(onClick = onGrant, modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.album_permission_grant), textAlign = TextAlign.Center)
        }
        OutlinedButton(onClick = onOpenSettings, modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.album_permission_settings), textAlign = TextAlign.Center)
        }
        TextButton(onClick = onUseSystemPicker) {
            Text(stringResource(R.string.album_use_system_picker), textAlign = TextAlign.Center)
        }
    }
}

@Composable
private fun AccessNotice(message: String, action: String, onAction: () -> Unit) {
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer),
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
    ) {
        FlowRow(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            itemVerticalAlignment = Alignment.CenterVertically,
        ) {
            Text(message, style = MaterialTheme.typography.bodyMedium)
            TextButton(onClick = onAction) { Text(action) }
        }
    }
}

@Composable
private fun AlbumCell(
    image: LibraryImage,
    dates: JournalDates,
    selectionOrder: Int?,
    onToggle: () -> Unit,
) {
    val isSelected = selectionOrder != null
    val description = image.takenAtMillis?.let {
        stringResource(
            R.string.album_photo_description,
            dates.dateTime(Instant.ofEpochMilli(it).atZone(ZoneId.systemDefault()).toLocalDateTime()),
        )
    } ?: stringResource(R.string.album_photo_date_unknown)
    val inset by animateDpAsState(targetValue = if (isSelected) 7.dp else 0.dp, label = "picker tile inset")
    val corner by animateDpAsState(targetValue = if (isSelected) 12.dp else 0.dp, label = "picker tile corner")
    val imageShape: Shape = if (corner > 0.dp) RoundedCornerShape(corner) else RectangleShape

    Box(
        Modifier
            .aspectRatio(1f)
            .background(
                if (isSelected) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f)
                else MaterialTheme.colorScheme.surfaceContainerLow,
            )
            .toggleable(value = isSelected, role = Role.Checkbox, onValueChange = { onToggle() })
            .semantics { contentDescription = description },
    ) {
        LibraryThumb(
            image = image,
            modifier = Modifier.fillMaxSize().padding(inset),
            shape = imageShape,
        )
        Box(
            Modifier
                .align(Alignment.TopEnd)
                .padding(6.dp)
                .size(24.dp)
                .clip(CircleShape)
                .background(
                    if (isSelected) MaterialTheme.colorScheme.primary
                    else Color.Black.copy(alpha = 0.28f),
                )
                .border(
                    width = 1.5.dp,
                    color = if (isSelected) MaterialTheme.colorScheme.primary else Color.White,
                    shape = CircleShape,
                ),
            contentAlignment = Alignment.Center,
        ) {
            if (selectionOrder != null) {
                Text(
                    text = selectionOrder.toString(),
                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                    color = MaterialTheme.colorScheme.onPrimary,
                    maxLines = 1,
                )
            }
        }
    }
}

@Composable
private fun LibraryThumb(
    image: LibraryImage,
    modifier: Modifier,
    shape: Shape,
) {
    val context = LocalContext.current
    val thumbnail by produceState(initialValue = thumbnailCache.get(image.id)?.asImageBitmap(), image.id) {
        if (value == null) value = loadLibraryThumbnail(context, image)
    }
    Box(modifier.clip(shape)) {
        val bitmap = thumbnail
        if (bitmap != null) {
            Image(bitmap, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
        } else {
            Surface(color = MaterialTheme.colorScheme.surfaceVariant, modifier = Modifier.fillMaxSize()) {}
        }
    }
}

private val thumbnailCache = object : LruCache<Long, Bitmap>(32 * 1024 * 1024) {
    override fun sizeOf(key: Long, value: Bitmap): Int = value.allocationByteCount
}

private val libraryThumbSemaphore = Semaphore(6)

private suspend fun loadLibraryThumbnail(context: android.content.Context, image: LibraryImage): ImageBitmap? =
    withContext(Dispatchers.IO) {
        libraryThumbSemaphore.withPermit {
            thumbnailCache.get(image.id)?.let { return@withPermit it.asImageBitmap() }
            try {
                context.contentResolver.loadThumbnail(image.uri, Size(192, 192), null)
                    .also { thumbnailCache.put(image.id, it) }
                    .asImageBitmap()
            } catch (_: IOException) {
                null
            } catch (_: RuntimeException) {
                null
            }
        }
    }
