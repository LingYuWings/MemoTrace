package com.lingyuwings.memotrace.photo

import android.content.Context
import android.content.Intent
import android.database.sqlite.SQLiteException
import android.net.Uri
import android.provider.MediaStore
import androidx.exifinterface.media.ExifInterface
import androidx.room.withTransaction
import com.lingyuwings.memotrace.trip.TripDatabase
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.time.ZoneId
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext

data class PhotoImportResult(
    val added: Int = 0,
    val skipped: Int = 0,
    val failed: Int = 0,
    val unsupported: Int = 0,
    val unreadable: Int = 0,
    val saveFailed: Int = 0,
    val duplicate: Int = 0,
    /** Added photos without GPS whose original could not be opened, so location may be redacted. */
    val locationRestricted: Int = 0,
    val reconnected: Int = 0,
)

internal data class RelinkProgress(
    val total: Int,
    val remaining: Int,
    val processed: Int = 0,
    val matched: Int = 0,
    val failed: Int = 0,
)

class PhotoImporter(context: Context, private val database: TripDatabase) {
    private val appContext = context.applicationContext
    private val resolver = appContext.contentResolver
    private val photos = database.photoDao()
    private val trips = database.tripDao()

    internal val pendingCount = photos.observePendingOriginalCount()

    suspend fun cleanUpThumbnails() = withContext(Dispatchers.IO) {
        importMutex.withLock {
            removeUnreferencedThumbnails(appContext, photos.thumbnailFileNames().toSet())
        }
    }

    suspend fun importPhotos(
        tripId: Long,
        uris: List<Uri>,
        onProgress: (processed: Int, total: Int) -> Unit = { _, _ -> },
    ): PhotoImportResult = withContext(Dispatchers.IO) {
        importMutex.withLock {
            if (uris.isEmpty()) return@withLock PhotoImportResult()
            val trip = trips.findById(tripId)
                ?: return@withLock PhotoImportResult(failed = uris.size, saveFailed = uris.size)
            val tripZone = trip.captureTimeZoneId?.let(ZoneId::of) ?: ZoneId.systemDefault()
            val canReadOriginal = MediaAccess.canReadOriginalLocation(appContext)

            // Pre-load existing trip rows once instead of 2 SQL queries per imported photo.
            val existingRows = photos.findAllByTrip(tripId)
            val existingByUri = ConcurrentHashMap<String, TripPhoto>(existingRows.size * 2)
            val existingByHash = ConcurrentHashMap<String, TripPhoto>(existingRows.size * 2)
            for (row in existingRows) {
                existingByUri[row.sourceUri] = row
                existingByHash[row.contentHash] = row
            }

            val claimLock = Any()
            val claimedUris = HashSet<String>(uris.size)
            val claimedHashes = HashSet<String>(uris.size)
            val outcomes = IntArray(Outcome.entries.size)
            var locationRestricted = 0
            val total = uris.size
            val processedCounter = AtomicInteger(0)
            val workerLimit = Semaphore(PARALLEL_IMPORT_WORKERS)
            onProgress(0, total)

            // Process in bounded chunks so the timeline populates progressively, Room writes stay batched,
            // and memory remains flat even when importing 1,000+ photos with no artificial cap.
            for (chunk in uris.chunked(IMPORT_DB_BATCH_SIZE)) {
                ensureActive()
                StagedThumbnails().use { pending ->
                    val chunkResults = coroutineScope {
                        chunk.map { uri ->
                            async(Dispatchers.IO) {
                                workerLimit.withPermit {
                                    try {
                                        prepareOne(
                                            tripId = tripId,
                                            uri = uri,
                                            tripZone = tripZone,
                                            canReadOriginal = canReadOriginal,
                                            existingByUri = existingByUri,
                                            existingByHash = existingByHash,
                                            claimLock = claimLock,
                                            claimedUris = claimedUris,
                                            claimedHashes = claimedHashes,
                                        ).also { result ->
                                            if (result is PreparedResult.Ready) pending.track(result.thumbnailFile)
                                        }
                                    } catch (_: UnsupportedPhotoException) {
                                        PreparedResult.OutcomeOnly(Outcome.UNSUPPORTED)
                                    } catch (_: IOException) {
                                        PreparedResult.OutcomeOnly(Outcome.UNREADABLE)
                                    } catch (_: SQLiteException) {
                                        PreparedResult.OutcomeOnly(Outcome.SAVE_FAILED)
                                    } catch (cancelled: CancellationException) {
                                        throw cancelled
                                    } catch (_: RuntimeException) {
                                        PreparedResult.OutcomeOnly(Outcome.UNREADABLE)
                                    } finally {
                                        val done = processedCounter.incrementAndGet()
                                        if (done == total || done % PROGRESS_NOTIFY_STRIDE == 0) {
                                            onProgress(done, total)
                                        }
                                    }
                                }
                            }
                        }.awaitAll()
                    }

                    val readyToInsert = ArrayList<PreparedResult.Ready>(chunkResults.size)
                    for (item in chunkResults) {
                        when (item) {
                            is PreparedResult.OutcomeOnly -> outcomes[item.outcome.ordinal]++
                            is PreparedResult.Ready -> readyToInsert.add(item)
                        }
                    }
                    if (readyToInsert.isEmpty()) return@use

                    currentCoroutineContext().ensureActive()
                    withContext(NonCancellable) commit@{
                        val rowIds = try {
                            database.withTransaction {
                                val ids = photos.insertAll(readyToInsert.map { it.photo })
                                trips.setCaptureTimeZone(tripId, tripZone.id)
                                ids
                            }
                        } catch (_: SQLiteException) {
                            outcomes[Outcome.SAVE_FAILED.ordinal] += readyToInsert.size
                            return@commit
                        }
                        rowIds.forEachIndexed { index, id ->
                            if (id > 0L) pending.publish(readyToInsert[index].thumbnailFile.name)
                        }
                        for (i in readyToInsert.indices) {
                            val item = readyToInsert[i]
                            val insertedId = rowIds.getOrElse(i) { -1L }
                            if (insertedId > 0L) {
                                outcomes[Outcome.ADDED.ordinal]++
                                val savedRow = item.photo.copy(id = insertedId)
                                existingByUri[savedRow.sourceUri] = savedRow
                                existingByHash[savedRow.contentHash] = savedRow
                                persistReadAccess(item.uri)
                                if (item.locationRestricted) locationRestricted++
                            } else {
                                outcomes[Outcome.DUPLICATE.ordinal]++
                            }
                        }
                    }
                }
            }

            onProgress(total, total)
            toImportResult(outcomes).copy(locationRestricted = locationRestricted)
        }
    }

