package com.lingyuwings.memotrace.trip

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import com.lingyuwings.memotrace.photo.TripPhoto
import com.lingyuwings.memotrace.photo.TripPhotoDao
import kotlinx.coroutines.flow.Flow

@Entity(tableName = "trips")
data class Trip(
    val title: String,
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val captureTimeZoneId: String? = null,
)

@Dao
interface TripDao {
    @Query("SELECT * FROM trips ORDER BY id DESC")
    fun observeTrips(): Flow<List<Trip>>

    @Insert
    suspend fun insert(trip: Trip): Long

    @Query("SELECT * FROM trips WHERE id = :tripId")
    suspend fun findById(tripId: Long): Trip?

    @Query("UPDATE trips SET captureTimeZoneId = :zone WHERE id = :tripId AND captureTimeZoneId IS NULL")
    suspend fun setCaptureTimeZone(tripId: Long, zone: String)

    @Query("UPDATE trips SET title = :title WHERE id = :tripId")
    suspend fun rename(tripId: Long, title: String): Int

    @Query("DELETE FROM trips WHERE id = :tripId")
    suspend fun deleteById(tripId: Long): Int
}

@Database(entities = [Trip::class, TripPhoto::class, PlaceGroupLabel::class], version = 3)
abstract class TripDatabase : RoomDatabase() {
    abstract fun tripDao(): TripDao
    abstract fun photoDao(): TripPhotoDao
    abstract fun placeGroupLabelDao(): PlaceGroupLabelDao

    companion object {
        private val migration1To2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE trips ADD COLUMN captureTimeZoneId TEXT")
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS trip_photos (
                        tripId INTEGER NOT NULL,
                        sourceUri TEXT NOT NULL,
                        contentHash TEXT NOT NULL,
                        thumbnailFileName TEXT NOT NULL,
                        capturedAtMillis INTEGER,
                        capturedAtText TEXT,
                        captureTimeSource TEXT,
                        captureOffset TEXT,
                        originalLatitude REAL,
                        originalLongitude REAL,
                        manualLatitude REAL,
                        manualLongitude REAL,
                        id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        FOREIGN KEY(tripId) REFERENCES trips(id) ON UPDATE NO ACTION ON DELETE CASCADE
                    )
                    """.trimIndent(),
                )
                db.execSQL(
                    "CREATE UNIQUE INDEX IF NOT EXISTS index_trip_photos_tripId_sourceUri " +
                        "ON trip_photos(tripId, sourceUri)",
                )
                db.execSQL(
                    "CREATE UNIQUE INDEX IF NOT EXISTS index_trip_photos_tripId_contentHash " +
                        "ON trip_photos(tripId, contentHash)",
                )
            }
        }

        private val migration2To3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS trip_place_groups (
                        tripId INTEGER NOT NULL,
                        groupKey TEXT NOT NULL,
                        name TEXT NOT NULL,
                        anchorLatitude REAL NOT NULL,
                        anchorLongitude REAL NOT NULL,
                        id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        FOREIGN KEY(tripId) REFERENCES trips(id) ON UPDATE NO ACTION ON DELETE CASCADE
                    )
                    """.trimIndent(),
                )
                db.execSQL(
                    "CREATE UNIQUE INDEX IF NOT EXISTS index_trip_place_groups_tripId_groupKey " +
                        "ON trip_place_groups(tripId, groupKey)",
                )
            }
        }

        @Volatile
        private var instance: TripDatabase? = null

        fun get(context: Context): TripDatabase = instance ?: synchronized(this) {
            instance ?: Room.databaseBuilder(
                context.applicationContext,
                TripDatabase::class.java,
                "memotrace.db",
            ).addMigrations(migration1To2, migration2To3).build().also { instance = it }
        }
    }
}
