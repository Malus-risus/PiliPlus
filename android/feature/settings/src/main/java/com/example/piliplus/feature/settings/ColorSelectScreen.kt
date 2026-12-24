package com.example.piliplus.feature.settings

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.FlashlightOn
import androidx.compose.material.icons.outlined.Palette
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.ColorLens
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.piliplus.core.data.AppPreferences
import com.example.piliplus.core.designsystem.PiliPlusTheme
import com.example.piliplus.core.designsystem.colorThemeTypes
import com.example.piliplus.core.designsystem.piliSeedColorScheme
import com.example.piliplus.core.designsystem.resolveCustomColor
import kotlinx.serialization.json.JsonPrimitive

internal val paletteLabels = listOf(
    "默认绿", "粉红色", "红色", "橙色", "琥珀色", "黄色", "酸橙色", "浅绿色", "绿色", "青色",
    "蓝绿色", "浅蓝色", "蓝色", "靛蓝色", "紫色", "深紫色", "蓝灰色", "棕色", "灰色",
)

internal val schemeLabels = listOf(
    "Tonal spot", "Fidelity", "Monochrome", "Neutral", "Vibrant", "Expressive", "Content", "Rainbow",
    "Fruit salad", "Material-3", "Material-3 legacy", "Soft", "Vivid", "Vivid surfaces", "High contrast",
    "Ultra contrast", "Jolly", "Vivid background", "One hue", "Candy pop", "Chroma",
)

internal val AppPreferences.paletteVariant: Int
    get() = int("schemeVariant", 10).takeIf { it in schemeLabels.indices } ?: 10

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ColorSelectScreen(
    preferences: AppPreferences,
    model: SettingsViewModel,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var modeDialog by rememberSaveable { mutableStateOf(false) }
    var picker by rememberSaveable { mutableStateOf(false) }
    var expanded by remember { mutableStateOf(false) }
    var rowHeight by remember { mutableIntStateOf(0) }
    val modes = settingChoices("themeMode")
    val mode = modes[preferences.themeMode.ordinal]
    val variant = preferences.paletteVariant
    val dynamic = preferences.dynamicColor
    val seed = resolveCustomColor(preferences.customColor)
    val colors = MaterialTheme.colorScheme
    val density = LocalDensity.current
    Scaffold(modifier = modifier, topBar = { SettingsAppBar("选择应用主题", onBack) }) { padding ->
        Column(Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState())) {
            ListItem(
                leadingContent = { Icon(Icons.Outlined.FlashlightOn, null) },
                headlineContent = { Text("主题模式", style = MaterialTheme.typography.titleMedium) },
                supportingContent = {
                    Text("当前模式：${mode.label}", style = MaterialTheme.typography.labelMedium, color = colors.outline)
                },
                modifier = Modifier.clickable { modeDialog = true },
            )
            Box {
                val disabled = colors.onSurface.copy(alpha = 0.38f)
                ListItem(
                    leadingContent = { Icon(Icons.Outlined.Palette, null, tint = if (dynamic) disabled else colors.onSurfaceVariant) },
                    headlineContent = {
                        Text("调色板风格", style = MaterialTheme.typography.titleMedium,
                            color = if (dynamic) disabled else colors.onSurface)
                    },
                    supportingContent = {
                        Text(schemeLabels[variant], style = MaterialTheme.typography.labelMedium,
                            color = if (dynamic) disabled else colors.secondary)
                    },
                    modifier = Modifier.onSizeChanged { rowHeight = it.height }.clickable(enabled = !dynamic) { expanded = true },
                )
                DropdownMenu(
                    expanded = expanded && !dynamic,
                    onDismissRequest = { expanded = false },
                    offset = DpOffset(56.dp, 5.dp - with(density) { rowHeight.toDp() }),
                    containerColor = PiliPlusTheme.surfaces.popupMenuColor,
                    scrollState = rememberScrollState(with(density) { ((variant - 2).coerceAtLeast(0) * 48).dp.roundToPx() }),
                ) {
                    schemeLabels.forEachIndexed { index, label ->
                        DropdownMenuItem(
                            text = { Text(label) },
                            onClick = {
                                expanded = false
                                if (index != variant) model.theme("schemeVariant", index)
                            },
                            modifier = if (variant == index) Modifier.background(colors.surfaceContainerHighest) else Modifier,
                        )
                    }
                }
            }
            ListItem(
                leadingContent = { Checkbox(checked = dynamic, onCheckedChange = null, modifier = Modifier.size(24.dp)) },
                headlineContent = { Text("动态取色") },
                modifier = Modifier.toggleable(dynamic, role = Role.Checkbox, onValueChange = model::dynamicColor),
            )
            Box(Modifier.padding(12.dp)) {
                androidx.compose.animation.AnimatedVisibility(
                    visible = !dynamic,
                    enter = expandVertically(tween(200), expandFrom = Alignment.Top),
                    exit = shrinkVertically(tween(200), shrinkTowards = Alignment.Top),
                ) {
                    FlowRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(22.dp, Alignment.CenterHorizontally),
                        verticalArrangement = Arrangement.spacedBy(18.dp),
                    ) {
                        for (index in -1..paletteLabels.lastIndex) {
                            val custom = index == -1
                            val current = if (custom) preferences.customColor > colorThemeTypes.size else preferences.customColor == index.toLong()
                            Column(
                                modifier = Modifier.semantics { selected = current }.clickable {
                                    if (custom) picker = true else model.theme("customColor", index)
                                },
                                horizontalAlignment = Alignment.CenterHorizontally,
                            ) {
                                ThemePalette(if (custom) seed else colorThemeTypes[index], variant, current)
                                Spacer(Modifier.height(3.dp))
                                Text(if (custom) "自定义" else paletteLabels[index], fontSize = 12.sp,
                                    color = when {
                                        current -> colors.onSurface
                                        custom -> colors.onSurfaceVariant
                                        else -> colors.outline
                                    })
                            }
                        }
                    }
                }
            }
            ThemePreview()
        }
    }
    if (modeDialog) {
        SettingsRadioDialog("主题模式", modes, mode.value, { modeDialog = false }) {
            modeDialog = false
            model.theme("themeMode", (it as JsonPrimitive).content.toInt())
        }
    }
    if (picker) {
        SlideColorPicker(seed.toArgb(), onDismiss = { picker = false }) {
            picker = false
            model.theme("customColor", it)
        }
    }
}

