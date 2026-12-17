package com.lingyuwings.memotrace.ui

import android.net.Uri
import com.lingyuwings.memotrace.R
import com.lingyuwings.memotrace.backup.BackupPasswordException
import com.lingyuwings.memotrace.backup.BackupResult
import com.lingyuwings.memotrace.backup.BackupVersionException
import com.lingyuwings.memotrace.backup.ExportFormat
import com.lingyuwings.memotrace.backup.InvalidBackupException
import com.lingyuwings.memotrace.backup.JournalBackup
import com.lingyuwings.memotrace.photo.PhotoImporter
import com.lingyuwings.memotrace.photo.RelinkProgress
import java.io.EOFException
import java.util.zip.ZipException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

internal enum class RelinkStatus { RUNNING, COMPLETED, CANCELLED }

internal sealed interface BackupState {
    val busy: Boolean get() = this is Running || (this is Relinking && status == RelinkStatus.RUNNING)

    data class Relinking(val progress: RelinkProgress, val status: RelinkStatus) : BackupState
    data object Idle : BackupState
    data class Running(val export: Boolean) : BackupState
    data class Completed(val export: Boolean, val result: BackupResult) : BackupState
    data class Message(val text: Int) : BackupState
}

internal class BackupController(
    private val storage: JournalBackup,
    private val scope: CoroutineScope,
    private val importer: PhotoImporter,
) {
    val pendingCount = importer.pendingCount
    private val mutableState = MutableStateFlow<BackupState>(BackupState.Idle)
    val state = mutableState.asStateFlow()
    private var task: Job? = null
    private var pendingExport: CharArray? = null

    // Only an explicit empty array means plaintext. Process recreation must never disable encryption.
    fun prepareExport(password: CharArray) {
        discardPassword()
        pendingExport = password
    }

    fun discardPassword() {
        pendingExport?.fill('\u0000')
        pendingExport = null
    }

    fun pickerFailed() {
        discardPassword()
        mutableState.value = BackupState.Message(R.string.backup_picker_failed)
    }

    fun exportTo(uri: Uri?) {
        val password = pendingExport
        pendingExport = null
        if (uri == null) {
            password?.fill('\u0000')
            return
        }
        if (password == null) {
            mutableState.value = BackupState.Message(R.string.backup_export_expired)
            return
        }
        execute(uri, password, export = true)
    }

    fun restore(uri: Uri, password: CharArray) = execute(uri, password, export = false)

    fun relink(uris: List<Uri>, pending: Int) {
        if (uris.isEmpty() || mutableState.value.busy) return
        var progress = RelinkProgress(total = uris.size, remaining = pending)
        mutableState.value = BackupState.Relinking(progress, RelinkStatus.RUNNING)
        task = scope.launch {
            try {
                val result = importer.relink(uris) {
                    progress = it
                    mutableState.value = BackupState.Relinking(it, RelinkStatus.RUNNING)
                }
                mutableState.value = BackupState.Relinking(result, RelinkStatus.COMPLETED)
            } catch (cancelled: CancellationException) {
                mutableState.value = BackupState.Relinking(progress, RelinkStatus.CANCELLED)
                throw cancelled
            } catch (_: Exception) {
                mutableState.value = BackupState.Message(R.string.backup_relink_failed)
            }
        }
    }

    fun cancel() {
        task?.cancel()
    }

    private fun execute(uri: Uri, password: CharArray, export: Boolean) {
        if (mutableState.value.busy) {
            password.fill('\u0000')
            return
        }
        mutableState.value = BackupState.Running(export)
        task = scope.launch {
            try {
                val secret = password.takeIf { it.isNotEmpty() }
                val result = if (export) {
                    storage.export(uri, secret, ExportFormat.JSON)
                } else {
                    storage.restore(uri, secret)
                }
                mutableState.value = BackupState.Completed(export, result)
            } catch (cancelled: CancellationException) {
                mutableState.value = BackupState.Message(
                    if (export) R.string.backup_export_cancelled else R.string.backup_restore_cancelled,
                )
                throw cancelled
            } catch (error: Exception) {
                val message = when {
                    export -> R.string.backup_json_failed
                    error is BackupPasswordException -> R.string.backup_password_error
                    error is BackupVersionException -> R.string.backup_version_error
                    error is InvalidBackupException || error is ZipException || error is EOFException ->
                        R.string.backup_invalid
                    else -> R.string.backup_restore_failed
                }
                mutableState.value = BackupState.Message(message)
            } finally {
                password.fill('\u0000')
            }
        }
    }
}
