package com.lingyuwings.memotrace.photo

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PhotoMetadataFormatTest {
    @Test
    fun combinesMakeAndModelWithoutDuplication() {
        assertNull(combineCameraName(null, null))
        assertEquals("Xiaomi 14", combineCameraName("Xiaomi", "Xiaomi 14"))
        assertEquals("Sony XQ-BC72", combineCameraName("Sony", "XQ-BC72"))
        assertEquals("Pixel 9", combineCameraName("  ", "Pixel 9"))
    }

    @Test
    fun formatsCameraExposureValues() {
        assertEquals("f/1.8", formatAperture(1.8))
        assertEquals("f/2", formatAperture(2.0))
        assertNull(formatAperture(Double.NaN))

        assertEquals("1/250 s", formatShutterSpeed(0.004))
        assertEquals("1.5 s", formatShutterSpeed(1.5))
        assertEquals("2 s", formatShutterSpeed(2.0))
        assertNull(formatShutterSpeed(0.0))

        assertEquals("24 mm", formatFocalLength(24.0))
        assertEquals("6.8 mm", formatFocalLength(6.82))
        assertNull(formatFocalLength(-1.0))
    }

    @Test
    fun formatsPhotoFileSizes() {
        assertNull(formatPhotoFileSize(null))
        assertNull(formatPhotoFileSize(0L))
        assertEquals("512 B", formatPhotoFileSize(512L))
        assertEquals("256 KB", formatPhotoFileSize(256L * 1024L))
        assertEquals("3.5 MB", formatPhotoFileSize((3.5 * 1024 * 1024).toLong()))
    }
}
