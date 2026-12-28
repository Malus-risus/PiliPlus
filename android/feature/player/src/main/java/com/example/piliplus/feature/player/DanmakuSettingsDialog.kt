package com.example.piliplus.feature.player

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.tween
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import com.example.piliplus.core.designsystem.Dialog
import java.util.Locale
import kotlin.math.roundToInt

private val sheetEasing = CubicBezierEasing(0.42f, 0f, 0.58f, 1f)
private val blockTypes = listOf(2 to "滚动", 5 to "顶部", 4 to "底部", 6 to "彩色", 7 to "高级")

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun DanmakuSettingsDialog(
    visible: Boolean,
    preferences: PlayerPreferences,
    feedbackEnabled: Boolean,
    onPreview: (PlayerPreferences) -> Unit,
    onDismiss: () -> Unit,
    ruleCount: Int = 0,
    onManage: (() -> Unit)? = null,
) {
    val transition = remember { MutableTransitionState(false) }
    transition.targetState = visible
    if (!visible && !transition.currentState && transition.isIdle) return
    Dialog(onDismiss, DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        val window = (LocalView.current.parent as? DialogWindowProvider)?.window
        SideEffect { window?.setDimAmount(0.5f) }
        Box(Modifier.fillMaxSize()) {
            Box(Modifier.matchParentSize().clickable(interactionSource = null, indication = null, onClick = onDismiss))
            BoxWithConstraints(Modifier.fillMaxSize().safeDrawingPadding()) {
                val portrait = maxHeight >= maxWidth
                val width = if (portrait) maxWidth else minOf(512.dp, maxWidth * 0.5f)
                val height = if (portrait) maxHeight * 0.7f else maxHeight
                AnimatedVisibility(
                    visibleState = transition,
                    enter = if (portrait) slideInVertically(tween(350, easing = sheetEasing)) { it }
                        else slideInHorizontally(tween(350, easing = sheetEasing)) { it },
                    exit = if (portrait) slideOutVertically(tween(350, easing = sheetEasing)) { it }
                        else slideOutHorizontally(tween(350, easing = sheetEasing)) { it },
                ) {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.BottomEnd) {
                        Surface(Modifier.size(width, height).padding(12.dp), shape = RoundedCornerShape(12.dp)) {
                            CompositionLocalProvider(LocalMinimumInteractiveComponentSize provides 0.dp) {
                                DanmakuOptions(preferences, feedbackEnabled, onPreview, ruleCount, onManage)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DanmakuOptions(
    value: PlayerPreferences,
    feedbackEnabled: Boolean,
    change: (PlayerPreferences) -> Unit,
    ruleCount: Int,
    onManage: (() -> Unit)?,
) {
    Column(Modifier.padding(horizontal = 14.dp).verticalScroll(rememberScrollState())) {
        Box(Modifier.fillMaxWidth().height(45.dp), contentAlignment = Alignment.Center) {
            Text("弹幕设置", fontSize = 14.sp)
        }
        Spacer(Modifier.height(10.dp))
        if (onManage != null) {
            Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                Text("智能云屏蔽 ${value.danmakuWeight} 级")
                Text("屏蔽管理($ruleCount)", color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.clickable(onClick = onManage))
            }
            OptionSlider("智能云屏蔽", value.danmakuWeight.toFloat(), 0f..11f, 11, value.danmakuWeight.toString()) {
                change(value.copy(danmakuWeight = it.roundToInt()))
            }
        }
        Text("按类型屏蔽")
        OptionRow {
            for ((type, label) in blockTypes) {
                val selected = type in value.danmakuBlockTypes
                Option(label, selected, feedbackEnabled) {
                    val types = if (selected) value.danmakuBlockTypes - type else value.danmakuBlockTypes + type
                    change(value.copy(danmakuBlockTypes = types))
                }
            }
        }
        Text("其他")
        OptionRow {
            Option("海量弹幕", value.danmakuMassive, feedbackEnabled) {
                change(value.copy(danmakuMassive = !value.danmakuMassive))
            }
            Option("固定转滚动", value.danmakuStaticToScroll, feedbackEnabled) {
                change(value.copy(danmakuStaticToScroll = !value.danmakuStaticToScroll))
            }
            Option("滚动弹幕固定速度", value.danmakuFixedVelocity, feedbackEnabled) {
                change(value.copy(danmakuFixedVelocity = !value.danmakuFixedVelocity))
            }
        }
        OptionSlider("显示区域", value.danmakuArea, 0.1f..1f, 9, percent(value.danmakuArea), 0.5f, "50.0%") {
            change(value.copy(danmakuArea = (it * 10).roundToInt() / 10f))
        }
        OptionSlider("不透明度", value.danmakuOpacity, 0f..1f, 100, percent(value.danmakuOpacity), 1f, "100.0%") {
            change(value.copy(danmakuOpacity = (it * 100).roundToInt() / 100f))
        }
        OptionSlider("字体粗细", value.danmakuFontWeight.toFloat(), 0f..8f, 8,
            (value.danmakuFontWeight + 1).toString(), 5f, "6", "（可能无法精确调节）") {
            change(value.copy(danmakuFontWeight = it.roundToInt()))
        }
        OptionSlider("描边粗细", value.danmakuStrokeWidth, 0f..5f, 10, value.danmakuStrokeWidth.toString(), 1.5f) {
            change(value.copy(danmakuStrokeWidth = (it * 2).roundToInt() / 2f))
        }
        OptionSlider("字体大小", value.danmakuFontScale, 0.5f..2.5f, 200, percent(value.danmakuFontScale), 1f, "100.0%") {
            change(value.copy(danmakuFontScale = (it * 100).roundToInt() / 100f))
        }
        OptionSlider("全屏字体大小", value.danmakuFullscreenFontScale, 0.5f..2.5f, 200,
            percent(value.danmakuFullscreenFontScale), 1.2f, "120.0%") {
            change(value.copy(danmakuFullscreenFontScale = (it * 100).roundToInt() / 100f))
        }
        val duration = value.danmakuDurationMs / 1000f
        OptionSlider("滚动弹幕时长", duration, 1f..50f, 49, duration.toString(), 7f, suffix = " 秒") {
            change(value.copy(danmakuDurationMs = it.roundToInt() * 1000L))
        }
        val staticDuration = value.danmakuStaticDurationMs / 1000f
        OptionSlider("静态弹幕时长", staticDuration, 1f..50f, 49, staticDuration.toString(), 4f, suffix = " 秒") {
            change(value.copy(danmakuStaticDurationMs = it.roundToInt() * 1000L))
        }
        OptionSlider("弹幕行高", value.danmakuLineHeight, 1f..3f, 0, value.danmakuLineHeight.toString(), 1.6f) {
            change(value.copy(danmakuLineHeight = (it * 10).roundToInt() / 10f))
        }
    }
}

private fun percent(value: Float) = String.format(Locale.ROOT, "%.1f%%", value * 100)

@Composable
private fun OptionRow(content: @Composable RowScope.() -> Unit) {
    Row(Modifier.horizontalScroll(rememberScrollState()).padding(vertical = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp), content = content)
}

@Composable
private fun Option(label: String, selected: Boolean, feedbackEnabled: Boolean, change: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val view = LocalView.current
    Surface(
        selected = selected,
        onClick = {
            if (feedbackEnabled) view.performHapticFeedback(android.view.HapticFeedbackConstants.VIRTUAL_KEY)
            change()
        },
        shape = CircleShape,
        color = if (selected) colors.secondaryContainer else Color.Transparent,
        contentColor = if (selected) colors.onSecondaryContainer else colors.outline,
        border = BorderStroke(1.dp, if (selected) Color.Transparent else colors.secondaryContainer),
    ) {
        Text(label, Modifier.padding(13.dp, 5.5.dp, 13.dp, 4.5.dp), fontSize = 13.sp)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun OptionSlider(
    title: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    divisions: Int,
    label: String,
    default: Float? = null,
    defaultLabel: String = default.toString(),
    suffix: String = "",
    change: (Float) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    if (default != null) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("$title $label$suffix", Modifier.weight(1f))
            IconButton({ change(default) }, Modifier.size(24.dp)) {
                Icon(Icons.Default.Refresh, "默认值: $defaultLabel", tint = colors.outline)
            }
        }
    }
    val source = remember { MutableInteractionSource() }
    val dragging by source.collectIsDraggedAsState()
    val current = value.coerceIn(range)
    val steps = (divisions - 1).coerceAtLeast(0)
    val sliderState = remember(range, steps) { SliderState(value = current, steps = steps, valueRange = range) }
    SideEffect { sliderState.value = current }
    Slider(
        state = sliderState,
        onValueChange = change,
        modifier = Modifier.fillMaxWidth().padding(vertical = 16.dp).height(12.dp)
            .semantics { contentDescription = title },
        interactionSource = source,
        thumb = {
            Box(Modifier.size(12.dp).background(colors.primary, CircleShape), contentAlignment = Alignment.Center) {
                if (dragging) Text(label, Modifier.wrapContentSize(unbounded = true).offset(y = (-28).dp)
                    .background(colors.inverseSurface, CircleShape).padding(horizontal = 8.dp, vertical = 3.dp),
                    color = colors.inverseOnSurface, fontSize = 12.sp)
            }
        },
        track = {
            val progress = (current - range.start) / (range.endInclusive - range.start)
            Box(Modifier.fillMaxWidth().height(3.dp).background(colors.inverseOnSurface, CircleShape)) {
                Box(Modifier.fillMaxWidth(progress).fillMaxHeight().background(colors.primary, CircleShape))
            }
        },
    )
}
