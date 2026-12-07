package com.lingyuwings.memotrace.map

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.lingyuwings.memotrace.R
import com.lingyuwings.memotrace.ui.PhotoThumbnail
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext

private const val OSM_MIN_ZOOM = 2.0
private const val OSM_MAX_ZOOM = 18.0
private const val OSM_USER_AGENT = "MemoTrace/0.2.1 (Android; local travel journal)"

private data class TileKey(
    val sourceId: String,
    val z: Int,
    val x: Int,
    val y: Int,
)

private val osmTileMemoryCache = object : LruCache<TileKey, Bitmap>(32 * 1024 * 1024) {
    override fun sizeOf(key: TileKey, value: Bitmap): Int = value.allocationByteCount
}
private val osmInFlightTiles = ConcurrentHashMap.newKeySet<TileKey>()
private val osmDownloadSemaphore = Semaphore(4)

/**
 * Interactive Web Mercator slippy map backed by Google 2D Map Tiles (when [googleTileSession] is
 * provided) or a key-free raster tile source (Esri ArcGIS Online / OpenStreetMap), with an
 * automatic local coordinate-grid fallback when offline or disabled.
 */
@Composable
internal fun OsmTrailView(
    groups: List<PhotoPlaceGroup>,
    session: TrailRouteSession,
    onlineTilesEnabled: Boolean,
    onGroupClick: (PhotoPlaceGroup) -> Unit,
    onSegmentClick: (PhotoSegment) -> Unit,
    modifier: Modifier = Modifier,
    tileSource: FreeMapTileSource = FreeMapTileSource.Esri,
    googleTileSession: GoogleTileSession? = null,
    previewLines: List<List<RoutePoint>>? = null,
    playbackFrame: TrailPlaybackFrame? = null,
    cameraCommand: MapCameraCommand? = null,
    focusGroupKey: String? = null,
    onFocusConsumed: () -> Unit = {},
) {
    val context = LocalContext.current
    val density = LocalDensity.current.density
    val tileSizePx = DEFAULT_TILE_SIZE_PX * density.coerceIn(1f, 2.5f)
    val bgColor = MaterialTheme.colorScheme.surfaceContainerLowest
    val gridColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)

    var center by remember { mutableStateOf(groups.firstOrNull()?.center ?: Wgs84(30.25, 120.15)) }
    var zoom by remember { mutableDoubleStateOf(13.0) }
    var cameraInitialized by remember { mutableStateOf(false) }
    var tileVersion by remember { mutableIntStateOf(0) }
    var lastPlaybackElapsedMs by remember { mutableLongStateOf(-1L) }
    var lastPlaybackNanos by remember { mutableLongStateOf(0L) }
    var wasPlaybackFinished by remember { mutableStateOf(false) }

    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .clipToBounds()
            .background(bgColor),
    ) {
        val widthPx = constraints.maxWidth.toDouble().coerceAtLeast(1.0)
        val heightPx = constraints.maxHeight.toDouble().coerceAtLeast(1.0)
        val groupPointsKey = remember(groups) { groups.map { it.key to it.center } }

        LaunchedEffect(groupPointsKey, widthPx, heightPx) {
            if (!cameraInitialized && groups.isNotEmpty() && widthPx > 1.0 && heightPx > 1.0) {
                val target = computeFitCamera(
                    points = groups.map { it.center },
                    viewportWidthPx = widthPx,
                    viewportHeightPx = heightPx,
                    paddingPx = 76.0 * density,
                    minZoom = OSM_MIN_ZOOM,
                    maxZoom = 16.5,
                    tileSize = tileSizePx,
                )
                center = target.center
                zoom = target.zoom
                cameraInitialized = true
            }
        }

        LaunchedEffect(focusGroupKey, groups) {
            if (focusGroupKey != null) {
                val targetGroup = groups.firstOrNull { it.key == focusGroupKey }
                if (targetGroup != null) {
                    center = targetGroup.center
                    zoom = maxOf(zoom, 16.0).coerceAtMost(OSM_MAX_ZOOM)
                    cameraInitialized = true
                }
                onFocusConsumed()
            }
        }

        LaunchedEffect(cameraCommand?.nonce) {
            val cmd = cameraCommand ?: return@LaunchedEffect
            when (cmd.action) {
                MapCameraAction.ZoomIn -> zoom = (zoom + 1.0).coerceAtMost(OSM_MAX_ZOOM)
                MapCameraAction.ZoomOut -> zoom = (zoom - 1.0).coerceAtLeast(OSM_MIN_ZOOM)
                MapCameraAction.FitAll -> {
                    if (groups.isNotEmpty() && widthPx > 1.0 && heightPx > 1.0) {
                        val target = computeFitCamera(
                            points = groups.map { it.center },
                            viewportWidthPx = widthPx,
                            viewportHeightPx = heightPx,
                            paddingPx = 76.0 * density,
                            minZoom = OSM_MIN_ZOOM,
                            maxZoom = 16.5,
                            tileSize = tileSizePx,
                        )
                        center = target.center
                        zoom = target.zoom
                    }
                }
                is MapCameraAction.FocusGcj02 -> {
                    center = Wgs84(cmd.action.latitude, cmd.action.longitude)
                    zoom = maxOf(zoom, 16.0).coerceAtMost(OSM_MAX_ZOOM)
                }
            }
        }

        LaunchedEffect(previewLines, widthPx, heightPx) {
            val pts = previewLines.orEmpty().flatten().map { Wgs84(it.latitude, it.longitude) }
            if (pts.size >= 2 && widthPx > 1.0 && heightPx > 1.0) {
                val target = computeFitCamera(
                    points = pts,
                    viewportWidthPx = widthPx,
                    viewportHeightPx = heightPx,
                    paddingPx = 76.0 * density,
                    minZoom = OSM_MIN_ZOOM,
                    maxZoom = 17.0,
                    tileSize = tileSizePx,
                )
                center = target.center
                zoom = target.zoom
                cameraInitialized = true
            }
        }

        // Frame-rate-independent smooth camera follow with leg-aware zoom during playback,
        // easing gently back to the full trip overview upon completion.
        LaunchedEffect(playbackFrame?.elapsedMs, playbackFrame?.finished, playbackFrame == null) {
            val frame = playbackFrame
            if (frame == null) {
                lastPlaybackElapsedMs = -1L
                lastPlaybackNanos = 0L
                wasPlaybackFinished = false
                return@LaunchedEffect
            }
            if (frame.finished) {
                if (!wasPlaybackFinished && groups.isNotEmpty() && widthPx > 1.0 && heightPx > 1.0) {
                    wasPlaybackFinished = true
                    lastPlaybackElapsedMs = frame.elapsedMs
                    lastPlaybackNanos = 0L
                    val target = computeFitCamera(
                        points = groups.map { it.center },
                        viewportWidthPx = widthPx,
                        viewportHeightPx = heightPx,
                        paddingPx = 76.0 * density,
                        minZoom = OSM_MIN_ZOOM,
                        maxZoom = 16.5,
                        tileSize = tileSizePx,
                    )
                    var prevNanos = withFrameNanos { it }
                    var elapsedSec = 0.0
                    while (elapsedSec < 0.65) {
                        val nowNanos = withFrameNanos { it }
                        val dtSec = ((nowNanos - prevNanos) / 1_000_000_000.0).coerceIn(0.001, 0.05)
                        prevNanos = nowNanos
                        elapsedSec += dtSec
                        val alpha = exponentialDampFactor(6.0, dtSec)
                        center = Wgs84(
                            latitude = center.latitude + (target.center.latitude - center.latitude) * alpha,
                            longitude = center.longitude + (target.center.longitude - center.longitude) * alpha,
                        )
                        zoom += (target.zoom - zoom) * alpha
                    }
                    center = target.center
                    zoom = target.zoom
                }
                return@LaunchedEffect
            }

            wasPlaybackFinished = false
            if (frame.elapsedMs == lastPlaybackElapsedMs) return@LaunchedEffect
            val head = frame.headPoint ?: return@LaunchedEffect
            val nowNanos = System.nanoTime()
            val dtSec = if (lastPlaybackNanos == 0L || nowNanos - lastPlaybackNanos > 200_000_000L) {
                0.016
            } else {
                ((nowNanos - lastPlaybackNanos) / 1_000_000_000.0).coerceIn(0.001, 0.05)
            }
            lastPlaybackNanos = nowNanos
            lastPlaybackElapsedMs = frame.elapsedMs

            val overviewZoom = if (groups.size >= 2 && widthPx > 1.0 && heightPx > 1.0) {
                computeFitCamera(
                    points = groups.map { it.center },
                    viewportWidthPx = widthPx,
                    viewportHeightPx = heightPx,
                    paddingPx = 76.0 * density,
                    minZoom = OSM_MIN_ZOOM,
                    maxZoom = 16.5,
                    tileSize = tileSizePx,
                ).zoom
            } else {
                zoom
            }
            val targetZoom = playbackTargetZoomForLeg(
                legDistanceMeters = frame.legDistanceMeters,
                tripOverviewZoom = overviewZoom,
                latitude = head.latitude,
                viewportWidthPx = widthPx,
                tileSizePx = tileSizePx,
            )
            val next = stepPlaybackCamera(
                current = PlaybackCameraState(center.latitude, center.longitude, zoom),
                head = head,
                legMidpoint = frame.legMidpoint,
                targetZoom = targetZoom,
                dtSec = dtSec,
                viewportWidthPx = widthPx,
                tileSizePx = tileSizePx,
            )
            center = Wgs84(next.latitude, next.longitude)
            zoom = next.zoom.coerceIn(OSM_MIN_ZOOM, OSM_MAX_ZOOM)
        }

        val activeSourceId = if (googleTileSession != null) "google-roadmap" else tileSource.cacheDirName
        val centerWorld = wgs84ToWorldPixel(center, zoom, tileSizePx)
        val topLeftX = centerWorld.x - widthPx / 2.0
        val topLeftY = centerWorld.y - heightPx / 2.0
        val worldSize = tileSizePx * 2.0.pow(zoom)

        fun toScreen(point: Wgs84): Offset {
            val world = wgs84ToWorldPixel(point, zoom, tileSizePx)
            var dx = world.x - centerWorld.x
            if (dx > worldSize / 2.0) dx -= worldSize
            if (dx < -worldSize / 2.0) dx += worldSize
            val dy = world.y - centerWorld.y
            return Offset((widthPx / 2.0 + dx).toFloat(), (heightPx / 2.0 + dy).toFloat())
        }

        val tileZoom = floor(zoom).toInt().coerceIn(OSM_MIN_ZOOM.toInt(), OSM_MAX_ZOOM.toInt())
        val tileCount = 1 shl tileZoom
        val tileScale = 2.0.pow(zoom - tileZoom)
        val drawnTilePx = tileSizePx * tileScale
        val minTileX = floor(topLeftX / drawnTilePx).toInt() - 1
        val maxTileX = floor((topLeftX + widthPx) / drawnTilePx).toInt() + 1
        val minTileY = floor(topLeftY / drawnTilePx).toInt().coerceIn(0, tileCount - 1)
        val maxTileY = floor((topLeftY + heightPx) / drawnTilePx).toInt().coerceIn(0, tileCount - 1)

        val visibleTileKeys = remember(activeSourceId, tileZoom, minTileX, maxTileX, minTileY, maxTileY) {
            buildList {
                for (tx in minTileX..maxTileX) {
                    val wrappedX = ((tx % tileCount) + tileCount) % tileCount
                    for (ty in minTileY..maxTileY) {
                        add(TileKey(activeSourceId, tileZoom, wrappedX, ty))
                    }
                }
            }
        }

        LaunchedEffect(visibleTileKeys, onlineTilesEnabled, googleTileSession, tileSource) {
            if (!onlineTilesEnabled) return@LaunchedEffect
            for (key in visibleTileKeys) {
                if (osmTileMemoryCache.get(key) != null || !osmInFlightTiles.add(key)) continue
                val urlString = googleTileSession?.tileUrl(key.z, key.x, key.y)
                    ?: tileSource.tileUrl(key.z, key.x, key.y)
                launch {
                    try {
                        val loaded = loadOrFetchOsmTile(context, key, urlString)
                        if (loaded != null) {
                            osmTileMemoryCache.put(key, loaded)
                            tileVersion++
                        }
                    } finally {
                        osmInFlightTiles.remove(key)
                    }
                }
            }
        }

        val clusterRadiusPx = if (zoom >= 17.5) 22.0 * density else 68.0 * density
        val clusters = remember(groups, zoom, clusterRadiusPx, tileSizePx) {
            clusterMapGroups(groups, zoom, clusterRadiusPx, tileSizePx)
        }
        val plannedGeometries = session.trail.segments.associateWith { session.geometry(it) }
        val plannedSet = plannedGeometries.entries.filter { it.value != null }.mapTo(HashSet()) { it.key }
        val segments = remember(session.trail.segments, groups, plannedSet) {
            filterMapDisplaySegments(session.trail.segments, groups, plannedSet)
        }
        val segmentArcs = remember(segments) {
            segments.associateWith { seg ->
                buildCurvedArc(
                    from = RoutePoint(seg.from.latitude, seg.from.longitude),
                    to = RoutePoint(seg.to.latitude, seg.to.longitude),
                    steps = 20,
                    curvature = 0.14,
                )
            }
        }

        // Base map canvas: grid, tiles, smooth rounded trail curves, previews, and playback animation.
        Canvas(
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(widthPx, heightPx, tileSizePx) {
                    detectTransformGestures { centroid, pan, zoomChange, _ ->
                        val currentCenterWorld = wgs84ToWorldPixel(center, zoom, tileSizePx)
                        val oldOffsetX = centroid.x.toDouble() - widthPx / 2.0
                        val oldOffsetY = centroid.y.toDouble() - heightPx / 2.0
                        val anchorWorld = WorldPixel(
                            x = currentCenterWorld.x + oldOffsetX - pan.x.toDouble(),
                            y = currentCenterWorld.y + oldOffsetY - pan.y.toDouble(),
                        )
                        val anchorGeo = worldPixelToWgs84(anchorWorld, zoom, tileSizePx)
                        val zoomDelta = if (zoomChange > 0f) ln(zoomChange.toDouble()) / ln(2.0) else 0.0
                        val nextZoom = (zoom + zoomDelta).coerceIn(OSM_MIN_ZOOM, OSM_MAX_ZOOM)
                        val anchorNewWorld = wgs84ToWorldPixel(anchorGeo, nextZoom, tileSizePx)
                        val newCenterWorld = WorldPixel(
                            x = anchorNewWorld.x - oldOffsetX,
                            y = anchorNewWorld.y - oldOffsetY,
                        )
                        zoom = nextZoom
                        center = worldPixelToWgs84(newCenterWorld, nextZoom, tileSizePx)
                    }
                }
                .pointerInput(segments, segmentArcs, plannedGeometries, center, zoom, widthPx, heightPx) {
                    detectTapGestures { tap ->
                        val hitThreshold = 26f * density
                        val hit = segments
                            .mapNotNull { seg ->
                                val lines = plannedGeometries[seg] ?: listOfNotNull(segmentArcs[seg])
                                val dist = lines.minOfOrNull { line ->
                                    distanceToPolyline(tap, line.map { toScreen(Wgs84(it.latitude, it.longitude)) })
                                } ?: Float.MAX_VALUE
                                if (dist <= hitThreshold) seg to dist else null
                            }
                            .minByOrNull { it.second }
                            ?.first
                        if (hit != null) onSegmentClick(hit)
                    }
                },
        ) {
            // Observe tileVersion so newly fetched tiles trigger a canvas redraw.
            @Suppress("UNUSED_EXPRESSION")
            tileVersion

            // Subtle coordinate grid background (always visible while tiles load or when offline).
            val step = (64f * density).coerceAtLeast(48f)
            val startX = (-(topLeftX % step)).toFloat()
            val startY = (-(topLeftY % step)).toFloat()
            var gx = startX
            while (gx < size.width) {
                drawLine(gridColor, Offset(gx, 0f), Offset(gx, size.height), strokeWidth = 1f)
                gx += step
            }
            var gy = startY
            while (gy < size.height) {
                drawLine(gridColor, Offset(0f, gy), Offset(size.width, gy), strokeWidth = 1f)
                gy += step
            }

            // Draw cached/loaded raster tiles for the active tile source.
            if (onlineTilesEnabled) {
                val dstSize = IntSize(drawnTilePx.roundToInt() + 1, drawnTilePx.roundToInt() + 1)
                for (tx in minTileX..maxTileX) {
                    val wrappedX = ((tx % tileCount) + tileCount) % tileCount
                    val screenX = (tx * drawnTilePx - topLeftX).roundToInt()
                    for (ty in minTileY..maxTileY) {
                        val bitmap = osmTileMemoryCache.get(TileKey(activeSourceId, tileZoom, wrappedX, ty)) ?: continue
                        val screenY = (ty * drawnTilePx - topLeftY).roundToInt()
                        drawImage(
                            image = bitmap.asImageBitmap(),
                            dstOffset = IntOffset(screenX, screenY),
                            dstSize = dstSize,
                        )
                    }
                }
            }

            fun drawRoundedPolyline(
                geoPoints: List<RoutePoint>,
                strokeColor: Color,
                casingColor: Color,
                strokeWidth: Float,
                casingWidth: Float,
                pathEffect: PathEffect? = null,
            ) {
                if (geoPoints.size < 2) return
                val screenPoints = geoPoints.map { toScreen(Wgs84(it.latitude, it.longitude)) }
                val path = Path().apply {
                    moveTo(screenPoints.first().x, screenPoints.first().y)
                    for (i in 1 until screenPoints.size) {
                        lineTo(screenPoints[i].x, screenPoints[i].y)
                    }
                }
                drawPath(
                    path = path,
                    color = casingColor,
                    style = Stroke(width = casingWidth, cap = StrokeCap.Round, join = StrokeJoin.Round),
                )
                drawPath(
                    path = path,
                    color = strokeColor,
                    style = Stroke(
                        width = strokeWidth,
                        cap = StrokeCap.Round,
                        join = StrokeJoin.Round,
                        pathEffect = pathEffect,
                    ),
                )
                // Explicit circular endcaps keep every line start and end crisply rounded even with dash patterns.
                val capRadius = strokeWidth * 0.55f
                val casingRadius = casingWidth * 0.52f
                val start = screenPoints.first()
                val end = screenPoints.last()
                drawCircle(casingColor, radius = casingRadius, center = start)
                drawCircle(strokeColor, radius = capRadius, center = start)
                drawCircle(casingColor, radius = casingRadius, center = end)
                drawCircle(strokeColor, radius = capRadius, center = end)
            }

            // Dim base trail slightly during playback so the animated path stands out clearly.
            val baseAlpha = if (playbackFrame != null) 0.28f else 1f
            val nearbyEffect = PathEffect.dashPathEffect(floatArrayOf(10f * density, 6f * density))
            val distantEffect = PathEffect.dashPathEffect(floatArrayOf(2f * density, 8f * density))
            val casingColor = Color.White.copy(alpha = 0.72f * baseAlpha)
            for (segment in segments) {
                val planned = plannedGeometries[segment]
                if (planned != null) {
                    val strokeColor = Color(TrailLineStyle.Reference.argb).copy(alpha = baseAlpha)
                    for (line in planned) {
                        drawRoundedPolyline(
                            geoPoints = line,
                            strokeColor = strokeColor,
                            casingColor = casingColor,
                            strokeWidth = 4.5f * density,
                            casingWidth = 7.2f * density,
                            pathEffect = null,
                        )
                    }
                } else {
                    val arc = segmentArcs[segment] ?: continue
                    val style = if (segment.isNearby) TrailLineStyle.Nearby else TrailLineStyle.Distant
                    drawRoundedPolyline(
                        geoPoints = arc,
                        strokeColor = Color(style.argb).copy(alpha = baseAlpha),
                        casingColor = casingColor,
                        strokeWidth = 3.5f * density,
                        casingWidth = 6f * density,
                        pathEffect = if (style == TrailLineStyle.Nearby) nearbyEffect else distantEffect,
                    )
                }
            }

            // Highlighted route/transit query preview lines.
            for (line in previewLines.orEmpty()) {
                drawRoundedPolyline(
                    geoPoints = line,
                    strokeColor = Color(TrailLineStyle.Preview.argb),
                    casingColor = Color.White.copy(alpha = 0.85f),
                    strokeWidth = 5f * density,
                    casingWidth = 8f * density,
                )
            }

            // Non-linear animated playback trail overlay with rounded endcaps and glowing moving head.
            if (playbackFrame != null) {
                val activeColor = Color(TrailLineStyle.Preview.argb)
                val activeCasing = Color.White.copy(alpha = 0.9f)
                for (doneLine in playbackFrame.completedLines) {
                    drawRoundedPolyline(
                        geoPoints = doneLine,
                        strokeColor = activeColor.copy(alpha = 0.88f),
                        casingColor = activeCasing,
                        strokeWidth = 4.6f * density,
                        casingWidth = 7.4f * density,
                    )
                }
                if (playbackFrame.activeLine.size >= 2) {
                    drawRoundedPolyline(
                        geoPoints = playbackFrame.activeLine,
                        strokeColor = activeColor,
                        casingColor = activeCasing,
                        strokeWidth = 5.2f * density,
                        casingWidth = 8.4f * density,
                    )
                }
                playbackFrame.headPoint?.let { head ->
                    val centerPx = toScreen(Wgs84(head.latitude, head.longitude))
                    drawCircle(activeColor.copy(alpha = 0.24f), radius = 13f * density, center = centerPx)
                    drawCircle(Color.White, radius = 7.5f * density, center = centerPx)
                    drawCircle(activeColor, radius = 5f * density, center = centerPx)
                }
            }
        }

        // Photo group cover markers and dynamic zoom clusters overlaid on screen.
        val markerHalfWidthPx = (52.dp.value * density).roundToInt()
        val markerHeightPx = (78.dp.value * density).roundToInt()
        for (cluster in clusters) {
            val pos = toScreen(cluster.center)
            if (pos.x < -markerHalfWidthPx * 2 || pos.x > widthPx + markerHalfWidthPx * 2 ||
                pos.y < -markerHeightPx * 2 || pos.y > heightPx + markerHeightPx * 2
            ) continue
            Box(
                modifier = Modifier.offset {
                    IntOffset(
                        x = pos.x.roundToInt() - markerHalfWidthPx,
                        y = pos.y.roundToInt() - markerHeightPx,
                    )
                },
            ) {
                MapClusterMarkerCard(
                    cluster = cluster,
                    onClick = {
                        val single = cluster.singleGroup
                        if (single != null) {
                            onGroupClick(single)
                        } else {
                            val target = computeClusterZoomTarget(
                                cluster = cluster,
                                currentZoom = zoom,
                                viewportWidthPx = widthPx,
                                viewportHeightPx = heightPx,
                                paddingPx = 76.0 * density,
                                maxZoom = OSM_MAX_ZOOM,
                                tileSize = tileSizePx,
                            )
                            center = target.center
                            zoom = target.zoom
                        }
                    },
                )
            }
        }

        // Attribution / offline badge in bottom-start.
        Surface(
            color = MaterialTheme.colorScheme.surface.copy(alpha = 0.86f),
            shape = MaterialTheme.shapes.extraSmall,
            modifier = Modifier.align(Alignment.BottomStart).padding(8.dp),
        ) {
            val attributionRes = when {
                !onlineTilesEnabled -> R.string.osm_offline_canvas
                googleTileSession != null -> R.string.google_attribution
                else -> tileSource.attributionRes
            }
            Text(
                text = stringResource(attributionRes),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
            )
        }
    }
}

