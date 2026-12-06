package com.lingyuwings.memotrace.map

import android.content.Context
import com.lingyuwings.memotrace.R

/** Key-free Web Mercator raster tile sources usable without a map vendor API key. */
enum class FreeMapTileSource(
    val cacheDirName: String,
    val attributionRes: Int,
) {
    /** Esri ArcGIS Online World Street Map (WGS84, commonly reachable directly in mainland China). */
    Esri(
        cacheDirName = "esri-street",
        attributionRes = R.string.esri_attribution,
    ),

    /** OpenStreetMap standard raster tiles (WGS84). */
    OpenStreetMap(
        cacheDirName = "osm-standard",
        attributionRes = R.string.osm_attribution,
    ),
    ;

    fun tileUrl(z: Int, x: Int, y: Int): String = when (this) {
        // Esri ArcGIS REST MapServer tile path order is {z}/{y}/{x} (level/row/column).
        Esri -> "https://server.arcgisonline.com/ArcGIS/rest/services/World_Street_Map/MapServer/tile/$z/$y/$x"
        OpenStreetMap -> "https://tile.openstreetmap.org/$z/$x/$y.png"
    }
}

/** Online map and route planning provider selectable in settings. */
enum class MapProvider {
    Amap,
    Esri,
    OpenStreetMap,
    Google,
    ;

    /** True when the provider supports online maps + route planning with a user API key. */
    val isImplemented: Boolean
        get() = this == Amap || this == Google

    val requiresApiKey: Boolean
        get() = this == Amap || this == Google

    val freeTileSource: FreeMapTileSource?
        get() = when (this) {
            Esri -> FreeMapTileSource.Esri
            OpenStreetMap -> FreeMapTileSource.OpenStreetMap
            Amap, Google -> null
        }

    /** Returns the selected key-free tile source, defaulting to Esri when falling back from keyed providers. */
    fun effectiveFreeTileSource(): FreeMapTileSource = freeTileSource ?: FreeMapTileSource.Esri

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
        MapProvider.Esri, MapProvider.OpenStreetMap -> ""
    }

    fun withKey(provider: MapProvider, value: String): MapApiKeys {
        val cleaned = normalizeMapApiKey(value)
        return when (provider) {
            MapProvider.Amap -> copy(amap = cleaned)
            MapProvider.Google -> copy(google = cleaned)
            MapProvider.Esri, MapProvider.OpenStreetMap -> this
        }
    }
}

fun normalizeMapApiKey(raw: String): String = raw.trim()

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

internal sealed interface MapCameraAction {
    data object ZoomIn : MapCameraAction
    data object ZoomOut : MapCameraAction
    data object FitAll : MapCameraAction
    data class FocusGcj02(val latitude: Double, val longitude: Double, val label: String) : MapCameraAction
}

internal data class MapCameraCommand(
    val action: MapCameraAction,
    val nonce: Int,
)

/** One candidate route/transit option returned by a map provider. */
internal data class RouteOption(
    val lines: List<List<RoutePoint>>,
    val distanceMeters: Int = 0,
    val durationSeconds: Int = 0,
    val costYuan: Float? = null,
    val fareText: String? = null,
    val summary: String = "",
    val steps: List<String> = emptyList(),
)

internal sealed interface RoutePlanResult {
    data class Success(val options: List<RouteOption>) : RoutePlanResult {
        val primary: RouteOption get() = options.first()
        val lines: List<List<RoutePoint>> get() = primary.lines
    }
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

internal object UnavailableRoutePlanner : TrailRoutePlanner {
    override suspend fun plan(
        context: Context,
        key: String,
        segment: PhotoSegment,
        mode: RouteMode,
    ): RoutePlanResult = RoutePlanResult.ProviderUnavailable
}

internal fun routePlannerFor(provider: MapProvider): TrailRoutePlanner = when (provider) {
    MapProvider.Amap -> AmapRoutePlanner
    MapProvider.Google -> GoogleRoutePlanner
    MapProvider.Esri, MapProvider.OpenStreetMap -> UnavailableRoutePlanner
}

internal suspend fun queryProviderRoutes(
    context: Context,
    provider: MapProvider,
    key: String,
    fromWgs84: Wgs84,
    toWgs84: Wgs84,
    mode: RouteMode,
): RoutePlanResult = when (provider) {
    MapProvider.Amap -> queryAmapRoutes(context, key, fromWgs84, toWgs84, mode)
    MapProvider.Google -> queryGoogleRoutes(key, fromWgs84, toWgs84, mode)
    MapProvider.Esri, MapProvider.OpenStreetMap -> RoutePlanResult.ProviderUnavailable
}
