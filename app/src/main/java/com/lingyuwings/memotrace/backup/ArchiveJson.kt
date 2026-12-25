package com.lingyuwings.memotrace.backup

import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParseException
import com.google.gson.JsonParser
import com.google.gson.Strictness
import com.google.gson.stream.JsonReader
import com.google.gson.stream.JsonToken
import com.lingyuwings.memotrace.photo.CaptureTimeSource
import com.lingyuwings.memotrace.photo.TripPhoto
import com.lingyuwings.memotrace.trip.PlaceGroupLabel
import com.lingyuwings.memotrace.trip.Trip
import com.lingyuwings.memotrace.trip.TripNote
import java.io.StringReader
import java.time.DateTimeException
import java.time.ZoneId
import java.time.ZoneOffset

internal data class ArchiveTrip(
    val trip: Trip,
    val photos: List<TripPhoto>,
    val labels: List<PlaceGroupLabel>,
    val notes: List<TripNote> = emptyList(),
) {
    fun validate() {
        valid(trip.title.isNotBlank() && trip.backupId.matches(backupIdPattern))
        valid(notes.all { it.isValid() })
        val ids = HashSet<Long>()
        val hashes = HashSet<String>()
        try {
            trip.captureTimeZoneId?.let { ZoneId.of(it) }
            for (photo in photos) {
                valid(photo.id > 0 && ids.add(photo.id))
                valid(photo.contentHash.matches(hashPattern) && hashes.add(photo.contentHash))
                valid(photo.captureTimeSource == null || CaptureTimeSource.entries.any { it.name == photo.captureTimeSource })
                photo.captureOffset?.let { ZoneOffset.of(it) }
                validateCoordinates(photo.originalLatitude, photo.originalLongitude)
                validateCoordinates(photo.manualLatitude, photo.manualLongitude)
            }
        } catch (_: DateTimeException) {
            throw InvalidBackupException()
        }
        valid(trip.coverPhotoId == null || trip.coverPhotoId in ids)
        val keys = HashSet<String>()
        for (label in labels) {
            valid(label.groupKey.isNotBlank() && keys.add(label.groupKey))
            validateCoordinates(label.anchorLatitude, label.anchorLongitude)
        }
    }

    private fun validateCoordinates(lat: Double?, lon: Double?) {
        if (lat == null && lon == null) return
        valid(lat != null && lat in -90.0..90.0 && lon != null && lon in -180.0..180.0)
    }
}

private val backupIdPattern = Regex("[0-9a-f]{32}")
private val hashPattern = Regex("[0-9a-f]{64}")

// Deliberately whitelist fields. Never serialize Android source URIs, file paths, settings or SDK keys.
internal fun ArchiveTrip.toJson(includeNotes: Boolean = false) = JsonObject().apply {
    addProperty("backupId", trip.backupId)
    addProperty("title", trip.title)
    addProperty("captureTimeZoneId", trip.captureTimeZoneId)
    addProperty("note", trip.note)
    addProperty("coverPhotoId", trip.coverPhotoId)
    addProperty("photoCount", photos.size)
    addProperty("labelCount", labels.size)
    if (includeNotes) addProperty("noteCount", notes.size)
}

internal fun TripNote.toJson(includePlace: Boolean = false) = JsonObject().apply {
    addProperty("day", day)
    addProperty("body", body)
    if (includePlace) {
        addProperty("placeGroupKey", placeGroupKey)
        addProperty("anchorLatitude", anchorLatitude)
        addProperty("anchorLongitude", anchorLongitude)
    }
}

internal fun JsonObject.toTripNote(includePlace: Boolean = false) = TripNote(
    tripId = 0,
    day = string("day"),
    body = string("body"),
    placeGroupKey = if (includePlace) optionalString("placeGroupKey") else null,
    anchorLatitude = if (includePlace) coordinate("anchorLatitude") else null,
    anchorLongitude = if (includePlace) coordinate("anchorLongitude") else null,
)

