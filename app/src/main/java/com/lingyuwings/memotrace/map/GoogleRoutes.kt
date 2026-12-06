package com.lingyuwings.memotrace.map

import android.content.Context
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.time.Instant
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private const val GOOGLE_ROUTES_ENDPOINT = "https://routes.googleapis.com/directions/v2:computeRoutes"
private const val GOOGLE_ROUTES_FIELD_MASK =
    "routes.duration,routes.distanceMeters,routes.polyline.encodedPolyline," +
        "routes.localizedValues.transitFare," +
        "routes.legs.steps.distanceMeters,routes.legs.steps.staticDuration," +
        "routes.legs.steps.travelMode,routes.legs.steps.polyline.encodedPolyline," +
        "routes.legs.steps.navigationInstruction,routes.legs.steps.transitDetails"

internal object GoogleRoutePlanner : TrailRoutePlanner {
    override suspend fun plan(
        context: Context,
        key: String,
        segment: PhotoSegment,
        mode: RouteMode,
    ): RoutePlanResult = queryGoogleRoutes(key, segment.from, segment.to, mode)
}

internal suspend fun queryGoogleRoutes(
    key: String,
    fromWgs84: Wgs84,
    toWgs84: Wgs84,
    mode: RouteMode,
): RoutePlanResult = withContext(Dispatchers.IO) {
    val trimmedKey = key.trim()
    if (trimmedKey.isEmpty()) return@withContext RoutePlanResult.Authentication()

    val firstAttempt = executeGoogleRoutesRequest(trimmedKey, fromWgs84, toWgs84, mode, alternatives = true)
    if (firstAttempt !is GoogleHttpOutcome.Error || firstAttempt.code != 400) {
        return@withContext outcomeToResult(firstAttempt, mode)
    }
    // Some regions or transit queries reject computeAlternativeRoutes=true; retry once with single route.
    val retryAttempt = executeGoogleRoutesRequest(trimmedKey, fromWgs84, toWgs84, mode, alternatives = false)
    outcomeToResult(retryAttempt, mode)
}

private sealed interface GoogleHttpOutcome {
    data class Ok(val body: String) : GoogleHttpOutcome
    data class Error(val code: Int, val body: String?) : GoogleHttpOutcome
    data object NetworkFailed : GoogleHttpOutcome
}

private fun executeGoogleRoutesRequest(
    key: String,
    fromWgs84: Wgs84,
    toWgs84: Wgs84,
    mode: RouteMode,
    alternatives: Boolean,
): GoogleHttpOutcome {
    val payload = buildGoogleRoutesRequestJson(fromWgs84, toWgs84, mode, alternatives)
    var connection: HttpURLConnection? = null
    return try {
        connection = (URL(GOOGLE_ROUTES_ENDPOINT).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 12_000
            readTimeout = 18_000
            doOutput = true
            setRequestProperty("Content-Type", "application/json; charset=UTF-8")
            setRequestProperty("X-Goog-Api-Key", key)
            setRequestProperty("X-Goog-FieldMask", GOOGLE_ROUTES_FIELD_MASK)
        }
        connection.outputStream.use { out ->
            out.write(payload.toByteArray(Charsets.UTF_8))
        }
        val code = connection.responseCode
        val stream = if (code in 200..299) connection.inputStream else connection.errorStream
        val body = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
        if (code in 200..299) GoogleHttpOutcome.Ok(body) else GoogleHttpOutcome.Error(code, body)
    } catch (canceled: CancellationException) {
        throw canceled
    } catch (_: IOException) {
        GoogleHttpOutcome.NetworkFailed
    } catch (_: RuntimeException) {
        GoogleHttpOutcome.NetworkFailed
    } finally {
        connection?.disconnect()
    }
}

private fun outcomeToResult(outcome: GoogleHttpOutcome, mode: RouteMode): RoutePlanResult = when (outcome) {
    is GoogleHttpOutcome.Ok -> {
        val options = parseGoogleRoutesResponse(outcome.body, mode)
        if (options.isNotEmpty()) RoutePlanResult.Success(options) else RoutePlanResult.NoRoute()
    }
    is GoogleHttpOutcome.Error -> classifyGoogleHttpError(outcome.code, outcome.body)
    GoogleHttpOutcome.NetworkFailed -> RoutePlanResult.Failed()
}

