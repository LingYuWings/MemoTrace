package com.lingyuwings.memotrace.backup

import com.google.gson.JsonObject
import com.google.gson.stream.JsonWriter
import java.io.OutputStream
import java.security.MessageDigest
import java.time.Instant
import java.util.Base64

/** A single JSON document. Only one record at a time is serialized or encrypted. */
internal object JournalJson {
    fun write(
        output: OutputStream,
        trips: List<ArchiveTrip>,
        password: CharArray?,
        checkActive: () -> Unit = {},
    ) {
        checkActive()
        val includeNotes = trips.any { it.notes.isNotEmpty() }
        val includeNotePlaces = trips.any { row ->
            row.notes.any { it.placeGroupKey != null || it.anchorLatitude != null || it.anchorLongitude != null }
        }
        val version = when {
            includeNotePlaces -> 3
            includeNotes -> 2
            else -> 1
        }
        val protection = ArchiveProtection.create(password, JOURNAL_FORMAT, version)
        val checksum = MessageDigest.getInstance("SHA-256")
        val base64 = Base64.getEncoder()
        JsonWriter(output.bufferedWriter()).use { writer ->
            fun record(path: String, data: JsonObject) {
                checkActive()
                val json = data.toString()
                val bytes = json.encodeToByteArray()
                valid(bytes.size in 1..MAX_JSON_BYTES)
                checksum.include(path, bytes)
                if (password == null) writer.jsonValue(json)
                else writer.value(base64.encodeToString(protection.encode(path, bytes)))
            }

            writer.beginObject()
            writer.name("header").jsonValue(protection.header.decodeToString())
            checksum.include("header", protection.header)
            writer.name("index")
            record("index", JsonObject().apply {
                addProperty("exportedAt", Instant.now().toString())
                addProperty("tripCount", trips.size)
            })
            writer.name("trips").beginArray()
            val ids = HashSet<String>()
            trips.forEachIndexed { index, row ->
                checkActive()
                row.validate()
                valid(ids.add(row.trip.backupId))
                val path = "trips/$index"
                writer.beginObject().name("trip")
                record("$path/trip", row.toJson(includeNotes))
                writer.name("photos").beginArray()
                row.photos.forEachIndexed { i, photo -> record("$path/photos/$i", photo.toJson()) }
                writer.endArray()
                writer.name("places").beginArray()
                row.labels.forEachIndexed { i, label -> record("$path/places/$i", label.toJson()) }
                writer.endArray()
                if (includeNotes) {
                    writer.name("notes").beginArray()
                    row.notes.forEachIndexed { i, note -> record("$path/notes/$i", note.toJson(includeNotePlaces)) }
                    writer.endArray()
                }
                writer.endObject()
            }
            writer.endArray()
            checkActive()
            val digest = checksum.digest()
            writer.name("checksum").value(
                if (password == null) digest.toHexString()
                else base64.encodeToString(protection.encode("checksum", digest)),
            )
            writer.endObject()
        }
    }
}
