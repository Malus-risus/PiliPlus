package com.example.piliplus.feature.tools

import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SecondaryTabRow
import androidx.compose.material3.SuggestionChip
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.piliplus.core.data.DanmakuRule
import com.example.piliplus.core.data.DanmakuRuleType
import com.example.piliplus.core.data.SettingsRepository
import com.example.piliplus.core.designsystem.AlertDialog
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun DanmakuRulesScreen(
    cookieHeader: (String) -> String?,
    live: Boolean,
    args: Map<String, String>,
    wbiQuery: (suspend (Map<String, String>) -> Map<String, String>)?,
    settings: SettingsRepository?,
) {
    val context = LocalContext.current
    val factory = remember(context, live, args, cookieHeader, wbiQuery, settings) {
        DanmakuRulesViewModel.factory(context, live, args, cookieHeader, wbiQuery, settings)
    }
    val model: DanmakuRulesViewModel = viewModel(
        key = (if (live) "live-danmaku-rules:" else "video-danmaku-rules:") + args["roomId"].orEmpty(),
        factory = factory,
    )
    val state by model.state.collectAsStateWithLifecycle()
    val types = remember(live) { DanmakuRuleType.entries.filter { !live || it != DanmakuRuleType.REGEX } }
    val pager = rememberPagerState(initialPage = types.indexOf(state.type).coerceAtLeast(0), pageCount = { types.size })
    val scope = rememberCoroutineScope()
    var editor by rememberSaveable { mutableStateOf(false) }
    var editing by remember { mutableStateOf<DanmakuRule?>(null) }
    var removing by remember { mutableStateOf<DanmakuRule?>(null) }
    LaunchedEffect(pager.currentPage) { model.selectType(types[pager.currentPage]) }
    LaunchedEffect(state.message) {
        if (state.message.isNotBlank()) {
            Toast.makeText(context, state.message, Toast.LENGTH_SHORT).show()
            model.clearMessage()
        }
    }
    Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize()) {
            SecondaryTabRow(selectedTabIndex = pager.currentPage) {
                types.forEachIndexed { index, type ->
                    Tab(
                        selected = pager.currentPage == index,
                        onClick = { scope.launch { pager.animateScrollToPage(index) } },
                        text = { Text(if (live) type.label else "${type.label}(${state.rules.count { it.type == type }})") },
                    )
                }
            }
            if (state.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            HorizontalPager(pager, Modifier.weight(1f), key = { types[it].name }) { page ->
                val rules = state.rules.filter { it.type == types[page] }
                if (rules.isEmpty()) {
                    Box(Modifier.fillMaxSize().verticalScroll(rememberScrollState()), contentAlignment = Alignment.Center) {
                        Text("没有数据", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                } else if (live) {
                    FlowRow(
                        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(12.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        rules.forEach { rule ->
                            SuggestionChip(
                                onClick = { removing = rule }, enabled = !state.busy,
                                label = { Text(rule.displayName ?: rule.value) },
                            )
                        }
                    }
                } else LazyColumn(Modifier.fillMaxSize()) {
                    items(rules, key = { it.id }) { rule ->
                        ListItem(
                            headlineContent = { Text(rule.value, style = MaterialTheme.typography.bodyMedium) },
                            trailingContent = { Row {
                                if (rule.type != DanmakuRuleType.USER) IconButton(
                                    enabled = !state.busy, onClick = {
                                        editing = rule; model.selectType(rule.type); model.setValue(rule.value); editor = true
                                    },
                                ) { Icon(Icons.Outlined.Edit, "编辑", Modifier.size(20.dp)) }
                                IconButton(enabled = !state.busy, onClick = { removing = rule }) {
                                    Icon(Icons.Outlined.Delete, "删除", Modifier.size(20.dp))
                                }
                            } },
                        )
                    }
                    item { Box(Modifier.padding(bottom = 80.dp)) }
                }
            }
        }
        FloatingActionButton(
            onClick = {
                if (!state.busy) { editing = null; model.selectType(types[pager.currentPage]); model.setValue(""); editor = true }
            }, modifier = Modifier.align(Alignment.BottomEnd).padding(16.dp),
        ) { Icon(Icons.Filled.Add, "添加") }
    }
    if (editor) {
        val type = state.type
        AlertDialog(
            onDismissRequest = { editor = false },
            title = { Text(if (live) "${type.label}屏蔽" else "${if (editing == null) "添加新的" else "编辑"}${type.label}规则") },
            text = { Column {
                if (!live) Text(when (type) {
                    DanmakuRuleType.WORD -> "输入过滤的关键词，其它类别请切换标签页后添加"
                    DanmakuRuleType.REGEX -> "输入//之间的正则表达式，无需包含头尾的\"/\""
                    DanmakuRuleType.USER -> "输入用户UID"
                })
                OutlinedTextField(
                    state.value, { model.setValue(if (type == DanmakuRuleType.USER) it.filter { char -> char in '0'..'9' } else it) },
                    placeholder = if (live && type == DanmakuRuleType.USER) { { Text("UID") } } else null,
                    keyboardOptions = KeyboardOptions(keyboardType = if (type == DanmakuRuleType.USER) KeyboardType.Number else KeyboardType.Text),
                )
            } },
            dismissButton = { TextButton(onClick = { editor = false }) { Text("取消") } },
            confirmButton = { TextButton(enabled = !state.busy, onClick = {
                val previous = editing
                when {
                    state.value.isBlank() -> Toast.makeText(context, "输入内容不能为空", Toast.LENGTH_SHORT).show()
                    previous != null && state.value == previous.value -> Toast.makeText(context, "输入内容与上次相同", Toast.LENGTH_SHORT).show()
                    else -> {
                        editor = false
                        if (previous == null) model.addCloud() else model.edit(previous, state.value)
                    }
                }
            }) { Text("确定") } },
        )
    }
    removing?.let { rule ->
        AlertDialog(
            onDismissRequest = { removing = null }, title = { Text("确定删除该规则？") },
            dismissButton = { TextButton(onClick = { removing = null }) { Text("取消") } },
            confirmButton = { TextButton(enabled = !state.busy, onClick = { removing = null; model.remove(rule) }) { Text("确定") } },
        )
    }
}
