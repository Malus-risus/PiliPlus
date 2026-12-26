package com.example.piliplus

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlin.math.ceil
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class FloatingNavigationShapeTest {
    @Test
    fun skiaRoundedOutlineMatchesSourceRadiiAndNormalizesShortPillsAcrossDensities() {
        val cases = listOf(
            floatArrayOf(172f, 64f, 32f),
            floatArrayOf(258f, 64f, 32f),
            floatArrayOf(86f, 56f, 28f),
        )
        for (scale in DENSITIES) {
            for (case in cases) {
                val width = case[0] * scale
                val height = case[1] * scale
                val expectedRadius = case[2] * scale
                val outline = FloatingNavigationShape.createOutline(
                    Size(width, height),
                    LayoutDirection.Ltr,
                    Density(scale),
                )
                assertTrue(outline is Outline.Rounded)
                val rect = (outline as Outline.Rounded).roundRect
                assertEquals(0f, rect.left, 0.01f)
                assertEquals(0f, rect.top, 0.01f)
                assertEquals(width, rect.right, 0.01f)
                assertEquals(height, rect.bottom, 0.01f)
                assertEquals(expectedRadius, rect.topLeftCornerRadius.x, 0.01f)
                assertEquals(expectedRadius, rect.topLeftCornerRadius.y, 0.01f)
                assertEquals(expectedRadius, rect.topRightCornerRadius.x, 0.01f)
                assertEquals(expectedRadius, rect.topRightCornerRadius.y, 0.01f)
                assertEquals(expectedRadius, rect.bottomRightCornerRadius.x, 0.01f)
                assertEquals(expectedRadius, rect.bottomRightCornerRadius.y, 0.01f)
                assertEquals(expectedRadius, rect.bottomLeftCornerRadius.x, 0.01f)
                assertEquals(expectedRadius, rect.bottomLeftCornerRadius.y, 0.01f)
            }
        }
    }

    @Test
    fun skiaCornerArcAndInsetOneDpStrokeMatchAndroidEnableImpellerFalse() {
        for (scale in DENSITIES) {
            val width = 172f * scale
            val height = 64f * scale
            val outline = FloatingNavigationShape.createOutline(
                Size(width, height),
                LayoutDirection.Ltr,
                Density(scale),
            ) as Outline.Rounded
            val radius = outline.roundRect.topRightCornerRadius.x

            // Circular corner at center (140, 32), r=32:
            // (160, 12) has d = sqrt(20^2 + 20^2) = 28.28 < 32 (inside),
            // (166, 6) has d = sqrt(26^2 + 26^2) = 36.77 > 32 (outside).
            val filled = renderRoundRect(width, height, radius, strokeWidth = 0f)
            try {
                assertEquals(255, alpha(filled, 160f * scale, 12f * scale))
                assertEquals(0, alpha(filled, 166f * scale, 6f * scale))
            } finally {
                filled.recycle()
            }

            // 1dp inside stroke (strokeOffset = -0.5, inset = 0.5dp, inner radius = 31.5dp).
            val stroked = renderRoundRect(width, height, radius, strokeWidth = scale)
            try {
                assertEquals(255, alpha(stroked, width / 2f, 0.5f * scale))
                assertEquals(0, alpha(stroked, width / 2f, ceil(scale)))
                if (scale == 1.5f) assertTrue(alpha(stroked, width / 2f, 1f) in 1..254)
                assertEquals(0, alpha(stroked, width / 2f, height / 2f))
            } finally {
                stroked.recycle()
            }
        }
    }

    private fun renderRoundRect(width: Float, height: Float, radius: Float, strokeWidth: Float): Bitmap {
        val bitmap = Bitmap.createBitmap(
            ceil(width).toInt().coerceAtLeast(1),
            ceil(height).toInt().coerceAtLeast(1),
            Bitmap.Config.ARGB_8888,
        )
        if (strokeWidth > 0f) {
            CanvasDrawScope().draw(
                Density(strokeWidth), LayoutDirection.Ltr,
                androidx.compose.ui.graphics.Canvas(bitmap.asImageBitmap()), Size(width, height),
            ) { drawFloatingBorder(androidx.compose.ui.graphics.Color.White) }
        } else {
            val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
            Canvas(bitmap).drawRoundRect(0f, 0f, width, height, radius, radius, paint)
        }
        return bitmap
    }

    private fun alpha(bitmap: Bitmap, x: Float, y: Float): Int {
        // Sample the pixel containing the position. At mdpi, y=0.5 is the center of row zero.
        val px = x.toInt().coerceIn(0, bitmap.width - 1)
        val py = y.toInt().coerceIn(0, bitmap.height - 1)
        return Color.alpha(bitmap.getPixel(px, py))
    }

    private companion object {
        val DENSITIES = floatArrayOf(1f, 1.5f, 2f, 2.75f, 3f)
    }
}
