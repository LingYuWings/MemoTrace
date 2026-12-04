package com.lingyuwings.memotrace.ui

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.lingyuwings.memotrace.R
import com.lingyuwings.memotrace.photo.TripPhoto
import com.lingyuwings.memotrace.photo.photoThumbnailFile
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PhotoTimeline(photos: List<TripPhoto>, onEditLocation: (TripPhoto) -> Unit) {
    if (photos.isEmpty()) {
        Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.trip_timeline_empty), style = MaterialTheme.typography.titleLarge)
                Text(stringResource(R.string.photo_empty_description), color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        return
    }

    val groups = remember(photos) { groupPhotosByDay(photos) }
    var viewingPhotoId by rememberSaveable { mutableStateOf<Long?>(null) }

    LazyVerticalGrid(
        columns = GridCells.Adaptive(minSize = 104.dp),
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 12.dp, top = 8.dp, end = 12.dp, bottom = 24.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        groups.forEachIndexed { index, group ->
            item(
                key = "day-${group.date?.toString() ?: "unknown"}",
                span = { GridItemSpan(maxLineSpan) },
                contentType = "day_header",
            ) {
                DaySectionHeader(
                    title = group.date?.let(::formatPhotoDayHeading) ?: stringResource(R.string.photo_date_unknown),
                    count = group.photos.size,
                    topPadding = if (index == 0) 4.dp else 16.dp,
                )
            }
            items(
                items = group.photos,
                key = { it.id },
                contentType = { "photo_tile" },
            ) { photo ->
                AlbumPhotoTile(
                    photo = photo,
                    onClick = { viewingPhotoId = photo.id },
                )
            }
        }
    }

    val viewingPhoto = photos.firstOrNull { it.id == viewingPhotoId }
    if (viewingPhoto != null) {
        ModalBottomSheet(onDismissRequest = { viewingPhotoId = null }) {
            PhotoDetailContent(
                photo = viewingPhoto,
                onEditLocation = {
                    viewingPhotoId = null
                    onEditLocation(viewingPhoto)
                },
                onClose = { viewingPhotoId = null },
            )
        }
    }
}

@Composable
private fun DaySectionHeader(title: String, count: Int, topPadding: Dp) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 4.dp, end = 4.dp, top = topPadding, bottom = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleMedium,
            modifier = Modifier.weight(1f).semantics { heading() },
        )
        Text(
            text = stringResource(R.string.photo_day_count, count),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun AlbumPhotoTile(photo: TripPhoto, onClick: () -> Unit) {
    val hasLocation = photo.latitude != null && photo.longitude != null
    val shortTime = formatPhotoTimeShort(photo.capturedAtText)
    val timeDescription = photo.capturedAtText ?: stringResource(R.string.photo_date_unknown)
    val description = stringResource(
        if (hasLocation) R.string.photo_tile_description_located else R.string.photo_tile_description_unlocated,
        timeDescription,
    )
    val shape = MaterialTheme.shapes.small

    Box(
        modifier = Modifier
            .aspectRatio(1f)
            .clip(shape)
            .clickable(
                role = Role.Button,
                onClickLabel = stringResource(R.string.photo_detail_open),
                onClick = onClick,
            )
            .semantics { contentDescription = description },
    ) {
        PhotoThumbnail(photo = photo, modifier = Modifier.fillMaxSize(), shape = shape)
        Box(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.62f))))
                .padding(start = 6.dp, end = 6.dp, top = 12.dp, bottom = 4.dp),
        ) {
            Text(
                text = shortTime ?: stringResource(R.string.photo_date_unknown),
                style = MaterialTheme.typography.labelSmall,
                color = Color.White,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.clearAndSetSemantics {},
            )
        }
        if (!hasLocation) {
            Surface(
                color = MaterialTheme.colorScheme.errorContainer,
                contentColor = MaterialTheme.colorScheme.onErrorContainer,
                shape = MaterialTheme.shapes.extraSmall,
                modifier = Modifier.align(Alignment.TopEnd).padding(6.dp),
            ) {
                Text(
                    text = stringResource(R.string.photo_location_badge_missing),
                    style = MaterialTheme.typography.labelSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp).clearAndSetSemantics {},
                )
            }
        }
    }
}

