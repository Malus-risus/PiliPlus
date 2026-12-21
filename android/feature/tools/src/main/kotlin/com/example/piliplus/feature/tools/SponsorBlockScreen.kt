package com.example.piliplus.feature.tools

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel

@Composable
internal fun SponsorBlockScreen(args: Map<String, String>, navigate: (String, Map<String, String>) -> Unit) {
    val context = LocalContext.current
    val factory = remember(context, args) { SponsorBlockViewModel.Factory(context, args) }
    val vm: SponsorBlockViewModel = viewModel(
        key = "SponsorBlock:" + args.toSortedMap().toString(),
        factory = factory,
    )
    val state by vm.state.collectAsStateWithLifecycle()
    LazyColumn(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item { Text("SponsorBlock", style = MaterialTheme.typography.headlineSmall) }
        item { OutlinedTextField(state.server, vm::updateServer, label = { Text("服务器") }, singleLine = true, modifier = Modifier.fillMaxWidth()) }
        item { OutlinedTextField(state.userId, vm::updateUserId, label = { Text("用户 ID") }, singleLine = true, modifier = Modifier.fillMaxWidth()) }
        item { Row {
            TextButton(enabled = !state.busy, onClick = vm::checkServer) { Text("检查服务器") }
            TextButton(enabled = !state.busy, onClick = vm::loadUserStats) { Text("用户统计") }
        } }
        item { OutlinedTextField(state.bvid, vm::updateBvid, label = { Text("BV 号") }, singleLine = true, modifier = Modifier.fillMaxWidth()) }
        item { OutlinedTextField(state.cid, vm::updateCid, label = { Text("CID") }, singleLine = true, modifier = Modifier.fillMaxWidth()) }
        item { Button(enabled = !state.busy, onClick = vm::fetchSegments) { Text("读取片段") } }
        if (state.busy) item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
        item { ToolMessage(state.message) }
        if (state.fetched && state.segments.isEmpty()) item { ToolMessage("此视频没有已提交的片段") }
        items(state.segments, key = { it.uuid }) { segment ->
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(12.dp)) {
                    Text("${SponsorBlockClient.CATEGORIES[segment.category] ?: segment.category} · ${SponsorBlockClient.ACTIONS[segment.actionType] ?: segment.actionType}")
                    Text("${segment.startMs / 1_000.0} – ${segment.endMs / 1_000.0} 秒 · ${segment.votes} 票")
                    Row {
                        TextButton(onClick = { navigate("/videoV", mapOf("bvid" to state.bvid, "cid" to state.cid, "startMs" to segment.startMs.toString(), "progress" to segment.startMs.toString())) }) { Text("定位") }
                        TextButton(enabled = !state.busy, onClick = { vm.vote(segment.uuid, type = 1) }) { Text("赞同") }
                        TextButton(enabled = !state.busy, onClick = { vm.vote(segment.uuid, type = 0) }) { Text("反对") }
                    }
                }
            }
        }
        item { Text("提交片段", style = MaterialTheme.typography.titleMedium) }
        item { OutlinedTextField(state.duration, vm::updateDuration, label = { Text("视频总长度（秒）") }, singleLine = true, modifier = Modifier.fillMaxWidth()) }
        item { Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(state.start, vm::updateStart, label = { Text("开始（秒）") }, singleLine = true, modifier = Modifier.weight(1f))
            OutlinedTextField(state.end, vm::updateEnd, label = { Text("结束（秒）") }, singleLine = true, modifier = Modifier.weight(1f))
        } }
        item { Row {
            ChoiceMenu("类别", state.category, SponsorBlockClient.CATEGORIES, vm::updateCategory)
            ChoiceMenu("处理", state.action, state.actionOptions, vm::updateAction)
        } }
        item { Button(enabled = !state.busy, onClick = vm::submitSegment) { Text("提交") } }
        item { Text("关联搬运视频", style = MaterialTheme.typography.titleMedium) }
        item { OutlinedTextField(state.youtubeId, vm::updateYoutubeId, label = { Text("YouTube 视频 ID") }, singleLine = true, modifier = Modifier.fillMaxWidth()) }
        item { Row {
            TextButton(enabled = !state.busy, onClick = vm::fetchPortVideo) { Text("读取关联") }
            TextButton(enabled = !state.busy, onClick = vm::submitPortVideo) { Text("提交关联") }
        } }
    }
}

@Composable
private fun ChoiceMenu(label: String, selected: String, values: Map<String, String>, choose: (String) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    Column {
        TextButton(onClick = { expanded = true }) { Text("$label：${values[selected] ?: selected}") }
        DropdownMenu(expanded, onDismissRequest = { expanded = false }) {
            values.forEach { (key, text) -> DropdownMenuItem(text = { Text(text) }, onClick = { choose(key); expanded = false }) }
        }
    }
}
