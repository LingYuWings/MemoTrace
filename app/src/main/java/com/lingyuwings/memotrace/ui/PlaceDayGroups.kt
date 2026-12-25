package com.lingyuwings.memotrace.ui

import com.lingyuwings.memotrace.map.PLACE_GROUP_RADIUS_METERS
import com.lingyuwings.memotrace.map.PhotoPlaceGroup
import com.lingyuwings.memotrace.map.PlaceStay
import com.lingyuwings.memotrace.map.Wgs84
import com.lingyuwings.memotrace.map.distanceBetween
import com.lingyuwings.memotrace.photo.TripPhoto
import com.lingyuwings.memotrace.trip.TripNote
import java.time.LocalDate

internal data class PlaceDayVisit(
    val group: PhotoPlaceGroup,
    val date: LocalDate?,
    val dayPhotos: List<TripPhoto>,
    val notesForDay: List<TripNote>,
    val totalPlaceNotes: Int,
) {
    val key: String get() = "${group.key}@${date?.toString() ?: "unknown"}"
    val collageThumbnails: List<String> get() = dayPhotos.take(4).map { it.thumbnailFileName }
    val firstPhotoMillis: Long? get() = dayPhotos.firstOrNull { it.capturedAtMillis != null }?.capturedAtMillis
    val firstCaptureText: String? get() = dayPhotos.firstOrNull { !it.capturedAtText.isNullOrBlank() }?.capturedAtText

    val dayStay: PlaceStay?
        get() {
            val first = dayPhotos.firstOrNull { it.capturedAtMillis != null && !it.capturedAtText.isNullOrBlank() }
                ?: return null
            val last = dayPhotos.lastOrNull { it.capturedAtMillis != null && !it.capturedAtText.isNullOrBlank() }
                ?: return null
            if (first === last) return null
            val start = first.capturedAtMillis ?: return null
            val end = last.capturedAtMillis ?: return null
            return PlaceStay(first.capturedAtText.orEmpty(), last.capturedAtText.orEmpty(), (end - start) / 60_000)
        }
}

internal data class PlaceDaySection(
    val date: LocalDate?,
    val dayNumber: Int?,
    val visits: List<PlaceDayVisit>,
    val unlinkedNotes: List<TripNote>,
)

internal data class ResolvedPlaceNotes(
    val byGroupKey: Map<String, List<TripNote>>,
    val unlinked: List<TripNote>,
)

internal fun findMatchingPlaceGroup(
    groups: List<PhotoPlaceGroup>,
    groupKey: String?,
    latitude: Double?,
    longitude: Double?,
    radiusMeters: Double = PLACE_GROUP_RADIUS_METERS,
    groupByKey: Map<String, PhotoPlaceGroup> = groups.associateBy { it.key },
): PhotoPlaceGroup? {
    if (groupKey != null) {
        groupByKey[groupKey]?.let { return it }
    }
    val anchor = Wgs84.from(latitude, longitude) ?: return null
    return groups.asSequence()
        .mapNotNull { group ->
            val distance = distanceBetween(group.center, anchor)
            if (distance <= radiusMeters) group to distance else null
        }
        .minByOrNull { it.second }
        ?.first
}

internal fun resolvePlaceNotes(
    groups: List<PhotoPlaceGroup>,
    notes: List<TripNote>,
    radiusMeters: Double = PLACE_GROUP_RADIUS_METERS,
): ResolvedPlaceNotes {
    if (notes.isEmpty()) return ResolvedPlaceNotes(emptyMap(), emptyList())
    val groupByKey = groups.associateBy { it.key }
    val byGroup = linkedMapOf<String, MutableList<TripNote>>()
    val unlinked = mutableListOf<TripNote>()
    val order = compareBy<TripNote> { it.day }.thenBy { it.id }

    for (note in notes) {
        val match = findMatchingPlaceGroup(
            groups = groups,
            groupKey = note.placeGroupKey,
            latitude = note.anchorLatitude,
            longitude = note.anchorLongitude,
            radiusMeters = radiusMeters,
            groupByKey = groupByKey,
        )
        if (match != null) {
            byGroup.getOrPut(match.key) { mutableListOf() }.add(note)
        } else {
            unlinked.add(note)
        }
    }
    return ResolvedPlaceNotes(
        byGroupKey = byGroup.mapValues { (_, items) -> items.sortedWith(order) },
        unlinked = unlinked.sortedWith(order),
    )
}

/**
 * Groups places chronologically by calendar day (oldest to newest, matching [PhotoTimeline]).
 * A place visited on multiple days produces one [PlaceDayVisit] per day so daily route order,
 * collage covers, and stay durations reflect that specific day while keeping the underlying
 * [PhotoPlaceGroup] identity shared across days and the map.
 */
internal fun groupPlacesByDay(
    groups: List<PhotoPlaceGroup>,
    notes: List<TripNote>,
    radiusMeters: Double = PLACE_GROUP_RADIUS_METERS,
): List<PlaceDaySection> {
    if (groups.isEmpty() && notes.isEmpty()) return emptyList()
    val resolved = resolvePlaceNotes(groups, notes, radiusMeters)
    val visitsByDate = linkedMapOf<LocalDate?, MutableList<PlaceDayVisit>>()

    for (group in groups) {
        val placeNotes = resolved.byGroupKey[group.key].orEmpty()
        val photoDays = groupPhotosByDay(group.photos)
        for (photoDay in photoDays) {
            val dayKey = photoDay.date?.toString()
            val notesForDay = if (dayKey == null) emptyList() else placeNotes.filter { it.day == dayKey }
            visitsByDate.getOrPut(photoDay.date) { mutableListOf() }.add(
                PlaceDayVisit(
                    group = group,
                    date = photoDay.date,
                    dayPhotos = photoDay.photos,
                    notesForDay = notesForDay,
                    totalPlaceNotes = placeNotes.size,
                ),
            )
        }
    }

    val unlinkedByDate = linkedMapOf<LocalDate, MutableList<TripNote>>()
    for (note in resolved.unlinked) {
        val date = LocalDate.parse(note.day)
        unlinkedByDate.getOrPut(date) { mutableListOf() }.add(note)
    }

    val visitOrder = compareBy<PlaceDayVisit>(
        { it.firstPhotoMillis == null },
        { it.firstPhotoMillis ?: Long.MAX_VALUE },
        { it.group.index },
    )
    val datedKeys = buildSet {
        visitsByDate.keys.filterNotNull().forEach(::add)
        addAll(unlinkedByDate.keys)
    }.sorted()

    return buildList {
        datedKeys.forEachIndexed { index, date ->
            val visits = visitsByDate[date]?.sortedWith(visitOrder).orEmpty()
            val dayNotes = unlinkedByDate[date].orEmpty()
            add(PlaceDaySection(date = date, dayNumber = index + 1, visits = visits, unlinkedNotes = dayNotes))
        }
        val unknownVisits = visitsByDate[null]?.sortedBy { it.group.index }.orEmpty()
        if (unknownVisits.isNotEmpty()) {
            add(PlaceDaySection(date = null, dayNumber = null, visits = unknownVisits, unlinkedNotes = emptyList()))
        }
    }
}
