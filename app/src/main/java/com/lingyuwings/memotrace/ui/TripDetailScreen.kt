package com.lingyuwings.memotrace.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import com.lingyuwings.memotrace.R
import com.lingyuwings.memotrace.map.MapApiKeys
import com.lingyuwings.memotrace.map.MapProvider
import com.lingyuwings.memotrace.map.PhotoPlaceGroup
import com.lingyuwings.memotrace.map.RouteSegmentsScreen
import com.lingyuwings.memotrace.map.TrailMapScreen
import com.lingyuwings.memotrace.map.buildPhotoPlaceGroups
import com.lingyuwings.memotrace.map.rememberTrailRouteSession
import com.lingyuwings.memotrace.photo.TripPhoto
import com.lingyuwings.memotrace.trip.PlaceGroupLabel
import com.lingyuwings.memotrace.trip.Trip
import com.lingyuwings.memotrace.ui.theme.standardFastEffects
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun TripDetailScreen(
    tripId: Long,
    trips: List<Trip>?,
    photos: List<TripPhoto>,
    groupLabels: List<PlaceGroupLabel>,
    importState: PhotoImportState?,
    onlineMapEnabled: Boolean,
    mapProvider: MapProvider,
    userApiKeys: MapApiKeys,
    onOpenSettings: () -> Unit,
    onAddPhotos: () -> Unit,
    onOpenFiles: () -> Unit,
    onSaveLocation: suspend (TripPhoto, PhotoLocation) -> Unit,
    onClearLocations: suspend (List<Long>) -> Unit,
    onDeletePhotos: suspend (List<Long>) -> Unit,
    onRenameGroup: suspend (PhotoPlaceGroup, String) -> Unit,
    onBack: () -> Unit,
) {
    val trip = trips?.firstOrNull { it.id == tripId }
    var page by rememberSaveable(tripId) { mutableStateOf(TripPage.Timeline) }
    var showSegments by rememberSaveable(tripId) { mutableStateOf(false) }
    var editingPhotoId by rememberSaveable(tripId) { mutableStateOf<Long?>(null) }
    var selectedGroupKey by rememberSaveable(tripId) { mutableStateOf<String?>(null) }
    var mapFocusGroupKey by rememberSaveable(tripId) { mutableStateOf<String?>(null) }
    val placeGroups = remember(photos, groupLabels) { buildPhotoPlaceGroups(photos, groupLabels) }
    val unlocatedCount = remember(photos, placeGroups) {
        photos.size - placeGroups.sumOf { it.photos.size }
    }
    val apiKey = userApiKeys.forProvider(mapProvider)
    val session = rememberTrailRouteSession(photos, onlineMapEnabled, apiKey, mapProvider, tripId = tripId)
    val importing = importState == PhotoImportState.Running
    val scrollBehavior = TopAppBarDefaults.pinnedScrollBehavior()
    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    var menuExpanded by remember { mutableStateOf(false) }

    fun showMessage(message: String) {
        scope.launch {
            snackbarHostState.currentSnackbarData?.dismiss()
            snackbarHostState.showSnackbar(message)
        }
    }

    LaunchedEffect(page) {
        scrollBehavior.state.contentOffset = 0f
    }

    Scaffold(
        modifier = Modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        trip?.title ?: stringResource(R.string.trip_list_title),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            painterResource(R.drawable.ic_back),
                            contentDescription = stringResource(R.string.back),
                        )
                    }
                },
                actions = {
                    if (trip != null) {
                        Box {
                            IconButton(onClick = { menuExpanded = true }) {
                                Icon(
                                    painterResource(R.drawable.ic_more_vert),
                                    contentDescription = stringResource(R.string.home_trip_more_actions),
                                )
                            }
                            DropdownMenu(
                                expanded = menuExpanded,
                                onDismissRequest = { menuExpanded = false },
                            ) {
                                DropdownMenuItem(
                                    text = { Text(stringResource(R.string.photo_add)) },
                                    leadingIcon = {
                                        Icon(painterResource(R.drawable.ic_home_add_photo), contentDescription = null)
                                    },
                                    enabled = !importing,
                                    onClick = {
                                        menuExpanded = false
                                        onAddPhotos()
                                    },
                                )
                                DropdownMenuItem(
                                    text = { Text(stringResource(R.string.photo_open_files)) },
                                    leadingIcon = {
                                        Icon(painterResource(R.drawable.ic_photo), contentDescription = null)
                                    },
                                    enabled = !importing,
                                    onClick = {
                                        menuExpanded = false
                                        onOpenFiles()
                                    },
                                )
                                DropdownMenuItem(
                                    text = { Text(stringResource(R.string.photo_route_list)) },
                                    leadingIcon = {
                                        Icon(painterResource(R.drawable.ic_route), contentDescription = null)
                                    },
                                    onClick = {
                                        menuExpanded = false
                                        showSegments = true
                                    },
                                )
                            }
                        }
                    }
                },
                scrollBehavior = scrollBehavior,
            )
        },
        snackbarHost = { SnackbarHost(snackbarHostState) },
        floatingActionButton = {
            if (trip != null && page != TripPage.Map && !importing) {
                ExtendedFloatingActionButton(
                    text = { Text(stringResource(R.string.photo_add)) },
                    icon = { Icon(painterResource(R.drawable.ic_add), contentDescription = null) },
                    onClick = onAddPhotos,
                )
            }
        },
    ) { insets ->
        Column(Modifier.padding(insets).fillMaxSize()) {
            when {
                trips == null -> LinearProgressIndicator(Modifier.fillMaxWidth())
                trip == null -> EmptyPage(R.string.trip_missing)
                else -> {
                    PhotoImportStatus(importState)
                    PrimaryTabRow(selectedTabIndex = page.ordinal) {
                        TripPage.entries.forEach { tab ->
                            Tab(
                                selected = tab == page,
                                onClick = {
                                    if (tab == TripPage.Groups && page == TripPage.Groups) {
                                        selectedGroupKey = null
                                    }
                                    page = tab
                                },
                                text = { Text(stringResource(tab.title)) },
                            )
                        }
                    }
                    AnimatedContent(
                        targetState = page,
                        transitionSpec = {
                            fadeIn(standardFastEffects) togetherWith fadeOut(standardFastEffects)
                        },
                        modifier = Modifier.weight(1f),
                        label = "trip page",
                    ) { current ->
                        when (current) {
                            TripPage.Timeline -> PhotoTimeline(
                                photos = photos,
                                onEditLocation = { editingPhotoId = it.id },
                                onClearLocations = onClearLocations,
                                onDeletePhotos = onDeletePhotos,
                                onShowMessage = ::showMessage,
                            )
                            TripPage.Groups -> PlaceGroupsScreen(
                                groups = placeGroups,
                                unlocatedCount = unlocatedCount,
                                selectedGroupKey = selectedGroupKey,
                                onSelectGroup = { selectedGroupKey = it },
                                onRenameGroup = onRenameGroup,
                                onLocateOnMap = { group ->
                                    mapFocusGroupKey = group.key
                                    page = TripPage.Map
                                },
                                onEditLocation = { editingPhotoId = it.id },
                                onClearLocations = onClearLocations,
                                onDeletePhotos = onDeletePhotos,
                                onOpenTimeline = { page = TripPage.Timeline },
                                onShowMessage = ::showMessage,
                                modifier = Modifier.fillMaxSize(),
                            )
                            TripPage.Map -> TrailMapScreen(
                                photos = photos,
                                groups = placeGroups,
                                onlineMapEnabled = onlineMapEnabled,
                                apiKey = apiKey,
                                onOpenSettings = onOpenSettings,
                                modifier = Modifier.fillMaxSize(),
                                mapProvider = mapProvider,
                                session = session,
                                focusGroupKey = mapFocusGroupKey,
                                onFocusConsumed = { mapFocusGroupKey = null },
                                onOpenGroup = { group ->
                                    selectedGroupKey = group.key
                                    page = TripPage.Groups
                                },
                                onEditPhoto = { editingPhotoId = it.id },
                                onOpenTimeline = { page = TripPage.Timeline },
                                onShowMessage = ::showMessage,
                            )
                        }
                    }
                }
            }
        }
    }

    if (showSegments) {
        ModalBottomSheet(onDismissRequest = { showSegments = false }) {
            RouteSegmentsScreen(
                photos = photos,
                onlineMapEnabled = onlineMapEnabled,
                apiKey = apiKey,
                onOpenSettings = {
                    showSegments = false
                    onOpenSettings()
                },
                modifier = Modifier.fillMaxHeight(0.72f).navigationBarsPadding(),
                mapProvider = mapProvider,
                session = session,
            )
        }
    }
    val editingPhoto = photos.firstOrNull { it.id == editingPhotoId }
    if (editingPhoto != null) {
        PhotoLocationDialog(
            photo = editingPhoto,
            onDismiss = { editingPhotoId = null },
            onSave = { onSaveLocation(editingPhoto, it) },
            onClearLocation = { onClearLocations(listOf(editingPhoto.id)) },
        )
    }
}

private enum class TripPage(val title: Int) {
    Timeline(R.string.trip_timeline),
    Groups(R.string.trip_groups),
    Map(R.string.trip_map),
}

@Composable
private fun EmptyPage(message: Int) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Text(stringResource(message))
    }
}
