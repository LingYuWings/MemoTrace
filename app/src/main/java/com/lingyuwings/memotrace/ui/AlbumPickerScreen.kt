package com.lingyuwings.memotrace.ui

import android.content.ActivityNotFoundException
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.provider.Settings
import android.util.LruCache
import android.util.Size
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.lingyuwings.memotrace.R
import com.lingyuwings.memotrace.photo.LibraryAccess
import com.lingyuwings.memotrace.photo.LibraryImage
import com.lingyuwings.memotrace.photo.MediaAccess
import com.lingyuwings.memotrace.photo.loadLibraryImages
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * In-app photo library browser. Unlike the system photo picker, URIs selected here are
 * MediaStore items that the importer can open with setRequireOriginal() to keep EXIF GPS.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AlbumPickerScreen(
    remaining: Int,
    onConfirm: (List<Uri>) -> Unit,
    onUseSystemPicker: () -> Unit,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    var access by remember { mutableStateOf(MediaAccess.libraryAccess(context)) }
    var locationGranted by remember { mutableStateOf(MediaAccess.canReadOriginalLocation(context)) }
    var reloadKey by remember { mutableIntStateOf(0) }
    var requested by rememberSaveable { mutableStateOf(false) }
    var denied by rememberSaveable { mutableStateOf(false) }
    var selected by rememberSaveable { mutableStateOf(emptyList<Long>()) }

    fun refreshAccess() {
        access = MediaAccess.libraryAccess(context)
        locationGranted = MediaAccess.canReadOriginalLocation(context)
        reloadKey++
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) {
        refreshAccess()
        denied = access == LibraryAccess.None
    }
    val requestAccess: () -> Unit = {
        requested = true
        permissionLauncher.launch(MediaAccess.requestedPermissions())
    }
    val openSettings: () -> Unit = {
        val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null))
        try {
            context.startActivity(intent)
        } catch (_: ActivityNotFoundException) {
            Toast.makeText(context, R.string.album_permission_denied, Toast.LENGTH_LONG).show()
        }
    }

    // Pick up permission changes made in system settings or the partial-access selector.
    LifecycleResumeEffect(Unit) {
        refreshAccess()
        onPauseOrDispose {}
    }
    LaunchedEffect(Unit) {
        if (!requested && !MediaAccess.hasAllAccess(context)) requestAccess()
    }

    val images by produceState<List<LibraryImage>?>(initialValue = null, access, reloadKey) {
        value = if (access == LibraryAccess.None) emptyList() else loadLibraryImages(context)
    }
    val visibleIds = images?.mapTo(HashSet()) { it.id }
    val chosen = if (visibleIds == null) selected else selected.filter { it in visibleIds }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        if (chosen.isEmpty()) stringResource(R.string.album_title)
                        else stringResource(R.string.album_selected, chosen.size),
                    )
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(painterResource(R.drawable.ic_back), contentDescription = stringResource(R.string.back))
                    }
                },
                actions = {
                    TextButton(
                        onClick = {
                            val byId = images.orEmpty().associateBy { it.id }
                            onConfirm(chosen.mapNotNull { byId[it]?.uri })
                        },
                        enabled = chosen.isNotEmpty(),
                    ) {
                        Text(
                            if (chosen.isEmpty()) stringResource(R.string.album_add)
                            else stringResource(R.string.album_add_count, chosen.size),
                        )
                    }
                },
            )
        },
    ) { insets ->
        Column(Modifier.padding(insets).fillMaxSize()) {
            if (access == LibraryAccess.None) {
                PermissionRequest(
                    denied = denied,
                    onGrant = requestAccess,
                    onOpenSettings = openSettings,
                    onUseSystemPicker = onUseSystemPicker,
                )
                return@Column
            }
            if (access == LibraryAccess.Partial) {
                AccessNotice(stringResource(R.string.album_partial), stringResource(R.string.album_partial_action), requestAccess)
            }
            if (!locationGranted) {
                AccessNotice(
                    stringResource(R.string.album_location_missing),
                    stringResource(R.string.album_location_action),
                    if (requested) openSettings else requestAccess,
                )
            }
            if (remaining <= 0) {
                Text(
                    stringResource(R.string.album_full),
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                )
            }
            val list = images
            when {
                list == null -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        CircularProgressIndicator()
                        Text(stringResource(R.string.album_loading), modifier = Modifier.padding(top = 12.dp))
                    }
                }
                list.isEmpty() -> Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
                    Text(stringResource(R.string.album_empty), textAlign = TextAlign.Center)
                }
                else -> LazyVerticalGrid(
                    columns = GridCells.Adaptive(minSize = 104.dp),
                    contentPadding = PaddingValues(4.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                    modifier = Modifier.weight(1f),
                ) {
                    items(list, key = { it.id }) { image ->
                        val selectedNow = image.id in chosen
                        AlbumCell(
                            image = image,
                            isSelected = selectedNow,
                            onToggle = {
                                selected = if (selectedNow) {
                                    chosen - image.id
                                } else if (chosen.size >= remaining) {
                                    Toast.makeText(
                                        context,
                                        if (remaining <= 0) context.getString(R.string.album_full)
                                        else context.getString(R.string.album_limit, remaining),
                                        Toast.LENGTH_SHORT,
                                    ).show()
                                    chosen
                                } else {
                                    chosen + image.id
                                }
                            },
                        )
                    }
                }
            }
            TextButton(
                onClick = onUseSystemPicker,
                modifier = Modifier.padding(horizontal = 8.dp),
            ) { Text(stringResource(R.string.album_use_system_picker)) }
        }
    }
}