@Composable
private fun MapClusterMarkerCard(
    cluster: MapGroupCluster,
    onClick: () -> Unit,
) {
    val single = cluster.singleGroup
    val label = if (single != null) {
        single.customName ?: stringResource(R.string.place_group_default_name, single.index)
    } else {
        stringResource(R.string.map_cluster_groups, cluster.groups.size)
    }
    val description = if (single != null) {
        stringResource(R.string.map_group_marker_description, label, single.photos.size)
    } else {
        stringResource(R.string.map_cluster_marker_description, cluster.groups.size, cluster.totalPhotos)
    }

    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier
            .widthIn(min = 104.dp, max = 104.dp)
            .clickable(role = Role.Button, onClick = onClick)
            .semantics { contentDescription = description },
    ) {
        Box(contentAlignment = Alignment.Center) {
            // Subtle stacked backing card when multiple groups are merged.
            if (cluster.isCluster) {
                Box(
                    modifier = Modifier
                        .offset(x = 4.dp, y = (-4).dp)
                        .size(50.dp)
                        .clip(MaterialTheme.shapes.medium)
                        .background(MaterialTheme.colorScheme.secondaryContainer)
                        .border(2.dp, MaterialTheme.colorScheme.surface, MaterialTheme.shapes.medium),
                )
            }
            Box(
                modifier = Modifier
                    .size(52.dp)
                    .shadow(4.dp, MaterialTheme.shapes.medium)
                    .clip(MaterialTheme.shapes.medium)
                    .background(MaterialTheme.colorScheme.surface)
                    .border(
                        width = 2.5.dp,
                        color = if (cluster.isCluster) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surface,
                        shape = MaterialTheme.shapes.medium,
                    ),
            ) {
                PhotoThumbnail(
                    photo = cluster.coverPhoto,
                    modifier = Modifier.fillMaxSize(),
                    shape = MaterialTheme.shapes.small,
                )
            }
            val badgeText = if (cluster.isCluster) {
                stringResource(R.string.map_cluster_badge, cluster.groups.size)
            } else if (cluster.totalPhotos > 1) {
                cluster.totalPhotos.toString()
            } else {
                null
            }
            if (badgeText != null) {
                Surface(
                    color = MaterialTheme.colorScheme.primary,
                    contentColor = MaterialTheme.colorScheme.onPrimary,
                    shape = CircleShape,
                    modifier = Modifier.align(Alignment.TopEnd).offset(x = 6.dp, y = (-6).dp),
                ) {
                    Text(
                        text = badgeText,
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp).clearAndSetSemantics {},
                    )
                }
            }
        }
        Surface(
            color = MaterialTheme.colorScheme.surface.copy(alpha = 0.92f),
            shape = MaterialTheme.shapes.extraSmall,
            shadowElevation = 2.dp,
            modifier = Modifier.padding(top = 2.dp),
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp).clearAndSetSemantics {},
            )
        }
        Box(
            modifier = Modifier
                .padding(top = 2.dp)
                .size(8.dp)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.primary)
                .border(1.5.dp, MaterialTheme.colorScheme.surface, CircleShape),
        )
    }
}

