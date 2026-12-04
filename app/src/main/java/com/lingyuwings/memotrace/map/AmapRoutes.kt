package com.lingyuwings.memotrace.map

import android.content.Context
import com.amap.api.maps.CoordinateConverter
import com.amap.api.maps.MapsInitializer
import com.amap.api.maps.model.LatLng
import com.amap.api.services.core.AMapException
import com.amap.api.services.core.LatLonPoint
import com.amap.api.services.core.ServiceSettings
import com.amap.api.services.geocoder.GeocodeSearch
import com.amap.api.services.geocoder.RegeocodeQuery
import com.amap.api.services.route.RouteSearch
import com.amap.api.services.route.RouteSearchV2
import kotlinx.coroutines.CancellationException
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
    // Android 9+ blocks cleartext HTTP by default; AMap Search SDK defaults to HTTP unless switched.
    MapsInitializer.setProtocol(MapsInitializer.HTTPS)
    ServiceSettings.getInstance().setProtocol(ServiceSettings.HTTPS)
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

internal object AmapRoutePlanner : TrailRoutePlanner {
    override suspend fun plan(
        context: Context,
        key: String,
        segment: PhotoSegment,
        mode: RouteMode,
    ): RoutePlanResult {
        configureAmap(context, key)
        val from = segment.from.toAmapCoordinate(context).toSearchPoint()
        val to = segment.to.toAmapCoordinate(context).toSearchPoint()
        return try {
            if (mode == RouteMode.Transit) {
                val lines = planTransit(context, from, to)
                if (lines.isNotEmpty()) RoutePlanResult.Success(lines) else RoutePlanResult.NoRoute()
            } else {
                planRoadRoute(context, from, to, mode)
            }
        } catch (canceled: CancellationException) {
            throw canceled
        } catch (error: AMapException) {
            classifyAmapError(error.errorCode)
        } catch (_: Exception) {
            RoutePlanResult.Failed()
        } catch (_: LinkageError) {
            RoutePlanResult.Failed()
        }
    }
}

private suspend fun planRoadRoute(
    context: Context,
    from: LatLonPoint,
    to: LatLonPoint,
    mode: RouteMode,
): RoutePlanResult {
    var v2Error: AMapException? = null
    val v2Lines = try {
        planWithV2(context, from, to, mode)
    } catch (canceled: CancellationException) {
        throw canceled
    } catch (error: AMapException) {
        if (!shouldFallbackToV1(error.errorCode)) return classifyAmapError(error.errorCode)
        v2Error = error
        emptyList()
    }
    if (v2Lines.isNotEmpty()) return RoutePlanResult.Success(v2Lines)

    currentCoroutineContext().ensureActive()
    val v1Lines = try {
        planWithV1(context, from, to, mode)
    } catch (canceled: CancellationException) {
        throw canceled
    } catch (error: AMapException) {
        return classifyAmapError(error.errorCode)
    }
    if (v1Lines.isNotEmpty()) return RoutePlanResult.Success(v1Lines)
    return v2Error?.let { classifyAmapError(it.errorCode) } ?: RoutePlanResult.NoRoute()
}

