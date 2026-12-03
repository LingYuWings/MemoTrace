package com.lingyuwings.memotrace.photo

import android.content.ContentUris
import android.content.Context
import android.net.Uri
import android.provider.MediaStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** One image visible in the device photo library. */
data class LibraryImage(val id: Long, val uri: Uri, val takenAtMillis: Long?)

private val libraryMimeTypes = arrayOf("image/jpeg", "image/png", "image/heic", "image/heif")

/** Lists supported images newest first. Returns an empty list when the library is not readable. */
suspend fun loadLibraryImages(context: Context): List<LibraryImage> = withContext(Dispatchers.IO) {
    val collection = MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL)
    val projection = arrayOf(
        MediaStore.Images.Media._ID,
        MediaStore.Images.Media.DATE_TAKEN,
        MediaStore.Images.Media.DATE_ADDED,
    )
    val selection = "${MediaStore.Images.Media.MIME_TYPE} IN (${libraryMimeTypes.joinToString { "?" }})"
    val order = "${MediaStore.Images.Media.DATE_TAKEN} DESC, ${MediaStore.Images.Media.DATE_ADDED} DESC"
    try {
        context.contentResolver.query(collection, projection, selection, libraryMimeTypes, order)?.use { cursor ->
            val idColumn = cursor.getColumnIndexOrThrow(MediaStore.Images.Media._ID)
            val takenColumn = cursor.getColumnIndexOrThrow(MediaStore.Images.Media.DATE_TAKEN)
            val addedColumn = cursor.getColumnIndexOrThrow(MediaStore.Images.Media.DATE_ADDED)
            buildList(cursor.count) {
                while (cursor.moveToNext()) {
                    val id = cursor.getLong(idColumn)
                    val taken = if (cursor.isNull(takenColumn)) null else cursor.getLong(takenColumn)
                    val added = if (cursor.isNull(addedColumn)) null else cursor.getLong(addedColumn) * 1000
                    add(LibraryImage(id, ContentUris.withAppendedId(collection, id), taken ?: added))
                }
            }
        }.orEmpty()
    } catch (_: SecurityException) {
        emptyList()
    }
}
