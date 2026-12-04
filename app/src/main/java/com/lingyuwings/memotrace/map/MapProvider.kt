package com.lingyuwings.memotrace.map

import android.content.Context

/** Online map and route planning provider selectable in settings. */
enum class MapProvider {
    Amap,
    Google,
    ;

    val isImplemented: Boolean
        get() = this == Amap

    companion object {
        fun fromName(name: String?): MapProvider =
            entries.firstOrNull { it.name == name } ?: Amap
    }
}

/** User-provided API keys persisted locally per map provider. */
data class MapApiKeys(
    val amap: String = "",
    val google: String = "",
) {
    fun forProvider(provider: MapProvider): String = when (provider) {
        MapProvider.Amap -> amap
        MapProvider.Google -> google
    }

    fun withKey(provider: MapProvider, value: String): MapApiKeys {
        val cleaned = normalizeMapApiKey(value)
        return when (provider) {
            MapProvider.Amap -> copy(amap = cleaned)
            MapProvider.Google -> copy(google = cleaned)
        }
    }
}

fun normalizeMapApiKey(raw: String): String = raw.trim()

fun resolveMapApiKey(userKey: String, buildKey: String): String =
    normalizeMapApiKey(userKey).ifEmpty { normalizeMapApiKey(buildKey) }

fun maskMapApiKey(key: String): String {
    val trimmed = normalizeMapApiKey(key)
    return when {
        trimmed.isEmpty() -> ""
        trimmed.length <= 6 -> "••••"
        else -> "••••${trimmed.takeLast(4)}"
    }
}

/** Provider-neutral geographic coordinate in the active provider's map coordinate system. */
data class RoutePoint(val latitude: Double, val longitude: Double)

internal sealed interface RoutePlanResult {
    data class Success(val lines: List<List<RoutePoint>>) : RoutePlanResult
    data class NoRoute(val errorCode: Int? = null) : RoutePlanResult
    data class Authentication(val errorCode: Int? = null) : RoutePlanResult
    data class QuotaExceeded(val errorCode: Int? = null) : RoutePlanResult
    data class OverRange(val errorCode: Int? = null) : RoutePlanResult
    data object ProviderUnavailable : RoutePlanResult
    data class Failed(val errorCode: Int? = null) : RoutePlanResult
}

internal interface TrailRoutePlanner {
    suspend fun plan(
        context: Context,
        key: String,
        segment: PhotoSegment,
        mode: RouteMode,
    ): RoutePlanResult
}

internal fun routePlannerFor(provider: MapProvider): TrailRoutePlanner = when (provider) {
    MapProvider.Amap -> AmapRoutePlanner
    MapProvider.Google -> GoogleRoutePlanner
}
