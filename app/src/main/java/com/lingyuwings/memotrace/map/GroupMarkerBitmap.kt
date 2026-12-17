package com.lingyuwings.memotrace.map

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.text.TextPaint
import android.text.TextUtils
import android.util.LruCache
import com.lingyuwings.memotrace.R
import com.lingyuwings.memotrace.photo.PENDING_THUMBNAIL
import com.lingyuwings.memotrace.photo.photoThumbnailFile

private val markerBitmapCache = object : LruCache<String, Bitmap>(12 * 1024 * 1024) {
    override fun sizeOf(key: String, value: Bitmap): Int = value.allocationByteCount
}

internal data class MarkerPalette(
    val frameColor: Int,
    val textColor: Int,
    val pillBgColor: Int,
    val primaryColor: Int,
    val onPrimaryColor: Int,
    val clusterBackColor: Int,
    val placeholderColor: Int,
)

/**
 * Renders a crisp Material-styled map marker bitmap with the group's cover thumbnail,
 * count or merged-cluster badge, compact label, and bottom anchor point for native map SDKs.
 */
internal fun createGroupMarkerBitmap(
    context: Context,
    cluster: MapGroupCluster,
    palette: MarkerPalette,
): Bitmap {
    val single = cluster.singleGroup
    val label = if (single != null) {
        single.customName ?: context.getString(R.string.place_group_default_name, single.index)
    } else {
        context.resources.getQuantityString(R.plurals.map_cluster_groups, cluster.groups.size, cluster.groups.size)
    }
    val badge = if (cluster.isCluster) {
        context.getString(R.string.map_cluster_badge, cluster.groups.size)
    } else if (cluster.totalPhotos > 1) {
        cluster.totalPhotos.toString()
    } else {
        null
    }
    val cacheKey = "${cluster.coverPhoto.thumbnailFileName}|$label|$badge|${cluster.isCluster}|${palette.primaryColor}|${palette.frameColor}|${palette.clusterBackColor}"
    markerBitmapCache.get(cacheKey)?.let { return it }

    val d = context.resources.displayMetrics.density
    val width = (104f * d).toInt()
    val height = (84f * d).toInt()
    val thumbSize = 50f * d
    val thumbLeft = (width - thumbSize) / 2f
    val thumbTop = 8f * d
    val corner = 12f * d

    val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bitmap)

    val frameColor = palette.frameColor
    val borderColor = if (cluster.isCluster) palette.primaryColor else frameColor
    val textColor = palette.textColor
    val pillBgColor = palette.pillBgColor
    val primaryColor = palette.primaryColor
    val onPrimaryColor = palette.onPrimaryColor

    val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG)

    // Stacked card backing when multiple groups are merged.
    if (cluster.isCluster) {
        val backRect = RectF(thumbLeft + 4f * d, thumbTop - 4f * d, thumbLeft + thumbSize + 4f * d, thumbTop + thumbSize - 4f * d)
        fillPaint.color = palette.clusterBackColor
        canvas.drawRoundRect(backRect, corner, corner, fillPaint)
    }

    // Outer frame for the cover thumbnail.
    val frameRect = RectF(thumbLeft, thumbTop, thumbLeft + thumbSize, thumbTop + thumbSize)
    fillPaint.color = borderColor
    canvas.drawRoundRect(frameRect, corner, corner, fillPaint)

    val inset = 2.5f * d
    val imageRect = RectF(frameRect.left + inset, frameRect.top + inset, frameRect.right - inset, frameRect.bottom - inset)
    val clipPath = Path().apply { addRoundRect(imageRect, corner - inset, corner - inset, Path.Direction.CW) }
    val thumbFile = photoThumbnailFile(context, cluster.coverPhoto.thumbnailFileName)
    val source = if (thumbFile.name == PENDING_THUMBNAIL) null else BitmapFactory.decodeFile(thumbFile.path)
    canvas.save()
    canvas.clipPath(clipPath)
    if (source != null) {
        val srcRect = centerCropRect(source.width, source.height)
        canvas.drawBitmap(source, srcRect, imageRect, Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG))
        source.recycle()
    } else {
        fillPaint.color = palette.placeholderColor
        canvas.drawRect(imageRect, fillPaint)
    }
    canvas.restore()

    // Count or cluster badge in top-end corner.
    if (badge != null) {
        val badgeTextPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = onPrimaryColor
            textSize = 10f * d
            isFakeBoldText = true
            textAlign = Paint.Align.CENTER
        }
        val textWidth = badgeTextPaint.measureText(badge)
        val badgeW = maxOf(18f * d, textWidth + 10f * d)
        val badgeH = 17f * d
        val badgeRight = (frameRect.right + 6f * d).coerceAtMost(width - 2f * d)
        val badgeTop = (frameRect.top - 5f * d).coerceAtLeast(1f * d)
        val badgeRect = RectF(badgeRight - badgeW, badgeTop, badgeRight, badgeTop + badgeH)
        fillPaint.color = primaryColor
        canvas.drawRoundRect(badgeRect, badgeH / 2f, badgeH / 2f, fillPaint)
        val fm = badgeTextPaint.fontMetrics
        val baseline = badgeRect.centerY() - (fm.ascent + fm.descent) / 2f
        canvas.drawText(badge, badgeRect.centerX(), baseline, badgeTextPaint)
    }

    // Compact label pill below thumbnail.
    val labelPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        color = textColor
        textSize = 10.5f * d
        textAlign = Paint.Align.CENTER
    }
    val maxLabelWidth = width - 12f * d
    val ellipsized = TextUtils.ellipsize(label, labelPaint, maxLabelWidth, TextUtils.TruncateAt.END).toString()
    val pillW = (labelPaint.measureText(ellipsized) + 12f * d).coerceAtMost(width - 4f * d)
    val pillH = 16f * d
    val pillTop = frameRect.bottom + 2.5f * d
    val pillRect = RectF((width - pillW) / 2f, pillTop, (width + pillW) / 2f, pillTop + pillH)
    fillPaint.color = pillBgColor
    canvas.drawRoundRect(pillRect, 5f * d, 5f * d, fillPaint)
    val lfm = labelPaint.fontMetrics
    canvas.drawText(ellipsized, pillRect.centerX(), pillRect.centerY() - (lfm.ascent + lfm.descent) / 2f, labelPaint)

    // Bottom anchor pin dot at (0.5, 1.0).
    val dotRadius = 3.5f * d
    val dotCy = height - dotRadius - 1f * d
    fillPaint.color = frameColor
    canvas.drawCircle(width / 2f, dotCy, dotRadius + 1.5f * d, fillPaint)
    fillPaint.color = primaryColor
    canvas.drawCircle(width / 2f, dotCy, dotRadius, fillPaint)

    markerBitmapCache.put(cacheKey, bitmap)
    return bitmap
}

private fun centerCropRect(width: Int, height: Int): Rect {
    val edge = minOf(width, height)
    val left = (width - edge) / 2
    val top = (height - edge) / 2
    return Rect(left, top, left + edge, top + edge)
}
