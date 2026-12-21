package com.example.piliplus.feature.tools

import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel

@Composable
internal fun DlnaScreen(args: Map<String, String>) {
    val context = LocalContext.current
    val factory = remember(context.applicationContext, args) {
        DlnaViewModel.Factory(context.applicationContext, args)
    }
    val model: DlnaViewModel = viewModel(factory = factory)
    val state by model.state.collectAsStateWithLifecycle()
    val localNetworkPermission = "android.permission.ACCESS_LOCAL_NETWORK"
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) model.discover() else model.onLocalNetworkPermissionDenied()
    }
    fun startSearch() {
        if (Build.VERSION.SDK_INT >= 37 && context.checkSelfPermission(localNetworkPermission) != PackageManager.PERMISSION_GRANTED) {
            permission.launch(localNetworkPermission)
        } else {
            model.discover()
        }
    }
    LaunchedEffect(model) {
        if (!state.discoveryAttempted) startSearch()
    }
    LazyColumn(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item { Text("投屏", style = MaterialTheme.typography.headlineSmall) }
        item { OutlinedTextField(state.mediaUrl, model::setMediaUrl, label = { Text("可供电视访问的媒体地址") }, modifier = Modifier.fillMaxWidth()) }
        item { OutlinedTextField(state.title, model::setTitle, label = { Text("视频标题") }, modifier = Modifier.fillMaxWidth()) }
        item { Button(enabled = !state.scanning, onClick = ::startSearch) { Text("搜索设备") } }
        if (state.scanning || state.busy) item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
        item { ToolMessage(state.message) }
        items(state.devices, key = { it.id }) { device ->
            Card(
                onClick = { model.castTo(device) },
                enabled = !state.busy && state.mediaUrl.isNotBlank(),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(Modifier.padding(16.dp)) {
                    Text((if (state.currentDevice?.id == device.id) "✓ " else "") + device.name)
                    Text(device.location, style = MaterialTheme.typography.bodySmall)
                }
            }
        }
        state.currentDevice?.let {
            item { Row {
                TextButton(enabled = !state.busy, onClick = model::play) { Text("播放") }
                TextButton(enabled = !state.busy, onClick = model::pause) { Text("暂停") }
                TextButton(enabled = !state.busy, onClick = model::stop) { Text("停止") }
                TextButton(enabled = !state.busy, onClick = model::refreshPosition) { Text("进度") }
            } }
            item { OutlinedTextField(state.seekSeconds, model::setSeekSeconds, label = { Text("跳转到（秒）") }, modifier = Modifier.fillMaxWidth()) }
            item { TextButton(enabled = !state.busy, onClick = model::seek) { Text("跳转") } }
        }
    }
}