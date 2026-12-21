package com.lingyuwings.memotrace.ui

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.room.withTransaction
import com.lingyuwings.memotrace.backup.JournalBackup
import com.lingyuwings.memotrace.photo.PhotoImportResult
import com.lingyuwings.memotrace.photo.PhotoImporter
import com.lingyuwings.memotrace.photo.photoThumbnailFile
import com.lingyuwings.memotrace.trip.PlaceGroupLabel
import com.lingyuwings.memotrace.trip.Trip
import com.lingyuwings.memotrace.trip.TripDatabase
import com.lingyuwings.memotrace.trip.TripRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

class TripViewModel(application: Application) : AndroidViewModel(application) {
    private val database = TripDatabase.get(application)
    private val repository = TripRepository(database.tripDao())
    private val importer = PhotoImporter(application, database)
    private val journalBackup = JournalBackup(application, database)
    internal val backup = BackupController(journalBackup, viewModelScope, importer)

    // Stop reading album-wide previews as soon as the list leaves the screen. A note edit
    // only updates the small aggregate, independent of the photo projection.
    val tripSummaries = combine(
        database.photoDao().observeTripPreviews().map(::buildTripCardSummaries),
        database.tripNoteDao().observeSummaries(),
        ::mergeTripSummaries,
    ).flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(), emptyMap())

    private val mutableImports = MutableStateFlow<Map<Long, PhotoImportState>>(emptyMap())
    private val importJobs = mutableMapOf<Long, Job>()
    val imports = mutableImports.asStateFlow()

    val trips: StateFlow<List<Trip>?> = repository.observeTrips().stateIn(
        viewModelScope,
        SharingStarted.WhileSubscribed(5_000),
        null,
    )

    private val mutableCreation = MutableStateFlow<TripCreation>(TripCreation.Idle)
    val creation = mutableCreation.asStateFlow()

    init {
        viewModelScope.launch {
            try {
                importer.cleanUpThumbnails()
                journalBackup.cleanUp()
            } catch (_: android.database.sqlite.SQLiteException) {
                // Thumbnail cleanup is best effort and must not block the journal.
            }
        }
    }

    override fun onCleared() {
        backup.discardPassword()
        super.onCleared()
    }

    fun createTrip(title: String) {
        val state = mutableCreation.value
        if (state == TripCreation.Saving || state is TripCreation.Saved) return
        mutableCreation.value = TripCreation.Saving
        viewModelScope.launch {
            mutableCreation.value = try {
                TripCreation.Saved(repository.createTrip(title))
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                TripCreation.Failed
            }
        }
    }

    fun clearCreation() {
        mutableCreation.value = TripCreation.Idle
    }

    suspend fun editTrip(tripId: Long, title: String, note: String) {
        repository.editTrip(tripId, title, note)
    }

    suspend fun deleteTrip(tripId: Long) {
        cancelImport(tripId)
        val app = getApplication<Application>()
        withContext(Dispatchers.IO) {
            PhotoImporter.importMutex.withLock {
                val thumbnails = database.photoDao().findThumbnailNamesByTrip(tripId)
                repository.deleteTrip(tripId)
                // Keep original photos in the device gallery intact; only remove private thumbnails.
                for (fileName in thumbnails) {
                    photoThumbnailFile(app, fileName).delete()
                }
            }
        }
    }

    internal suspend fun savePhotoJournal(tripId: Long, photoId: Long, note: String, cover: Boolean) {
        database.withTransaction {
            check(database.photoDao().setNote(tripId, photoId, note.trim().ifEmpty { null }) == 1)
            if (cover) {
                database.tripDao().setCover(tripId, photoId)
            } else if (database.tripDao().findById(tripId)?.coverPhotoId == photoId) {
                database.tripDao().setCover(tripId, null)
            }
        }
    }

    fun observePhotos(tripId: Long) = database.photoDao().observePhotos(tripId)
    fun observeCover(tripId: Long) = database.photoDao().observeCover(tripId)
    fun observeGroupLabels(tripId: Long) = database.placeGroupLabelDao().observeLabels(tripId)

    fun importPhotos(tripId: Long, uris: List<Uri>) {
        if (uris.isEmpty() || mutableImports.value[tripId] is PhotoImportState.Running) return
        val total = uris.size
        mutableImports.update { it + (tripId to PhotoImportState.Running(total = total)) }
        importJobs[tripId] = viewModelScope.launch {
            val status: PhotoImportState = try {
                val result = importer.importPhotos(tripId, uris) { processed, expectedTotal ->
                    // Multiple workers report concurrently. Never regress progress or undo a cancel request.
                    mutableImports.update { states ->
                        val current = states[tripId] as? PhotoImportState.Running
                        if (current == null || current.stopping || processed <= current.processed) states
                        else states + (tripId to PhotoImportState.Running(processed, expectedTotal))
                    }
                }
                PhotoImportState.Completed(result)
            } catch (cancelled: CancellationException) {
                mutableImports.update { it + (tripId to PhotoImportState.Cancelled) }
                throw cancelled
            } catch (_: Exception) {
                PhotoImportState.Failed
            } finally {
                importJobs.remove(tripId)
            }
            mutableImports.update { it + (tripId to status) }
        }
    }

    fun cancelImport(tripId: Long) {
        val job = importJobs[tripId] ?: return
        mutableImports.update { states ->
            val running = states[tripId] as? PhotoImportState.Running ?: return@update states
            states + (tripId to running.copy(stopping = true))
        }
        job.cancel()
    }

    suspend fun setPhotoLocation(tripId: Long, photoId: Long, latitude: Double, longitude: Double) {
        database.photoDao().setPhotoLocation(tripId, photoId, latitude, longitude)
    }

    suspend fun setPhotoLocations(tripId: Long, photoIds: List<Long>, latitude: Double, longitude: Double) {
        if (photoIds.isEmpty()) return
        database.photoDao().setPhotoLocations(tripId, photoIds, latitude, longitude)
    }

    suspend fun clearPhotoLocations(tripId: Long, photoIds: List<Long>) {
        if (photoIds.isEmpty()) return
        database.photoDao().clearLocationsByIds(tripId, photoIds)
    }

    suspend fun deletePhotos(tripId: Long, photoIds: List<Long>) {
        if (photoIds.isEmpty()) return
        val app = getApplication<Application>()
        withContext(Dispatchers.IO) {
            PhotoImporter.importMutex.withLock {
                val dao = database.photoDao()
                val thumbnails = database.withTransaction {
                    if (database.tripDao().findById(tripId)?.coverPhotoId in photoIds) {
                        database.tripDao().setCover(tripId, null)
                    }
                    photoIds.chunked(500).flatMap { ids ->
                        dao.findThumbnailNames(tripId, ids).also { dao.deleteByIds(tripId, ids) }
                    }
                }
                // Keep original photos in the device gallery intact; only remove private thumbnails.
                for (fileName in thumbnails) {
                    photoThumbnailFile(app, fileName).delete()
                }
            }
        }
    }

    suspend fun editPlaceGroup(
        tripId: Long,
        groupKey: String,
        rawName: String,
        note: String,
        latitude: Double,
        longitude: Double,
    ) {
        val cleaned = rawName.trim().take(40)
        val dao = database.placeGroupLabelDao()
        if (cleaned.isEmpty() && note.isBlank()) {
            dao.deleteByKey(tripId, groupKey)
        } else {
            dao.upsert(
                PlaceGroupLabel(
                    tripId = tripId,
                    groupKey = groupKey,
                    name = cleaned,
                    note = note.trim().ifEmpty { null },
                    anchorLatitude = latitude,
                    anchorLongitude = longitude,
                ),
            )
        }
    }
}

sealed interface PhotoImportState {
    data class Running(val processed: Int = 0, val total: Int = 0, val stopping: Boolean = false) : PhotoImportState
    data object Cancelled : PhotoImportState
    data object Failed : PhotoImportState
    data class Completed(val result: PhotoImportResult) : PhotoImportState
}

sealed interface TripCreation {
    data object Idle : TripCreation
    data object Saving : TripCreation
    data object Failed : TripCreation
    data class Saved(val id: Long) : TripCreation
}