private suspend fun planWithV2(
    context: Context,
    from: LatLonPoint,
    to: LatLonPoint,
    mode: RouteMode,
): List<List<RoutePoint>> {
    val endpoints = RouteSearchV2.FromAndTo(from, to)
    val search = RouteSearchV2(context.applicationContext)
    return runInterruptible(Dispatchers.IO) {
        val stepLines = when (mode) {
            RouteMode.Walk -> search.calculateWalkRoute(
                RouteSearchV2.WalkRouteQuery(endpoints).apply { showFields = RouteSearchV2.ShowFields.POLINE },
            )?.paths.orEmpty().firstNotNullOfOrNull { path ->
                mergeStepPolylines(path.steps.orEmpty().map { it.polyline.toRoutePoints() }).takeIf { it.isNotEmpty() }
            }

            RouteMode.Cycle -> search.calculateRideRoute(
                RouteSearchV2.RideRouteQuery(endpoints).apply { showFields = RouteSearchV2.ShowFields.POLINE },
            )?.paths.orEmpty().firstNotNullOfOrNull { path ->
                mergeStepPolylines(path.steps.orEmpty().map { it.polyline.toRoutePoints() }).takeIf { it.isNotEmpty() }
            }

            RouteMode.Drive -> {
                val query = RouteSearchV2.DriveRouteQuery(
                    endpoints,
                    RouteSearchV2.DrivingStrategy.DEFAULT,
                    null,
                    null,
                    null,
                ).apply { showFields = RouteSearchV2.ShowFields.POLINE }
                search.calculateDriveRoute(query)?.paths.orEmpty().firstNotNullOfOrNull { path ->
                    mergeStepPolylines(path.steps.orEmpty().map { it.polyline.toRoutePoints() }).takeIf { it.isNotEmpty() }
                }
            }

            RouteMode.Transit -> error("Transit uses its own query")
        }
        stepLines.orEmpty()
    }
}

private suspend fun planWithV1(
    context: Context,
    from: LatLonPoint,
    to: LatLonPoint,
    mode: RouteMode,
): List<List<RoutePoint>> {
    val endpoints = RouteSearch.FromAndTo(from, to)
    val search = RouteSearch(context.applicationContext)
    return runInterruptible(Dispatchers.IO) {
        val stepLines = when (mode) {
            RouteMode.Walk -> {
                val query = RouteSearch.WalkRouteQuery(endpoints).apply {
                    extensions = RouteSearch.EXTENSIONS_ALL
                }
                search.calculateWalkRoute(query)?.paths.orEmpty().firstNotNullOfOrNull { path ->
                    mergeStepPolylines(path.steps.orEmpty().map { it.polyline.toRoutePoints() }).takeIf { it.isNotEmpty() }
                }
            }

            RouteMode.Cycle -> {
                val query = RouteSearch.RideRouteQuery(endpoints).apply {
                    extensions = RouteSearch.EXTENSIONS_ALL
                }
                search.calculateRideRoute(query)?.paths.orEmpty().firstNotNullOfOrNull { path ->
                    mergeStepPolylines(path.steps.orEmpty().map { it.polyline.toRoutePoints() }).takeIf { it.isNotEmpty() }
                }
            }

            RouteMode.Drive -> {
                val query = RouteSearch.DriveRouteQuery(
                    endpoints,
                    RouteSearch.DRIVING_SINGLE_DEFAULT,
                    null,
                    null,
                    "",
                ).apply { extensions = RouteSearch.EXTENSIONS_ALL }
                search.calculateDriveRoute(query)?.paths.orEmpty().firstNotNullOfOrNull { path ->
                    mergeStepPolylines(path.steps.orEmpty().map { it.polyline.toRoutePoints() }).takeIf { it.isNotEmpty() }
                }
            }

            RouteMode.Transit -> error("Transit uses its own query")
        }
        stepLines.orEmpty()
    }
}

