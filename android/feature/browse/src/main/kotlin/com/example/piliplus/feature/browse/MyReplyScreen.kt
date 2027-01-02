package com.example.piliplus.feature.browse

import android.Manifest
import android.content.ClipboardManager
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.staggeredgrid.LazyVerticalStaggeredGrid
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridCells
import androidx.compose.foundation.lazy.staggeredgrid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.piliplus.core.data.AppPreferences
import com.example.piliplus.core.data.LocalHistoryRepository
import com.example.piliplus.core.data.SettingsRepository
import com.example.piliplus.core.data.ThemeMode
import com.example.piliplus.core.designsystem.AlertDialog
import com.example.piliplus.core.designsystem.Dialog
import com.example.piliplus.core.designsystem.RootFeedbackState
import com.example.piliplus.core.network.BiliApiClient
import com.example.piliplus.core.network.BiliRepository
import com.example.piliplus.core.network.ReplyVisibility
import com.example.piliplus.core.network.avToBv
import com.example.piliplus.feature.tools.ReplyPoster
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import kotlin.math.ceil
import kotlinx.coroutines.Job
import kotlinx.serialization.json.JsonObject

val LocalOnSavedReplyStarted = compositionLocalOf<((Job) -> Unit)?> { null }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MyReplyScreen(
    history: LocalHistoryRepository, repository: BiliRepository, settings: SettingsRepository,
    mid: Long?, feedback: RootFeedbackState, preferences: AppPreferences, debug: Boolean,
    onBack: () -> Unit, sessionKey: String? = null, navigate: (String, Map<String, String>) -> Unit,
) {
    val context = LocalContext.current
    val app = context.applicationContext
    val vm: MyReplyViewModel = viewModel(key = "myReply:$sessionKey") {
        // Imported picture URLs must never inherit the signed-in API session.
        MyReplyViewModel(history, repository, settings, app.contentResolver, BrowseCoverRepository(app, BiliApiClient()))
    }
    val smallCardWidth = preferences.double("smallCardWidth", 240.0).toFloat()
    val state by vm.state.collectAsStateWithLifecycle()
    val clipboard = remember(context) { context.getSystemService(ClipboardManager::class.java) }
    var dialog by rememberSaveable { mutableStateOf("") }
    var selected by remember { mutableStateOf<JsonObject?>(null) }
    val close = { dialog = ""; selected = null }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        vm.permissionResult(granted)
        if (!granted) dialog = "permission"
    }
    fun pictureAction(urls: List<String>, share: Boolean) {
        if (!share && Build.VERSION.SDK_INT < 29 &&
            context.checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED) {
            vm.awaitPermission(urls)
            permission.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
        } else vm.pictureAction(urls, share)
    }
    LaunchedEffect(state.share) {
        state.share?.let {
            vm.shared()
            try { it.launch(context, "图片") } catch (_: RuntimeException) { vm.notice("分享失败") }
        }
    }
    if (dialog == "permission") AlertDialog(onDismissRequest = close, title = { Text("提示") },
        text = { Text("存储权限未授权") }, confirmButton = {
            TextButton({
                close()
                try { context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + app.packageName))) }
                catch (_: RuntimeException) { vm.notice("无法打开应用设置") }
            }) { Text("去授权") }
        })
    val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) {
        if (it == null) vm.notice("取消保存") else vm.export(it)
    }
    val open = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { it?.let(vm::importFile) }
    fun copy(value: String) {
        try { clipboard?.copyBrowseText(value, feedback::showNotice) }
        catch (_: RuntimeException) { feedback.showNotice("复制失败") }
    }
    LaunchedEffect(state.notice) { state.notice?.let { feedback.showNotice(it); vm.notice(null) } }
    LaunchedEffect(state.clipboard) { state.clipboard?.let { copy(it); vm.copied() } }
    val loading = state.loading
    if (loading != null) DisposableEffect(feedback, loading) {
        val finish = feedback.beginRemoteLoading(loading)
        onDispose { finish() }
    }
    Scaffold(topBar = {
        TopAppBar(title = { Text("我的评论") }, navigationIcon = {
            IconButton(onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "返回") }
        }, actions = {
            if (debug) {
                IconButton({ dialog = "clear" }) { Icon(Icons.Outlined.ClearAll, "Clear") }
                IconButton(vm::refresh) { Icon(Icons.Outlined.Refresh, "Refresh") }
            }
            IconButton({ dialog = "export" }, enabled = state.rows != null) { Icon(Icons.Outlined.FileUpload, "导出") }
            IconButton({ dialog = "import" }, enabled = history.replyHistoryEnabled) { Icon(Icons.Outlined.FileDownload, "导入") }
            Spacer(Modifier.width(6.dp))
        })
    }) { padding ->
        BoxWithConstraints(Modifier.fillMaxSize().padding(padding)) {
            val rows = state.rows
            when {
                state.error != null -> BrowseFeedError(state.error, onRetry = vm::refresh)
                rows == null -> Unit
                rows.isEmpty() -> BrowseFeedError(modifier = Modifier.verticalScroll(rememberScrollState()))
                else -> LazyVerticalStaggeredGrid(
                    columns = StaggeredGridCells.Fixed(ceil(maxWidth.value / (2 * smallCardWidth.coerceAtLeast(1f) + 4)).toInt().coerceAtLeast(1)),
                    horizontalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.fillMaxSize(),
                ) {
                    items(rows) { row ->
                        MyReplyItem(row, preferences, navigate, Modifier.combinedClickable(
                            onClick = { val (route, args) = myReplyDestination(row); navigate(route, args) },
                            onLongClick = { selected = row; dialog = "menu" },
                        ), onPictureAction = ::pictureAction)
                    }
                }
            }
        }
    }
    if (dialog == "export" || dialog == "import") {
        val exporting = dialog == "export"
        Dialog(onDismissRequest = close) {
            Surface(shape = RoundedCornerShape(28.dp), color = MaterialTheme.colorScheme.surfaceContainerHigh) {
                Column(Modifier.widthIn(min = 280.dp).padding(vertical = 12.dp)) {
                    Text(if (exporting) "导出至剪贴板" else "从剪贴板导入", Modifier.fillMaxWidth().clickable {
                        close()
                        if (exporting) vm.export() else {
                            val data = try {
                                clipboard?.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.text?.toString()
                            } catch (_: SecurityException) { null }
                            if (data.isNullOrEmpty()) vm.notice("剪贴板无数据") else vm.importText(data)
                        }
                    }.padding(horizontal = 16.dp, vertical = 14.dp), fontSize = 14.sp)
                    Text(if (exporting) "导出文件至本地" else "从本地文件导入", Modifier.fillMaxWidth().clickable {
                        close()
                        if (exporting) {
                            val stamp = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMddHHmmss"))
                            export.launch("piliplus_reply_$stamp.json")
                        } else open.launch(arrayOf("application/json", "text/plain"))
                    }.padding(horizontal = 16.dp, vertical = 14.dp), fontSize = 14.sp)
                }
            }
        }
    }
    val theme = replyWebTheme(preferences)
    val row = selected
    val onStarted = LocalOnSavedReplyStarted.current
    LaunchedEffect(state.rows, row) {
        if (row != null && state.rows?.contains(row) == false) close()
    }
    if (dialog == "clear" || (dialog == "delete" && row != null)) {
        val clearing = dialog == "clear"
        AlertDialog(onDismissRequest = close, title = { Text(if (clearing) "Clear Local Storage?" else "删除评论") },
            text = if (clearing) null else ({ Text("确定删除这条评论吗？\n\n" + row?.textAt("content", "message")) }),
            dismissButton = { TextButton(close) { Text("取消", color = MaterialTheme.colorScheme.outline) } },
            confirmButton = { TextButton({ close(); if (clearing) vm.clear() else if (row != null) vm.delete(row, false, onStarted) }) { Text("确定") } })
    }
    if (row != null) when (dialog) {
        "menu" -> ModalBottomSheet(onDismissRequest = close) {
            val colors = MaterialTheme.colorScheme
            Column(Modifier.verticalScroll(rememberScrollState()).padding(bottom = 20.dp)) {
                if (debug) ListItem({ Text("remove from local", color = colors.primary) }, Modifier.clickable { close(); vm.delete(row, true) })
                if (mid != null && mid == row.obj("member").number("mid", row.number("mid"))) {
                    ListItem({ Text("删除", color = colors.error) }, Modifier.clickable { dialog = "delete" },
                        leadingContent = { Icon(Icons.Outlined.Delete, null, tint = colors.error) })
                }
                ListItem({ Text(if (mid == null) "屏蔽" else "举报", color = colors.error) }, Modifier.clickable {
                    if (mid == null) { close(); vm.block(row) } else dialog = "report"
                }, leadingContent = { Icon(Icons.Outlined.ErrorOutline, null, tint = colors.error) })
                ListItem({ Text("复制全部") }, Modifier.clickable { close(); copy(row.textAt("content", "message")) },
                    leadingContent = { Icon(Icons.Outlined.CopyAll, null) })
                ListItem({ Text("自由复制") }, Modifier.clickable { dialog = "copy" }, leadingContent = { Icon(Icons.Outlined.ContentCopy, null) })
                ListItem({ Text("保存评论") }, Modifier.clickable { dialog = "save" }, leadingContent = { Icon(Icons.Outlined.SaveAlt, null) })
                if (debug || mid == row.number("mid")) ListItem({ Text("检查评论") }, Modifier.clickable { close(); vm.check(row) },
                    leadingContent = { Icon(Icons.Outlined.Shield, null) })
            }
        }
        "report" -> MyReplyReport(close, web = {
            val url = "https://www.bilibili.com/h5/comment/report?oid=" + row.number("oid") + "&pageType=" +
                row.number("type") + "&rpid=" + row.number("id") + "&platform=android&build=8430300&" + theme
            navigate("webview", mapOf("url" to url))
        }, block = { close(); vm.block(row, notify = false) }) { reason, description, blacklist ->
            vm.report(row, reason, description, blacklist, onStarted)
        }
        "copy" -> MyReplyCopyDialog(row.obj("content"), preferences, close, navigate, vm::addFilter, feedback::showNotice)
        "save" -> ReplyPoster(myReplyUri(row), close) { MyReplyItem(row, preferences, navigate) }
    }
    state.check?.let { (reply, result) ->
        ReplyCheckDialog(reply, result, theme, ::copy, navigate, vm::dismissCheck)
    }
}

