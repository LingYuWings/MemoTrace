package com.lingyuwings.memotrace.map

import android.content.Context
import com.amap.api.maps.CoordinateConverter
import com.amap.api.maps.MapsInitializer
import com.amap.api.maps.model.LatLng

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

internal fun Wgs84.toAmapCoordinate(context: Context): LatLng =
    CoordinateConverter(context.applicationContext)
        .from(CoordinateConverter.CoordType.GPS)
        .coord(LatLng(latitude, longitude))
        .convert()
