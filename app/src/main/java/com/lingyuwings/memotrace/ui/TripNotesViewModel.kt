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

internal data class NotePlaceAnchor(
    val groupKey: String,
    val latitude: Double,
    val longitude: Double,
)

internal data class NotePanel(
    val original: TripNote?,
    val initialDay: LocalDate,
    val initialPlace: NotePlaceAnchor? = null,
    val day: LocalDate = initialDay,
    val place: NotePlaceAnchor? = initialPlace,
    val body: String = original?.body.orEmpty(),
    val editing: Boolean = original == null,
    val prompt: NotePrompt? = null,
    val busy: Boolean = false,
    val failed: Boolean = false,
) {
    val changed: Boolean
        get() = day != initialDay || place != initialPlace || body != original?.body.orEmpty()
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

    fun create(
        today: LocalDate = LocalDate.now(),
        place: NotePlaceAnchor? = null,
        initialBody: String = "",
    ) {
        if (panel == null) {
            panel = NotePanel(
                original = null,
                initialDay = today,
                initialPlace = place,
                body = initialBody,
            )
        }
    }

    fun open(note: TripNote, resolvedPlace: NotePlaceAnchor? = null) {
        if (panel == null && note.tripId == tripId) {
            val anchor = resolvedPlace ?: note.placeGroupKey?.let { key ->
                val lat = note.anchorLatitude ?: return@let null
                val lon = note.anchorLongitude ?: return@let null
                NotePlaceAnchor(key, lat, lon)
            }
            panel = NotePanel(
                original = note,
                initialDay = LocalDate.parse(note.day),
                initialPlace = anchor,
            )
        }
    }

    private fun update(change: NotePanel.() -> NotePanel) {
        val current = panel ?: return
        if (!current.busy) panel = current.change()
    }

    fun edit() = update { copy(editing = true, failed = false) }
    fun changeBody(value: String) = update { copy(body = value, failed = false) }
    fun changeDay(value: LocalDate) = update { copy(day = value, failed = false) }
    fun changePlace(value: NotePlaceAnchor?) = update { copy(place = value, failed = false) }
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
        val place = current.place
        val note = TripNote(
            tripId = tripId,
            day = current.day.toString(),
            body = current.body,
            placeGroupKey = place?.groupKey,
            anchorLatitude = place?.latitude,
            anchorLongitude = place?.longitude,
        )
        return write(current) {
            require(note.isValid())
            val original = current.original
            if (original == null) {
                dao.insert(note)
            } else {
                check(
                    dao.edit(
                        tripId = tripId,
                        id = original.id,
                        day = note.day,
                        body = note.body,
                        placeGroupKey = note.placeGroupKey,
                        anchorLatitude = note.anchorLatitude,
                        anchorLongitude = note.anchorLongitude,
                    ) == 1,
                )
            }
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
