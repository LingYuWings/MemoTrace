package com.lingyuwings.memotrace.ui

import android.content.ActivityNotFoundException
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.SecureFlagPolicy
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.lingyuwings.memotrace.R
import com.lingyuwings.memotrace.photo.MediaAccess
import java.time.LocalDate

@Composable
internal fun BackupSettings(controller: BackupController) {
    val state by controller.state.collectAsStateWithLifecycle()
    val busy = state.busy
    val pending by controller.pendingCount.collectAsStateWithLifecycle(initialValue = 0)
    var exporting by remember { mutableStateOf(false) }
    var source by remember { mutableStateOf<Uri?>(null) }
    val createJson = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) {
        controller.exportTo(it)
    }
    val open = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { source = it }

    Column(
        modifier = Modifier.fillMaxWidth().padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            stringResource(R.string.backup_summary),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Button(enabled = !busy, onClick = { exporting = true }) {
                Text(stringResource(R.string.backup_json_export))
            }
            OutlinedButton(
                enabled = !busy,
                onClick = {
                    try {
                        open.launch(
                            arrayOf(
                                "application/json", "text/json", "text/plain", "application/zip",
                                "application/x-zip-compressed", "application/octet-stream",
                            ),
                        )
                    } catch (_: ActivityNotFoundException) {
                        controller.pickerFailed()
                    }
                },
            ) { Text(stringResource(R.string.backup_restore)) }
        }
        val message = when (val current = state) {
            BackupState.Idle -> null
            is BackupState.Relinking -> with(current.progress) {
                val heading = when (current.status) {
                    RelinkStatus.RUNNING -> stringResource(R.string.backup_relink_progress, processed, total)
                    RelinkStatus.COMPLETED -> stringResource(R.string.backup_relink_done)
                    RelinkStatus.CANCELLED -> stringResource(R.string.backup_relink_cancelled)
                }
                heading + "\n" + stringResource(R.string.backup_relink_counts, matched, remaining, failed)
            }
            is BackupState.Running -> stringResource(
                if (current.export) R.string.backup_export_running else R.string.backup_restore_running,
            )
            is BackupState.Message -> stringResource(current.text)
            is BackupState.Completed -> with(current.result) {
                val tripCount = pluralStringResource(R.plurals.trip_count, trips, trips)
                val photoCount = pluralStringResource(R.plurals.home_photo_count, photos, photos)
                if (current.export) {
                    stringResource(R.string.backup_json_success, tripCount, photoCount)
                } else {
                    stringResource(
                        R.string.backup_restore_success, tripCount, photoCount,
                        pluralStringResource(R.plurals.trip_count, skipped, skipped),
                    )
                }
            }
        }
        if (message != null) {
            Text(
                message,
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                style = MaterialTheme.typography.bodyMedium,
            )
        }
        if (busy) {
            val progress = (state as? BackupState.Relinking)?.progress
            if (progress == null) {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            } else {
                LinearProgressIndicator(
                    progress = { progress.processed.toFloat() / progress.total.coerceAtLeast(1) },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            TextButton(onClick = controller::cancel) { Text(stringResource(R.string.cancel)) }
        }
        RelinkPicker(controller, pending, busy)
    }

    if (exporting) {
        BackupDialog(export = true, onDismiss = { exporting = false }) { password ->
            exporting = false
            controller.prepareExport(password)
            try {
                createJson.launch("MemoTrace-${LocalDate.now()}.json")
            } catch (_: ActivityNotFoundException) {
                controller.pickerFailed()
            }
        }
    }
    source?.let { uri ->
        BackupDialog(export = false, onDismiss = { source = null }) { password ->
            source = null
            controller.restore(uri, password)
        }
    }
}

@Composable
private fun RelinkPicker(controller: BackupController, pending: Int, busy: Boolean) {
    val context = LocalContext.current
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        controller.relink(uris, pending)
    }
    fun selectFiles() {
        try {
            picker.launch(arrayOf("image/*"))
        } catch (_: ActivityNotFoundException) {
            controller.pickerFailed()
        }
    }
    val permissions = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        // Even without library access the user can grant access to individual files.
        selectFiles()
    }
    if (pending > 0 && !busy) {
        Text(stringResource(R.string.backup_pending_count, pending), style = MaterialTheme.typography.titleSmall)
        Text(stringResource(R.string.backup_relink_hint), style = MaterialTheme.typography.bodyMedium)
        OutlinedButton(
            onClick = {
                if (MediaAccess.hasAllAccess(context)) selectFiles()
                else permissions.launch(MediaAccess.requestedPermissions())
            },
        ) {
            Text(stringResource(R.string.backup_relink))
        }
    }
}

@Composable
private fun BackupDialog(export: Boolean, onDismiss: () -> Unit, onConfirm: (CharArray) -> Unit) {
    val title = if (export) R.string.backup_json_export else R.string.backup_restore
    // Passwords deliberately do not participate in saveable state or activity results.
    var encrypted by remember { mutableStateOf(true) }
    var password by remember { mutableStateOf("") }
    var repeat by remember { mutableStateOf("") }
    val mismatch = repeat.isNotEmpty() && password != repeat
    AlertDialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(securePolicy = SecureFlagPolicy.SecureOn),
        title = { Text(stringResource(title)) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                if (export) {
                    Text(stringResource(R.string.backup_json_explanation))
                    Row(
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                            .toggleable(encrypted, role = Role.Switch) { encrypted = it },
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(stringResource(R.string.backup_encrypt), modifier = Modifier.weight(1f))
                        Switch(checked = encrypted, onCheckedChange = null)
                    }
                    if (encrypted) {
                        Text(stringResource(R.string.backup_password_hint))
                    } else {
                        Text(stringResource(R.string.backup_json_plain_warning), color = MaterialTheme.colorScheme.error)
                    }
                } else {
                    Text(stringResource(R.string.backup_restore_explanation))
                    Text(stringResource(R.string.backup_restore_hint))
                }
                if (encrypted) {
                    PasswordField(password, R.string.backup_password) { password = it }
                    if (export) {
                        PasswordField(repeat, R.string.backup_password_repeat, mismatch) { repeat = it }
                        if (mismatch) {
                            Text(stringResource(R.string.backup_password_mismatch), color = MaterialTheme.colorScheme.error)
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = !export || !encrypted || (password.isNotBlank() && password == repeat),
                onClick = { onConfirm(if (encrypted) password.toCharArray() else charArrayOf()) },
            ) {
                Text(stringResource(if (export) R.string.backup_export_destination else R.string.backup_restore_confirm))
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

@Composable
private fun PasswordField(value: String, label: Int, error: Boolean = false, onChange: (String) -> Unit) {
    OutlinedTextField(
        value = value,
        onValueChange = onChange,
        modifier = Modifier.fillMaxWidth(),
        label = { Text(stringResource(label)) },
        visualTransformation = PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
        isError = error,
        singleLine = true,
    )
}
