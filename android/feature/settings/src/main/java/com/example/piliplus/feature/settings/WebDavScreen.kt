package com.example.piliplus.feature.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.piliplus.core.data.SettingsRepository
import com.example.piliplus.core.data.WebDavDevice
import com.example.piliplus.core.data.WebDavRepository

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WebDavScreen(
    settings: SettingsRepository,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val repository = remember(settings) { WebDavRepository(settings) }
    val configuration = LocalConfiguration.current
    val defaultDevice = if (configuration.smallestScreenWidthDp >= 600) WebDavDevice.TABLET else WebDavDevice.PHONE
    val factory = remember(repository, defaultDevice) { object : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T = WebDavViewModel(repository, defaultDevice) as T
    } }
    val model: WebDavViewModel = viewModel(factory = factory)
    val state by model.state.collectAsStateWithLifecycle()
    var showPassword by remember { mutableStateOf(false) }
    var confirming by remember { mutableStateOf<WebDavOperation?>(null) }
    val editable = state.ready && state.operation == null
    val transferable = editable && !state.dirty && state.configuration.uri.isNotBlank() && state.storageError == null && state.credentialError == null
    DisposableEffect(model) { onDispose { model.cancelOperation() } }

    Scaffold(modifier = modifier, topBar = {
        TopAppBar(title = { Text("WebDAV 设置") }, navigationIcon = { TextButton(onClick = onBack) { Text("返回") } })
    }) { padding ->
        Column(
            Modifier.padding(padding).fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (!state.ready) CircularProgressIndicator()
            state.storageError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            state.credentialError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            OutlinedTextField(
                value = state.configuration.uri, onValueChange = model::setUri,
                label = { Text("WebDAV 地址") }, placeholder = { Text("https://example.com/dav/") },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                singleLine = true, enabled = editable, modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = state.configuration.username, onValueChange = model::setUsername,
                label = { Text("用户名") }, singleLine = true, enabled = editable, modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = state.configuration.password, onValueChange = model::setPassword,
                label = { Text("密码") }, singleLine = true, enabled = editable, modifier = Modifier.fillMaxWidth(),
                visualTransformation = if (showPassword) VisualTransformation.None else PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                trailingIcon = { TextButton(onClick = { showPassword = !showPassword }, enabled = editable) {
                    Text(if (showPassword) "隐藏" else "显示")
                } },
            )
            OutlinedTextField(
                value = state.configuration.directory, onValueChange = model::setDirectory,
                label = { Text("备份路径") }, singleLine = true, enabled = editable, modifier = Modifier.fillMaxWidth(),
                supportingText = { Text("相对于 WebDAV 地址，文件会保存到其下的 PiliPlus 目录。") },
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { model.save() }, enabled = editable, modifier = Modifier.weight(1f)) { Text("保存配置") }
                Button(onClick = { model.save(checkConnection = true) }, enabled = editable, modifier = Modifier.weight(1f)) { Text("保存并检查") }
            }
            TextButton(onClick = model::checkConnection, enabled = editable && state.configuration.uri.isNotBlank() &&
                (state.credentialError == null || state.dirty)) { Text("检查连接") }
            Text("连接检查会创建缺少的备份目录。", style = MaterialTheme.typography.bodySmall)
            if (state.dirty) Text("配置尚未保存。保存后可上传或恢复设置。", style = MaterialTheme.typography.bodySmall)
            HorizontalDivider()
            Text("设置备份", style = MaterialTheme.typography.titleMedium)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                WebDavDevice.entries.forEach { device ->
                    FilterChip(selected = state.device == device, onClick = { model.setDevice(device) },
                        label = { Text(if (device == WebDavDevice.PHONE) "手机备份" else "平板备份") }, enabled = editable)
                }
            }
            state.backupLocation?.let { Text("目标文件：$it", style = MaterialTheme.typography.bodySmall) }
            Text("备份与 Flutter 的设置文件兼容，包含应用和播放设置，不包含账号备份。", style = MaterialTheme.typography.bodySmall)
            Row {
                Checkbox(checked = state.includeConnection, onCheckedChange = model::setIncludeConnection, enabled = editable)
                Column(Modifier.weight(1f)) {
                    Text("备份和恢复 WebDAV 登录配置")
                    Text("启用后备份文件包含服务器地址、用户名和密码；恢复时也可更新这些配置。", style = MaterialTheme.typography.bodySmall)
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { confirming = WebDavOperation.BACKUP }, enabled = transferable, modifier = Modifier.weight(1f)) { Text("备份设置") }
                OutlinedButton(onClick = { confirming = WebDavOperation.RESTORE }, enabled = transferable, modifier = Modifier.weight(1f)) { Text("恢复设置") }
            }
            state.operation?.let {
                CircularProgressIndicator()
                Text(when (it) {
                    WebDavOperation.SAVE -> "正在保存配置"
                    WebDavOperation.CHECK -> "正在检查连接与目录"
                    WebDavOperation.BACKUP -> "正在上传设置备份"
                    WebDavOperation.RESTORE -> "正在下载并恢复设置"
                })
                TextButton(onClick = model::cancelOperation) { Text("取消操作") }
            }
            state.message?.let { Text(it) }
            state.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        }
    }

    confirming?.let { action ->
        AlertDialog(
            onDismissRequest = { confirming = null },
            title = { Text(if (action == WebDavOperation.BACKUP) "上传设置备份" else "恢复设置") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(if (action == WebDavOperation.BACKUP) "将覆盖服务器上的同名备份文件。" else "将用服务器备份替换当前应用和播放设置。")
                    state.backupLocation?.let { Text(it) }
                    Text(if (state.includeConnection) "本次包含 WebDAV 登录配置，备份文件中的密码为明文。"
                        else "本次保留当前 WebDAV 连接配置，备份不包含这些登录凭据。")
                }
            },
            confirmButton = { TextButton(onClick = {
                confirming = null
                if (action == WebDavOperation.BACKUP) model.backup() else model.restore()
            }, enabled = transferable) { Text("继续") } },
            dismissButton = { TextButton(onClick = { confirming = null }) { Text("取消") } },
        )
    }
}
