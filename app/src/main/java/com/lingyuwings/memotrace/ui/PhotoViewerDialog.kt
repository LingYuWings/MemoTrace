package com.lingyuwings.memotrace.ui

import android.graphics.Bitmap
import android.util.LruCache
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.view.WindowCompat
import com.lingyuwings.memotrace.R
import com.lingyuwings.memotrace.photo.CaptureTimeSource
import com.lingyuwings.memotrace.photo.PhotoDetailedInfo
import com.lingyuwings.memotrace.photo.TripPhoto
import com.lingyuwings.memotrace.photo.decodePhotoViewerBitmap
import com.lingyuwings.memotrace.photo.formatPhotoFileSize
import com.lingyuwings.memotrace.photo.loadPhotoDetailedInfo
import kotlin.math.abs

private val viewerBitmapCache = object : LruCache<Long, Bitmap>(32 * 1024 * 1024) {
    override fun sizeOf(key: Long, value: Bitmap): Int = value.allocationByteCount
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PhotoViewerDialog(
    journal: PhotoJournalActions,
    photos: List<TripPhoto>,
    initialPhotoId: Long,
    onDismiss: () -> Unit,
    onEditLocation: (TripPhoto) -> Unit,
    onRequestClearLocation: ((TripPhoto) -> Unit)?,
    onRequestDelete: ((TripPhoto) -> Unit)?,
) {
    if (photos.isEmpty()) {
        LaunchedEffect(Unit) { onDismiss() }
        return
    }
    val initialIndex = remember(initialPhotoId) {
        photos.indexOfFirst { it.id == initialPhotoId }.coerceAtLeast(0)
    }
    val pagerState = rememberPagerState(
        initialPage = initialIndex.coerceIn(0, photos.lastIndex),
        pageCount = { photos.size },
    )
    var chromeVisible by rememberSaveable { mutableStateOf(true) }
    var showInfoSheet by rememberSaveable { mutableStateOf(false) }
    var activePageZoomed by remember { mutableStateOf(false) }

    LaunchedEffect(pagerState.currentPage) {
        activePageZoomed = false
    }
    LaunchedEffect(photos.size) {
        if (photos.isNotEmpty() && pagerState.currentPage > photos.lastIndex) {
            pagerState.scrollToPage(photos.lastIndex)
        }
    }

    val currentIndex = pagerState.currentPage.coerceIn(0, photos.lastIndex)
    val currentPhoto = photos[currentIndex]

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false,
        ),
    ) {
        val view = LocalView.current
        DisposableEffect(view) {
            val window = (view.parent as? DialogWindowProvider)?.window
            val controller = window?.let { WindowCompat.getInsetsController(it, view) }
            val previousLightStatus = controller?.isAppearanceLightStatusBars
            val previousLightNav = controller?.isAppearanceLightNavigationBars
            controller?.isAppearanceLightStatusBars = false
            controller?.isAppearanceLightNavigationBars = false
            onDispose {
                if (controller != null && previousLightStatus != null) {
                    controller.isAppearanceLightStatusBars = previousLightStatus
                }
                if (controller != null && previousLightNav != null) {
                    controller.isAppearanceLightNavigationBars = previousLightNav
                }
            }
        }
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black),
        ) {
            HorizontalPager(
                state = pagerState,
                userScrollEnabled = !activePageZoomed,
                key = { page -> photos.getOrNull(page)?.id ?: page },
                modifier = Modifier.fillMaxSize(),
            ) { page ->
                val photo = photos.getOrNull(page) ?: return@HorizontalPager
                ZoomablePhotoPage(
                    photo = photo,
                    isCurrentPage = page == currentIndex,
                    onZoomChanged = { zoomed ->
                        if (page == currentIndex) activePageZoomed = zoomed
                    },
                    onSingleTap = { chromeVisible = !chromeVisible },
                    onSwipeUpForInfo = { showInfoSheet = true },
                )
            }

            AnimatedVisibility(
                visible = chromeVisible,
                enter = fadeIn(),
                exit = fadeOut(),
                modifier = Modifier.align(Alignment.TopCenter),
            ) {
                ViewerTopBar(
                    photo = currentPhoto,
                    index = currentIndex,
                    total = photos.size,
                    onBack = onDismiss,
                    onOpenInfo = { showInfoSheet = true },
                )
            }

            AnimatedVisibility(
                visible = chromeVisible,
                enter = fadeIn(),
                exit = fadeOut(),
                modifier = Modifier.align(Alignment.BottomCenter),
            ) {
                ViewerBottomBar(
                    photo = currentPhoto,
                    onOpenInfo = { showInfoSheet = true },
                    onEditLocation = { onEditLocation(currentPhoto) },
                    onClearLocation = if (
                        onRequestClearLocation != null &&
                        currentPhoto.latitude != null &&
                        currentPhoto.longitude != null
                    ) {
                        { onRequestClearLocation(currentPhoto) }
                    } else {
                        null
                    },
                    onDelete = onRequestDelete?.let { callback -> { callback(currentPhoto) } },
                )
            }
        }

        if (showInfoSheet) {
            ModalBottomSheet(onDismissRequest = { showInfoSheet = false }) {
                PhotoInfoSheetContent(
                    journal = journal,
                    photo = currentPhoto,
                    onEditLocation = {
                        showInfoSheet = false
                        onEditLocation(currentPhoto)
                    },
                    onClearLocation = if (
                        onRequestClearLocation != null &&
                        currentPhoto.latitude != null &&
                        currentPhoto.longitude != null
                    ) {
                        {
                            showInfoSheet = false
                            onRequestClearLocation(currentPhoto)
                        }
                    } else {
                        null
                    },
                )
            }
        }
    }
}

