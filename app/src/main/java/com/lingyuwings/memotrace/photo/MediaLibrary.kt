package com.lingyuwings.memotrace.photo

import android.content.ContentUris
import android.content.Context
import android.net.Uri
import android.provider.MediaStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** One image visible in the device photo library. */
data class LibraryImage(
    val id: Long,
    val contentUri: String,
    val takenAtMillis: Long?,
    val bucketId: String? = null,
    val bucketName: String? = null,
) {
    val uri: Uri get() = Uri.parse(contentUri)
}

private val libraryMimeTypes = arrayOf("image/jpeg", "image/png", "image/heic", "image/heif")

/** Lists supported images newest first. Returns an empty list when the library is not readable. */
suspend fun loadLibraryImages(context: Context): List<LibraryImage> = withContext(Dispatchers.IO) {
    val collection = MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL)
    val projection = arrayOf(
        MediaStore.Images.Media._ID,
        MediaStore.Images.Media.DATE_TAKEN,
        MediaStore.Images.Media.DATE_ADDED,
        MediaStore.Images.Media.BUCKET_ID,
        MediaStore.Images.Media.BUCKET_DISPLAY_NAME,
    )
    val selection = "${MediaStore.Images.Media.MIME_TYPE} IN (${libraryMimeTypes.joinToString { "?" }})"
    val order = "${MediaStore.Images.Media.DATE_TAKEN} DESC, ${MediaStore.Images.Media.DATE_ADDED} DESC, ${MediaStore.Images.Media._ID} DESC"
    try {
        context.contentResolver.query(collection, projection, selection, libraryMimeTypes, order)?.use { cursor ->
            val idColumn = cursor.getColumnIndexOrThrow(MediaStore.Images.Media._ID)
            val takenColumn = cursor.getColumnIndexOrThrow(MediaStore.Images.Media.DATE_TAKEN)
            val addedColumn = cursor.getColumnIndexOrThrow(MediaStore.Images.Media.DATE_ADDED)
            val bucketIdColumn = cursor.getColumnIndex(MediaStore.Images.Media.BUCKET_ID)
            val bucketNameColumn = cursor.getColumnIndex(MediaStore.Images.Media.BUCKET_DISPLAY_NAME)
            buildList(cursor.count) {
                while (cursor.moveToNext()) {
                    val id = cursor.getLong(idColumn)
                    val taken = if (cursor.isNull(takenColumn)) null else cursor.getLong(takenColumn).takeIf { it > 0L }
                    val added = if (cursor.isNull(addedColumn)) null else cursor.getLong(addedColumn).takeIf { it > 0L }?.times(1000L)
                    val bucketId = if (bucketIdColumn >= 0 && !cursor.isNull(bucketIdColumn)) {
                        cursor.getString(bucketIdColumn)?.trim()?.ifEmpty { null }
                    } else {
                        null
                    }
                    val bucketName = if (bucketNameColumn >= 0 && !cursor.isNull(bucketNameColumn)) {
                        cursor.getString(bucketNameColumn)?.trim()?.ifEmpty { null }
                    } else {
                        null
                    }
                    add(
                        LibraryImage(
                            id = id,
                            contentUri = ContentUris.withAppendedId(collection, id).toString(),
                            takenAtMillis = taken ?: added,
                            bucketId = bucketId,
                            bucketName = bucketName,
                        ),
                    )
                }
            }
        }.orEmpty()
    } catch (_: SecurityException) {
        emptyList()
    }
}
