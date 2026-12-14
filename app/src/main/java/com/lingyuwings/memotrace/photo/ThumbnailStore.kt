package com.lingyuwings.memotrace.photo

import android.content.ContentResolver
import android.content.Context
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.net.Uri
import java.io.BufferedOutputStream
import java.io.File
import java.io.IOException
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.UUID

internal const val THUMBNAIL_EDGE = 512
private const val THUMBNAIL_JPEG_QUALITY = 82
private const val THUMBNAIL_WRITE_BUFFER_BYTES = 16 * 1024
private val supportedMimeTypes = setOf("image/jpeg", "image/png", "image/heic", "image/heif")

fun photoThumbnailFile(context: Context, fileName: String): File =
    File(thumbnailDirectory(context), fileName)

internal fun thumbnailDirectory(context: Context): File =
    File(context.noBackupFilesDir, "photo-thumbnails")

internal class UnsupportedPhotoException : IOException()

// ImageDecoder samples to the requested dimensions and applies the encoded orientation.
internal fun decodePhotoThumbnail(resolver: ContentResolver, uri: Uri): Bitmap =
    ImageDecoder.decodeBitmap(ImageDecoder.createSource(resolver, uri)) { decoder, info, _ ->
        if (info.mimeType !in supportedMimeTypes) throw UnsupportedPhotoException()
        decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
        val width = info.size.width
        val height = info.size.height
        val longest = maxOf(width, height)
        if (longest > THUMBNAIL_EDGE) {
            decoder.setTargetSize(
                (width.toLong() * THUMBNAIL_EDGE / longest).toInt().coerceAtLeast(1),
                (height.toLong() * THUMBNAIL_EDGE / longest).toInt().coerceAtLeast(1),
            )
        }
    }

internal fun savePhotoThumbnail(context: Context, bitmap: Bitmap): File {
    val directory = thumbnailDirectory(context)
    if (!directory.mkdirs() && !directory.isDirectory) throw IOException("Thumbnail directory unavailable")
    val keepAlpha = bitmap.hasAlpha()
    val format = if (keepAlpha) Bitmap.CompressFormat.PNG else Bitmap.CompressFormat.JPEG
    val extension = if (keepAlpha) "png" else "jpg"
    val target = File(directory, "${UUID.randomUUID()}.$extension")
    val temporary = File.createTempFile("import-", ".tmp", directory)
    try {
        BufferedOutputStream(temporary.outputStream(), THUMBNAIL_WRITE_BUFFER_BYTES).use { output ->
            if (!bitmap.compress(format, THUMBNAIL_JPEG_QUALITY, output)) {
                throw IOException("Thumbnail encoding failed")
            }
        }
        try {
            Files.move(temporary.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE)
        } catch (_: AtomicMoveNotSupportedException) {
            Files.move(temporary.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
        }
        return target
    } finally {
        temporary.delete()
    }
}

internal fun removeUnreferencedThumbnails(context: Context, referencedFiles: Set<String>) {
    thumbnailDirectory(context).listFiles()?.forEach { file ->
        if (file.name !in referencedFiles) file.delete()
    }
}
