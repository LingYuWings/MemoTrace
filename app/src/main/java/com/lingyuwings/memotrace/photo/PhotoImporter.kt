package com.lingyuwings.memotrace.photo

import android.content.Context
import android.content.Intent
import android.database.sqlite.SQLiteException
import android.net.Uri
import android.provider.MediaStore
import androidx.exifinterface.media.ExifInterface
import androidx.room.withTransaction
import com.lingyuwings.memotrace.trip.TripDatabase
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.IOException
import java.security.MessageDigest
import java.time.ZoneId

data class PhotoImportResult(
    val added: Int = 0,
    val skipped: Int = 0,
    val failed: Int = 0,
    val unsupported: Int = 0,
    val unreadable: Int = 0,
    val saveFailed: Int = 0,
    val duplicate: Int = 0,
    val overLimit: Int = 0,
    /** Added photos without GPS whose original could not be opened, so location may be redacted. */
    val locationRestricted: Int = 0,
)

class PhotoImporter(context: Context, private val database: TripDatabase) {
    private val appContext = context.applicationContext
    private val resolver = appContext.contentResolver
    private val photos = database.photoDao()
    private val trips = database.tripDao()

    suspend fun cleanUpThumbnails() = withContext(Dispatchers.IO) {
        importMutex.withLock {
            removeUnreferencedThumbnails(appContext, photos.thumbnailFileNames().toSet())
        }
    }

    suspend fun importPhotos(tripId: Long, uris: List<Uri>): PhotoImportResult =
        withContext(Dispatchers.IO) {
            importMutex.withLock {
                if (uris.isEmpty()) return@withLock PhotoImportResult()
                val trip = trips.findById(tripId)
                    ?: return@withLock PhotoImportResult(failed = uris.size, saveFailed = uris.size)
                val tripZone = trip.captureTimeZoneId?.let(ZoneId::of) ?: ZoneId.systemDefault()
                val outcomes = IntArray(Outcome.entries.size)
                var locationRestricted = 0
                for (uri in uris) {
                    ensureActive()
                    val outcome = try {
                        importOne(tripId, uri, tripZone) { locationRestricted++ }
                    } catch (_: UnsupportedPhotoException) {
                        Outcome.UNSUPPORTED
                    } catch (_: IOException) {
                        Outcome.UNREADABLE
                    } catch (_: SQLiteException) {
                        Outcome.SAVE_FAILED
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: RuntimeException) {
                        Outcome.UNREADABLE
                    }
                    outcomes[outcome.ordinal]++
                }
                toImportResult(outcomes).copy(locationRestricted = locationRestricted)
            }
        }

    private suspend fun importOne(
        tripId: Long,
        uri: Uri,
        tripZone: ZoneId,
        onLocationRestricted: () -> Unit,
    ): Outcome {
        val sourceUri = uri.toString()
        // Prefer the unredacted original so EXIF GPS survives Android's media location redaction.
        val source = resolvePhotoSource(appContext, uri)
        photos.findByUri(tripId, sourceUri)?.let {
            enrichDuplicate(it, source, tripZone)
            return Outcome.DUPLICATE
        }

        val hash = hashPhoto(source.readUri)
        photos.findByHash(tripId, hash)?.let {
            enrichDuplicate(it, source, tripZone)
            return Outcome.DUPLICATE
        }
        if (photos.count(tripId) >= MAX_PHOTOS_PER_TRIP) return Outcome.OVER_LIMIT

        val bitmap = decodePhotoThumbnail(resolver, source.readUri)
        val thumbnail = try {
            savePhotoThumbnail(appContext, bitmap)
        } catch (_: IOException) {
            return Outcome.SAVE_FAILED
        } finally {
            bitmap.recycle()
        }
        var committed = false
        try {
            val metadata = readMetadata(source, tripZone)
            currentCoroutineContext().ensureActive()
            // Complete the file/row handoff together if cancellation arrives during the database write.
            return withContext(NonCancellable) {
                val outcome = database.withTransaction {
                    if (photos.count(tripId) >= MAX_PHOTOS_PER_TRIP) return@withTransaction Outcome.OVER_LIMIT
                    photos.insert(
                        TripPhoto(
                            tripId = tripId,
                            sourceUri = sourceUri,
                            contentHash = hash,
                            thumbnailFileName = thumbnail.name,
                            capturedAtMillis = metadata.time?.millis,
                            capturedAtText = metadata.time?.text,
                            captureTimeSource = metadata.time?.source?.name,
                            captureOffset = metadata.time?.exifOffset,
                            originalLatitude = metadata.latitude,
                            originalLongitude = metadata.longitude,
                        ),
                    )
                    trips.setCaptureTimeZone(tripId, tripZone.id)
                    Outcome.ADDED
                }
                committed = outcome == Outcome.ADDED
                if (committed) {
                    persistReadAccess(uri)
                    if (metadata.latitude == null && !source.original) onLocationRestricted()
                }
                outcome
            }
        } finally {
            if (!committed) thumbnail.delete()
        }
    }

