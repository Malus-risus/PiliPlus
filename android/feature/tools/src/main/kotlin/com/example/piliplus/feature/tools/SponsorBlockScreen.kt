package com.example.piliplus.feature.tools

import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.piliplus.core.designsystem.AlertDialog
import kotlin.math.roundToInt

@Suppress("UNUSED_PARAMETER")
@Composable
internal fun SponsorBlockScreen(args: Map<String, String>, navigate: (String, Map<String, String>) -> Unit) {
    val context = LocalContext.current
    val factory = remember(context, args) { SponsorBlockViewModel.Factory(context, args) }
    val model: SponsorBlockViewModel = viewModel(
        key = "SponsorBlock:" + args.toSortedMap().toString(),
        factory = factory,
    )
    val state by model.state.collectAsStateWithLifecycle()
    var editor by rememberSaveable { mutableStateOf<String?>(null) }
    var colorIndex by rememberSaveable { mutableStateOf<Int?>(null) }
    val enabled = state.ready && state.storageError == null
    LaunchedEffect(state.message) {
        if (state.message.isNotEmpty()) Toast.makeText(context, state.message, Toast.LENGTH_SHORT).show()
    }
    LazyColumn(Modifier.fillMaxSize()) {
        if (state.storageError != null) item { ToolMessage(state.storageError.orEmpty(), error = true) }
        item { SponsorDivider(section = true) }
        item {
            SponsorSettingRow("服务器状态", enabled = enabled, onClick = model::checkServer, trailing = {
                Text(
                    when (state.serverStatus) { true -> "正常"; false -> "错误"; null -> "——" },
                    fontSize = 13.sp,
                    color = when (state.serverStatus) {
                        true -> MaterialTheme.colorScheme.primary
                        false -> MaterialTheme.colorScheme.error
                        null -> MaterialTheme.colorScheme.onSurfaceVariant
                    },
                )
            })
        }
        item { SponsorDivider(section = true) }
        item {
            SponsorSettingRow("最短片段时长", "忽略短于此时长的片段", enabled, { editor = "limit" }) {
                Text("${state.config.limitSeconds}s", fontSize = 13.sp)
            }
        }
        item { SponsorDivider() }
        item {
            SponsorSettingRow("显示跳过Toast", enabled = enabled, onClick = { model.setToast(!state.config.toast) }) {
                Switch(state.config.toast, model::setToast, enabled = enabled)
            }
        }
        item { SponsorDivider() }
        item {
            SponsorSettingRow(
                "跳过次数统计跟踪",
                "此功能追踪您跳过了哪些片段，让用户知道他们提交的片段帮助了多少人。同时点赞会作为依据，确保垃圾信息不会污染数据库。在您每次跳过片段时，我们都会向服务器发送一条消息。希望大家开启此项设置，以便得到更准确的统计数据。:)",
                enabled, { model.setTrack(!state.config.track) },
            ) { Switch(state.config.track, model::setTrack, enabled = enabled) }
        }
        item { SponsorDivider() }
        item {
            SponsorSettingRow(
                "您的信息", state.userInfo.takeUnless { state.userInfoLoading },
                enabled, model::loadUserStats, supportingError = state.userInfoError,
            )
        }
        item { SponsorDivider(section = true) }
        itemsIndexed(sponsorCategories, key = { _, category -> category.key }) { index, category ->
            val mode = state.config.skipTypes[index]
            var menu by remember { mutableStateOf(false) }
            Column(
                Modifier.fillMaxWidth()
                    .clickable(enabled = enabled && mode != SponsorSkipType.DISABLE) { colorIndex = index }
                    .padding(horizontal = 16.dp, vertical = 8.dp),
            ) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Row(Modifier.weight(1f).alpha(if (mode == SponsorSkipType.DISABLE) 0.38f else 1f), verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(10.dp).background(Color(state.config.colors[index]), CircleShape))
                        Text(" ${category.title}", fontSize = 14.sp)
                    }
                    Box {
                        TextButton(onClick = { menu = true }, enabled = enabled) { Text("${mode.label} ↕", fontSize = 14.sp) }
                        DropdownMenu(menu, onDismissRequest = { menu = false }) {
                            SponsorSkipType.entries.forEach { type ->
                                DropdownMenuItem(
                                    text = { Text(type.label) },
                                    onClick = { menu = false; model.setSkipType(index, type) },
                                )
                            }
                        }
                    }
                }
                Text(category.description, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.alpha(if (mode == SponsorSkipType.DISABLE) 0.38f else 1f))
            }
            if (index != sponsorCategories.lastIndex) SponsorDivider()
        }
        item { SponsorDivider(section = true) }
        item { SponsorSettingRow("用户ID", state.userId, enabled, { editor = "user" }) }
        item { SponsorDivider() }
        item { SponsorSettingRow("服务器地址", state.server, enabled, { editor = "server" }) }
        item { SponsorDivider(section = true) }
        item {
            SponsorSettingRow("关于空降助手", SPONSOR_ABOUT, onClick = {
                runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(SPONSOR_ABOUT))) }
                    .onFailure { Toast.makeText(context, "Could not launch $SPONSOR_ABOUT", Toast.LENGTH_SHORT).show() }
            })
        }
        item { SponsorDivider(section = true); Box(Modifier.height(55.dp)) }
    }
    editor?.let { field ->
        var value by rememberSaveable(field) {
            mutableStateOf(when (field) { "limit" -> state.config.limitSeconds.toString(); "user" -> state.userId; else -> state.server })
        }
        var validation by rememberSaveable(field) { mutableStateOf<String?>(null) }
        val title = when (field) { "limit" -> "最短片段时长"; "user" -> "用户ID"; else -> "服务器地址" }
        AlertDialog(
            onDismissRequest = { editor = null },
            title = { Text(title) },
            text = {
                OutlinedTextField(
                    value, { next ->
                        value = when (field) {
                            "user" -> next.filter { it in 'a'..'z' || it in 'A'..'Z' || it in '0'..'9' }
                            "limit" -> next.filter { it in '0'..'9' || it == '.' }.let { filtered ->
                                val dot = filtered.indexOf('.')
                                if (dot < 0) filtered else filtered.take(dot + 1) + filtered.drop(dot + 1).replace(".", "")
                            }
                            else -> next
                        }
                        validation = null
                    },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = field != "user", maxLines = if (field == "user") 4 else 1,
                    isError = validation != null,
                    supportingText = validation?.let { message -> { Text(message) } },
                    suffix = if (field == "limit") { { Text("s") } } else null,
                    keyboardOptions = KeyboardOptions(keyboardType = when (field) {
                        "limit" -> KeyboardType.Decimal; "server" -> KeyboardType.Uri; else -> KeyboardType.Text
                    }),
                )
            },
            dismissButton = {
                Row {
                    if (field != "limit") TextButton(onClick = {
                        if (field == "user") model.randomizeUserId() else model.resetServer()
                        editor = null
                    }) { Text(if (field == "user") "随机" else "重置") }
                    TextButton(onClick = { editor = null }) { Text("取消") }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    when (field) {
                        "limit" -> sponsorLimit(value)?.let { model.setLimit(it); editor = null }
                            ?: run { validation = "请输入有效的秒数" }
                        "user" -> if (validSponsorUserId(value)) { model.updateUserId(value); editor = null }
                            else validation = "用户ID要求至少为30个字符长度的纯字符串"
                        else -> { model.updateServer(value); editor = null }
                    }
                }) { Text("确定") }
            },
        )
    }
    colorIndex?.let { index ->
        SponsorColorDialog(sponsorCategories[index], state.config.colors[index], { colorIndex = null }) {
            model.setColor(index, it)
            colorIndex = null
        }
    }
}

