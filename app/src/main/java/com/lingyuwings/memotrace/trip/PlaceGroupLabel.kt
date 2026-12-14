package com.lingyuwings.memotrace.trip

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Entity(
    tableName = "trip_place_groups",
    foreignKeys = [
        ForeignKey(
            entity = Trip::class,
            parentColumns = ["id"],
            childColumns = ["tripId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [
        Index(value = ["tripId", "groupKey"], unique = true),
    ],
)
data class PlaceGroupLabel(
    val tripId: Long,
    val groupKey: String,
    val name: String,
    val anchorLatitude: Double,
    val anchorLongitude: Double,
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val note: String? = null,
)

@Dao
interface PlaceGroupLabelDao {
    @Query("SELECT * FROM trip_place_groups WHERE tripId = :tripId ORDER BY id ASC")
    fun observeLabels(tripId: Long): Flow<List<PlaceGroupLabel>>

    @Query("SELECT * FROM trip_place_groups WHERE tripId = :tripId ORDER BY id")
    suspend fun snapshot(tripId: Long): List<PlaceGroupLabel>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(label: PlaceGroupLabel): Long

    @Query("DELETE FROM trip_place_groups WHERE tripId = :tripId AND groupKey = :groupKey")
    suspend fun deleteByKey(tripId: Long, groupKey: String)
}