@Composable
private fun ZoomablePhotoPage(
    photo: TripPhoto,
    isCurrentPage: Boolean,
    onZoomChanged: (Boolean) -> Unit,
    onSingleTap: () -> Unit,
    onSwipeUpForInfo: () -> Unit,
) {
    val context = LocalContext.current
    val highRes by key(photo.id, photo.sourceUri) {
        produceState(
            initialValue = if (photo.needsOriginal) null else viewerBitmapCache.get(photo.id)?.asImageBitmap(),
            photo.id,
            photo.sourceUri,
        ) {
            if (value == null && !photo.needsOriginal) {
                val decoded = decodePhotoViewerBitmap(context, photo.sourceUri)
                if (decoded != null) {
                    viewerBitmapCache.put(photo.id, decoded)
                    value = decoded.asImageBitmap()
                }
            }
        }
    }

    var scale by remember(photo.id) { mutableFloatStateOf(1f) }
    var offset by remember(photo.id) { mutableStateOf(Offset.Zero) }
    var viewport by remember { mutableStateOf(IntSize.Zero) }

    LaunchedEffect(isCurrentPage) {
        if (!isCurrentPage && scale != 1f) {
            scale = 1f
            offset = Offset.Zero
        }
    }
    LaunchedEffect(scale, isCurrentPage) {
        if (isCurrentPage) onZoomChanged(scale > 1.01f)
    }

    fun clampOffset(candidate: Offset, targetScale: Float): Offset {
        if (targetScale <= 1f || viewport.width == 0 || viewport.height == 0) return Offset.Zero
        val maxX = (viewport.width * (targetScale - 1f)) / 2f
        val maxY = (viewport.height * (targetScale - 1f)) / 2f
        return Offset(
            x = candidate.x.coerceIn(-maxX, maxX),
            y = candidate.y.coerceIn(-maxY, maxY),
        )
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .onSizeChanged { viewport = it }
            .pointerInput(photo.id) {
                detectTapGestures(
                    onTap = { onSingleTap() },
                    onDoubleTap = { tap ->
                        if (scale > 1.05f) {
                            scale = 1f
                            offset = Offset.Zero
                        } else {
                            val target = 2.5f
                            val center = Offset(viewport.width / 2f, viewport.height / 2f)
                            val desired = (center - tap) * (target - 1f)
                            scale = target
                            offset = clampOffset(desired, target)
                        }
                    },
                )
            }
            .pointerInput(photo.id) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false)
                    var verticalDragAccum = 0f
                    var horizontalDragAccum = 0f
                    var multiTouch = false
                    var infoTriggered = false
                    do {
                        val event = awaitPointerEvent()
                        val pressedCount = event.changes.count { it.pressed }
                        if (pressedCount >= 2) multiTouch = true

                        val zoomChange = event.calculateZoom()
                        val panChange = event.calculatePan()

                        if (multiTouch || scale > 1.01f) {
                            val newScale = (scale * zoomChange).coerceIn(1f, 4f)
                            val newOffset = clampOffset(offset + panChange, newScale)
                            scale = newScale
                            offset = newOffset
                            event.changes.forEach { change ->
                                if (change.positionChanged()) change.consume()
                            }
                        } else if (pressedCount == 1) {
                            horizontalDragAccum += abs(panChange.x)
                            verticalDragAccum += panChange.y
                            // Clear upward swipe opens Google Photos-style details sheet without interfering with HorizontalPager.
                            if (
                                !infoTriggered &&
                                verticalDragAccum < -140f &&
                                abs(verticalDragAccum) > horizontalDragAccum * 1.4f
                            ) {
                                infoTriggered = true
                                onSwipeUpForInfo()
                            }
                        }
                    } while (event.changes.any { it.pressed })
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        val transformModifier = Modifier
            .fillMaxSize()
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
                translationX = offset.x
                translationY = offset.y
            }

        val fullBitmap = highRes
        if (photo.needsOriginal && !photo.isThumbnailOnly) {
            Column(
                modifier = Modifier.padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                PhotoThumbnail(photo)
                Text(stringResource(R.string.backup_photo_pending), color = Color.White)
                Text(stringResource(R.string.backup_photo_reconnect), color = Color.White)
            }
        } else if (fullBitmap != null) {
            Image(
                bitmap = fullBitmap,
                contentDescription = rememberJournalDates().capture(photo.capturedAtText, seconds = true)
                    ?: stringResource(R.string.photo_date_unknown),
                contentScale = ContentScale.Fit,
                modifier = transformModifier,
            )
        } else {
            PhotoThumbnail(
                photo = photo,
                modifier = transformModifier,
                shape = RectangleShape,
                contentScale = ContentScale.Fit,
            )
        }
    }
}

