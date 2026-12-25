package com.lingyuwings.memotrace.map

import com.lingyuwings.memotrace.photo.TripPhoto
import com.lingyuwings.memotrace.ui.PhotoDateReader
import java.time.LocalDate

internal data class TrailItinerary(
    val groups: List<PhotoPlaceGroup>,
    val segments: List<PhotoSegment>,
    val excludedCount: Int,
) {
    val groupByPhotoId = buildMap {
        groups.forEach { group -> group.photos.forEach { put(it.id, group) } }
    }
}

/** Filter before connecting. A day never inherits a leg from the previous night. */
internal fun buildTrailItinerary(
    photos: List<TripPhoto>,
    groups: List<PhotoPlaceGroup>,
    day: LocalDate?,
): TrailItinerary {
    val dates = PhotoDateReader()
    val visible = if (day == null) photos else photos.filter {
        it.capturedAtMillis != null && dates.read(it.capturedAtText) == day
    }
    val visibleGroups = if (day == null) groups else {
        val ids = visible.mapTo(HashSet()) { it.id }
        groups.mapNotNull { group ->
            val members = group.photos.filter { it.id in ids }
            // Keep the trip's marker, name, note and navigation key. Use this day's cover.
            if (members.isEmpty()) null else group.copy(photos = members)
        }
    }
    val trail = buildPhotoTrail(visible.map {
        TrailPhoto(it.id, it.capturedAtMillis, Wgs84.from(it.latitude, it.longitude))
    })
    val crossGroup = filterMapDisplaySegments(trail.segments, visibleGroups, emptySet())
    val segments = if (crossGroup.isEmpty() && day == null) {
        // Preserve the existing group-order overview when there is no timed transition.
        visibleGroups.zipWithNext().map { (a, b) ->
            PhotoSegment(a.coverPhoto.id, a.center, b.coverPhoto.id, b.center, distanceBetween(a.center, b.center))
        }
    } else {
        crossGroup
    }
    return TrailItinerary(visibleGroups, segments, trail.excludedCount)
}
