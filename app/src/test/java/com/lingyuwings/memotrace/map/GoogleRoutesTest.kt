package com.lingyuwings.memotrace.map

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GoogleRoutesTest {
    @Test
    fun decodesStandardGoogleEncodedPolyline() {
        // Official Google Encoded Polyline example: (38.5, -120.2), (40.7, -120.95), (43.252, -126.453)
        val pts = decodeGooglePolyline("_p~iF~ps|U_ulLnnqC_mqNvxq`@")
        assertEquals(3, pts.size)
        assertEquals(38.5, pts[0].latitude, 1e-5)
        assertEquals(-120.2, pts[0].longitude, 1e-5)
        assertEquals(40.7, pts[1].latitude, 1e-5)
        assertEquals(-120.95, pts[1].longitude, 1e-5)
        assertEquals(43.252, pts[2].latitude, 1e-5)
        assertEquals(-126.453, pts[2].longitude, 1e-5)
    }

    @Test
    fun parsesTransitRouteWithLineNamesStopsAndFare() {
        val sampleJson = """
            {
              "routes": [
                {
                  "distanceMeters": 4850,
                  "duration": "1240s",
                  "polyline": { "encodedPolyline": "_p~iF~ps|U_ulLnnqC_mqNvxq`@" },
                  "localizedValues": { "transitFare": { "text": "¥4.00" } },
                  "legs": [
                    {
                      "steps": [
                        { "travelMode": "WALK", "distanceMeters": 300 },
                        {
                          "travelMode": "TRANSIT",
                          "distanceMeters": 4200,
                          "transitDetails": {
                            "stopCount": 4,
                            "stopDetails": {
                              "departureStop": { "name": "龙翔桥" },
                              "arrivalStop": { "name": "凤起路" }
                            },
                            "transitLine": { "nameShort": "1号线", "name": "地铁1号线" }
                          }
                        }
                      ]
                    }
                  ]
                }
              ]
            }
        """.trimIndent()

        val options = parseGoogleRoutesResponse(sampleJson, RouteMode.Transit)
        assertEquals(1, options.size)
        val first = options.first()
        assertEquals(4850, first.distanceMeters)
        assertEquals(1240, first.durationSeconds)
        assertEquals("¥4.00", first.fareText)
        assertEquals("1号线", first.summary)
        assertEquals(2, first.steps.size)
        assertTrue(first.steps[0].contains("步行"))
        assertTrue(first.steps[1].contains("龙翔桥 → 凤起路"))
        assertTrue(first.lines.first().size >= 2)
    }

    @Test
    fun classifiesGoogleHttpErrors() {
        assertEquals(RoutePlanResult.Authentication(403), classifyGoogleHttpError(403, "PERMISSION_DENIED"))
        assertEquals(RoutePlanResult.QuotaExceeded(429), classifyGoogleHttpError(429, "RESOURCE_EXHAUSTED"))
        assertEquals(RoutePlanResult.NoRoute(400), classifyGoogleHttpError(400, "ZERO_RESULTS"))
        assertEquals(RoutePlanResult.OverRange(400), classifyGoogleHttpError(400, "MAX_ROUTE_LENGTH_EXCEEDED"))
        assertEquals(RoutePlanResult.Failed(500), classifyGoogleHttpError(500, "INTERNAL"))
    }

    @Test
    fun parsesGoogleTileSessionResponse() {
        val json = """{"session":"tok_123","expiry":"1999999999"}"""
        val session = parseGoogleSessionResponse("my-key", json)
        assertNotNull(session)
        assertEquals("tok_123", session!!.sessionToken)
        assertEquals(
            "https://tile.googleapis.com/v1/2dtiles/12/3412/1678?session=tok_123&key=my-key",
            session.tileUrl(12, 3412, 1678),
        )
    }
}
