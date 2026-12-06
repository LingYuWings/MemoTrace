package com.lingyuwings.memotrace.photo

import android.content.Context
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.net.Uri
import android.provider.OpenableColumns
import androidx.exifinterface.media.ExifInterface
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException
import java.util.Locale
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

internal data class PhotoDetailedInfo(
    val displayName: String? = null,
    val sizeBytes: Long? = null,
    val width: Int? = null,
    val height: Int? = null,
    val cameraModel: String? = null,
    val aperture: String? = null,
    val shutterSpeed: String? = null,
    val focalLength: String? = null,
    val iso: String? = null,
) {
    val hasCameraDetails: Boolean
        get() = cameraModel != null || aperture != null || shutterSpeed != null || focalLength != null || iso != null

    val hasFileDetails: Boolean
        get() = displayName != null || sizeBytes != null || (width != null && height != null)
}

internal suspend fun loadPhotoDetailedInfo(context: Context, photo: TripPhoto): PhotoDetailedInfo =
    withContext(Dispatchers.IO) {
        val uri = try {
            Uri.parse(photo.sourceUri)
        } catch (_: RuntimeException) {
            return@withContext PhotoDetailedInfo()
        }
        val source = resolvePhotoSource(context, uri)
        val resolver = context.contentResolver

        var displayName: String? = null
        var sizeBytes: Long? = null
        try {
            resolver.query(
                source.mediaUri ?: uri,
                arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE),
                null,
                null,
                null,
            )?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val nameIdx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    val sizeIdx = cursor.getColumnIndex(OpenableColumns.SIZE)
                    if (nameIdx >= 0 && !cursor.isNull(nameIdx)) {
                        displayName = cursor.getString(nameIdx)?.substringAfterLast('/')?.trim()?.ifEmpty { null }
                    }
                    if (sizeIdx >= 0 && !cursor.isNull(sizeIdx)) {
                        val size = cursor.getLong(sizeIdx)
                        if (size > 0L) sizeBytes = size
                    }
                }
            }
        } catch (_: RuntimeException) {
            // Provider may have revoked access; thumbnail remains viewable.
        }

        val exif = openExif(context, source.readUri)
        var width = exif?.getAttributeInt(ExifInterface.TAG_IMAGE_WIDTH, 0)?.takeIf { it > 0 }
        var height = exif?.getAttributeInt(ExifInterface.TAG_IMAGE_LENGTH, 0)?.takeIf { it > 0 }
        if (width == null || height == null) {
            width = exif?.getAttributeInt(ExifInterface.TAG_PIXEL_X_DIMENSION, 0)?.takeIf { it > 0 }
            height = exif?.getAttributeInt(ExifInterface.TAG_PIXEL_Y_DIMENSION, 0)?.takeIf { it > 0 }
        }
        val orientation = exif?.getAttributeInt(
            ExifInterface.TAG_ORIENTATION,
            ExifInterface.ORIENTATION_NORMAL,
        ) ?: ExifInterface.ORIENTATION_NORMAL
        if (width != null && height != null && isRotated90Or270(orientation)) {
            val tmp = width
            width = height
            height = tmp
        }

        val cameraModel = combineCameraName(
            exif?.getAttribute(ExifInterface.TAG_MAKE),
            exif?.getAttribute(ExifInterface.TAG_MODEL),
        )
        val aperture = formatAperture(exif?.getAttributeDouble(ExifInterface.TAG_F_NUMBER, Double.NaN))
        val shutterSpeed = formatShutterSpeed(exif?.getAttributeDouble(ExifInterface.TAG_EXPOSURE_TIME, Double.NaN))
        val focalLength = formatFocalLength(exif?.getAttributeDouble(ExifInterface.TAG_FOCAL_LENGTH, Double.NaN))
        val isoRaw = exif?.getAttribute(ExifInterface.TAG_PHOTOGRAPHIC_SENSITIVITY)
            ?: exif?.getAttribute(ExifInterface.TAG_ISO_SPEED)
        val iso = isoRaw?.trim()?.toIntOrNull()?.takeIf { it > 0 }?.let { "ISO $it" }

        PhotoDetailedInfo(
            displayName = displayName,
            sizeBytes = sizeBytes,
            width = width,
            height = height,
            cameraModel = cameraModel,
            aperture = aperture,
            shutterSpeed = shutterSpeed,
            focalLength = focalLength,
            iso = iso,
        )
    }

