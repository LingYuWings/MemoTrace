package com.lingyuwings.memotrace.trip

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query

/**
 * Confirmed travel mode and locally cached route geometry for one segment in a trip.
 * Deleted automatically via CASCADE when its parent [Trip] is deleted.
 */
@Entity(
    tableName = "trip_segment_routes",
    foreignKeys = [
        ForeignKey(
            entity = Trip::class,
            parentColumns = ["id"],
            childColumns = ["tripId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [
        Index(value = ["tripId", "segmentKey"], unique = true),
    ],
)
data class TripSegmentRoute(
    val tripId: Long,
    val segmentKey: String,
    val mode: String,
    val provider: String? = null,
    val selectedIndex: Int = 0,
    val optionsJson: String? = null,
    val updatedAtMillis: Long = 0L,
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
)

/**
 * Shared local cache of searched routes keyed by (provider, mode, quantized endpoints) so
 * revisiting RouteQuerySheet or confirming a travel mode reuses the cached route without repeat API calls.
 */
@Entity(
    tableName = "route_search_cache",
    indices = [
        Index(value = ["updatedAtMillis"]),
    ],
)
data class CachedRouteQuery(
    @PrimaryKey val cacheKey: String,
    val provider: String,
    val mode: String,
    val optionsJson: String,
    val updatedAtMillis: Long = 0L,
)

@Dao
interface RouteCacheDao {
    @Query("SELECT * FROM trip_segment_routes WHERE tripId = :tripId")
    suspend fun findSegmentRoutes(tripId: Long): List<TripSegmentRoute>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertSegmentRoute(route: TripSegmentRoute): Long

    @Query("DELETE FROM trip_segment_routes WHERE tripId = :tripId AND segmentKey = :segmentKey")
    suspend fun deleteSegmentRoute(tripId: Long, segmentKey: String): Int

    @Query("SELECT * FROM route_search_cache WHERE cacheKey = :cacheKey LIMIT 1")
    suspend fun findQueryCache(cacheKey: String): CachedRouteQuery?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertQueryCache(entry: CachedRouteQuery)

    @Query(
        """
        DELETE FROM route_search_cache
        WHERE cacheKey NOT IN (
            SELECT cacheKey FROM route_search_cache
            ORDER BY updatedAtMillis DESC
            LIMIT :keepCount
        )
        """,
    )
    suspend fun pruneQueryCache(keepCount: Int = 300)
}
