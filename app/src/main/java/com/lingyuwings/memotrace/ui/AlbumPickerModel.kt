package com.lingyuwings.memotrace.ui

import com.lingyuwings.memotrace.R
import com.lingyuwings.memotrace.photo.LibraryImage
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.max
import kotlin.math.min

internal const val ALL_ALBUMS_KEY = "__all__"
internal const val UNKNOWN_ALBUM_KEY = "__other__"

internal data class LibraryAlbum(
    val key: String,
    val displayName: String,
    val count: Int,
    val coverImage: LibraryImage?,
)

internal data class LibraryDayGroup(
    val date: LocalDate?,
    val images: List<LibraryImage>,
)

internal data class DragSelectionResult(
    val selectedIds: List<Long>,
    val hitLimit: Boolean,
)

/**
 * Builds the album filter list with all photos first, prioritizing the Camera album next and
 * sorting remaining folders by photo count descending (then newest cover image).
 */
internal fun buildLibraryAlbums(
    images: List<LibraryImage>,
    label: (Int) -> String,
): List<LibraryAlbum> {
    if (images.isEmpty()) return emptyList()
    val sorted = sortLibraryImagesNewestFirst(images)
    val allAlbum = LibraryAlbum(
        key = ALL_ALBUMS_KEY,
        displayName = label(R.string.album_all_photos),
        count = sorted.size,
        coverImage = sorted.firstOrNull(),
    )
    val camera = label(R.string.album_camera)
    val buckets = sorted.groupBy { it.bucketId ?: UNKNOWN_ALBUM_KEY }
        .map { (bucketKey, bucketImages) ->
            val rawName = bucketImages.firstNotNullOfOrNull { it.bucketName }
            LibraryAlbum(
                key = bucketKey,
                displayName = friendlyAlbumName(rawName, label),
                count = bucketImages.size,
                coverImage = bucketImages.firstOrNull(),
            )
        }
        .sortedWith(
            compareByDescending<LibraryAlbum> { it.displayName == camera }
                .thenByDescending { it.count }
                .thenByDescending { it.coverImage?.takenAtMillis ?: Long.MIN_VALUE },
        )
    return listOf(allAlbum) + buckets
}

internal fun filterLibraryImagesByAlbum(
    images: List<LibraryImage>,
    albumKey: String,
): List<LibraryImage> {
    if (albumKey == ALL_ALBUMS_KEY) return images
    return images.filter { (it.bucketId ?: UNKNOWN_ALBUM_KEY) == albumKey }
}

/**
 * Sorts device gallery photos newest-to-oldest (descending timestamp, unknown dates last)
 * and groups them by local calendar date, matching Xiaomi Gallery browsing order.
 */
internal fun groupLibraryImagesByDayNewestFirst(
    images: List<LibraryImage>,
    zoneId: ZoneId = ZoneId.systemDefault(),
): List<LibraryDayGroup> {
    if (images.isEmpty()) return emptyList()
    val sorted = sortLibraryImagesNewestFirst(images)
    val grouped = LinkedHashMap<LocalDate?, MutableList<LibraryImage>>()
    for (image in sorted) {
        val date = image.takenAtMillis?.let { millis ->
            Instant.ofEpochMilli(millis).atZone(zoneId).toLocalDate()
        }
        grouped.getOrPut(date) { mutableListOf() }.add(image)
    }
    return grouped.map { (date, dayImages) -> LibraryDayGroup(date = date, images = dayImages) }
}

internal fun sortLibraryImagesNewestFirst(images: List<LibraryImage>): List<LibraryImage> =
    images.sortedWith(
        compareBy<LibraryImage> { it.takenAtMillis == null }
            .thenByDescending { it.takenAtMillis ?: Long.MIN_VALUE }
            .thenByDescending { it.id },
    )

/**
 * Applies a slide/drag multi-selection range [anchorIndex]..[currentIndex] onto [initialSelection],
 * either adding or removing every photo in the range while honoring [maxSelection].
 */
internal fun applyDragSelectionRange(
    orderedIds: List<Long>,
    initialSelection: List<Long>,
    anchorIndex: Int,
    currentIndex: Int,
    selectMode: Boolean,
    maxSelection: Int = Int.MAX_VALUE,
): DragSelectionResult {
    if (orderedIds.isEmpty()) return DragSelectionResult(initialSelection, hitLimit = false)
    val clampedAnchor = anchorIndex.coerceIn(0, orderedIds.lastIndex)
    val clampedCurrent = currentIndex.coerceIn(0, orderedIds.lastIndex)
    val start = min(clampedAnchor, clampedCurrent)
    val end = max(clampedAnchor, clampedCurrent)

    // Traverse in drag direction so hitting maxSelection fills closest to where the drag started.
    val rangeIds = if (clampedCurrent >= clampedAnchor) {
        (start..end).map { orderedIds[it] }
    } else {
        (end downTo start).map { orderedIds[it] }
    }

    if (!selectMode) {
        val removeSet = rangeIds.toHashSet()
        return DragSelectionResult(
            selectedIds = initialSelection.filterNot { it in removeSet },
            hitLimit = false,
        )
    }

    val cap = max(0, maxSelection)
    val result = initialSelection.toMutableList()
    val existing = result.toHashSet()
    var hitLimit = false
    for (id in rangeIds) {
        if (id in existing) continue
        if (result.size >= cap) {
            hitLimit = true
            break
        }
        result.add(id)
        existing.add(id)
    }
    return DragSelectionResult(selectedIds = result, hitLimit = hitLimit)
}

internal fun friendlyAlbumName(rawName: String?, label: (Int) -> String): String {
    val clean = rawName?.trim()?.ifEmpty { null } ?: return label(R.string.album_other_folder)
    val id = when (clean.lowercase()) {
        "camera" -> R.string.album_camera
        "screenshots" -> R.string.album_screenshots
        "weixin", "wechat" -> R.string.album_wechat
        "download", "downloads" -> R.string.album_downloads
        "pictures" -> R.string.album_pictures
        "dcim" -> R.string.album_dcim
        "qq_images", "qq" -> R.string.album_qq
        "weibo" -> R.string.album_weibo
        else -> return clean
    }
    return label(id)
}
