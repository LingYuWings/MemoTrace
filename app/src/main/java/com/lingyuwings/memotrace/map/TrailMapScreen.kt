package com.lingyuwings.memotrace.map

import android.graphics.BitmapFactory
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.clickable
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.lingyuwings.memotrace.R
import com.lingyuwings.memotrace.photo.TripPhoto
import com.lingyuwings.memotrace.photo.photoThumbnailFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun TrailMapScreen(
    photos: List<TripPhoto>,
    groups: List<PhotoPlaceGroup>,
    onlineMapEnabled: Boolean,
    apiKey: String,
    onOpenSettings: () -> Unit,
    modifier: Modifier = Modifier,
    mapProvider: MapProvider = MapProvider.Amap,
    session: TrailRouteSession = rememberTrailRouteSession(photos, onlineMapEnabled, apiKey, mapProvider),
    focusGroupKey: String? = null,
    onFocusConsumed: () -> Unit = {},
    onOpenGroup: ((PhotoPlaceGroup) -> Unit)? = null,
    onEditPhoto: ((TripPhoto) -> Unit)? = null,
    onOpenTimeline: (() -> Unit)? = null,
) {
    val photosById = remember(photos) { photos.associateBy { it.id } }
    val photoNumbers = remember(photos) { photos.mapIndexed { index, photo -> photo.id to index + 1 }.toMap() }
    var listVisible by rememberSaveable { mutableStateOf(false) }
    var queryVisible by rememberSaveable { mutableStateOf(false) }
    var previewRoute by remember { mutableStateOf<PreviewRoute?>(null) }
    var editing by remember { mutableStateOf<PhotoSegment?>(null) }
    var markerPhotos by remember { mutableStateOf(emptyList<Long>()) }
    var mapState by remember(mapProvider, onlineMapEnabled, apiKey, session.online) { mutableStateOf(MapLoadState.Loading) }
    var mapAttempt by remember { mutableIntStateOf(0) }
    val hasLocations = groups.isNotEmpty()
    val useAmap = hasLocations && onlineMapEnabled && mapProvider.isImplemented && apiKey.isNotBlank() && session.online
    val handleGroupClick: (PhotoPlaceGroup) -> Unit = { group ->
        if (onOpenGroup != null) {
            onOpenGroup(group)
        } else {
            markerPhotos = group.photos.map { it.id }
        }
    }

    Column(modifier.fillMaxSize()) {
        if (hasLocations) {
            val activePreview = previewRoute
            if (activePreview != null && useAmap) {
                val summaryBits = buildList {
                    add(activePreview.title)
                    if (activePreview.option.summary.isNotBlank()) add(activePreview.option.summary)
                    if (activePreview.option.durationSeconds > 0) add(formatRouteDuration(activePreview.option.durationSeconds))
                }.joinToString(" · ")
                Surface(color = MaterialTheme.colorScheme.secondaryContainer) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 4.dp, bottom = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = stringResource(R.string.route_query_previewing, summaryBits),
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.weight(1f),
                        )
                        TextButton(onClick = { previewRoute = null }) {
                            Text(stringResource(R.string.route_query_clear_preview))
                        }
                    }
                }
            }
            if (!useAmap) {
                val bannerText = when {
                    !onlineMapEnabled -> R.string.osm_banner_disabled
                    !session.online -> R.string.osm_banner_offline
                    mapProvider == MapProvider.Esri -> R.string.osm_banner_esri
                    mapProvider == MapProvider.OpenStreetMap -> R.string.osm_banner_osm
                    mapProvider == MapProvider.Google -> R.string.osm_banner_google_placeholder
                    else -> R.string.osm_banner_no_key
                }
                MapNoticeStrip(
                    message = bannerText,
                    action = R.string.amap_open_settings,
                    onAction = onOpenSettings,
                )
            }
            Box(Modifier.weight(1f).fillMaxWidth()) {
                if (useAmap) {
                    key(apiKey, mapAttempt) {
                        AmapTrailView(
                            apiKey = apiKey.trim(),
                            groups = groups,
                            session = session,
                            onGroupClick = handleGroupClick,
                            onSegmentClick = { editing = it },
                            onLoadState = { mapState = it },
                            previewLines = previewRoute?.option?.lines,
                            focusGroupKey = focusGroupKey,
                            onFocusConsumed = onFocusConsumed,
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                } else {
                    OsmTrailView(
                        groups = groups,
                        session = session,
                        onlineTilesEnabled = onlineMapEnabled && session.online,
                        tileSource = mapProvider.effectiveFreeTileSource(),
                        onGroupClick = handleGroupClick,
                        onSegmentClick = { editing = it },
                        focusGroupKey = focusGroupKey,
                        onFocusConsumed = onFocusConsumed,
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            }
            if (useAmap) {
                when (mapState) {
                    MapLoadState.Loading -> {
                        LinearProgressIndicator(Modifier.fillMaxWidth())
                        Text(
                            stringResource(R.string.amap_loading_map),
                            Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                    MapLoadState.Failed -> MapMessage(
                        R.string.amap_failed_map,
                        R.string.amap_retry_map,
                        { mapAttempt++ },
                        onOpenTimeline,
                    )
                    MapLoadState.Ready -> Unit
                }
            }
            MapLegend()
            ExcludedPhotos(session.trail.excludedCount, Modifier.padding(horizontal = 16.dp, vertical = 4.dp))
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (groups.size >= 2) {
                    Button(
                        onClick = { queryVisible = true },
                        modifier = Modifier.weight(1f),
                    ) {
                        Text(stringResource(R.string.route_query_button))
                    }
                }
                androidx.compose.material3.OutlinedButton(
                    onClick = { listVisible = true },
                    modifier = Modifier.weight(1f),
                ) {
                    Text(stringResource(R.string.amap_segments))
                }
            }
        } else {
            SegmentList(
                session = session,
                photos = photosById,
                numbers = photoNumbers,
                onEdit = { editing = it },
                modifier = Modifier.fillMaxSize(),
                header = {
                    MapMessage(
                        R.string.amap_empty_points,
                        onOpenTimeline = onOpenTimeline,
                    )
                },
            )
        }
    }
    if (queryVisible && hasLocations) {
        ModalBottomSheet(
            onDismissRequest = { queryVisible = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        ) {
            RouteQuerySheetContent(
                groups = groups,
                session = session,
                onlineMapEnabled = onlineMapEnabled,
                mapProvider = mapProvider,
                apiKey = apiKey,
                onOpenSettings = onOpenSettings,
                onPreviewRoute = { previewRoute = it },
                onDismiss = { queryVisible = false },
            )
        }
    }
    if (listVisible && hasLocations && editing == null) {
        ModalBottomSheet(
            onDismissRequest = { listVisible = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        ) {
            SegmentList(
                session,
                photosById,
                photoNumbers,
                onEdit = { editing = it },
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
    editing?.takeIf { it in session.trail.segments }?.let { segment ->
        SegmentEditor(
            segment, session, photosById, photoNumbers,
            onDismiss = { editing = null },
        )
    }
    val selectedPhotos = markerPhotos.mapNotNull(photosById::get)
    if (selectedPhotos.isNotEmpty()) {
        MarkerPhotoSheet(
            selectedPhotos,
            onDismiss = { markerPhotos = emptyList() },
            onEditPhoto = onEditPhoto?.let { edit ->
                { photo ->
                    markerPhotos = emptyList()
                    edit(photo)
                }
            },
        )
    }
}

@Composable
fun RouteSegmentsScreen(
    photos: List<TripPhoto>,
    onlineMapEnabled: Boolean,
    apiKey: String,
    onOpenSettings: () -> Unit,
    modifier: Modifier = Modifier,
    mapProvider: MapProvider = MapProvider.Amap,
    session: TrailRouteSession = rememberTrailRouteSession(photos, onlineMapEnabled, apiKey, mapProvider),
) {
    val photosById = remember(photos) { photos.associateBy { it.id } }
    val numbers = remember(photos) { photos.mapIndexed { index, photo -> photo.id to index + 1 }.toMap() }
    var editing by remember { mutableStateOf<PhotoSegment?>(null) }
    SegmentList(
        session,
        photosById,
        numbers,
        onEdit = { editing = it },
        modifier = modifier.fillMaxSize(),
        header = {
            if (!onlineMapEnabled) {
                MapMessage(R.string.amap_disabled_map, R.string.amap_open_settings, onOpenSettings)
            } else if (mapProvider == MapProvider.Google) {
                GoogleTrailPlaceholder(keyConfigured = apiKey.isNotBlank(), onOpenSettings = onOpenSettings)
            } else if (mapProvider.freeTileSource != null) {
                MapMessage(R.string.free_map_segments_notice, R.string.amap_open_settings, onOpenSettings)
            } else if (apiKey.isBlank()) {
                MapMessage(R.string.amap_no_key_map, R.string.amap_open_settings, onOpenSettings)
            }
        },
    )
    editing?.takeIf { it in session.trail.segments }?.let {
        SegmentEditor(it, session, photosById, numbers, onDismiss = { editing = null })
    }
}

@Composable
private fun SegmentList(
    session: TrailRouteSession,
    photos: Map<Long, TripPhoto>,
    numbers: Map<Long, Int>,
    onEdit: (PhotoSegment) -> Unit,
    modifier: Modifier = Modifier,
    header: @Composable () -> Unit = {},
) {
    LazyColumn(modifier) {
        item {
            header()
            Text(
                stringResource(R.string.amap_segments),
                Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 8.dp),
                style = MaterialTheme.typography.titleLarge,
            )
            ExcludedPhotos(session.trail.excludedCount, Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
            if (session.trail.segments.isEmpty()) {
                Text(
                    stringResource(R.string.amap_empty_segments),
                    Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
        }
        itemsIndexed(session.trail.segments, key = { _, item -> item.identity }) { index, segment ->
            val mode = session.mode(segment)
            val status = session.status(segment)
            val errorCode = session.errorCode(segment)
            val planned = session.option(segment)
            ListItem(
                headlineContent = { Text(stringResource(R.string.amap_segment_number, index + 1)) },
                supportingContent = {
                    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Text(SegmentLabel(segment, photos, numbers))
                        Text(segmentDetails(segment, mode, status, errorCode))
                        if (planned != null) {
                            val planSummary = buildList {
                                if (planned.summary.isNotBlank()) add(planned.summary)
                                if (planned.durationSeconds > 0) add(formatRouteDuration(planned.durationSeconds))
                                if (planned.distanceMeters > 0) add(formatRouteDistance(planned.distanceMeters))
                                planned.costYuan?.let { add(stringResource(R.string.route_query_cost, it)) }
                            }.joinToString(" · ")
                            if (planSummary.isNotBlank()) {
                                Text(
                                    text = planSummary,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.primary,
                                )
                            }
                        }
                        if (status == RouteStatus.Planning) LinearProgressIndicator(Modifier.fillMaxWidth())
                    }
                },
                modifier = Modifier.clickable(
                    role = Role.Button,
                    onClick = { onEdit(segment) },
                ),
            )
            HorizontalDivider(Modifier.padding(horizontal = 16.dp))
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SegmentEditor(
    segment: PhotoSegment,
    session: TrailRouteSession,
    photos: Map<Long, TripPhoto>,
    numbers: Map<Long, Int>,
    onDismiss: () -> Unit,
) {
    val saved = session.mode(segment)
    val status = session.status(segment)
    val errorCode = session.errorCode(segment)
    var selected by rememberSaveable(segment.identity) { mutableStateOf(saved?.name) }
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    ) {
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(start = 20.dp, end = 20.dp, bottom = 20.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(stringResource(R.string.amap_choose_mode), style = MaterialTheme.typography.headlineSmall)
            Text(SegmentLabel(segment, photos, numbers), style = MaterialTheme.typography.bodyMedium)
            Text(segmentDetails(segment, saved, status, errorCode), style = MaterialTheme.typography.bodyMedium)
            val plannedOptions = session.options(segment)
            val activeOptionIndex = session.selectedOptionIndex(segment)
            if (plannedOptions.isNotEmpty()) {
                if (plannedOptions.size > 1) {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        plannedOptions.forEachIndexed { idx, opt ->
                            val chipText = buildList {
                                add(stringResource(R.string.route_query_plan_index, idx + 1))
                                if (opt.durationSeconds > 0) add(formatRouteDuration(opt.durationSeconds))
                            }.joinToString(" ")
                            androidx.compose.material3.FilterChip(
                                selected = idx == activeOptionIndex,
                                onClick = { session.selectOption(segment, idx) },
                                label = { Text(chipText) },
                            )
                        }
                    }
                }
                val currentOption = plannedOptions[activeOptionIndex.coerceIn(0, plannedOptions.lastIndex)]
                if (currentOption.summary.isNotBlank() || currentOption.steps.isNotEmpty()) {
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                        shape = MaterialTheme.shapes.medium,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            val headerBits = buildList {
                                if (currentOption.summary.isNotBlank()) add(currentOption.summary)
                                if (currentOption.durationSeconds > 0) add(formatRouteDuration(currentOption.durationSeconds))
                                if (currentOption.distanceMeters > 0) add(formatRouteDistance(currentOption.distanceMeters))
                                currentOption.costYuan?.let { add(stringResource(R.string.route_query_cost, it)) }
                            }.joinToString(" · ")
                            if (headerBits.isNotBlank()) {
                                Text(headerBits, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                            }
                            currentOption.steps.forEach { step ->
                                Text("• $step", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }
            }
            if (status == RouteStatus.Planning) LinearProgressIndicator(Modifier.fillMaxWidth())
            Column(Modifier.selectableGroup()) {
                RouteMode.entries.forEach { mode ->
                    Row(
                        Modifier.fillMaxWidth().heightIn(min = 48.dp).selectable(
                            selected = selected == mode.name,
                            role = Role.RadioButton,
                            onClick = { selected = mode.name },
                        ).padding(horizontal = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        RadioButton(selected == mode.name, onClick = null)
                        Text(stringResource(mode.label))
                    }
                }
            }
            Button(
                onClick = {
                    RouteMode.entries.firstOrNull { it.name == selected }?.let { session.save(segment, it) }
                    onDismiss()
                },
                enabled = selected != null && selected != saved?.name,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(stringResource(R.string.amap_save_mode))
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(onClick = onDismiss) {
                    Text(stringResource(if (saved == null) R.string.amap_skip_mode else R.string.cancel))
                }
                if (saved != null) {
                    TextButton(onClick = {
                        session.save(segment, null)
                        onDismiss()
                    }) {
                        Text(stringResource(R.string.amap_clear_mode))
                    }
                    if (status in listOf(
                            RouteStatus.Saved,
                            RouteStatus.Failed,
                            RouteStatus.NoRoute,
                            RouteStatus.Reference,
                            RouteStatus.Authentication,
                            RouteStatus.QuotaExceeded,
                            RouteStatus.OverRange,
                        )
                    ) {
                        TextButton(onClick = {
                            session.plan(segment)
                            onDismiss()
                        }) {
                            Text(stringResource(R.string.amap_replan))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun segmentDetails(
    segment: PhotoSegment,
    mode: RouteMode?,
    status: RouteStatus?,
    errorCode: Int? = null,
): String {
    val distance = if (segment.distanceMeters < 1_000) {
        stringResource(R.string.amap_meters, segment.distanceMeters)
    } else {
        stringResource(R.string.amap_kilometers, segment.distanceMeters / 1_000)
    }
    val statusLabel = status?.label ?: if (segment.isNearby) R.string.amap_unselected_near else R.string.amap_unselected_far
    val statusText = if (errorCode != null && status != null) {
        stringResource(R.string.amap_route_with_code, stringResource(statusLabel), errorCode)
    } else {
        stringResource(statusLabel)
    }
    val modeName = mode?.let { stringResource(it.label) }
    return listOfNotNull(distance, modeName, statusText).joinToString(" · ")
}

@Composable
private fun SegmentLabel(segment: PhotoSegment, photos: Map<Long, TripPhoto>, numbers: Map<Long, Int>): String {
    val start = photos[segment.fromId]?.capturedAtText ?: stringResource(R.string.amap_photo_number, numbers[segment.fromId] ?: 1)
    val end = photos[segment.toId]?.capturedAtText ?: stringResource(R.string.amap_photo_number, numbers[segment.toId] ?: 1)
    return stringResource(R.string.amap_endpoints, start, end)
}

@Composable
private fun ExcludedPhotos(count: Int, modifier: Modifier) {
    if (count > 0) {
        Text(
            pluralStringResource(R.plurals.amap_excluded_photos, count, count),
            modifier,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun MapNoticeStrip(message: Int, action: Int, onAction: () -> Unit) {
    Surface(color = MaterialTheme.colorScheme.surfaceContainer) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 4.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                stringResource(message),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f),
            )
            TextButton(onClick = onAction) {
                Text(stringResource(action))
            }
        }
    }
}

@Composable
private fun MapMessage(
    message: Int,
    action: Int? = null,
    onAction: (() -> Unit)? = null,
    onOpenTimeline: (() -> Unit)? = null,
) {
    Surface(color = MaterialTheme.colorScheme.surfaceContainer) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp)) {
            Text(stringResource(message), style = MaterialTheme.typography.bodyMedium)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (action != null && onAction != null) {
                    TextButton(onClick = onAction) { Text(stringResource(action)) }
                }
                if (onOpenTimeline != null) {
                    TextButton(onClick = onOpenTimeline) { Text(stringResource(R.string.amap_open_timeline)) }
                }
            }
        }
    }
}

@Composable
private fun MapLegend() {
    FlowRow(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        for ((style, label) in listOf(
            TrailLineStyle.Nearby to R.string.amap_unselected_near,
            TrailLineStyle.Distant to R.string.amap_unselected_far,
            TrailLineStyle.Reference to R.string.amap_route_reference,
        )) {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                Canvas(Modifier.width(22.dp).height(8.dp)) {
                    val intervals = when (style) {
                        TrailLineStyle.Nearby -> floatArrayOf(6.dp.toPx(), 3.dp.toPx())
                        TrailLineStyle.Distant -> floatArrayOf(1.dp.toPx(), 4.dp.toPx())
                        TrailLineStyle.Reference, TrailLineStyle.Preview -> null
                    }
                    drawLine(
                        Color(style.argb),
                        start = center.copy(x = 0f),
                        end = center.copy(x = size.width),
                        strokeWidth = 2.dp.toPx(),
                        cap = if (style == TrailLineStyle.Distant) StrokeCap.Round else StrokeCap.Butt,
                        pathEffect = intervals?.let { PathEffect.dashPathEffect(it) },
                    )
                }
                Text(stringResource(label), style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun MarkerPhotoSheet(
    photos: List<TripPhoto>,
    onDismiss: () -> Unit,
    onEditPhoto: ((TripPhoto) -> Unit)?,
) {
    var page by rememberSaveable(photos.first().id) { mutableIntStateOf(0) }
    val index = page.coerceIn(0, photos.lastIndex)
    val photo = photos[index]
    val context = LocalContext.current
    val thumbnail by produceState<ImageBitmap?>(null, photo.thumbnailFileName) {
        value = null
        value = withContext(Dispatchers.IO) {
            BitmapFactory.decodeFile(photoThumbnailFile(context, photo.thumbnailFileName).absolutePath)?.asImageBitmap()
        }
    }
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    ) {
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(start = 20.dp, end = 20.dp, bottom = 20.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(stringResource(R.string.amap_marker_photo_title), style = MaterialTheme.typography.headlineSmall)
            thumbnail?.let {
                Image(it, stringResource(R.string.amap_photo_number, index + 1), Modifier.fillMaxWidth().heightIn(max = 280.dp))
            }
            Text(photo.capturedAtText ?: stringResource(R.string.amap_photo_time_missing))
            if (photos.size > 1) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(onClick = { page = index - 1 }, enabled = index > 0) {
                        Text(stringResource(R.string.amap_marker_previous))
                    }
                    Text(stringResource(R.string.amap_marker_index, index + 1, photos.size), Modifier.padding(vertical = 14.dp))
                    TextButton(onClick = { page = index + 1 }, enabled = index < photos.lastIndex) {
                        Text(stringResource(R.string.amap_marker_next))
                    }
                }
            }
            if (onEditPhoto != null) {
                Button(onClick = { onEditPhoto(photo) }) { Text(stringResource(R.string.amap_marker_edit)) }
            }
        }
    }
}
