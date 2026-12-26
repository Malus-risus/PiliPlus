package com.example.piliplus.feature.browse

import android.content.ClipData
import android.content.ClipboardManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.piliplus.core.designsystem.AlertDialog
import com.example.piliplus.core.designsystem.Dialog
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive

internal fun ClipboardManager.copyBrowseText(value: String, notice: (String) -> Unit) {
    setPrimaryClip(ClipData.newPlainText(null, value))
    notice("已复制")
}

@Composable
internal fun SearchHistoryDialogs(vm: SearchViewModel, state: SearchState, action: String, dismiss: () -> Unit) {
    val context = LocalContext.current
    val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) {
        if (it != null) vm.exportFile(it) else vm.notice("取消保存")
    }
    val openDocument = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { it?.let(vm::importFile) }
    val clipboard = remember(context) { context.getSystemService(ClipboardManager::class.java) }
    val colors = MaterialTheme.colorScheme
    if (action == "clear") AlertDialog(
        onDismissRequest = dismiss, title = { Text("确定清空搜索历史？") },
        dismissButton = { TextButton(dismiss) { Text("取消", color = colors.outline) } },
        confirmButton = { TextButton({ dismiss(); vm.clearHistory() }) { Text("确认") } },
    )
    if (action == "transfer") Dialog(onDismissRequest = dismiss) {
        Surface(shape = RoundedCornerShape(28.dp), color = colors.surfaceContainerHigh) {
            Column(Modifier.widthIn(min = 280.dp).verticalScroll(rememberScrollState()).padding(vertical = 24.dp)) {
                Text("导入/导出历史记录", Modifier.padding(horizontal = 24.dp), style = MaterialTheme.typography.headlineSmall)
                Spacer(Modifier.height(12.dp))
                listOf("导出至剪贴板", "导出文件至本地", "输入", "从剪贴板导入", "从本地文件导入").forEachIndexed { index, label ->
                    if (index == 2) HorizontalDivider(color = colors.outline.copy(alpha = .1f))
                    Text(label, Modifier.fillMaxWidth().clickable {
                        dismiss()
                        when (index) {
                            0 -> clipboard?.copyBrowseText(encodeSearchHistory(state.history), vm::notice)
                            1 -> {
                                val stamp = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMddHHmmss"))
                                export.launch("piliplus_search_$stamp.json")
                            }
                            2 -> vm.showInput(true)
                            3 -> {
                                val clip = clipboard?.primaryClip
                                val data = if (clip != null && clip.itemCount > 0) clip.getItemAt(0).text?.toString() else null
                                if (data.isNullOrEmpty()) vm.notice("剪贴板无数据") else vm.importText(data, preview = true)
                            }
                            4 -> openDocument.launch(arrayOf("application/json", "text/plain"))
                        }
                    }.padding(horizontal = 24.dp, vertical = 13.dp), fontSize = 15.sp)
                }
            }
        }
    }
    if (state.entering || state.preview != null) {
        val cancel = { vm.showInput(false) }
        var input by rememberSaveable { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = cancel,
            title = { Text(if (state.entering) "输入历史记录" else "是否导入如下历史记录？") },
            text = {
                if (state.entering) {
                    val focus = remember { FocusRequester() }
                    OutlinedTextField(input, { input = it }, Modifier.fillMaxWidth().focusRequester(focus),
                        minLines = 4, maxLines = 12, isError = state.inputError != null,
                        supportingText = { state.inputError?.let { Text(it, maxLines = 3) } })
                    LaunchedEffect(Unit) { focus.requestFocus() }
                } else {
                    val formatted = remember(state.preview) {
                        Json { prettyPrint = true }.encodeToString(JsonArray.serializer(),
                            JsonArray(state.preview.orEmpty().map { JsonPrimitive(it) }))
                    }
                    Text(formatted, Modifier.verticalScroll(rememberScrollState()))
                }
            },
            dismissButton = { TextButton(cancel) { Text("取消", color = colors.outline) } },
            confirmButton = {
                TextButton({ if (state.entering) vm.importText(input) else vm.confirmPreview() }) { Text("确定") }
            },
        )
    }
}
