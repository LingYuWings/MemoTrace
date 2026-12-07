package com.lingyuwings.memotrace.map

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas as AndroidCanvas
import android.graphics.Paint
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionContext
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCompositionContext
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.amap.api.maps.AMap
import com.amap.api.maps.CameraUpdateFactory
import com.amap.api.maps.TextureMapView
import com.amap.api.maps.model.BitmapDescriptor
import com.amap.api.maps.model.BitmapDescriptorFactory
import com.amap.api.maps.model.CameraPosition
import com.amap.api.maps.model.LatLng
import com.amap.api.maps.model.LatLngBounds
import com.amap.api.maps.model.Marker
import com.amap.api.maps.model.MarkerOptions
import com.amap.api.maps.model.Polyline
import com.amap.api.maps.model.PolylineOptions
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.delay

internal enum class MapLoadState { Loading, Ready, Failed }

internal enum class TrailLineStyle(val argb: Int) {
    Nearby(0xff505b65.toInt()),
    Distant(0xff9c5b05.toInt()),
    Reference(0xff007a69.toInt()),
    Preview(0xff1b6ce5.toInt()),
}

@Composable
internal fun AmapTrailView(
    apiKey: String,
    groups: List<PhotoPlaceGroup>,
    session: TrailRouteSession,
    onGroupClick: (PhotoPlaceGroup) -> Unit,
    onSegmentClick: (PhotoSegment) -> Unit,
    onLoadState: (MapLoadState) -> Unit,
    modifier: Modifier = Modifier,
    previewLines: List<List<RoutePoint>>? = null,
    playbackFrame: TrailPlaybackFrame? = null,
    cameraCommand: MapCameraCommand? = null,
    focusGroupKey: String? = null,
    onFocusConsumed: () -> Unit = {},
    bottomEndOverlay: (@Composable () -> Unit)? = null,
) {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val parentComposition = rememberCompositionContext()
    val currentGroupClick by rememberUpdatedState(onGroupClick)
    val currentSegmentClick by rememberUpdatedState(onSegmentClick)
    val currentLoadState by rememberUpdatedState(onLoadState)
    val overlayState = remember { mutableStateOf(bottomEndOverlay) }
    overlayState.value = bottomEndOverlay

    var state by remember { mutableStateOf(MapLoadState.Loading) }
    val colorScheme = MaterialTheme.colorScheme
    val dark = colorScheme.surface.luminance() < 0.5f
    val markerPalette = remember(colorScheme) {
        MarkerPalette(
            frameColor = colorScheme.surface.toArgb(),
            textColor = colorScheme.onSurface.toArgb(),
            pillBgColor = colorScheme.surface.copy(alpha = 0.92f).toArgb(),
            primaryColor = colorScheme.primary.toArgb(),
            onPrimaryColor = colorScheme.onPrimary.toArgb(),
            clusterBackColor = colorScheme.secondaryContainer.toArgb(),
            placeholderColor = colorScheme.surfaceVariant.toArgb(),
        )
    }
    val view = remember(context, apiKey) {
        AmapTrailController(
            context = context,
            key = apiKey,
            parentComposition = parentComposition,
            overlayState = overlayState,
            onGroup = { currentGroupClick(it) },
            onSegment = { currentSegmentClick(it) },
            onLoad = { state = it },
        )
    }
    val segments = session.trail.segments.associateWith { session.geometry(it) }
    AndroidView(
        factory = { view.create() },
        modifier = modifier,
        update = {
            view.draw(groups, segments, previewLines, dark, markerPalette)
            view.updatePlayback(playbackFrame)
        },
    )
    LaunchedEffect(focusGroupKey, groups, state) {
        if (focusGroupKey != null && state == MapLoadState.Ready) {
            groups.firstOrNull { it.key == focusGroupKey }?.let { view.focusOn(it) }
            onFocusConsumed()
        }
    }
    LaunchedEffect(cameraCommand?.nonce, state) {
        val cmd = cameraCommand ?: return@LaunchedEffect
        if (state == MapLoadState.Ready) {
            view.handleCameraCommand(cmd.action)
        }
    }
    DisposableEffect(lifecycle, view) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> view.resume()
                Lifecycle.Event.ON_PAUSE -> view.pause()
                Lifecycle.Event.ON_DESTROY -> view.destroy()
                else -> Unit
            }
        }
        lifecycle.addObserver(observer)
        onDispose {
            lifecycle.removeObserver(observer)
            view.destroy()
        }
    }
    LaunchedEffect(state, view) {
        currentLoadState(state)
        if (state == MapLoadState.Loading) {
            delay(12_000)
            if (state == MapLoadState.Loading) currentLoadState(MapLoadState.Failed)
        }
    }
}

