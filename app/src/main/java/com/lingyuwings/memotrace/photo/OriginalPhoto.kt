package com.lingyuwings.memotrace.photo

import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.MediaStore
import java.io.IOException

/**
 * Where to read a selected photo from.
 *
 * @property readUri URI used for bytes, thumbnail and EXIF. Points at the unredacted original when possible.
 * @property mediaUri Equivalent MediaStore item, used for optional columns such as DATE_TAKEN.
 * @property original True when [readUri] was opened with setRequireOriginal(), so missing GPS is genuine.
 */
internal data class PhotoSource(val readUri: Uri, val mediaUri: Uri?, val original: Boolean)

internal fun resolvePhotoSource(context: Context, uri: Uri): PhotoSource {
    val resolver = context.contentResolver
    val mediaUri = toMediaStoreUri(context, uri)
    if (mediaUri != null && MediaAccess.canReadOriginalLocation(context)) {
        val original = try {
            MediaStore.setRequireOriginal(mediaUri)
        } catch (_: RuntimeException) {
            null
        }
        if (original != null && canOpen(resolver, original)) return PhotoSource(original, mediaUri, true)
    }
    return PhotoSource(uri, mediaUri, false)
}

/**
 * Maps a selected URI to its MediaStore item. Photo picker URIs are excluded because the
 * picker always redacts location and rejects setRequireOriginal().
 */
private fun toMediaStoreUri(context: Context, uri: Uri): Uri? {
    if (uri.scheme != ContentResolver.SCHEME_CONTENT) return null
    if (uri.authority == MediaStore.AUTHORITY) {
        val first = uri.pathSegments.firstOrNull().orEmpty()
        return if (first.startsWith("picker")) null else uri
    }
    if (!DocumentsContract.isDocumentUri(context, uri)) return null
    return try {
        // Supported for MediaDocumentsProvider and ExternalStorageProvider documents.
        MediaStore.getMediaUri(context, uri)
    } catch (_: RuntimeException) {
        null
    }
}

private fun canOpen(resolver: ContentResolver, uri: Uri): Boolean = try {
    resolver.openFileDescriptor(uri, "r")?.use { true } ?: false
} catch (_: IOException) {
    false
} catch (_: RuntimeException) {
    // SecurityException or UnsupportedOperationException from the provider.
    false
}
