package com.lingyuwings.memotrace.ui

import com.lingyuwings.memotrace.map.PhotoPlaceGroup
import com.lingyuwings.memotrace.map.Wgs84
import com.lingyuwings.memotrace.photo.TripPhoto
import java.util.Locale
import kotlin.math.abs

internal data class PhotoLocation(val latitude: Double, val longitude: Double)

internal fun parsePhotoLocation(latitude: String, longitude: String): PhotoLocation? {
    val lat = latitude.trim().toDoubleOrNull() ?: return null
    val lon = longitude.trim().toDoubleOrNull() ?: return null
    return if (lat in -90.0..90.0 && lon in -180.0..180.0) PhotoLocation(lat, lon) else null
}

internal fun formatPhotoCoordinate(value: Double): String = String.format(Locale.US, "%.6f", value)

/**
 * Picks a sensible initial WGS84 focal point when opening the map location picker:
 * 1. Existing location of the first located target photo being edited.
 * 2. Location of the chronologically nearest located photo in the same trip.
 * 3. First place group center in the trip, or null if the trip has no located photos yet.
 */
internal fun resolveInitialPickerLocation(
    targets: List<TripPhoto>,
    allPhotos: List<TripPhoto>,
    groups: List<PhotoPlaceGroup>,
): Wgs84? {
    targets.firstNotNullOfOrNull { Wgs84.from(it.latitude, it.longitude) }?.let { return it }

    val targetMillis = targets.firstNotNullOfOrNull { it.capturedAtMillis }
    if (targetMillis != null) {
        val nearest = allPhotos
            .asSequence()
            .mapNotNull { photo ->
                val coord = Wgs84.from(photo.latitude, photo.longitude) ?: return@mapNotNull null
                val millis = photo.capturedAtMillis ?: return@mapNotNull null
                coord to abs(millis - targetMillis)
            }
            .minByOrNull { it.second }
            ?.first
        if (nearest != null) return nearest
    }

    return groups.firstOrNull()?.center
        ?: allPhotos.firstNotNullOfOrNull { Wgs84.from(it.latitude, it.longitude) }
}