    /** Match selected originals across all restored trips, without importing unrelated files. */
    internal suspend fun relink(
        uris: List<Uri>,
        onProgress: (RelinkProgress) -> Unit = {},
    ): RelinkProgress = withContext(Dispatchers.IO) {
        importMutex.withLock {
            val pending = photos.pendingOriginals()
            val byHash = pending.groupByTo(HashMap()) { it.contentHash }
            val selected = uris.distinct()
            val canReadOriginal = MediaAccess.canReadOriginalLocation(appContext)
            var progress = RelinkProgress(total = selected.size, remaining = pending.size)
            onProgress(progress)
            for (uri in selected) {
                ensureActive()
                if (byHash.isEmpty()) break
                try {
                    val initial = resolvePhotoSource(appContext, uri, canReadOriginal, verifyReadable = false)
                    val (source, hash) = hashPhotoWithFallback(initial)
                    val matches = byHash[hash]
                    if (matches != null) {
                        val iterator = matches.iterator()
                        while (iterator.hasNext()) {
                            ensureActive()
                            if (reconnect(iterator.next(), source, uri)) {
                                iterator.remove()
                                progress = progress.copy(matched = progress.matched + 1, remaining = progress.remaining - 1)
                                if (iterator.hasNext()) onProgress(progress)
                            }
                        }
                        if (matches.isEmpty()) byHash.remove(hash)
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: IOException) {
                    progress = progress.copy(failed = progress.failed + 1)
                } catch (_: RuntimeException) {
                    // A provider may revoke access or reject a single image. Continue with the rest.
                    progress = progress.copy(failed = progress.failed + 1)
                }
                progress = progress.copy(processed = progress.processed + 1)
                onProgress(progress)
            }
            progress
        }
    }

    private suspend fun reconnect(photo: TripPhoto, source: PhotoSource, uri: Uri): Boolean {
        val job = currentCoroutineContext()
        StagedThumbnails().use { staged ->
            val name = if (photo.thumbnailFileName == PENDING_THUMBNAIL) {
                val bitmap = decodePhotoThumbnail(resolver, source.readUri)
                try {
                    savePhotoThumbnail(appContext, bitmap).also(staged::track).name
                } finally {
                    bitmap.recycle()
                }
            } else photo.thumbnailFileName
            job.ensureActive()
            // Publish the file and URI together. Never touch notes, timestamps or cleared locations.
            return withContext(NonCancellable) {
                val updated = photos.reconnectOriginal(photo.id, photo.sourceUri, uri.toString(), name)
                if (updated == 1) {
                    staged.publish(name)
                    persistReadAccess(uri)
                }
                updated == 1
            }
        }
    }

    private suspend fun prepareOne(
        tripId: Long,
        uri: Uri,
        tripZone: ZoneId,
        canReadOriginal: Boolean,
        existingByUri: ConcurrentHashMap<String, TripPhoto>,
        existingByHash: ConcurrentHashMap<String, TripPhoto>,
        claimLock: Any,
        claimedUris: HashSet<String>,
        claimedHashes: HashSet<String>,
    ): PreparedResult {
        val sourceUri = uri.toString()
        val initialSource = resolvePhotoSource(
            context = appContext,
            uri = uri,
            canReadOriginalLocation = canReadOriginal,
            verifyReadable = false,
        )
        existingByUri[sourceUri]?.let { existing ->
            enrichDuplicate(existing, initialSource, tripZone)
            return PreparedResult.OutcomeOnly(Outcome.DUPLICATE)
        }
        val uriClaimed = synchronized(claimLock) { claimedUris.add(sourceUri) }
        if (!uriClaimed) return PreparedResult.OutcomeOnly(Outcome.DUPLICATE)

        val (source, hash) = hashPhotoWithFallback(initialSource)
        existingByHash[hash]?.let { existing ->
            if (existing.needsOriginal && reconnect(existing, source, uri)) {
                return PreparedResult.OutcomeOnly(Outcome.RECONNECTED)
            }
            if (!existing.needsOriginal) enrichDuplicate(existing, source, tripZone)
            return PreparedResult.OutcomeOnly(Outcome.DUPLICATE)
        }
        val hashClaimed = synchronized(claimLock) { claimedHashes.add(hash) }
        if (!hashClaimed) return PreparedResult.OutcomeOnly(Outcome.DUPLICATE)

        val bitmap = decodePhotoThumbnail(resolver, source.readUri)
        val thumbnail = try {
            savePhotoThumbnail(appContext, bitmap)
        } catch (_: IOException) {
            return PreparedResult.OutcomeOnly(Outcome.SAVE_FAILED)
        } finally {
            bitmap.recycle()
        }
        return try {
            val metadata = readMetadata(source, tripZone)
            currentCoroutineContext().ensureActive()
            PreparedResult.Ready(
                uri = uri,
                photo = TripPhoto(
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
                thumbnailFile = thumbnail,
                locationRestricted = metadata.latitude == null && !source.original,
            )
        } catch (error: Throwable) {
            thumbnail.delete()
            throw error
        }
    }

    private suspend fun hashPhotoWithFallback(source: PhotoSource): Pair<PhotoSource, String> {
        return try {
            source to hashPhoto(source.readUri)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            if (!source.original || source.readUri == source.fallbackUri) throw error
            val fallback = source.asFallback()
            fallback to hashPhoto(fallback.readUri)
        }
    }

    private suspend fun hashPhoto(uri: Uri): String {
        val digest = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(HASH_READ_BUFFER_BYTES)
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
            ?: if (source.original && source.readUri != source.fallbackUri) readExif(source.fallbackUri) else null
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

    private sealed interface PreparedResult {
        data class OutcomeOnly(val outcome: Outcome) : PreparedResult
        data class Ready(
            val uri: Uri,
            val photo: TripPhoto,
            val thumbnailFile: File,
            val locationRestricted: Boolean,
        ) : PreparedResult
    }

    private data class PhotoMetadata(
        val time: CaptureTime?,
        val latitude: Double?,
        val longitude: Double?,
    )

    private enum class Outcome { ADDED, DUPLICATE, RECONNECTED, UNSUPPORTED, UNREADABLE, SAVE_FAILED }

    private fun toImportResult(outcomes: IntArray): PhotoImportResult {
        val duplicate = outcomes[Outcome.DUPLICATE.ordinal]
        val unsupported = outcomes[Outcome.UNSUPPORTED.ordinal]
        val unreadable = outcomes[Outcome.UNREADABLE.ordinal]
        val saveFailed = outcomes[Outcome.SAVE_FAILED.ordinal]
        return PhotoImportResult(
            added = outcomes[Outcome.ADDED.ordinal],
            skipped = duplicate,
            failed = unsupported + unreadable + saveFailed,
            unsupported = unsupported,
            unreadable = unreadable,
            saveFailed = saveFailed,
            duplicate = duplicate,
            reconnected = outcomes[Outcome.RECONNECTED.ordinal],
        )
    }

    companion object {
        private const val PARALLEL_IMPORT_WORKERS = 4
        private const val IMPORT_DB_BATCH_SIZE = 24
        private const val HASH_READ_BUFFER_BYTES = 64 * 1024
        private const val PROGRESS_NOTIFY_STRIDE = 4
        internal val importMutex = Mutex()
    }
}