internal fun buildGoogleRoutesRequestJson(
    fromWgs84: Wgs84,
    toWgs84: Wgs84,
    mode: RouteMode,
    alternatives: Boolean = true,
    departureTimeIso: String? = null,
): String {
    val travelMode = when (mode) {
        RouteMode.Drive -> "DRIVE"
        RouteMode.Walk -> "WALK"
        RouteMode.Cycle -> "BICYCLE"
        RouteMode.Transit -> "TRANSIT"
    }
    val departurePart = if (mode == RouteMode.Transit) {
        ",\"departureTime\":${jsonEscape(departureTimeIso ?: Instant.now().toString())}"
    } else {
        ""
    }
    return """{"origin":{"location":{"latLng":{"latitude":${fromWgs84.latitude},"longitude":${fromWgs84.longitude}}}},""" +
        """"destination":{"location":{"latLng":{"latitude":${toWgs84.latitude},"longitude":${toWgs84.longitude}}}},""" +
        """"travelMode":"$travelMode","computeAlternativeRoutes":$alternatives,"languageCode":"zh-CN","units":"METRIC"$departurePart}"""
}

internal fun classifyGoogleHttpError(httpCode: Int, responseBody: String?): RoutePlanResult {
    val upper = responseBody.orEmpty().uppercase()
    return when {
        httpCode == 401 || httpCode == 403 ||
            upper.contains("API_KEY_INVALID") ||
            upper.contains("PERMISSION_DENIED") -> RoutePlanResult.Authentication(httpCode)
        httpCode == 429 || upper.contains("RESOURCE_EXHAUSTED") -> RoutePlanResult.QuotaExceeded(httpCode)
        upper.contains("ZERO_RESULTS") || upper.contains("ROUTE_NOT_FOUND") -> RoutePlanResult.NoRoute(httpCode)
        upper.contains("MAX_ROUTE_LENGTH_EXCEEDED") -> RoutePlanResult.OverRange(httpCode)
        else -> RoutePlanResult.Failed(httpCode)
    }
}

internal fun parseGoogleRoutesResponse(json: String, mode: RouteMode): List<RouteOption> {
    val root = parseJsonObject(json) ?: return emptyList()
    val routes = root.arr("routes") ?: return emptyList()
    val results = mutableListOf<RouteOption>()
    for (item in routes.take(3)) {
        @Suppress("UNCHECKED_CAST")
        val routeObj = item as? Map<String, Any?> ?: continue
        parseSingleGoogleRoute(routeObj, mode)?.let(results::add)
    }
    return results
}