/**
 * Decodes a screen-resolution preview from the original URI (auto-rotated by ImageDecoder),
 * returning null cleanly if the original provider URI is no longer readable.
 */
internal suspend fun decodePhotoViewerBitmap(
    context: Context,
    sourceUri: String,
    maxDimensionPx: Int = 2048,
): Bitmap? = withContext(Dispatchers.IO) {
    val uri = try {
        Uri.parse(sourceUri)
    } catch (_: RuntimeException) {
        return@withContext null
    }
    val source = resolvePhotoSource(context, uri)
    try {
        val decoderSource = ImageDecoder.createSource(context.contentResolver, source.readUri)
        ImageDecoder.decodeBitmap(decoderSource) { decoder, info, _ ->
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            val srcW = info.size.width
            val srcH = info.size.height
            val longest = max(srcW, srcH)
            if (longest > maxDimensionPx && srcW > 0 && srcH > 0) {
                val scale = maxDimensionPx.toFloat() / longest.toFloat()
                decoder.setTargetSize(
                    max(1, (srcW * scale).roundToInt()),
                    max(1, (srcH * scale).roundToInt()),
                )
            }
        }
    } catch (_: IOException) {
        null
    } catch (_: RuntimeException) {
        null
    }
}

private fun openExif(context: Context, uri: Uri): ExifInterface? {
    val resolver = context.contentResolver
    try {
        resolver.openFileDescriptor(uri, "r")?.use { return ExifInterface(it.fileDescriptor) }
    } catch (_: IOException) {
    } catch (_: RuntimeException) {
    }
    return try {
        resolver.openInputStream(uri)?.use { ExifInterface(it) }
    } catch (_: IOException) {
        null
    } catch (_: RuntimeException) {
        null
    }
}

private fun isRotated90Or270(orientation: Int): Boolean = when (orientation) {
    ExifInterface.ORIENTATION_ROTATE_90,
    ExifInterface.ORIENTATION_ROTATE_270,
    ExifInterface.ORIENTATION_TRANSPOSE,
    ExifInterface.ORIENTATION_TRANSVERSE,
    -> true
    else -> false
}

internal fun combineCameraName(make: String?, model: String?): String? {
    val cleanMake = make?.trim()?.ifEmpty { null }
    val cleanModel = model?.trim()?.ifEmpty { null }
    return when {
        cleanMake == null && cleanModel == null -> null
        cleanMake == null -> cleanModel
        cleanModel == null -> cleanMake
        cleanModel.startsWith(cleanMake, ignoreCase = true) -> cleanModel
        else -> "$cleanMake $cleanModel"
    }
}

internal fun formatAperture(fNumber: Double?): String? {
    if (fNumber == null || fNumber.isNaN() || fNumber <= 0.0) return null
    val rounded = (fNumber * 10.0).roundToInt() / 10.0
    return if (rounded % 1.0 == 0.0) {
        String.format(Locale.US, "f/%.0f", rounded)
    } else {
        String.format(Locale.US, "f/%.1f", rounded)
    }
}

internal fun formatShutterSpeed(seconds: Double?): String? {
    if (seconds == null || seconds.isNaN() || seconds <= 0.0) return null
    return if (seconds < 0.5) {
        val denom = max(1, (1.0 / seconds).roundToInt())
        "1/$denom s"
    } else {
        val rounded = (seconds * 10.0).roundToInt() / 10.0
        if (rounded % 1.0 == 0.0) {
            String.format(Locale.US, "%.0f s", rounded)
        } else {
            String.format(Locale.US, "%.1f s", rounded)
        }
    }
}

internal fun formatFocalLength(mm: Double?): String? {
    if (mm == null || mm.isNaN() || mm <= 0.0) return null
    val rounded = (mm * 10.0).roundToInt() / 10.0
    return if (rounded % 1.0 == 0.0) {
        String.format(Locale.US, "%.0f mm", rounded)
    } else {
        String.format(Locale.US, "%.1f mm", rounded)
    }
}

internal fun formatPhotoFileSize(bytes: Long?): String? {
    if (bytes == null || bytes <= 0L) return null
    val kb = 1024.0
    val mb = kb * 1024.0
    return when {
        bytes >= mb -> String.format(Locale.US, "%.1f MB", bytes / mb)
        bytes >= kb -> String.format(Locale.US, "%.0f KB", min(bytes / kb, 999.0))
        else -> "$bytes B"
    }
}
