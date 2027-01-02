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
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.piliplus.core.data.SettingsRepository
import com.example.piliplus.core.network.BiliRepository

@Composable
internal fun DlnaScreen(
    args: Map<String, String>,
    repository: BiliRepository? = null,
    settings: SettingsRepository? = null,
    onBack: (() -> Unit)? = null,
) {
    val context = LocalContext.current
    val activity = LocalActivity.current
    val model = viewModel<DlnaViewModel> {
        DlnaViewModel(DlnaClient(context.applicationContext), args.toMap(), repository?.let { DlnaMediaRepository(it, settings) })
    }
    val state by model.state.collectAsStateWithLifecycle()
    ToolEvents(model.messages) { context.notice(it) }
    val localNetworkPermission = "android.permission.ACCESS_LOCAL_NETWORK"
    var permissionPending by rememberSaveable { mutableStateOf(false) }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        permissionPending = false
        if (granted) model.discover()
        else model.onLocalNetworkPermissionDenied(activity != null && !activity.shouldShowRequestPermissionRationale(localNetworkPermission))
    }
    fun startSearch() {
        if (state.scanning || state.busy || state.preparing || permissionPending) return
        if (state.mediaFailed) { model.prepare(); return }
        if (Build.VERSION.SDK_INT >= 37 && context.checkSelfPermission(localNetworkPermission) != PackageManager.PERMISSION_GRANTED) {
            permissionPending = true
            permission.launch(localNetworkPermission)
        } else model.discover()
    }
    LaunchedEffect(model, state.preparing, state.mediaFailed) {
        if (!state.discoveryAttempted && !state.mediaFailed) startSearch()
    }
    Scaffold(topBar = {
        ToolBar(onBack, title = { Text("投屏") }) {
            IconButton(onClick = ::startSearch) { Icon(Icons.Default.Refresh, "搜索") }
        }
    }) { insets ->
        LazyColumn(Modifier.fillMaxSize().padding(insets)) {
            if (state.scanning || state.preparing || permissionPending) item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
            if (state.devices.isEmpty() && !state.scanning && !permissionPending && state.message.isNotEmpty()) item {
                val label = when {
                    state.permissionPermanentlyDenied -> "前往设置"
                    state.message.startsWith("需要局域网权限") -> "授予权限"
                    else -> "点击重试"
                }
                ToolError(state.message, label) {
                    if (state.permissionPermanentlyDenied) runCatching {
                        context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}")))
                    }.onFailure { model.onLocalNetworkPermissionDenied(true) }
                    else startSearch()
                }
            }
            items(state.devices, key = { it.id }) { device ->
                ListItem(
                    headlineContent = { Text(device.name, color = if (state.currentDevice?.id == device.id) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface) },
                    supportingContent = { Text(device.id) },
                    modifier = Modifier.clickable(enabled = !state.busy) { model.castTo(device) },
                )
            }
        }
    }
}
