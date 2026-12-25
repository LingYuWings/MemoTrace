package com.lingyuwings.memotrace.map

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.BitmapFactory
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.os.Handler
import android.os.Looper
import androidx.activity.compose.BackHandler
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
import androidx.compose.material3.FilledTonalButton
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
import androidx.compose.ui.platform.LocalConfiguration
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
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.lingyuwings.memotrace.R
import com.lingyuwings.memotrace.photo.TripPhoto
import com.lingyuwings.memotrace.photo.PENDING_THUMBNAIL
import com.lingyuwings.memotrace.photo.photoThumbnailFile
import com.lingyuwings.memotrace.ui.JournalEmptyState
import com.lingyuwings.memotrace.ui.PhotoDateReader
import com.lingyuwings.memotrace.ui.rememberJournalDates
import kotlin.math.roundToLong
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
    tileStyle: MapTileStyle = MapTileStyle.Auto,
    focusGroupKey: String? = null,
    onFocusConsumed: () -> Unit = {},
    onOpenGroup: ((PhotoPlaceGroup) -> Unit)? = null,
    onEditPhoto: ((TripPhoto) -> Unit)? = null,
    onOpenTimeline: (() -> Unit)? = null,
    onShowMessage: (String) -> Unit = {},
) {
    val context = LocalContext.current
    val online = onlineMapEnabled && groups.isNotEmpty() && rememberNetworkAvailable()
    val photosById by remember(photos) { lazy(LazyThreadSafetyMode.NONE) { photos.associateBy { it.id } } }
    val days = remember(groups) {
        val dates = PhotoDateReader()
        groups.asSequence().flatMap { it.photos.asSequence() }
            .filter { it.capturedAtMillis != null }.mapNotNull { dates.read(it.capturedAtText) }
            .distinct().sorted().toList()
    }
    var selectedDay by rememberSaveable { mutableStateOf<String?>(null) }
    val activeDay = remember(days, selectedDay, focusGroupKey) {
        if (focusGroupKey != null || days.size < 2) null else days.firstOrNull { it.toString() == selectedDay }
    }
    LaunchedEffect(focusGroupKey) { if (focusGroupKey != null) selectedDay = null }
    val trail = remember(photos, groups, activeDay) {
        if (groups.isEmpty()) TrailItinerary(emptyList(), emptyList(), photos.size)
        else buildTrailItinerary(photos, groups, activeDay)
    }
    var reducedMotion by remember { mutableStateOf(!ValueAnimator.areAnimatorsEnabled()) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { reducedMotion = !ValueAnimator.areAnimatorsEnabled() }
    var markerPhotos by remember { mutableStateOf(emptyList<Long>()) }
    val settings = remember(context) { context.getSharedPreferences("settings", Context.MODE_PRIVATE) }
    var dismissedNotice by rememberSaveable { mutableIntStateOf(0) }
    var dismissedFreeNoticeProvider by remember {
        mutableStateOf(settings.getString("dismissed_free_map_notice", null))
    }
    var mapState by remember(mapProvider, onlineMapEnabled, apiKey, online) { mutableStateOf(MapLoadState.Loading) }
    var mapAttempt by remember { mutableIntStateOf(0) }
    var cameraCommand by remember { mutableStateOf<MapCameraCommand?>(null) }
    var cameraCommandNonce by remember { mutableIntStateOf(0) }
    fun sendCameraCommand(action: MapCameraAction) {
        cameraCommandNonce++
        cameraCommand = MapCameraCommand(action, cameraCommandNonce)
    }

    val hasLocations = trail.groups.isNotEmpty()
    val requestAmap = AMAP_SDK_INCLUDED && hasLocations && onlineMapEnabled &&
        mapProvider == MapProvider.Amap && apiKey.isNotBlank() && online
    val amapAnchors = remember(requestAmap, apiKey, trail.groups, mapAttempt) {
        if (requestAmap) prepareAmapAnchors(context, apiKey.trim(), trail.groups) else null
    }
    val useAmap = requestAmap && amapAnchors != null && mapState != MapLoadState.Failed
    val useGoogle = hasLocations && onlineMapEnabled && mapProvider == MapProvider.Google && apiKey.isNotBlank() && online

    val googleTileState = rememberGoogleTileSession(useGoogle, apiKey)
    val activeGoogleSession = (googleTileState as? GoogleTileSessionState.Ready)?.session

    val displaySegments = trail.segments
    val defaultGroupFormat = stringResource(R.string.place_group_default_name, 0)
    val playbackLegs = remember(trail, useAmap, amapAnchors, defaultGroupFormat) {
        val photoNumbers by lazy(LazyThreadSafetyMode.NONE) {
            buildMap { photos.forEachIndexed { index, photo -> put(photo.id, index + 1) } }
        }
        fun groupLabel(photoId: Long): String {
            val g = trail.groupByPhotoId[photoId]
            return g?.customName ?: g?.let { context.getString(R.string.place_group_default_name, it.index) }
                ?: context.getString(R.string.amap_photo_number, photoNumbers[photoId] ?: 1)
        }
        fun anchor(point: Wgs84) =
            if (useAmap) checkNotNull(amapAnchors[point]) else RoutePoint(point.latitude, point.longitude)
        displaySegments.map { seg ->
            val pts = buildCurvedArc(anchor(seg.from), anchor(seg.to), steps = 36)
            PlaybackLeg(seg, pts, groupLabel(seg.fromId), groupLabel(seg.toId))
        }
    }

    val playbackSchedule = remember(playbackLegs) { buildPlaybackSchedule(playbackLegs) }
    var playbackOpen by remember(displaySegments) { mutableStateOf(false) }
    var playbackPlaying by remember(displaySegments) { mutableStateOf(false) }
    var playbackSeeking by remember(displaySegments) { mutableStateOf(false) }
    var playbackSpeed by remember { mutableFloatStateOf(1f) }
    var playbackElapsedMs by remember(displaySegments) { mutableLongStateOf(0L) }
    val playbackTotalMs = playbackSchedule.totalDurationMs

    fun stopPlayback() {
        playbackSeeking = false
        playbackPlaying = false
        playbackOpen = false
        playbackElapsedMs = 0L
    }

    fun togglePlayback() {
        if (playbackLegs.isEmpty()) {
            onShowMessage(context.getString(R.string.map_playback_need_two_places))
            return
        }
        val starting = !playbackOpen || playbackElapsedMs >= playbackTotalMs
        playbackOpen = true
        playbackSeeking = false
        if (starting) playbackElapsedMs = 0L
        if (reducedMotion) {
            playbackPlaying = false
            if (!starting) playbackElapsedMs = playbackSchedule.nextStopMs(playbackElapsedMs)
        } else {
            playbackPlaying = starting || !playbackPlaying
        }
    }

    BackHandler(enabled = playbackOpen) { stopPlayback() }
    LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) {
        playbackPlaying = false
        playbackSeeking = false
    }
    LaunchedEffect(playbackPlaying, playbackSeeking, playbackSpeed, playbackSchedule) {
        if (!playbackPlaying || playbackSeeking || playbackTotalMs <= 0L) return@LaunchedEffect
        var lastFrameNanos = withFrameNanos { it }
        var remainderMs = 0.0
        while (playbackPlaying && !playbackSeeking) {
            val nowNanos = withFrameNanos { it }
            val deltaMs = (((nowNanos - lastFrameNanos) / 1_000_000.0) * playbackSpeed).coerceIn(0.0, 120.0)
            lastFrameNanos = nowNanos
            val advance = deltaMs + remainderMs
            remainderMs = advance - advance.toLong()
            val next = (playbackElapsedMs + advance.toLong()).coerceAtMost(playbackTotalMs)
            playbackElapsedMs = next
            if (next >= playbackTotalMs) {
                playbackPlaying = false
            }
        }
    }

    val playbackFrame = remember(playbackOpen, playbackSchedule, playbackElapsedMs, playbackSeeking, reducedMotion) {
        if (playbackOpen && playbackSchedule.entries.isNotEmpty()) {
            val sampled = samplePlaybackFrame(playbackSchedule, playbackElapsedMs)
            if (playbackSeeking || reducedMotion) sampled?.copy(seeking = playbackSeeking, reducedMotion = reducedMotion) else sampled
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
            if (!playbackOpen && !requestAmap) {
                val bannerText = when {
                    !onlineMapEnabled -> R.string.osm_banner_disabled
                    !online -> R.string.osm_banner_offline
                    mapProvider == MapProvider.Google && apiKey.isBlank() -> R.string.google_banner_no_key
                    mapProvider == MapProvider.Google && googleTileState is GoogleTileSessionState.Failed ->
                        R.string.google_banner_tiles_fallback
                    mapProvider == MapProvider.Google -> null
                    mapProvider == MapProvider.Esri -> R.string.osm_banner_esri
                    mapProvider == MapProvider.OpenStreetMap -> R.string.osm_banner_osm
                    !AMAP_SDK_INCLUDED -> R.string.osm_banner_esri
                    else -> R.string.osm_banner_no_key
                }
                val freeNoticeProvider = when (bannerText) {
                    R.string.osm_banner_esri -> FreeMapTileSource.Esri.name
                    R.string.osm_banner_osm -> FreeMapTileSource.OpenStreetMap.name
                    else -> null
                }
                val isDismissed = if (freeNoticeProvider != null) {
                    dismissedFreeNoticeProvider == freeNoticeProvider
                } else {
                    dismissedNotice == bannerText
                }
                if (bannerText != null && !isDismissed) {
                    MapNoticeStrip(
                        message = bannerText,
                        action = R.string.amap_open_settings,
                        onAction = onOpenSettings,
                        onDismiss = {
                            if (freeNoticeProvider != null) {
                                dismissedFreeNoticeProvider = freeNoticeProvider
                                settings.edit().putString("dismissed_free_map_notice", freeNoticeProvider).apply()
                            } else {
                                dismissedNotice = bannerText
                            }
                        },
                    )
                }
            }
            if (!playbackOpen && days.size > 1) {
                TrailDayFilter(days, activeDay) { day ->
                    selectedDay = day?.toString()
                    sendCameraCommand(MapCameraAction.FitAll)
                }
            }
            BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
                val compactDock = maxHeight < 360.dp
                val bottomRightDock: @Composable () -> Unit = {
                    MapBottomRightDock(
                        compact = compactDock,
                        showPlayback = !playbackOpen,
                        onZoomIn = { sendCameraCommand(MapCameraAction.ZoomIn) },
                        onZoomOut = { sendCameraCommand(MapCameraAction.ZoomOut) },
                        onFitAll = { sendCameraCommand(MapCameraAction.FitAll) },
                        onTogglePlayback = ::togglePlayback,
                    )
                }
                if (useAmap) {
                    key(apiKey, mapAttempt) {
                        AmapTrailView(
                            apiKey = apiKey.trim(),
                            groups = trail.groups,
                            anchors = checkNotNull(amapAnchors),
                            schedule = playbackSchedule,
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
                        groups = trail.groups,
                        schedule = playbackSchedule,
                        onlineTilesEnabled = onlineMapEnabled && online && !requestAmap,
                        tileSource = mapProvider.effectiveFreeTileSource(),
                        tileStyle = tileStyle,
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
                    group = trail.groupByPhotoId[playbackFrame.stationPhotoId],
                    stationPhoto = photosById[playbackFrame.stationPhotoId],
                    onTogglePlay = ::togglePlayback,
                    onSeek = { fraction ->
                        playbackSeeking = true
                        playbackElapsedMs = (fraction.toDouble() * playbackTotalMs).roundToLong().coerceIn(0L, playbackTotalMs)
                    },
                    onSeekFinished = {
                        playbackSeeking = false
                        if (playbackElapsedMs >= playbackTotalMs) playbackPlaying = false
                    },
                    onToggleSpeed = { playbackSpeed = if (playbackSpeed < 1.5f) 2f else 1f },
                    onStop = ::stopPlayback,
                )
            }
            if (requestAmap && !playbackOpen) {
                when (if (amapAnchors == null) MapLoadState.Failed else mapState) {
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
                        {
                            mapState = MapLoadState.Loading
                            mapAttempt++
                        },
                        onOpenTimeline,
                    )
                    MapLoadState.Ready -> Unit
                }
            }
            if (!playbackOpen) ExcludedPhotos(trail.excludedCount, Modifier.padding(horizontal = 16.dp, vertical = 6.dp))
        } else {
            JournalEmptyState(
                icon = R.drawable.ic_route,
                title = R.string.amap_empty_title,
                description = if (trail.excludedCount > 0) {
                    pluralStringResource(R.plurals.place_groups_unlocated_hint, trail.excludedCount, trail.excludedCount)
                } else {
                    stringResource(R.string.amap_empty_points)
                },
                hasFloatingButton = false,
            ) {
                if (onOpenTimeline != null) {
                    FilledTonalButton(onClick = onOpenTimeline) { Text(stringResource(R.string.amap_open_timeline)) }
                }
            }
        }
    }

    val selectedPhotos = remember(markerPhotos, photos) {
        if (markerPhotos.isEmpty()) emptyList() else markerPhotos.mapNotNull(photosById::get)
    }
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
internal fun rememberGoogleTileSession(enabled: Boolean, apiKey: String): GoogleTileSessionState {
    if (!enabled) return GoogleTileSessionState.Idle
    val language = MapLabelLanguage.forLocale(LocalConfiguration.current.locales[0])
    return produceState<GoogleTileSessionState>(GoogleTileSessionState.Loading, apiKey, language) {
        value = GoogleTileSessionState.Loading
        value = GoogleTileSessionManager.getOrCreateSession(apiKey, language)
    }.value
}

@Composable
internal fun rememberNetworkAvailable(): Boolean {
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
private fun MapNoticeStrip(message: Int, action: Int, onAction: () -> Unit, onDismiss: () -> Unit) {
    Surface(color = MaterialTheme.colorScheme.surfaceContainer) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 4.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                stringResource(message),
                style = MaterialTheme.typography.bodySmall,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f),
            )
            IconButton(onClick = onAction) {
                Icon(painterResource(R.drawable.ic_home_settings_outlined), contentDescription = stringResource(action))
            }
            IconButton(onClick = onDismiss) {
                Icon(painterResource(R.drawable.ic_close), contentDescription = stringResource(R.string.map_dismiss_notice))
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
    showPlayback: Boolean,
    onZoomIn: () -> Unit,
    onZoomOut: () -> Unit,
    onFitAll: () -> Unit,
    onTogglePlayback: () -> Unit,
) {
    val playIconRes = R.drawable.ic_play
    val playLabelRes = R.string.map_playback_play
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
            if (showPlayback) MapDockActionPill(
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
        if (showPlayback) MapDockActionPill(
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
        if (photo.thumbnailFileName == PENDING_THUMBNAIL) return@produceState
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
            if (photo.thumbnailFileName == PENDING_THUMBNAIL) {
                Text(stringResource(R.string.backup_photo_pending))
            } else thumbnail?.let {
                Image(it, stringResource(R.string.amap_photo_number, index + 1), Modifier.fillMaxWidth().heightIn(max = 280.dp))
            }
            Text(
                rememberJournalDates().capture(photo.capturedAtText, seconds = true)
                    ?: stringResource(R.string.amap_photo_time_missing),
            )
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
