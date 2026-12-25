package com.lingyuwings.memotrace.ui

import android.content.ActivityNotFoundException
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContentTransitionScope.SlideDirection
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.lingyuwings.memotrace.R
import com.lingyuwings.memotrace.map.MapApiKeys
import com.lingyuwings.memotrace.map.MapProvider
import com.lingyuwings.memotrace.map.MapTileStyle
import com.lingyuwings.memotrace.photo.MediaAccess
import com.lingyuwings.memotrace.ui.theme.ThemeMode
import com.lingyuwings.memotrace.ui.theme.standardFastEffects
import com.lingyuwings.memotrace.ui.theme.standardNavigation

@Composable
fun MemoTraceApp(
    themeMode: ThemeMode,
    onThemeModeChange: (ThemeMode) -> Unit,
    onlineMapEnabled: Boolean,
    onOnlineMapEnabledChange: (Boolean) -> Unit,
    mapProvider: MapProvider,
    onMapProviderChange: (MapProvider) -> Unit,
    userApiKeys: MapApiKeys,
    onMapApiKeyChange: (MapProvider, String) -> Unit,
    mapTileStyle: MapTileStyle = MapTileStyle.Auto,
    onMapTileStyleChange: (MapTileStyle) -> Unit = {},
    model: TripViewModel = viewModel(),
) {
    val controller = rememberNavController()
    val context = LocalContext.current
    var pendingTripId by rememberSaveable { mutableStateOf<Long?>(null) }
    val photoPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.PickMultipleVisualMedia(),
    ) { uris ->
        pendingTripId?.let { model.importPhotos(it, uris) }
        pendingTripId = null
    }
    val filePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        pendingTripId?.let { model.importPhotos(it, uris) }
        pendingTripId = null
    }
    val launchFilePicker: () -> Unit = {
        try {
            filePicker.launch(arrayOf("image/*"))
        } catch (_: ActivityNotFoundException) {
            pendingTripId = null
            Toast.makeText(context, R.string.photo_picker_missing, Toast.LENGTH_LONG).show()
        }
    }
    // Media location access lets file-picker documents resolve to unredacted MediaStore originals.
    val filePermissions = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) { launchFilePicker() }
    val openTrip: (Long) -> Unit = { id -> controller.navigate("trips/$id") { launchSingleTop = true } }
    val openSettings: () -> Unit = { controller.navigate("settings") { launchSingleTop = true } }
    val openApiKeySettings: () -> Unit = { controller.navigate("settings/api-key") { launchSingleTop = true } }
    val openPhotoFiles: (Long) -> Unit = { id ->
        if (pendingTripId == null && model.imports.value[id] !is PhotoImportState.Running) {
            pendingTripId = id
            if (MediaAccess.hasAllAccess(context)) {
                launchFilePicker()
            } else {
                filePermissions.launch(MediaAccess.requestedPermissions())
            }
        }
    }
    val launchSystemPicker: (Long) -> Unit = { id ->
        if (pendingTripId == null && model.imports.value[id] !is PhotoImportState.Running) {
            pendingTripId = id
            try {
                photoPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
            } catch (_: ActivityNotFoundException) {
                pendingTripId = null
                openPhotoFiles(id)
            }
        }
    }
    val addPhotos: (Long) -> Unit = { id ->
        if (pendingTripId == null && model.imports.value[id] !is PhotoImportState.Running) {
            controller.navigate("trips/$id/album") { launchSingleTop = true }
        }
    }
    val openTripAndAddPhotos: (Long) -> Unit = { id ->
        openTrip(id)
        addPhotos(id)
    }
    val openTripAndPickFiles: (Long) -> Unit = { id ->
        openTrip(id)
        openPhotoFiles(id)
    }

    NavHost(
        navController = controller,
        startDestination = "trips",
        enterTransition = {
            slideIntoContainer(SlideDirection.Start, standardNavigation) { it * 2 / 3 } +
                fadeIn(standardFastEffects)
        },
        exitTransition = {
            slideOutOfContainer(SlideDirection.Start, standardNavigation) { it / 5 } +
                fadeOut(standardFastEffects)
        },
        popEnterTransition = {
            slideIntoContainer(SlideDirection.End, standardNavigation) { it / 5 } +
                fadeIn(standardFastEffects)
        },
        popExitTransition = {
            slideOutOfContainer(SlideDirection.End, standardNavigation) { it * 2 / 3 } +
                fadeOut(standardFastEffects)
        },
    ) {
        composable("trips") {
            val trips by model.trips.collectAsStateWithLifecycle()
            TripListScreen(
                trips = trips,
                model = model,
                themeMode = themeMode,
                onThemeModeChange = onThemeModeChange,
                onlineMapEnabled = onlineMapEnabled,
                onOnlineMapEnabledChange = onOnlineMapEnabledChange,
                mapProvider = mapProvider,
                onMapProviderChange = onMapProviderChange,
                mapTileStyle = mapTileStyle,
                onMapTileStyleChange = onMapTileStyleChange,
                userApiKeys = userApiKeys,
                onOpenApiKeySettings = openApiKeySettings,
                onTripOpened = openTrip,
                onAddPhotosToTrip = openTripAndAddPhotos,
                onOpenFilesForTrip = openTripAndPickFiles,
                onTripCreatedFromPhotos = openTripAndAddPhotos,
            )
        }
        composable(
            route = "trips/{tripId}",
            arguments = listOf(navArgument("tripId") { type = NavType.LongType }),
        ) { entry ->
            val id = requireNotNull(entry.arguments).getLong("tripId")
            val trips by model.trips.collectAsStateWithLifecycle()
            val imports by model.imports.collectAsStateWithLifecycle()
            val photos by remember(id) { model.observePhotos(id) }
                .collectAsStateWithLifecycle(initialValue = emptyList())
            val groupLabels by remember(id) { model.observeGroupLabels(id) }
                .collectAsStateWithLifecycle(initialValue = emptyList())
            TripDetailScreen(
                tripId = id,
                notes = viewModel(),
                trips = trips,
                photos = photos,
                groupLabels = groupLabels,
                importState = imports[id],
                onCancelImport = { model.cancelImport(id) },
                onlineMapEnabled = onlineMapEnabled,
                mapProvider = mapProvider,
                mapTileStyle = mapTileStyle,
                userApiKeys = userApiKeys,
                onOpenSettings = openSettings,
                onAddPhotos = { addPhotos(id) },
                onOpenFiles = { openPhotoFiles(id) },
                onSaveLocations = { photoIds, location ->
                    model.setPhotoLocations(id, photoIds, location.latitude, location.longitude)
                },
                onClearLocations = { photoIds ->
                    model.clearPhotoLocations(id, photoIds)
                },
                onDeletePhotos = { photoIds ->
                    model.deletePhotos(id, photoIds)
                },
                onSavePhotoJournal = { photo, note, cover -> model.savePhotoJournal(id, photo.id, note, cover) },
                onEditGroup = { group, name, note ->
                    model.editPlaceGroup(
                        tripId = id,
                        groupKey = group.key,
                        rawName = name,
                        note = note,
                        latitude = group.center.latitude,
                        longitude = group.center.longitude,
                    )
                },
                onBack = { controller.popBackStack() },
            )
        }
        composable(
            route = "trips/{tripId}/album",
            arguments = listOf(navArgument("tripId") { type = NavType.LongType }),
        ) { entry ->
            val id = requireNotNull(entry.arguments).getLong("tripId")
            AlbumPickerScreen(
                onConfirm = { uris ->
                    model.importPhotos(id, uris)
                    controller.popBackStack()
                },
                onUseSystemPicker = {
                    controller.popBackStack()
                    launchSystemPicker(id)
                },
                onBack = { controller.popBackStack() },
            )
        }
        composable("settings") {
            SettingsScreen(
                model = model,
                themeMode = themeMode,
                onThemeModeChange = onThemeModeChange,
                onlineMapEnabled = onlineMapEnabled,
                mapProvider = mapProvider,
                onMapProviderChange = onMapProviderChange,
                mapTileStyle = mapTileStyle,
                onMapTileStyleChange = onMapTileStyleChange,
                userApiKeys = userApiKeys,
                onOpenApiKeySettings = openApiKeySettings,
                onOnlineMapEnabledChange = onOnlineMapEnabledChange,
                onBack = { controller.popBackStack() },
            )
        }
        composable("settings/api-key") {
            ApiKeySettingsScreen(
                userApiKeys = userApiKeys,
                onMapApiKeyChange = onMapApiKeyChange,
                onBack = { controller.popBackStack() },
            )
        }
    }
}
