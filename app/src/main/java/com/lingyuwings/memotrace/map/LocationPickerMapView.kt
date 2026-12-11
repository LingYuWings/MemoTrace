package com.lingyuwings.memotrace.map

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.lingyuwings.memotrace.R
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlinx.coroutines.launch

private const val PICKER_MIN_ZOOM = 2.0
private const val PICKER_MAX_ZOOM = 18.0

/**
 * Interactive WGS84 slippy-map crosshair picker for Esri / OpenStreetMap / Google 2D Tiles
 * and offline coordinate-grid fallback.
 */
@Composable
internal fun OsmLocationPickerView(
    targetWgs84: Wgs84,
    moveNonce: Int,
    initialZoom: Double,
    groups: List<PhotoPlaceGroup>,
    onlineTilesEnabled: Boolean,
    onCenterChanged: (Wgs84) -> Unit,
    onSelectGroupReference: (PhotoPlaceGroup) -> Unit,
    modifier: Modifier = Modifier,
    tileSource: FreeMapTileSource = FreeMapTileSource.Esri,
    googleTileSession: GoogleTileSession? = null,
) {
    val context = LocalContext.current
    val density = LocalDensity.current.density
    val tileSizePx = DEFAULT_TILE_SIZE_PX * density.coerceIn(1f, 2.5f)
    val bgColor = MaterialTheme.colorScheme.surfaceContainerLowest
    val gridColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)

    var center by remember { mutableStateOf(targetWgs84) }
    var zoom by remember { mutableDoubleStateOf(initialZoom.coerceIn(PICKER_MIN_ZOOM, PICKER_MAX_ZOOM)) }
    var tileVersion by remember { mutableIntStateOf(0) }

    LaunchedEffect(moveNonce) {
        center = targetWgs84
        if (moveNonce > 0) {
            zoom = maxOf(zoom, 15.0).coerceAtMost(PICKER_MAX_ZOOM)
        }
    }

    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .clipToBounds()
            .background(bgColor),
    ) {
        val widthPx = constraints.maxWidth.toDouble().coerceAtLeast(1.0)
        val heightPx = constraints.maxHeight.toDouble().coerceAtLeast(1.0)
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

        val tileZoom = floor(zoom).toInt().coerceIn(PICKER_MIN_ZOOM.toInt(), PICKER_MAX_ZOOM.toInt())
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
                        val nextZoom = (zoom + zoomDelta).coerceIn(PICKER_MIN_ZOOM, PICKER_MAX_ZOOM)
                        val anchorNewWorld = wgs84ToWorldPixel(anchorGeo, nextZoom, tileSizePx)
                        val newCenterWorld = WorldPixel(
                            x = anchorNewWorld.x - oldOffsetX,
                            y = anchorNewWorld.y - oldOffsetY,
                        )
                        val nextCenter = worldPixelToWgs84(newCenterWorld, nextZoom, tileSizePx)
                        zoom = nextZoom
                        center = nextCenter
                        onCenterChanged(nextCenter)
                    }
                },
        ) {
            @Suppress("UNUSED_EXPRESSION")
            tileVersion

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
        }

        // Subtle clickable reference badges for existing trip place groups.
        val badgeHalfWidthPx = (44.dp.value * density).roundToInt()
        val badgeHeightPx = (28.dp.value * density).roundToInt()
        for (group in groups) {
            val pos = toScreen(group.center)
            if (pos.x < -badgeHalfWidthPx || pos.x > widthPx + badgeHalfWidthPx ||
                pos.y < -badgeHeightPx || pos.y > heightPx + badgeHeightPx
            ) continue
            val label = group.customName ?: stringResource(R.string.place_group_default_name, group.index)
            Box(
                modifier = Modifier.offset {
                    IntOffset(
                        x = pos.x.roundToInt() - badgeHalfWidthPx,
                        y = pos.y.roundToInt() - badgeHeightPx,
                    )
                },
            ) {
                Surface(
                    onClick = { onSelectGroupReference(group) },
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.9f),
                    contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                    shadowElevation = 2.dp,
                    modifier = Modifier.widthIn(min = 32.dp, max = 96.dp),
                ) {
                    Text(
                        text = label,
                        style = MaterialTheme.typography.labelSmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                    )
                }
            }
        }

        CenterCrosshairOverlay(Modifier.align(Alignment.Center))

        PickerZoomControls(
            onZoomIn = { zoom = (zoom + 1.0).coerceAtMost(PICKER_MAX_ZOOM) },
            onZoomOut = { zoom = (zoom - 1.0).coerceAtLeast(PICKER_MIN_ZOOM) },
            modifier = Modifier.align(Alignment.BottomEnd).padding(12.dp),
        )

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
internal fun CenterCrosshairOverlay(modifier: Modifier = Modifier) {
    val primary = MaterialTheme.colorScheme.primary
    val onPrimary = MaterialTheme.colorScheme.onPrimary
    val surface = MaterialTheme.colorScheme.surface
    Box(
        modifier = modifier,
        contentAlignment = Alignment.Center,
    ) {
        // Precise ground-point crosshair dot at exact center of the map viewport.
        Box(
            modifier = Modifier
                .size(10.dp)
                .clip(CircleShape)
                .background(primary.copy(alpha = 0.25f))
                .border(1.5.dp, primary, CircleShape),
        )
        // Floating pin resting cleanly with its tip pointing at the exact center dot.
        Box(
            modifier = Modifier
                .offset(y = (-20).dp)
                .size(34.dp)
                .shadow(4.dp, CircleShape)
                .clip(CircleShape)
                .background(primary)
                .border(2.dp, surface, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_location),
                contentDescription = null,
                tint = onPrimary,
                modifier = Modifier.size(20.dp),
            )
        }
    }
}

@Composable
internal fun PickerZoomControls(
    onZoomIn: () -> Unit,
    onZoomOut: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier,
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
    }
}