    private suspend fun hashPhoto(uri: Uri): String {
        val digest = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
        val coroutineContext = currentCoroutineContext()
        val input = resolver.openInputStream(uri) ?: throw IOException("Photo unavailable")
        input.use {
            while (true) {
                coroutineContext.ensureActive()
                val bytesRead = it.read(buffer)
                if (bytesRead < 0) break
                digest.update(buffer, 0, bytesRead)
            }
        }
        return digest.digest().toHexString()
    }

    private fun readMetadata(source: PhotoSource, tripZone: ZoneId): PhotoMetadata {
        // Some providers redact GPS. Missing coordinates stay null so the timeline can show it.
        val exif = readExif(source.readUri)
        val originalTime = exif?.getAttribute(ExifInterface.TAG_DATETIME_ORIGINAL)
        val originalOffset = exif?.getAttribute(ExifInterface.TAG_OFFSET_TIME_ORIGINAL)
        val time = parseCaptureTime(originalTime, originalOffset, null, tripZone)
            ?: parseCaptureTime(null, null, readSystemCaptureTime(source.mediaUri ?: source.readUri), tripZone)
        val coordinates = exif?.latLong?.takeIf {
            it[0] in -90.0..90.0 && it[1] in -180.0..180.0
        }
        return PhotoMetadata(time, coordinates?.get(0), coordinates?.get(1))
    }

    private fun readExif(uri: Uri): ExifInterface? {
        // A seekable descriptor lets ExifInterface parse HEIC reliably; streams are the fallback.
        try {
            resolver.openFileDescriptor(uri, "r")?.use { return ExifInterface(it.fileDescriptor) }
        } catch (_: IOException) {
        } catch (_: RuntimeException) {
        }
        return try {
            resolver.openInputStream(uri)?.use { ExifInterface(it) }
        } catch (_: IOException) {
            null
        } catch (_: RuntimeException) {
            null
        }
    }

    private fun readSystemCaptureTime(uri: Uri): Long? {
        val column = MediaStore.MediaColumns.DATE_TAKEN
        return try {
            resolver.query(uri, arrayOf(column), null, null, null)?.use { cursor ->
                val index = cursor.getColumnIndex(column)
                if (index >= 0 && cursor.moveToFirst() && !cursor.isNull(index)) cursor.getLong(index)
                else null
            }
        } catch (_: RuntimeException) {
            // Providers can omit or reject this optional column.
            null
        }
    }

    private suspend fun enrichDuplicate(photo: TripPhoto, source: PhotoSource, tripZone: ZoneId) {
        val alreadyHasExifTimeWithOffset =
            photo.captureTimeSource == CaptureTimeSource.EXIF.name && photo.captureOffsetKnown
        val alreadyHasGps = photo.originalLatitude != null && photo.originalLongitude != null
        if (alreadyHasExifTimeWithOffset && alreadyHasGps) return

        val metadata = readMetadata(source, tripZone)
        val hasOnlySystemTime = photo.captureTimeSource == CaptureTimeSource.MEDIA.name
        val time = metadata.time?.takeIf { candidate ->
            val addsOffset = !photo.captureOffsetKnown &&
                candidate.exifOffset != null && candidate.text == photo.capturedAtText
            val improvesExifTime = candidate.source == CaptureTimeSource.EXIF &&
                (hasOnlySystemTime || addsOffset)
            photo.capturedAtMillis == null || improvesExifTime
        }
        val useIncomingGps = !alreadyHasGps && metadata.latitude != null
        if (time == null && !useIncomingGps) return
        photos.updateOriginalMetadata(
            photoId = photo.id,
            millis = time?.millis ?: photo.capturedAtMillis,
            text = time?.text ?: photo.capturedAtText,
            source = time?.source?.name ?: photo.captureTimeSource,
            captureOffset = time?.exifOffset ?: photo.captureOffset,
            latitude = if (useIncomingGps) metadata.latitude else photo.originalLatitude,
            longitude = if (useIncomingGps) metadata.longitude else photo.originalLongitude,
        )
    }

    private fun persistReadAccess(uri: Uri) {
        try {
            resolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        } catch (_: RuntimeException) {
            // A provider may only grant temporary access. The private thumbnail remains usable.
        }
    }

    private data class PhotoMetadata(
        val time: CaptureTime?,
        val latitude: Double?,
        val longitude: Double?,
    )

    private enum class Outcome { ADDED, DUPLICATE, OVER_LIMIT, UNSUPPORTED, UNREADABLE, SAVE_FAILED }

    private fun toImportResult(outcomes: IntArray): PhotoImportResult {
        val duplicate = outcomes[Outcome.DUPLICATE.ordinal]
        val overLimit = outcomes[Outcome.OVER_LIMIT.ordinal]
        val unsupported = outcomes[Outcome.UNSUPPORTED.ordinal]
        val unreadable = outcomes[Outcome.UNREADABLE.ordinal]
        val saveFailed = outcomes[Outcome.SAVE_FAILED.ordinal]
        return PhotoImportResult(
            added = outcomes[Outcome.ADDED.ordinal],
            skipped = duplicate + overLimit,
            failed = unsupported + unreadable + saveFailed,
            unsupported = unsupported,
            unreadable = unreadable,
            saveFailed = saveFailed,
            duplicate = duplicate,
            overLimit = overLimit,
        )
    }

    companion object {
        const val MAX_PHOTOS_PER_TRIP = 200
        private val importMutex = Mutex()
    }
}
