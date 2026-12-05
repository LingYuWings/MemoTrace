package com.lingyuwings.memotrace.map

import com.amap.api.services.core.AMapException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MapProviderTest {
    @Test
    fun resolvesStoredProviderWithAmapDefault() {
        assertEquals(MapProvider.Amap, MapProvider.fromName(null))
        assertEquals(MapProvider.Amap, MapProvider.fromName("unknown"))
        assertEquals(MapProvider.Amap, MapProvider.fromName("Amap"))
        assertEquals(MapProvider.Esri, MapProvider.fromName("Esri"))
        assertEquals(MapProvider.OpenStreetMap, MapProvider.fromName("OpenStreetMap"))
        assertEquals(MapProvider.Google, MapProvider.fromName("Google"))
        assertTrue(MapProvider.Amap.isImplemented)
        assertFalse(MapProvider.Esri.isImplemented)
        assertFalse(MapProvider.OpenStreetMap.isImplemented)
        assertTrue(MapProvider.Google.isImplemented)
        assertFalse(MapProvider.Esri.requiresApiKey)
        assertFalse(MapProvider.OpenStreetMap.requiresApiKey)
        assertTrue(MapProvider.Amap.requiresApiKey)
        assertTrue(MapProvider.Google.requiresApiKey)
    }

    @Test
    fun buildsCorrectTileUrlsForEsriAndOpenStreetMap() {
        // Esri uses {z}/{y}/{x}; OSM uses {z}/{x}/{y}.png.
        assertEquals(
            "https://server.arcgisonline.com/ArcGIS/rest/services/World_Street_Map/MapServer/tile/10/419/853",
            FreeMapTileSource.Esri.tileUrl(z = 10, x = 853, y = 419),
        )
        assertEquals(
            "https://tile.openstreetmap.org/10/853/419.png",
            FreeMapTileSource.OpenStreetMap.tileUrl(z = 10, x = 853, y = 419),
        )
        assertEquals(FreeMapTileSource.Esri, MapProvider.Esri.effectiveFreeTileSource())
        assertEquals(FreeMapTileSource.OpenStreetMap, MapProvider.OpenStreetMap.effectiveFreeTileSource())
        assertEquals(FreeMapTileSource.Esri, MapProvider.Amap.effectiveFreeTileSource())
        assertEquals(FreeMapTileSource.Esri, MapProvider.Google.effectiveFreeTileSource())
    }

    @Test
    fun classifiesAmapErrorCodes() {
        assertEquals(
            RoutePlanResult.Authentication(AMapException.CODE_AMAP_INVALID_USER_SCODE),
            classifyAmapError(AMapException.CODE_AMAP_INVALID_USER_SCODE),
        )
        assertEquals(
            RoutePlanResult.QuotaExceeded(AMapException.CODE_AMAP_DAILY_QUERY_OVER_LIMIT),
            classifyAmapError(AMapException.CODE_AMAP_DAILY_QUERY_OVER_LIMIT),
        )
        assertEquals(
            RoutePlanResult.OverRange(AMapException.CODE_AMAP_OVER_DIRECTION_RANGE),
            classifyAmapError(AMapException.CODE_AMAP_OVER_DIRECTION_RANGE),
        )
        assertEquals(
            RoutePlanResult.NoRoute(AMapException.CODE_AMAP_ROUTE_NO_ROADS_NEARBY),
            classifyAmapError(AMapException.CODE_AMAP_ROUTE_NO_ROADS_NEARBY),
        )
        assertEquals(
            RoutePlanResult.Failed(AMapException.CODE_AMAP_CLIENT_NETWORK_EXCEPTION),
            classifyAmapError(AMapException.CODE_AMAP_CLIENT_NETWORK_EXCEPTION),
        )
    }

    @Test
    fun fallsBackToV1OnlyForServiceLevelErrors() {
        assertTrue(shouldFallbackToV1(AMapException.CODE_AMAP_SERVICE_NOT_AVAILBALE))
        assertTrue(shouldFallbackToV1(AMapException.CODE_AMAP_INSUFFICIENT_PRIVILEGES))
        assertTrue(shouldFallbackToV1(AMapException.CODE_AMAP_ENGINE_RESPONSE_DATA_ERROR))
        assertFalse(shouldFallbackToV1(AMapException.CODE_AMAP_INVALID_USER_SCODE))
        assertFalse(shouldFallbackToV1(AMapException.CODE_AMAP_OVER_DIRECTION_RANGE))
        assertFalse(shouldFallbackToV1(AMapException.CODE_AMAP_CLIENT_NETWORK_EXCEPTION))
    }

    @Test
    fun mergesAdjacentStepPolylinesAndFiltersInvalidPoints() {
        val start = RoutePoint(30.25, 120.15)
        val mid = RoutePoint(30.26, 120.16)
        val end = RoutePoint(30.27, 120.17)
        val invalid = RoutePoint(95.0, 120.0)

        val merged = mergeStepPolylines(
            listOf(
                listOf(start, mid),
                listOf(mid, invalid, end),
            ),
        )

        assertEquals(listOf(listOf(start, mid, end)), merged)
        assertTrue(mergeStepPolylines(listOf(listOf(start, start))).isEmpty())
    }

    @Test
    fun normalizesAndMasksUserProvidedApiKeys() {
        assertEquals("user-key-1234", normalizeMapApiKey("  user-key-1234  "))
        assertEquals("", normalizeMapApiKey("   "))
        assertEquals("", maskMapApiKey("  "))
        assertEquals("••••", maskMapApiKey("123456"))
        assertEquals("••••7890", maskMapApiKey("abcdef7890"))

        val keys = MapApiKeys()
            .withKey(MapProvider.Amap, " amap-test ")
            .withKey(MapProvider.Google, " google-test ")
        assertEquals("amap-test", keys.forProvider(MapProvider.Amap))
        assertEquals("google-test", keys.forProvider(MapProvider.Google))
    }
}
