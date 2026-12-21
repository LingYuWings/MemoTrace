package com.lingyuwings.memotrace.ui

import com.lingyuwings.memotrace.R
import com.lingyuwings.memotrace.photo.LibraryImage
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.max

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

/** One ordered index covers album previews, cross-album selection and the final URI lookup. */
internal class LibraryCatalog(images: List<LibraryImage>, label: (Int) -> String) {
    val byId = sortLibraryImagesNewestFirst(images).associateBy { it.id }
    val albums = buildLibraryAlbums(byId.values, label)

    fun gridFor(albumKey: String, zoneId: ZoneId = ZoneId.systemDefault()): LibraryGrid {
        val days = linkedMapOf<LocalDate?, MutableList<LibraryImage>>()
        for (image in byId.values) {
            if (albumKey != ALL_ALBUMS_KEY && (image.bucketId ?: UNKNOWN_ALBUM_KEY) != albumKey) continue
            val date = image.takenAtMillis?.let { Instant.ofEpochMilli(it).atZone(zoneId).toLocalDate() }
            days.getOrPut(date) { mutableListOf() }.add(image)
        }
        return LibraryGrid(days.map { (date, items) -> LibraryDayGroup(date, items) })
    }
}

internal class LibraryGrid(val days: List<LibraryDayGroup>) {
    val orderedIds = buildList<Long> {
        for (day in days) day.images.mapTo(this) { it.id }
    }
    val indexById = buildMap(orderedIds.size) {
        orderedIds.forEachIndexed { index, id -> put(id, index) }
    }
}

internal data class DragSelectionResult(
    val selectedIds: List<Long>,
    val hitLimit: Boolean,
)

/**
 * Builds the album filter list with all photos first, prioritizing the Camera album next and
 * sorting remaining folders by photo count descending (then newest cover image).
 */
private fun buildLibraryAlbums(
    sorted: Collection<LibraryImage>,
    label: (Int) -> String,
): List<LibraryAlbum> {
    if (sorted.isEmpty()) return emptyList()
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

private fun sortLibraryImagesNewestFirst(images: List<LibraryImage>): List<LibraryImage> =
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
    // Respect drag direction and avoid copying the entire range on every pointer move.
    val range = if (clampedCurrent >= clampedAnchor) clampedAnchor..clampedCurrent else clampedAnchor downTo clampedCurrent
    if (!selectMode) {
        val removeSet = range.mapTo(HashSet()) { orderedIds[it] }
        return DragSelectionResult(
            selectedIds = initialSelection.filterNot { it in removeSet },
            hitLimit = false,
        )
    }

    val cap = max(0, maxSelection)
    val result = initialSelection.toMutableList()
    val existing = result.toHashSet()
    var hitLimit = false
    for (index in range) {
        val id = orderedIds[index]
        if (!existing.add(id)) continue
        if (result.size >= cap) {
            hitLimit = true
            break
        }
        result.add(id)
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
