package com.lingyuwings.memotrace.map

import android.content.Context
import com.amap.api.maps.CoordinateConverter
import com.amap.api.maps.MapsInitializer
import com.amap.api.maps.model.LatLng
import com.amap.api.services.core.LatLonPoint
import com.amap.api.services.core.ServiceSettings
import com.amap.api.services.geocoder.GeocodeSearch
import com.amap.api.services.geocoder.RegeocodeQuery
import com.amap.api.services.route.RouteSearch
import com.amap.api.services.route.RouteSearchV2
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.runInterruptible

private var sdkConsentGranted = false

internal fun configureAmap(context: Context, key: String) {
    val application = context.applicationContext
    MapsInitializer.updatePrivacyShow(application, true, true)
    MapsInitializer.updatePrivacyAgree(application, true)
    ServiceSettings.updatePrivacyShow(application, true, true)
    ServiceSettings.updatePrivacyAgree(application, true)
    sdkConsentGranted = true
    MapsInitializer.setApiKey(key)
    ServiceSettings.getInstance().setApiKey(key)
}

fun revokeAmapConsent(context: Context) {
    if (!sdkConsentGranted) return
    sdkConsentGranted = false
    val application = context.applicationContext
    MapsInitializer.updatePrivacyAgree(application, false)
    ServiceSettings.updatePrivacyAgree(application, false)
}

internal fun Wgs84.toAmapCoordinate(context: Context): LatLng =
    CoordinateConverter(context.applicationContext)
        .from(CoordinateConverter.CoordType.GPS)
        .coord(LatLng(latitude, longitude))
        .convert()

internal suspend fun planAmapRoute(
    context: Context,
    key: String,
    segment: PhotoSegment,
    mode: RouteMode,
): List<List<LatLng>> {
    configureAmap(context, key)
    val from = segment.from.toAmapCoordinate(context).toSearchPoint()
    val to = segment.to.toAmapCoordinate(context).toSearchPoint()
    if (mode == RouteMode.Transit) return planTransit(context, from, to)

    val endpoints = RouteSearchV2.FromAndTo(from, to)
    val search = RouteSearchV2(context)
    return runInterruptible(Dispatchers.IO) {
        when (mode) {
            RouteMode.Walk -> search.calculateWalkRoute(
                RouteSearchV2.WalkRouteQuery(endpoints).apply { showFields = RouteSearchV2.ShowFields.ALL },
            )
                ?.paths.orEmpty().firstNotNullOfOrNull { path ->
                    path.steps.orEmpty().mapNotNull { it.polyline.toMapLine() }.takeIf { it.isNotEmpty() }
                }
            RouteMode.Cycle -> search.calculateRideRoute(
                RouteSearchV2.RideRouteQuery(endpoints).apply { showFields = RouteSearchV2.ShowFields.ALL },
            )
                ?.paths.orEmpty().firstNotNullOfOrNull { path ->
                    path.steps.orEmpty().mapNotNull { it.polyline.toMapLine() }.takeIf { it.isNotEmpty() }
                }
            RouteMode.Drive -> {
                val query = RouteSearchV2.DriveRouteQuery(
                    endpoints,
                    RouteSearchV2.DrivingStrategy.DEFAULT,
                    null,
                    null,
                    null,
                ).apply { showFields = RouteSearchV2.ShowFields.ALL }
                search.calculateDriveRoute(query)?.paths.orEmpty().firstNotNullOfOrNull { path ->
                    path.steps.orEmpty().mapNotNull { it.polyline.toMapLine() }.takeIf { it.isNotEmpty() }
                }
            }
            RouteMode.Transit -> error("Transit uses its own query")
        }.orEmpty()
    }
}

private suspend fun planTransit(context: Context, from: LatLonPoint, to: LatLonPoint): List<List<LatLng>> {
    val geocoder = GeocodeSearch(context)
    val fromCity = lookupCity(geocoder, from) ?: return emptyList()
    val toCity = lookupCity(geocoder, to) ?: return emptyList()
    currentCoroutineContext().ensureActive()

    val query = RouteSearch.BusRouteQuery(RouteSearch.FromAndTo(from, to), RouteSearch.BUS_LEASE_WALK, fromCity, 0)
    query.setCityd(toCity)
    query.setExtensions(RouteSearch.EXTENSIONS_ALL)
    val search = RouteSearch(context)
    return runInterruptible(Dispatchers.IO) {
        search.calculateBusRoute(query)?.paths.orEmpty().firstNotNullOfOrNull { path ->
            val lines = mutableListOf<List<LatLng>>()
            for (step in path.steps.orEmpty()) {
                // Cross-city schemes may omit the train/taxi geometry. Keep the fallback in that case.
                if (step.railway != null || step.taxi != null) return@firstNotNullOfOrNull null
                val walk = step.walk
                if (walk != null && walk.distance > 0) {
                    val walkingLine = walk.steps.orEmpty().flatMap { it.polyline.orEmpty() }.toMapLine()
                    lines.add(walkingLine ?: return@firstNotNullOfOrNull null)
                }
                if (!step.busLines.isNullOrEmpty()) {
                    val ride = step.busLines.firstNotNullOfOrNull { it.polyline.toMapLine() }
                    lines.add(ride ?: return@firstNotNullOfOrNull null)
                }
            }
            lines.takeIf { it.isNotEmpty() }
        }.orEmpty()
    }
}

private suspend fun lookupCity(geocoder: GeocodeSearch, point: LatLonPoint): String? =
    runInterruptible(Dispatchers.IO) {
        val address = geocoder.getFromLocation(RegeocodeQuery(point, 200f, GeocodeSearch.AMAP))
        address?.cityCode?.takeIf { it.isNotBlank() }
    }

private fun LatLng.toSearchPoint() = LatLonPoint(latitude, longitude)

private fun List<LatLonPoint>?.toMapLine(): List<LatLng>? =
    this?.mapNotNull {
        if (it.latitude in -90.0..90.0 && it.longitude in -180.0..180.0) {
            LatLng(it.latitude, it.longitude)
        } else {
            null
        }
    }?.takeIf { line -> line.size >= 2 && line.any { it != line.first() } }
