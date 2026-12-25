package com.lingyuwings.memotrace.map

import android.graphics.Bitmap
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import java.io.ByteArrayOutputStream
import kotlin.math.abs
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class MapBackdropTest {
    @get:Rule val tempDir = TemporaryFolder()

    @After fun clearTestTiles() {
        resetMapTileDiskCacheForTest(null)
    }

    private fun draw(
        x: Double = -256.0,
        y: Double = 8 * 256.0,
        z: Int = 5,
        scale: Double = 1.0,
        source: String? = "tiles",
        grid: Color = Color.Transparent,
    ): Bitmap {
        val bitmap = Bitmap.createBitmap(256, 256, Bitmap.Config.ARGB_8888)
        CanvasDrawScope().draw(Density(1f), LayoutDirection.Ltr, Canvas(bitmap.asImageBitmap()), Size(256f, 256f)) {
            drawMapBackdrop(x, y, z, scale, 256.0 * scale, grid, source, null)
        }
        return bitmap
    }

    private fun cache(key: TileKey, color: Color): Bitmap =
        Bitmap.createBitmap(32, 32, Bitmap.Config.ARGB_8888).apply {
            eraseColor(color.toArgb())
            osmTileMemoryCache.put(key, this)
        }

    @Test fun worldGridStaysAnchoredDuringFractionalZoomAndAtLevelBoundaries() {
        for (scale in listOf(1.0, 1.0023, 1.43, 1.9999, 2.0)) {
            val x = 3059.25 * 256.0 * scale - 100.0
            val image = draw(
                x, 0.0, if (scale < 2.0) 13 else 14, if (scale < 2.0) scale else 1.0,
                source = null, grid = Color.White,
            )
            assertTrue("grid at scale $scale", (99..101).any { image.getPixel(it, 13) != 0 })
        }
    }

    @Test fun missingTileUsesCorrectWrappedParentQuadrantUntilExactTileArrives() {
        val parent = cache(TileKey("tiles", 4, 15, 4), Color.Red)
        for (x in 16..31) for (y in 0..15) parent.setPixel(x, y, Color.Blue.toArgb())
        assertEquals(Color.Blue.toArgb(), draw().getPixel(120, 120))
        assertEquals(0, draw(source = null).getPixel(120, 120))
        assertEquals(0, draw(source = "elsewhere").getPixel(120, 120))
        cache(TileKey("tiles", 5, 31, 8), Color.Green)
        assertEquals(Color.Green.toArgb(), draw().getPixel(120, 120))
    }

    @Test fun zoomingOutKeepsCachedChildInItsOwnQuadrant() {
        cache(TileKey("tiles", 6, 62, 17), Color.Blue)
        val image = draw()
        assertEquals(Color.Blue.toArgb(), image.getPixel(64, 196))
        assertEquals(0, image.getPixel(196, 64))
    }

    private fun drawFiltered(sourcePixel: Int, filter: ColorFilter?): Int {
        val src = Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888).apply { eraseColor(sourcePixel) }
        val out = Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888)
        CanvasDrawScope().draw(Density(1f), LayoutDirection.Ltr, Canvas(out.asImageBitmap()), Size(16f, 16f)) {
            drawImage(src.asImageBitmap(), colorFilter = filter)
        }
        return out.getPixel(8, 8)
    }

    private fun spread(argb: Int): Int {
        val r = android.graphics.Color.red(argb)
        val g = android.graphics.Color.green(argb)
        val b = android.graphics.Color.blue(argb)
        return maxOf(r, g, b) - minOf(r, g, b)
    }

    private fun avgChannel(argb: Int): Int =
        (android.graphics.Color.red(argb) + android.graphics.Color.green(argb) + android.graphics.Color.blue(argb)) / 3

    @Test fun streetMapFiltersMuteLightAndDarkWithoutRecoloringGoogleOrStandard() {
        assertNull(streetMapColorFilter(MapTileStyle.Auto, darkTheme = false, isGoogle = true))
        assertNull(streetMapColorFilter(MapTileStyle.MutedDark, darkTheme = true, isGoogle = true))
        assertNull(streetMapColorFilter(MapTileStyle.Standard, darkTheme = false, isGoogle = false))
        assertNull(streetMapColorFilter(MapTileStyle.Standard, darkTheme = true, isGoogle = false))

        val vividGreen = android.graphics.Color.rgb(40, 200, 60)
        val lightFilter = streetMapColorFilter(MapTileStyle.MutedLight, darkTheme = false, isGoogle = false)
        val darkFilter = streetMapColorFilter(MapTileStyle.MutedDark, darkTheme = false, isGoogle = false)
        assertNotNull(lightFilter)
        assertNotNull(darkFilter)

        val mutedLightGreen = drawFiltered(vividGreen, lightFilter)
        val mutedDarkGreen = drawFiltered(vividGreen, darkFilter)
        assertTrue("Expected muted light to reduce saturation", spread(mutedLightGreen) < spread(vividGreen))
        assertTrue("Expected muted dark to reduce saturation", spread(mutedDarkGreen) < spread(vividGreen))

        // White background stays bright in MutedLight and turns dark charcoal in MutedDark.
        val white = android.graphics.Color.rgb(255, 255, 255)
        val black = android.graphics.Color.rgb(20, 20, 20)
        assertTrue(avgChannel(drawFiltered(white, lightFilter)) > 210)
        assertTrue(avgChannel(drawFiltered(white, darkFilter)) < 70)
        assertTrue(avgChannel(drawFiltered(black, darkFilter)) > 170)

        // Auto tracks darkTheme.
        val autoLight = streetMapColorMatrix(MapTileStyle.Auto, darkTheme = false, isGoogle = false)!!.values
        val explicitLight = streetMapColorMatrix(MapTileStyle.MutedLight, darkTheme = true, isGoogle = false)!!.values
        val autoDark = streetMapColorMatrix(MapTileStyle.Auto, darkTheme = true, isGoogle = false)!!.values
        val explicitDark = streetMapColorMatrix(MapTileStyle.MutedDark, darkTheme = false, isGoogle = false)!!.values
        autoLight.indices.forEach { assertTrue(abs(autoLight[it] - explicitLight[it]) < 1e-5f) }
        autoDark.indices.forEach { assertTrue(abs(autoDark[it] - explicitDark[it]) < 1e-5f) }

        assertTrue(isDarkMapBackdrop(MapTileStyle.MutedDark, darkTheme = false, isGoogle = false, onlineTilesEnabled = true))
        assertTrue(!isDarkMapBackdrop(MapTileStyle.MutedLight, darkTheme = true, isGoogle = false, onlineTilesEnabled = true))
        assertTrue(!isDarkMapBackdrop(MapTileStyle.MutedDark, darkTheme = false, isGoogle = true, onlineTilesEnabled = true))
        assertTrue(isDarkMapBackdrop(MapTileStyle.MutedLight, darkTheme = true, isGoogle = false, onlineTilesEnabled = false))
    }

    @Test fun clearingTileCacheEvictsMemoryAndDiskThenAllowsReload() = runBlocking {
        resetMapTileDiskCacheForTest(tempDir.root)
        val context = RuntimeEnvironment.getApplication()
        val tile = TileKey("esri-street", 5, 10, 12)
        val pngBytes = ByteArrayOutputStream().use { out ->
            Bitmap.createBitmap(4, 4, Bitmap.Config.ARGB_8888).apply {
                eraseColor(android.graphics.Color.CYAN)
                compress(Bitmap.CompressFormat.PNG, 100, out)
            }
            out.toByteArray()
        }
        var fetches = 0
        val initialEpoch = currentMapCacheEpoch()
        assertTrue(loadTileForCache(context, tile, initialEpoch) { fetches++; pngBytes })
        assertEquals(1, fetches)
        assertNotNull(osmTileMemoryCache.get(tile))
        assertTrue(mapCacheBytes(context) > 0L)

        // Clearing wipes disk + memory and advances the epoch.
        assertEquals(0L, mapCacheBytes(context, clear = true))
        assertNull(osmTileMemoryCache.get(tile))
        val afterClearEpoch = currentMapCacheEpoch()
        assertTrue(afterClearEpoch > initialEpoch)

        // Refetching with the new epoch reloads cleanly into both caches.
        assertTrue(loadTileForCache(context, tile, afterClearEpoch) { fetches++; pngBytes })
        assertEquals(2, fetches)
        assertNotNull(osmTileMemoryCache.get(tile))
        assertTrue(mapCacheBytes(context) > 0L)
    }
}
