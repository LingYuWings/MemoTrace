package com.lingyuwings.memotrace.photo

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build

/** How much of the device photo library the app may read. */
enum class LibraryAccess { Full, Partial, None }

/**
 * Photo library and media location permissions.
 *
 * Reading unredacted EXIF GPS requires both a library read permission and
 * ACCESS_MEDIA_LOCATION, then opening the MediaStore URI with setRequireOriginal().
 */
object MediaAccess {
    private const val READ_MEDIA_IMAGES = "android.permission.READ_MEDIA_IMAGES"
    private const val READ_MEDIA_VISUAL_USER_SELECTED = "android.permission.READ_MEDIA_VISUAL_USER_SELECTED"

    /** Permissions to request together so the system grants library and location access in one step. */
    fun requestedPermissions(): Array<String> = buildList {
        when {
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE -> {
                add(READ_MEDIA_IMAGES)
                add(READ_MEDIA_VISUAL_USER_SELECTED)
            }
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU -> add(READ_MEDIA_IMAGES)
            else -> add(Manifest.permission.READ_EXTERNAL_STORAGE)
        }
        add(Manifest.permission.ACCESS_MEDIA_LOCATION)
    }.toTypedArray()

    fun libraryAccess(context: Context): LibraryAccess = when {
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && granted(context, READ_MEDIA_IMAGES) ->
            LibraryAccess.Full
        Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU &&
            granted(context, Manifest.permission.READ_EXTERNAL_STORAGE) -> LibraryAccess.Full
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE &&
            granted(context, READ_MEDIA_VISUAL_USER_SELECTED) -> LibraryAccess.Partial
        else -> LibraryAccess.None
    }

    fun canReadOriginalLocation(context: Context): Boolean =
        granted(context, Manifest.permission.ACCESS_MEDIA_LOCATION)

    fun hasAllAccess(context: Context): Boolean =
        libraryAccess(context) == LibraryAccess.Full && canReadOriginalLocation(context)

    private fun granted(context: Context, permission: String): Boolean =
        context.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED
}
