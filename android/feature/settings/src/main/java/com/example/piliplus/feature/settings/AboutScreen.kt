package com.example.piliplus.feature.settings

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.AccessibilityNew
import androidx.compose.material.icons.outlined.Archive
import androidx.compose.material.icons.outlined.BugReport
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.outlined.Commit
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Feedback
import androidx.compose.material.icons.outlined.ImportExport
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.SettingsBackupRestore
import com.example.piliplus.core.designsystem.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.piliplus.core.designsystem.Dialog
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.piliplus.core.data.AccountRoleImportSnapshot
import com.example.piliplus.core.data.JsonBackup
import com.example.piliplus.core.data.LocalHistoryRepository
import com.example.piliplus.core.data.SessionRepository
import com.example.piliplus.core.data.SettingsRepository
import com.example.piliplus.core.data.clearIndependentStores
import com.example.piliplus.feature.tools.ToolLog
import java.io.IOException
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement

internal const val SOURCE_CODE_URL = "https://github.com/bggRGjQaUbCoE/PiliPlus"

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AboutScreen(
    settings: SettingsRepository,
    sessions: SessionRepository,
    history: LocalHistoryRepository,
    onBack: () -> Unit,
    onOpenTool: ((String) -> Unit)? = null,
    onClearLogs: (() -> Unit)? = null,
    showTopBar: Boolean = true,
    modifier: Modifier = Modifier,
    onNotice: ((String) -> Unit)? = null,
) {
    val context = LocalContext.current
    val applicationContext = context.applicationContext
    val factory = remember(applicationContext, settings, sessions, history) {
        AboutViewModel.Factory(applicationContext, settings, sessions, history)
    }
    val model: AboutViewModel = viewModel(factory = factory)
    val state by model.uiState.collectAsStateWithLifecycle()
    val isTablet = LocalConfiguration.current.smallestScreenWidthDp >= 600
    var logoTaps by rememberSaveable { mutableStateOf(0) }
    var showUrlInput by rememberSaveable { mutableStateOf(false) }
    var routeUrl by rememberSaveable { mutableStateOf("") }
    var showCacheConfirmation by rememberSaveable { mutableStateOf(false) }
    var showArchive by rememberSaveable { mutableStateOf(false) }
    var showReset by rememberSaveable { mutableStateOf(false) }
    var backupKind by rememberSaveable { mutableStateOf<AboutBackup?>(null) }
    var inputKind by rememberSaveable { mutableStateOf<AboutBackup?>(null) }
    var inputText by rememberSaveable { mutableStateOf("") }
    var pendingFileImport by rememberSaveable { mutableStateOf<AboutBackup?>(null) }
    var pendingFileExport by rememberSaveable { mutableStateOf<AboutBackup?>(null) }
    var archiveUri by rememberSaveable { mutableStateOf<String?>(null) }
    val linkFocus = remember { FocusRequester() }
    val openArchive = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        archiveUri = uri?.toString()
    }
    val createArchive = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
        if (uri != null) model.exportArchive(uri, isTablet) else model.showMessage("取消保存")
    }

    val openDocument = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        val kind = pendingFileImport
        pendingFileImport = null
        if (uri != null && kind != null) model.importFile(kind, uri)
    }
    val createDocument = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/json"),
    ) { uri ->
        val kind = pendingFileExport
        pendingFileExport = null
        if (uri != null && kind != null) model.exportFile(kind, uri)
    }
    LaunchedEffect(state.messageId) {
        state.message?.let { message ->
            if (onNotice == null) Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
            else onNotice(message)
            model.consumeMessage(state.messageId)
        }
    }
    LaunchedEffect(state.importSuccessId) {
        if (state.importSuccessId > 0) {
            inputKind = null
            inputText = ""
        }
    }
    LaunchedEffect(showUrlInput, inputKind) {
        if (showUrlInput || inputKind != null) linkFocus.requestFocus()
    }

    Scaffold(
        modifier = modifier,
        contentWindowInsets = if (showTopBar) WindowInsets.safeDrawing else WindowInsets(0, 0, 0, 0),
        topBar = {
            if (showTopBar) {
                TopAppBar(
                    title = { Text("关于") },
                    expandedHeight = 56.dp,
                    navigationIcon = {
                        IconButton(onClick = onBack) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                        }
                    },
                )
            }
        },
    ) { padding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(padding)
                .then(if (showTopBar) Modifier else Modifier.navigationBarsPadding()),
        ) {
            item {
                Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                    Image(
                        painter = painterResource(R.drawable.about_logo),
                        contentDescription = null,
                        modifier = Modifier.size(150.dp).clickable {
                            logoTaps += 1
                            if (logoTaps == 5) {
                                logoTaps = 0
                                routeUrl = ""
                                showUrlInput = true
                            }
                        }.clearAndSetSemantics { },
                    )
                }
            }
            item {
                ListItem(
                    content = {
                        Text("PiliPlus", style = MaterialTheme.typography.titleMedium.copy(lineHeight = 32.sp),
                            textAlign = androidx.compose.ui.text.style.TextAlign.Center, modifier = Modifier.fillMaxWidth())
                    },
                    supportingContent = { Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            "使用Flutter开发的B站第三方客户端",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.outline,
                            modifier = Modifier.clearAndSetSemantics {
                                contentDescription = "与你一起，发现不一样的世界"
                            },
                        )
                        Icon(
                            Icons.Filled.AccessibilityNew,
                            contentDescription = "无障碍适配",
                            modifier = Modifier.size(18.dp),
                        )
                    } },
                    colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                )
            }
            item {
                AboutRow(
                    title = "当前版本",
                    trailingText = state.version,
                    icon = Icons.Outlined.Commit,
                    onClick = model::checkUpdate,
                    onLongClick = { model.copyText(state.version) },
                )
            }
            item {
                AboutRow(
                    title = "Build Time: ${state.buildTime}\nCommit Hash: ${state.commitHash}",
                    titleFontSize = 14.sp,
                    icon = Icons.Outlined.Info,
                    onClick = { openExternal(context, "$SOURCE_CODE_URL/commit/${state.commitHash}", model::showMessage) },
                    onLongClick = { model.copyText(state.commitHash) },
                )
            }
            item {
                Box(Modifier.fillMaxWidth().height(30.dp), contentAlignment = Alignment.Center) {
                    HorizontalDivider(thickness = 1.dp)
                }
            }
            item {
                AboutRow(
                    title = "Source Code",
                    subtitle = SOURCE_CODE_URL,
                    icon = Icons.Filled.Code,
                    onClick = { openExternal(context, SOURCE_CODE_URL, model::showMessage) },
                )
            }
            item {
                AboutRow(
                    title = "打开受支持的链接",
                    leadingIcon = { SettingsMdiIcon(0xf0d1b) },
                    arrow = true,
                    onClick = { openSupportedLinks(context, model::showMessage) },
                )
            }
            item {
                AboutRow(
                    title = "问题反馈",
                    icon = Icons.Outlined.Feedback,
                    arrow = true,
                    onClick = { openExternal(context, "$SOURCE_CODE_URL/issues", model::showMessage) },
                )
            }
            item {
                AboutRow(
                    title = "错误日志",
                    subtitle = "长按清除日志",
                    icon = Icons.Outlined.BugReport,
                    arrow = true,
                    onClick = {
                        if (onOpenTool != null) onOpenTool("logs")
                        else model.showMessage("错误日志页面尚未接入")
                    },
                    onLongClick = { model.clearLogs(onClearLogs) },
                )
            }
            item {
                AboutRow(
                    title = "清除缓存",
                    subtitle = "图片及网络缓存 ${state.cacheSize}",
                    icon = Icons.Outlined.Delete,
                    onClick = { if (state.cacheSize.isNotEmpty()) showCacheConfirmation = true },
                )
            }
            item {
                AboutRow(
                    title = "导入/导出登录信息",
                    icon = Icons.Outlined.ImportExport,
                    onClick = { backupKind = AboutBackup.ACCOUNTS },
                )
            }
            item {
                AboutRow(
                    title = "导入/导出设置",
                    icon = Icons.Outlined.ImportExport,
                    onClick = { backupKind = AboutBackup.SETTINGS },
                )
            }
            item {
                AboutRow(
                    title = "导入/导出所有数据",
                    icon = Icons.Outlined.Archive,
                    onClick = { showArchive = true },
                )
            }
            item {
                AboutRow(
                    title = "重置所有设置",
                    icon = Icons.Outlined.SettingsBackupRestore,
                    onClick = { showReset = true },
                )
            }
        }
    }

    if (showUrlInput) {
        AlertDialog(
            onDismissRequest = { showUrlInput = false },
            text = {
                OutlinedTextField(
                    value = routeUrl,
                    onValueChange = { routeUrl = it },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = {
                        showUrlInput = false
                        if (routeUrl.isNotEmpty()) openRouteUrl(context, routeUrl, model::showMessage)
                    }),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().focusRequester(linkFocus),
                )
            },
            confirmButton = {},
        )
    }
    state.release?.let { release ->
        AlertDialog(
            onDismissRequest = model::dismissUpdate,
            title = { Text("🎉 发现新版本 ") },
            text = {
                Column(Modifier.height(280.dp).verticalScroll(rememberScrollState())) {
                    Text(release.tag, fontSize = 20.sp)
                    Spacer(Modifier.height(8.dp))
                    Text(release.description)
                    TextButton(onClick = { openExternal(context, "$SOURCE_CODE_URL/commits/main", model::showMessage) }) {
                        Text("点此查看完整更新(即commit)内容")
                    }
                }
            },
            dismissButton = { TextButton(onClick = model::dismissUpdate) { Text("取消") } },
            confirmButton = {
                TextButton(onClick = {
                    model.dismissUpdate()
                    openExternal(context, release.downloadUrl, model::showMessage)
                }) { Text("Github") }
            },
        )
    }
    if (showCacheConfirmation) {
        AlertDialog(
            onDismissRequest = { showCacheConfirmation = false },
            title = { Text("提示") },
            text = { Text("该操作将清除图片及网络请求缓存数据，确认清除？") },
            dismissButton = { TextButton(onClick = { showCacheConfirmation = false }) { Text("取消") } },
            confirmButton = {
                TextButton(onClick = {
                    showCacheConfirmation = false
                    model.clearNetworkCache()
                }, enabled = !state.busy) { Text("确定") }
            },
        )
    }
    if (state.clearingCache) {
        AlertDialog(
            onDismissRequest = { },
            text = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(Modifier.size(24.dp))
                    Spacer(Modifier.width(16.dp))
                    Text("正在清除...")
                }
            },
            confirmButton = { },
        )
    }
    backupKind?.let { kind ->
        AboutOptions(title = "导入/导出${kind.title}", onDismiss = { backupKind = null }) {
            AboutOption("导出至剪贴板", enabled = !state.busy) {
                backupKind = null
                model.exportToClipboard(kind)
            }
            AboutOption("导出文件至本地", enabled = !state.busy) {
                backupKind = null
                pendingFileExport = kind
                try {
                    createDocument.launch(kind.fileName(isTablet))
                } catch (error: Exception) {
                    pendingFileExport = null
                    model.showMessage("导出失败：${error.message ?: error.javaClass.simpleName}")
                }
            }
            HorizontalDivider(thickness = 1.dp, color = MaterialTheme.colorScheme.outline.copy(alpha = 0.1f))
            AboutOption("输入", enabled = !state.busy) {
                backupKind = null
                inputKind = kind
                inputText = ""
                model.clearImportError()
            }
            AboutOption("从剪贴板导入", enabled = !state.busy) {
                backupKind = null
                model.prepareClipboardImport(kind)
            }
            AboutOption("从本地文件导入", enabled = !state.busy) {
                backupKind = null
                pendingFileImport = kind
                try {
                    openDocument.launch(arrayOf("application/json", "text/plain", "application/octet-stream"))
                } catch (error: Exception) {
                    pendingFileImport = null
                    model.showMessage("导入失败：${error.message ?: error.javaClass.simpleName}")
                }
            }
        }
    }
    inputKind?.let { kind ->
        AlertDialog(
            onDismissRequest = { inputKind = null },
            title = { Text("输入${kind.title}") },
            text = {
                Column {
                    OutlinedTextField(
                        value = inputText,
                        onValueChange = { inputText = it },
                        isError = state.importError != null,
                        minLines = 4,
                        maxLines = 12,
                        modifier = Modifier.fillMaxWidth().focusRequester(linkFocus),
                    )
                    state.importError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                }
            },
            dismissButton = { TextButton(onClick = { inputKind = null }) { Text("取消") } },
            confirmButton = {
                TextButton(onClick = { model.importInput(kind, inputText) }, enabled = !state.busy) {
                    Text("确定")
                }
            },
        )
    }
    state.pendingClipboard?.let { pending ->
        AlertDialog(
            onDismissRequest = model::dismissClipboardImport,
            title = { Text("是否导入如下${pending.kind.title}？") },
            text = {
                Column(Modifier.heightIn(max = 280.dp).verticalScroll(rememberScrollState())) {
                    SelectionContainer { Text(pending.prettyText) }
                    state.importError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                }
            },
            dismissButton = { TextButton(onClick = model::dismissClipboardImport) { Text("取消") } },
            confirmButton = {
                TextButton(onClick = model::importPreparedClipboard, enabled = !state.busy) { Text("确定") }
            },
        )
    }
    if (showArchive) {
        AboutOptions(title = "导入/导出所有数据", onDismiss = { showArchive = false }) {
            AboutOption("导出到压缩包", enabled = !state.busy) {
                showArchive = false
                try { createArchive.launch("piliplus_data_${backupTimestamp()}.zip") }
                catch (error: Exception) { model.showMessage("导出失败：${error.message}") }
            }
            AboutOption("从压缩包导入", enabled = !state.busy) {
                showArchive = false
                try { openArchive.launch(arrayOf("application/zip", "application/x-zip-compressed", "application/octet-stream")) }
                catch (error: Exception) { model.showMessage("导入失败：${error.message}") }
            }
        }
    }
    archiveUri?.let { uri ->
        AlertDialog(
            onDismissRequest = { archiveUri = null },
            title = { Text("导入所有数据？") },
            text = { Text("将用压缩包内的设置、账号信息、历史评论、搜索记录、黑名单、自定义字体覆盖当前数据，此操作不可撤销。") },
            dismissButton = { TextButton(onClick = { archiveUri = null }) { Text("取消") } },
            confirmButton = {
                TextButton(onClick = { archiveUri = null; model.prepareArchiveImport(Uri.parse(uri)) }, enabled = !state.busy) { Text("继续") }
            },
        )
    }
    state.archiveWarning?.let { warning ->
        AlertDialog(
            onDismissRequest = model::dismissArchiveImport,
            title = { Text("注意") }, text = { Text(warning) },
            dismissButton = { TextButton(onClick = model::dismissArchiveImport) { Text("取消") } },
            confirmButton = { TextButton(onClick = model::confirmArchiveImport, enabled = !state.busy) { Text("继续") } },
        )
    }
    if (showReset) {
        AboutOptions(title = "是否重置所有设置？", onDismiss = { showReset = false }) {
            AboutOption("重置可导出的设置", enabled = !state.busy) {
                showReset = false
                model.resetSettings()
            }
            AboutOption("重置所有数据（含登录信息）", enabled = !state.busy) {
                showReset = false
                model.resetAllData()
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun AboutRow(
    title: String,
    icon: ImageVector? = null,
    onClick: () -> Unit,
    subtitle: String? = null,
    arrow: Boolean = false,
    onLongClick: (() -> Unit)? = null,
    trailingText: String? = null,
    titleFontSize: TextUnit = 16.sp,
    leadingIcon: (@Composable () -> Unit)? = null,
) {
    ListItem(
        modifier = Modifier.combinedClickable(onClick = onClick, onLongClick = onLongClick),
        content = { Text(title, fontSize = titleFontSize) },
        supportingContent = if (subtitle == null) null else ({ Text(subtitle, fontSize = 13.sp, color = MaterialTheme.colorScheme.outline) }),
        leadingContent = {
            Box(Modifier.width(40.dp)) {
                if (leadingIcon != null) leadingIcon() else icon?.let { Icon(it, contentDescription = null) }
            }
        },
        trailingContent = when {
            trailingText != null -> ({ Text(trailingText, fontSize = 13.sp, color = MaterialTheme.colorScheme.outline) })
            arrow -> ({ Icon(Icons.AutoMirrored.Filled.ArrowForward, contentDescription = null, modifier = Modifier.size(16.dp), tint = MaterialTheme.colorScheme.outline) })
            else -> null
        },
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
    )
}

@Composable
private fun AboutOptions(
    title: String,
    onDismiss: () -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) {
    Dialog(onDismissRequest = onDismiss) {
        Surface(shape = MaterialTheme.shapes.large, color = com.example.piliplus.core.designsystem.PiliPlusTheme.surfaces.dialogBackgroundColor, tonalElevation = 6.dp) {
            Column(Modifier.widthIn(min = 280.dp, max = 560.dp).verticalScroll(rememberScrollState()).padding(vertical = 12.dp)) {
                Text(title, style = MaterialTheme.typography.titleLarge.copy(fontSize = 18.sp), modifier = Modifier.padding(24.dp))
                content()
            }
        }
    }
}

@Composable
private fun AboutOption(text: String, enabled: Boolean = true, onClick: () -> Unit) {
    Text(
        text,
        fontSize = 15.sp,
        modifier = Modifier.fillMaxWidth().clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = 24.dp, vertical = 12.dp),
        color = if (enabled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f),
    )
}

private enum class AboutBackup(val title: String) {
    ACCOUNTS("登录信息"),
    SETTINGS("设置");

    fun fileName(isTablet: Boolean): String = "piliplus_${when (this) {
        ACCOUNTS -> "account"
        SETTINGS -> if (isTablet) "setting_pad" else "setting_phone"
    }}_${backupTimestamp()}.json"
}

