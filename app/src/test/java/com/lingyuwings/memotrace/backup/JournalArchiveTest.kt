package com.lingyuwings.memotrace.backup

import com.lingyuwings.memotrace.map.buildPhotoPlaceGroups
import com.lingyuwings.memotrace.photo.TripPhoto
import com.lingyuwings.memotrace.trip.PlaceGroupLabel
import com.lingyuwings.memotrace.trip.Trip
import java.io.File
import java.util.concurrent.CancellationException
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class JournalArchiveTest {
    @get:Rule val temporary = TemporaryFolder()

    private val thumbnail = byteArrayOf(7, 6, 5, 4, 3, 2, 1)
    private val photo = TripPhoto(
        tripId = 3, id = 9, sourceUri = "PRIVATE_SOURCE", contentHash = "a".repeat(64),
        thumbnailFileName = "PRIVATE_NAME.jpg", capturedAtMillis = 1000,
        capturedAtText = "1970-01-01 00:00:01", captureTimeSource = "EXIF", captureOffset = "+00:00",
        originalLatitude = 1.0, originalLongitude = 0.0, manualLatitude = 0.0, manualLongitude = 0.0, note = "树下",
    )
    private val trip = ArchiveTrip(
        Trip("测试旅行", 3, "UTC", "换行\n和引号 \"🌻\"", 9),
        listOf(photo, photo.copy(
            id = 12, contentHash = "b".repeat(64), capturedAtText = null, capturedAtMillis = null,
            captureTimeSource = null, captureOffset = null, originalLatitude = null, originalLongitude = null,
            manualLatitude = null, manualLongitude = null, note = null, thumbnailFileName = "private.png",
        )),
        listOf(PlaceGroupLabel(3, "group-9", "第一站", 0.0, 0.0, note = "日落")),
    )

    private fun export(password: CharArray? = null, rows: List<ArchiveTrip> = listOf(trip)): File =
        temporary.newFile().also { file ->
            JournalArchive.write(file.outputStream(), rows, password) { thumbnail }
        }

    private fun read(file: File, password: CharArray? = null): List<ArchiveTrip> =
        JournalArchive.read(file, password) { bytes, extension ->
            assertArrayEquals(thumbnail, bytes)
            "new.$extension"
        }

    private fun rewrite(file: File, change: (String, ByteArray) -> ByteArray?): File {
        val changed = temporary.newFile()
        ZipFile(file).use { input ->
            ZipOutputStream(changed.outputStream()).use { output ->
                for (entry in input.entries()) {
                    val bytes = change(entry.name, input.getInputStream(entry).readBytes()) ?: continue
                    output.putNextEntry(ZipEntry(entry.name))
                    output.write(bytes)
                    output.closeEntry()
                }
            }
        }
        return changed
    }

    @Test fun plainZipContainsPortableJournalWithoutOriginalAccessOrPrivateFileNames() {
        val file = export()
        ZipFile(file).use { zip ->
            val json = zip.entries().asSequence().filter { it.name.endsWith(".json") }
                .joinToString { zip.getInputStream(it).readBytes().decodeToString() }
            assertTrue("测试旅行" in json)
            assertFalse("PRIVATE_" in json)
            assertFalse("sourceUri" in json)
        }
        val restored = read(file).single()
        assertEquals(trip.trip.backupId, restored.trip.backupId)
        assertEquals(trip.trip.note, restored.trip.note)
        assertEquals("UTC", restored.trip.captureTimeZoneId)
        assertEquals(9L, restored.trip.coverPhotoId)
        assertEquals(listOf("new.jpg", "new.png"), restored.photos.map { it.thumbnailFileName })
        assertTrue(restored.photos.all { it.isThumbnailOnly })
        assertEquals(photo.copy(tripId = 0, sourceUri = restored.photos.first().sourceUri, thumbnailFileName = "new.jpg"),
            restored.photos.first())
        assertEquals(null, restored.photos.last().capturedAtMillis)
        val place = buildPhotoPlaceGroups(restored.photos, labels = restored.labels).single()
        assertEquals("第一站", place.customName)
        assertEquals("日落", place.note)
    }

    @Test fun encryptedPayloadsHideBothMetadataAndThumbnailsAndRejectWrongPassword() {
        val password = "test-口令-123".toCharArray()
        val file = export(password)
        ZipFile(file).use { zip ->
            for (entry in zip.entries()) {
                val bytes = zip.getInputStream(entry).readBytes()
                assertFalse("测试旅行" in bytes.decodeToString())
                assertFalse(bytes.contentEquals(thumbnail))
            }
        }
        assertEquals(trip.trip.title, read(file, password).single().trip.title)
        assertThrows(BackupPasswordException::class.java) { read(file) }
        assertThrows(BackupPasswordException::class.java) { read(file, "wrong".toCharArray()) }
        val damaged = rewrite(file) { name, bytes ->
            if (name.contains("photos/")) bytes.apply { this[lastIndex] = (last() + 1).toByte() } else bytes
        }
        assertThrows(BackupPasswordException::class.java) { read(damaged, password) }
    }

    @Test fun unsupportedIncompleteAndRepackedArchivesAreRejected() {
        val file = export()
        val newer = rewrite(file) { name, data ->
            if (name == "manifest.json") data.decodeToString().replace("\"version\":1", "\"version\":2").encodeToByteArray()
            else data
        }
        assertThrows(BackupVersionException::class.java) { read(newer) }
        val incomplete = rewrite(file) { name, data -> if (name.endsWith(".png")) null else data }
        assertThrows(Exception::class.java) { read(incomplete) }
        val modified = rewrite(file) { name, data ->
            if (name.endsWith("trip.json")) data.decodeToString().replace("测试旅行", "篡改").encodeToByteArray() else data
        }
        assertThrows(InvalidBackupException::class.java) { read(modified) }
        file.writeBytes(file.readBytes().dropLast(32).toByteArray())
        assertThrows(Exception::class.java) { read(file) }
    }

    @Test fun interruptionStopsDecodingAndDuplicateIdsOrInvalidCoordinatesNeverRoundTrip() {
        val file = export()
        assertThrows(CancellationException::class.java) {
            JournalArchive.read(file, null) { _, _ -> throw CancellationException() }
        }
        listOf(
            listOf(trip, trip),
            listOf(trip.copy(photos = listOf(photo.copy(manualLatitude = 91.0)))),
            listOf(trip.copy(photos = listOf(photo, photo))),
            listOf(trip.copy(trip = trip.trip.copy(coverPhotoId = 5))),
        ).forEach { rows ->
            assertThrows(InvalidBackupException::class.java) { read(export(rows = rows)) }
        }
    }
}
