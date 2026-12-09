package com.lingyuwings.memotrace.map

import android.content.Context
import android.graphics.BitmapFactory
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.os.Handler
import android.os.Looper
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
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
    focusGroupKey: String? = null,
    onFocusConsumed: () -> Unit = {},
    onOpenGroup: ((PhotoPlaceGroup) -> Unit)? = null,
    onEditPhoto: ((TripPhoto) -> Unit)? = null,
    onOpenTimeline: (() -> Unit)? = null,
    onShowMessage: (String) -> Unit = {},
) {
    val context = LocalContext.current
    val online = rememberNetworkAvailable()
    val photosById = remember(photos) { photos.associateBy { it.id } }
    val photoNumbers = remember(photos) { photos.mapIndexed { index, photo -> photo.id to index + 1 }.toMap() }
    val trail = remember(photos) {
        buildPhotoTrail(photos.map { TrailPhoto(it.id, it.capturedAtMillis, Wgs84.from(it.latitude, it.longitude)) })
    }
    var markerPhotos by remember { mutableStateOf(emptyList<Long>()) }
    var mapState by remember(mapProvider, onlineMapEnabled, apiKey, online) { mutableStateOf(MapLoadState.Loading) }
    var mapAttempt by remember { mutableIntStateOf(0) }
    var cameraCommand by remember { mutableStateOf<MapCameraCommand?>(null) }
    var cameraCommandNonce by remember { mutableIntStateOf(0) }
    fun sendCameraCommand(action: MapCameraAction) {
        cameraCommandNonce++
        cameraCommand = MapCameraCommand(action, cameraCommandNonce)
    }

    val hasLocations = groups.isNotEmpty()
    val useAmap = hasLocations && onlineMapEnabled && mapProvider == MapProvider.Amap && apiKey.isNotBlank() && online
    val useGoogle = hasLocations && onlineMapEnabled && mapProvider == MapProvider.Google && apiKey.isNotBlank() && online

    val googleTileState by produceState<GoogleTileSessionState>(
        initialValue = GoogleTileSessionState.Idle,
        useGoogle,
        apiKey,
    ) {
        if (useGoogle) {
            value = GoogleTileSessionState.Loading
            value = GoogleTileSessionManager.getOrCreateSession(apiKey)
        } else {
            value = GoogleTileSessionState.Idle
        }
    }
    val activeGoogleSession = (googleTileState as? GoogleTileSessionState.Ready)?.session

    // Cross-group chronological curved segments; falls back to group-to-group order if timestamps are missing.
    val displaySegments = remember(trail.segments, groups) {
        val crossGroup = filterMapDisplaySegments(trail.segments, groups, emptySet())
        if (crossGroup.isNotEmpty() || groups.size < 2) {
            crossGroup
        } else {
            groups.zipWithNext().map { (a, b) ->
                PhotoSegment(
                    fromId = a.coverPhoto.id,
                    from = a.center,
                    toId = b.coverPhoto.id,
                    to = b.center,
                    distanceMeters = distanceBetween(a.center, b.center),
                )
            }
        }
    }

    val defaultGroupFormat = stringResource(R.string.place_group_default_name, 0)
    val playbackLegs = remember(displaySegments, groups, useAmap, defaultGroupFormat) {
        val groupByPhotoId = buildMap {
            groups.forEach { g -> g.photos.forEach { put(it.id, g) } }
        }
        fun groupLabel(photoId: Long): String {
            val g = groupByPhotoId[photoId]
            return g?.customName ?: g?.let { context.getString(R.string.place_group_default_name, it.index) }
                ?: context.getString(R.string.amap_photo_number, photoNumbers[photoId] ?: 1)
        }
        displaySegments.mapNotNull { seg ->
            val pts = if (useAmap) {
                val fromAmap = seg.from.toAmapCoordinate(context)
                val toAmap = seg.to.toAmapCoordinate(context)
                buildCurvedArc(
                    RoutePoint(fromAmap.latitude, fromAmap.longitude),
                    RoutePoint(toAmap.latitude, toAmap.longitude),
                    steps = 36,
                    curvature = 0.14,
                )
            } else {
                buildCurvedArc(
                    RoutePoint(seg.from.latitude, seg.from.longitude),
                    RoutePoint(seg.to.latitude, seg.to.longitude),
                    steps = 36,
                    curvature = 0.14,
                )
            }
            if (pts.size < 2) null else PlaybackLeg(seg, pts, groupLabel(seg.fromId), groupLabel(seg.toId))
        }
    }

    val playbackSchedule = remember(playbackLegs) { buildPlaybackSchedule(playbackLegs) }
    var playbackOpen by remember { mutableStateOf(false) }
    var playbackPlaying by remember { mutableStateOf(false) }
    var playbackSpeed by remember { mutableFloatStateOf(1f) }
    var playbackElapsedMs by remember { mutableLongStateOf(0L) }
    val playbackTotalMs = playbackSchedule.totalDurationMs

    LaunchedEffect(playbackLegs.map { it.segment.identity }, playbackTotalMs) {
        if (playbackLegs.isEmpty()) {
            playbackOpen = false
            playbackPlaying = false
            playbackElapsedMs = 0L
        } else if (playbackElapsedMs > playbackTotalMs) {
            playbackElapsedMs = 0L
        }
    }

    LaunchedEffect(playbackPlaying, playbackSpeed, playbackTotalMs) {
        if (!playbackPlaying || playbackTotalMs <= 0L) return@LaunchedEffect
        var lastFrameNanos = withFrameNanos { it }
        var elapsedExactMs = playbackElapsedMs.toDouble()
        while (playbackPlaying) {
            val nowNanos = withFrameNanos { it }
            val deltaMs = (((nowNanos - lastFrameNanos) / 1_000_000.0) * playbackSpeed).coerceIn(0.0, 120.0)
            lastFrameNanos = nowNanos
            elapsedExactMs = (elapsedExactMs + deltaMs).coerceAtMost(playbackTotalMs.toDouble())
            val next = elapsedExactMs.toLong().coerceAtMost(playbackTotalMs)
            playbackElapsedMs = next
            if (next >= playbackTotalMs) {
                playbackPlaying = false
            }
        }
    }

    val playbackFrame = remember(playbackOpen, playbackSchedule, playbackElapsedMs) {
        if (playbackOpen && playbackSchedule.entries.isNotEmpty()) {
            samplePlaybackFrame(playbackSchedule, playbackElapsedMs)
        } else {
            null
        }
    }

    val handleGroupClick: (PhotoPlaceGroup) -> Unit = { group ->
        if (onOpenGroup != null) {
            onOpenGroup(group)
        } else {
            markerPhotos = group.photos.map { it.id }
        }
    }

    Column(modifier.fillMaxSize()) {
        if (hasLocations) {
            if (!useAmap) {
                val bannerText = when {
                    !onlineMapEnabled -> R.string.osm_banner_disabled
                    !online -> R.string.osm_banner_offline
                    mapProvider == MapProvider.Google && apiKey.isBlank() -> R.string.google_banner_no_key
                    mapProvider == MapProvider.Google && googleTileState is GoogleTileSessionState.Failed ->
                        R.string.google_banner_tiles_fallback
                    mapProvider == MapProvider.Google -> null
                    mapProvider == MapProvider.Esri -> R.string.osm_banner_esri
                    mapProvider == MapProvider.OpenStreetMap -> R.string.osm_banner_osm
                    else -> R.string.osm_banner_no_key
                }
                if (bannerText != null) {
                    MapNoticeStrip(
                        message = bannerText,
                        action = R.string.amap_open_settings,
                        onAction = onOpenSettings,
                    )
                }
            }
            BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
                val compactDock = maxHeight < 360.dp
                val bottomRightDock: @Composable () -> Unit = {
                    MapBottomRightDock(
                        compact = compactDock,
                        playbackPlaying = playbackPlaying,
                        playbackFinished = playbackFrame?.finished == true,
                        onZoomIn = { sendCameraCommand(MapCameraAction.ZoomIn) },
                        onZoomOut = { sendCameraCommand(MapCameraAction.ZoomOut) },
                        onFitAll = { sendCameraCommand(MapCameraAction.FitAll) },
                        onTogglePlayback = {
                            if (playbackLegs.isEmpty()) {
                                onShowMessage(context.getString(R.string.map_playback_need_two_places))
                            } else if (!playbackOpen) {
                                playbackOpen = true
                                playbackElapsedMs = 0L
                                playbackPlaying = true
                            } else if (playbackFrame?.finished == true) {
                                playbackElapsedMs = 0L
                                playbackPlaying = true
                            } else {
                                playbackPlaying = !playbackPlaying
                            }
                        },
                    )
                }
                if (useAmap) {
                    key(apiKey, mapAttempt) {
                        AmapTrailView(
                            apiKey = apiKey.trim(),
                            groups = groups,
                            segments = displaySegments,
                            onGroupClick = handleGroupClick,
                            onLoadState = { mapState = it },
                            playbackFrame = playbackFrame,
                            cameraCommand = cameraCommand,
                            focusGroupKey = focusGroupKey,
                            onFocusConsumed = onFocusConsumed,
                            bottomEndOverlay = bottomRightDock,
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                } else {
                    OsmTrailView(
                        groups = groups,
                        segments = displaySegments,
                        onlineTilesEnabled = onlineMapEnabled && online,
                        tileSource = mapProvider.effectiveFreeTileSource(),
                        googleTileSession = activeGoogleSession,
                        playbackFrame = playbackFrame,
                        cameraCommand = cameraCommand,
                        onGroupClick = handleGroupClick,
                        focusGroupKey = focusGroupKey,
                        onFocusConsumed = onFocusConsumed,
                        modifier = Modifier.fillMaxSize(),
                    )
                    Box(
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .zIndex(10f),
                    ) {
                        bottomRightDock()
                    }
                }
            }
            if (playbackFrame != null) {
                PlaybackHudBar(
                    frame = playbackFrame,
                    playing = playbackPlaying,
                    speed = playbackSpeed,
                    onTogglePlay = {
                        if (playbackFrame.finished) {
                            playbackElapsedMs = 0L
                            playbackPlaying = true
                        } else {
                            playbackPlaying = !playbackPlaying
                        }
                    },
                    onToggleSpeed = { playbackSpeed = if (playbackSpeed < 1.5f) 2f else 1f },
                    onStop = {
                        playbackPlaying = false
                        playbackOpen = false
                        playbackElapsedMs = 0L
                    },
                )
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
            ExcludedPhotos(trail.excludedCount, Modifier.padding(horizontal = 16.dp, vertical = 6.dp))
        } else {
            MapMessage(
                R.string.amap_empty_points,
                onOpenTimeline = onOpenTimeline,
            )
            ExcludedPhotos(trail.excludedCount, Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
        }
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
private fun rememberNetworkAvailable(): Boolean {
    val context = LocalContext.current.applicationContext
    var online by remember(context) { mutableStateOf(isNetworkCurrentlyAvailable(context)) }
    DisposableEffect(context) {
        val connectivity = context.getSystemService(ConnectivityManager::class.java)
        val main = Handler(Looper.getMainLooper())
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) = refresh()
            override fun onLost(network: Network) = refresh()
            override fun onCapabilitiesChanged(network: Network, capabilities: NetworkCapabilities) = refresh()
            private fun refresh() {
                main.post { online = isNetworkCurrentlyAvailable(context) }
            }
        }
        val registered = try {
            connectivity?.registerDefaultNetworkCallback(callback)
            connectivity != null
        } catch (_: SecurityException) {
            false
        } catch (_: RuntimeException) {
            false
        }
        onDispose {
            if (registered) {
                try {
                    connectivity?.unregisterNetworkCallback(callback)
                } catch (_: IllegalArgumentException) {
                    // Already unregistered.
                }
            }
        }
    }
    return online
}

private fun isNetworkCurrentlyAvailable(context: Context): Boolean = try {
    val connectivity = context.getSystemService(ConnectivityManager::class.java)
    val network = connectivity?.activeNetwork
    val capabilities = connectivity?.getNetworkCapabilities(network)
    capabilities?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true &&
        capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
} catch (_: SecurityException) {
    false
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
private fun MapBottomRightDock(
    compact: Boolean = false,
    playbackPlaying: Boolean,
    playbackFinished: Boolean,
    onZoomIn: () -> Unit,
    onZoomOut: () -> Unit,
    onFitAll: () -> Unit,
    onTogglePlayback: () -> Unit,
) {
    val playIconRes = when {
        playbackPlaying -> R.drawable.ic_pause
        playbackFinished -> R.drawable.ic_replay
        else -> R.drawable.ic_play
    }
    val playLabelRes = when {
        playbackPlaying -> R.string.map_playback_pause
        playbackFinished -> R.string.map_playback_replay
        else -> R.string.map_playback_play
    }
    if (compact) {
        Row(
            modifier = Modifier.padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            MapControlButton(
                text = "+",
                description = stringResource(R.string.map_zoom_in),
                onClick = onZoomIn,
            )
            MapControlButton(
                text = "−",
                description = stringResource(R.string.map_zoom_out),
                onClick = onZoomOut,
            )
            MapControlButton(
                text = stringResource(R.string.map_fit_bounds_short),
                description = stringResource(R.string.map_fit_bounds),
                onClick = onFitAll,
            )
            MapDockActionPill(
                iconRes = playIconRes,
                label = stringResource(playLabelRes),
                highlighted = true,
                onClick = onTogglePlayback,
            )
        }
        return
    }
    Column(
        modifier = Modifier.padding(12.dp),
        horizontalAlignment = Alignment.End,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Surface(
            shape = CircleShape,
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            shadowElevation = 4.dp,
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                val zoomInDesc = stringResource(R.string.map_zoom_in)
                val zoomOutDesc = stringResource(R.string.map_zoom_out)
                Box(
                    modifier = Modifier
                        .widthIn(min = 48.dp)
                        .heightIn(min = 48.dp)
                        .clickable(role = Role.Button, onClick = onZoomIn)
                        .semantics { contentDescription = zoomInDesc },
                    contentAlignment = Alignment.Center,
                ) {
                    Text("+", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                }
                HorizontalDivider(modifier = Modifier.width(24.dp))
                Box(
                    modifier = Modifier
                        .widthIn(min = 48.dp)
                        .heightIn(min = 48.dp)
                        .clickable(role = Role.Button, onClick = onZoomOut)
                        .semantics { contentDescription = zoomOutDesc },
                    contentAlignment = Alignment.Center,
                ) {
                    Text("−", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                }
            }
        }
        MapControlButton(
            text = stringResource(R.string.map_fit_bounds_short),
            description = stringResource(R.string.map_fit_bounds),
            onClick = onFitAll,
        )
        MapDockActionPill(
            iconRes = playIconRes,
            label = stringResource(playLabelRes),
            highlighted = true,
            onClick = onTogglePlayback,
        )
    }
}

@Composable
private fun MapDockActionPill(
    iconRes: Int,
    label: String,
    highlighted: Boolean,
    onClick: () -> Unit,
) {
    Surface(
        onClick = onClick,
        shape = CircleShape,
        color = if (highlighted) {
            MaterialTheme.colorScheme.primaryContainer
        } else {
            MaterialTheme.colorScheme.surfaceContainerHigh
        },
        contentColor = if (highlighted) {
            MaterialTheme.colorScheme.onPrimaryContainer
        } else {
            MaterialTheme.colorScheme.onSurface
        },
        shadowElevation = 4.dp,
        modifier = Modifier.heightIn(min = 48.dp),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(painterResource(iconRes), contentDescription = null)
            Text(label, style = MaterialTheme.typography.labelLarge)
        }
    }
}

@Composable
private fun PlaybackHudBar(
    frame: TrailPlaybackFrame,
    playing: Boolean,
    speed: Float,
    onTogglePlay: () -> Unit,
    onToggleSpeed: () -> Unit,
    onStop: () -> Unit,
) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                IconButton(onClick = onTogglePlay) {
                    val iconRes = when {
                        playing -> R.drawable.ic_pause
                        frame.finished -> R.drawable.ic_replay
                        else -> R.drawable.ic_play
                    }
                    val descRes = when {
                        playing -> R.string.map_playback_pause
                        frame.finished -> R.string.map_playback_replay
                        else -> R.string.map_playback_play
                    }
                    Icon(painterResource(iconRes), contentDescription = stringResource(descRes))
                }
                Text(
                    text = if (frame.finished) {
                        stringResource(R.string.map_playback_finished, frame.totalLegs)
                    } else {
                        stringResource(
                            R.string.map_playback_leg_status,
                            frame.fromLabel,
                            frame.toLabel,
                            frame.currentLegIndex + 1,
                            frame.totalLegs,
                        )
                    },
                    style = MaterialTheme.typography.bodySmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = onToggleSpeed) {
                    Text(
                        stringResource(
                            if (speed < 1.5f) R.string.map_playback_speed_1x else R.string.map_playback_speed_2x,
                        ),
                    )
                }
                IconButton(onClick = onStop) {
                    Icon(
                        painterResource(R.drawable.ic_close),
                        contentDescription = stringResource(R.string.map_playback_stop),
                    )
                }
            }
            LinearProgressIndicator(
                progress = { frame.overallProgress },
                modifier = Modifier.fillMaxWidth(),
            )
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
            Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .navigationBarsPadding()
                .padding(start = 20.dp, end = 20.dp, bottom = 20.dp),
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
