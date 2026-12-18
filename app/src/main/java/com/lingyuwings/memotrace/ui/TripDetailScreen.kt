package com.lingyuwings.memotrace.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.PrimaryScrollableTabRow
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
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.lingyuwings.memotrace.R
import com.lingyuwings.memotrace.map.MapApiKeys
import com.lingyuwings.memotrace.map.MapProvider
import com.lingyuwings.memotrace.map.PhotoPlaceGroup
import com.lingyuwings.memotrace.map.TrailMapScreen
import com.lingyuwings.memotrace.map.buildPhotoPlaceGroups
import com.lingyuwings.memotrace.photo.TripPhoto
import com.lingyuwings.memotrace.trip.PlaceGroupLabel
import com.lingyuwings.memotrace.trip.Trip
import com.lingyuwings.memotrace.ui.theme.standardFastEffects
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun TripDetailScreen(
    tripId: Long,
    notes: TripNotesViewModel,
    trips: List<Trip>?,
    photos: List<TripPhoto>,
    groupLabels: List<PlaceGroupLabel>,
    importState: PhotoImportState?,
    onCancelImport: () -> Unit,
    onlineMapEnabled: Boolean,
    mapProvider: MapProvider,
    userApiKeys: MapApiKeys,
    onOpenSettings: () -> Unit,
    onAddPhotos: () -> Unit,
    onOpenFiles: () -> Unit,
    onSaveLocations: suspend (List<Long>, PhotoLocation) -> Unit,
    onClearLocations: suspend (List<Long>) -> Unit,
    onDeletePhotos: suspend (List<Long>) -> Unit,
    onEditGroup: suspend (PhotoPlaceGroup, String, String) -> Unit,
    onSavePhotoJournal: suspend (TripPhoto, String, Boolean) -> Unit,
    onBack: () -> Unit,
) {
    val trip = trips?.firstOrNull { it.id == tripId }
    val journal = PhotoJournalActions(trip?.coverPhotoId, onSavePhotoJournal)
    val context = LocalContext.current
    var page by rememberSaveable(tripId) { mutableStateOf(TripPage.Timeline) }
    val noteListState = rememberLazyListState()
    var editingLocationPhotoIds by rememberSaveable(tripId) { mutableStateOf(emptyList<Long>()) }
    var selectionResetNonce by remember(tripId) { mutableIntStateOf(0) }
    var selectedGroupKey by rememberSaveable(tripId) { mutableStateOf<String?>(null) }
    var mapFocusGroupKey by rememberSaveable(tripId) { mutableStateOf<String?>(null) }
    val placeGroups = remember(photos, groupLabels) { buildPhotoPlaceGroups(photos, groupLabels) }
    val unlocatedCount = remember(photos, placeGroups) {
        photos.size - placeGroups.sumOf { it.photos.size }
    }
    val mapApiKey = userApiKeys.forProvider(mapProvider)
    val importing = importState is PhotoImportState.Running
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

    if (page == TripPage.Notes) {
        val panel = notes.editor.panel
        if (panel != null) {
            TripNoteScreen(panel, notes.editor)
            return
        }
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
                    if (trip != null && page != TripPage.Notes) {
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
                            }
                        }
                    }
                },
                scrollBehavior = scrollBehavior,
            )
        },
        snackbarHost = { SnackbarHost(snackbarHostState) },
        floatingActionButton = {
            if (trip != null && page == TripPage.Notes) {
                ExtendedFloatingActionButton(
                    text = { Text(stringResource(R.string.notes_new)) },
                    icon = { Icon(painterResource(R.drawable.ic_edit), contentDescription = null) },
                    onClick = { notes.editor.create() },
                )
            } else if (trip != null && page != TripPage.Map && !importing) {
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
                    PhotoImportStatus(importState, onCancelImport)
                    val tabs: @Composable () -> Unit = {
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
                    BoxWithConstraints(Modifier.fillMaxWidth()) {
                        if (maxWidth < 356.dp * LocalDensity.current.fontScale) {
                            PrimaryScrollableTabRow(selectedTabIndex = page.ordinal, edgePadding = 0.dp, tabs = tabs)
                        } else {
                            PrimaryTabRow(selectedTabIndex = page.ordinal, tabs = tabs)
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
                            TripPage.Notes -> {
                                val entries by notes.notes.collectAsStateWithLifecycle(initialValue = null)
                                TripNotesList(entries, noteListState, notes.editor::open)
                            }
                            TripPage.Timeline -> PhotoTimeline(
                                journal = journal,
                                photos = photos,
                                onEditLocation = { editingLocationPhotoIds = listOf(it.id) },
                                onBatchEditLocation = { editingLocationPhotoIds = it },
                                onClearLocations = onClearLocations,
                                onDeletePhotos = onDeletePhotos,
                                onShowMessage = ::showMessage,
                                selectionResetNonce = selectionResetNonce,
                            )
                            TripPage.Groups -> PlaceGroupsScreen(
                                groups = placeGroups,
                                unlocatedCount = unlocatedCount,
                                selectedGroupKey = selectedGroupKey,
                                onSelectGroup = { selectedGroupKey = it },
                                onEditGroup = onEditGroup,
                                journal = journal,
                                onLocateOnMap = { group ->
                                    mapFocusGroupKey = group.key
                                    page = TripPage.Map
                                },
                                onEditLocation = { editingLocationPhotoIds = listOf(it.id) },
                                onBatchEditLocation = { editingLocationPhotoIds = it },
                                onClearLocations = onClearLocations,
                                onDeletePhotos = onDeletePhotos,
                                onOpenTimeline = { page = TripPage.Timeline },
                                onShowMessage = ::showMessage,
                                selectionResetNonce = selectionResetNonce,
                                modifier = Modifier.fillMaxSize(),
                            )
                            TripPage.Map -> TrailMapScreen(
                                photos = photos,
                                groups = placeGroups,
                                onlineMapEnabled = onlineMapEnabled,
                                apiKey = mapApiKey,
                                onOpenSettings = onOpenSettings,
                                modifier = Modifier.fillMaxSize(),
                                mapProvider = mapProvider,
                                focusGroupKey = mapFocusGroupKey,
                                onFocusConsumed = { mapFocusGroupKey = null },
                                onOpenGroup = { group ->
                                    selectedGroupKey = group.key
                                    page = TripPage.Groups
                                },
                                onEditPhoto = { editingLocationPhotoIds = listOf(it.id) },
                                onOpenTimeline = { page = TripPage.Timeline },
                                onShowMessage = ::showMessage,
                            )
                        }
                    }
                }
            }
        }
    }

    val editingTargets = remember(photos, editingLocationPhotoIds) {
        if (editingLocationPhotoIds.isEmpty()) {
            emptyList()
        } else {
            val idSet = editingLocationPhotoIds.toHashSet()
            photos.filter { it.id in idSet }
        }
    }
    if (editingTargets.isNotEmpty()) {
        PhotoLocationPickerDialog(
            targets = editingTargets,
            allPhotos = photos,
            groups = placeGroups,
            onlineMapEnabled = onlineMapEnabled,
            mapProvider = mapProvider,
            apiKey = mapApiKey,
            onDismiss = { editingLocationPhotoIds = emptyList() },
            onSave = { location ->
                val targetIds = editingTargets.map { it.id }
                onSaveLocations(targetIds, location)
                selectionResetNonce++
                showMessage(
                    if (targetIds.size == 1) {
                        context.getString(R.string.photo_location_saved_single)
                    } else {
                        context.getString(
                            R.string.photo_location_saved_multiple,
                            context.resources.getQuantityString(R.plurals.home_photo_count, targetIds.size, targetIds.size),
                        )
                    },
                )
            },
            onClearLocations = {
                val targetIds = editingTargets.map { it.id }
                onClearLocations(targetIds)
                selectionResetNonce++
            },
        )
    }
}

private enum class TripPage(val title: Int) {
    Timeline(R.string.trip_timeline),
    Groups(R.string.trip_groups),
    Map(R.string.trip_map),
    Notes(R.string.trip_notes),
}

@Composable
private fun EmptyPage(message: Int) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Text(stringResource(message))
    }
}
