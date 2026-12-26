package com.example.piliplus.feature.tools

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

@Composable
internal fun LogsScreen(model: ToolLogsViewModel, onBack: (() -> Unit)?) {
    val context = LocalContext.current
    val state by model.state.collectAsStateWithLifecycle()
    val snack = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    var menu by remember { mutableStateOf(false) }
    fun notice(message: String) {
        scope.launch { withTimeoutOrNull(1_000) { snack.showSnackbar(message) } }
    }
    fun copy(text: String, message: String) {
        if (context.copyToolText(logClipboard(text), toast = false)) notice(message)
    }
    ToolEvents(model.messages, ::notice)
    Scaffold(snackbarHost = { SnackbarHost(snack) }, topBar = {
        ToolBar(onBack, title = { Text("日志") }) {
            Box {
                IconButton(onClick = { menu = true }) { Icon(Icons.Default.MoreVert, "更多") }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    if (BuildConfig.DEBUG) DropdownMenuItem(text = { Text("引发错误") },
                        onClick = { menu = false; model.reportManual() })
                    DropdownMenuItem(text = { Text(if (state.enabled) "关闭日志" else "开启日志") },
                        enabled = state.ready && !state.busy, onClick = { menu = false; model.toggle() })
                    DropdownMenuItem(text = { Text("复制日志") }, enabled = state.ready, onClick = {
                        menu = false
                        copy(state.entries.joinToString("\n\n") { it.text() }, "复制成功")
                    })
                    DropdownMenuItem(text = { Text("错误反馈") }, onClick = {
                        menu = false
                        val issues = Uri.parse("https://github.com/bggRGjQaUbCoE/PiliPlus/issues")
                        runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, issues)) }
                            .onFailure { context.notice("没有能够打开此链接的应用") }
                    })
                    DropdownMenuItem(text = { Text("清空日志") }, enabled = state.ready && !state.busy,
                        onClick = { menu = false; model.clear() })
                }
            }
        }
    }) { insets ->
        val info = state.info
        val empty = info == null && state.entries.isEmpty()
        LazyColumn(Modifier.fillMaxSize().padding(insets),
            contentPadding = PaddingValues(horizontal = if (empty) 0.dp else 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (state.failed) item { ToolError("读取日志失败", retry = model::load) }
            else if (empty) item { ToolError() }
            if (info != null) item(key = "info") {
                LogCard("相关信息", null, { copy(info.text(), "已将相关信息复制至剪贴板") }) {
                    LogSection("设备信息", info.device)
                    LogSection("应用信息", info.application)
                    LogSection("编译信息", info.build)
                }
            }
            itemsIndexed(state.entries, key = { index, entry -> "${entry.timestamp}:${state.entries.size - index}" }) { _, entry ->
                val date = entry.dateTime
                LogCard(entry.message, date, { copy(entry.text(), "已将 $date 复制至剪贴板") }) {
                    LogDetail("错误详情", entry.message)
                    if (entry.stackTrace.isNotBlank()) LogDetail("堆栈跟踪", entry.stackTrace, stack = true)
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun LogCard(title: String, date: String?, copy: () -> Unit, details: @Composable () -> Unit) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    val colors = MaterialTheme.colorScheme
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp)) {
            Row(verticalAlignment = if (date == null) Alignment.CenterVertically else Alignment.Top) {
                if (date == null) {
                    Icon(Icons.Outlined.Info, null, Modifier.size(22.dp), tint = colors.primary)
                    Spacer(Modifier.width(8.dp))
                }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(title, fontWeight = FontWeight.Bold, fontSize = 15.sp,
                        maxLines = if (date == null) 1 else 2, overflow = TextOverflow.Ellipsis)
                    if (date != null) Text(date, color = colors.outline, fontSize = 13.sp, lineHeight = 15.6.sp)
                }
                CompositionLocalProvider(LocalMinimumInteractiveComponentSize provides 0.dp) {
                    IconButton(onClick = copy, modifier = Modifier.size(34.dp)) {
                        Icon(Icons.Outlined.ContentCopy, "复制", Modifier.size(16.dp))
                    }
                    IconButton(onClick = { expanded = !expanded }, modifier = Modifier.size(34.dp)) {
                        Icon(if (expanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                            if (expanded) "收起" else "展开", Modifier.size(22.dp))
                    }
                }
            }
            if (expanded) details()
        }
    }
}

@Composable
private fun LogSection(title: String, values: Map<String, String>) {
    if (values.isEmpty()) return
    Column(Modifier.padding(top = 12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(title, fontWeight = FontWeight.Bold, fontSize = 15.sp, color = MaterialTheme.colorScheme.primary)
        values.forEach { (key, value) ->
            Text(buildAnnotatedString {
                withStyle(SpanStyle(fontWeight = FontWeight.Medium)) { append("• $key: ") }
                append(value)
            })
        }
    }
}

@Composable
private fun LogDetail(title: String, value: String, stack: Boolean = false) {
    val colors = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(8.dp)
    Text(title, Modifier.padding(top = 16.dp, bottom = 8.dp), color = colors.error, fontWeight = FontWeight.Bold, fontSize = 15.sp)
    SelectionContainer(Modifier.fillMaxWidth().background(colors.surface, shape)
        .border(1.dp, colors.outline.copy(alpha = .5f), shape).padding(12.dp)) {
        if (!stack) Text(value, fontFamily = FontFamily.Monospace, color = colors.onSurfaceVariant)
        else Text(buildAnnotatedString {
            value.lineSequence().forEach { line ->
                if ("com.example.piliplus." in line || "(package:PiliPlus" in line)
                    withStyle(SpanStyle(color = colors.onSurface, fontWeight = FontWeight.SemiBold)) { appendLine(line) }
                else appendLine(line)
            }
        }, fontFamily = FontFamily.Monospace, fontSize = 13.sp, color = colors.onSurfaceVariant)
    }
}