@Composable
private fun PermissionRequest(
    denied: Boolean,
    onGrant: () -> Unit,
    onOpenSettings: () -> Unit,
    onUseSystemPicker: () -> Unit,
) {
    Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(stringResource(R.string.album_permission_title), style = MaterialTheme.typography.titleLarge)
            Text(
                stringResource(R.string.album_permission_description),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
            if (denied) {
                Text(
                    stringResource(R.string.album_permission_denied),
                    color = MaterialTheme.colorScheme.error,
                    textAlign = TextAlign.Center,
                )
            }
            Button(onClick = onGrant, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.album_permission_grant))
            }
            OutlinedButton(onClick = onOpenSettings, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.album_permission_settings))
            }
            TextButton(onClick = onUseSystemPicker) { Text(stringResource(R.string.album_use_system_picker)) }
        }
    }
}

@Composable
private fun AccessNotice(message: String, action: String, onAction: () -> Unit) {
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer),
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
    ) {
        Row(
            modifier = Modifier.padding(start = 16.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(message, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
            TextButton(onClick = onAction) { Text(action) }
        }
    }
}

private val dateFormatter = DateTimeFormatter.ofPattern("yyyy年M月d日 HH:mm")

@Composable
private fun AlbumCell(image: LibraryImage, isSelected: Boolean, onToggle: () -> Unit) {
    val context = LocalContext.current
    val description = image.takenAtMillis?.let {
        stringResource(
            R.string.album_photo_description,
            dateFormatter.format(Instant.ofEpochMilli(it).atZone(ZoneId.systemDefault())),
        )
    } ?: stringResource(R.string.album_photo_date_unknown)
    val thumbnail by produceState(initialValue = thumbnailCache.get(image.id)?.asImageBitmap(), image.id) {
        if (value == null) value = loadLibraryThumbnail(context, image)
    }
    Box(
        Modifier
            .aspectRatio(1f)
            .clip(MaterialTheme.shapes.small)
            .toggleable(value = isSelected, role = Role.Checkbox, onValueChange = { onToggle() })
            .semantics { contentDescription = description },
    ) {
        val bitmap = thumbnail
        if (bitmap != null) {
            Image(bitmap, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
        } else {
            Surface(color = MaterialTheme.colorScheme.surfaceVariant, modifier = Modifier.fillMaxSize()) {}
        }
        if (isSelected) {
            Box(
                Modifier
                    .fillMaxSize()
                    .border(3.dp, MaterialTheme.colorScheme.primary, MaterialTheme.shapes.small)
                    .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.18f)),
            )
        }
        Box(
            Modifier
                .align(Alignment.TopEnd)
                .padding(6.dp)
                .size(24.dp)
                .clip(CircleShape)
                .background(
                    if (isSelected) MaterialTheme.colorScheme.primary
                    else MaterialTheme.colorScheme.surface.copy(alpha = 0.6f),
                )
                .border(1.5.dp, MaterialTheme.colorScheme.onPrimary, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            if (isSelected) {
                Icon(
                    painterResource(R.drawable.ic_check),
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onPrimary,
                    modifier = Modifier.size(16.dp),
                )
            }
        }
    }
}

private val thumbnailCache = object : LruCache<Long, Bitmap>(24 * 1024 * 1024) {
    override fun sizeOf(key: Long, value: Bitmap): Int = value.allocationByteCount
}

private suspend fun loadLibraryThumbnail(context: android.content.Context, image: LibraryImage): ImageBitmap? =
    withContext(Dispatchers.IO) {
        try {
            context.contentResolver.loadThumbnail(image.uri, Size(256, 256), null)
                .also { thumbnailCache.put(image.id, it) }
                .asImageBitmap()
        } catch (_: IOException) {
            null
        } catch (_: RuntimeException) {
            null
        }
    }
