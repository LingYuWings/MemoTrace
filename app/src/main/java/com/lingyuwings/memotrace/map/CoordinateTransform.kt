package com.lingyuwings.memotrace.map

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

private const val KRASOVSKY_A = 6378245.0
private const val KRASOVSKY_EE = 0.00669342162296594323

/**
 * Coarse mainland China envelope check used by standard GCJ-02 transforms.
 * Coordinates outside this envelope (e.g., Japan, Europe, North America) are not offset.
 */
internal fun isOutsideChinaMainland(latitude: Double, longitude: Double): Boolean {
    if (longitude < 72.004 || longitude > 137.8347) return true
    if (latitude < 0.8293 || latitude > 55.8271) return true
    // Exclude Japan / Korea / western Pacific east of mainland China below 40.5N.
    if (latitude < 40.5 && longitude > 124.8) return true
    if (latitude < 43.0 && longitude > 131.5) return true
    return false
}

/** Converts a WGS84 coordinate to GCJ-02 using the standard Krasovsky ellipsoid offset. */
internal fun wgs84ToGcj02(point: Wgs84): RoutePoint {
    if (isOutsideChinaMainland(point.latitude, point.longitude)) {
        return RoutePoint(point.latitude, point.longitude)
    }
    val (dLat, dLon) = gcj02Delta(point.latitude, point.longitude)
    return RoutePoint(
        latitude = (point.latitude + dLat).coerceIn(-90.0, 90.0),
        longitude = (point.longitude + dLon).coerceIn(-180.0, 180.0),
    )
}

/**
 * Converts a GCJ-02 coordinate picked on AMap back to WGS84 via iterative fixed-point inversion.
 * Converges to < 1 mm round-trip accuracy inside mainland China and performs zero shift overseas.
 */
internal fun gcj02ToWgs84(latitude: Double, longitude: Double): Wgs84 {
    val clampedLat = latitude.coerceIn(-90.0, 90.0)
    val clampedLon = longitude.coerceIn(-180.0, 180.0)
    if (isOutsideChinaMainland(clampedLat, clampedLon)) {
        return Wgs84.from(clampedLat, clampedLon) ?: Wgs84(clampedLat, clampedLon)
    }
    var wgsLat = clampedLat
    var wgsLon = clampedLon
    repeat(8) {
        val (dLat, dLon) = gcj02Delta(wgsLat, wgsLon)
        val errLat = (wgsLat + dLat) - clampedLat
        val errLon = (wgsLon + dLon) - clampedLon
        wgsLat -= errLat
        wgsLon -= errLon
        if (abs(errLat) < 1e-9 && abs(errLon) < 1e-9) return@repeat
    }
    val finalLat = wgsLat.coerceIn(-90.0, 90.0)
    val finalLon = wgsLon.coerceIn(-180.0, 180.0)
    return Wgs84.from(finalLat, finalLon) ?: Wgs84(finalLat, finalLon)
}

private fun gcj02Delta(lat: Double, lon: Double): Pair<Double, Double> {
    var dLat = transformLat(lon - 105.0, lat - 35.0)
    var dLon = transformLon(lon - 105.0, lat - 35.0)
    val radLat = lat / 180.0 * PI
    var magic = sin(radLat)
    magic = 1.0 - KRASOVSKY_EE * magic * magic
    val sqrtMagic = sqrt(magic)
    dLat = (dLat * 180.0) / ((KRASOVSKY_A * (1.0 - KRASOVSKY_EE)) / (magic * sqrtMagic) * PI)
    dLon = (dLon * 180.0) / (KRASOVSKY_A / sqrtMagic * cos(radLat) * PI)
    return dLat to dLon
}

private fun transformLat(x: Double, y: Double): Double {
    var ret = -100.0 + 2.0 * x + 3.0 * y + 0.2 * y * y + 0.1 * x * y + 0.2 * sqrt(abs(x))
    ret += (20.0 * sin(6.0 * x * PI) + 20.0 * sin(2.0 * x * PI)) * 2.0 / 3.0
    ret += (20.0 * sin(y * PI) + 40.0 * sin(y / 3.0 * PI)) * 2.0 / 3.0
    ret += (160.0 * sin(y / 12.0 * PI) + 320.0 * sin(y * PI / 30.0)) * 2.0 / 3.0
    return ret
}

private fun transformLon(x: Double, y: Double): Double {
    var ret = 300.0 + x + 2.0 * y + 0.1 * x * x + 0.1 * x * y + 0.1 * sqrt(abs(x))
    ret += (20.0 * sin(6.0 * x * PI) + 20.0 * sin(2.0 * x * PI)) * 2.0 / 3.0
    ret += (20.0 * sin(x * PI) + 40.0 * sin(x / 3.0 * PI)) * 2.0 / 3.0
    ret += (150.0 * sin(x / 12.0 * PI) + 300.0 * sin(x / 30.0 * PI)) * 2.0 / 3.0
    return ret
}
