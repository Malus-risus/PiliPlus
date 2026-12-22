package com.example.piliplus

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.dp

/**
 * Baseline AndroidManifest.xml sets io.flutter.embedding.android.EnableImpeller=false, so
 * Flutter 3.50.3 RoundedSuperellipseBorder paints via Skia SkRRect with 32dp circular corners
 * (automatically clamped to height/2 on shorter pills) and a 1dp inside stroke.
 */
internal val FloatingNavigationShape: Shape = RoundedCornerShape(32.dp)