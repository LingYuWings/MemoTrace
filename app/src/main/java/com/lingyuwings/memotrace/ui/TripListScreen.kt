package com.lingyuwings.memotrace.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.lingyuwings.memotrace.R
import com.lingyuwings.memotrace.map.MapApiKeys
import com.lingyuwings.memotrace.map.MapProvider
import com.lingyuwings.memotrace.map.MapTileStyle
import com.lingyuwings.memotrace.trip.Trip
import com.lingyuwings.memotrace.trip.normalizeTripTitle
import com.lingyuwings.memotrace.ui.theme.ThemeMode
import com.lingyuwings.memotrace.ui.theme.standardFastEffects
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

private enum class HomeTab(
    val labelRes: Int,
    val iconRes: Int,
    val selectedIconRes: Int,
) {
    Trips(R.string.home_nav_trips, R.drawable.ic_home_journal, R.drawable.ic_home_journal_filled),
    Import(R.string.home_nav_import, R.drawable.ic_home_add_photo, R.drawable.ic_home_add_photo_filled),
    Settings(R.string.home_nav_settings, R.drawable.ic_home_settings_outlined, R.drawable.ic_home_settings),
}

private enum class TripEditor { NewTrip, AddPhotos }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TripListScreen(
    trips: List<Trip>?,
    model: TripViewModel,
    themeMode: ThemeMode,
    onThemeModeChange: (ThemeMode) -> Unit,
    onlineMapEnabled: Boolean,
    onOnlineMapEnabledChange: (Boolean) -> Unit,
    mapProvider: MapProvider,
    onMapProviderChange: (MapProvider) -> Unit,
    userApiKeys: MapApiKeys,
    onOpenApiKeySettings: () -> Unit,
    onTripOpened: (Long) -> Unit,
    onAddPhotosToTrip: (Long) -> Unit,
    onOpenFilesForTrip: (Long) -> Unit,
    onTripCreatedFromPhotos: (Long) -> Unit = onTripOpened,
    mapTileStyle: MapTileStyle = MapTileStyle.Auto,
    onMapTileStyleChange: (MapTileStyle) -> Unit = {},
) {
    val creation by model.creation.collectAsStateWithLifecycle()
    val compactActions = useCompactJournalActions()
    var activeTabName by rememberSaveable { mutableStateOf(HomeTab.Trips.name) }
    val activeTab = HomeTab.entries.firstOrNull { it.name == activeTabName } ?: HomeTab.Trips
    var editingTrips by rememberSaveable { mutableStateOf(false) }
    var editor by rememberSaveable { mutableStateOf<TripEditor?>(null) }
    var renamingTripId by rememberSaveable { mutableStateOf<Long?>(null) }
    var deletingTripId by rememberSaveable { mutableStateOf<Long?>(null) }
    val scrollBehavior = TopAppBarDefaults.pinnedScrollBehavior()

    LaunchedEffect(activeTab) {
        scrollBehavior.state.contentOffset = 0f
    }

    LaunchedEffect(creation, trips) {
        val saved = creation as? TripCreation.Saved
        if (saved != null && trips?.any { it.id == saved.id } == true) {
            val addPhotos = editor == TripEditor.AddPhotos
            editor = null
            model.clearCreation()
            if (addPhotos) onTripCreatedFromPhotos(saved.id) else onTripOpened(saved.id)
        }
    }

    LaunchedEffect(trips, activeTab) {
        if (trips.isNullOrEmpty() || activeTab != HomeTab.Trips) {
            editingTrips = false
        }
    }

    Scaffold(
        modifier = Modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        stringResource(
                            when (activeTab) {
                                HomeTab.Trips -> if (compactActions) R.string.home_nav_trips else R.string.trip_list_title
                                HomeTab.Import -> R.string.home_import_title
                                HomeTab.Settings -> R.string.settings_title
                            },
                        ),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
                actions = {
                    if (activeTab == HomeTab.Trips && !trips.isNullOrEmpty()) {
                        val editLabel = stringResource(if (editingTrips) R.string.home_edit_done else R.string.home_edit_trips)
                        if (compactActions) {
                            if (!editingTrips) {
                                IconButton(onClick = { editor = TripEditor.NewTrip }) {
                                    Icon(painterResource(R.drawable.ic_add), stringResource(R.string.trip_create))
                                }
                            }
                            IconButton(onClick = { editingTrips = !editingTrips }) {
                                Icon(painterResource(if (editingTrips) R.drawable.ic_check else R.drawable.ic_edit), editLabel)
                            }
                        } else {
                            TextButton(onClick = { editingTrips = !editingTrips }) { Text(editLabel) }
                        }
                    }
                },
                scrollBehavior = scrollBehavior,
            )
        },
        floatingActionButton = {
            if (!compactActions && activeTab == HomeTab.Trips && !trips.isNullOrEmpty() && !editingTrips) {
                ExtendedFloatingActionButton(
                    text = { Text(stringResource(R.string.trip_create)) },
                    icon = { Icon(painterResource(R.drawable.ic_add), contentDescription = null) },
                    onClick = { editor = TripEditor.NewTrip },
                )
            }
        },
        bottomBar = {
            NavigationBar {
                HomeTab.entries.forEach { tab ->
                    val selected = tab == activeTab
                    NavigationBarItem(
                        selected = selected,
                        onClick = { activeTabName = tab.name },
                        icon = {
                            Icon(
                                painterResource(if (selected) tab.selectedIconRes else tab.iconRes),
                                contentDescription = null,
                            )
                        },
                        label = {
                            Text(
                                stringResource(tab.labelRes),
                                style = if (compactActions) MaterialTheme.typography.labelSmall else MaterialTheme.typography.labelMedium,
                            )
                        },
                    )
                }
            }
        },
    ) { insets ->
        AnimatedContent(
            targetState = activeTab,
            transitionSpec = { fadeIn(standardFastEffects) togetherWith fadeOut(standardFastEffects) },
            modifier = Modifier.padding(insets).fillMaxSize(),
            label = "home tab",
        ) { currentTab ->
            val tripSummaries = if (currentTab == HomeTab.Settings) emptyMap()
            else model.tripSummaries.collectAsStateWithLifecycle().value
            when (currentTab) {
                HomeTab.Trips -> TripsTabContent(
                    trips = trips,
                    tripSummaries = tripSummaries,
                    editing = editingTrips,
                    onCreateTrip = { editor = TripEditor.NewTrip },
                    onOpenTrip = onTripOpened,
                    onAddPhotos = onAddPhotosToTrip,
                    onRenameTrip = { renamingTripId = it.id },
                    onDeleteTrip = { deletingTripId = it.id },
                )

                HomeTab.Import -> ImportTabContent(
                    trips = trips,
                    tripSummaries = tripSummaries,
                    onCreateTripAndImport = { editor = TripEditor.AddPhotos },
                    onImportFromAlbum = onAddPhotosToTrip,
                    onImportFromFiles = onOpenFilesForTrip,
                )

                HomeTab.Settings -> SettingsContent(
                    model = model,
                    themeMode = themeMode,
                    onThemeModeChange = onThemeModeChange,
                    onlineMapEnabled = onlineMapEnabled,
                    mapProvider = mapProvider,
                    onMapProviderChange = onMapProviderChange,
                    mapTileStyle = mapTileStyle,
                    onMapTileStyleChange = onMapTileStyleChange,
                    userApiKeys = userApiKeys,
                    onOpenApiKeySettings = onOpenApiKeySettings,
                    onOnlineMapEnabledChange = onOnlineMapEnabledChange,
                )
            }
        }
    }

    if (editor != null) {
        CreateTripDialog(
            creation = creation,
            addPhotos = editor == TripEditor.AddPhotos,
            onSave = model::createTrip,
            onDismiss = {
                model.clearCreation()
                editor = null
            },
        )
    }

    val renamingTrip = trips?.firstOrNull { it.id == renamingTripId }
    if (renamingTrip != null) {
        EditTripDialog(
            trip = renamingTrip,
            onSave = { title, note -> model.editTrip(renamingTrip.id, title, note) },
            onDismiss = { renamingTripId = null },
        )
    }

    val deletingTrip = trips?.firstOrNull { it.id == deletingTripId }
    if (deletingTrip != null) {
        DeleteTripDialog(
            trip = deletingTrip,
            summary = model.tripSummaries.collectAsStateWithLifecycle().value[deletingTrip.id],
            onConfirm = { model.deleteTrip(deletingTrip.id) },
            onDismiss = { deletingTripId = null },
        )
    }
}

