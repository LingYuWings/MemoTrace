package com.lingyuwings.memotrace.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.lingyuwings.memotrace.R
import com.lingyuwings.memotrace.photo.TripPhoto
import com.lingyuwings.memotrace.trip.Trip
import com.lingyuwings.memotrace.trip.normalizeTripTitle

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TripListScreen(
    trips: List<Trip>?,
    model: TripViewModel,
    onTripOpened: (Long) -> Unit,
    onOpenSettings: () -> Unit,
    onAddPhotos: () -> Unit,
    photoCounts: Map<Long, Int> = emptyMap(),
    onTripCreatedFromPhotos: (Long) -> Unit = onTripOpened,
    featuredPhoto: TripPhoto? = null,
) {
    val creation by model.creation.collectAsStateWithLifecycle()
    var editor by rememberSaveable { mutableStateOf<TripEditor?>(null) }

    LaunchedEffect(creation, trips) {
        val saved = creation as? TripCreation.Saved
        if (saved != null && trips?.any { it.id == saved.id } == true) {
            val addPhotos = editor == TripEditor.AddPhotos
            editor = null
            model.clearCreation()
            if (addPhotos) onTripCreatedFromPhotos(saved.id) else onTripOpened(saved.id)
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.trip_list_title)) },
                actions = {
                    IconButton(onClick = onOpenSettings) {
                        Icon(
                            painterResource(R.drawable.ic_home_settings),
                            contentDescription = stringResource(R.string.settings_title),
                        )
                    }
                },
            )
        },
        floatingActionButton = {
            if (!trips.isNullOrEmpty()) {
                ExtendedFloatingActionButton(
                    text = { Text(stringResource(R.string.trip_create)) },
                    icon = { Icon(painterResource(R.drawable.ic_add), contentDescription = null) },
                    onClick = { editor = TripEditor.NewTrip },
                    containerColor = MaterialTheme.colorScheme.primary,
                    contentColor = MaterialTheme.colorScheme.onPrimary,
                )
            }
        },
    ) { insets ->
        Box(
            modifier = Modifier.padding(insets).fillMaxSize(),
            contentAlignment = Alignment.TopCenter,
        ) {
            if (trips == null) {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            } else {
                LazyColumn(
                    modifier = Modifier.widthIn(max = 640.dp).fillMaxSize(),
                    contentPadding = PaddingValues(
                        start = 16.dp,
                        top = 8.dp,
                        end = 16.dp,
                        bottom = if (trips.isEmpty()) 24.dp else 88.dp,
                    ),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    val newestTrip = trips.firstOrNull()
                    if (newestTrip == null) {
                        item(key = "empty") {
                            EmptyTripCard(onCreateTrip = { editor = TripEditor.NewTrip })
                        }
                    } else {
                        item(key = newestTrip.id) {
                            TripCard(
                                trip = newestTrip,
                                photoCount = photoCounts[newestTrip.id] ?: 0,
                                onOpen = { onTripOpened(newestTrip.id) },
                                featured = true,
                                cover = featuredPhoto,
                            )
                        }
                    }
                    item(key = "add_photos") {
                        AddPhotosCard(
                            onClick = {
                                if (newestTrip == null) editor = TripEditor.AddPhotos else onAddPhotos()
                            },
                        )
                    }
                    if (trips.size > 1) {
                        item(key = "archive") {
                            Text(
                                text = stringResource(R.string.home_other_trips),
                                modifier = Modifier.padding(start = 4.dp, top = 8.dp).semantics { heading() },
                                style = MaterialTheme.typography.titleMedium,
                            )
                        }
                        items(trips.subList(1, trips.size), key = { it.id }) { trip ->
                            TripCard(
                                trip = trip,
                                photoCount = photoCounts[trip.id] ?: 0,
                                onOpen = { onTripOpened(trip.id) },
                            )
                        }
                    }
                }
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
}

private enum class TripEditor { NewTrip, AddPhotos }

@Composable
private fun EmptyTripCard(onCreateTrip: () -> Unit) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(24.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
    ) {
        TrailCover(Modifier.fillMaxWidth().height(152.dp))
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
private fun TripCard(
    trip: Trip,
    photoCount: Int,
    onOpen: () -> Unit,
    featured: Boolean = false,
    cover: TripPhoto? = null,
) {
    Card(
        onClick = onOpen,
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(if (featured) 24.dp else 16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
    ) {
        if (featured) {
            val coverModifier = Modifier.fillMaxWidth().height(152.dp)
            if (cover == null) TrailCover(coverModifier) else PhotoThumbnail(cover, coverModifier)
        }
        Row(
            modifier = Modifier.fillMaxWidth().padding(16.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (!featured) {
                Box(
                    modifier = Modifier.size(48.dp).background(
                        MaterialTheme.colorScheme.secondaryContainer,
                        RoundedCornerShape(12.dp),
                    ),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        painterResource(R.drawable.ic_home_journal),
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSecondaryContainer,
                    )
                }
            }
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(
                    text = trip.title,
                    style = if (featured) MaterialTheme.typography.titleLarge else MaterialTheme.typography.titleMedium,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = pluralStringResource(R.plurals.home_photo_count, photoCount, photoCount),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                cover?.capturedAtText?.take(10)?.let { date ->
                    Text(date, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            HomeChevron()
        }
    }
}

@Composable
private fun AddPhotosCard(onClick: () -> Unit) {
    Card(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(16.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier.size(44.dp).background(
                    MaterialTheme.colorScheme.surface,
                    RoundedCornerShape(12.dp),
                ),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    painterResource(R.drawable.ic_home_add_photo),
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                )
            }
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(stringResource(R.string.home_add_photos), style = MaterialTheme.typography.titleMedium)
                Text(stringResource(R.string.home_add_photos_description), style = MaterialTheme.typography.bodyMedium)
            }
            HomeChevron(tint = MaterialTheme.colorScheme.onSecondaryContainer)
        }
    }
}

@Composable
private fun HomeChevron(tint: androidx.compose.ui.graphics.Color = MaterialTheme.colorScheme.onSurfaceVariant) {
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
