package com.example.piliplus.core.designsystem

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.progressSemantics
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.PI
import kotlin.math.max

internal class RootLoadingPhases(val path: State<Float>, val rotation: State<Float>)

/** Keep the spinner controller in the root composition across native window reorders. */
@Composable
internal fun rememberRootLoadingPhases(): RootLoadingPhases {
    val transition = rememberInfiniteTransition(label = "root-loading")
    val path = transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(1_333, easing = LinearEasing)),
        label = "root-loading-path",
    )
    val rotation = transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(2_222, easing = LinearEasing)),
        label = "root-loading-rotation",
    )
    return remember(path, rotation) { RootLoadingPhases(path, rotation) }
}

/** Flutter 72422c23 custom_toast.dart and SmartDialog 6ae155b defaults. */
@Composable
internal fun RootFeedbackUi(
    toast: RootToastFeedback?,
    loading: RootLoadingFeedback?,
    phases: RootLoadingPhases?,
    toastBottom: Dp,
    toastOpacity: Float,
) {
    Box(Modifier.fillMaxSize()) {
        if (loading != null) LoadingFeedback(loading, checkNotNull(phases))
        if (toast != null) ToastFeedback(toast, toastOpacity, toastBottom)
    }
}

@Composable
private fun BoxScope.ToastFeedback(toast: RootToastFeedback, opacity: Float, bottom: Dp) {
    Box(
        Modifier
            .align(Alignment.BottomCenter)
            .padding(bottom = bottom)
            .graphicsLayer { alpha = toast.alpha.value }
            .background(
                MaterialTheme.colorScheme.primaryContainer.copy(alpha = opacity),
                RoundedCornerShape(20.dp),
            )
            .padding(horizontal = 17.dp, vertical = 10.dp),
    ) {
        Text(
            toast.message,
            color = MaterialTheme.colorScheme.onPrimaryContainer,
            style = MaterialTheme.typography.bodyMedium.copy(
                fontSize = 13.sp,
                lineHeight = (13f * 20f / 14f).sp,
            ),
        )
    }
}

@Composable
private fun BoxScope.LoadingFeedback(loading: RootLoadingFeedback, phases: RootLoadingPhases) {
    val foreground = MaterialTheme.colorScheme.onSurfaceVariant
    Box(
        Modifier
            .matchParentSize()
            .graphicsLayer { alpha = loading.alpha.value }
            .background(Color.Black.copy(alpha = 0.46f))
            .pointerInput(Unit) {
                awaitPointerEventScope {
                    while (true) {
                        awaitPointerEvent(PointerEventPass.Initial)
                            .changes
                            .forEach { it.consume() }
                    }
                }
            },
    ) {
        Column(
            Modifier
                .align(Alignment.Center)
                .background(
                    PiliPlusTheme.surfaces.dialogBackgroundColor,
                    RoundedCornerShape(15.dp),
                )
                .padding(horizontal = 30.dp, vertical = 20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(20.dp),
        ) {
            FlutterLoadingIndicator(foreground, phases)
            Text(
                loading.message,
                color = foreground,
                style = MaterialTheme.typography.bodyMedium,
            )
        }
    }
}

@Composable
private fun FlutterLoadingIndicator(color: Color, phases: RootLoadingPhases) {
    // material_ui 1.14.0 year2023:false: 40dp circle plus 4dp padding per side.
    Canvas(Modifier.progressSemantics().size(48.dp).padding(4.dp)) {
        val path = phases.path.value
        val rotation = phases.rotation.value
        val head = FastOutSlowInEasing.transform((path * 2f).coerceIn(0f, 1f))
        val tail = FastOutSlowInEasing.transform((path * 2f - 1f).coerceIn(0f, 1f))
        val start = -PI / 2.0 +
            tail * 1.5 * PI +
            rotation * 2.0 * PI +
            path * 0.5 * PI
        val sweep = max((head - tail) * 1.5 * PI, 0.001)
        val stroke = 3.dp.toPx()
        drawArc(
            color = color,
            startAngle = (start * 180.0 / PI).toFloat(),
            sweepAngle = (sweep * 180.0 / PI).toFloat(),
            useCenter = false,
            topLeft = Offset(stroke / 2f, stroke / 2f),
            size = Size(size.width - stroke, size.height - stroke),
            style = Stroke(width = stroke, cap = StrokeCap.Round),
        )
    }
}