private class AmapTrailController(
    private val context: Context,
    private val key: String,
    private val parentComposition: CompositionContext,
    private val overlayState: androidx.compose.runtime.State<(@Composable () -> Unit)?>,
    private val onGroup: (PhotoPlaceGroup) -> Unit,
    private val onSegment: (PhotoSegment) -> Unit,
    private val onLoad: (MapLoadState) -> Unit,
) {
    private val density = context.resources.displayMetrics.density
    private var mapView: TextureMapView? = null
    private var overlayView: ComposeView? = null
    private var map: AMap? = null
    private var resumed = false
    private var loaded = false
    private var cameraFitted = false
    private var dark: Boolean? = null
    private var markerPalette: MarkerPalette? = null
    private var currentZoom = 14.0
    private var tripOverviewZoom = 11.0
    private var lastClusteredZoom = Double.NaN
    private var groups = emptyList<PhotoPlaceGroup>()
    private var segments = emptyMap<PhotoSegment, List<List<RoutePoint>>?>()
    private var previewLines: List<List<RoutePoint>>? = null
    private var mapCoordinates = emptyMap<Wgs84, LatLng>()
    private val clusterByMarkerId = mutableMapOf<String, MapGroupCluster>()
    private val polylineIds = mutableMapOf<String, PhotoSegment>()

    // Dedicated in-place playback overlays so 60/120fps animation never flickers markers.
    private val playbackCompletedPolylines = mutableListOf<Polyline>()
    private var playbackActivePolyline: Polyline? = null
    private var playbackHeadMarker: Marker? = null
    private var playbackHeadIcon: BitmapDescriptor? = null
    private var searchedPlaceMarker: Marker? = null
    private var playbackActive = false
    private var playbackCameraState: PlaybackCameraState? = null
    private var lastPlaybackElapsedMs = -1L
    private var lastPlaybackFrameNanos = 0L
    private var lastPlaybackFinished = false

    fun create(): View {
        val container = FrameLayout(context)
        try {
            configureAmap(context, key)
            val view = TextureMapView(context)
            mapView = view
            view.onCreate(null)
            val controller = checkNotNull(view.map)
            map = controller
            controller.uiSettings.isZoomControlsEnabled = false
            controller.uiSettings.isTiltGesturesEnabled = false
            controller.uiSettings.isRotateGesturesEnabled = false
            controller.setOnMarkerClickListener { marker ->
                if (marker.id == playbackHeadMarker?.id) return@setOnMarkerClickListener true
                val cluster = clusterByMarkerId[marker.id] ?: return@setOnMarkerClickListener true
                val single = cluster.singleGroup
                if (single != null) {
                    onGroup(single)
                } else {
                    zoomIntoCluster(cluster)
                }
                true
            }
            controller.setOnPolylineClickListener { polyline ->
                polylineIds[polyline.id]?.let(onSegment)
            }
            controller.setOnCameraChangeListener(object : AMap.OnCameraChangeListener {
                override fun onCameraChange(position: CameraPosition?) = Unit

                override fun onCameraChangeFinish(position: CameraPosition?) {
                    val zoom = position?.zoom?.toDouble() ?: return
                    currentZoom = zoom
                    if (!playbackActive && (lastClusteredZoom.isNaN() || abs(zoom - lastClusteredZoom) >= 0.35)) {
                        redrawOverlays()
                    }
                }
            })
            controller.setOnMapLoadedListener {
                loaded = true
                fitInitialCamera()
                currentZoom = controller.cameraPosition?.zoom?.toDouble() ?: currentZoom
                redrawOverlays()
                onLoad(MapLoadState.Ready)
            }
            container.addView(
                view,
                FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.MATCH_PARENT,
                ),
            )
            // Native ComposeView child strictly above TextureMapView inside the same FrameLayout
            // guarantees controls are never occluded by AndroidView/TextureView hardware layering.
            val overlay = ComposeView(context).apply {
                setParentCompositionContext(parentComposition)
                setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnDetachedFromWindow)
                elevation = 12f * density
                translationZ = 12f * density
                setContent {
                    overlayState.value?.invoke()
                }
            }
            overlayView = overlay
            container.addView(
                overlay,
                FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.WRAP_CONTENT,
                    FrameLayout.LayoutParams.WRAP_CONTENT,
                    Gravity.BOTTOM or Gravity.END,
                ),
            )
        } catch (_: Exception) {
            destroy()
            onLoad(MapLoadState.Failed)
        } catch (_: LinkageError) {
            destroy()
            onLoad(MapLoadState.Failed)
        }
        return container
    }

    fun draw(
        newGroups: List<PhotoPlaceGroup>,
        newSegments: Map<PhotoSegment, List<List<RoutePoint>>?>,
        newPreviewLines: List<List<RoutePoint>>?,
        useDarkMap: Boolean,
        newMarkerPalette: MarkerPalette,
    ) {
        val map = map ?: return
        try {
            val themeChanged = dark != useDarkMap
            val paletteChanged = markerPalette != newMarkerPalette
            if (themeChanged) {
                map.mapType = if (useDarkMap) AMap.MAP_TYPE_NIGHT else AMap.MAP_TYPE_NORMAL
                dark = useDarkMap
            }
            markerPalette = newMarkerPalette
            if (!themeChanged && !paletteChanged && newGroups == groups && newSegments == segments && newPreviewLines == previewLines) return
            val allPoints = buildSet {
                newGroups.forEach { add(it.center) }
                newSegments.keys.forEach {
                    add(it.from)
                    add(it.to)
                }
            }
            if (allPoints != mapCoordinates.keys) {
                mapCoordinates = allPoints.associateWith { it.toAmapCoordinate(context) }
            }
            val previewChanged = newPreviewLines != previewLines && !newPreviewLines.isNullOrEmpty()
            groups = newGroups
            segments = newSegments
            previewLines = newPreviewLines
            fitInitialCamera()
            redrawOverlays()
            if (previewChanged) fitPreviewLines(newPreviewLines.orEmpty())
        } catch (_: Exception) {
            onLoad(MapLoadState.Failed)
        } catch (_: LinkageError) {
            onLoad(MapLoadState.Failed)
        }
    }

    fun updatePlayback(frame: TrailPlaybackFrame?) {
        val map = map ?: return
        if (!loaded) return
        if (frame == null) {
            if (playbackActive) {
                clearPlaybackOverlays()
                playbackActive = false
                playbackCameraState = null
                lastPlaybackElapsedMs = -1L
                lastPlaybackFrameNanos = 0L
                lastPlaybackFinished = false
                val liveZoom = map.cameraPosition?.zoom?.toDouble()
                if (liveZoom != null) currentZoom = liveZoom
                if (lastClusteredZoom.isNaN() || abs(currentZoom - lastClusteredZoom) >= 0.35) {
                    redrawOverlays()
                }
            }
            return
        }
        playbackActive = true
        val completed = frame.completedLines
        while (playbackCompletedPolylines.size > completed.size) {
            playbackCompletedPolylines.removeAt(playbackCompletedPolylines.lastIndex).remove()
        }
        for (i in playbackCompletedPolylines.size until completed.size) {
            val coords = completed[i].map { LatLng(it.latitude, it.longitude) }
            if (coords.size >= 2) {
                val poly = map.addPolyline(
                    PolylineOptions().addAll(coords)
                        .color(TrailLineStyle.Preview.argb)
                        .width(7.5f * density)
                        .zIndex(4f)
                        .lineJoinType(PolylineOptions.LineJoinType.LineJoinRound)
                        .lineCapType(PolylineOptions.LineCapType.LineCapRound),
                )
                if (poly != null) playbackCompletedPolylines.add(poly)
            }
        }

        val activeCoords = frame.activeLine.map { LatLng(it.latitude, it.longitude) }
        if (activeCoords.size >= 2) {
            val existing = playbackActivePolyline
            if (existing != null) {
                existing.points = activeCoords
            } else {
                playbackActivePolyline = map.addPolyline(
                    PolylineOptions().addAll(activeCoords)
                        .color(TrailLineStyle.Preview.argb)
                        .width(8f * density)
                        .zIndex(5f)
                        .lineJoinType(PolylineOptions.LineJoinType.LineJoinRound)
                        .lineCapType(PolylineOptions.LineCapType.LineCapRound),
                )
            }
        } else {
            playbackActivePolyline?.remove()
            playbackActivePolyline = null
        }

        val headPoint = frame.headPoint
        if (headPoint != null) {
            val head = LatLng(headPoint.latitude, headPoint.longitude)
            val existingMarker = playbackHeadMarker
            if (existingMarker != null) {
                existingMarker.position = head
            } else {
                val icon = playbackHeadIcon ?: createPlaybackHeadDescriptor().also { playbackHeadIcon = it }
                playbackHeadMarker = map.addMarker(
                    MarkerOptions()
                        .position(head)
                        .anchor(0.5f, 0.5f)
                        .zIndex(6f)
                        .icon(icon),
                )
            }
            if (!frame.finished && frame.elapsedMs != lastPlaybackElapsedMs) {
                // Frame-rate-independent damped follow with leg-aware zoom avoids jarring jumps on 60/120Hz screens.
                val nowNanos = System.nanoTime()
                val restarted = playbackCameraState == null ||
                    lastPlaybackFrameNanos == 0L ||
                    nowNanos - lastPlaybackFrameNanos > 200_000_000L
                val dtSec = if (restarted) {
                    0.016
                } else {
                    ((nowNanos - lastPlaybackFrameNanos) / 1_000_000_000.0).coerceIn(0.001, 0.05)
                }
                lastPlaybackFrameNanos = nowNanos
                lastPlaybackElapsedMs = frame.elapsedMs

                val camPos = map.cameraPosition
                val currentCam = if (restarted || playbackCameraState == null) {
                    PlaybackCameraState(
                        latitude = camPos?.target?.latitude ?: head.latitude,
                        longitude = camPos?.target?.longitude ?: head.longitude,
                        zoom = camPos?.zoom?.toDouble() ?: currentZoom,
                    )
                } else {
                    playbackCameraState!!
                }
                val viewWidthPx = (mapView?.width ?: 0).toDouble().coerceAtLeast(360.0 * density)
                val tileSizePx = DEFAULT_TILE_SIZE_PX * density.coerceIn(1f, 2.5f)
                val overviewZoom = estimateOverviewZoom()
                val targetZoom = playbackTargetZoomForLeg(
                    legDistanceMeters = frame.legDistanceMeters,
                    tripOverviewZoom = overviewZoom,
                    latitude = headPoint.latitude,
                    viewportWidthPx = viewWidthPx,
                    tileSizePx = tileSizePx,
                )
                val nextCam = stepPlaybackCamera(
                    current = currentCam,
                    head = headPoint,
                    legMidpoint = frame.legMidpoint,
                    targetZoom = targetZoom,
                    dtSec = dtSec,
                    viewportWidthPx = viewWidthPx,
                    tileSizePx = tileSizePx,
                )
                playbackCameraState = nextCam
                currentZoom = nextCam.zoom
                map.moveCamera(
                    CameraUpdateFactory.newLatLngZoom(
                        LatLng(nextCam.latitude, nextCam.longitude),
                        nextCam.zoom.toFloat(),
                    ),
                )
            }
        }

        if (frame.finished && !lastPlaybackFinished) {
            lastPlaybackFinished = true
            playbackCameraState = null
            lastPlaybackElapsedMs = frame.elapsedMs
            lastPlaybackFrameNanos = 0L
            fitAllGroupsAnimated()
        } else if (!frame.finished) {
            lastPlaybackFinished = false
        }
    }

    private fun estimateOverviewZoom(): Double {
        val view = mapView
        val viewW = (view?.width ?: 0).toDouble()
        val viewH = (view?.height ?: 0).toDouble()
        val tileSize = DEFAULT_TILE_SIZE_PX * density.coerceIn(1f, 2.5f)
        if (groups.size >= 2 && viewW > 1.0 && viewH > 1.0) {
            return computeFitCamera(
                points = groups.map { it.center },
                viewportWidthPx = viewW,
                viewportHeightPx = viewH,
                paddingPx = 56.0 * density,
                minZoom = 3.0,
                maxZoom = 16.0,
                tileSize = tileSize,
            ).zoom
        }
        return tripOverviewZoom
    }

    private fun clearPlaybackOverlays() {
        playbackCompletedPolylines.forEach { it.remove() }
        playbackCompletedPolylines.clear()
        playbackActivePolyline?.remove()
        playbackActivePolyline = null
        playbackHeadMarker?.remove()
        playbackHeadMarker = null
    }

    private fun createPlaybackHeadDescriptor(): BitmapDescriptor {
        val sizePx = (24f * density).roundToInt().coerceAtLeast(24)
        val bitmap = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
        val canvas = AndroidCanvas(bitmap)
        val cx = sizePx / 2f
        val cy = sizePx / 2f
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        paint.color = 0x331B6CE5
        canvas.drawCircle(cx, cy, cx, paint)
        paint.color = 0xFFFFFFFF.toInt()
        canvas.drawCircle(cx, cy, cx * 0.62f, paint)
        paint.color = TrailLineStyle.Preview.argb
        canvas.drawCircle(cx, cy, cx * 0.42f, paint)
        return BitmapDescriptorFactory.fromBitmap(bitmap)
    }

    fun handleCameraCommand(action: MapCameraAction) {
        val map = map ?: return
        when (action) {
            MapCameraAction.ZoomIn -> map.animateCamera(CameraUpdateFactory.zoomIn())
            MapCameraAction.ZoomOut -> map.animateCamera(CameraUpdateFactory.zoomOut())
            MapCameraAction.FitAll -> fitAllGroupsAnimated()
            is MapCameraAction.FocusGcj02 -> {
                val target = LatLng(action.latitude, action.longitude)
                searchedPlaceMarker?.remove()
                searchedPlaceMarker = map.addMarker(
                    MarkerOptions()
                        .position(target)
                        .title(action.label)
                        .zIndex(7f),
                )?.also { it.showInfoWindow() }
                map.animateCamera(CameraUpdateFactory.newLatLngZoom(target, 16f))
            }
        }
    }

    private fun fitAllGroupsAnimated() {
        val map = map ?: return
        val points = groups.mapNotNull { mapCoordinates[it.center] }.distinct()
        if (points.isEmpty()) return
        if (points.size == 1) {
            map.animateCamera(CameraUpdateFactory.newLatLngZoom(points.single(), 15f))
            return
        }
        val bounds = LatLngBounds.builder()
        points.forEach(bounds::include)
        map.animateCamera(CameraUpdateFactory.newLatLngBounds(bounds.build(), (64 * density).toInt()))
    }

    private fun fitPreviewLines(lines: List<List<RoutePoint>>) {
        val map = map ?: return
        val pts = lines.flatten().map { LatLng(it.latitude, it.longitude) }
        if (pts.size < 2) return
        val bounds = LatLngBounds.builder()
        pts.forEach(bounds::include)
        map.animateCamera(CameraUpdateFactory.newLatLngBounds(bounds.build(), (64 * density).toInt()))
    }

    fun focusOn(group: PhotoPlaceGroup) {
        val map = map ?: return
        val coord = mapCoordinates[group.center] ?: group.center.toAmapCoordinate(context)
        val targetZoom = maxOf(map.cameraPosition?.zoom ?: 15f, 16f).coerceAtMost(18f)
        map.animateCamera(CameraUpdateFactory.newLatLngZoom(coord, targetZoom))
    }

    private fun zoomIntoCluster(cluster: MapGroupCluster) {
        val map = map ?: return
        val coords = cluster.groups.map { mapCoordinates[it.center] ?: it.center.toAmapCoordinate(context) }
        val current = map.cameraPosition?.zoom ?: currentZoom.toFloat()
        if (coords.size < 2 || coords.distinct().size < 2) {
            map.animateCamera(CameraUpdateFactory.newLatLngZoom(coords.first(), (current + 2f).coerceAtMost(19f)))
            return
        }
        val bounds = LatLngBounds.builder()
        coords.forEach(bounds::include)
        val built = bounds.build()
        map.animateCamera(CameraUpdateFactory.newLatLngBounds(built, (72 * density).toInt()))
    }

    private fun redrawOverlays() {
        val map = map ?: return
        val activePalette = markerPalette ?: return
        clearPlaybackOverlays()
        searchedPlaceMarker = null
        map.clear()
        clusterByMarkerId.clear()
        polylineIds.clear()

        val plannedSet = segments.entries.filter { it.value != null }.mapTo(HashSet()) { it.key }
        val visibleSegments = filterMapDisplaySegments(segments.keys.toList(), groups, plannedSet)
        for (segment in visibleSegments) {
            val geometry = segments[segment]
            val style = when {
                geometry != null -> TrailLineStyle.Reference
                segment.isNearby -> TrailLineStyle.Nearby
                else -> TrailLineStyle.Distant
            }
            val lines = if (geometry != null) {
                geometry.map { segmentLine -> segmentLine.map { LatLng(it.latitude, it.longitude) } }
            } else {
                val start = mapCoordinates[segment.from]
                val end = mapCoordinates[segment.to]
                if (start != null && end != null) {
                    listOf(
                        buildCurvedArc(
                            RoutePoint(start.latitude, start.longitude),
                            RoutePoint(end.latitude, end.longitude),
                            steps = 20,
                            curvature = 0.14,
                        ).map { LatLng(it.latitude, it.longitude) },
                    )
                } else {
                    emptyList()
                }
            }
            for (line in lines) {
                if (line.size < 2) continue
                val options = PolylineOptions().addAll(line).color(style.argb)
                    .width(if (geometry != null) 6.5f * density else 5f * density)
                    .zIndex(if (geometry != null) 2f else 1f)
                    .lineJoinType(PolylineOptions.LineJoinType.LineJoinRound)
                    .lineCapType(PolylineOptions.LineCapType.LineCapRound)
                    .setDottedLine(style != TrailLineStyle.Reference)
                    .setDottedLineType(PolylineOptions.DOTTEDLINE_TYPE_CIRCLE)
                map.addPolyline(options)?.let { polylineIds[it.id] = segment }
            }
        }

        // Draw highlighted route/transit query preview lines on top when active.
        for (line in previewLines.orEmpty()) {
            if (line.size < 2) continue
            val coords = line.map { LatLng(it.latitude, it.longitude) }
            map.addPolyline(
                PolylineOptions().addAll(coords)
                    .color(TrailLineStyle.Preview.argb)
                    .width(8f * density)
                    .zIndex(3f)
                    .lineJoinType(PolylineOptions.LineJoinType.LineJoinRound)
                    .lineCapType(PolylineOptions.LineCapType.LineCapRound),
            )
        }

        val clusterRadiusPx = if (currentZoom >= 17.5) 22.0 * density else 68.0 * density
        val clusters = clusterMapGroups(
            groups = groups,
            zoom = currentZoom,
            clusterRadiusPx = clusterRadiusPx,
            tileSize = DEFAULT_TILE_SIZE_PX * density.coerceIn(1f, 2.5f),
        )
        lastClusteredZoom = currentZoom
        for (cluster in clusters) {
            val coord = mapCoordinates[cluster.center] ?: cluster.center.toAmapCoordinate(context)
            val iconBitmap = createGroupMarkerBitmap(context, cluster, activePalette)
            val marker = map.addMarker(
                MarkerOptions()
                    .position(coord)
                    .anchor(0.5f, 1.0f)
                    .icon(BitmapDescriptorFactory.fromBitmap(iconBitmap)),
            )
            if (marker != null) clusterByMarkerId[marker.id] = cluster
        }
    }

    fun resume() {
        if (resumed) return
        mapView?.let {
            it.onResume()
            resumed = true
        }
    }

    fun pause() {
        if (!resumed) return
        resumed = false
        mapView?.onPause()
    }

    fun destroy() {
        pause()
        clearPlaybackOverlays()
        overlayView?.disposeComposition()
        overlayView = null
        val view = mapView
        mapView = null
        map = null
        view?.onDestroy()
    }

    private fun fitInitialCamera() {
        val map = map ?: return
        val points = groups.mapNotNull { mapCoordinates[it.center] }.distinct()
        if (!loaded || cameraFitted || points.isEmpty()) return
        val update = if (points.size == 1) {
            CameraUpdateFactory.newLatLngZoom(points.single(), 15f)
        } else {
            val bounds = LatLngBounds.builder()
            points.forEach(bounds::include)
            CameraUpdateFactory.newLatLngBounds(bounds.build(), (56 * density).toInt())
        }
        map.moveCamera(update)
        currentZoom = map.cameraPosition?.zoom?.toDouble() ?: currentZoom
        tripOverviewZoom = currentZoom
        cameraFitted = true
    }
}
