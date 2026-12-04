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
        assertEquals(MapProvider.Google, MapProvider.fromName("Google"))
        assertTrue(MapProvider.Amap.isImplemented)
        assertFalse(MapProvider.Google.isImplemented)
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
    fun resolvesAndMasksUserProvidedApiKeys() {
        assertEquals("user-key-1234", resolveMapApiKey("  user-key-1234  ", "build-key"))
        assertEquals("build-key", resolveMapApiKey("   ", " build-key "))
        assertEquals("", resolveMapApiKey("", ""))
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
