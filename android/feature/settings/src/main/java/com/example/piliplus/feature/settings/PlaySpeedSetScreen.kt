package com.example.piliplus.feature.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.sharp.Speed
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.piliplus.core.designsystem.AlertDialog
import com.example.piliplus.core.designsystem.PiliPlusTheme
import kotlinx.serialization.json.JsonPrimitive

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun PlaySpeedSetScreen(
    state: PlaySpeedState,
    model: SettingsViewModel,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var adding by rememberSaveable { mutableStateOf(false) }
    var selected by rememberSaveable { mutableStateOf<Double?>(null) }
    val outline = MaterialTheme.colorScheme.outline
    Scaffold(
        modifier = modifier,
        topBar = {
            SettingsAppBar("倍速设置", onBack) {
                TextButton(onClick = { model.changeSpeed(PlaySpeedState.reset) }) { Text("重置") }
                Spacer(Modifier.width(16.dp))
            }
        },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState())) {
            Text("点击下方按钮设置默认（长按）倍速", Modifier.padding(start = 14.dp, end = 14.dp, top = 6.dp),
                color = outline, style = MaterialTheme.typography.bodyMedium)
            ListItem(headlineContent = { Text("默认倍速") }, supportingContent = { Text(state.normal.toString()) })
            ListItem(
                headlineContent = { Text("动态长按倍速", style = MaterialTheme.typography.titleMedium) },
                supportingContent = {
                    Text("根据默认倍速长按时自动双倍", style = MaterialTheme.typography.labelMedium, color = outline)
                },
                trailingContent = {
                    Switch(checked = state.automatic, onCheckedChange = null,
                        modifier = Modifier.graphicsLayer {
                            scaleX = 0.8f
                            scaleY = 0.8f
                            transformOrigin = TransformOrigin(1f, 0.5f)
                        })
                },
                modifier = Modifier.toggleable(state.automatic, role = Role.Switch) {
                    model.changeSpeed(SpeedChange("enableAutoLongPressSpeed", JsonPrimitive(it)))
                },
            )
            if (!state.automatic) {
                ListItem(headlineContent = { Text("默认长按倍速") }, supportingContent = { Text(state.longPress.toString()) })
            }
            Row(Modifier.padding(14.dp, 20.dp, 14.dp, 10.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("倍速列表", style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.width(12.dp))
                TextButton(onClick = { adding = true }) { Text("添加") }
            }
            FlowRow(
                modifier = Modifier.fillMaxWidth().padding(start = 18.dp, end = 18.dp, bottom = 30.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                state.speeds.forEach { speed ->
                    FilledTonalButton(onClick = { selected = speed }) { Text(speed.toString()) }
                }
            }
        }
    }
    if (adding) {
        var input by rememberSaveable { mutableStateOf("") }
        val focus = remember { FocusRequester() }
        AlertDialog(
            onDismissRequest = { adding = false },
            title = { Text("添加倍速") },
            text = {
                OutlinedTextField(
                    value = input,
                    onValueChange = { input = it.filter { char -> char in '0'..'9' || char == '.' } },
                    modifier = Modifier.padding(top = 12.dp).focusRequester(focus),
                    label = { Text("自定义倍速") },
                    singleLine = true,
                    shape = RoundedCornerShape(6.dp),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                )
                LaunchedEffect(Unit) { focus.requestFocus() }
            },
            dismissButton = { TextButton(onClick = { adding = false }) { Text("取消", color = outline) } },
            confirmButton = {
                TextButton(onClick = {
                    try {
                        model.changeSpeed(state.add(input)) { adding = false }
                    } catch (error: IllegalArgumentException) {
                        model.showMessage(error.message.orEmpty())
                    }
                }) { Text("确认") }
            },
        )
    }
    selected?.takeIf { it in state.speeds }?.let { speed ->
        val config = LocalConfiguration.current
        ModalBottomSheet(
            onDismissRequest = { selected = null },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            sheetMaxWidth = minOf(640, config.screenWidthDp, config.screenHeightDp).dp,
            dragHandle = null,
            shape = RoundedCornerShape(topStart = 18.dp, topEnd = 18.dp),
            containerColor = PiliPlusTheme.surfaces.bottomSheetBackgroundColor,
        ) {
            Column(Modifier.verticalScroll(rememberScrollState()).padding(top = 10.dp, bottom = 25.dp)) {
                listOf("设置为默认倍速", "设置为默认长按倍速", "删除该项").forEachIndexed { index, title ->
                    val enabled = index != 1 || !state.automatic
                    val tint = MaterialTheme.colorScheme.onSurface.copy(alpha = if (enabled) 1f else 0.38f)
                    ListItem(
                        headlineContent = { Text(title, fontSize = 14.sp, color = tint) },
                        leadingContent = {
                            Icon(when (index) {
                                0 -> Icons.Filled.Speed
                                1 -> Icons.Sharp.Speed
                                else -> Icons.Outlined.Delete
                            }, null, Modifier.size(21.dp), tint = tint)
                        },
                        modifier = Modifier.clickable(enabled = enabled) {
                            selected = null
                            try {
                                model.changeSpeed(if (index == 2) state.delete(speed) else state.setDefault(speed, index == 1))
                            } catch (error: IllegalArgumentException) {
                                model.showMessage(error.message.orEmpty())
                            }
                        },
                    )
                }
            }
        }
    }
}


