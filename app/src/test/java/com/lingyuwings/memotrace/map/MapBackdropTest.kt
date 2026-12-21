package com.lingyuwings.memotrace.map

import android.graphics.Bitmap
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class MapBackdropTest {
    @After fun clearTestTiles() = osmTileMemoryCache.evictAll()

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
}
