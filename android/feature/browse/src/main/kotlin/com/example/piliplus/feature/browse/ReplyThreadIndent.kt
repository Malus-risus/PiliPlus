package com.example.piliplus.feature.browse

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.absolutePadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import kotlin.math.abs

private val lightLines = listOf(
    Color(0xFFFF5252), Color(0xFFFFAB40), Color(0xFFFFEA00), Color(0xFF69F0AE),
    Color(0xFF18FFFF), Color(0xFF448AFF), Color(0xFFE040FB),
)
private val darkLines = listOf(
    Color(0xFFB71C1C), Color(0xFFE65100), Color(0xFFF9A825), Color(0xFF1B5E20),
    Color(0xFF006064), Color(0xFF0D47A1), Color(0xFF311B92),
)

private const val IndentStep = 8f
private const val LineWidth = 3f
private const val MaxSwipe = 60f

internal fun replyIndentDp(depth: Int) = (depth + 1f) * IndentStep
internal fun hitsReplyLine(depth: Int, xDp: Float) =
    abs(xDp - (replyIndentDp(depth) - LineWidth / 2)) <= 5f

internal fun replySwipeDp(offsetDp: Float, deltaDp: Float) = (offsetDp + deltaDp).coerceIn(-MaxSwipe, 0f)
internal fun shouldOpenReplyParent(offsetDp: Float) = offsetDp <= IndentStep - MaxSwipe

@Composable
internal fun ReplyThreadIndent(
    depth: Int,
    onToggle: (() -> Unit)?,
    onParent: (() -> Unit)?,
    content: @Composable () -> Unit,
) {
    require(depth >= 0)
    val scheme = MaterialTheme.colorScheme
    val colors = if (scheme.surface.luminance() < .5f) darkLines else lightLines
    val color = colors[depth % colors.size]
    val indent = replyIndentDp(depth).dp
    val toggle by rememberUpdatedState(onToggle)
    val parent by rememberUpdatedState(onParent)
    var swipe by remember(depth) { mutableFloatStateOf(0f) }

    Box(
        Modifier
            .semantics {
                contentDescription = "第${depth + 1}层"
                customActions = buildList {
                    if (onToggle != null) add(CustomAccessibilityAction("折叠或展开评论") {
                        onToggle()
                        true
                    })
                    if (onParent != null) add(CustomAccessibilityAction("定位父评论") {
                        onParent()
                        true
                    })
                }
            }
            .pointerInput(depth, onToggle != null, onParent != null) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                    val line = toggle != null && hitsReplyLine(depth, down.position.x / density)
                    if (line) down.consume() else if (parent == null) return@awaitEachGesture
                    // Let child clicks see the down event before observing subsequent moves.
                    awaitPointerEvent(PointerEventPass.Main)
                    var dragging = false
                    try {
                        while (true) {
                            val change = awaitPointerEvent().changes.singleOrNull() ?: break
                            if (change.id != down.id || change.isConsumed) break
                            val travel = change.position - down.position
                            if (line) {
                                if (travel.getDistance() > viewConfiguration.touchSlop) break
                                if (!change.pressed) {
                                    change.consume()
                                    if (hitsReplyLine(depth, change.position.x / density)) toggle?.invoke()
                                    break
                                }
                            } else if (!change.pressed) {
                                if (dragging) {
                                    change.consume()
                                    if (shouldOpenReplyParent(swipe)) parent?.invoke()
                                }
                                break
                            } else if (dragging) {
                                swipe = replySwipeDp(swipe, (change.position.x - change.previousPosition.x) / density)
                                change.consume()
                            } else if (abs(travel.y) > viewConfiguration.touchSlop && abs(travel.y) >= abs(travel.x)) {
                                break
                            } else if (abs(travel.x) > viewConfiguration.touchSlop) {
                                dragging = true
                                change.consume()
                            }
                            if (!dragging) {
                                awaitPointerEvent(PointerEventPass.Final)
                                if (change.isConsumed) break
                            }
                        }
                    } finally {
                        swipe = 0f
                    }
                }
            }
            .drawBehind {
                val y = size.height + .75.dp.toPx()
                drawLine(scheme.outline.copy(alpha = .08f), Offset(indent.toPx() - (LineWidth / 2).dp.toPx(), y),
                    Offset(size.width, y), strokeWidth = 1.5.dp.toPx())
            }
            .graphicsLayer { clip = swipe < 0f }
            .drawBehind {
                val dx = swipe.dp.toPx()
                val width = LineWidth.dp.toPx()
                val x = indent.toPx() + dx - width / 2
                val pad = 8.dp.toPx()
                if (x >= -width / 2) {
                    val radius = 3.dp.toPx()
                    for (k in 3 until depth step 3) {
                        drawCircle(colors[k % colors.size].copy(alpha = .55f), radius,
                            Offset(replyIndentDp(k).dp.toPx() + dx - radius, size.height / 2))
                    }
                    drawLine(color, Offset(x, pad), Offset(x, size.height - pad), width, StrokeCap.Round)
                }
                if (dx < 0f) drawParentHint(color, dx)
            }
            .absolutePadding(left = indent)
            .graphicsLayer { translationX = swipe.dp.toPx() },
    ) { content() }
}

private fun DrawScope.drawParentHint(color: Color, dx: Float) {
    val start = size.width + dx
    val left = start + IndentStep.dp.toPx()
    val center = left + (MaxSwipe / 3).dp.toPx()
    val right = left + 40.dp.toPx()
    val top = 16.dp.toPx()
    val bottom = size.height - top
    val base = minOf(bottom, MaxSwipe.dp.toPx())
    drawRect(color, Offset(start, 0f), Size(-dx, size.height))
    drawPath(Path().apply {
        moveTo(center, top)
        lineTo(left, base)
        lineTo(right, base)
        close()
    }, Color.White)
    drawLine(Color.White, Offset(center, top), Offset(center, bottom))
    drawLine(Color.White, Offset(left, bottom), Offset(right, bottom))
}