private fun parseSingleGoogleRoute(routeObj: Map<String, Any?>, mode: RouteMode): RouteOption? {
    val distanceMeters = routeObj.intVal("distanceMeters").coerceAtLeast(0)
    val durationSeconds = parseGoogleDurationSeconds(routeObj.str("duration").orEmpty())
    val fareText = routeObj.obj("localizedValues")
        ?.obj("transitFare")
        ?.str("text")
        ?.trim()
        ?.ifEmpty { null }

    val routeEncoded = routeObj.obj("polyline")?.str("encodedPolyline").orEmpty()
    val legs = routeObj.arr("legs").orEmpty()
    val transitNames = mutableListOf<String>()
    val stepDescriptions = mutableListOf<String>()
    val stepPolylines = mutableListOf<List<RoutePoint>>()

    for (legItem in legs) {
        @Suppress("UNCHECKED_CAST")
        val legObj = legItem as? Map<String, Any?> ?: continue
        for (stepItem in legObj.arr("steps").orEmpty()) {
            @Suppress("UNCHECKED_CAST")
            val stepObj = stepItem as? Map<String, Any?> ?: continue
            val stepEncoded = stepObj.obj("polyline")?.str("encodedPolyline").orEmpty()
            if (stepEncoded.isNotEmpty()) {
                val decoded = decodeGooglePolyline(stepEncoded)
                if (decoded.size >= 2) stepPolylines.add(decoded)
            }
            val stepMode = stepObj.str("travelMode").orEmpty()
            val stepDist = stepObj.intVal("distanceMeters")
            val transit = stepObj.obj("transitDetails")
            if (transit != null) {
                val lineObj = transit.obj("transitLine")
                val lineName = lineObj?.str("nameShort")?.trim()?.ifEmpty { null }
                    ?: lineObj?.str("name")?.trim()?.ifEmpty { null }
                    ?: "公共交通"
                transitNames.add(lineName)
                val stops = transit.obj("stopDetails")
                val dep = stops?.obj("departureStop")?.str("name")?.trim().orEmpty()
                val arr = stops?.obj("arrivalStop")?.str("name")?.trim().orEmpty()
                val stopCount = transit.intVal("stopCount")
                val stopSpan = if (dep.isNotEmpty() && arr.isNotEmpty()) "$dep → $arr" else ""
                val countPart = if (stopCount > 0) "（${stopCount}站）" else ""
                val label = if (stopSpan.isNotEmpty()) "$lineName：$stopSpan$countPart" else "$lineName$countPart"
                stepDescriptions.add(label)
            } else if (mode == RouteMode.Transit && stepMode == "WALK" && stepDist >= 50) {
                stepDescriptions.add("步行 ${formatRouteDistance(stepDist)}")
            } else if (mode != RouteMode.Transit && stepDescriptions.size < 6) {
                val instruction = stepObj.obj("navigationInstruction")
                    ?.str("instructions")
                    ?.trim()
                    ?.replace('\n', ' ')
                    .orEmpty()
                if (instruction.isNotEmpty()) {
                    val distText = if (stepDist > 0) "（${formatRouteDistance(stepDist)}）" else ""
                    stepDescriptions.add("$instruction$distText")
                }
            }
        }
    }

    val rawLines = when {
        routeEncoded.isNotEmpty() -> {
            val decoded = decodeGooglePolyline(routeEncoded)
            if (decoded.size >= 2) listOf(decoded) else emptyList()
        }
        else -> mergeStepPolylines(stepPolylines)
    }
    val smoothedLines = rawLines.map { smoothRoutePolyline(it) }.filter { it.size >= 2 }
    if (smoothedLines.isEmpty()) return null

    val summary = when (mode) {
        RouteMode.Transit -> transitNames.distinct().joinToString(" → ").ifBlank { "步行可达" }
        RouteMode.Drive -> "驾车"
        RouteMode.Walk -> "步行"
        RouteMode.Cycle -> "骑行"
    }

    return RouteOption(
        lines = smoothedLines,
        distanceMeters = distanceMeters,
        durationSeconds = durationSeconds,
        fareText = fareText,
        summary = summary,
        steps = stepDescriptions,
    )
}

internal fun parseGoogleDurationSeconds(duration: String): Int {
    val cleaned = duration.trim()
    if (!cleaned.endsWith("s", ignoreCase = true)) return 0
    return cleaned.dropLast(1).toDoubleOrNull()?.toInt()?.coerceAtLeast(0) ?: 0
}

/**
 * Decodes Google's Encoded Polyline Algorithm Format (1e-5 degree precision) into WGS84 [RoutePoint]s.
 */
internal fun decodeGooglePolyline(encoded: String): List<RoutePoint> {
    if (encoded.isEmpty()) return emptyList()
    val result = mutableListOf<RoutePoint>()
    var index = 0
    val len = encoded.length
    var lat = 0
    var lng = 0

    while (index < len) {
        var b: Int
        var shift = 0
        var deltaLat = 0
        do {
            if (index >= len) return result
            b = encoded[index++].code - 63
            deltaLat = deltaLat or ((b and 0x1f) shl shift)
            shift += 5
        } while (b >= 0x20)
        lat += if ((deltaLat and 1) != 0) (deltaLat shr 1).inv() else (deltaLat shr 1)

        shift = 0
        var deltaLng = 0
        do {
            if (index >= len) return result
            b = encoded[index++].code - 63
            deltaLng = deltaLng or ((b and 0x1f) shl shift)
            shift += 5
        } while (b >= 0x20)
        lng += if ((deltaLng and 1) != 0) (deltaLng shr 1).inv() else (deltaLng shr 1)

        val latDeg = lat / 1e5
        val lngDeg = lng / 1e5
        if (latDeg in -90.0..90.0 && lngDeg in -180.0..180.0) {
            result.add(RoutePoint(latDeg, lngDeg))
        }
    }
    return result
}
