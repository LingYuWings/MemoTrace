package com.lingyuwings.memotrace.map

import android.content.Context
import com.amap.api.maps.AMap
import com.amap.api.maps.CoordinateConverter
import com.amap.api.maps.MapsInitializer
import com.amap.api.maps.model.LatLng

internal const val AMAP_SDK_INCLUDED: Boolean = true

private var sdkConsentGranted = false

internal fun configureAmap(context: Context, key: String) {
    val application = context.applicationContext
    MapsInitializer.updatePrivacyShow(application, true, true)
    MapsInitializer.updatePrivacyAgree(application, true)
    MapsInitializer.setProtocol(MapsInitializer.HTTPS)
    try {
        MapsInitializer.initialize(application)
    } catch (_: Throwable) {
        // Safe to ignore in environments without map native libraries.
    }
    sdkConsentGranted = true
    MapsInitializer.setApiKey(key)
}

fun revokeAmapConsent(context: Context) {
    if (!sdkConsentGranted) return
    sdkConsentGranted = false
    val application = context.applicationContext
    MapsInitializer.updatePrivacyAgree(application, false)
}

/** Some map styles do not offer translated labels. Keep the map usable in that case. */
internal fun AMap.applyLabelLanguage(context: Context) {
    val language = MapLabelLanguage.forLocale(context.resources.configuration.locales[0])
    try {
        setMapLanguage(if (language == MapLabelLanguage.English) AMap.ENGLISH else AMap.CHINESE)
    } catch (_: RuntimeException) {
        // Leave the SDK's default labels in place.
    }
}

internal fun Wgs84.toAmapCoordinate(context: Context): LatLng =
    CoordinateConverter(context.applicationContext)
        .from(CoordinateConverter.CoordType.GPS)
        .coord(LatLng(latitude, longitude))
        .convert()

/** Called only for an opted-in AMap view. Convert once, after privacy and HTTPS initialization. */
internal fun prepareAmapAnchors(
    context: Context,
    apiKey: String,
    groups: List<PhotoPlaceGroup>,
): Map<Wgs84, RoutePoint>? = try {
    configureAmap(context, apiKey)
    groups.associate { group ->
        val converted = group.center.toAmapCoordinate(context)
        group.center to RoutePoint(converted.latitude, converted.longitude)
    }
} catch (_: Exception) {
    null
} catch (_: LinkageError) {
    null
}
