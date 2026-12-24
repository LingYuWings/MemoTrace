package com.lingyuwings.memotrace.backup

import com.google.gson.JsonObject
import com.lingyuwings.memotrace.photo.PENDING_THUMBNAIL
import com.lingyuwings.memotrace.photo.TripPhoto
import com.lingyuwings.memotrace.trip.PlaceGroupLabel
import com.lingyuwings.memotrace.trip.TripNote
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.security.MessageDigest
import java.time.Instant
import java.time.format.DateTimeParseException
import java.util.Base64

/** The caller must roll back all emitted trips if the final checksum or EOF check fails. */
internal class JournalJsonReader(input: InputStream, private val checkActive: () -> Unit) {
    private val source = input.buffered()

    suspend fun read(password: CharArray?, accept: suspend (ArchiveTrip) -> Unit) {
        expect('{')
        field("header")
        checkActive()
        val header = rawObject(4096)
        val protection = ArchiveProtection.open(header, password, JOURNAL_FORMAT)
        val includeNotes = protection.version >= 2
        val includeNotePlaces = protection.version == 3
        val encrypted = protection.encrypted
        valid(parseRecord(header).size() == if (encrypted) 6 else 3)
        val digest = MessageDigest.getInstance("SHA-256")
        digest.include("header", header)

        fun record(path: String, fields: Int): JsonObject {
            checkActive()
            val bytes = if (encrypted) {
                protection.decode(path, base64(MAX_JSON_BYTES + 28))
            } else rawObject(MAX_JSON_BYTES, fields)
            valid(bytes.size in 1..MAX_JSON_BYTES)
            digest.include(path, bytes)
            return parseRecord(bytes).also { valid(it.size() == fields) }
        }

        expect(',')
        field("index")
        val index = record("index", 2)
        val timestamp = index.string("exportedAt")
        try {
            valid(timestamp.endsWith('Z'))
            Instant.parse(timestamp)
        } catch (_: DateTimeParseException) {
            throw InvalidBackupException()
        }
        expect(',')
        field("trips")
        expect('[')
        val ids = HashSet<String>()
        // Do not allocate collections using untrusted counts.
        repeat(index.count("tripCount", Int.MAX_VALUE)) { i ->
            if (i > 0) expect(',')
            expect('{')
            field("trip")
            val path = "trips/$i"
            val data = record("$path/trip", if (includeNotes) 8 else 7)
            val trip = data.toTrip()
            valid(ids.add(trip.backupId))
            expect(',')
            field("photos")
            expect('[')
            val photos = mutableListOf<TripPhoto>()
            repeat(data.count("photoCount", Int.MAX_VALUE)) { j ->
                if (j > 0) expect(',')
                photos += record("$path/photos/$j", 11).toPhoto(PENDING_THUMBNAIL)
            }
            expect(']')
            expect(',')
            field("places")
            expect('[')
            val places = mutableListOf<PlaceGroupLabel>()
            repeat(data.count("labelCount", Int.MAX_VALUE)) { j ->
                if (j > 0) expect(',')
                places += record("$path/places/$j", 5).toLabel()
            }
            expect(']')
            val notes = mutableListOf<TripNote>()
            if (includeNotes) {
                expect(',')
                field("notes")
                expect('[')
                repeat(data.count("noteCount", Int.MAX_VALUE)) { j ->
                    if (j > 0) expect(',')
                    notes += record("$path/notes/$j", if (includeNotePlaces) 5 else 2).toTripNote(includeNotePlaces)
                }
                expect(']')
            }
            expect('}')
            accept(ArchiveTrip(trip, photos, places, notes).also { it.validate() })
        }
        expect(']')
        expect(',')
        field("checksum")
        val checksum = if (encrypted) {
            protection.decode("checksum", base64(60))
        } else {
            val hex = ascii(64)
            valid(hex.matches(Regex("[0-9a-f]{64}")))
            hex.hexToByteArray()
        }
        valid(MessageDigest.isEqual(checksum, digest.digest()))
        expect('}')
        valid(next() == -1)
        checkActive()
    }

    private fun field(name: String) {
        valid(ascii(name.length) == name)
        expect(':')
    }

    private fun next(): Int {
        var b = source.read()
        while (b == 32 || b == 9 || b == 10 || b == 13) {
            checkActive()
            b = source.read()
        }
        return b
    }

    private fun expect(char: Char) = valid(next() == char.code)

    private fun ascii(limit: Int): String {
        expect('"')
        val value = StringBuilder()
        while (true) {
            val b = source.read()
            if (b == '"'.code) return value.toString()
            valid(b in 33..126 && value.length < limit)
            value.append(b.toChar())
        }
    }

    private fun base64(limit: Int): ByteArray {
        val text = ascii(((limit + 2) / 3) * 4)
        valid(text.length % 4 == 0)
        return try {
            Base64.getDecoder().decode(text).also { valid(it.size <= limit) }
        } catch (_: IllegalArgumentException) {
            throw InvalidBackupException()
        }
    }

    // The v1 digest covers the original UTF-8 bytes, including number spellings and escapes.
    // Bound each flat record before passing it to the strict JSON parser.
    private fun rawObject(limit: Int, expectedFields: Int? = null): ByteArray {
        expect('{')
        val bytes = ByteArrayOutputStream()
        bytes.write('{'.code)
        var quoted = false
        var escaped = false
        var fields = 0
        while (bytes.size() < limit) {
            val b = source.read()
            valid(b >= 0)
            bytes.write(b)
            when {
                escaped -> escaped = false
                quoted && b == '\\'.code -> escaped = true
                b == '"'.code -> quoted = !quoted
                quoted -> Unit
                b == ':'.code -> fields++
                b == '}'.code -> {
                    val raw = bytes.toByteArray()
                    valid(fields == (expectedFields ?: parseRecord(raw).size()))
                    return raw
                }
                b == '{'.code || b == '['.code -> throw InvalidBackupException()
            }
        }
        throw InvalidBackupException()
    }
}