internal fun JsonObject.toTrip() = Trip(
    title = string("title"),
    captureTimeZoneId = optionalString("captureTimeZoneId"),
    note = optionalString("note"),
    coverPhotoId = optionalLong("coverPhotoId"),
    backupId = string("backupId"),
)

internal fun TripPhoto.toJson(extension: String? = null) = JsonObject().apply {
    addProperty("id", id)
    addProperty("contentHash", contentHash)
    if (extension != null) addProperty("thumbnail", extension)
    addProperty("capturedAtMillis", capturedAtMillis)
    addProperty("capturedAtText", capturedAtText)
    addProperty("captureTimeSource", captureTimeSource)
    addProperty("captureOffset", captureOffset)
    addProperty("originalLatitude", originalLatitude)
    addProperty("originalLongitude", originalLongitude)
    addProperty("manualLatitude", manualLatitude)
    addProperty("manualLongitude", manualLongitude)
    addProperty("note", note)
}

internal fun JsonObject.toPhoto(thumbnail: String): TripPhoto {
    val hash = string("contentHash")
    return TripPhoto(
        tripId = 0,
        id = optionalLong("id") ?: throw InvalidBackupException(),
        sourceUri = "restored:$hash",
        contentHash = hash,
        thumbnailFileName = thumbnail,
        capturedAtMillis = optionalLong("capturedAtMillis"),
        capturedAtText = optionalString("capturedAtText"),
        captureTimeSource = optionalString("captureTimeSource"),
        captureOffset = optionalString("captureOffset"),
        originalLatitude = coordinate("originalLatitude"),
        originalLongitude = coordinate("originalLongitude"),
        manualLatitude = coordinate("manualLatitude"),
        manualLongitude = coordinate("manualLongitude"),
        note = optionalString("note"),
    )
}

internal fun PlaceGroupLabel.toJson() = JsonObject().apply {
    addProperty("key", groupKey)
    addProperty("name", name)
    addProperty("anchorLatitude", anchorLatitude)
    addProperty("anchorLongitude", anchorLongitude)
    addProperty("note", note)
}

internal fun JsonObject.toLabel() = PlaceGroupLabel(
    tripId = 0,
    groupKey = string("key"),
    name = string("name"),
    anchorLatitude = coordinate("anchorLatitude") ?: throw InvalidBackupException(),
    anchorLongitude = coordinate("anchorLongitude") ?: throw InvalidBackupException(),
    note = optionalString("note"),
)

internal fun parseRecord(data: ByteArray): JsonObject {
    try {
        val reader = JsonReader(StringReader(data.decodeToString(throwOnInvalidSequence = true)))
        reader.strictness = Strictness.STRICT
        val record = JsonParser.parseReader(reader)
        valid(record.isJsonObject && reader.peek() == JsonToken.END_DOCUMENT)
        return record.asJsonObject
    } catch (_: JsonParseException) {
        throw InvalidBackupException()
    }
}

private fun JsonObject.field(name: String): JsonElement? {
    val value = get(name) ?: throw InvalidBackupException()
    valid(value.isJsonNull || value.isJsonPrimitive)
    return value.takeUnless { it.isJsonNull }
}

private fun JsonObject.optionalString(name: String) = field(name)?.let {
    valid(it.asJsonPrimitive.isString)
    it.asString
}

internal fun JsonObject.string(name: String): String = optionalString(name) ?: throw InvalidBackupException()

private fun JsonObject.optionalLong(name: String) = field(name)?.let {
    valid(it.asJsonPrimitive.isNumber)
    it.asString.toLongOrNull() ?: throw InvalidBackupException()
}

internal fun JsonObject.count(name: String, maximum: Int): Int {
    val value = optionalLong(name) ?: throw InvalidBackupException()
    valid(value in 0L..maximum.toLong())
    return value.toInt()
}

private fun JsonObject.coordinate(name: String) = field(name)?.let {
    valid(it.asJsonPrimitive.isNumber)
    it.asDouble
}