@Composable
internal fun MapControlButton(text: String, description: String, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        shape = CircleShape,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        shadowElevation = 3.dp,
        modifier = Modifier
            .sizeIn(minWidth = 48.dp, minHeight = 48.dp)
            .semantics { contentDescription = description },
    ) {
        Box(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(text, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        }
    }
}

private fun distanceToPolyline(p: Offset, points: List<Offset>): Float {
    if (points.size < 2) return Float.MAX_VALUE
    var best = Float.MAX_VALUE
    for (i in 0 until points.lastIndex) {
        val d = distanceToSegment(p, points[i], points[i + 1])
        if (d < best) best = d
    }
    return best
}

private fun distanceToSegment(p: Offset, a: Offset, b: Offset): Float {
    val dx = b.x - a.x
    val dy = b.y - a.y
    val lenSq = dx * dx + dy * dy
    if (lenSq <= 1e-3f) return hypot(p.x - a.x, p.y - a.y)
    val t = (((p.x - a.x) * dx + (p.y - a.y) * dy) / lenSq).coerceIn(0f, 1f)
    val projX = a.x + t * dx
    val projY = a.y + t * dy
    return hypot(p.x - projX, p.y - projY)
}

private suspend fun loadOrFetchOsmTile(context: Context, key: TileKey, urlString: String): Bitmap? =
    withContext(Dispatchers.IO) {
        val dir = File(context.cacheDir, "map-tiles/${key.sourceId}/${key.z}/${key.x}")
        val file = File(dir, "${key.y}.tile")
        if (file.isFile && file.length() > 0L) {
            BitmapFactory.decodeFile(file.path)?.let { return@withContext it }
            file.delete()
        }
        osmDownloadSemaphore.withPermit {
            if (file.isFile && file.length() > 0L) {
                BitmapFactory.decodeFile(file.path)?.let { return@withPermit it }
            }
            val url = URL(urlString)
            var connection: HttpURLConnection? = null
            try {
                connection = (url.openConnection() as HttpURLConnection).apply {
                    connectTimeout = 8_000
                    readTimeout = 8_000
                    setRequestProperty("User-Agent", OSM_USER_AGENT)
                }
                if (connection.responseCode != HttpURLConnection.HTTP_OK) return@withPermit null
                val bytes = connection.inputStream.use { it.readBytes() }
                val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: return@withPermit null
                if (dir.mkdirs() || dir.isDirectory) {
                    val temp = File(dir, "${key.y}.tmp")
                    try {
                        temp.writeBytes(bytes)
                        temp.renameTo(file)
                    } catch (_: IOException) {
                        temp.delete()
                    }
                }
                bitmap
            } catch (_: IOException) {
                null
            } catch (_: RuntimeException) {
                null
            } finally {
                connection?.disconnect()
            }
        }
    }
