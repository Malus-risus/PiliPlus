package com.example.piliplus.feature.player

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.example.piliplus.core.designsystem.AlertDialog

@Composable
internal fun DanmakuSettingsDialog(
    preferences: PlayerPreferences,
    onDismiss: () -> Unit,
    onSave: (original: PlayerPreferences, value: PlayerPreferences) -> Unit,
    live: Boolean = false,
) {
    val original = remember { preferences }
    var draft by remember { mutableStateOf(original) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("弹幕设置") },
        text = {
            Column(Modifier.heightIn(max = 480.dp).verticalScroll(rememberScrollState())) {
                if (!live) {
                    Text("智能云屏蔽 ${draft.danmakuWeight} 级")
                    Slider(draft.danmakuWeight.toFloat().coerceIn(0f, 11f), { draft = draft.copy(danmakuWeight = it.toInt()) }, valueRange = 0f..11f, steps = 10)
                }
                Text("字体粗细 ${draft.danmakuFontWeight + 1}（可能无法精确调节）")
                Slider(draft.danmakuFontWeight.toFloat().coerceIn(0f, 8f), { draft = draft.copy(danmakuFontWeight = it.toInt()) }, valueRange = 0f..8f, steps = 7)
                Text("不透明度")
                Slider(draft.danmakuOpacity, { draft = draft.copy(danmakuOpacity = it) })
                Text("显示区域")
                Slider(draft.danmakuArea, { draft = draft.copy(danmakuArea = it) })
                Text("字体大小")
                Slider(draft.danmakuFontScale.coerceIn(0.5f, 2.5f), { draft = draft.copy(danmakuFontScale = it) }, valueRange = 0.5f..2.5f)
                Text("全屏字体大小")
                Slider(draft.danmakuFullscreenFontScale.coerceIn(0.5f, 2.5f), { draft = draft.copy(danmakuFullscreenFontScale = it) }, valueRange = 0.5f..2.5f)
                Text("滚动弹幕时长")
                Slider((draft.danmakuDurationMs / 1000f).coerceIn(1f, 20f), { draft = draft.copy(danmakuDurationMs = (it * 1000).toLong()) }, valueRange = 1f..20f)
                Text("固定弹幕时长")
                Slider((draft.danmakuStaticDurationMs / 1000f).coerceIn(1f, 20f), { draft = draft.copy(danmakuStaticDurationMs = (it * 1000).toLong()) }, valueRange = 1f..20f)
                Text("弹幕行高")
                Slider(draft.danmakuLineHeight.coerceIn(1f, 3f), { draft = draft.copy(danmakuLineHeight = it) }, valueRange = 1f..3f)
                Text("描边宽度")
                Slider(draft.danmakuStrokeWidth.coerceIn(0f, 4f), { draft = draft.copy(danmakuStrokeWidth = it) }, valueRange = 0f..4f)
                listOf(2 to "屏蔽滚动弹幕", 4 to "屏蔽底部弹幕", 5 to "屏蔽顶部弹幕", 6 to "屏蔽彩色弹幕", 7 to "屏蔽特殊弹幕").forEach { (type, label) ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(type in draft.danmakuBlockTypes, { checked ->
                            draft = draft.copy(danmakuBlockTypes = if (checked) draft.danmakuBlockTypes + type else draft.danmakuBlockTypes - type)
                        })
                        Text(label)
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(draft.danmakuStaticToScroll, { draft = draft.copy(danmakuStaticToScroll = it) })
                    Text("固定弹幕转为滚动弹幕")
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(draft.danmakuFixedVelocity, { draft = draft.copy(danmakuFixedVelocity = it) })
                    Text("滚动弹幕固定速度")
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(draft.danmakuMassive, { draft = draft.copy(danmakuMassive = it) })
                    Text("海量弹幕模式")
                }
            }
        },
        confirmButton = { TextButton(onClick = { onSave(original, draft); onDismiss() }) { Text("确定") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}
