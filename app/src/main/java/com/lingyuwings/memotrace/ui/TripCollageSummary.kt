package com.lingyuwings.memotrace.ui

import com.lingyuwings.memotrace.photo.TripPhotoPreview
import java.time.LocalDate

data class TripCardSummary(
    val photoCount: Int,
    val collageThumbnails: List<String>,
    val dateRangeText: String?,
)

/**
 * Picks up to [maxCount] representative thumbnails spread evenly across a chronologically ordered
 * list so the trip collage reflects the full journey rather than a single burst.
 */
internal fun pickCollageThumbnails(fileNames: List<String>, maxCount: Int = 4): List<String> {
    if (maxCount <= 0 || fileNames.isEmpty()) return emptyList()
    if (fileNames.size <= maxCount) return fileNames
    if (maxCount == 1) return listOf(fileNames.first())
    val lastIndex = fileNames.lastIndex
    return List(maxCount) { slot ->
        val index = (slot.toLong() * lastIndex / (maxCount - 1)).toInt()
        fileNames[index]
    }
}

internal fun formatTripDateRange(earliest: LocalDate?, latest: LocalDate?): String? {
    if (earliest == null && latest == null) return null
    val start = earliest ?: latest ?: return null
    val end = latest ?: start
    if (start == end) {
        return "${start.year}年${start.monthValue}月${start.dayOfMonth}日"
    }
    return if (start.year == end.year) {
        "${start.year}年${start.monthValue}月${start.dayOfMonth}日 – ${end.monthValue}月${end.dayOfMonth}日"
    } else {
        "${start.year}年${start.monthValue}月${start.dayOfMonth}日 – ${end.year}年${end.monthValue}月${end.dayOfMonth}日"
    }
}

internal fun buildTripCardSummaries(previews: List<TripPhotoPreview>): Map<Long, TripCardSummary> {
    if (previews.isEmpty()) return emptyMap()
    return previews.groupBy { it.tripId }.mapValues { (_, items) ->
        val dates = items.mapNotNull { item ->
            if (item.capturedAtMillis != null) parsePhotoDate(item.capturedAtText) else null
        }
        TripCardSummary(
            photoCount = items.size,
            collageThumbnails = items.firstOrNull { it.isCover }?.let { listOf(it.thumbnailFileName) }
                ?: pickCollageThumbnails(items.map { it.thumbnailFileName }),
            dateRangeText = formatTripDateRange(dates.minOrNull(), dates.maxOrNull()),
        )
    }
}
