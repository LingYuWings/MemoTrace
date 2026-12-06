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
import com.amap.api.services.poisearch.PoiSearch
import com.amap.api.services.route.RouteSearch
import com.amap.api.services.route.RouteSearchV2
import kotlin.math.roundToInt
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
    ): RoutePlanResult = queryAmapRoutes(context, key, segment.from, segment.to, mode)
}

internal data class AmapPlaceCandidate(
    val name: String,
    val address: String,
    val gcjLat: Double,
    val gcjLon: Double,
)

internal sealed interface AmapPlaceSearchResult {
    data class Success(val items: List<AmapPlaceCandidate>) : AmapPlaceSearchResult
    data class Error(val errorCode: Int?) : AmapPlaceSearchResult
}

internal sealed interface AmapEndpoint {
    data class FromWgs84(val coordinate: Wgs84) : AmapEndpoint
    data class FromGcj02(val latitude: Double, val longitude: Double) : AmapEndpoint
}

internal suspend fun searchAmapPlaces(
    context: Context,
    key: String,
    keyword: String,
    biasWgs84: Wgs84? = null,
): AmapPlaceSearchResult {
    val trimmed = keyword.trim()
    if (trimmed.isEmpty()) return AmapPlaceSearchResult.Success(emptyList())
    configureAmap(context, key)
    return try {
        val query = PoiSearch.Query(trimmed, "", "").apply {
            pageSize = 10
            pageNum = 1
        }
        val search = PoiSearch(context.applicationContext, query)
        if (biasWgs84 != null) {
            val center = biasWgs84.toAmapCoordinate(context)
            query.location = LatLonPoint(center.latitude, center.longitude)
        }
        val result = runInterruptible(Dispatchers.IO) { search.searchPOI() }
        val items = result?.pois.orEmpty().mapNotNull { poi ->
            val pt = poi.latLonPoint ?: return@mapNotNull null
            val title = poi.title?.trim().orEmpty()
            if (title.isEmpty()) return@mapNotNull null
            val addr = listOfNotNull(
                poi.cityName?.takeIf(String::isNotBlank),
                poi.adName?.takeIf(String::isNotBlank),
                poi.snippet?.takeIf(String::isNotBlank),
            ).distinct().joinToString(" · ")
            AmapPlaceCandidate(
                name = title,
                address = addr,
                gcjLat = pt.latitude,
                gcjLon = pt.longitude,
            )
        }
        AmapPlaceSearchResult.Success(items)
    } catch (canceled: CancellationException) {
        throw canceled
    } catch (error: AMapException) {
        AmapPlaceSearchResult.Error(error.errorCode)
    } catch (_: Exception) {
        AmapPlaceSearchResult.Error(null)
    } catch (_: LinkageError) {
        AmapPlaceSearchResult.Error(null)
    }
}

internal suspend fun queryAmapRoutes(
    context: Context,
    key: String,
    fromWgs84: Wgs84,
    toWgs84: Wgs84,
    mode: RouteMode,
): RoutePlanResult = queryAmapRoutesByEndpoints(
    context = context,
    key = key,
    fromEndpoint = AmapEndpoint.FromWgs84(fromWgs84),
    toEndpoint = AmapEndpoint.FromWgs84(toWgs84),
    mode = mode,
)

