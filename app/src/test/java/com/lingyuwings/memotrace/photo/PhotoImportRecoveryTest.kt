package com.lingyuwings.memotrace.photo

import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import androidx.room.Room
import com.lingyuwings.memotrace.backup.ExportFormat
import com.lingyuwings.memotrace.backup.JournalBackup
import com.lingyuwings.memotrace.trip.Trip
import com.lingyuwings.memotrace.trip.TripDatabase
import java.io.File
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], manifest = Config.NONE)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PhotoImportRecoveryTest {
    @Test fun failedLastBatchNeverPartiallyMovesOrClearsALargePhotoSelection() = runBlocking {
        val app = RuntimeEnvironment.getApplication()
        val db = Room.inMemoryDatabaseBuilder(app, TripDatabase::class.java).allowMainThreadQueries().build()
        try {
            val trip = db.tripDao().insert(Trip("批量补填"))
            val photos = db.photoDao()
            val ids = photos.insertAll((1..1001).map { i ->
                TripPhoto(trip, "sample-$i", "hash-$i", "$i.png", null, null, null, null, 0.0, 0.0)
            })
            val sql = db.openHelper.writableDatabase
            sql.execSQL(
                "CREATE TRIGGER fail_last BEFORE UPDATE ON trip_photos WHEN OLD.id = ${ids.last()} " +
                    "BEGIN SELECT RAISE(ABORT, 'stop'); END",
            )
            assertTrue(runCatching { photos.setPhotoLocations(trip, ids, 1.0, 1.0) }.isFailure)
            assertTrue(photos.findAllByTrip(trip).all { it.manualLatitude == null })
            assertTrue(runCatching { photos.clearLocationsByIds(trip, ids) }.isFailure)
            assertTrue(photos.findAllByTrip(trip).all { it.originalLatitude == 0.0 })
            sql.execSQL("DROP TRIGGER fail_last")
            photos.setPhotoLocations(trip, ids, 1.0, 1.0)
            assertTrue(photos.findAllByTrip(trip).all { it.latitude == 1.0 })
            assertEquals(ids.size, photos.clearLocationsByIds(trip, ids + ids.first()))
            assertTrue(photos.findAllByTrip(trip).all { it.latitude == null && it.longitude == null })
        } finally {
            db.close()
        }
    }

    @Test fun batchRelinkOnlyMatchesPendingRecordsAcrossTripsAndResumesAfterCancellation() = runBlocking {
        val app = RuntimeEnvironment.getApplication()
        fun image(name: String, color: Int): File {
            val file = File(app.cacheDir, name)
            val bitmap = Bitmap.createBitmap(12, 12, Bitmap.Config.ARGB_8888)
            bitmap.eraseColor(color)
            file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
            bitmap.recycle()
            return file
        }
        val first = image("first.png", Color.BLUE)
        val second = image("second.png", Color.RED)
        val extra = image("extra.png", Color.YELLOW)
        val source = Room.inMemoryDatabaseBuilder(app, TripDatabase::class.java).build()
        val importer = PhotoImporter(app, source)
        val id = source.tripDao().insert(Trip("甲"))
        val other = source.tripDao().insert(Trip("乙"))
        importer.importPhotos(id, listOf(Uri.fromFile(first), Uri.fromFile(second)))
        importer.importPhotos(other, listOf(Uri.fromFile(first)))
        val cover = source.photoDao().findAllByTrip(id).first()
        source.tripDao().setCover(id, cover.id)
        source.photoDao().setNote(id, cover.id, "保留")
        source.photoDao().setPhotoLocation(id, cover.id, 0.0, 0.0)
        val file = File(app.cacheDir, "backup.json")
        JournalBackup(app, source).export(file.outputStream(), null, ExportFormat.JSON)
        source.close()
        val moved = File(app.cacheDir, "new/renamed.png")
        moved.parentFile!!.mkdirs()
        assertTrue(first.renameTo(moved))
        val db = Room.inMemoryDatabaseBuilder(app, TripDatabase::class.java).build()
        try {
            val backup = JournalBackup(app, db)
            backup.restore(file, null)
            val photos = PhotoImporter(app, db)
            photos.cleanUpThumbnails()
            val candidates = listOf(moved, extra, second).map(Uri::fromFile)
            val work = launch {
                photos.relink(candidates) { if (it.processed == 1) cancel() }
            }
            work.join()
            assertTrue(work.isCancelled)
            assertEquals(1, db.photoDao().pendingOriginals().size)
            val missing = Uri.fromFile(File(app.cacheDir, "missing.png"))
            val partial = photos.relink(listOf(candidates[0], candidates[0], missing, candidates[1]))
            assertEquals(3, partial.processed)
            assertEquals(1, partial.failed)
            assertEquals(0, partial.matched)
            assertEquals(1, partial.remaining)
            val result = photos.relink(candidates)
            assertEquals(1, result.matched)
            assertEquals(0, result.remaining)
            val trip = db.tripDao().snapshot().first()
            val rows = db.photoDao().findAllByTrip(trip.id)
            assertEquals(2, rows.size)
            val restored = rows.single { it.id == trip.coverPhotoId }
            assertEquals("保留", restored.note)
            assertEquals(0.0, restored.manualLatitude!!, 0.0)
            assertEquals(Uri.fromFile(moved).toString(), restored.sourceUri)
            assertEquals(3, db.photoDao().thumbnailFileNames().toSet().size)
            assertTrue(db.photoDao().thumbnailFileNames().all { photoThumbnailFile(app, it).length() > 0 })
            assertTrue(db.photoDao().pendingOriginals().isEmpty())

            // The normal add-photos path must also rebuild a JSON placeholder without a duplicate row.
            val single = Room.inMemoryDatabaseBuilder(app, TripDatabase::class.java).build()
            try {
                JournalBackup(app, single).restore(file, null)
                val singleId = single.tripDao().snapshot().first().id
                val result = PhotoImporter(app, single).importPhotos(singleId, listOf(Uri.fromFile(moved)))
                assertEquals(1, result.reconnected)
                assertEquals(0, result.added)
                val linked = single.photoDao().findByHash(singleId, cover.contentHash)!!
                assertTrue(photoThumbnailFile(app, linked.thumbnailFileName).isFile)
                assertEquals("保留", linked.note)
            } finally {
                single.close()
            }
        } finally {
            db.close()
        }
    }

    @Test fun cancelMidBatchReopenRetryAndReconnectAfterRestore() = runBlocking {
        val app = RuntimeEnvironment.getApplication()
        val uris = (0 until 48).map { index ->
            val file = File(app.cacheDir, "generated-$index.png")
            val bitmap = Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888)
            bitmap.eraseColor(Color.rgb(index * 5, 120, 80))
            file.outputStream().use { assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }
            bitmap.recycle()
            Uri.fromFile(file)
        }
        fun open() = Room.databaseBuilder(app, TripDatabase::class.java, "cancel-test.db").build()
        val initial = open()
        val id = initial.tripDao().insert(Trip("导入测试"))
        val importer = PhotoImporter(app, initial)
        val work = launch {
            importer.importPhotos(id, uris) { processed, _ ->
                if (processed >= 28) cancel()
            }
        }
        work.join()
        assertTrue(work.isCancelled)
        val saved = initial.photoDao().findAllByTrip(id)
        assertEquals(24, saved.size)
        assertEquals(saved.map { it.thumbnailFileName }.toSet(), thumbnailDirectory(app).list().orEmpty().toSet())
        initial.close()

        val reopened = open()
        val afterRestart = PhotoImporter(app, reopened)
        afterRestart.cleanUpThumbnails()
        val retry = afterRestart.importPhotos(id, uris)
        assertEquals(24, retry.added)
        assertEquals(24, retry.skipped)
        assertEquals(48, reopened.photoDao().count(id))
        assertEquals(48, thumbnailDirectory(app).list().orEmpty().size)
        val first = reopened.photoDao().findAllByTrip(id).first()
        reopened.photoDao().setNote(id, first.id, "保留")
        reopened.photoDao().setPhotoLocation(id, first.id, 0.0, 0.0)
        val zip = File(app.cacheDir, "generated.zip")
        JournalBackup(app, reopened).export(zip.outputStream(), null, ExportFormat.ZIP)
        reopened.close()

        val destination = Room.inMemoryDatabaseBuilder(app, TripDatabase::class.java).build()
        JournalBackup(app, destination).restore(zip, null)
        val restoredTrip = destination.tripDao().snapshot().single()
        val result = PhotoImporter(app, destination).importPhotos(restoredTrip.id, uris.take(1))
        assertEquals(1, result.reconnected)
        assertEquals(48, destination.photoDao().count(restoredTrip.id))
        val reconnected = destination.photoDao().findByHash(restoredTrip.id, first.contentHash)!!
        assertFalse(reconnected.isThumbnailOnly)
        assertEquals("保留", reconnected.note)
        assertEquals(0.0, reconnected.manualLatitude!!, 0.0)
        destination.close()
    }
}
