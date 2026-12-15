package com.lingyuwings.memotrace.ui

import com.lingyuwings.memotrace.photo.TripPhotoPreview
import java.time.LocalDate

data class TripCardSummary(
    val photoCount: Int,
    val collageThumbnails: List<String>,
    val firstDate: LocalDate?,
    val lastDate: LocalDate?,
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
            firstDate = dates.minOrNull(),
            lastDate = dates.maxOrNull(),
        )
    }
}