@Composable
private fun ViewerTopBar(
    photo: TripPhoto,
    index: Int,
    total: Int,
    onBack: () -> Unit,
    onOpenInfo: () -> Unit,
) {
    val headerDate = rememberJournalDates().capture(photo.capturedAtText)

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .background(
                Brush.verticalGradient(
                    listOf(Color.Black.copy(alpha = 0.72f), Color.Black.copy(alpha = 0.35f), Color.Transparent),
                ),
            )
            .statusBarsPadding()
            .padding(horizontal = 4.dp, vertical = 6.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onBack) {
                Icon(
                    painterResource(R.drawable.ic_back),
                    contentDescription = stringResource(R.string.back),
                    tint = Color.White,
                )
            }
            Column(
                modifier = Modifier.weight(1f).padding(horizontal = 4.dp),
                verticalArrangement = Arrangement.spacedBy(1.dp),
            ) {
                Text(
                    text = headerDate ?: stringResource(R.string.photo_date_unknown),
                    style = MaterialTheme.typography.titleMedium,
                    color = Color.White,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = stringResource(R.string.photo_viewer_counter, index + 1, total),
                    style = MaterialTheme.typography.labelSmall,
                    color = Color.White.copy(alpha = 0.78f),
                )
            }
            IconButton(onClick = onOpenInfo) {
                Icon(
                    painterResource(R.drawable.ic_info),
                    contentDescription = stringResource(R.string.photo_viewer_info),
                    tint = Color.White,
                )
            }
        }
    }
}

@Composable
internal fun ViewerBottomBar(
    photo: TripPhoto,
    onOpenInfo: () -> Unit,
    onEditLocation: () -> Unit,
    onClearLocation: (() -> Unit)?,
    onDelete: (() -> Unit)?,
) {
    val hasLocation = photo.latitude != null && photo.longitude != null
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .background(
                Brush.verticalGradient(
                    listOf(Color.Transparent, Color.Black.copy(alpha = 0.55f), Color.Black.copy(alpha = 0.82f)),
                ),
            )
            .navigationBarsPadding()
            .padding(horizontal = 8.dp, vertical = 10.dp),
    ) {
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            maxItemsInEachRow = if (LocalDensity.current.fontScale > 1.3f) 2 else 4,
        ) {
            ViewerActionButton(
                iconRes = R.drawable.ic_info,
                label = stringResource(R.string.photo_viewer_info),
                onClick = onOpenInfo,
            )
            ViewerActionButton(
                iconRes = R.drawable.ic_location,
                label = stringResource(
                    if (hasLocation) R.string.photo_viewer_location else R.string.photo_location_missing,
                ),
                onClick = onEditLocation,
            )
            if (onClearLocation != null) {
                ViewerActionButton(
                    iconRes = R.drawable.ic_location_off,
                    label = stringResource(R.string.photo_viewer_clear_location),
                    onClick = onClearLocation,
                )
            }
            if (onDelete != null) {
                ViewerActionButton(
                    iconRes = R.drawable.ic_delete,
                    label = stringResource(R.string.photo_viewer_delete),
                    onClick = onDelete,
                )
            }
        }
    }
}

@Composable
private fun RowScope.ViewerActionButton(
    iconRes: Int,
    label: String,
    onClick: () -> Unit,
) {
    Column(
        modifier = Modifier
            .weight(1f)
            .clip(MaterialTheme.shapes.medium)
            .clickable(role = Role.Button, onClick = onClick)
            .widthIn(min = 48.dp)
            .heightIn(min = 52.dp)
            .padding(horizontal = 4.dp, vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Icon(
            painterResource(iconRes),
            contentDescription = null,
            tint = Color.White,
            modifier = Modifier.size(22.dp),
        )
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = Color.White,
            textAlign = TextAlign.Center,
        )
    }
}

