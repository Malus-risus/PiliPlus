package com.example.piliplus.feature.tools

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp

@Composable
fun ToolsScreen(
    route: String,
    args: Map<String, String>,
    navigate: (String, Map<String, String>) -> Unit,
    cookieHeader: (String) -> String? = { null },
    webViewCookies: (() -> List<String>)? = null,
    wbiQuery: (suspend (Map<String, String>) -> Map<String, String>)? = null,
) {
    val context = LocalContext.current
    val logs: ToolLogsViewModel = viewModel(factory = ToolLogsViewModel.factory(context))
    when (route.substringBefore('?')) {
        "/webview" -> BrowserScreen(args, navigate, webViewCookies)
        "/dlna" -> DlnaScreen(args)
        "/sponsorBlock" -> SponsorBlockScreen(args, navigate)
        "/danmakuBlock", "/liveDmBlockPage" -> DanmakuRulesScreen(cookieHeader, route == "/liveDmBlockPage", args, wbiQuery)
        "/logs" -> LogsScreen(logs)
        else -> ToolsHomeScreen(navigate)
    }
}

@Composable
private fun ToolsHomeScreen(navigate: (String, Map<String, String>) -> Unit) {
    var link by rememberSaveable { mutableStateOf("") }
    var message by remember { mutableStateOf("") }
    LazyColumn(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item { Text("工具", style = MaterialTheme.typography.headlineSmall) }
        item { OutlinedTextField(link, { link = it }, label = { Text("视频链接、BV 或 AV 号") }, modifier = Modifier.fillMaxWidth()) }
        item { Button(onClick = {
            val target = DeepLinkParser.parseSharedText(link)
            if (target != null) navigate(target.route, target.arguments) else message = "未识别 Bilibili 链接"
        }) { Text("打开链接") } }
        if (message.isNotBlank()) item { ToolMessage(message) }
        items(listOf("浏览网页" to "/webview", "投屏" to "/dlna", "SponsorBlock" to "/sponsorBlock", "弹幕屏蔽" to "/danmakuBlock", "直播弹幕屏蔽" to "/liveDmBlockPage", "日志" to "/logs")) { (title, route) ->
            Card(onClick = { navigate(route, emptyMap()) }, modifier = Modifier.fillMaxWidth()) { Text(title, Modifier.padding(20.dp)) }
        }
    }
}

@Composable
internal fun ToolMessage(message: String, error: Boolean = false) {
    if (message.isNotBlank()) Text(message, color = if (error) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(vertical = 8.dp))
}

@Composable
private fun LogsScreen(model: ToolLogsViewModel) {
    val context = LocalContext.current
    val state by model.state.collectAsStateWithLifecycle()
    LazyColumn(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item { Text("日志", style = MaterialTheme.typography.headlineSmall) }
        item { OutlinedTextField(state.query, model::setQuery, label = { Text("筛选日志") }, modifier = Modifier.fillMaxWidth()) }
        item {
            Row {
                TextButton(onClick = { (context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("PiliPlus 日志", model.exportText())) }) { Text("复制") }
                TextButton(onClick = { context.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).apply { type = "text/plain"; putExtra(Intent.EXTRA_TEXT, model.exportText()) }, "分享日志")) }) { Text("分享") }
                TextButton(onClick = model::clear) { Text("清空") }
            }
        }
        if (state.entries.isEmpty()) item { ToolMessage("暂无日志。网络和投屏操作将记录运行结果。") }
        items(state.filteredEntries) { entry ->
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(12.dp)) {
                    Text("${java.time.Instant.ofEpochMilli(entry.timestamp)} · ${entry.component}", style = MaterialTheme.typography.labelSmall)
                    Text(entry.message, style = MaterialTheme.typography.bodySmall)
                }
            }
        }
    }
}

@Composable
private fun DanmakuRulesScreen(cookieHeader: (String) -> String?, live: Boolean, args: Map<String, String>, wbiQuery: (suspend (Map<String, String>) -> Map<String, String>)?) {
    val context = LocalContext.current
    val model: DanmakuRulesViewModel = viewModel(
        key = if (live) "live-danmaku-rules" else "video-danmaku-rules",
        factory = DanmakuRulesViewModel.factory(context, live, args, cookieHeader, wbiQuery),
    )
    val state by model.state.collectAsStateWithLifecycle()
    LazyColumn(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item { Text(if (live) "直播弹幕屏蔽" else "弹幕屏蔽", style = MaterialTheme.typography.headlineSmall) }
        if (live) item { OutlinedTextField(state.roomId, model::setRoomId, label = { Text("直播间 ID") }, enabled = !state.busy, modifier = Modifier.fillMaxWidth()) }
        item { Row { DanmakuRuleType.entries.filter { !live || it != DanmakuRuleType.REGEX }.forEach { item -> TextButton(enabled = !state.busy, onClick = { model.selectType(item) }) { Text((if (item == state.type) "✓ " else "") + if (live && item == DanmakuRuleType.USER) "用户 UID" else item.label) } } } }
        item { OutlinedTextField(state.value, model::setValue, label = { Text(if (live && state.type == DanmakuRuleType.USER) "用户 UID" else state.type.label) }, enabled = !state.busy, modifier = Modifier.fillMaxWidth()) }
        item {
            Row {
                Button(enabled = !state.busy && state.value.isNotBlank(), onClick = model::addLocal) { Text("本地添加") }
                TextButton(enabled = !state.busy && state.value.isNotBlank(), onClick = model::addCloud) { Text("云端添加") }
                TextButton(enabled = !state.busy, onClick = model::synchronize) { Text("同步") }
            }
        }
        item { ToolMessage(state.message, error = state.isError) }
        item { OutlinedTextField(state.sample, model::setSample, label = { Text("测试弹幕文本") }, modifier = Modifier.fillMaxWidth()) }
        if (state.sample.isNotBlank()) item { Text(if (state.sampleBlocked) "测试结果：屏蔽" else "测试结果：通过") }
        if (state.rules.isEmpty()) item { ToolMessage("暂无屏蔽规则") }
        items(state.rules, key = { it.id }) { rule ->
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(12.dp)) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("${rule.type.label}${if (rule.cloud) " · 云端" else " · 本地"}")
                        Switch(rule.enabled, { model.setEnabled(rule.id, it) }, enabled = !state.busy)
                    }
                    Text(rule.value)
                    TextButton(enabled = !state.busy, onClick = { model.remove(rule) }) { Text("删除") }
                }
            }
        }
    }
}
