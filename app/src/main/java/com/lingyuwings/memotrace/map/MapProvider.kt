package com.lingyuwings.memotrace.map

import com.lingyuwings.memotrace.R
import java.util.Locale

/** Only request languages supported by the app. Keep the original Chinese tile directory. */
internal enum class MapLabelLanguage(val tag: String, val googleSourceId: String) {
    Chinese("zh-CN", "google-roadmap"),
    English("en", "google-roadmap-en");

    companion object {
        fun forLocale(locale: Locale): MapLabelLanguage = if (locale.language == "en") English else Chinese
    }
}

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

/** Online map basemap provider selectable in settings. */
enum class MapProvider {
    Amap,
    Esri,
    OpenStreetMap,
    Google,
    ;

    /** True when the provider uses a keyed map SDK or tile API. */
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

/** Display style for key-free raster basemaps (Esri / OpenStreetMap). Google tiles keep official colors. */
enum class MapTileStyle {
    Auto,
    MutedLight,
    MutedDark,
    Standard,
    ;

    companion object {
        fun fromName(name: String?): MapTileStyle =
            entries.firstOrNull { it.name == name } ?: Auto
    }
}

/** User-provided API keys persisted locally per keyed map basemap provider. */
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

/** Geographic coordinate in the active map's coordinate system (GCJ-02 for AMap, WGS84 for tiles). */
data class RoutePoint(val latitude: Double, val longitude: Double)

internal sealed interface MapCameraAction {
    data object ZoomIn : MapCameraAction
    data object ZoomOut : MapCameraAction
    data object FitAll : MapCameraAction
}

internal data class MapCameraCommand(
    val action: MapCameraAction,
    val nonce: Int,
)

internal enum class MapLoadState { Loading, Ready, Failed }

internal enum class TrailLineStyle(val argb: Int) {
    Trail(0xff007a69.toInt()),
    Playback(0xff1b6ce5.toInt()),
    TrailDark(0xff4fd8c2.toInt()),
    PlaybackDark(0xff66a8ff.toInt()),
}
