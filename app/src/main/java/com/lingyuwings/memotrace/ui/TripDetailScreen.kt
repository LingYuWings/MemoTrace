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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.runtime.produceState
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
import com.lingyuwings.memotrace.map.MapTileStyle
import com.lingyuwings.memotrace.map.PhotoPlaceGroup
import com.lingyuwings.memotrace.map.TrailMapScreen
import com.lingyuwings.memotrace.map.buildPhotoPlaceGroups
import com.lingyuwings.memotrace.photo.TripPhoto
import com.lingyuwings.memotrace.trip.PlaceGroupLabel
import com.lingyuwings.memotrace.trip.Trip
import com.lingyuwings.memotrace.ui.theme.standardFastEffects
import java.time.LocalDate
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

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
    mapTileStyle: MapTileStyle = MapTileStyle.Auto,
) {
    val trip = trips?.firstOrNull { it.id == tripId }
    val journal = remember(trip?.coverPhotoId, onSavePhotoJournal) {
        PhotoJournalActions(trip?.coverPhotoId, onSavePhotoJournal)
    }
    val context = LocalContext.current
    var page by rememberSaveable(tripId) { mutableStateOf(TripPage.Timeline) }
    val timelineState = rememberLazyGridState()
    val placeGridState = rememberLazyGridState()
    var editingLocationPhotoIds by rememberSaveable(tripId) { mutableStateOf(emptyList<Long>()) }
    var selectionResetNonce by remember(tripId) { mutableIntStateOf(0) }
    var selectedGroupKey by rememberSaveable(tripId) { mutableStateOf<String?>(null) }
    var selectedVisitDayText by rememberSaveable(tripId) { mutableStateOf<String?>(null) }
    var mapFocusGroupKey by rememberSaveable(tripId) { mutableStateOf<String?>(null) }
    var managingPhotos by remember(tripId, page, selectedGroupKey) { mutableStateOf(false) }
    val tripNotes by notes.notes.collectAsStateWithLifecycle(initialValue = emptyList())
    val activePanel = notes.editor.panel
    val places = rememberPlaces(
        photos, groupLabels,
        needed = page == TripPage.Groups || page == TripPage.Map ||
            editingLocationPhotoIds.isNotEmpty() || activePanel != null,
    )
    val selectedVisitDay = remember(selectedVisitDayText) {
        selectedVisitDayText?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
    }
    val selectedGroup = remember(places, selectedGroupKey) {
        selectedGroupKey?.let { key -> places?.groups?.firstOrNull { it.key == key } }
    }
    val mapApiKey = userApiKeys.forProvider(mapProvider)
    val importing = importState is PhotoImportState.Running
    val scrollBehavior = TopAppBarDefaults.pinnedScrollBehavior()
    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    var menuExpanded by remember { mutableStateOf(false) }

    fun openNoteForPlace(place: PhotoPlaceGroup?, day: LocalDate?, initialBody: String = "") {
        val anchor = place?.let { NotePlaceAnchor(it.key, it.center.latitude, it.center.longitude) }
        val noteDay = day ?: place?.photos?.firstNotNullOfOrNull { parsePhotoDate(it.capturedAtText) } ?: LocalDate.now()
        notes.editor.create(today = noteDay, place = anchor, initialBody = initialBody)
    }

    fun showMessage(message: String) {
        scope.launch {
            snackbarHostState.currentSnackbarData?.dismiss()
            snackbarHostState.showSnackbar(message)
        }
    }

    LaunchedEffect(page) {
        scrollBehavior.state.contentOffset = 0f
    }

    if (activePanel != null) {
        TripNoteScreen(activePanel, notes.editor, places?.groups.orEmpty())
        return
    }

    val compactActions = useCompactJournalActions()
    val writeNote = page == TripPage.Groups && selectedGroup != null && !managingPhotos
    val showPrimaryAction = trip != null && (writeNote || (page != TripPage.Map && !importing && !managingPhotos))
    val primaryLabel = if (writeNote) R.string.notes_new else R.string.photo_add
    val primaryIcon = if (writeNote) R.drawable.ic_edit else R.drawable.ic_home_add_photo
    val onPrimaryAction: () -> Unit = {
        if (writeNote) openNoteForPlace(selectedGroup, selectedVisitDay) else onAddPhotos()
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
                    if (compactActions && showPrimaryAction) {
                        IconButton(onClick = onPrimaryAction) {
                            Icon(painterResource(primaryIcon), stringResource(primaryLabel))
                        }
                    }
                    if (trip != null && !managingPhotos) {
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
                                    text = { Text(stringResource(R.string.notes_new)) },
                                    leadingIcon = {
                                        Icon(painterResource(R.drawable.ic_edit), contentDescription = null)
                                    },
                                    onClick = {
                                        menuExpanded = false
                                        openNoteForPlace(null, null)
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
            if (!compactActions && showPrimaryAction) {
                ExtendedFloatingActionButton(
                    text = { Text(stringResource(primaryLabel)) },
                    icon = { Icon(painterResource(primaryIcon), contentDescription = null) },
                    onClick = onPrimaryAction,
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
                                        selectedVisitDayText = null
                                    }
                                    page = tab
                                },
                                modifier = Modifier.heightIn(min = 48.dp),
                            ) {
                                Text(
                                    stringResource(tab.title),
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 10.dp),
                                    style = MaterialTheme.typography.labelLarge,
                                    maxLines = 1,
                                )
                            }
                        }
                    }
                    BoxWithConstraints(Modifier.fillMaxWidth()) {
                        if (maxWidth < 304.dp * LocalDensity.current.fontScale) {
                            PrimaryScrollableTabRow(
                                selectedTabIndex = page.ordinal, edgePadding = 0.dp, minTabWidth = 72.dp, tabs = tabs,
                            )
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
                            TripPage.Timeline -> PhotoTimeline(
                                gridState = timelineState,
                                onManagingChange = { managingPhotos = it },
                                journal = journal,
                                photos = photos,
                                onEditLocation = { editingLocationPhotoIds = listOf(it.id) },
                                onBatchEditLocation = { editingLocationPhotoIds = it },
                                onClearLocations = onClearLocations,
                                onDeletePhotos = onDeletePhotos,
                                onShowMessage = ::showMessage,
                                selectionResetNonce = selectionResetNonce,
                            )
                            TripPage.Groups -> if (places == null) {
                                LinearProgressIndicator(Modifier.fillMaxWidth())
                            } else PlaceGroupsScreen(
                                groups = places.groups,
                                unlocatedCount = places.unlocatedCount,
                                notes = tripNotes,
                                selectedVisitDay = selectedVisitDay,
                                gridState = placeGridState,
                                onManagingChange = { managingPhotos = it },
                                selectedGroupKey = selectedGroupKey,
                                onSelectGroup = {
                                    selectedGroupKey = it
                                    if (it == null) selectedVisitDayText = null
                                },
                                onSelectVisit = { key, day ->
                                    selectedGroupKey = key
                                    selectedVisitDayText = day?.toString()
                                },
                                onEditGroup = onEditGroup,
                                onCreateNote = { place, day -> openNoteForPlace(place, day) },
                                onConvertLegacyNote = { place, day ->
                                    openNoteForPlace(place, day, initialBody = place.note.orEmpty())
                                },
                                onOpenNote = { note, place ->
                                    val resolved = place?.let { NotePlaceAnchor(it.key, it.center.latitude, it.center.longitude) }
                                    notes.editor.open(note, resolved)
                                },
                                onClearLegacyNote = { place ->
                                    onEditGroup(place, place.customName.orEmpty(), "")
                                },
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
                            TripPage.Map -> if (places == null) {
                                LinearProgressIndicator(Modifier.fillMaxWidth())
                            } else TrailMapScreen(
                                photos = places.photos,
                                groups = places.groups,
                                onlineMapEnabled = onlineMapEnabled,
                                apiKey = mapApiKey,
                                onOpenSettings = onOpenSettings,
                                modifier = Modifier.fillMaxSize(),
                                mapProvider = mapProvider,
                                tileStyle = mapTileStyle,
                                focusGroupKey = mapFocusGroupKey,
                                onFocusConsumed = { mapFocusGroupKey = null },
                                onOpenGroup = { group ->
                                    selectedGroupKey = group.key
                                    selectedVisitDayText = null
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
    if (editingTargets.isNotEmpty() && places != null) {
        PhotoLocationPickerDialog(
            targets = editingTargets,
            allPhotos = photos,
            groups = places.groups,
            onlineMapEnabled = onlineMapEnabled,
            mapProvider = mapProvider,
            mapTileStyle = mapTileStyle,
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

internal class TripPlaces(
    val photos: List<TripPhoto>,
    val labels: List<PlaceGroupLabel>,
    val groups: List<PhotoPlaceGroup>,
) {
    val unlocatedCount = photos.size - groups.sumOf { it.photos.size }
}

/** Keep an internally consistent map on screen while an import refreshes its photos and groups. */
@Composable
internal fun rememberPlaces(
    photos: List<TripPhoto>,
    labels: List<PlaceGroupLabel>,
    needed: Boolean,
    dispatcher: CoroutineDispatcher = Dispatchers.Default,
): TripPlaces? {
    val places by produceState<TripPlaces?>(null, photos, labels, needed) {
        val current = value
        if (current?.photos == photos && current.labels == labels) return@produceState
        value = if (!needed) null else withContext(dispatcher) {
            TripPlaces(photos, labels, buildPhotoPlaceGroups(photos, labels))
        }
    }
    return places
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
