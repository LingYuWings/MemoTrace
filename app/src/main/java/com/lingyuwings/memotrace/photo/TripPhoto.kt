package com.lingyuwings.memotrace.photo

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Ignore
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Transaction
import com.lingyuwings.memotrace.trip.Trip
import kotlinx.coroutines.flow.Flow

// A reserved non-file name keeps missing thumbnails distinct from the thumbnail directory.
internal const val PENDING_THUMBNAIL = "pending"

@Entity(
    tableName = "trip_photos",
    foreignKeys = [
        ForeignKey(
            entity = Trip::class,
            parentColumns = ["id"],
            childColumns = ["tripId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [
        Index(value = ["tripId", "sourceUri"], unique = true),
        Index(value = ["tripId", "contentHash"], unique = true),
    ],
)
data class TripPhoto(
    val tripId: Long,
    val sourceUri: String,
    val contentHash: String,
    val thumbnailFileName: String,
    val capturedAtMillis: Long?,
    val capturedAtText: String?,
    val captureTimeSource: String?,
    val captureOffset: String?,
    val originalLatitude: Double?,
    val originalLongitude: Double?,
    val manualLatitude: Double? = null,
    val manualLongitude: Double? = null,
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val note: String? = null,
) {
    @get:Ignore
    val latitude: Double? get() = manualLatitude ?: originalLatitude

    @get:Ignore
    val longitude: Double? get() = manualLongitude ?: originalLongitude

    @get:Ignore
    val needsOriginal: Boolean get() = sourceUri.startsWith("restored:")

    @get:Ignore
    val isThumbnailOnly: Boolean get() = needsOriginal && thumbnailFileName != PENDING_THUMBNAIL

    @get:Ignore
    val captureOffsetKnown: Boolean
        get() = captureOffset != null || captureTimeSource == CaptureTimeSource.MEDIA.name
}

private val captureOrder = Comparator<TripPhoto> { a, b ->
    val first = a.capturedAtMillis
    val second = b.capturedAtMillis
    when {
        first == second -> a.id.compareTo(b.id)
        first == null -> 1
        second == null -> -1
        else -> first.compareTo(second)
    }
}

/** Room already orders by instant and id. Reuse that list when filters preserve its order. */
internal fun List<TripPhoto>.inCaptureOrder(): List<TripPhoto> {
    var previous: TripPhoto? = null
    for (photo in this) {
        if (previous != null && captureOrder.compare(previous, photo) > 0) return sortedWith(captureOrder)
        previous = photo
    }
    return this
}

data class TripPhotoPreview(
    val tripId: Long,
    val id: Long,
    val thumbnailFileName: String,
    val capturedAtMillis: Long?,
    val capturedAtText: String?,
    val isCover: Boolean = false,
)

@Dao
abstract class TripPhotoDao {
    @Query(
        """
        SELECT * FROM trip_photos WHERE tripId = :tripId
        ORDER BY capturedAtMillis IS NULL, capturedAtMillis, id
        """,
    )
    abstract fun observePhotos(tripId: Long): Flow<List<TripPhoto>>

    @Query(
        """
        SELECT p.tripId, p.id, p.thumbnailFileName, p.capturedAtMillis, p.capturedAtText,
               p.id IS t.coverPhotoId AS isCover
        FROM trip_photos p JOIN trips t ON t.id = p.tripId
        ORDER BY p.tripId, p.capturedAtMillis IS NULL, p.capturedAtMillis, p.id
        """,
    )
    abstract fun observeTripPreviews(): Flow<List<TripPhotoPreview>>

    @Query("UPDATE trip_photos SET note = :note WHERE tripId = :tripId AND id = :id")
    abstract suspend fun setNote(tripId: Long, id: Long, note: String?): Int

    @Query(
        """
        SELECT p.* FROM trip_photos p JOIN trips t ON t.id = p.tripId
        WHERE p.tripId = :tripId
        ORDER BY (p.id IS t.coverPhotoId) DESC, p.capturedAtMillis IS NULL, p.capturedAtMillis, p.id LIMIT 1
        """,
    )
    abstract fun observeCover(tripId: Long): Flow<TripPhoto?>

    @Query("SELECT COUNT(*) FROM trip_photos WHERE tripId = :tripId")
    abstract suspend fun count(tripId: Long): Int

    @Query("SELECT * FROM trip_photos WHERE tripId = :tripId ORDER BY id")
    abstract suspend fun findAllByTrip(tripId: Long): List<TripPhoto>

    @Query("SELECT * FROM trip_photos WHERE sourceUri GLOB 'restored:*' ORDER BY id")
    abstract suspend fun pendingOriginals(): List<TripPhoto>

    @Query("SELECT COUNT(*) FROM trip_photos WHERE sourceUri GLOB 'restored:*'")
    abstract fun observePendingOriginalCount(): Flow<Int>

    @Query(
        """UPDATE OR IGNORE trip_photos SET sourceUri = :uri, thumbnailFileName = :thumbnail
            WHERE id = :id AND sourceUri = :previous""",
    )
    abstract suspend fun reconnectOriginal(id: Long, previous: String, uri: String, thumbnail: String): Int

    @Query("SELECT * FROM trip_photos WHERE tripId = :tripId AND sourceUri = :uri")
    abstract suspend fun findByUri(tripId: Long, uri: String): TripPhoto?

    @Query("SELECT * FROM trip_photos WHERE tripId = :tripId AND contentHash = :hash")
    abstract suspend fun findByHash(tripId: Long, hash: String): TripPhoto?

    @Query("SELECT thumbnailFileName FROM trip_photos")
    abstract suspend fun thumbnailFileNames(): List<String>

    @Insert
    abstract suspend fun insert(photo: TripPhoto): Long

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    abstract suspend fun insertAll(photos: List<TripPhoto>): List<Long>

    @Query(
        """
        UPDATE trip_photos
        SET capturedAtMillis = :millis, capturedAtText = :text,
            captureTimeSource = :source, captureOffset = :captureOffset,
            originalLatitude = :latitude, originalLongitude = :longitude
        WHERE id = :photoId
        """,
    )
    abstract suspend fun updateOriginalMetadata(
        photoId: Long,
        millis: Long?,
        text: String?,
        source: String?,
        captureOffset: String?,
        latitude: Double?,
        longitude: Double?,
    )

    suspend fun setPhotoLocation(tripId: Long, photoId: Long, latitude: Double, longitude: Double) {
        setPhotoLocations(tripId, listOf(photoId), latitude, longitude)
    }

    // Bound SQLite parameter counts, while publishing each location edit as one map update.
    @Transaction
    open suspend fun setPhotoLocations(tripId: Long, photoIds: List<Long>, latitude: Double, longitude: Double) {
        require(latitude in -90.0..90.0 && longitude in -180.0..180.0)
        if (photoIds.isEmpty()) return
        for (chunk in photoIds.distinct().chunked(500)) {
            updateManualLocations(tripId, chunk, latitude, longitude)
        }
    }

    @Query("SELECT thumbnailFileName FROM trip_photos WHERE tripId = :tripId AND id IN (:photoIds)")
    abstract suspend fun findThumbnailNames(tripId: Long, photoIds: List<Long>): List<String>

    @Query("SELECT thumbnailFileName FROM trip_photos WHERE tripId = :tripId")
    abstract suspend fun findThumbnailNamesByTrip(tripId: Long): List<String>

    @Query("DELETE FROM trip_photos WHERE tripId = :tripId AND id IN (:photoIds)")
    abstract suspend fun deleteByIds(tripId: Long, photoIds: List<Long>): Int

    @Transaction
    open suspend fun clearLocationsByIds(tripId: Long, photoIds: List<Long>): Int {
        var count = 0
        for (chunk in photoIds.distinct().chunked(500)) count += clearLocations(tripId, chunk)
        return count
    }

    @Query(
        """
        UPDATE trip_photos
        SET originalLatitude = NULL, originalLongitude = NULL,
            manualLatitude = NULL, manualLongitude = NULL
        WHERE tripId = :tripId AND id IN (:photoIds)
        """,
    )
    protected abstract suspend fun clearLocations(tripId: Long, photoIds: List<Long>): Int

    @Query(
        """
        UPDATE trip_photos
        SET manualLatitude = :latitude, manualLongitude = :longitude
        WHERE tripId = :tripId AND id IN (:photoIds)
        """,
    )
    protected abstract suspend fun updateManualLocations(
        tripId: Long,
        photoIds: List<Long>,
        latitude: Double,
        longitude: Double,
    )
}