@Composable
private fun TripsTabContent(
    trips: List<Trip>?,
    tripSummaries: Map<Long, TripCardSummary>,
    editing: Boolean,
    onCreateTrip: () -> Unit,
    onOpenTrip: (Long) -> Unit,
    onAddPhotos: (Long) -> Unit,
    onRenameTrip: (Trip) -> Unit,
    onDeleteTrip: (Trip) -> Unit,
) {
    val dates = rememberJournalDates()
    Box(
        modifier = Modifier.fillMaxSize(),
        contentAlignment = Alignment.TopCenter,
    ) {
        when {
            trips == null -> LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            trips.isEmpty() -> LazyColumn(
                modifier = Modifier.widthIn(max = 640.dp).fillMaxSize(),
                contentPadding = PaddingValues(16.dp),
            ) {
                item(key = "empty") {
                    EmptyTripCard(onCreateTrip = onCreateTrip)
                }
            }

            else -> LazyColumn(
                modifier = Modifier.widthIn(max = 640.dp).fillMaxSize(),
                contentPadding = PaddingValues(
                    start = 16.dp,
                    top = 8.dp,
                    end = 16.dp,
                    bottom = if (editing) 24.dp else journalBottomPadding(),
                ),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                items(trips, key = { it.id }) { trip ->
                    val summary = tripSummaries[trip.id]
                    EqualTripCard(
                        trip = trip,
                        summary = summary,
                        dateRangeText = summary?.let { dates.range(it.firstDate, it.lastDate) },
                        editing = editing,
                        onOpen = { onOpenTrip(trip.id) },
                        onAddPhotos = { onAddPhotos(trip.id) },
                        onRename = { onRenameTrip(trip) },
                        onDelete = { onDeleteTrip(trip) },
                    )
                }
            }
        }
    }
}

