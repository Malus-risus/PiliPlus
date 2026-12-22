package com.example.piliplus.feature.tools

import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel

@Composable
internal fun DlnaScreen(args: Map<String, String>) {
    val context = LocalContext.current
    val activity = LocalActivity.current
    val factory = remember(context.applicationContext, args) { DlnaViewModel.Factory(context.applicationContext, args) }
    val model: DlnaViewModel = viewModel(factory = factory)
    val state by model.state.collectAsStateWithLifecycle()
    val localNetworkPermission = "android.permission.ACCESS_LOCAL_NETWORK"
    var permissionPending by rememberSaveable { mutableStateOf(false) }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        permissionPending = false
        if (granted) model.discover()
        else model.onLocalNetworkPermissionDenied(activity != null && !activity.shouldShowRequestPermissionRationale(localNetworkPermission))
    }
    fun startSearch() {
        if (state.scanning || state.busy || permissionPending) return
        if (Build.VERSION.SDK_INT >= 37 && context.checkSelfPermission(localNetworkPermission) != PackageManager.PERMISSION_GRANTED) {
            permissionPending = true
            permission.launch(localNetworkPermission)
        } else model.discover()
    }
    LaunchedEffect(model) { if (!state.discoveryAttempted) startSearch() }
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = androidx.compose.foundation.layout.Arrangement.End) {
            IconButton(enabled = !state.scanning && !state.busy && !permissionPending, onClick = ::startSearch) { Icon(Icons.Default.Refresh, "搜索") }
        }
        if (state.scanning || state.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        if (state.devices.isEmpty() && !state.scanning && state.message.isNotEmpty()) {
            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(16.dp)) {
                    Text(state.message, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    TextButton(onClick = {
                        if (state.permissionPermanentlyDenied) runCatching {
                            context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}")))
                        }.onFailure { model.onLocalNetworkPermissionDenied(true) }
                        else startSearch()
                    }) { Text(when { state.permissionPermanentlyDenied -> "前往设置"; state.message.startsWith("需要局域网权限") -> "授予权限"; else -> "重试" }) }
                }
            }
        } else LazyColumn(Modifier.weight(1f).fillMaxWidth()) {
            items(state.devices, key = { it.id }) { device ->
                ListItem(
                    headlineContent = { Text(device.name, color = if (state.currentDevice?.id == device.id) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface) },
                    supportingContent = { Text(device.id) },
                    modifier = Modifier.clickable(enabled = !state.busy && state.mediaUrl.isNotBlank()) { model.castTo(device) },
                )
            }
            if (state.message.isNotEmpty()) item { ToolMessage(state.message, error = true) }
        }
    }
}
