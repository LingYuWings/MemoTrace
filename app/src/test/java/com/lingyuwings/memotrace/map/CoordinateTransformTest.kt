package com.lingyuwings.memotrace.map

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CoordinateTransformTest {
    @Test
    fun leavesOverseasCoordinatesUnchanged() {
        val overseasPoints = listOf(
            Wgs84(35.681236, 139.767125), // Tokyo Station
            Wgs84(34.693738, 135.502165), // Osaka
            Wgs84(51.500729, -0.124625), // London
            Wgs84(40.712776, -74.005974), // New York
            Wgs84(-33.856784, 151.215297), // Sydney
        )
        for (point in overseasPoints) {
            assertTrue(isOutsideChinaMainland(point.latitude, point.longitude))
            val gcj = wgs84ToGcj02(point)
            assertEquals(point.latitude, gcj.latitude, 1e-9)
            assertEquals(point.longitude, gcj.longitude, 1e-9)
            val back = gcj02ToWgs84(gcj.latitude, gcj.longitude)
            assertEquals(0.0, distanceBetween(point, back), 1e-6)
        }
    }

    @Test
    fun mainlandChinaRoundTripErrorIsSubMeter() {
        val landmarks = listOf(
            Wgs84(39.908722, 116.397499), // Beijing Tiananmen
            Wgs84(30.259090, 120.148910), // Hangzhou West Lake
            Wgs84(31.239666, 121.490591), // Shanghai Bund
            Wgs84(30.658601, 104.064856), // Chengdu
            Wgs84(23.106470, 113.324460), // Guangzhou Tower
        )
        for (original in landmarks) {
            assertFalse(isOutsideChinaMainland(original.latitude, original.longitude))
            val gcj = wgs84ToGcj02(original)
            val shiftMeters = distanceBetween(original, Wgs84(gcj.latitude, gcj.longitude))
            assertTrue("Expected non-trivial GCJ-02 shift in mainland China, got $shiftMeters m", shiftMeters > 100.0)

            val restored = gcj02ToWgs84(gcj.latitude, gcj.longitude)
            val roundTripErrorMeters = distanceBetween(original, restored)
            assertTrue(
                "Round-trip error should be < 0.5 m, got $roundTripErrorMeters m",
                roundTripErrorMeters < 0.5,
            )
        }
    }
}
