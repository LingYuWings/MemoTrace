package com.lingyuwings.memotrace.ui

import com.lingyuwings.memotrace.photo.TripPhoto
import com.lingyuwings.memotrace.photo.inCaptureOrder
import java.time.DateTimeException
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.ResolverStyle
import java.util.Locale

internal data class PhotoDayGroup(
    val date: LocalDate?,
    val photos: List<TripPhoto>,
)

private val storedDateFormat = DateTimeFormatter.ofPattern("uuuu-MM-dd", Locale.ROOT)
    .withResolverStyle(ResolverStyle.STRICT)

/**
 * Sorts photos chronologically from oldest (furthest from now) to newest (closest to now)
 * to match trip progression, placing photos with unknown capture time last, and groups them by day.
 */
internal fun groupPhotosByDay(photos: List<TripPhoto>): List<PhotoDayGroup> {
    if (photos.isEmpty()) return emptyList()
    val dates = PhotoDateReader()
    val days = linkedMapOf<LocalDate, MutableList<TripPhoto>>()
    val untimed = mutableListOf<TripPhoto>()
    val malformed = mutableListOf<TripPhoto>()
    for (photo in photos.inCaptureOrder()) {
        if (photo.capturedAtMillis == null) {
            untimed += photo
            continue
        }
        val date = dates.read(photo.capturedAtText)
        if (date == null) malformed += photo else days.getOrPut(date) { mutableListOf() } += photo
    }
    return buildList {
        days.forEach { (date, items) -> add(PhotoDayGroup(date, items)) }
        // In the unknown section null instants precede malformed local dates.
        if (untimed.isNotEmpty() || malformed.isNotEmpty()) {
            untimed.addAll(malformed)
            add(PhotoDayGroup(null, untimed))
        }
    }
}

/** A per-pass cache for adjacent photos sharing the same local day, even across UTC offsets. */
internal class PhotoDateReader {
    private var previous = ""
    private var day: LocalDate? = null

    fun read(capturedAtText: String?): LocalDate? {
        val stamp = capturedAtText?.trim() ?: return null
        if (stamp.length < 10) return null
        if (!stamp.regionMatches(0, previous, 0, 10)) {
            day = parsePhotoDate(stamp)
            previous = stamp
        }
        return day
    }
}

internal fun parsePhotoDate(capturedAtText: String?): LocalDate? {
    val prefix = capturedAtText?.trim()?.takeIf { it.length >= 10 }?.substring(0, 10) ?: return null
    return try {
        LocalDate.parse(prefix, storedDateFormat)
    } catch (_: DateTimeException) {
        null
    }
}