private fun backupTimestamp(): String = DateTimeFormatter.ofPattern("yyyyMMddHHmmss")
    .format(Instant.now().atZone(ZoneId.systemDefault()))

private data class ClipboardImport(val kind: AboutBackup, val text: String, val prettyText: String)

private data class AboutUiState(
    val version: String,
    val buildTime: String = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")
        .format(Instant.ofEpochSecond(BuildConfig.BUILD_TIME).atZone(ZoneId.systemDefault())),
    val commitHash: String = BuildConfig.COMMIT_HASH,
    val cacheSize: String = "",
    val release: AboutRelease? = null,
    val archiveWarning: String? = null,
    val busy: Boolean = false,
    val clearingCache: Boolean = false,
    val message: String? = null,
    val messageId: Long = 0,
    val importError: String? = null,
    val importSuccessId: Long = 0,
    val pendingClipboard: ClipboardImport? = null,
)

private class AboutViewModel(
    private val context: Context,
    private val settings: SettingsRepository,
    private val sessions: SessionRepository,
    private val history: LocalHistoryRepository,
) : ViewModel() {
    private val mutableUiState = MutableStateFlow(AboutUiState(version = installedVersion(context)))
    val uiState = mutableUiState.asStateFlow()
    private val prettyJson = Json { prettyPrint = true }
    private val services = AboutServices(context)
    private val archive = SettingsDataArchive(context, settings, sessions, history)
    private var pendingArchive: SettingsArchiveContents? = null

    init { refreshCacheSize() }

    fun refreshCacheSize() = viewModelScope.launch {
        try {
            val size = services.cacheSize()
            mutableUiState.update { it.copy(cacheSize = size) }
        }
        catch (cancelled: CancellationException) { throw cancelled }
        catch (_: Exception) { mutableUiState.update { it.copy(cacheSize = formatCacheSize(0)) } }
    }

    fun checkUpdate() {
        if (BuildConfig.DEBUG) return
        runOperation("检查更新失败") {
            val release = services.latestRelease()
            if (BuildConfig.BUILD_TIME >= release.createdAt) showMessage("已是最新版本")
            else mutableUiState.update { it.copy(release = release) }
        }
    }

    fun dismissUpdate() { mutableUiState.update { it.copy(release = null) } }

    fun showMessage(message: String) {
        mutableUiState.update { it.copy(message = message, messageId = it.messageId + 1) }
    }

    fun consumeMessage(messageId: Long) {
        mutableUiState.update { if (it.messageId == messageId) it.copy(message = null) else it }
    }

    fun clearImportError() {
        mutableUiState.update { it.copy(importError = null) }
    }

    fun copyText(text: String) {
        try {
            clipboard().setPrimaryClip(ClipData.newPlainText("PiliPlus", text))
            showMessage("复制成功")
        } catch (error: Exception) {
            showMessage("复制失败：${error.message ?: error.javaClass.simpleName}")
        }
    }

    fun clearLogs(clear: (() -> Unit)?) = runOperation("清除失败") {
        if (clear != null) clear() else { ToolLog.initialize(context); ToolLog.clear() }
    }

    fun exportToClipboard(kind: AboutBackup) = runOperation("导出失败") {
        val text = exportJson(kind)
        clipboard().setPrimaryClip(ClipData.newPlainText(kind.title, text))
        showMessage("导出成功")
    }

    fun exportFile(kind: AboutBackup, uri: Uri) = runOperation("导出失败") {
        val text = exportJson(kind)
        withContext(Dispatchers.IO) {
            val output = context.contentResolver.openOutputStream(uri, "wt")
                ?: throw IOException("无法打开所选文件")
            output.use { it.write(text.toByteArray(Charsets.UTF_8)) }
        }
        showMessage("导出成功")
    }

    fun prepareClipboardImport(kind: AboutBackup) = runOperation("导入失败") {
        val clip = clipboard().primaryClip ?: throw IllegalArgumentException("剪贴板为空")
        require(clip.itemCount > 0) { "剪贴板为空" }
        val text = withContext(Dispatchers.IO) {
            clip.getItemAt(0).coerceToText(context)?.toString()
                ?: throw IllegalArgumentException("剪贴板没有文本")
        }
        val prettyText = validateJson(text)
        mutableUiState.update {
            it.copy(pendingClipboard = ClipboardImport(kind, text, prettyText), importError = null)
        }
    }

    fun dismissClipboardImport() {
        mutableUiState.update { it.copy(pendingClipboard = null, importError = null) }
    }

    fun importPreparedClipboard() {
        val pending = mutableUiState.value.pendingClipboard ?: return
        runOperation("导入失败", importError = true, start = CoroutineStart.UNDISPATCHED) {
            importJson(pending.kind, pending.text)
        }
    }

    fun importInput(kind: AboutBackup, text: String) =
        runOperation("导入失败", importError = true, start = CoroutineStart.UNDISPATCHED) {
            // Account validation and queuing must start in the same confirmation callback.
            if (kind == AboutBackup.SETTINGS) validateJson(text)
            importJson(kind, text)
        }

    fun importFile(kind: AboutBackup, uri: Uri) = runOperation("导入失败", start = CoroutineStart.UNDISPATCHED) {
        val accounts = if (kind == AboutBackup.ACCOUNTS) sessions.beginAccountImport() else null
        val text = withContext(Dispatchers.IO) {
            val input = context.contentResolver.openInputStream(uri)
                ?: throw IOException("无法打开所选文件")
            input.use { JsonBackup.readText(it) }
        }
        if (kind == AboutBackup.SETTINGS) validateJson(text)
        importJson(kind, text, accounts)
    }

    fun resetSettings() = runOperation("重置失败") {
        awaitReady(AboutBackup.SETTINGS, requireReadable = false)
        settings.resetSettings()
        showMessage("重置成功")
    }

    fun resetAllData() {
        val cutoff = history.acceptOperation()
        runOperation("重置失败", start = CoroutineStart.UNDISPATCHED) {
            clearIndependentStores(
                { history.clearLocalData(context, cutoff) },
                { sessions.resetAccounts() },
                {
                    awaitReady(AboutBackup.SETTINGS, requireReadable = false)
                    settings.resetAll()
                },
            )
            showMessage("重置成功")
        }
    }

    fun exportArchive(uri: Uri, isTablet: Boolean) = runOperation("导出失败") {
        awaitReady(AboutBackup.SETTINGS)
        awaitReady(AboutBackup.ACCOUNTS)
        archive.export(uri, isTablet)
    }

    fun prepareArchiveImport(uri: Uri) {
        val operation = history.acceptOperation()
        val accounts = sessions.accountRoleImportSnapshot()
        runOperation("导入失败") {
            val contents = archive.read(uri)
            val version = mutableUiState.value.version
            val warning = SettingsArchiveCodec.warning(contents, version.substringAfterLast('+').toLongOrNull() ?: 0, version.substringBeforeLast('+'))
            if (warning == null) applyArchive(contents, operation, accounts)
            else {
                pendingArchive = contents
                mutableUiState.update { it.copy(archiveWarning = warning) }
            }
        }
    }

    fun dismissArchiveImport() {
        pendingArchive = null
        mutableUiState.update { it.copy(archiveWarning = null) }
    }

    fun confirmArchiveImport() {
        val contents = pendingArchive ?: return
        val operation = history.acceptOperation()
        val accounts = sessions.accountRoleImportSnapshot()
        dismissArchiveImport()
        runOperation("导入失败") { applyArchive(contents, operation, accounts) }
    }

    private suspend fun applyArchive(
        contents: SettingsArchiveContents,
        operation: LocalHistoryRepository.HistoryOperation,
        accounts: AccountRoleImportSnapshot,
    ) {
        awaitReady(AboutBackup.SETTINGS, requireReadable = false)
        awaitReady(AboutBackup.ACCOUNTS, requireReadable = false)
        showMessage(archive.importArchive(contents, operation, accounts))
    }

    fun clearNetworkCache() = runOperation("清除失败", clearingCache = true) {
        services.clearImageCache()
        history.clearCache()
        val size = services.cacheSize()
        mutableUiState.update { it.copy(cacheSize = size) }
        showMessage("清除成功")
    }

    private fun clipboard(): ClipboardManager = checkNotNull(context.getSystemService(ClipboardManager::class.java)) {
        "无法访问剪贴板"
    }

    private suspend fun awaitReady(kind: AboutBackup, requireReadable: Boolean = true) {
        val error = when (kind) {
            AboutBackup.ACCOUNTS -> {
                sessions.awaitReady()
                sessions.storageError.value
            }
            AboutBackup.SETTINGS -> {
                settings.ready.first { it }
                settings.storageError.value
            }
        }
        if (requireReadable) check(error == null) { "存储读取失败：$error" }
    }

    private suspend fun exportJson(kind: AboutBackup): String {
        awaitReady(kind)
        return withContext(Dispatchers.IO) {
            when (kind) {
                AboutBackup.ACCOUNTS -> sessions.exportAccounts()
                AboutBackup.SETTINGS -> settings.exportJson()
            }
        }
    }

    private suspend fun validateJson(text: String): String = withContext(Dispatchers.Default) {
        require(text.toByteArray(Charsets.UTF_8).size <= JsonBackup.MAX_BYTES) { "JSON 文件超过 4 MiB" }
        try {
            val element = Json.parseToJsonElement(text.removePrefix("\uFEFF"))
            prettyJson.encodeToString(JsonElement.serializer(), element)
        } catch (_: IllegalArgumentException) {
            // The parser can include clipboard contents in its diagnostic.
            throw IllegalArgumentException("JSON 格式错误")
        }
    }

    private suspend fun importJson(kind: AboutBackup, text: String, accounts: AccountRoleImportSnapshot? = null) {
        val normalized = text.removePrefix("\uFEFF")
        when (kind) {
            AboutBackup.ACCOUNTS -> sessions.importAccounts(normalized, accounts)
            AboutBackup.SETTINGS -> {
                awaitReady(kind, requireReadable = false)
                settings.importJson(normalized)
            }
        }
        mutableUiState.update {
            it.copy(importSuccessId = it.importSuccessId + 1, pendingClipboard = null, importError = null)
        }
        showMessage("导入成功")
    }

    private fun runOperation(
        failureMessage: String,
        importError: Boolean = false,
        clearingCache: Boolean = false,
        start: CoroutineStart = CoroutineStart.DEFAULT,
        action: suspend () -> Unit,
    ) {
        if (mutableUiState.value.busy) {
            showMessage("正在处理，请稍后")
            return
        }
        mutableUiState.update { it.copy(busy = true, clearingCache = clearingCache, importError = null) }
        viewModelScope.launch(start = start) {
            try {
                action()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                val message = "$failureMessage：${error.message ?: error.javaClass.simpleName}"
                if (importError) mutableUiState.update { it.copy(importError = message) }
                else showMessage(message)
            } finally {
                mutableUiState.update { it.copy(busy = false, clearingCache = false) }
            }
        }
    }

    class Factory(
        private val context: Context,
        private val settings: SettingsRepository,
        private val sessions: SessionRepository,
        private val history: LocalHistoryRepository,
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            require(modelClass.isAssignableFrom(AboutViewModel::class.java))
            return AboutViewModel(context, settings, sessions, history) as T
        }
    }
}

