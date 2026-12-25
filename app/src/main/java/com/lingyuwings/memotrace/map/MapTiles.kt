package com.lingyuwings.memotrace.map

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.IntState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext

private const val OSM_USER_AGENT = "MemoTrace/0.2.1 (Android; local travel journal)"
internal val osmTileMemoryCache = object : LruCache<TileKey, Bitmap>(32 * 1024 * 1024) {
    override fun sizeOf(key: TileKey, value: Bitmap): Int = value.allocationByteCount
}
private val downloadSlots = Semaphore(4)
private val tileLocks = Array(32) { Mutex() }
private var disk: TileDiskCache? = null
private val cacheEpoch = MutableStateFlow(0L)

@Synchronized private fun diskCache(context: Context): TileDiskCache =
    disk ?: TileDiskCache(File(context.cacheDir, "map-tiles")).also { disk = it }

@Synchronized internal fun resetMapTileDiskCacheForTest(root: File? = null) {
    disk = root?.let { TileDiskCache(it) }
    osmTileMemoryCache.evictAll()
    cacheEpoch.value = disk?.generation ?: 0L
}

internal fun currentMapCacheEpoch(): Long = cacheEpoch.value

internal suspend fun mapCacheBytes(context: Context, clear: Boolean = false): Long = withContext(Dispatchers.IO) {
    val cache = diskCache(context)
    if (clear) synchronized(cache) {
        cache.clear()
        osmTileMemoryCache.evictAll()
        cacheEpoch.value = cache.generation
    }
    cache.sizeBytes()
}

/** Keep requests for overlapping tiles alive as the viewport changes. A cancelled owner releases its
 * lock, so another map or a later visit to the same viewport can always retry. */
@Composable
internal fun rememberVisibleTiles(
    visible: List<TileKey>,
    enabled: Boolean,
    google: GoogleTileSession?,
    source: FreeMapTileSource,
): IntState {
    val context = LocalContext.current.applicationContext
    val changed = remember { mutableIntStateOf(0) }
    val epoch by cacheEpoch.collectAsState()
    LaunchedEffect(epoch) {
        if (epoch > 0L) changed.intValue++
    }
    if (enabled) {
        for (tile in remember(visible) { visible.distinct() }) key(tile) {
            LaunchedEffect(epoch, google, source) {
                if (osmTileMemoryCache.get(tile) != null) return@LaunchedEffect
                val url = google?.tileUrl(tile.z, tile.x, tile.y) ?: source.tileUrl(tile.z, tile.x, tile.y)
                if (loadTile(context, tile, url, epoch)) changed.intValue++
            }
        }
    }
    return changed
}

private suspend fun loadTile(context: Context, tile: TileKey, url: String, epoch: Long): Boolean =
    loadTileForCache(context, tile, epoch) { downloadSlots.withPermit { downloadTile(url) } }

internal suspend fun loadTileForCache(
    context: Context,
    tile: TileKey,
    epoch: Long,
    fetch: suspend () -> ByteArray?,
): Boolean = withContext(Dispatchers.IO) {
    val cache = diskCache(context)
    val lock = tileLocks[tile.hashCode() and (tileLocks.size - 1)]
    lock.withLock {
        if (epoch != cache.generation) return@withLock false
        if (osmTileMemoryCache.get(tile) != null) return@withLock true
        val saved = cache.read(tile)
        var bitmap = saved?.let(::decodeTile)
        if (bitmap == null) {
            if (saved != null) cache.remove(tile)
            val bytes = fetch() ?: return@withLock false
            ensureActive()
            bitmap = decodeTile(bytes) ?: return@withLock false
            cache.put(tile, bytes, epoch)
        }
        synchronized(cache) {
            if (epoch != cache.generation) return@withLock false
            osmTileMemoryCache.put(tile, bitmap)
        }
        true
    }
}

private fun decodeTile(bytes: ByteArray): Bitmap? {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
    if (bounds.outWidth !in 1..1024 || bounds.outHeight !in 1..1024) return null
    return BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
}

private suspend fun downloadTile(url: String): ByteArray? {
    var connection: HttpURLConnection? = null
    try {
        connection = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 8_000
            readTimeout = 8_000
            setRequestProperty("User-Agent", OSM_USER_AGENT)
        }
        if (connection.responseCode != HttpURLConnection.HTTP_OK || connection.contentLengthLong > MAX_TILE_BYTES) return null
        return connection.inputStream.use { it.readTileBytes() }
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: IOException) {
        return null
    } catch (_: RuntimeException) {
        return null
    } finally {
        connection?.disconnect()
    }
}

internal suspend fun InputStream.readTileBytes(): ByteArray? {
    val buffer = ByteArray(16 * 1024)
    val output = ByteArrayOutputStream()
    val job = currentCoroutineContext()
    while (true) {
        job.ensureActive()
        val n = read(buffer)
        if (n < 0) return output.toByteArray()
        if (output.size() + n > MAX_TILE_BYTES) return null
        output.write(buffer, 0, n)
    }
}

internal fun isDarkMapBackdrop(
    style: MapTileStyle,
    darkTheme: Boolean,
    isGoogle: Boolean,
    onlineTilesEnabled: Boolean,
): Boolean {
    if (!onlineTilesEnabled || isGoogle) return darkTheme
    return when (style) {
        MapTileStyle.Auto -> darkTheme
        MapTileStyle.MutedDark -> true
        MapTileStyle.MutedLight, MapTileStyle.Standard -> false
    }
}

internal fun streetMapColorMatrix(
    style: MapTileStyle,
    darkTheme: Boolean,
    isGoogle: Boolean,
): ColorMatrix? {
    if (isGoogle || style == MapTileStyle.Standard) return null
    val dark = style == MapTileStyle.MutedDark || (style == MapTileStyle.Auto && darkTheme)
    val saturation = if (dark) 0.34f else 0.45f
    val brightness = if (dark) 206f else 28f
    val luminance = (if (dark) -0.68f else 0.90f) - saturation
    val r = 0.213f * luminance
    val g = 0.715f * luminance
    val b = 0.072f * luminance
    return ColorMatrix(floatArrayOf(
        r + saturation, g, b, 0f, brightness,
        r, g + saturation, b, 0f, brightness,
        r, g, b + saturation, 0f, brightness,
        0f, 0f, 0f, 1f, 0f,
    ))
}

internal fun streetMapColorFilter(
    style: MapTileStyle,
    darkTheme: Boolean,
    isGoogle: Boolean,
): ColorFilter? = streetMapColorMatrix(style, darkTheme, isGoogle)?.let(ColorFilter::colorMatrix)

/** Muted street maps leave the trail readable. Never recolor Google tiles or attribution. */
@Composable
internal fun rememberStreetMapFilter(
    google: Boolean,
    tileStyle: MapTileStyle = MapTileStyle.Auto,
): ColorFilter? {
    val dark = MaterialTheme.colorScheme.surface.luminance() < 0.5f
    return remember(google, tileStyle, dark) { streetMapColorFilter(tileStyle, dark, google) }
}
