package com.lingyuwings.memotrace.ui

import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.lingyuwings.memotrace.R
import com.lingyuwings.memotrace.photo.TripPhoto
import com.lingyuwings.memotrace.photo.photoThumbnailFile
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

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

    LazyColumn(
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        items(photos, key = { it.id }) { photo ->
            Card(Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier.padding(12.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    PhotoThumbnail(photo)
                    Column(Modifier.weight(1f)) {
                        Text(photo.capturedAtText ?: stringResource(R.string.photo_date_unknown))
                        if (photo.capturedAtText != null && !photo.captureOffsetKnown) {
                            Text(stringResource(R.string.photo_zone_unknown), style = MaterialTheme.typography.bodySmall)
                        }
                        val lat = photo.latitude
                        val lon = photo.longitude
                        if (lat != null && lon != null) {
                            Text(
                                stringResource(R.string.photo_coordinates, lat, lon),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        TextButton(onClick = { onEditLocation(photo) }) {
                            Text(stringResource(if (lat == null || lon == null) R.string.photo_location_missing else R.string.photo_edit_location))
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun PhotoThumbnail(photo: TripPhoto, modifier: Modifier = Modifier.size(88.dp)) {
    val context = LocalContext.current
    val image by produceState<ImageBitmap?>(initialValue = null, photo.thumbnailFileName) {
        value = withContext(Dispatchers.IO) {
            BitmapFactory.decodeFile(photoThumbnailFile(context, photo.thumbnailFileName).path)?.asImageBitmap()
        }
    }
    Box(modifier.clip(MaterialTheme.shapes.medium), contentAlignment = Alignment.Center) {
        val bitmap = image
        if (bitmap != null) {
            Image(bitmap, contentDescription = null, modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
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
