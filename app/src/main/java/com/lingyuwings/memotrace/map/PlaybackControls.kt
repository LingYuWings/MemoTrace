package com.lingyuwings.memotrace.map

import androidx.compose.foundation.interaction.DragInteraction
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.lingyuwings.memotrace.R
import com.lingyuwings.memotrace.photo.TripPhoto
import com.lingyuwings.memotrace.ui.PhotoThumbnail
import com.lingyuwings.memotrace.ui.formatRouteDistance
import com.lingyuwings.memotrace.ui.parsePhotoDate
import com.lingyuwings.memotrace.ui.rememberJournalDates
import java.time.LocalDate
import kotlin.math.roundToInt

@Composable
internal fun TrailDayFilter(days: List<LocalDate>, selected: LocalDate?, onSelect: (LocalDate?) -> Unit) {
    val dates = rememberJournalDates()
    val multipleYears = days.first().year != days.last().year
    LazyRow(
        state = rememberLazyListState(initialFirstVisibleItemIndex = days.indexOf(selected) + 1),
        contentPadding = PaddingValues(horizontal = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        item {
            FilterChip(
                selected = selected == null,
                onClick = { onSelect(null) },
                label = { Text(stringResource(R.string.map_all_days)) },
                leadingIcon = { Icon(painterResource(R.drawable.ic_calendar), contentDescription = null) },
            )
        }
        items(days, key = { it.toEpochDay() }) { date ->
            val heading = dates.heading(date)
            FilterChip(
                selected = date == selected,
                onClick = { onSelect(date) },
                label = {
                    Text(
                        if (multipleYears) heading else dates.monthDay(date),
                        modifier = Modifier.semantics { contentDescription = heading },
                    )
                },
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PlaybackHudBar(
    frame: TrailPlaybackFrame,
    playing: Boolean,
    speed: Float,
    group: PhotoPlaceGroup?,
    stationPhoto: TripPhoto?,
    onTogglePlay: () -> Unit,
    onSeek: (Float) -> Unit,
    onSeekFinished: () -> Unit,
    onToggleSpeed: () -> Unit,
    onStop: () -> Unit,
) {
    val dates = rememberJournalDates()
    val interaction = remember { MutableInteractionSource() }
    val finishSeek by rememberUpdatedState(onSeekFinished)
    LaunchedEffect(interaction) {
        interaction.interactions.collect { if (it is DragInteraction.Cancel) finishSeek() }
    }
    // A station can lose its distance or gain a note. Reserve a title, two caption
    // lines and room for font metrics so that changing text never resizes the map.
    val titleStyle = MaterialTheme.typography.titleSmall
    val captionStyle = MaterialTheme.typography.bodySmall
    val summaryHeight = with(LocalDensity.current) {
        titleStyle.lineHeight.toDp() + captionStyle.lineHeight.toDp() * 2 + 4.dp
    }
    Surface(color = MaterialTheme.colorScheme.surfaceContainerHigh) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth().heightIn(min = summaryHeight),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                val cover = group?.coverPhoto ?: stationPhoto
                if (cover != null) key(cover.thumbnailFileName) {
                    PhotoThumbnail(cover, Modifier.size(48.dp), shape = MaterialTheme.shapes.small)
                }
                Column(modifier = Modifier.weight(1f)) {
                    val station = group?.customName ?: group?.let {
                        stringResource(R.string.place_group_default_name, it.index)
                    } ?: frame.toLabel
                    val headline = when {
                        frame.elapsedMs == 0L -> frame.fromLabel
                        frame.finished -> pluralStringResource(R.plurals.map_playback_finished, frame.totalLegs, frame.totalLegs)
                        frame.atStop -> stringResource(R.string.map_playback_arrival, station)
                        else -> stringResource(R.string.map_playback_leg_status, frame.fromLabel, frame.toLabel)
                    }
                    Text(
                        headline,
                        style = titleStyle,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    val dateLabel = remember(dates, stationPhoto?.capturedAtText) {
                        parsePhotoDate(stationPhoto?.capturedAtText)?.let(dates::date)
                    } ?: stringResource(R.string.photo_date_unknown)
                    val resources = LocalContext.current.resources
                    val distance = remember(dates, frame.legDistanceMeters) {
                        frame.legDistanceMeters.takeIf { it.isFinite() && it > 0 }?.let {
                            resources.getString(R.string.map_leg_distance, resources.formatRouteDistance(it.roundToInt()))
                        }
                    }
                    val caption = stringResource(
                        R.string.map_playback_station, frame.currentLegIndex + 1, frame.totalLegs, dateLabel,
                    )
                    val note = group?.note ?: stationPhoto?.note
                    Text(
                        listOfNotNull(
                            caption,
                            station.takeIf { frame.finished },
                            distance.takeUnless { frame.atStop || frame.finished },
                            note,
                        ).joinToString(" · "),
                        style = captionStyle,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                IconButton(onClick = onStop, modifier = Modifier.size(48.dp)) {
                    Icon(painterResource(R.drawable.ic_close), contentDescription = stringResource(R.string.map_playback_stop))
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                // Slider extends its touch semantics beyond the visible ends of the track.
                horizontalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                val (icon, label) = when {
                    frame.finished -> R.drawable.ic_replay to R.string.map_playback_replay
                    frame.reducedMotion -> R.drawable.ic_home_chevron to R.string.map_playback_next
                    playing -> R.drawable.ic_pause to R.string.map_playback_pause
                    else -> R.drawable.ic_play to R.string.map_playback_play
                }
                IconButton(onClick = onTogglePlay, modifier = Modifier.size(48.dp)) {
                    Icon(painterResource(icon), contentDescription = stringResource(label))
                }
                val seekLabel = stringResource(R.string.map_playback_seek)
                Slider(
                    value = frame.overallProgress,
                    onValueChange = onSeek,
                    onValueChangeFinished = onSeekFinished,
                    interactionSource = interaction,
                    // Material measures the interactive track using the thumb's height.
                    thumb = {
                        Box(Modifier.heightIn(min = 48.dp), contentAlignment = Alignment.Center) {
                            SliderDefaults.Thumb(interactionSource = interaction)
                        }
                    },
                    modifier = Modifier.weight(1f).semantics { contentDescription = seekLabel },
                )
                if (!frame.reducedMotion) {
                    val speedLabel = stringResource(
                        if (speed < 1.5f) R.string.map_playback_speed_1x else R.string.map_playback_speed_2x,
                    )
                    val description = stringResource(R.string.map_playback_speed, speedLabel)
                    TextButton(
                        onClick = onToggleSpeed,
                        modifier = Modifier.heightIn(min = 48.dp).semantics { contentDescription = description },
                    ) {
                        Text(speedLabel)
                    }
                }
            }
        }
    }
}
