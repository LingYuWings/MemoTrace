package com.lingyuwings.memotrace.photo

import java.time.DateTimeException
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.format.ResolverStyle
import java.util.Locale

internal enum class CaptureTimeSource { EXIF, MEDIA }

internal data class CaptureTime(
    val millis: Long,
    val text: String,
    val exifOffset: String?,
    val source: CaptureTimeSource,
)

private val exifDateFormat = DateTimeFormatter.ofPattern("uuuu:MM:dd HH:mm:ss", Locale.ROOT)
    .withResolverStyle(ResolverStyle.STRICT)
private val displayDateFormat = DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm:ss", Locale.ROOT)
private val offsetPattern = Regex("[+-]\\d{2}:\\d{2}")

internal fun parseCaptureTime(
    exifOriginal: String?,
    exifOffset: String?,
    mediaCaptureMillis: Long?,
    tripZone: ZoneId,
): CaptureTime? {
    val originalTime = exifOriginal?.trim()?.let {
        try {
            LocalDateTime.parse(it, exifDateFormat).takeIf { time -> time.year in 1..9999 }
        } catch (_: DateTimeException) {
            null
        }
    }
    if (originalTime != null) {
        val offsetText = exifOffset?.trim()?.takeIf(offsetPattern::matches)
        val offset = offsetText?.let {
            try {
                ZoneOffset.of(it)
            } catch (_: DateTimeException) {
                null
            }
        }
        val instant = originalTime.atZone(offset ?: tripZone).toInstant()
        return CaptureTime(
            millis = instant.toEpochMilli(),
            text = originalTime.format(displayDateFormat),
            exifOffset = offsetText.takeIf { offset != null },
            source = CaptureTimeSource.EXIF,
        )
    }
    return mediaCaptureMillis?.takeIf { it > 0 }?.let { millis ->
        val captureTime = Instant.ofEpochMilli(millis).atZone(tripZone)
        CaptureTime(millis, captureTime.format(displayDateFormat), null, CaptureTimeSource.MEDIA)
    }
}
