package com.lingyuwings.memotrace.backup

import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import com.lingyuwings.memotrace.trip.TripDatabase
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], manifest = Config.NONE)
class BackupMigrationTest {
    @Test fun existingTripsReceiveUniqueIdsEvenWithIdenticalTitlesAndKeepJournalFields() {
        val config = SupportSQLiteOpenHelper.Configuration.builder(RuntimeEnvironment.getApplication())
            .callback(object : SupportSQLiteOpenHelper.Callback(5) {
                override fun onCreate(db: SupportSQLiteDatabase) {
                    db.execSQL(
                        "CREATE TABLE trips (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, title TEXT NOT NULL, " +
                            "captureTimeZoneId TEXT, note TEXT, coverPhotoId INTEGER)",
                    )
                    db.execSQL("INSERT INTO trips(title,note,coverPhotoId) VALUES ('A','kept',4),('A',NULL,NULL)")
                }
                override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
            })
            .build()
        FrameworkSQLiteOpenHelperFactory().create(config).use { helper ->
            val db = helper.writableDatabase
            TripDatabase.migration5To6.migrate(db)
            db.query("SELECT count(DISTINCT backupId) FROM trips WHERE length(backupId) = 32").use {
                it.moveToFirst()
                assertEquals(2, it.getInt(0))
            }
            db.query("SELECT note, coverPhotoId FROM trips WHERE id = 1").use {
                it.moveToFirst()
                assertEquals("kept", it.getString(0))
                assertEquals(4, it.getInt(1))
            }
        }
    }
}
