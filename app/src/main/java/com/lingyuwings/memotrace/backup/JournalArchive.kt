package com.lingyuwings.memotrace.backup

import com.google.gson.JsonObject
import com.lingyuwings.memotrace.photo.TripPhoto
import java.io.DataInputStream
import java.io.File
import java.io.OutputStream
import java.nio.ByteBuffer
import java.security.MessageDigest
import java.util.zip.CRC32
import java.util.zip.Deflater
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

private const val MANIFEST = "manifest.json"
private const val CHECKSUM = "checksum.sha256"
internal const val MAX_JSON_BYTES = 1024 * 1024
internal const val MAX_THUMBNAIL_BYTES = 2 * 1024 * 1024

/** One bounded record per item, with no fixed number of photos per trip. Paths are never extracted. */
internal object JournalArchive {
    fun write(
        output: OutputStream,
        trips: List<ArchiveTrip>,
        password: CharArray?,
        checkActive: () -> Unit = {},
        thumbnail: (TripPhoto) -> ByteArray,
    ) {
        val protection = ArchiveProtection.create(password)
        val checksum = MessageDigest.getInstance("SHA-256")
        ZipOutputStream(output.buffered()).use { zip ->
            zip.setLevel(Deflater.BEST_SPEED)
            fun put(name: String, bytes: ByteArray) {
                zip.putNextEntry(ZipEntry(name))
                zip.write(bytes)
                zip.closeEntry()
            }
            fun record(name: String, bytes: ByteArray, limit: Int = MAX_JSON_BYTES) {
                checkActive()
                valid(bytes.size in 1..limit)
                checksum.include(name, bytes)
                put(protection.entryName(name), protection.encode(name, bytes))
            }
            fun json(name: String, obj: JsonObject) = record(name, obj.toString().encodeToByteArray())

            put(MANIFEST, protection.header)
            checksum.include(MANIFEST, protection.header)
            json("index.json", JsonObject().apply { addProperty("tripCount", trips.size) })
            val ids = HashSet<String>()
            trips.forEachIndexed { index, row ->
                valid(row.notes.isEmpty()) // Legacy ZIP has no note records.
                row.validate()
                valid(ids.add(row.trip.backupId))
                val dir = "trips/$index"
                json("$dir/trip.json", row.toJson())
                row.photos.forEachIndexed { i, photo ->
                    val ext = photo.thumbnailFileName.substringAfterLast('.')
                    valid(ext == "jpg" || ext == "png")
                    json("$dir/photos/$i.json", photo.toJson(ext))
                    record("$dir/thumbnails/$i.$ext", thumbnail(photo), MAX_THUMBNAIL_BYTES)
                }
                row.labels.forEachIndexed { i, label -> json("$dir/places/$i.json", label.toJson()) }
            }
            checkActive()
            put(protection.entryName(CHECKSUM), protection.encode(CHECKSUM, checksum.digest()))
        }
    }

    fun read(
        file: File,
        password: CharArray?,
        checkActive: () -> Unit = {},
        saveThumbnail: (ByteArray, String) -> String,
    ): List<ArchiveTrip> = ZipFile(file).use { zip ->
        val entries = zip.entries()
        fun next(name: String, maxBytes: Int): ByteArray {
            checkActive()
            valid(entries.hasMoreElements())
            val item = entries.nextElement()
            valid(item.name == name && item.size in 1L..maxBytes.toLong())
            // A forged uncompressed size must not make us read beyond the record limit.
            val data = ByteArray(item.size.toInt())
            DataInputStream(zip.getInputStream(item)).use {
                it.readFully(data)
                valid(it.read() == -1)
            }
            valid(CRC32().apply { update(data) }.value == item.crc)
            return data
        }

        val header = next(MANIFEST, 4096)
        val protection = ArchiveProtection.open(header, password)
        val checksum = MessageDigest.getInstance("SHA-256")
        checksum.include(MANIFEST, header)
        fun decode(name: String, limit: Int): ByteArray {
            val encoded = next(protection.entryName(name), limit + 28)
            return protection.decode(name, encoded).also { valid(it.size in 1..limit) }
        }
        fun record(name: String, limit: Int = MAX_JSON_BYTES): ByteArray =
            decode(name, limit).also { checksum.include(name, it) }
        fun json(name: String) = parseRecord(record(name))

        val ids = HashSet<String>()
        val rows = mutableListOf<ArchiveTrip>()
        repeat(json("index.json").count("tripCount", zip.size())) { index ->
            val dir = "trips/$index"
            val data = json("$dir/trip.json")
            val trip = data.toTrip()
            valid(ids.add(trip.backupId))
            val photos = mutableListOf<TripPhoto>()
            repeat(data.count("photoCount", zip.size() / 2)) { i ->
                val metadata = json("$dir/photos/$i.json")
                val ext = metadata.string("thumbnail")
                valid(ext == "jpg" || ext == "png")
                val bytes = record("$dir/thumbnails/$i.$ext", MAX_THUMBNAIL_BYTES)
                photos += metadata.toPhoto(saveThumbnail(bytes, ext))
            }
            val labels = List(data.count("labelCount", zip.size())) { i -> json("$dir/places/$i.json").toLabel() }
            rows += ArchiveTrip(trip, photos, labels).also { it.validate() }
        }
        valid(MessageDigest.isEqual(checksum.digest(), decode(CHECKSUM, 32)))
        valid(!entries.hasMoreElements())
        rows
    }
}

internal fun MessageDigest.include(name: String, data: ByteArray) {
    update(name.encodeToByteArray())
    update(ByteBuffer.allocate(4).putInt(data.size).array())
    update(data)
}
