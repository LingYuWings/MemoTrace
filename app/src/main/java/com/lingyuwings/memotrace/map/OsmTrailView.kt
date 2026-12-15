package com.lingyuwings.memotrace.map

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTransformGestures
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
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.lingyuwings.memotrace.R
import com.lingyuwings.memotrace.ui.PhotoThumbnail
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.roundToInt

private const val OSM_MIN_ZOOM = 2.0
private const val OSM_MAX_ZOOM = 18.0

/** Position the measured badge at its geographic point, including at large font scales. */
internal fun Modifier.mapAnchor(position: Offset, inset: Dp = 0.dp): Modifier = layout { measurable, constraints ->
    val marker = measurable.measure(constraints)
    layout(marker.width, marker.height) {
        marker.place(
            (position.x - marker.width / 2f).roundToInt(),
            (position.y - marker.height + inset.toPx()).roundToInt(),
        )
    }
}

/**
 * Interactive Web Mercator slippy map backed by Google 2D Map Tiles (when [googleTileSession] is
 * provided) or a key-free raster tile source (Esri ArcGIS Online / OpenStreetMap), with an
 * automatic local coordinate-grid fallback when offline or disabled.
 */
@Composable
internal fun OsmTrailView(
    groups: List<PhotoPlaceGroup>,
    lines: List<List<RoutePoint>>,
    onlineTilesEnabled: Boolean,
    onGroupClick: (PhotoPlaceGroup) -> Unit,
    modifier: Modifier = Modifier,
    tileSource: FreeMapTileSource = FreeMapTileSource.Esri,
    googleTileSession: GoogleTileSession? = null,
    playbackFrame: TrailPlaybackFrame? = null,
    cameraCommand: MapCameraCommand? = null,
    focusGroupKey: String? = null,
    onFocusConsumed: () -> Unit = {},
) {
    val density = LocalDensity.current.density
    val tileSizePx = DEFAULT_TILE_SIZE_PX * density.coerceIn(1f, 2.5f)
    val bgColor = MaterialTheme.colorScheme.surfaceContainerLowest
    val gridColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)

    var center by remember { mutableStateOf(groups.firstOrNull()?.center ?: Wgs84(30.25, 120.15)) }
    var zoom by remember { mutableDoubleStateOf(13.0) }
    var cameraInitialized by remember { mutableStateOf(false) }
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
        val groupPointsKey = remember(groups) { groups.map { it.center } }
        val overview = remember(groupPointsKey, widthPx, heightPx, tileSizePx) {
            computeFitCamera(
                points = groupPointsKey,
                viewportWidthPx = widthPx,
                viewportHeightPx = heightPx,
                paddingPx = 76.0 * density,
                minZoom = OSM_MIN_ZOOM,
                maxZoom = 16.5,
                tileSize = tileSizePx,
            )
        }

        LaunchedEffect(groupPointsKey, widthPx, heightPx) {
            if (!cameraInitialized && groups.isNotEmpty() && widthPx > 1.0 && heightPx > 1.0) {
                val target = overview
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
                        val target = overview
                        center = target.center
                        zoom = target.zoom
                    }
                }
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
                    val target = overview
                    if (frame.reducedMotion) {
                        center = target.center
                        zoom = target.zoom
                        return@LaunchedEffect
                    }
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
                            longitude = interpolateLongitude(center.longitude, target.center.longitude, alpha),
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
            val seek = frame.isSeekFrom(lastPlaybackElapsedMs)
            lastPlaybackElapsedMs = frame.elapsedMs

            val targetZoom = playbackTargetZoomForLeg(
                legDistanceMeters = frame.legDistanceMeters,
                tripOverviewZoom = overview.zoom,
                latitude = head.latitude,
                viewportWidthPx = widthPx,
                tileSizePx = tileSizePx,
            )
            if (seek) {
                center = Wgs84(head.latitude, head.longitude)
                zoom = targetZoom
                return@LaunchedEffect
            }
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

        val activeSourceId = googleTileSession?.language?.googleSourceId ?: tileSource.cacheDirName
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

        val tileVersion by rememberVisibleTiles(visibleTileKeys, onlineTilesEnabled, googleTileSession, tileSource)
        val tileFilter = rememberStreetMapFilter(googleTileSession != null)

        val clusterZoom = if (playbackFrame == null) zoom else kotlin.math.round(zoom * 4.0) / 4.0
        val clusterRadiusPx = if (clusterZoom >= 17.5) 22.0 * density else 68.0 * density
        val clusters = remember(groups, clusterZoom, clusterRadiusPx, tileSizePx) {
            clusterMapGroups(groups, clusterZoom, clusterRadiusPx, tileSizePx)
        }
        // Project each vertex once at unit scale. A moving camera only changes scale and translation.
        val worldLines = remember(lines) {
            lines.map { line ->
                line.map { wgs84ToWorldPixel(Wgs84(it.latitude, it.longitude), 0.0, 1.0) }
            }
        }

        // Base map canvas: grid, tiles, smooth curved trail arcs, and playback animation.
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
                            colorFilter = tileFilter,
                        )
                    }
                }
            }

            fun drawTrail(
                completed: Int,
                active: List<RoutePoint>,
                strokeColor: Color,
                casingColor: Color,
                strokeWidth: Float,
                casingWidth: Float,
            ) {
                val path = Path()
                var lastX = Float.NaN
                fun append(x: Float, y: Float, start: Boolean) {
                    if (start || kotlin.math.abs(x - lastX) > worldSize / 2.0) {
                        // Never draw across the viewport when the far edge of the world wraps.
                        path.moveTo(x, y)
                    } else {
                        path.lineTo(x, y)
                    }
                    lastX = x
                }
                for (index in 0 until completed) {
                    val line = worldLines[index]
                    for (i in line.indices) {
                        val vertex = line[i]
                        var dx = vertex.x * worldSize - centerWorld.x
                        if (dx > worldSize / 2.0) dx -= worldSize
                        if (dx < -worldSize / 2.0) dx += worldSize
                        append((widthPx / 2.0 + dx).toFloat(), (vertex.y * worldSize - topLeftY).toFloat(), i == 0)
                    }
                }
                active.forEachIndexed { i, point ->
                    val screen = toScreen(Wgs84(point.latitude, point.longitude))
                    append(screen.x, screen.y, i == 0)
                }
                drawPath(path, casingColor, style = Stroke(width = casingWidth, cap = StrokeCap.Round, join = StrokeJoin.Round))
                drawPath(path, strokeColor, style = Stroke(width = strokeWidth, cap = StrokeCap.Round, join = StrokeJoin.Round))
            }

            val baseAlpha = if (playbackFrame != null) 0.28f else 1f
            drawTrail(
                completed = lines.size,
                active = emptyList(),
                strokeColor = Color(TrailLineStyle.Trail.argb).copy(alpha = baseAlpha),
                casingColor = Color.White.copy(alpha = 0.72f * baseAlpha),
                strokeWidth = 3.6f * density,
                casingWidth = 6.2f * density,
            )
            if (playbackFrame != null) {
                val activeColor = Color(TrailLineStyle.Playback.argb)
                drawTrail(
                    completed = playbackFrame.completedLines.size,
                    active = playbackFrame.activeLine,
                    strokeColor = activeColor,
                    casingColor = Color.White.copy(alpha = 0.9f),
                    strokeWidth = 4.6f * density,
                    casingWidth = 7.4f * density,
                )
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
        val markerHeightPx = (112.dp.value * density).roundToInt()
        for (cluster in clusters) {
            val pos = toScreen(cluster.center)
            if (pos.x < -markerHalfWidthPx * 2 || pos.x > widthPx + markerHalfWidthPx * 2 ||
                pos.y < -markerHeightPx * 2 || pos.y > heightPx + markerHeightPx * 2
            ) continue
            Box(modifier = Modifier.mapAnchor(pos, inset = 4.dp)) {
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

        // Keep attribution clear of the horizontal dock on short screens and the play button
        // on tall screens, even when the user enlarges the system font.
        val compact = maxHeight < 360.dp
        Surface(
            color = MaterialTheme.colorScheme.surface.copy(alpha = 0.86f),
            shape = MaterialTheme.shapes.extraSmall,
            modifier = Modifier.align(if (compact) Alignment.TopStart else Alignment.BottomStart)
                .widthIn(max = if (compact) maxWidth else (maxWidth - 148.dp).coerceAtLeast(96.dp))
                .padding(8.dp),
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
        pluralStringResource(R.plurals.map_cluster_groups, cluster.groups.size, cluster.groups.size)
    }
    val description = if (single != null) {
        pluralStringResource(R.plurals.map_group_marker_description, single.photos.size, label, single.photos.size)
    } else {
        stringResource(
            R.string.map_cluster_marker_description,
            label,
            pluralStringResource(R.plurals.home_photo_count, cluster.totalPhotos, cluster.totalPhotos),
        )
    }

    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier
            .widthIn(min = 104.dp, max = 104.dp)
            .clickable(role = Role.Button, onClick = onClick)
            .semantics { contentDescription = description },
    ) {
        Box(contentAlignment = Alignment.Center) {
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
