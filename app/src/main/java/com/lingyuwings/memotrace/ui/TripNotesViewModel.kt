package com.lingyuwings.memotrace.ui

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import com.lingyuwings.memotrace.trip.MAX_NOTE_LENGTH
import com.lingyuwings.memotrace.trip.TripDatabase
import com.lingyuwings.memotrace.trip.TripNote
import com.lingyuwings.memotrace.trip.TripNoteDao
import java.time.LocalDate
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

// Scoped to the trip navigation entry. Keep long drafts out of the activity's saved-state Bundle.
internal class TripNotesViewModel(application: Application, state: SavedStateHandle) : AndroidViewModel(application) {
    private val tripId = requireNotNull(state.get<Long>("tripId"))
    private val dao = TripDatabase.get(application).tripNoteDao()
    val notes = dao.observe(tripId)
    val editor = NoteEditor(tripId, dao, viewModelScope)
}

internal enum class NotePrompt { DISCARD, DELETE }

internal data class NotePanel(
    val original: TripNote?,
    val initialDay: LocalDate,
    val day: LocalDate = initialDay,
    val body: String = original?.body.orEmpty(),
    val editing: Boolean = original == null,
    val prompt: NotePrompt? = null,
    val busy: Boolean = false,
    val failed: Boolean = false,
) {
    val changed: Boolean get() = day != initialDay || body != original?.body.orEmpty()
    val canSave: Boolean
        get() = editing && !busy && prompt == null && changed && body.length <= MAX_NOTE_LENGTH && body.isNotBlank()
}

internal class NoteEditor(
    private val tripId: Long,
    private val dao: TripNoteDao,
    private val scope: CoroutineScope,
) {
    var panel by mutableStateOf<NotePanel?>(null)
        private set

    fun create(today: LocalDate = LocalDate.now()) {
        if (panel == null) panel = NotePanel(null, today)
    }

    fun open(note: TripNote) {
        if (panel == null && note.tripId == tripId) panel = NotePanel(note, LocalDate.parse(note.day))
    }

    private fun update(change: NotePanel.() -> NotePanel) {
        val current = panel ?: return
        if (!current.busy) panel = current.change()
    }

    fun edit() = update { copy(editing = true, failed = false) }
    fun changeBody(value: String) = update { copy(body = value, failed = false) }
    fun changeDay(value: LocalDate) = update { copy(day = value, failed = false) }
    fun requestDelete() = update { copy(prompt = NotePrompt.DELETE) }
    fun cancelPrompt() = update { copy(prompt = null) }

    fun back() {
        val current = panel ?: return
        if (current.busy) return
        when {
            current.prompt != null -> cancelPrompt()
            current.editing && current.changed -> update { copy(prompt = NotePrompt.DISCARD) }
            else -> panel = null
        }
    }

    fun confirm(): Job? {
        val current = panel ?: return null
        if (current.busy) return null
        when (current.prompt) {
            NotePrompt.DELETE -> {
                val note = current.original ?: return null
                return write(current) { check(dao.delete(tripId, note.id) == 1) }
            }
            NotePrompt.DISCARD -> panel = null
            null -> Unit
        }
        return null
    }

    fun save(): Job? {
        val current = panel?.takeIf { it.canSave } ?: return null
        val note = TripNote(tripId, current.day.toString(), current.body)
        return write(current) {
            require(note.isValid())
            val original = current.original
            if (original == null) dao.insert(note)
            else check(dao.edit(tripId, original.id, note.day, note.body) == 1)
        }
    }

    private fun write(current: NotePanel, action: suspend () -> Unit): Job {
        panel = current.copy(busy = true, prompt = null, failed = false)
        return scope.launch {
            try {
                action()
                panel = null
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                panel = current.copy(prompt = null, failed = true)
            }
        }
    }
}