@Composable
internal fun replyWebTheme(preferences: AppPreferences): String {
    val dark = when (preferences.themeMode) {
        ThemeMode.DARK -> true
        ThemeMode.LIGHT -> false
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
    }
    return if (dark) "native.theme=2&night=1" else "native.theme=1&night=0"
}

@Composable
internal fun ReplyCheckDialog(
    reply: JsonObject, result: ReplyVisibility, theme: String, copy: (String) -> Unit,
    navigate: (String, Map<String, String>) -> Unit, dismiss: () -> Unit,
    arguments: Map<String, String> = emptyMap(),
) {
    val hidden = result != ReplyVisibility.Public
    val color = if (hidden) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary
    val message = reply.textAt("content", "message")
    val description = when (result) {
        ReplyVisibility.Public -> "无账号状态下找到了你的评论，评论正常！\n\n你的评论：$message"
        ReplyVisibility.AuthorOnly -> "你的评论被shadow ban（仅自己可见）！\n\n你的评论: $message"
        ReplyVisibility.Missing -> if (reply.number("root_str", reply.number("root")) == 0L) "无法找到你的评论。\n\n你的评论：$message" else "评论不可见: $message"
        is ReplyVisibility.Unavailable -> "评论不可见(" + result.reason + "): $message"
    }
    AlertDialog(onDismissRequest = dismiss, title = {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(if (hidden) Icons.Outlined.HighlightOff else Icons.Outlined.CheckCircle, null, Modifier.size(22.dp), tint = color)
            Text(" 评论检查结果", color = color)
        }
    }, text = { SelectionContainer { Text(description, Modifier.verticalScroll(rememberScrollState())) } }, confirmButton = {
        if (hidden) TextButton({
            dismiss()
            val oid = reply.number("oid", arguments["oid"]?.toLongOrNull() ?: 0L)
            when (reply.number("type", arguments["type"]?.toLongOrNull() ?: 0L)) {
                1L -> if (oid in 1..2_251_799_813_685_247L) copy(avToBv(oid))
                17L -> copy("https://www.bilibili.com/opus/$oid")
            }
            navigate("webview", mapOf("url" to "https://www.bilibili.com/h5/comment/appeal?$theme"))
        }) { Text("申诉") }
    })
}
