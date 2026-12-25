package com.lingyuwings.memotrace.backup

import android.content.Context
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.room.withTransaction
import com.lingyuwings.memotrace.photo.PhotoImporter
import com.lingyuwings.memotrace.photo.StagedThumbnails
import com.lingyuwings.memotrace.photo.THUMBNAIL_EDGE
import com.lingyuwings.memotrace.photo.photoThumbnailFile
import com.lingyuwings.memotrace.photo.thumbnailDirectory
import com.lingyuwings.memotrace.trip.TripDatabase
import java.io.File
import java.io.IOException
import java.io.OutputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

internal enum class ExportFormat { JSON, ZIP }

internal data class BackupResult(val trips: Int, val photos: Int, val skipped: Int = 0)

internal class JournalBackup(private val context: Context, private val database: TripDatabase) {
    private val resolver get() = context.contentResolver
    private val temporaryDirectory get() = File(context.cacheDir, "journal-import")

    suspend fun cleanUp() = withContext(Dispatchers.IO) {
        PhotoImporter.importMutex.withLock {
            temporaryDirectory.listFiles()?.forEach { it.delete() }
        }
    }

    suspend fun export(
        destination: Uri,
        password: CharArray?,
        format: ExportFormat,
    ): BackupResult = withContext(Dispatchers.IO) {
        require(destination.scheme == "content")
        val output = resolver.openOutputStream(destination, "wt") ?: throw IOException()
        output.use { export(it, password, format) }
    }

    internal suspend fun export(
        output: OutputStream,
        password: CharArray?,
        format: ExportFormat,
    ): BackupResult = withContext(Dispatchers.IO) {
        PhotoImporter.importMutex.withLock {
            val rows = database.withTransaction {
                database.tripDao().snapshot().map { trip ->
                    ArchiveTrip(
                        trip,
                        database.photoDao().findAllByTrip(trip.id),
                        database.placeGroupLabelDao().snapshot(trip.id),
                        database.tripNoteDao().snapshot(trip.id),
                    )
                }
            }
            val job = currentCoroutineContext()
            when (format) {
                ExportFormat.JSON -> JournalJson.write(output, rows, password, job::ensureActive)
                ExportFormat.ZIP -> JournalArchive.write(output, rows, password, job::ensureActive) { photo ->
                    val file = photoThumbnailFile(context, photo.thumbnailFileName)
                    valid(file.length() in 1L..MAX_THUMBNAIL_BYTES.toLong())
                    file.readBytes().also { validateThumbnail(it, file.extension) }
                }
            }
            BackupResult(rows.size, rows.sumOf { it.photos.size })
        }
    }

    suspend fun restore(source: Uri, password: CharArray?): BackupResult = withContext(Dispatchers.IO) {
        require(source.scheme == "content")
        PhotoImporter.importMutex.withLock {
            // SAF providers can return non-seekable streams. ZipFile needs a complete central directory.
            temporaryDirectory.mkdirs()
            val archive = File.createTempFile("incoming-", ".tmp", temporaryDirectory)
            try {
                val input = resolver.openInputStream(source) ?: throw IOException()
                input.use {
                    archive.outputStream().use { output ->
                        val buffer = ByteArray(64 * 1024)
                        while (true) {
                            ensureActive()
                            val n = input.read(buffer)
                            if (n < 0) break
                            output.write(buffer, 0, n)
                        }
                    }
                }
                restoreLocked(archive, password)
            } finally {
                archive.delete()
            }
        }
    }

    internal suspend fun restore(file: File, password: CharArray?): BackupResult = withContext(Dispatchers.IO) {
        PhotoImporter.importMutex.withLock { restoreLocked(file, password) }
    }

    private suspend fun restoreLocked(archive: File, password: CharArray?): BackupResult {
        val job = currentCoroutineContext()
        // Detect by content. Document providers may report generic MIME types or change the filename.
        if (archive.inputStream().use { it.read() } != 'P'.code) {
            return archive.inputStream().buffered().use { input ->
                database.withTransaction {
                    var added = 0
                    var photos = 0
                    var skipped = 0
                    JournalJsonReader(input, job::ensureActive).read(password) { row ->
                        if (database.tripDao().containsBackupId(row.trip.backupId)) {
                            skipped++
                        } else {
                            insertTrip(row) { job.ensureActive() }
                            added++
                            photos += row.photos.size
                        }
                    }
                    // A bad digest or cancellation rolls back every provisional insert.
                    job.ensureActive()
                    BackupResult(added, photos, skipped)
                }
            }
        }
        val directory = thumbnailDirectory(context)
        directory.mkdirs()
        StagedThumbnails().use { staged ->
            val rows = JournalArchive.read(archive, password, job::ensureActive) { bytes, extension ->
                validateThumbnail(bytes, extension)
                // Only new, app-generated filenames are touched. Startup cleanup handles process death.
                val file = File.createTempFile("restored-", ".$extension", directory)
                staged.track(file)
                file.writeBytes(bytes)
                file.name
            }
            job.ensureActive()
            // Do not delete published files if cancellation races with Room returning from COMMIT.
            return withContext(NonCancellable) {
                val published = mutableListOf<String>()
                val result = database.withTransaction {
                    var skipped = 0
                    for (row in rows) {
                        job.ensureActive()
                        if (database.tripDao().containsBackupId(row.trip.backupId)) {
                            skipped++
                            continue
                        }
                        insertTrip(row) { name ->
                            job.ensureActive()
                            published.add(name)
                        }
                    }
                    job.ensureActive()
                    BackupResult(rows.size - skipped, published.size, skipped)
                }
                published.forEach(staged::publish)
                result
            }
        }
    }

    private suspend fun insertTrip(row: ArchiveTrip, onPhoto: (String) -> Unit) {
        val tripId = database.tripDao().insert(row.trip.copy(id = 0, coverPhotoId = null))
        val groupKeys = HashMap<String, String>()
        // The oldest local ID breaks timestamp ties and also determines the default place group key.
        for (photo in row.photos.sortedBy { it.id }) {
            val newId = database.photoDao().insert(photo.copy(id = 0, tripId = tripId))
            groupKeys["group-${photo.id}"] = "group-$newId"
            if (photo.id == row.trip.coverPhotoId) database.tripDao().setCover(tripId, newId)
            onPhoto(photo.thumbnailFileName)
        }
        row.labels.forEachIndexed { i, label ->
            // The original anchor photo may have been deleted. Preserve spatial matching in that case.
            val newKey = groupKeys[label.groupKey] ?: "anchor-$i"
            database.placeGroupLabelDao().upsert(label.copy(id = 0, tripId = tripId, groupKey = newKey))
        }
        for (note in row.notes) {
            currentCoroutineContext().ensureActive()
            val remappedKey = note.placeGroupKey?.let { groupKeys[it] ?: it }
            database.tripNoteDao().insert(note.copy(id = 0, tripId = tripId, placeGroupKey = remappedKey))
        }
    }
}

private fun validateThumbnail(bytes: ByteArray, extension: String) {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
    valid(bounds.outMimeType == if (extension == "png") "image/png" else "image/jpeg")
    valid(bounds.outWidth in 1..THUMBNAIL_EDGE && bounds.outHeight in 1..THUMBNAIL_EDGE)
    val image = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: throw InvalidBackupException()
    image.recycle()
}
