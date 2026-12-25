package com.lingyuwings.memotrace.trip

import android.content.Context
import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import com.lingyuwings.memotrace.photo.TripPhoto
import com.lingyuwings.memotrace.photo.TripPhotoDao
import java.util.UUID
import kotlinx.coroutines.flow.Flow

@Entity(tableName = "trips", indices = [Index(value = ["backupId"], unique = true)])
data class Trip(
    val title: String,
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val captureTimeZoneId: String? = null,
    val note: String? = null,
    val coverPhotoId: Long? = null,
    @ColumnInfo(defaultValue = "''") val backupId: String = UUID.randomUUID().toString().replace("-", ""),
)

@Dao
interface TripDao {
    @Query("SELECT * FROM trips ORDER BY id DESC")
    fun observeTrips(): Flow<List<Trip>>

    @Query("SELECT * FROM trips ORDER BY id")
    suspend fun snapshot(): List<Trip>

    @Query("SELECT EXISTS(SELECT 1 FROM trips WHERE backupId = :backupId)")
    suspend fun containsBackupId(backupId: String): Boolean

    @Query("UPDATE trips SET coverPhotoId = :photoId WHERE id = :tripId")
    suspend fun setCover(tripId: Long, photoId: Long?)

    @Insert
    suspend fun insert(trip: Trip): Long

    @Query("SELECT * FROM trips WHERE id = :tripId")
    suspend fun findById(tripId: Long): Trip?

    @Query("UPDATE trips SET captureTimeZoneId = :zone WHERE id = :tripId AND captureTimeZoneId IS NULL")
    suspend fun setCaptureTimeZone(tripId: Long, zone: String)

    @Query("UPDATE trips SET title = :title, note = :note WHERE id = :tripId")
    suspend fun edit(tripId: Long, title: String, note: String?): Int

    @Query("DELETE FROM trips WHERE id = :tripId")
    suspend fun deleteById(tripId: Long): Int
}

@Database(
    entities = [
        Trip::class,
        TripNote::class,
        TripPhoto::class,
        PlaceGroupLabel::class,
        TripSegmentRoute::class,
        CachedRouteQuery::class,
    ],
    version = 8,
)
abstract class TripDatabase : RoomDatabase() {
    abstract fun tripDao(): TripDao
    abstract fun tripNoteDao(): TripNoteDao
    abstract fun photoDao(): TripPhotoDao
    abstract fun placeGroupLabelDao(): PlaceGroupLabelDao
    abstract fun routeCacheDao(): RouteCacheDao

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

        private val migration3To4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS trip_segment_routes (
                        tripId INTEGER NOT NULL,
                        segmentKey TEXT NOT NULL,
                        mode TEXT NOT NULL,
                        provider TEXT,
                        selectedIndex INTEGER NOT NULL,
                        optionsJson TEXT,
                        updatedAtMillis INTEGER NOT NULL,
                        id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        FOREIGN KEY(tripId) REFERENCES trips(id) ON UPDATE NO ACTION ON DELETE CASCADE
                    )
                    """.trimIndent(),
                )
                db.execSQL(
                    "CREATE UNIQUE INDEX IF NOT EXISTS index_trip_segment_routes_tripId_segmentKey " +
                        "ON trip_segment_routes(tripId, segmentKey)",
                )
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS route_search_cache (
                        cacheKey TEXT NOT NULL,
                        provider TEXT NOT NULL,
                        mode TEXT NOT NULL,
                        optionsJson TEXT NOT NULL,
                        updatedAtMillis INTEGER NOT NULL,
                        PRIMARY KEY(cacheKey)
                    )
                    """.trimIndent(),
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS index_route_search_cache_updatedAtMillis " +
                        "ON route_search_cache(updatedAtMillis)",
                )
            }
        }

        private val migration4To5 = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE trips ADD COLUMN note TEXT")
                db.execSQL("ALTER TABLE trips ADD COLUMN coverPhotoId INTEGER")
                db.execSQL("ALTER TABLE trip_place_groups ADD COLUMN note TEXT")
                db.execSQL("ALTER TABLE trip_photos ADD COLUMN note TEXT")
            }
        }

        internal val migration5To6 = object : Migration(5, 6) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE trips ADD COLUMN backupId TEXT NOT NULL DEFAULT ''")
                db.execSQL("UPDATE trips SET backupId = lower(hex(randomblob(16)))")
                db.execSQL("CREATE UNIQUE INDEX index_trips_backupId ON trips(backupId)")
            }
        }

        internal val migration6To7 = object : Migration(6, 7) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE trip_notes (
                        tripId INTEGER NOT NULL,
                        day TEXT NOT NULL,
                        body TEXT NOT NULL,
                        id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        FOREIGN KEY(tripId) REFERENCES trips(id) ON UPDATE NO ACTION ON DELETE CASCADE
                    )
                    """.trimIndent(),
                )
                db.execSQL("CREATE INDEX index_trip_notes_tripId_day_id ON trip_notes(tripId, day, id)")
            }
        }

        internal val migration7To8 = object : Migration(7, 8) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE trip_notes ADD COLUMN placeGroupKey TEXT")
                db.execSQL("ALTER TABLE trip_notes ADD COLUMN anchorLatitude REAL")
                db.execSQL("ALTER TABLE trip_notes ADD COLUMN anchorLongitude REAL")
                db.execSQL(
                    "CREATE INDEX index_trip_notes_tripId_placeGroupKey_day_id " +
                        "ON trip_notes(tripId, placeGroupKey, day, id)",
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
            ).addMigrations(
                migration1To2,
                migration2To3,
                migration3To4,
                migration4To5,
                migration5To6,
                migration6To7,
                migration7To8,
            )
                .build().also { instance = it }
        }
    }
}