@Composable
private fun PhotoDetailContent(
    photo: TripPhoto,
    onEditLocation: () -> Unit,
    onClose: () -> Unit,
) {
    val lat = photo.latitude
    val lon = photo.longitude
    val previewShape = MaterialTheme.shapes.large
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(start = 20.dp, end = 20.dp, bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Surface(
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            shape = previewShape,
            modifier = Modifier.fillMaxWidth().aspectRatio(4f / 3f),
        ) {
            PhotoThumbnail(
                photo = photo,
                modifier = Modifier.fillMaxSize(),
                shape = previewShape,
                contentScale = ContentScale.Fit,
            )
        }
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                text = photo.capturedAtText ?: stringResource(R.string.photo_date_unknown),
                style = MaterialTheme.typography.titleMedium,
            )
            if (photo.capturedAtText != null && !photo.captureOffsetKnown) {
                Text(
                    text = stringResource(R.string.photo_zone_unknown),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (lat != null && lon != null) {
                Text(
                    text = stringResource(R.string.photo_coordinates, lat, lon),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                Text(
                    text = stringResource(R.string.photo_location_unknown),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error,
                )
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Button(onClick = onEditLocation, modifier = Modifier.weight(1f)) {
                Text(
                    stringResource(
                        if (lat == null || lon == null) R.string.photo_location_missing else R.string.photo_edit_location,
                    ),
                )
            }
            TextButton(onClick = onClose) {
                Text(stringResource(R.string.photo_detail_close))
            }
        }
    }
}

private val photoThumbnailCache = object : LruCache<String, Bitmap>(24 * 1024 * 1024) {
    override fun sizeOf(key: String, value: Bitmap): Int = value.allocationByteCount
}

@Composable
internal fun PhotoThumbnail(
    photo: TripPhoto,
    modifier: Modifier = Modifier.size(88.dp),
    shape: Shape = MaterialTheme.shapes.medium,
    contentScale: ContentScale = ContentScale.Crop,
) {
    val context = LocalContext.current
    val image by produceState(
        initialValue = photoThumbnailCache.get(photo.thumbnailFileName)?.asImageBitmap(),
        photo.thumbnailFileName,
    ) {
        if (value == null) {
            value = withContext(Dispatchers.IO) {
                BitmapFactory.decodeFile(photoThumbnailFile(context, photo.thumbnailFileName).path)?.also {
                    photoThumbnailCache.put(photo.thumbnailFileName, it)
                }?.asImageBitmap()
            }
        }
    }
    Box(modifier.clip(shape), contentAlignment = Alignment.Center) {
        val bitmap = image
        if (bitmap != null) {
            Image(bitmap, contentDescription = null, modifier = Modifier.fillMaxSize(), contentScale = contentScale)
        } else {
            Surface(color = MaterialTheme.colorScheme.surfaceVariant, modifier = Modifier.fillMaxSize()) {}
        }
    }
}

@Composable
internal fun PhotoImportStatus(state: PhotoImportState?) {
    val modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)
        .semantics { liveRegion = LiveRegionMode.Polite }
    when (state) {
        PhotoImportState.Running -> Column(modifier.fillMaxWidth()) {
            Text(stringResource(R.string.photo_importing))
            LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 6.dp))
        }
        is PhotoImportState.Completed -> {
            val result = state.result
            Column(modifier) {
                Text(
                    stringResource(R.string.photo_import_summary, result.added, result.skipped, result.failed),
                    style = MaterialTheme.typography.bodySmall,
                )
                if (result.unsupported > 0) Text(stringResource(R.string.photo_import_unsupported, result.unsupported))
                if (result.unreadable > 0) Text(stringResource(R.string.photo_import_unreadable, result.unreadable))
                if (result.saveFailed > 0) Text(stringResource(R.string.photo_import_save_failed, result.saveFailed))
                if (result.overLimit > 0) Text(stringResource(R.string.photo_import_over_limit, result.overLimit))
                if (result.locationRestricted > 0) {
                    Text(
                        stringResource(R.string.photo_import_location_restricted, result.locationRestricted),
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

@Composable
internal fun PhotoLocationDialog(
    photo: TripPhoto,
    onDismiss: () -> Unit,
    onSave: suspend (PhotoLocation) -> Unit,
) {
    var latitude by rememberSaveable(photo.id) { mutableStateOf(photo.latitude?.toString().orEmpty()) }
    var longitude by rememberSaveable(photo.id) { mutableStateOf(photo.longitude?.toString().orEmpty()) }
    var saving by remember(photo.id) { mutableStateOf(false) }
    var failed by rememberSaveable(photo.id) { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val location = parsePhotoLocation(latitude, longitude)

    AlertDialog(
        onDismissRequest = { if (!saving) onDismiss() },
        title = { Text(stringResource(R.string.photo_edit_location)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.photo_wgs84))
                OutlinedTextField(latitude, { latitude = it }, label = { Text(stringResource(R.string.photo_latitude)) }, singleLine = true, enabled = !saving)
                OutlinedTextField(longitude, { longitude = it }, label = { Text(stringResource(R.string.photo_longitude)) }, singleLine = true, enabled = !saving)
                if (failed) Text(stringResource(R.string.photo_location_save_failed), color = MaterialTheme.colorScheme.error)
            }
        },
        confirmButton = {
            Button(
                enabled = !saving && location != null,
                onClick = {
                    if (!saving && location != null) {
                        saving = true
                        failed = false
                        scope.launch {
                            try {
                                onSave(location)
                                onDismiss()
                            } catch (cancelled: CancellationException) {
                                throw cancelled
                            } catch (_: Exception) {
                                failed = true
                            } finally {
                                saving = false
                            }
                        }
                    }
                },
            ) { Text(stringResource(R.string.save)) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, enabled = !saving) { Text(stringResource(R.string.cancel)) }
        },
    )
}
