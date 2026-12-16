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
import java.time.LocalDate

@Composable
internal fun BackupSettings(controller: BackupController) {
    val state by controller.state.collectAsStateWithLifecycle()
    val busy = state is BackupState.Running
    var exporting by remember { mutableStateOf(false) }
    var source by remember { mutableStateOf<Uri?>(null) }
    val create = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/zip"), controller::exportTo,
    )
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
                Text(stringResource(R.string.backup_export))
            }
            OutlinedButton(
                enabled = !busy,
                onClick = {
                    try {
                        open.launch(arrayOf("application/zip", "application/x-zip-compressed", "application/octet-stream"))
                    } catch (_: ActivityNotFoundException) {
                        controller.pickerFailed()
                    }
                },
            ) { Text(stringResource(R.string.backup_restore)) }
        }
        val message = when (val current = state) {
            BackupState.Idle -> null
            is BackupState.Running -> stringResource(
                if (current.export) R.string.backup_export_running else R.string.backup_restore_running,
            )
            is BackupState.Message -> stringResource(current.text)
            is BackupState.Completed -> with(current.result) {
                val tripCount = pluralStringResource(R.plurals.trip_count, trips, trips)
                val photoCount = pluralStringResource(R.plurals.home_photo_count, photos, photos)
                if (current.export) stringResource(R.string.backup_export_success, tripCount, photoCount)
                else stringResource(
                    R.string.backup_restore_success, tripCount, photoCount,
                    pluralStringResource(R.plurals.trip_count, skipped, skipped),
                )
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
            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            TextButton(onClick = controller::cancel) { Text(stringResource(R.string.cancel)) }
        }
    }

    if (exporting) {
        BackupDialog(export = true, onDismiss = { exporting = false }) { password ->
            exporting = false
            controller.prepareExport(password)
            try {
                create.launch("MemoTrace-${LocalDate.now()}.zip")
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
private fun BackupDialog(export: Boolean, onDismiss: () -> Unit, onConfirm: (CharArray) -> Unit) {
    // Passwords deliberately do not participate in saveable state or activity results.
    var encrypted by remember { mutableStateOf(true) }
    var password by remember { mutableStateOf("") }
    var repeat by remember { mutableStateOf("") }
    val mismatch = repeat.isNotEmpty() && password != repeat
    AlertDialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(securePolicy = SecureFlagPolicy.SecureOn),
        title = { Text(stringResource(if (export) R.string.backup_export else R.string.backup_restore)) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                if (export) {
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
                        Text(stringResource(R.string.backup_plain_warning), color = MaterialTheme.colorScheme.error)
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