private suspend fun planTransit(context: Context, from: LatLonPoint, to: LatLonPoint): List<List<RoutePoint>> {
    val geocoder = GeocodeSearch(context.applicationContext)
    val fromCity = lookupCity(geocoder, from) ?: return emptyList()
    val toCity = lookupCity(geocoder, to) ?: return emptyList()
    currentCoroutineContext().ensureActive()

    val query = RouteSearch.BusRouteQuery(RouteSearch.FromAndTo(from, to), RouteSearch.BUS_LEASE_WALK, fromCity, 0)
    query.setCityd(toCity)
    query.setExtensions(RouteSearch.EXTENSIONS_ALL)
    val search = RouteSearch(context.applicationContext)
    return runInterruptible(Dispatchers.IO) {
        search.calculateBusRoute(query)?.paths.orEmpty().firstNotNullOfOrNull { path ->
            val lines = mutableListOf<List<RoutePoint>>()
            for (step in path.steps.orEmpty()) {
                // Cross-city schemes may omit the train/taxi geometry. Keep the fallback in that case.
                if (step.railway != null || step.taxi != null) return@firstNotNullOfOrNull null
                val walk = step.walk
                if (walk != null && walk.distance > 0) {
                    val walkingLine = mergeStepPolylines(
                        walk.steps.orEmpty().map { it.polyline.toRoutePoints() },
                    ).firstOrNull()
                    if (walkingLine != null) lines.add(walkingLine)
                }
                if (!step.busLines.isNullOrEmpty()) {
                    val ride = step.busLines.firstNotNullOfOrNull {
                        mergeStepPolylines(listOf(it.polyline.toRoutePoints())).firstOrNull()
                    }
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
            ?: address?.adCode?.takeIf { it.isNotBlank() }
            ?: address?.city?.takeIf { it.isNotBlank() }
    }

internal fun shouldFallbackToV1(errorCode: Int): Boolean = errorCode in setOf(
    AMapException.CODE_AMAP_SERVICE_NOT_AVAILBALE,
    AMapException.CODE_AMAP_INSUFFICIENT_PRIVILEGES,
    AMapException.CODE_AMAP_ENGINE_RESPONSE_ERROR,
    AMapException.CODE_AMAP_ENGINE_RESPONSE_DATA_ERROR,
    AMapException.CODE_AMAP_SERVICE_INVALID_PARAMS,
    AMapException.CODE_AMAP_SERVICE_ILLEGAL_REQUEST,
)

internal fun classifyAmapError(errorCode: Int): RoutePlanResult = when (errorCode) {
    AMapException.CODE_AMAP_SIGNATURE_ERROR,
    AMapException.CODE_AMAP_INVALID_USER_KEY,
    AMapException.CODE_AMAP_INVALID_USER_SCODE,
    AMapException.CODE_AMAP_USERKEY_PLAT_NOMATCH,
    AMapException.CODE_AMAP_INSUFFICIENT_PRIVILEGES,
    AMapException.CODE_AMAP_USER_KEY_RECYCLED,
    -> RoutePlanResult.Authentication(errorCode)

    AMapException.CODE_AMAP_DAILY_QUERY_OVER_LIMIT,
    AMapException.CODE_AMAP_ACCESS_TOO_FREQUENT,
    AMapException.CODE_AMAP_IP_QUERY_OVER_LIMIT,
    -> RoutePlanResult.QuotaExceeded(errorCode)

    AMapException.CODE_AMAP_OVER_DIRECTION_RANGE -> RoutePlanResult.OverRange(errorCode)

    AMapException.CODE_AMAP_ROUTE_OUT_OF_SERVICE,
    AMapException.CODE_AMAP_ROUTE_NO_ROADS_NEARBY,
    AMapException.CODE_AMAP_ROUTE_FAIL,
    -> RoutePlanResult.NoRoute(errorCode)

    else -> RoutePlanResult.Failed(errorCode)
}

internal fun mergeStepPolylines(steps: List<List<RoutePoint>>): List<List<RoutePoint>> {
    val merged = mutableListOf<RoutePoint>()
    for (step in steps) {
        for (point in step) {
            if (point.latitude !in -90.0..90.0 || point.longitude !in -180.0..180.0) continue
            if (merged.lastOrNull() != point) merged.add(point)
        }
    }
    return if (merged.size >= 2 && merged.any { it != merged.first() }) listOf(merged) else emptyList()
}

private fun LatLng.toSearchPoint() = LatLonPoint(latitude, longitude)

private fun List<LatLonPoint>?.toRoutePoints(): List<RoutePoint> =
    this?.map { RoutePoint(it.latitude, it.longitude) }.orEmpty()