internal suspend fun queryAmapRoutesByEndpoints(
    context: Context,
    key: String,
    fromEndpoint: AmapEndpoint,
    toEndpoint: AmapEndpoint,
    mode: RouteMode,
): RoutePlanResult {
    configureAmap(context, key)
    val from = when (fromEndpoint) {
        is AmapEndpoint.FromWgs84 -> fromEndpoint.coordinate.toAmapCoordinate(context).toSearchPoint()
        is AmapEndpoint.FromGcj02 -> LatLonPoint(fromEndpoint.latitude, fromEndpoint.longitude)
    }
    val to = when (toEndpoint) {
        is AmapEndpoint.FromWgs84 -> toEndpoint.coordinate.toAmapCoordinate(context).toSearchPoint()
        is AmapEndpoint.FromGcj02 -> LatLonPoint(toEndpoint.latitude, toEndpoint.longitude)
    }
    return try {
        if (mode == RouteMode.Transit) {
            val options = planTransit(context, from, to)
            if (options.isNotEmpty()) RoutePlanResult.Success(options) else RoutePlanResult.NoRoute()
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

private suspend fun planRoadRoute(
    context: Context,
    from: LatLonPoint,
    to: LatLonPoint,
    mode: RouteMode,
): RoutePlanResult {
    var v2Error: AMapException? = null
    val v2Options = try {
        planWithV2(context, from, to, mode)
    } catch (canceled: CancellationException) {
        throw canceled
    } catch (error: AMapException) {
        if (!shouldFallbackToV1(error.errorCode)) return classifyAmapError(error.errorCode)
        v2Error = error
        emptyList()
    }
    if (v2Options.isNotEmpty()) return RoutePlanResult.Success(v2Options)

    currentCoroutineContext().ensureActive()
    val v1Options = try {
        planWithV1(context, from, to, mode)
    } catch (canceled: CancellationException) {
        throw canceled
    } catch (error: AMapException) {
        return classifyAmapError(error.errorCode)
    }
    if (v1Options.isNotEmpty()) return RoutePlanResult.Success(v1Options)
    return v2Error?.let { classifyAmapError(it.errorCode) } ?: RoutePlanResult.NoRoute()
}

private suspend fun planWithV2(
    context: Context,
    from: LatLonPoint,
    to: LatLonPoint,
    mode: RouteMode,
): List<RouteOption> {
    val endpoints = RouteSearchV2.FromAndTo(from, to)
    val search = RouteSearchV2(context.applicationContext)
    val fields = RouteSearchV2.ShowFields.POLINE or RouteSearchV2.ShowFields.COST
    return runInterruptible(Dispatchers.IO) {
        when (mode) {
            RouteMode.Walk -> search.calculateWalkRoute(
                RouteSearchV2.WalkRouteQuery(endpoints).apply { showFields = fields },
            )?.paths.orEmpty().mapNotNull { path ->
                val lines = smoothLines(mergeStepPolylines(path.steps.orEmpty().map { it.polyline.toRoutePoints() }))
                if (lines.isEmpty()) return@mapNotNull null
                val instructions = path.steps.orEmpty().mapNotNull { it.instruction?.takeIf(String::isNotBlank) }.take(8)
                RouteOption(
                    lines = lines,
                    distanceMeters = path.distance.roundToInt(),
                    durationSeconds = path.duration.toInt(),
                    steps = instructions,
                )
            }.take(3)

            RouteMode.Cycle -> search.calculateRideRoute(
                RouteSearchV2.RideRouteQuery(endpoints).apply { showFields = fields },
            )?.paths.orEmpty().mapNotNull { path ->
                val lines = smoothLines(mergeStepPolylines(path.steps.orEmpty().map { it.polyline.toRoutePoints() }))
                if (lines.isEmpty()) return@mapNotNull null
                val instructions = path.steps.orEmpty().mapNotNull { it.instruction?.takeIf(String::isNotBlank) }.take(8)
                RouteOption(
                    lines = lines,
                    distanceMeters = path.distance.roundToInt(),
                    durationSeconds = path.duration.toInt(),
                    steps = instructions,
                )
            }.take(3)

            RouteMode.Drive -> {
                val query = RouteSearchV2.DriveRouteQuery(
                    endpoints,
                    RouteSearchV2.DrivingStrategy.DEFAULT,
                    null,
                    null,
                    null,
                ).apply { showFields = fields }
                search.calculateDriveRoute(query)?.paths.orEmpty().mapNotNull { path ->
                    val lines = smoothLines(mergeStepPolylines(path.steps.orEmpty().map { it.polyline.toRoutePoints() }))
                    if (lines.isEmpty()) return@mapNotNull null
                    val duration = path.cost?.duration?.roundToInt()?.takeIf { it > 0 } ?: path.duration.toInt()
                    val instructions = path.steps.orEmpty().mapNotNull { it.instruction?.takeIf(String::isNotBlank) }.take(8)
                    RouteOption(
                        lines = lines,
                        distanceMeters = path.distance.roundToInt(),
                        durationSeconds = duration,
                        summary = path.strategy?.takeIf(String::isNotBlank).orEmpty(),
                        steps = instructions,
                    )
                }.take(3)
            }

            RouteMode.Transit -> error("Transit uses its own query")
        }
    }
}

private suspend fun planWithV1(
    context: Context,
    from: LatLonPoint,
    to: LatLonPoint,
    mode: RouteMode,
): List<RouteOption> {
    val endpoints = RouteSearch.FromAndTo(from, to)
    val search = RouteSearch(context.applicationContext)
    return runInterruptible(Dispatchers.IO) {
        when (mode) {
            RouteMode.Walk -> {
                val query = RouteSearch.WalkRouteQuery(endpoints).apply {
                    extensions = RouteSearch.EXTENSIONS_ALL
                }
                search.calculateWalkRoute(query)?.paths.orEmpty().mapNotNull { path ->
                    val lines = smoothLines(mergeStepPolylines(path.steps.orEmpty().map { it.polyline.toRoutePoints() }))
                    if (lines.isEmpty()) return@mapNotNull null
                    val instructions = path.steps.orEmpty().mapNotNull { it.instruction?.takeIf(String::isNotBlank) }.take(8)
                    RouteOption(
                        lines = lines,
                        distanceMeters = path.distance.roundToInt(),
                        durationSeconds = path.duration.toInt(),
                        steps = instructions,
                    )
                }.take(3)
            }

            RouteMode.Cycle -> {
                val query = RouteSearch.RideRouteQuery(endpoints).apply {
                    extensions = RouteSearch.EXTENSIONS_ALL
                }
                search.calculateRideRoute(query)?.paths.orEmpty().mapNotNull { path ->
                    val lines = smoothLines(mergeStepPolylines(path.steps.orEmpty().map { it.polyline.toRoutePoints() }))
                    if (lines.isEmpty()) return@mapNotNull null
                    val instructions = path.steps.orEmpty().mapNotNull { it.instruction?.takeIf(String::isNotBlank) }.take(8)
                    RouteOption(
                        lines = lines,
                        distanceMeters = path.distance.roundToInt(),
                        durationSeconds = path.duration.toInt(),
                        steps = instructions,
                    )
                }.take(3)
            }

            RouteMode.Drive -> {
                val query = RouteSearch.DriveRouteQuery(
                    endpoints,
                    RouteSearch.DRIVING_SINGLE_DEFAULT,
                    null,
                    null,
                    "",
                ).apply { extensions = RouteSearch.EXTENSIONS_ALL }
                search.calculateDriveRoute(query)?.paths.orEmpty().mapNotNull { path ->
                    val lines = smoothLines(mergeStepPolylines(path.steps.orEmpty().map { it.polyline.toRoutePoints() }))
                    if (lines.isEmpty()) return@mapNotNull null
                    val instructions = path.steps.orEmpty().mapNotNull { it.instruction?.takeIf(String::isNotBlank) }.take(8)
                    RouteOption(
                        lines = lines,
                        distanceMeters = path.distance.roundToInt(),
                        durationSeconds = path.duration.toInt(),
                        summary = path.strategy?.takeIf(String::isNotBlank).orEmpty(),
                        steps = instructions,
                    )
                }.take(3)
            }

            RouteMode.Transit -> error("Transit uses its own query")
        }
    }
}

private suspend fun planTransit(context: Context, from: LatLonPoint, to: LatLonPoint): List<RouteOption> {
    val geocoder = GeocodeSearch(context.applicationContext)
    val fromCity = lookupCity(geocoder, from) ?: return emptyList()
    val toCity = lookupCity(geocoder, to) ?: return emptyList()
    currentCoroutineContext().ensureActive()

    val query = RouteSearch.BusRouteQuery(RouteSearch.FromAndTo(from, to), RouteSearch.BUS_DEFAULT, fromCity, 0)
    query.setCityd(toCity)
    query.setExtensions(RouteSearch.EXTENSIONS_ALL)
    val search = RouteSearch(context.applicationContext)
    return runInterruptible(Dispatchers.IO) {
        search.calculateBusRoute(query)?.paths.orEmpty().mapNotNull { path ->
            val lines = mutableListOf<List<RoutePoint>>()
            val stepLabels = mutableListOf<String>()
            val lineNames = mutableListOf<String>()
            for (step in path.steps.orEmpty()) {
                val walk = step.walk
                if (walk != null && walk.distance > 0) {
                    val walkingLine = mergeStepPolylines(
                        walk.steps.orEmpty().map { it.polyline.toRoutePoints() },
                    ).firstOrNull()?.let { smoothRoutePolyline(it) }
                    if (walkingLine != null) lines.add(walkingLine)
                    stepLabels.add("步行 ${formatRouteDistance(walk.distance.roundToInt())}")
                }
                val busLine = step.busLines.orEmpty().firstOrNull()
                if (busLine != null) {
                    val ride = mergeStepPolylines(listOf(busLine.polyline.toRoutePoints()))
                        .firstOrNull()
                        ?.let { smoothRoutePolyline(it) }
                    if (ride != null) lines.add(ride)
                    val shortName = cleanTransitLineName(busLine.busLineName)
                    if (shortName.isNotEmpty()) lineNames.add(shortName)
                    val dep = busLine.departureBusStation?.busStationName.orEmpty()
                    val arr = busLine.arrivalBusStation?.busStationName.orEmpty()
                    val stops = busLine.passStationNum + 1
                    val detail = buildString {
                        append(shortName.ifEmpty { "公交/地铁" })
                        if (dep.isNotEmpty() && arr.isNotEmpty()) {
                            append("（").append(dep).append(" → ").append(arr)
                            if (stops > 0) append("，").append(stops).append(" 站")
                            append("）")
                        }
                    }
                    stepLabels.add(detail)
                }
                val railway = step.railway
                if (railway != null) {
                    val depStop = railway.departurestop
                    val arrStop = railway.arrivalstop
                    val depPt = depStop?.location
                    val arrPt = arrStop?.location
                    if (depPt != null && arrPt != null) {
                        lines.add(
                            buildCurvedArc(
                                RoutePoint(depPt.latitude, depPt.longitude),
                                RoutePoint(arrPt.latitude, arrPt.longitude),
                                steps = 20,
                                curvature = 0.12,
                            ),
                        )
                    }
                    val trainName = railway.trip?.takeIf(String::isNotBlank)
                        ?: railway.name?.takeIf(String::isNotBlank)
                        ?: "铁路"
                    lineNames.add(trainName)
                    val depName = depStop?.name.orEmpty()
                    val arrName = arrStop?.name.orEmpty()
                    val detail = if (depName.isNotEmpty() && arrName.isNotEmpty()) {
                        "列车 $trainName（$depName → $arrName）"
                    } else {
                        "列车 $trainName"
                    }
                    stepLabels.add(detail)
                }
                val taxi = step.taxi
                if (taxi != null) {
                    val origin = taxi.origin
                    val dest = taxi.destination
                    if (origin != null && dest != null) {
                        lines.add(
                            buildCurvedArc(
                                RoutePoint(origin.latitude, origin.longitude),
                                RoutePoint(dest.latitude, dest.longitude),
                                steps = 16,
                                curvature = 0.10,
                            ),
                        )
                    }
                    if (taxi.distance > 0f) {
                        stepLabels.add("打车 ${formatRouteDistance(taxi.distance.roundToInt())}")
                    }
                }
            }
            if (lines.isEmpty()) {
                lines.add(
                    buildCurvedArc(
                        RoutePoint(from.latitude, from.longitude),
                        RoutePoint(to.latitude, to.longitude),
                    ),
                )
            }
            val summary = if (lineNames.isNotEmpty()) {
                lineNames.joinToString(" → ")
            } else {
                "步行 ${formatRouteDistance(path.walkDistance.roundToInt())}"
            }
            RouteOption(
                lines = lines,
                distanceMeters = path.distance.roundToInt(),
                durationSeconds = path.duration.toInt(),
                costYuan = path.cost.takeIf { it > 0f },
                summary = summary,
                steps = stepLabels,
            )
        }.take(3)
    }
}

private fun cleanTransitLineName(raw: String?): String {
    val trimmed = raw?.trim().orEmpty()
    val paren = trimmed.indexOf('(').takeIf { it > 0 } ?: trimmed.indexOf('（').takeIf { it > 0 }
    return (if (paren != null) trimmed.substring(0, paren) else trimmed).trim()
}

private suspend fun lookupCity(geocoder: GeocodeSearch, point: LatLonPoint): String? =
    runInterruptible(Dispatchers.IO) {
        val address = geocoder.getFromLocation(RegeocodeQuery(point, 1000f, GeocodeSearch.AMAP))
        address?.cityCode?.takeIf { it.isNotBlank() }
            ?: address?.adCode?.takeIf { it.isNotBlank() }
            ?: address?.city?.takeIf { it.isNotBlank() }
            ?: address?.province?.takeIf { it.isNotBlank() }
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

private fun smoothLines(lines: List<List<RoutePoint>>): List<List<RoutePoint>> =
    lines.map { smoothRoutePolyline(it) }.filter { it.size >= 2 }

private fun LatLng.toSearchPoint() = LatLonPoint(latitude, longitude)

private fun List<LatLonPoint>?.toRoutePoints(): List<RoutePoint> =
    this?.map { RoutePoint(it.latitude, it.longitude) }.orEmpty()
