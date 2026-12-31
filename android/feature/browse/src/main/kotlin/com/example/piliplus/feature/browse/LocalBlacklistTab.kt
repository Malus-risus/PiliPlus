package com.example.piliplus.feature.browse

import android.content.ActivityNotFoundException
import android.content.ClipboardManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.SwapVert
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.piliplus.core.designsystem.AlertDialog
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun LocalBlacklistTab(
    mids: Set<Long>,
    navigate: (String, Map<String, String>) -> Unit,
    add: (Long) -> Unit,
    remove: (Long) -> Unit,
    transfer: BlacklistViewModel,
    modifier: Modifier = Modifier,
) {
    var adding by rememberSaveable { mutableStateOf(false) }
    var removing by rememberSaveable { mutableStateOf<Long?>(null) }
    var options by rememberSaveable { mutableStateOf(false) }
    val colors = MaterialTheme.colorScheme
    Box(modifier.fillMaxSize().windowInsetsPadding(
        WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom),
    )) {
        FlowRow(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(12.dp, 12.dp, 12.dp, 180.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            mids.forEach { mid ->
                key(mid) {
                    Text(mid.toString(), Modifier.height(30.dp).clip(RoundedCornerShape(6.dp))
                        .background(colors.inverseOnSurface).combinedClickable(
                            onClick = { navigate("member", mapOf("mid" to mid.toString())) },
                            onLongClick = { removing = mid },
                        ).padding(start = 11.dp, top = 8.dp, end = 11.dp),
                        color = colors.onSurfaceVariant, fontSize = 14.sp, lineHeight = 14.sp,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
        Column(Modifier.align(Alignment.BottomEnd).padding(end = 16.dp, bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)) {
            BlacklistFab("导入/导出", Icons.Filled.SwapVert, 26.dp) { options = true }
            BlacklistFab("添加", Icons.Filled.Add, 24.dp) { adding = true }
        }
    }
    if (adding) {
        var uid by rememberSaveable { mutableStateOf("") }
        val dismiss = { adding = false }
        fun submit() {
            dismiss()
            if (uid.isEmpty()) return
            val mid = uid.toLongOrNull()
                ?: return transfer.notice("FormatException: Positive input exceeds the limit of integer\n$uid")
            add(mid)
            transfer.notice("屏蔽成功")
        }
        AlertDialog(onDismissRequest = dismiss, title = { Text("屏蔽用户") },
            text = {
                val focus = remember { FocusRequester() }
                OutlinedTextField(uid, { uid = it.filter { c -> c in '0'..'9' } },
                    Modifier.fillMaxWidth().focusRequester(focus), label = { Text("UID") }, singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { submit() }))
                LaunchedEffect(Unit) { focus.requestFocus() }
            },
            dismissButton = { TextButton(dismiss) { Text("取消", color = colors.outline) } },
            confirmButton = { TextButton(::submit) { Text("确认") } })
    }
    removing?.let { mid ->
        val dismiss = { removing = null }
        AlertDialog(onDismissRequest = dismiss, title = { Text("确定移除该用户？") },
            dismissButton = { TextButton(dismiss) { Text("取消", color = colors.outline) } },
            confirmButton = { TextButton({ dismiss(); remove(mid) }) { Text("确认") } })
    }
    BlacklistTransferDialogs(transfer, mids, options) { options = false }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun BlacklistFab(label: String, icon: ImageVector, size: Dp, onClick: () -> Unit) {
    TooltipBox(
        positionProvider = TooltipDefaults.rememberPlainTooltipPositionProvider(),
        tooltip = { PlainTooltip { Text(label) } },
        state = rememberTooltipState(),
    ) {
        FloatingActionButton(onClick = onClick) { Icon(icon, label, Modifier.size(size)) }
    }
}

@Composable
private fun BlacklistTransferDialogs(
    transfer: BlacklistViewModel, mids: Set<Long>, options: Boolean, dismiss: () -> Unit,
) {
    val state by transfer.transferState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val clipboard = remember(context) { context.getSystemService(ClipboardManager::class.java) }
    val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) {
        if (it != null) transfer.exportFile(it) else transfer.notice("取消保存")
    }
    val open = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { it?.let(transfer::importFile) }
    if (options) ImportExportOptions(
        title = "导入/导出黑名单", dismiss = dismiss,
        optionPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
        exportClipboard = {
            try {
                clipboard?.copyBrowseText(encodeBlacklist(mids), transfer::notice) ?: transfer.notice("复制失败")
            } catch (_: RuntimeException) { transfer.notice("复制失败") }
        },
        exportFile = {
            val stamp = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMddHHmmss"))
            try { export.launch("piliplus_blackMids_$stamp.json") }
            catch (error: ActivityNotFoundException) { transfer.notice("保存失败: $error") }
        },
        input = { transfer.showInput(true) },
        importClipboard = {
            val data = try {
                clipboard?.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.text?.toString()
            } catch (_: SecurityException) { null }
            if (data.isNullOrEmpty()) transfer.notice("剪贴板无数据") else transfer.importText(data, preview = true)
        },
        importFile = {
            try { open.launch(arrayOf("application/json", "text/plain")) }
            catch (error: ActivityNotFoundException) { transfer.notice("导入失败：$error") }
        },
    )
    val preview = state.preview
    if (!state.entering && preview == null) return
    val cancel = { transfer.showInput(false) }
    var input by rememberSaveable { mutableStateOf("") }
    val colors = MaterialTheme.colorScheme
    AlertDialog(
        onDismissRequest = cancel,
        title = { Text(if (state.entering) "输入黑名单" else "是否导入如下黑名单？") },
        text = {
            if (state.entering) {
                val focus = remember { FocusRequester() }
                val error = state.inputError
                OutlinedTextField(input, { input = it }, Modifier.fillMaxWidth().focusRequester(focus),
                    minLines = 4, maxLines = 12, isError = error != null,
                    supportingText = if (error == null) null else ({ Text(error, maxLines = 3) }))
                LaunchedEffect(Unit) { focus.requestFocus() }
            } else if (preview != null) {
                val dark = colors.surface.luminance() < .5f
                val formatted = remember(preview, dark) {
                    val json = Json { prettyPrint = true }.encodeToString(JsonArray.serializer(), preview)
                    val number = SpanStyle(color = if (dark) Color(0xFF79C0FF) else Color(0xFF0086B3))
                    buildAnnotatedString {
                        append(json)
                        Regex("(?m)^    (-?[0-9]+),?$").findAll(json).forEach {
                            val range = it.groups[1]!!.range
                            addStyle(number, range.first, range.last + 1)
                        }
                    }
                }
                Text(formatted, Modifier.verticalScroll(rememberScrollState()))
            }
        },
        dismissButton = { TextButton(cancel) { Text("取消", color = colors.outline) } },
        confirmButton = {
            TextButton({ if (state.entering) transfer.importText(input) else transfer.confirmPreview() }) { Text("确定") }
        },
    )
}