@Composable
internal fun ThemeTrailing(preferences: AppPreferences) {
    if (preferences.dynamicColor) {
        Icon(Icons.Rounded.ColorLens, null, tint = MaterialTheme.colorScheme.primary)
    } else {
        ThemePalette(resolveCustomColor(preferences.customColor), preferences.paletteVariant, compact = true)
    }
}

@Composable
private fun ThemePalette(seed: Color, variant: Int, checked: Boolean = false, compact: Boolean = false) {
    val dark = MaterialTheme.colorScheme.surface.luminance() < 0.5f
    val scheme = remember(seed, variant, dark) { piliSeedColorScheme(seed, dark, variant) }
    val size = if (compact) Modifier.size(20.dp)
        else Modifier.size(50.dp).background(scheme.inverseOnSurface, RoundedCornerShape(10.dp)).padding(6.dp)
    Box(size, contentAlignment = Alignment.Center) {
        Column(Modifier.fillMaxSize().clip(CircleShape)) {
            Spacer(Modifier.fillMaxWidth().weight(1f).background(scheme.primary))
            Row(Modifier.fillMaxWidth().weight(1f)) {
                Spacer(Modifier.weight(1f).fillMaxSize().background(scheme.tertiary))
                Spacer(Modifier.weight(1f).fillMaxSize().background(scheme.primaryContainer))
            }
        }
        if (checked) {
            Box(Modifier.size(23.dp).background(scheme.surfaceContainer, CircleShape), contentAlignment = Alignment.Center) {
                Icon(Icons.Rounded.Check, null, Modifier.size(12.dp), tint = scheme.primary)
            }
        }
    }
}

