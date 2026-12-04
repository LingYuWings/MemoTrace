package com.lingyuwings.memotrace.ui

import android.content.ActivityNotFoundException
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContentTransitionScope.SlideDirection
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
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
import com.lingyuwings.memotrace.photo.MediaAccess
import com.lingyuwings.memotrace.photo.PhotoImporter
import com.lingyuwings.memotrace.photo.TripPhoto
import com.lingyuwings.memotrace.ui.theme.ThemeMode
import com.lingyuwings.memotrace.ui.theme.standardFastEffects
import com.lingyuwings.memotrace.ui.theme.standardNavigation
import kotlinx.coroutines.flow.flowOf

@Composable
fun MemoTraceApp(
    themeMode: ThemeMode,
    onThemeModeChange: (ThemeMode) -> Unit,
    onlineMapEnabled: Boolean,
    onOnlineMapEnabledChange: (Boolean) -> Unit,
    mapProvider: MapProvider,
    onMapProviderChange: (MapProvider) -> Unit,
    userApiKeys: MapApiKeys,
    onUserApiKeyChange: (MapProvider, String) -> Unit,
    model: TripViewModel = viewModel(),
) {
    val controller = rememberNavController()
    val context = LocalContext.current
    val trips by model.trips.collectAsStateWithLifecycle()
    val photoCounts by model.photoCounts.collectAsStateWithLifecycle()
    val imports by model.imports.collectAsStateWithLifecycle()
    val newestTripId = trips?.firstOrNull()?.id
    val cover by remember(newestTripId) {
        newestTripId?.let(model::observeCover) ?: flowOf<TripPhoto?>(null)
    }.collectAsStateWithLifecycle(initialValue = null)
    var pendingTripId by rememberSaveable { mutableStateOf<Long?>(null) }
    var choosingTrip by rememberSaveable { mutableStateOf(false) }
    val photoPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.PickMultipleVisualMedia(50),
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
        if (pendingTripId == null && imports[id] != PhotoImportState.Running) {
            pendingTripId = id
            if (MediaAccess.hasAllAccess(context)) {
                launchFilePicker()
            } else {
                filePermissions.launch(MediaAccess.requestedPermissions())
            }
        }
    }
    val launchSystemPicker: (Long) -> Unit = { id ->
        if (pendingTripId == null && imports[id] != PhotoImportState.Running) {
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
        if (pendingTripId == null && imports[id] != PhotoImportState.Running) {
            controller.navigate("trips/$id/album") { launchSingleTop = true }
        }
    }
    val openTripAndAddPhotos: (Long) -> Unit = { id ->
        choosingTrip = false
        openTrip(id)
        addPhotos(id)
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
            TripListScreen(
                trips = trips,
                model = model,
                onTripOpened = openTrip,
                onTripCreatedFromPhotos = openTripAndAddPhotos,
                onOpenSettings = openSettings,
                onAddPhotos = {
                    val singleTrip = trips?.singleOrNull()
                    if (singleTrip != null) openTripAndAddPhotos(singleTrip.id) else choosingTrip = true
                },
                photoCounts = photoCounts,
                featuredPhoto = cover?.takeIf { it.tripId == newestTripId },
            )
        }
        composable(
            route = "trips/{tripId}",
            arguments = listOf(navArgument("tripId") { type = NavType.LongType }),
        ) { entry ->
            val id = requireNotNull(entry.arguments).getLong("tripId")
            val photos by remember(id) { model.observePhotos(id) }
                .collectAsStateWithLifecycle(initialValue = emptyList())
            val groupLabels by remember(id) { model.observeGroupLabels(id) }
                .collectAsStateWithLifecycle(initialValue = emptyList())
            TripDetailScreen(
                tripId = id,
                trips = trips,
                photos = photos,
                groupLabels = groupLabels,
                importState = imports[id],
                onlineMapEnabled = onlineMapEnabled,
                mapProvider = mapProvider,
                userApiKeys = userApiKeys,
                onOpenSettings = openSettings,
                onAddPhotos = { addPhotos(id) },
                onOpenFiles = { openPhotoFiles(id) },
                onSaveLocation = { photo, location ->
                    model.setPhotoLocation(id, photo.id, location.latitude, location.longitude)
                },
                onRenameGroup = { group, name ->
                    model.setPlaceGroupName(
                        tripId = id,
                        groupKey = group.key,
                        rawName = name,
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
                remaining = PhotoImporter.MAX_PHOTOS_PER_TRIP - (photoCounts[id] ?: 0),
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
                themeMode = themeMode,
                onThemeModeChange = onThemeModeChange,
                onlineMapEnabled = onlineMapEnabled,
                mapProvider = mapProvider,
                onMapProviderChange = onMapProviderChange,
                userApiKeys = userApiKeys,
                onOpenApiKeySettings = openApiKeySettings,
                onOnlineMapEnabledChange = onOnlineMapEnabledChange,
                onBack = { controller.popBackStack() },
            )
        }
        composable("settings/api-key") {
            ApiKeySettingsScreen(
                userApiKeys = userApiKeys,
                onUserApiKeyChange = onUserApiKeyChange,
                onBack = { controller.popBackStack() },
            )
        }
    }

    if (choosingTrip && !trips.isNullOrEmpty()) {
        AlertDialog(
            onDismissRequest = { choosingTrip = false },
            title = { Text(stringResource(R.string.photo_choose_trip)) },
            text = {
                LazyColumn(modifier = Modifier.heightIn(max = 280.dp)) {
                    items(trips.orEmpty(), key = { it.id }) { trip ->
                        TextButton(onClick = { openTripAndAddPhotos(trip.id) }) { Text(trip.title) }
                    }
                }
            },
            confirmButton = {},
            dismissButton = {
                TextButton(onClick = { choosingTrip = false }) { Text(stringResource(R.string.cancel)) }
            },
        )
    }
}
