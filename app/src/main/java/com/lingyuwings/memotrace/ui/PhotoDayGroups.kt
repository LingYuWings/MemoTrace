package com.lingyuwings.memotrace.ui

import com.lingyuwings.memotrace.photo.TripPhoto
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
    val dated = photos.map { photo ->
        val date = if (photo.capturedAtMillis != null) parsePhotoDate(photo.capturedAtText) else null
        photo to date
    }
    val ordered = dated.sortedWith(
        compareBy<Pair<TripPhoto, LocalDate?>>(
            { it.second == null },
            { it.first.capturedAtMillis },
            { it.first.id },
        ),
    )
    return ordered
        .groupBy({ it.second }, { it.first })
        .map { (date, dayPhotos) -> PhotoDayGroup(date = date, photos = dayPhotos) }
}

internal fun parsePhotoDate(capturedAtText: String?): LocalDate? {
    val prefix = capturedAtText?.trim()?.takeIf { it.length >= 10 }?.substring(0, 10) ?: return null
    return try {
        LocalDate.parse(prefix, storedDateFormat)
    } catch (_: DateTimeException) {
        null
    }
}
