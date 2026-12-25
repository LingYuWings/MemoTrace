package com.lingyuwings.memotrace.trip

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.Insert
import androidx.room.PrimaryKey
import androidx.room.Query
import java.time.DateTimeException
import java.time.LocalDate
import kotlinx.coroutines.flow.Flow

// Even if every character needs a JSON escape, the record fits the 1 MiB backup limit.
internal const val MAX_NOTE_LENGTH = 100_000

@Entity(
    tableName = "trip_notes",
    foreignKeys = [
        ForeignKey(
            entity = Trip::class,
            parentColumns = ["id"],
            childColumns = ["tripId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [
        Index(value = ["tripId", "day", "id"]),
        Index(value = ["tripId", "placeGroupKey", "day", "id"]),
    ],
)
data class TripNote(
    val tripId: Long,
    /** ISO local calendar date. Never convert a journal day through the device time zone. */
    val day: String,
    val body: String,
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val placeGroupKey: String? = null,
    val anchorLatitude: Double? = null,
    val anchorLongitude: Double? = null,
) {
    internal fun isValid(): Boolean {
        if (body.length > MAX_NOTE_LENGTH || body.isBlank() || day.length != 10) return false
        if (placeGroupKey != null && placeGroupKey.isBlank()) return false
        val validCoords = (anchorLatitude == null && anchorLongitude == null) ||
            (anchorLatitude != null && anchorLatitude in -90.0..90.0 &&
                anchorLongitude != null && anchorLongitude in -180.0..180.0)
        if (!validCoords) return false
        return try {
            val date = LocalDate.parse(day)
            date.year in 1..9999 && date.toString() == day
        } catch (_: DateTimeException) {
            false
        }
    }
}

data class TripNoteSummary(val tripId: Long, val noteCount: Int, val firstDay: String, val lastDay: String)

@Dao
interface TripNoteDao {
    // The tripId/day index covers this query. No journal bodies are needed on the home screen.
    @Query(
        """
        SELECT tripId, COUNT(*) AS noteCount, MIN(day) AS firstDay, MAX(day) AS lastDay
        FROM trip_notes GROUP BY tripId
        """,
    )
    fun observeSummaries(): Flow<List<TripNoteSummary>>

    @Query("SELECT * FROM trip_notes WHERE tripId = :tripId ORDER BY day DESC, id DESC")
    fun observe(tripId: Long): Flow<List<TripNote>>

    @Query("SELECT * FROM trip_notes WHERE tripId = :tripId ORDER BY id")
    suspend fun snapshot(tripId: Long): List<TripNote>

    @Insert
    suspend fun insert(note: TripNote): Long

    @Query(
        """
        UPDATE trip_notes
        SET day = :day, body = :body, placeGroupKey = :placeGroupKey,
            anchorLatitude = :anchorLatitude, anchorLongitude = :anchorLongitude
        WHERE tripId = :tripId AND id = :id
        """,
    )
    suspend fun edit(
        tripId: Long,
        id: Long,
        day: String,
        body: String,
        placeGroupKey: String? = null,
        anchorLatitude: Double? = null,
        anchorLongitude: Double? = null,
    ): Int

    @Query("DELETE FROM trip_notes WHERE tripId = :tripId AND id = :id")
    suspend fun delete(tripId: Long, id: Long): Int
}
