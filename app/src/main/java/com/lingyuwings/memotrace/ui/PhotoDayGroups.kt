package com.lingyuwings.memotrace.ui

import com.lingyuwings.memotrace.photo.TripPhoto
import java.time.DateTimeException
import java.time.DayOfWeek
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

/** Extracts HH:mm from a stored "uuuu-MM-dd HH:mm:ss" timestamp for compact album tile labels. */
internal fun formatPhotoTimeShort(capturedAtText: String?): String? {
    val text = capturedAtText?.trim() ?: return null
    if (text.length < 16 || text[10] != ' ' || text[13] != ':') return null
    val timePart = text.substring(11, 16)
    val hour = timePart.substring(0, 2).toIntOrNull() ?: return null
    val minute = timePart.substring(3, 5).toIntOrNull() ?: return null
    return if (hour in 0..23 && minute in 0..59) timePart else null
}

/** Formats a calendar day heading in concise Simplified Chinese, e.g. "2026年10月18日 周日". */
internal fun formatPhotoDayHeading(date: LocalDate): String {
    val weekday = when (date.dayOfWeek) {
        DayOfWeek.MONDAY -> "周一"
        DayOfWeek.TUESDAY -> "周二"
        DayOfWeek.WEDNESDAY -> "周三"
        DayOfWeek.THURSDAY -> "周四"
        DayOfWeek.FRIDAY -> "周五"
        DayOfWeek.SATURDAY -> "周六"
        DayOfWeek.SUNDAY -> "周日"
    }
    return "${date.year}年${date.monthValue}月${date.dayOfMonth}日 $weekday"
}
