package com.example.piliplus

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp

/**
 * Baseline AndroidManifest.xml sets io.flutter.embedding.android.EnableImpeller=false, so
 * Flutter 3.50.3 RoundedSuperellipseBorder paints via Skia SkRRect with 32dp circular corners
 * (automatically clamped to height/2 on shorter pills) and a 1dp inside stroke.
 */
internal val FloatingNavigationShape: Shape = RoundedCornerShape(32.dp)

internal fun DrawScope.drawFloatingBorder(color: Color) {
    // Foundation's border rounds up to whole pixels, Flutter uses the exact logical pixel.
    val width = 1.dp.toPx()
    val inset = width / 2f
    if (size.minDimension <= width) return
    drawRoundRect(
        color, Offset(inset, inset), Size(size.width - width, size.height - width),
        CornerRadius(minOf(32.dp.toPx(), size.minDimension / 2f) - inset),
        style = Stroke(width),
    )
}