private const val SPONSOR_ABOUT = "https://github.com/BilibiliSponsorBlock/plugin"

@Composable
private fun SponsorSettingRow(
    title: String,
    subtitle: String? = null,
    enabled: Boolean = true,
    onClick: () -> Unit,
    supportingError: Boolean = false,
    trailing: (@Composable () -> Unit)? = null,
) {
    ListItem(
        headlineContent = { Text(title, fontSize = 15.sp) },
        supportingContent = subtitle?.let { value ->
            { Text(value, fontSize = 13.sp, color = if (supportingError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant) }
        },
        trailingContent = trailing,
        modifier = Modifier.clickable(enabled = enabled, onClick = onClick),
    )
}

@Composable
private fun SponsorDivider(section: Boolean = false) {
    HorizontalDivider(thickness = if (section) 16.dp else 1.dp, color = MaterialTheme.colorScheme.outline.copy(alpha = 0.1f))
}

@Composable
private fun SponsorColorDialog(category: SponsorCategory, color: Long, dismiss: () -> Unit, confirm: (Long?) -> Unit) {
    var rgb by rememberSaveable(category.key) { mutableStateOf(color and 0xffffff) }
    var hex by rememberSaveable(category.key) { mutableStateOf(rgb.toString(16).uppercase().padStart(6, '0')) }
    AlertDialog(
        onDismissRequest = dismiss,
        title = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Color Picker ", fontSize = 15.sp)
                Box(Modifier.size(10.dp).background(Color(color), CircleShape))
                Text(" ${category.title}", fontSize = 13.sp)
            }
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Box(Modifier.fillMaxWidth().height(100.dp).background(Color(rgb or 0xff000000)))
                OutlinedTextField(hex, { text ->
                    hex = text.filter { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }.take(6).uppercase()
                    if (hex.length == 6) rgb = hex.toLong(16)
                }, prefix = { Text("#") }, singleLine = true)
                listOf("R" to 16, "G" to 8, "B" to 0).forEach { (label, shift) ->
                    val channel = ((rgb shr shift) and 0xff).toInt()
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(label)
                        Slider(
                            channel.toFloat(), { value ->
                                rgb = (rgb and (0xffL shl shift).inv()) or (value.roundToInt().toLong() shl shift)
                                hex = rgb.toString(16).uppercase().padStart(6, '0')
                            },
                            valueRange = 0f..255f, steps = 254, modifier = Modifier.weight(1f),
                        )
                        Text(channel.toString(), fontSize = 13.sp)
                    }
                }
            }
        },
        dismissButton = { Row {
            TextButton(onClick = { confirm(null) }) { Text("重置") }
            TextButton(onClick = dismiss) { Text("取消") }
        } },
        confirmButton = { TextButton(onClick = { confirm(rgb or 0xff000000) }) { Text("确定") } },
    )
}