@Composable
private fun ImportTabContent(
    trips: List<Trip>?,
    tripSummaries: Map<Long, TripCardSummary>,
    onCreateTripAndImport: () -> Unit,
    onImportFromAlbum: (Long) -> Unit,
    onImportFromFiles: (Long) -> Unit,
) {
    Box(
        modifier = Modifier.fillMaxSize(),
        contentAlignment = Alignment.TopCenter,
    ) {
        if (trips == null) {
            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            return@Box
        }
        LazyColumn(
            modifier = Modifier.widthIn(max = 640.dp).fillMaxSize(),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item(key = "import_hero") {
                Card(
                    onClick = onCreateTripAndImport,
                    modifier = Modifier.fillMaxWidth(),
                    shape = MaterialTheme.shapes.large,
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(18.dp),
                        horizontalArrangement = Arrangement.spacedBy(14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(
                            modifier = Modifier.size(48.dp).background(
                                MaterialTheme.colorScheme.surface,
                                MaterialTheme.shapes.medium,
                            ),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                painterResource(R.drawable.ic_home_add_photo),
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                            )
                        }
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Text(
                                text = stringResource(R.string.home_import_new_trip),
                                style = MaterialTheme.typography.titleMedium,
                            )
                            Text(
                                text = stringResource(R.string.home_import_subtitle),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSecondaryContainer,
                            )
                        }
                        HomeChevron(tint = MaterialTheme.colorScheme.onSecondaryContainer)
                    }
                }
            }

            if (trips.isNotEmpty()) {
                item(key = "import_existing_heading") {
                    Text(
                        text = stringResource(R.string.home_import_choose_heading),
                        modifier = Modifier.padding(start = 4.dp, top = 8.dp).semantics { heading() },
                        style = MaterialTheme.typography.titleMedium,
                    )
                }
                items(trips, key = { it.id }) { trip ->
                    val summary = tripSummaries[trip.id]
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        shape = MaterialTheme.shapes.large,
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
                    ) {
                        Column(
                            modifier = Modifier.fillMaxWidth().padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                TripCollageCover(
                                    thumbnails = summary?.collageThumbnails.orEmpty(),
                                    totalPhotoCount = summary?.photoCount ?: 0,
                                    modifier = Modifier.size(60.dp).clip(MaterialTheme.shapes.medium),
                                    showOverflowBadge = false,
                                )
                                Column(
                                    modifier = Modifier.weight(1f),
                                    verticalArrangement = Arrangement.spacedBy(2.dp),
                                ) {
                                    Text(
                                        text = trip.title,
                                        style = MaterialTheme.typography.titleMedium,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Text(
                                        text = tripContentLabel(summary),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Button(onClick = { onImportFromAlbum(trip.id) }) {
                                    Text(stringResource(R.string.home_import_from_album))
                                }
                                OutlinedButton(onClick = { onImportFromFiles(trip.id) }) {
                                    Text(stringResource(R.string.home_import_from_files))
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun EmptyTripCard(onCreateTrip: () -> Unit) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.extraLarge,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
    ) {
        TrailCover(Modifier.fillMaxWidth().height(168.dp))
        Column(
            modifier = Modifier.padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = stringResource(R.string.trip_list_empty),
                modifier = Modifier.semantics { heading() },
                style = MaterialTheme.typography.headlineSmall,
            )
            Text(
                text = stringResource(R.string.home_empty_description),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Button(onClick = onCreateTrip, modifier = Modifier.padding(top = 4.dp)) {
                Icon(painterResource(R.drawable.ic_add), contentDescription = null)
                Text(stringResource(R.string.trip_create), modifier = Modifier.padding(start = 6.dp))
            }
        }
    }
}

@Composable
internal fun tripContentLabel(summary: TripCardSummary?): String {
    val photos = summary?.photoCount ?: 0
    val notes = summary?.noteCount ?: 0
    val photoLabel = pluralStringResource(R.plurals.home_photo_count, photos, photos)
    if (notes == 0) return photoLabel
    val noteLabel = pluralStringResource(R.plurals.home_note_count, notes, notes)
    return if (photos == 0) noteLabel else "$photoLabel · $noteLabel"
}

@Composable
private fun EqualTripCard(
    trip: Trip,
    summary: TripCardSummary?,
    dateRangeText: String?,
    editing: Boolean,
    onOpen: () -> Unit,
    onAddPhotos: () -> Unit,
    onRename: () -> Unit,
    onDelete: () -> Unit,
) {
    var menuExpanded by remember { mutableStateOf(false) }
    val countLabel = tripContentLabel(summary)

    Card(
        onClick = { if (editing) onRename() else onOpen() },
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
    ) {
        TripCollageCover(
            thumbnails = summary?.collageThumbnails.orEmpty(),
            totalPhotoCount = summary?.photoCount ?: 0,
            modifier = Modifier.fillMaxWidth().height(if (useCompactJournalActions()) 108.dp else 172.dp),
            showOverflowBadge = true,
        )
        Row(
            modifier = Modifier.fillMaxWidth().padding(start = 16.dp, top = 12.dp, end = 6.dp, bottom = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                Text(
                    text = trip.title,
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                if (dateRangeText != null) {
                    Text(
                        text = dateRangeText,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Text(
                    text = countLabel,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                trip.note?.let {
                    Text(it, style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
            }
            if (editing) {
                IconButton(onClick = onRename) {
                    Icon(
                        painterResource(R.drawable.ic_edit),
                        contentDescription = stringResource(R.string.home_trip_rename),
                        tint = MaterialTheme.colorScheme.primary,
                    )
                }
                IconButton(onClick = onDelete) {
                    Icon(
                        painterResource(R.drawable.ic_delete),
                        contentDescription = stringResource(R.string.home_trip_delete),
                        tint = MaterialTheme.colorScheme.error,
                    )
                }
            } else {
                Box {
                    IconButton(onClick = { menuExpanded = true }) {
                        Icon(
                            painterResource(R.drawable.ic_more_vert),
                            contentDescription = stringResource(R.string.home_trip_more_actions),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    DropdownMenu(
                        expanded = menuExpanded,
                        onDismissRequest = { menuExpanded = false },
                    ) {
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.home_trip_rename)) },
                            leadingIcon = { Icon(painterResource(R.drawable.ic_edit), contentDescription = null) },
                            onClick = {
                                menuExpanded = false
                                onRename()
                            },
                        )
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.home_add_photos)) },
                            leadingIcon = { Icon(painterResource(R.drawable.ic_home_add_photo), contentDescription = null) },
                            onClick = {
                                menuExpanded = false
                                onAddPhotos()
                            },
                        )
                        DropdownMenuItem(
                            text = {
                                Text(
                                    stringResource(R.string.home_trip_delete),
                                    color = MaterialTheme.colorScheme.error,
                                )
                            },
                            leadingIcon = {
                                Icon(
                                    painterResource(R.drawable.ic_delete),
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.error,
                                )
                            },
                            onClick = {
                                menuExpanded = false
                                onDelete()
                            },
                        )
                    }
                }
            }
        }
    }
}

@Composable
internal fun TripCollageCover(
    thumbnails: List<String>,
    totalPhotoCount: Int,
    modifier: Modifier = Modifier,
    showOverflowBadge: Boolean = true,
) {
    val gap = 2.dp
    val dividerColor = MaterialTheme.colorScheme.surfaceContainer
    Box(modifier = modifier.background(dividerColor)) {
        when (thumbnails.size) {
            0 -> TrailCover(Modifier.fillMaxSize())
            1 -> PhotoThumbnailFile(
                fileName = thumbnails[0],
                modifier = Modifier.fillMaxSize(),
                shape = RectangleShape,
            )

            2 -> Row(
                modifier = Modifier.fillMaxSize(),
                horizontalArrangement = Arrangement.spacedBy(gap),
            ) {
                PhotoThumbnailFile(
                    fileName = thumbnails[0],
                    modifier = Modifier.weight(1f).fillMaxHeight(),
                    shape = RectangleShape,
                )
                PhotoThumbnailFile(
                    fileName = thumbnails[1],
                    modifier = Modifier.weight(1f).fillMaxHeight(),
                    shape = RectangleShape,
                )
            }

            3 -> Row(
                modifier = Modifier.fillMaxSize(),
                horizontalArrangement = Arrangement.spacedBy(gap),
            ) {
                PhotoThumbnailFile(
                    fileName = thumbnails[0],
                    modifier = Modifier.weight(1.35f).fillMaxHeight(),
                    shape = RectangleShape,
                )
                Column(
                    modifier = Modifier.weight(1f).fillMaxHeight(),
                    verticalArrangement = Arrangement.spacedBy(gap),
                ) {
                    PhotoThumbnailFile(
                        fileName = thumbnails[1],
                        modifier = Modifier.weight(1f).fillMaxWidth(),
                        shape = RectangleShape,
                    )
                    PhotoThumbnailFile(
                        fileName = thumbnails[2],
                        modifier = Modifier.weight(1f).fillMaxWidth(),
                        shape = RectangleShape,
                    )
                }
            }

            else -> Row(
                modifier = Modifier.fillMaxSize(),
                horizontalArrangement = Arrangement.spacedBy(gap),
            ) {
                PhotoThumbnailFile(
                    fileName = thumbnails[0],
                    modifier = Modifier.weight(1.25f).fillMaxHeight(),
                    shape = RectangleShape,
                )
                Column(
                    modifier = Modifier.weight(1f).fillMaxHeight(),
                    verticalArrangement = Arrangement.spacedBy(gap),
                ) {
                    PhotoThumbnailFile(
                        fileName = thumbnails[1],
                        modifier = Modifier.weight(1f).fillMaxWidth(),
                        shape = RectangleShape,
                    )
                    Row(
                        modifier = Modifier.weight(1f).fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(gap),
                    ) {
                        PhotoThumbnailFile(
                            fileName = thumbnails[2],
                            modifier = Modifier.weight(1f).fillMaxHeight(),
                            shape = RectangleShape,
                        )
                        Box(modifier = Modifier.weight(1f).fillMaxHeight()) {
                            PhotoThumbnailFile(
                                fileName = thumbnails[3],
                                modifier = Modifier.fillMaxSize(),
                                shape = RectangleShape,
                            )
                            val extra = totalPhotoCount - 4
                            if (showOverflowBadge && extra > 0) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .background(Color.Black.copy(alpha = 0.44f)),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text(
                                        text = stringResource(R.string.home_collage_more, extra),
                                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                                        color = Color.White,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun HomeChevron(tint: Color = MaterialTheme.colorScheme.onSurfaceVariant) {
    Icon(painterResource(R.drawable.ic_home_chevron), contentDescription = null, tint = tint)
}

@Composable
private fun TrailCover(modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    Canvas(modifier.background(Brush.linearGradient(listOf(colors.secondaryContainer, colors.primaryContainer)))) {
        fun point(x: Float, y: Float) = Offset(size.width * x, size.height * y)

        val contourColor = colors.onPrimaryContainer.copy(alpha = 0.14f)
        repeat(6) { index ->
            val offset = index * 0.18f
            val contour = Path().apply {
                moveTo(0f, size.height * (offset + 0.28f))
                cubicTo(
                    size.width * 0.24f, size.height * (offset + 0.66f),
                    size.width * 0.50f, size.height * (offset - 0.42f),
                    size.width, size.height * (offset - 0.02f),
                )
            }
            drawPath(contour, contourColor, style = Stroke(1.dp.toPx()))
        }

        val start = point(0.20f, 0.72f)
        val stop = point(0.51f, 0.49f)
        val end = point(0.82f, 0.28f)
        val trail = Path().apply {
            moveTo(start.x, start.y)
            cubicTo(size.width * 0.30f, size.height * 0.32f, size.width * 0.40f, size.height * 0.75f, stop.x, stop.y)
            cubicTo(size.width * 0.63f, size.height * 0.15f, size.width * 0.71f, size.height * 0.56f, end.x, end.y)
        }
        drawPath(
            trail,
            colors.onPrimaryContainer.copy(alpha = 0.75f),
            style = Stroke(
                width = 2.dp.toPx(),
                cap = StrokeCap.Round,
                pathEffect = PathEffect.dashPathEffect(floatArrayOf(5.dp.toPx(), 6.dp.toPx())),
            ),
        )
        for (center in listOf(start, stop, end)) {
            drawCircle(colors.onPrimaryContainer.copy(alpha = 0.13f), radius = 11.dp.toPx(), center = center)
            drawCircle(colors.onPrimaryContainer, radius = 5.dp.toPx(), center = center)
            drawCircle(colors.primaryContainer, radius = 2.dp.toPx(), center = center)
        }
    }
}

@Composable
private fun CreateTripDialog(
    creation: TripCreation,
    addPhotos: Boolean,
    onSave: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    var title by rememberSaveable { mutableStateOf("") }
    val isSaving = creation == TripCreation.Saving || creation is TripCreation.Saved

    AlertDialog(
        onDismissRequest = { if (!isSaving) onDismiss() },
        title = { Text(stringResource(R.string.trip_create)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (addPhotos) Text(stringResource(R.string.home_trip_before_photos))
                OutlinedTextField(
                    value = title,
                    onValueChange = { title = it },
                    label = { Text(stringResource(R.string.trip_title)) },
                    singleLine = true,
                    enabled = !isSaving,
                )
                if (isSaving) {
                    Text(
                        stringResource(R.string.trip_saving),
                        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                    )
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                }
                if (creation == TripCreation.Failed) {
                    Text(
                        stringResource(R.string.trip_save_failed),
                        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { onSave(title) },
                enabled = !isSaving && normalizeTripTitle(title) != null,
            ) {
                Text(stringResource(R.string.save))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, enabled = !isSaving) {
                Text(stringResource(R.string.cancel))
            }
        },
    )
}

@Composable
private fun EditTripDialog(
    trip: Trip,
    onSave: suspend (String, String) -> Unit,
    onDismiss: () -> Unit,
) {
    var title by rememberSaveable(trip.id) { mutableStateOf(trip.title) }
    var note by rememberSaveable(trip.id) { mutableStateOf(trip.note.orEmpty()) }
    JournalDialog(
        title = stringResource(R.string.home_trip_rename_title),
        dismiss = onDismiss,
        valid = normalizeTripTitle(title) != null,
        save = { onSave(title, note) },
    ) { enabled ->
        OutlinedTextField(
            value = title,
            onValueChange = { title = it },
            label = { Text(stringResource(R.string.trip_title)) },
            singleLine = true,
            enabled = enabled,
            modifier = Modifier.fillMaxWidth(),
        )
        NoteField(note, R.string.trip_note, enabled) { note = it }
    }
}

@Composable
private fun DeleteTripDialog(
    trip: Trip,
    summary: TripCardSummary?,
    onConfirm: suspend () -> Unit,
    onDismiss: () -> Unit,
) {
    var deleting by remember(trip.id) { mutableStateOf(false) }
    var failed by rememberSaveable(trip.id) { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    AlertDialog(
        onDismissRequest = { if (!deleting) onDismiss() },
        title = { Text(stringResource(R.string.home_trip_delete_confirm_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (summary != null) {
                    Text(tripContentLabel(summary), style = MaterialTheme.typography.labelLarge)
                }
                Text(stringResource(R.string.home_trip_delete_confirm_message, trip.title))
                if (failed) {
                    Text(
                        stringResource(R.string.home_trip_delete_failed),
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
        },
        confirmButton = {
            Button(
                enabled = !deleting,
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.error,
                    contentColor = MaterialTheme.colorScheme.onError,
                ),
                onClick = {
                    if (!deleting) {
                        deleting = true
                        failed = false
                        scope.launch {
                            try {
                                onConfirm()
                                onDismiss()
                            } catch (cancelled: CancellationException) {
                                throw cancelled
                            } catch (_: Exception) {
                                failed = true
                            } finally {
                                deleting = false
                            }
                        }
                    }
                },
            ) {
                Text(stringResource(R.string.photo_delete_short))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, enabled = !deleting) {
                Text(stringResource(R.string.cancel))
            }
        },
    )
}