@Composable
private fun PhotoInfoSheetContent(
    journal: PhotoJournalActions,
    photo: TripPhoto,
    onEditLocation: () -> Unit,
    onClearLocation: (() -> Unit)?,
) {
    val context = LocalContext.current
    val infoState by key(photo.id, photo.sourceUri) {
        produceState<PhotoDetailedInfo?>(initialValue = null, photo.id, photo.sourceUri) {
            if (!photo.needsOriginal) value = loadPhotoDetailedInfo(context, photo)
        }
    }

    val timeTitle = rememberJournalDates().capture(photo.capturedAtText, includeWeekday = true, seconds = true)
    var editingNote by rememberSaveable(photo.id) { mutableStateOf(false) }
    if (editingNote) PhotoNoteDialog(photo, journal) { editingNote = false }

    val timeSubtitle = buildList {
        when (photo.captureTimeSource) {
            CaptureTimeSource.EXIF.name -> add(stringResource(R.string.photo_info_time_exif))
            CaptureTimeSource.MEDIA.name -> add(stringResource(R.string.photo_info_time_media))
        }
        if (photo.capturedAtText != null && !photo.captureOffsetKnown) {
            add(stringResource(R.string.photo_zone_unknown))
        }
    }.joinToString(" · ")

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .navigationBarsPadding()
            .padding(start = 20.dp, end = 20.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Text(
            text = stringResource(R.string.photo_info_title),
            style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.SemiBold),
        )

        // 1. Capture Time section
        InfoSectionRow(
            iconRes = R.drawable.ic_calendar,
            title = timeTitle ?: stringResource(R.string.photo_date_unknown),
            subtitle = timeSubtitle.ifEmpty { null },
        )

        HorizontalDivider()

        photo.note?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
        if (journal.coverId == photo.id) Text(stringResource(R.string.current_cover))
        OutlinedButton(onClick = { editingNote = true }) { Text(stringResource(R.string.photo_journal)) }
        HorizontalDivider()

        // 2. File & Camera EXIF section
        val info = infoState
        if (photo.needsOriginal) {
            InfoSectionRow(
                iconRes = R.drawable.ic_photo,
                title = stringResource(
                    if (photo.isThumbnailOnly) R.string.backup_photo_thumbnail else R.string.backup_photo_pending,
                ),
                subtitle = stringResource(R.string.backup_photo_reconnect),
            )
        } else if (info == null) {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = stringResource(R.string.photo_info_loading),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            }
        } else {
            val fileSpecParts = buildList {
                if (info.width != null && info.height != null) {
                    val mp = (info.width.toDouble() * info.height.toDouble()) / 1_000_000.0
                    if (mp >= 0.1) add(stringResource(R.string.photo_info_megapixels, mp))
                    add("${info.width} × ${info.height}")
                }
                formatPhotoFileSize(info.sizeBytes)?.let(::add)
            }
            InfoSectionRow(
                iconRes = R.drawable.ic_photo,
                title = info.displayName ?: stringResource(R.string.photo_info_file_fallback),
                subtitle = fileSpecParts.joinToString(" · ").ifEmpty { null },
            )

            if (info.hasCameraDetails) {
                val cameraSpecs = listOfNotNull(
                    info.aperture,
                    info.shutterSpeed,
                    info.focalLength,
                    info.iso,
                ).joinToString(" · ")
                InfoSectionRow(
                    iconRes = R.drawable.ic_camera,
                    title = info.cameraModel ?: stringResource(R.string.photo_info_camera_section),
                    subtitle = cameraSpecs.ifEmpty { null },
                )
            }
        }

        HorizontalDivider()

        // 3. Location section
        val lat = photo.latitude
        val lon = photo.longitude
        val hasLocation = lat != null && lon != null
        val isManual = photo.manualLatitude != null && photo.manualLongitude != null
        InfoSectionRow(
            iconRes = if (hasLocation) R.drawable.ic_location else R.drawable.ic_location_off,
            title = if (hasLocation) {
                stringResource(R.string.photo_coordinates, lat, lon)
            } else {
                stringResource(R.string.photo_location_unknown)
            },
            subtitle = if (hasLocation) {
                stringResource(
                    if (isManual) R.string.photo_info_location_manual else R.string.photo_info_location_original,
                )
            } else {
                stringResource(R.string.photo_info_location_section)
            },
        )
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = onEditLocation) {
                Text(
                    stringResource(
                        if (hasLocation) R.string.photo_edit_location else R.string.photo_location_missing,
                    ),
                )
            }
            if (onClearLocation != null) {
                OutlinedButton(onClick = onClearLocation) {
                    Text(stringResource(R.string.photo_clear_location))
                }
            }
        }
    }
}

@Composable
private fun InfoSectionRow(
    iconRes: Int,
    title: String,
    subtitle: String?,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(14.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Icon(
            painterResource(iconRes),
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 2.dp).size(22.dp),
        )
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyLarge,
            )
            if (!subtitle.isNullOrBlank()) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}
