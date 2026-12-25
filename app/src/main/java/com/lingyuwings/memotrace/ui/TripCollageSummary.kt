package com.lingyuwings.memotrace.ui

import com.lingyuwings.memotrace.photo.TripPhotoPreview
import com.lingyuwings.memotrace.trip.TripNoteSummary
import java.time.LocalDate

data class TripCardSummary(
    val photoCount: Int,
    val collageThumbnails: List<String>,
    val firstDate: LocalDate?,
    val lastDate: LocalDate?,
    val noteCount: Int = 0,
)

/**
 * Picks up to [maxCount] representative thumbnails spread evenly across a chronologically ordered
 * list so the trip collage reflects the full journey rather than a single burst.
 */
internal fun <T> pickCollageThumbnails(items: List<T>, maxCount: Int = 4): List<T> {
    if (maxCount <= 0 || items.isEmpty()) return emptyList()
    if (items.size <= maxCount) return items
    if (maxCount == 1) return listOf(items.first())
    return List(maxCount) { slot ->
        val index = (slot.toLong() * items.lastIndex / (maxCount - 1)).toInt()
        items[index]
    }
}

internal fun buildTripCardSummaries(previews: List<TripPhotoPreview>): Map<Long, TripCardSummary> {
    if (previews.isEmpty()) return emptyMap()
    val dates = PhotoDateReader()
    return previews.groupBy { it.tripId }.mapValues { (_, items) ->
        var first: LocalDate? = null
        var last: LocalDate? = null
        var cover: String? = null
        for (item in items) {
            if (item.isCover && cover == null) cover = item.thumbnailFileName
            if (item.capturedAtMillis == null) continue
            val date = dates.read(item.capturedAtText) ?: continue
            if (first == null || date < first) first = date
            if (last == null || date > last) last = date
        }
        TripCardSummary(
            photoCount = items.size,
            collageThumbnails = cover?.let { listOf(it) }
                ?: pickCollageThumbnails(items).map { it.thumbnailFileName },
            firstDate = first,
            lastDate = last,
        )
    }
}

/** Keep photo dates when known. A journal without dated photos can still have a date range. */
internal fun mergeTripSummaries(
    photos: Map<Long, TripCardSummary>,
    notes: List<TripNoteSummary>,
): Map<Long, TripCardSummary> {
    if (notes.isEmpty()) return photos
    val result = photos.toMutableMap()
    for (summary in notes) {
        val trip = result[summary.tripId] ?: TripCardSummary(0, emptyList(), null, null)
        result[summary.tripId] = trip.copy(
            noteCount = summary.noteCount,
            firstDate = trip.firstDate ?: parsePhotoDate(summary.firstDay),
            lastDate = trip.lastDate ?: parsePhotoDate(summary.lastDay),
        )
    }
    return result
}
