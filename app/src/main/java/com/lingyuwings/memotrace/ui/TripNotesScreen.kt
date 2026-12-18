package com.lingyuwings.memotrace.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.DisplayMode
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.lingyuwings.memotrace.R
import com.lingyuwings.memotrace.trip.MAX_NOTE_LENGTH
import com.lingyuwings.memotrace.trip.TripNote
import java.time.LocalDate

@Composable
internal fun TripNotesList(notes: List<TripNote>?, state: LazyListState, onOpen: (TripNote) -> Unit) {
    val dates = rememberJournalDates()
    if (notes == null) {
        LinearProgressIndicator(Modifier.fillMaxWidth())
        return
    }
    if (notes.isEmpty()) {
        Column(
            modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState())
                .padding(start = 24.dp, end = 24.dp, top = 32.dp, bottom = 104.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically),
        ) {
            Icon(
                painterResource(R.drawable.ic_edit), contentDescription = null,
                tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(36.dp),
            )
            Text(stringResource(R.string.notes_empty), style = MaterialTheme.typography.titleLarge)
            Text(
                stringResource(R.string.notes_empty_hint), textAlign = TextAlign.Center,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        return
    }
    val days = remember(notes) { notes.groupBy { it.day } }
    LazyColumn(
        state = state,
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 112.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        for ((day, entries) in days) {
            item(key = day, contentType = "date") {
                Text(
                    dates.heading(LocalDate.parse(day)),
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(top = 10.dp).semantics { heading() },
                )
            }
            items(entries, key = { it.id }, contentType = { "note" }) { note ->
                Card(onClick = { onOpen(note) }, modifier = Modifier.fillMaxWidth()) {
                    Text(
                        remember(note.body) { note.body.trim().take(512) },
                        modifier = Modifier.padding(16.dp),
                        style = MaterialTheme.typography.bodyLarge,
                        maxLines = 4,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun TripNoteScreen(panel: NotePanel, editor: NoteEditor) {
    val dates = rememberJournalDates()
    val title = when {
        panel.original == null -> R.string.notes_new
        panel.editing -> R.string.notes_edit
        else -> R.string.notes_read
    }
    var picking by remember { mutableStateOf(false) }
    BackHandler(onBack = editor::back)
    Scaffold(
        modifier = Modifier.imePadding(),
        topBar = {
            TopAppBar(
                title = { Text(stringResource(title), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                navigationIcon = {
                    IconButton(onClick = editor::back, enabled = !panel.busy) {
                        Icon(painterResource(R.drawable.ic_back), stringResource(R.string.back))
                    }
                },
                actions = {
                    if (panel.editing) {
                        TextButton(enabled = panel.canSave, onClick = { editor.save() }) {
                            Text(stringResource(R.string.save))
                        }
                    } else {
                        IconButton(enabled = !panel.busy, onClick = editor::edit) {
                            Icon(painterResource(R.drawable.ic_edit), stringResource(R.string.notes_edit))
                        }
                        IconButton(enabled = !panel.busy, onClick = editor::requestDelete) {
                            Icon(painterResource(R.drawable.ic_delete), stringResource(R.string.notes_delete))
                        }
                    }
                },
            )
        },
    ) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (panel.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            if (panel.failed) {
                Text(
                    stringResource(if (panel.editing) R.string.notes_save_failed else R.string.notes_delete_failed),
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                )
            }
            if (panel.editing) {
                FilledTonalButton(enabled = !panel.busy, onClick = { picking = true }) {
                    Icon(painterResource(R.drawable.ic_calendar), stringResource(R.string.notes_change_day))
                    Text(dates.date(panel.day), modifier = Modifier.padding(start = 8.dp))
                }
                val tooLong = panel.body.length > MAX_NOTE_LENGTH
                OutlinedTextField(
                    value = panel.body,
                    onValueChange = editor::changeBody,
                    modifier = Modifier.fillMaxWidth().weight(1f),
                    label = { Text(stringResource(R.string.notes_body)) },
                    enabled = !panel.busy,
                    isError = tooLong,
                    supportingText = if (tooLong) {
                        { Text(stringResource(R.string.notes_too_long, MAX_NOTE_LENGTH)) }
                    } else null,
                )
            } else {
                Text(
                    dates.heading(panel.day), style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.primary,
                )
                SelectionContainer(Modifier.weight(1f)) {
                    Text(
                        panel.body, style = MaterialTheme.typography.bodyLarge,
                        modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                    )
                }
            }
        }
    }
    if (picking) {
        NoteDatePicker(panel.day, onDismiss = { picking = false }) {
            editor.changeDay(it)
            picking = false
        }
    }
    panel.prompt?.let { prompt ->
        val delete = prompt == NotePrompt.DELETE
        AlertDialog(
            onDismissRequest = editor::cancelPrompt,
            title = { Text(stringResource(if (delete) R.string.notes_delete_title else R.string.notes_discard_title)) },
            text = { Text(stringResource(if (delete) R.string.notes_delete_hint else R.string.notes_discard_hint)) },
            confirmButton = {
                TextButton(onClick = { editor.confirm() }) {
                    Text(
                        stringResource(if (delete) R.string.notes_delete else R.string.notes_discard),
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = editor::cancelPrompt) { Text(stringResource(R.string.cancel)) }
            },
        )
    }
}

// Material date pickers use UTC midnight, independent of the phone's time zone.
private const val MILLIS_PER_DAY = 86_400_000L

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun NoteDatePicker(day: LocalDate, onDismiss: () -> Unit, onSelect: (LocalDate) -> Unit) {
    val state = rememberDatePickerState(
        initialSelectedDateMillis = day.toEpochDay() * MILLIS_PER_DAY,
        yearRange = 1..9999,
        initialDisplayMode = if (LocalDensity.current.fontScale > 1.3f) DisplayMode.Input else DisplayMode.Picker,
    )
    DatePickerDialog(
        onDismissRequest = onDismiss,
        confirmButton = {
            TextButton(
                enabled = state.selectedDateMillis != null,
                onClick = { state.selectedDateMillis?.let { onSelect(LocalDate.ofEpochDay(it / MILLIS_PER_DAY)) } },
            ) { Text(stringResource(R.string.notes_choose_date)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    ) {
        DatePicker(state = state, title = null, headline = null)
    }
}
