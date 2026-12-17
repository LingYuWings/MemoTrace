package com.lingyuwings.memotrace.backup

import com.lingyuwings.memotrace.photo.TripPhoto
import com.lingyuwings.memotrace.trip.PlaceGroupLabel
import com.lingyuwings.memotrace.trip.Trip
import java.io.ByteArrayOutputStream
import java.time.Instant
import java.util.Base64
import java.util.concurrent.CancellationException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class JournalJsonTest {
    private val photo = TripPhoto(
        tripId = 3, id = 9, sourceUri = "PRIVATE_SOURCE", contentHash = "a".repeat(64),
        thumbnailFileName = "PRIVATE_NAME", capturedAtMillis = 1000,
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

    private fun export(password: CharArray? = null, rows: List<ArchiveTrip> = listOf(trip)) =
        ByteArrayOutputStream().also { JournalJson.write(it, rows, password) }.toByteArray()

    @Test fun plainJournalPreservesEditsAndReferencesWithoutDeviceData() {
        val bytes = export()
        val root = parseRecord(bytes)
        assertEquals(setOf("header", "index", "trips", "checksum"), root.keySet())
        val header = root.getAsJsonObject("header")
        assertEquals("MemoTraceJournal", header.string("format"))
        assertEquals(1, header["version"].asInt)
        assertEquals("none", header.string("encryption"))
        val index = root.getAsJsonObject("index")
        Instant.parse(index.string("exportedAt"))
        assertEquals(1, index["tripCount"].asInt)
        val item = root.getAsJsonArray("trips").single().asJsonObject
        assertEquals(trip.trip.copy(id = 0), item.getAsJsonObject("trip").toTrip())
        val photos = item.getAsJsonArray("photos")
        assertTrue(photos.last().asJsonObject["capturedAtMillis"].isJsonNull)
        val metadata = photos.first().asJsonObject
        assertEquals(
            setOf("id", "contentHash", "capturedAtMillis", "capturedAtText", "captureTimeSource", "captureOffset",
                "originalLatitude", "originalLongitude", "manualLatitude", "manualLongitude", "note"),
            metadata.keySet(),
        )
        assertEquals(photo.copy(tripId = 0, sourceUri = "restored:" + photo.contentHash, thumbnailFileName = ""),
            metadata.toPhoto(""))
        assertEquals(trip.labels.single().copy(tripId = 0), item.getAsJsonArray("places").single().asJsonObject.toLabel())
        assertFalse(bytes.decodeToString().contains("PRIVATE_"))
        assertTrue(root.string("checksum").matches(Regex("[0-9a-f]{64}")))
    }

    @Test fun emptyJournalAndTripsWithoutPhotosHaveExplicitArraysAndNulls() {
        assertEquals(0, parseRecord(export(rows = emptyList())).getAsJsonArray("trips").size())
        val empty = ArchiveTrip(Trip("计划"), emptyList(), emptyList())
        val item = parseRecord(export(rows = listOf(empty))).getAsJsonArray("trips").single().asJsonObject
        assertTrue(item.getAsJsonObject("trip")["coverPhotoId"].isJsonNull)
        assertEquals(0, item.getAsJsonArray("photos").size())
        assertEquals(0, item.getAsJsonArray("places").size())
    }

    @Test fun protectedRecordsAreBoundToTheirPositionsAndHideUserFields() {
        val password = "example".toCharArray()
        val bytes = export(password)
        val text = bytes.decodeToString()
        for (value in listOf(trip.trip.title, "日落", "树下", photo.contentHash, trip.trip.backupId, "exportedAt")) {
            assertFalse(text.contains(value))
        }
        val root = parseRecord(bytes)
        val header = root.getAsJsonObject("header")
        assertEquals("AES-256-GCM", header.string("encryption"))
        val protection = ArchiveProtection.open(header.toString().encodeToByteArray(), password, "MemoTraceJournal")
        val item = root.getAsJsonArray("trips").single().asJsonObject
        val encoded = Base64.getDecoder().decode(item.getAsJsonArray("photos").first().asString)
        val decoded = parseRecord(protection.decode("trips/0/photos/0", encoded))
        assertEquals(photo.contentHash, decoded.string("contentHash"))
        assertFalse(decoded.has("thumbnail"))
        assertThrows(BackupPasswordException::class.java) { protection.decode("trips/0/photos/1", encoded) }
        assertEquals(32, protection.decode("checksum", Base64.getDecoder().decode(root.string("checksum"))).size)
    }

    @Test fun invalidReferencesDuplicateTripsAndCancellationFailExport() {
        assertThrows(InvalidBackupException::class.java) { export(rows = listOf(trip, trip)) }
        assertThrows(InvalidBackupException::class.java) {
            export(rows = listOf(trip.copy(trip = trip.trip.copy(coverPhotoId = 2))))
        }
        val stream = ByteArrayOutputStream()
        var checks = 0
        assertThrows(CancellationException::class.java) {
            JournalJson.write(stream, listOf(trip), null) { if (++checks == 3) throw CancellationException() }
        }
        assertFalse(stream.toString("UTF-8").contains("checksum"))
    }
}
