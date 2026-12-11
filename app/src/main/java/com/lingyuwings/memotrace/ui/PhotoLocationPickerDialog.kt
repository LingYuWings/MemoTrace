package com.lingyuwings.memotrace.ui

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.lingyuwings.memotrace.R
import com.lingyuwings.memotrace.map.AMAP_SDK_INCLUDED
import com.lingyuwings.memotrace.map.AmapLocationPickerView
import com.lingyuwings.memotrace.map.GoogleTileSessionManager
import com.lingyuwings.memotrace.map.GoogleTileSessionState
import com.lingyuwings.memotrace.map.MapProvider
import com.lingyuwings.memotrace.map.OsmLocationPickerView
import com.lingyuwings.memotrace.map.PhotoPlaceGroup
import com.lingyuwings.memotrace.map.Wgs84
import com.lingyuwings.memotrace.map.distanceBetween
import com.lingyuwings.memotrace.map.rememberNetworkAvailable
import com.lingyuwings.memotrace.photo.TripPhoto
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

private val DEFAULT_PICKER_OVERVIEW = Wgs84(35.0, 104.0)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PhotoLocationPickerDialog(
    targets: List<TripPhoto>,
    allPhotos: List<TripPhoto>,
    groups: List<PhotoPlaceGroup>,
    onlineMapEnabled: Boolean,
    mapProvider: MapProvider,
    apiKey: String,
    onDismiss: () -> Unit,
    onSave: suspend (PhotoLocation) -> Unit,
    onClearLocations: (suspend () -> Unit)? = null,
) {
    if (targets.isEmpty()) return

    val targetKey = remember(targets) { targets.map { it.id }.joinToString(",") }
    val resolvedInitial = remember(targetKey, allPhotos.size, groups.size) {
        resolveInitialPickerLocation(targets, allPhotos, groups)
    }
    val initialCenter = resolvedInitial ?: DEFAULT_PICKER_OVERVIEW
    val initialZoom = if (resolvedInitial != null) 15.0 else 4.5
    val anyTargetHasLocation = remember(targets) { targets.any { it.latitude != null && it.longitude != null } }

    var pickedWgs84 by remember(targetKey) { mutableStateOf(initialCenter) }
    var externalTarget by remember(targetKey) { mutableStateOf(initialCenter) }
    var moveNonce by remember(targetKey) { mutableIntStateOf(0) }
    var latitudeText by rememberSaveable(targetKey) { mutableStateOf(formatPhotoCoordinate(initialCenter.latitude)) }
    var longitudeText by rememberSaveable(targetKey) { mutableStateOf(formatPhotoCoordinate(initialCenter.longitude)) }
    var manualExpanded by rememberSaveable(targetKey) { mutableStateOf(false) }
    var amapFailed by remember(targetKey, mapProvider, apiKey) { mutableStateOf(false) }
    var saving by remember(targetKey) { mutableStateOf(false) }
    var failed by rememberSaveable(targetKey) { mutableStateOf(false) }

    val scope = rememberCoroutineScope()
    val online = rememberNetworkAvailable()
    val useAmap = AMAP_SDK_INCLUDED &&
        onlineMapEnabled &&
        mapProvider == MapProvider.Amap &&
        apiKey.isNotBlank() &&
        online &&
        !amapFailed
    val useGoogle = onlineMapEnabled && mapProvider == MapProvider.Google && apiKey.isNotBlank() && online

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

    val parsedLocation = if (manualExpanded) {
        parsePhotoLocation(latitudeText, longitudeText)
    } else {
        PhotoLocation(pickedWgs84.latitude, pickedWgs84.longitude)
    }

    fun applyCoordinateFromMap(point: Wgs84) {
        pickedWgs84 = point
        latitudeText = formatPhotoCoordinate(point.latitude)
        longitudeText = formatPhotoCoordinate(point.longitude)
        failed = false
    }

    fun jumpToCoordinate(point: Wgs84) {
        pickedWgs84 = point
        externalTarget = point
        latitudeText = formatPhotoCoordinate(point.latitude)
        longitudeText = formatPhotoCoordinate(point.longitude)
        moveNonce++
        failed = false
    }

    val titleText = when {
        targets.size > 1 -> stringResource(R.string.photo_batch_location_title, targets.size)
        anyTargetHasLocation -> stringResource(R.string.photo_edit_location)
        else -> stringResource(R.string.photo_location_missing)
    }

    Dialog(
        onDismissRequest = { if (!saving) onDismiss() },
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false,
        ),
    ) {
        Scaffold(
            modifier = Modifier.fillMaxSize(),
            topBar = {
                TopAppBar(
                    title = {
                        Text(
                            text = titleText,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    },
                    navigationIcon = {
                        IconButton(enabled = !saving, onClick = onDismiss) {
                            Icon(
                                painter = painterResource(R.drawable.ic_close),
                                contentDescription = stringResource(R.string.cancel),
                            )
                        }
                    },
                    actions = {
                        Button(
                            enabled = !saving && parsedLocation != null,
                            modifier = Modifier.padding(end = 8.dp),
                            onClick = {
                                val targetLocation = parsedLocation ?: return@Button
                                saving = true
                                failed = false
                                scope.launch {
                                    try {
                                        onSave(targetLocation)
                                        onDismiss()
                                    } catch (cancelled: CancellationException) {
                                        throw cancelled
                                    } catch (_: Exception) {
                                        failed = true
                                    } finally {
                                        saving = false
                                    }
                                }
                            },
                        ) {
                            Text(stringResource(R.string.save))
                        }
                    },
                )
            },
        ) { insets ->
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(insets)
                    .imePadding(),
            ) {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                ) {
                    if (useAmap) {
                        AmapLocationPickerView(
                            apiKey = apiKey.trim(),
                            targetWgs84 = externalTarget,
                            moveNonce = moveNonce,
                            initialZoom = initialZoom,
                            groups = groups,
                            onCenterChanged = ::applyCoordinateFromMap,
                            onSelectGroupReference = { jumpToCoordinate(it.center) },
                            onLoadFailed = { amapFailed = true },
                            modifier = Modifier.fillMaxSize(),
                        )
                    } else {
                        OsmLocationPickerView(
                            targetWgs84 = externalTarget,
                            moveNonce = moveNonce,
                            initialZoom = initialZoom,
                            groups = groups,
                            onlineTilesEnabled = onlineMapEnabled && online,
                            onCenterChanged = ::applyCoordinateFromMap,
                            onSelectGroupReference = { jumpToCoordinate(it.center) },
                            tileSource = mapProvider.effectiveFreeTileSource(),
                            googleTileSession = activeGoogleSession,
                            modifier = Modifier.fillMaxSize(),
                        )
                    }

                    Surface(
                        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.9f),
                        shape = CircleShape,
                        shadowElevation = 2.dp,
                        modifier = Modifier
                            .align(Alignment.TopCenter)
                            .padding(top = 10.dp, start = 16.dp, end = 16.dp),
                    ) {
                        Text(
                            text = stringResource(R.string.photo_picker_map_hint),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                        )
                    }
                }

                HorizontalDivider()

                Surface(
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .verticalScroll(rememberScrollState())
                            .navigationBarsPadding()
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        if (groups.isNotEmpty()) {
                            Text(
                                text = stringResource(R.string.photo_picker_reuse_group_heading),
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                groups.forEach { group ->
                                    val label = group.customName
                                        ?: stringResource(R.string.place_group_default_name, group.index)
                                    val isNearGroup = distanceBetween(pickedWgs84, group.center) <= 25.0
                                    FilterChip(
                                        selected = isNearGroup,
                                        enabled = !saving,
                                        onClick = { jumpToCoordinate(group.center) },
                                        label = {
                                            Text(
                                                text = stringResource(
                                                    R.string.photo_picker_group_chip,
                                                    label,
                                                    group.photos.size,
                                                ),
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                        },
                                    )
                                }
                            }
                        }

                        FlowRow(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalArrangement = Arrangement.Center,
                        ) {
                            Text(
                                text = stringResource(
                                    R.string.photo_picker_selected_wgs84,
                                    pickedWgs84.latitude,
                                    pickedWgs84.longitude,
                                ),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.padding(vertical = 10.dp),
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                TextButton(
                                    enabled = !saving,
                                    onClick = { manualExpanded = !manualExpanded },
                                ) {
                                    Text(
                                        stringResource(
                                            if (manualExpanded) R.string.photo_picker_hide_manual
                                            else R.string.photo_picker_manual_input,
                                        ),
                                    )
                                }
                                if (onClearLocations != null && anyTargetHasLocation) {
                                    TextButton(
                                        enabled = !saving,
                                        onClick = {
                                            saving = true
                                            failed = false
                                            scope.launch {
                                                try {
                                                    onClearLocations()
                                                    onDismiss()
                                                } catch (cancelled: CancellationException) {
                                                    throw cancelled
                                                } catch (_: Exception) {
                                                    failed = true
                                                } finally {
                                                    saving = false
                                                }
                                            }
                                        },
                                    ) {
                                        Text(
                                            text = stringResource(R.string.photo_clear_location),
                                            color = MaterialTheme.colorScheme.error,
                                        )
                                    }
                                }
                            }
                        }

                        if (manualExpanded) {
                            Text(
                                text = stringResource(R.string.photo_wgs84),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                OutlinedTextField(
                                    value = latitudeText,
                                    onValueChange = { next ->
                                        latitudeText = next
                                        parsePhotoLocation(next, longitudeText)?.let { valid ->
                                            val wgs = Wgs84(valid.latitude, valid.longitude)
                                            pickedWgs84 = wgs
                                            externalTarget = wgs
                                            moveNonce++
                                        }
                                    },
                                    label = { Text(stringResource(R.string.photo_latitude)) },
                                    singleLine = true,
                                    enabled = !saving,
                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                                    modifier = Modifier.weight(1f),
                                )
                                OutlinedTextField(
                                    value = longitudeText,
                                    onValueChange = { next ->
                                        longitudeText = next
                                        parsePhotoLocation(latitudeText, next)?.let { valid ->
                                            val wgs = Wgs84(valid.latitude, valid.longitude)
                                            pickedWgs84 = wgs
                                            externalTarget = wgs
                                            moveNonce++
                                        }
                                    },
                                    label = { Text(stringResource(R.string.photo_longitude)) },
                                    singleLine = true,
                                    enabled = !saving,
                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                                    modifier = Modifier.weight(1f),
                                )
                            }
                        }

                        if (failed) {
                            Text(
                                text = stringResource(R.string.photo_location_save_failed),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error,
                            )
                        }
                    }
                }
            }
        }
    }
}
