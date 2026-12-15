package com.lingyuwings.memotrace.map

import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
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
        assertEquals("", keys.forProvider(MapProvider.Esri))
        assertEquals("", keys.forProvider(MapProvider.OpenStreetMap))
    }

    @Test
    fun mapLabelsFollowTheUiAndDoNotMixCachedGoogleTiles() {
        val zh = MapLabelLanguage.forLocale(Locale.SIMPLIFIED_CHINESE)
        val en = MapLabelLanguage.forLocale(Locale.UK)
        assertEquals("zh-CN", zh.tag)
        assertEquals("en", en.tag)
        assertEquals(zh, MapLabelLanguage.forLocale(Locale.FRENCH))
        // Older installations only requested Chinese tiles. Keep their existing cache usable.
        assertEquals("google-roadmap", zh.googleSourceId)
        assertFalse(zh.googleSourceId == en.googleSourceId)
    }

    @Test
    fun parsesGoogleTileSessionResponse() {
        val json = """{"session":"tok_123","expiry":"1999999999"}"""
        val session = parseGoogleSessionResponse("my-key", json, MapLabelLanguage.English)
        assertNotNull(session)
        assertEquals("tok_123", session!!.sessionToken)
        assertEquals(MapLabelLanguage.English, session.language)
        assertEquals(
            "https://tile.googleapis.com/v1/2dtiles/12/3412/1678?session=tok_123&key=my-key",
            session.tileUrl(12, 3412, 1678),
        )
    }
}
