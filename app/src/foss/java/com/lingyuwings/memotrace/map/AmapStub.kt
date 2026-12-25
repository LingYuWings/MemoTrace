package com.lingyuwings.memotrace.map

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier

internal const val AMAP_SDK_INCLUDED: Boolean = false

fun revokeAmapConsent(context: Context) = Unit

internal fun prepareAmapAnchors(
    context: Context,
    apiKey: String,
    groups: List<PhotoPlaceGroup>,
): Map<Wgs84, RoutePoint>? = null

@Composable
internal fun AmapTrailView(
    apiKey: String,
    groups: List<PhotoPlaceGroup>,
    anchors: Map<Wgs84, RoutePoint>,
    schedule: PlaybackSchedule,
    onGroupClick: (PhotoPlaceGroup) -> Unit,
    onLoadState: (MapLoadState) -> Unit,
    modifier: Modifier = Modifier,
    playbackFrame: TrailPlaybackFrame? = null,
    cameraCommand: MapCameraCommand? = null,
    focusGroupKey: String? = null,
    onFocusConsumed: () -> Unit = {},
    bottomEndOverlay: (@Composable () -> Unit)? = null,
) {
    OsmTrailView(
        groups = groups,
        schedule = schedule,
        onlineTilesEnabled = true,
        onGroupClick = onGroupClick,
        modifier = modifier,
        tileSource = FreeMapTileSource.Esri,
        playbackFrame = playbackFrame,
        cameraCommand = cameraCommand,
        focusGroupKey = focusGroupKey,
        onFocusConsumed = onFocusConsumed,
    )
}

@Composable
internal fun AmapLocationPickerView(
    apiKey: String,
    targetWgs84: Wgs84,
    moveNonce: Int,
    initialZoom: Double,
    groups: List<PhotoPlaceGroup>,
    onCenterChanged: (Wgs84) -> Unit,
    onSelectGroupReference: (PhotoPlaceGroup) -> Unit,
    onLoadFailed: () -> Unit,
    modifier: Modifier = Modifier,
) {
    OsmLocationPickerView(
        targetWgs84 = targetWgs84,
        moveNonce = moveNonce,
        initialZoom = initialZoom,
        groups = groups,
        onlineTilesEnabled = true,
        onCenterChanged = onCenterChanged,
        onSelectGroupReference = onSelectGroupReference,
        modifier = modifier,
        tileSource = FreeMapTileSource.Esri,
    )
}
