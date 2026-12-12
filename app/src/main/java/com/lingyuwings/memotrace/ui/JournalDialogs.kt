package com.lingyuwings.memotrace.ui

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.lingyuwings.memotrace.R
import com.lingyuwings.memotrace.photo.TripPhoto
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

internal class PhotoJournalActions(
    val coverId: Long?,
    val savePhoto: suspend (TripPhoto, String, Boolean) -> Unit,
)

@Composable
internal fun NoteField(note: String, @StringRes label: Int, enabled: Boolean, onChange: (String) -> Unit) {
    OutlinedTextField(
        value = note,
        onValueChange = onChange,
        label = { Text(stringResource(label)) },
        enabled = enabled,
        minLines = 2,
        maxLines = 4,
        modifier = Modifier.fillMaxWidth(),
    )
}

@Composable
internal fun PhotoNoteDialog(photo: TripPhoto, journal: PhotoJournalActions, dismiss: () -> Unit) {
    var note by rememberSaveable(photo.id) { mutableStateOf(photo.note.orEmpty()) }
    var cover by rememberSaveable(photo.id) { mutableStateOf(journal.coverId == photo.id) }
    JournalDialog(
        title = stringResource(R.string.photo_journal),
        dismiss = dismiss,
        save = { journal.savePhoto(photo, note, cover) },
    ) { enabled ->
        NoteField(note, R.string.photo_note, enabled) { note = it }
        Row(
            Modifier.fillMaxWidth().heightIn(min = 48.dp)
                .toggleable(cover, enabled, Role.Checkbox) { cover = it },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Checkbox(checked = cover, onCheckedChange = null, enabled = enabled)
            Text(stringResource(R.string.photo_cover))
        }
    }
}

@Composable
internal fun JournalDialog(
    title: String,
    dismiss: () -> Unit,
    valid: Boolean = true,
    save: suspend () -> Unit,
    fields: @Composable (enabled: Boolean) -> Unit,
) {
    var saving by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    AlertDialog(
        onDismissRequest = { if (!saving) dismiss() },
        title = { Text(title) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                fields(!saving)
                if (failed) Text(stringResource(R.string.journal_failed), color = MaterialTheme.colorScheme.error)
            }
        },
        confirmButton = {
            Button(enabled = valid && !saving, onClick = {
                if (saving) return@Button
                saving = true
                failed = false
                scope.launch {
                    try {
                        save()
                        dismiss()
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        failed = true
                    } finally {
                        saving = false
                    }
                }
            }) { Text(stringResource(R.string.save)) }
        },
        dismissButton = {
            TextButton(onClick = dismiss, enabled = !saving) { Text(stringResource(R.string.cancel)) }
        },
    )
}