@Suppress("DEPRECATION")
private fun installedVersion(context: Context): String = try {
    val info = context.packageManager.getPackageInfo(context.packageName, 0)
    val code = if (Build.VERSION.SDK_INT >= 28) info.longVersionCode else info.versionCode.toLong()
    "${info.versionName ?: "N/A"}+$code"
} catch (_: Exception) {
    "N/A"
}

private fun openExternal(context: Context, url: String, onError: (String) -> Unit) {
    try {
        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
    } catch (error: Exception) {
        onError("无法打开链接：${error.message ?: error.javaClass.simpleName}")
    }
}

private fun openSupportedLinks(context: Context, onError: (String) -> Unit) {
    val packageUri = Uri.parse("package:${context.packageName}")
    try {
        val intent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            Intent(Settings.ACTION_APP_OPEN_BY_DEFAULT_SETTINGS, packageUri)
        } else {
            Intent(Intent.ACTION_MAIN, packageUri).setClassName(
                "com.android.settings",
                "com.android.settings.applications.InstalledAppOpenByDefaultActivity",
            )
        }
        context.startActivity(intent.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    } catch (_: Exception) {
        try {
            val details = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, packageUri)
            context.startActivity(details.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (error: Exception) {
            onError("无法打开系统设置：${error.message ?: "没有可用的系统页面"}")
        }
    }
}

private fun openRouteUrl(context: Context, url: String, onError: (String) -> Unit) {
    try {
        val intent = context.packageManager.getLaunchIntentForPackage(context.packageName)
            ?: throw IllegalStateException("无法打开应用入口")
        intent.action = Intent.ACTION_SEND
        intent.type = "text/plain"
        intent.putExtra(Intent.EXTRA_TEXT, url)
        intent.addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(intent)
    } catch (error: Exception) {
        onError("无法打开链接：${error.message ?: error.javaClass.simpleName}")
    }
}
