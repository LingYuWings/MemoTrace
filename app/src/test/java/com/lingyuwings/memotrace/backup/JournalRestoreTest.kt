package com.lingyuwings.memotrace.backup

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Bitmap
import android.net.Uri
import androidx.room.Room
import com.lingyuwings.memotrace.R
import com.lingyuwings.memotrace.map.buildPhotoPlaceGroups
import com.lingyuwings.memotrace.photo.PENDING_THUMBNAIL
import com.lingyuwings.memotrace.photo.PhotoImporter
import com.lingyuwings.memotrace.photo.TripPhoto
import com.lingyuwings.memotrace.photo.photoThumbnailFile
import com.lingyuwings.memotrace.photo.thumbnailDirectory
import com.lingyuwings.memotrace.trip.PlaceGroupLabel
import com.lingyuwings.memotrace.trip.Trip
import com.lingyuwings.memotrace.trip.TripDatabase
import com.lingyuwings.memotrace.ui.BackupController
import com.lingyuwings.memotrace.ui.BackupState
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.util.Locale
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], manifest = Config.NONE)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class JournalRestoreTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()
    private lateinit var database: TripDatabase
    private lateinit var storage: JournalBackup
    private lateinit var archive: File
    private lateinit var original: ByteArray

    private fun newDatabase() = Room.inMemoryDatabaseBuilder(context, TripDatabase::class.java)
        .allowMainThreadQueries().build()

    @Before fun prepareSourceAndCleanInstallation() = runBlocking {
        shadowOf(RuntimeEnvironment.getApplication()).denyPermissions(
            Manifest.permission.READ_MEDIA_IMAGES, Manifest.permission.ACCESS_MEDIA_LOCATION,
        )
        val source = newDatabase()
        val tripId = source.tripDao().insert(Trip("公园", note = "旅行备注"))
        val file = photoThumbnailFile(context, "test.png")
        file.parentFile!!.mkdirs()
        val bitmap = Bitmap.createBitmap(12, 12, Bitmap.Config.ARGB_8888)
        file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        bitmap.recycle()
        original = file.readBytes()
        val photo = TripPhoto(
            tripId, "test", "a".repeat(64), file.name, 1000, "1970-01-01 00:00:01", "EXIF", "+00:00",
            null, null, 0.0, 0.0, note = "照片备注",
        )
        val cover = source.photoDao().insert(photo)
        source.photoDao().insert(photo.copy(
            sourceUri = "test2", contentHash = "b".repeat(64), capturedAtMillis = 500, note = "较早",
        ))
        source.tripDao().setCover(tripId, cover)
        source.placeGroupLabelDao().upsert(PlaceGroupLabel(tripId, "group-$cover", "湖边", 0.0, 0.0, note = "地点备注"))
        source.tripDao().insert(Trip("空旅行"))
        archive = File(context.cacheDir, "archive.zip")
        val chinese = context.createConfigurationContext(Configuration().apply { setLocale(Locale.SIMPLIFIED_CHINESE) })
        JournalBackup(chinese, source).export(archive.outputStream(), null, ExportFormat.ZIP)
        source.close()
        file.delete()
        database = newDatabase()
        storage = JournalBackup(context, database)
    }

    @After fun closeDatabase() = database.close()

    @Test fun jsonDocumentRestoresOfflineAndKeepsEditsOnRepeat() = runBlocking {
        storage.restore(archive, null)
        val output = ByteArrayOutputStream()
        storage.export(output, null, ExportFormat.JSON)
        val document = Uri.Builder().scheme("content").authority("archive.test").appendPath("input").build()
        shadowOf(context.contentResolver).registerInputStreamSupplier(document) {
            ByteArrayInputStream(output.toByteArray())
        }
        database.close()
        database = newDatabase()
        storage = JournalBackup(context, database)
        val local = database.tripDao().insert(Trip("本机"))
        database.photoDao().insert(TripPhoto(local, "local", "c".repeat(64), "x.jpg", null, null, null, null, null, null))
        val before = thumbnailDirectory(context).list().orEmpty().toSet()
        assertEquals(BackupResult(2, 2), storage.restore(document, null))
        val trip = database.tripDao().snapshot()[1]
        val photos = database.photoDao().observePhotos(trip.id).first()
        assertEquals(listOf("较早", "照片备注"), photos.map { it.note })
        assertEquals(photos.last().id, trip.coverPhotoId)
        assertTrue(photos.all { it.needsOriginal && it.thumbnailFileName == PENDING_THUMBNAIL })
        val place = buildPhotoPlaceGroups(photos, database.placeGroupLabelDao().snapshot(trip.id)).single()
        assertEquals("湖边", place.customName)
        assertEquals("地点备注", place.note)
        assertEquals(before, thumbnailDirectory(context).list().orEmpty().toSet())
        database.tripDao().edit(trip.id, "保留修改", null)
        assertEquals(BackupResult(0, 0, 2), storage.restore(document, null))
        assertEquals("保留修改", database.tripDao().findById(trip.id)!!.title)
    }

    @Test fun encryptedJsonRejectsWrongPasswordCorruptionTruncationAndFutureVersionsAtomically() = runBlocking {
        storage.restore(archive, null)
        val file = File(context.cacheDir, "journal.json")
        val secret = "example".toCharArray()
        storage.export(file.outputStream(), secret, ExportFormat.JSON)
        val data = file.readText()
        database.close()
        database = newDatabase()
        storage = JournalBackup(context, database)
        val local = database.tripDao().insert(Trip("本机"))
        assertTrue(runCatching { storage.restore(file, "wrong".toCharArray()) }.exceptionOrNull() is BackupPasswordException)
        file.writeText(data.replace("\"version\":1", "\"version\":4"))
        assertTrue(runCatching { storage.restore(file, secret) }.exceptionOrNull() is BackupVersionException)
        val offset = data.indexOf("\"checksum\":\"") + "\"checksum\":\"".length
        val changed = data.replaceRange(offset, offset + 1, if (data[offset] == 'A') "B" else "A")
        for (bad in listOf(changed, data.dropLast(12), data + "{}")) {
            file.writeText(bad)
            assertTrue(runCatching { storage.restore(file, secret) }.isFailure)
            assertEquals(listOf(local), database.tripDao().snapshot().map { it.id })
        }
        file.writeText(data)
        assertEquals(BackupResult(2, 2), storage.restore(file, secret))
    }

    @Test fun jsonDocumentExportWorksWithoutPhotoPermissionOrThumbnails() = runBlocking {
        storage.restore(archive, null)
        database.photoDao().thumbnailFileNames().forEach { photoThumbnailFile(context, it).delete() }
        val document = Uri.Builder().scheme("content").authority("archive.test").appendPath("journal").build()
        val stream = ByteArrayOutputStream()
        shadowOf(context.contentResolver).registerOutputStreamSupplier(document) { stream }
        assertEquals(BackupResult(2, 2), storage.export(document, null, ExportFormat.JSON))
        val trips = parseRecord(stream.toByteArray()).getAsJsonArray("trips")
        assertEquals(2, trips.size())
        val first = trips.first().asJsonObject
        assertEquals("旅行备注", first.getAsJsonObject("trip").string("note"))
        assertEquals(2, first.getAsJsonArray("photos").size())
        assertEquals("地点备注", first.getAsJsonArray("places").single().asJsonObject.string("note"))
        assertEquals(0, trips.last().asJsonObject.getAsJsonArray("photos").size())
    }

    @Test fun cancelledOrExpiredPickerCannotWritePlaintextAndFailedJsonWritesNeverReportSuccess() = runBlocking {
        val controller = BackupController(storage, this, PhotoImporter(context, database))
        val document = Uri.Builder().scheme("content").authority("archive.test").appendPath("failed").build()
        val password = "example".toCharArray()
        controller.prepareExport(password)
        controller.exportTo(null)
        assertTrue(password.all { it == '\u0000' })
        controller.exportTo(document)
        assertEquals(BackupState.Message(R.string.backup_export_expired), controller.state.value)

        shadowOf(context.contentResolver).registerOutputStreamSupplier(document) {
            object : OutputStream() {
                override fun write(b: Int) = throw IOException("interrupted")
            }
        }
        controller.prepareExport(charArrayOf())
        controller.exportTo(document)
        val result = withTimeout(5000) { controller.state.first { it !is BackupState.Running } }
        assertEquals(BackupState.Message(R.string.backup_json_failed), result)
    }

    @Test fun encryptedDocumentStreamRoundTripAndWrongPasswordLeaveNoPrivateStagingFiles() = runBlocking {
        val document = Uri.Builder().scheme("content").authority("archive.test").appendPath("export").build()
        val resolver = shadowOf(context.contentResolver)
        val stream = ByteArrayOutputStream()
        resolver.registerOutputStreamSupplier(document) { stream }
        storage.restore(archive, null)
        val secret = "test-password-123".toCharArray()
        assertEquals(BackupResult(2, 2), storage.export(document, secret, ExportFormat.ZIP))
        assertTrue(stream.size() > 0)
        database.close()
        database = newDatabase()
        storage = JournalBackup(context, database)
        resolver.registerInputStreamSupplier(document) { ByteArrayInputStream(stream.toByteArray()) }
        val before = thumbnailDirectory(context).list()!!.toSet()
        val failure = runCatching { storage.restore(document, "wrong".toCharArray()) }.exceptionOrNull()
        assertTrue(failure is BackupPasswordException)
        assertTrue(database.tripDao().snapshot().isEmpty())
        assertEquals(before, thumbnailDirectory(context).list()!!.toSet())
        assertEquals(BackupResult(2, 2), storage.restore(document, secret))
        assertTrue(File(context.cacheDir, "journal-import").list().orEmpty().isEmpty())
    }

    @Test fun interruptedDocumentReadAndCorruptImageDoNotPublishAnything() = runBlocking {
        val id = database.tripDao().insert(Trip("保留"))
        val document = Uri.Builder().scheme("content").authority("archive.test").appendPath("input").build()
        shadowOf(context.contentResolver).registerInputStreamSupplier(document) {
            object : ByteArrayInputStream(archive.readBytes()) {
                override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
                    if (pos > 0) throw IOException("interrupted")
                    return super.read(buffer, offset, minOf(32, length))
                }
            }
        }
        assertTrue(runCatching { storage.restore(document, null) }.exceptionOrNull() is IOException)
        assertTrue(File(context.cacheDir, "journal-import").list().orEmpty().isEmpty())
        val rows = JournalArchive.read(archive, null) { _, ext -> "mock.$ext" }
        var number = 0
        JournalArchive.write(archive.outputStream(), rows, null) {
            if (number++ == 0) original else byteArrayOf(0, 1, 2)
        }
        assertTrue(runCatching { storage.restore(archive, null) }.exceptionOrNull() is InvalidBackupException)
        assertEquals(listOf(id), database.tripDao().snapshot().map { it.id })
        assertTrue(thumbnailDirectory(context).list().orEmpty().isEmpty())
    }

    @Test fun corruptPrivateThumbnailCannotProduceASuccessfulButUnrestorableBackup() = runBlocking {
        storage.restore(archive, null)
        val thumbnail = database.photoDao().thumbnailFileNames().first()
        photoThumbnailFile(context, thumbnail).writeBytes(byteArrayOf(0, 1, 2))
        val failure = runCatching { storage.export(ByteArrayOutputStream(), null, ExportFormat.ZIP) }.exceptionOrNull()
        assertTrue(failure is InvalidBackupException)
        assertEquals(2, database.tripDao().snapshot().size)
    }

    @Test fun cleanInstallRestoresTimeOrderPlacesCoverAndPrivateThumbnailWithoutMediaAccess() = runBlocking {
        assertEquals(PackageManager.PERMISSION_DENIED, context.checkSelfPermission(Manifest.permission.READ_MEDIA_IMAGES))
        assertEquals(BackupResult(2, 2), storage.restore(archive, null))
        val trip = database.tripDao().snapshot().first()
        assertEquals("旅行备注", trip.note)
        val photos = database.photoDao().observePhotos(trip.id).first()
        assertEquals(listOf("较早", "照片备注"), photos.map { it.note })
        assertTrue(photos.all { it.isThumbnailOnly })
        assertEquals(photos.last().id, trip.coverPhotoId)
        val places = buildPhotoPlaceGroups(photos, database.placeGroupLabelDao().snapshot(trip.id))
        assertEquals("湖边", places.single().customName)
        assertEquals("地点备注", places.single().note)
        assertArrayEquals(original, photoThumbnailFile(context, photos.first().thumbnailFileName).readBytes())
    }

    @Test fun restoringInEnglishKeepsOriginalJournalTextAndCaptureMetadata() = runBlocking {
        val english = context.createConfigurationContext(Configuration().apply { setLocale(Locale.US) })
        val restored = JournalBackup(english, database).restore(archive, null)
        assertEquals(BackupResult(2, 2), restored)
        val trip = database.tripDao().snapshot().first()
        assertEquals("公园", trip.title)
        assertEquals("旅行备注", trip.note)
        val photos = database.photoDao().observePhotos(trip.id).first()
        val cover = photos.single { it.id == trip.coverPhotoId }
        assertEquals("照片备注", cover.note)
        assertEquals("1970-01-01 00:00:01", cover.capturedAtText)
        assertEquals(1_000L, cover.capturedAtMillis)
        assertEquals("+00:00", cover.captureOffset)
        val place = buildPhotoPlaceGroups(photos, database.placeGroupLabelDao().snapshot(trip.id)).single()
        assertEquals("湖边", place.customName)
        assertEquals("地点备注", place.note)
    }

    @Test fun sameTitleAndCollidingLocalIdsDoNotOverwriteAndRepeatKeepsLocalEdits() = runBlocking {
        val local = database.tripDao().insert(Trip("公园", note = "保留"))
        database.photoDao().insert(TripPhoto(
            local, "own", "a".repeat(64), "own.png", null, null, null, null, null, null,
        ))
        storage.restore(archive, null)
        val restored = database.tripDao().snapshot()[1]
        assertTrue(restored.coverPhotoId!! > 1)
        assertEquals("group-${restored.coverPhotoId}", database.placeGroupLabelDao().snapshot(restored.id).single().groupKey)
        database.tripDao().edit(restored.id, "已编辑", "本机修改")
        val files = thumbnailDirectory(context).list()!!.toSet()
        assertEquals(BackupResult(0, 0, skipped = 2), storage.restore(archive, null))
        assertEquals(files, thumbnailDirectory(context).list()!!.toSet())
        assertEquals("保留", database.tripDao().findById(local)!!.note)
        assertEquals("本机修改", database.tripDao().findById(restored.id)!!.note)
        assertEquals(3, database.tripDao().snapshot().size)
    }

    @Test fun failureDuringSecondTripRollsBackEarlierRowsAndRemovesOnlyStagedFiles() = runBlocking {
        val id = database.tripDao().insert(Trip("保留"))
        val own = photoThumbnailFile(context, "own.png").apply { writeBytes(original) }
        database.openHelper.writableDatabase.execSQL(
            "CREATE TRIGGER fail_late BEFORE INSERT ON trips WHEN NEW.title = '空旅行' " +
                "BEGIN SELECT RAISE(ABORT, 'test interruption'); END",
        )
        val result = runCatching { storage.restore(archive, null) }
        assertTrue(result.isFailure)
        assertEquals(listOf(id), database.tripDao().snapshot().map { it.id })
        assertTrue(database.photoDao().thumbnailFileNames().isEmpty())
        assertEquals(setOf(own.name), thumbnailDirectory(context).list()!!.toSet())
        assertArrayEquals(original, own.readBytes())
        assertFalse(database.inTransaction())
    }
}
