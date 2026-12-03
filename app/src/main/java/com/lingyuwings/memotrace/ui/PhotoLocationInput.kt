package com.lingyuwings.memotrace.ui

internal data class PhotoLocation(val latitude: Double, val longitude: Double)

internal fun parsePhotoLocation(latitude: String, longitude: String): PhotoLocation? {
    val lat = latitude.trim().toDoubleOrNull() ?: return null
    val lon = longitude.trim().toDoubleOrNull() ?: return null
    return if (lat in -90.0..90.0 && lon in -180.0..180.0) PhotoLocation(lat, lon) else null
}
