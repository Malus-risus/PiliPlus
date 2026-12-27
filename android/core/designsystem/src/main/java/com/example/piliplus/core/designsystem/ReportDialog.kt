package com.example.piliplus.core.designsystem

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** A null [descriptionRequired] hides the field. Otherwise it is shown after selection. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ReportDialog(
    reasons: Map<String, Map<Int, String>>,
    onDismiss: () -> Unit,
    onSubmit: (Int, String?, Boolean) -> Unit,
    descriptionRequired: ((Int) -> Boolean)? = null,
    showBlacklist: Boolean = false,
    onBlock: (() -> Unit)? = null,
    webAction: (@Composable () -> Unit)? = null,
) {
    var reason by rememberSaveable { mutableStateOf<Int?>(null) }
    var description by rememberSaveable { mutableStateOf<String?>(null) }
    var blacklist by rememberSaveable { mutableStateOf(false) }
    var error by rememberSaveable { mutableStateOf(false) }
    val required = reason?.let { descriptionRequired?.invoke(it) } == true
    val colors = MaterialTheme.colorScheme
    Dialog(onDismissRequest = onDismiss) {
        Surface(Modifier.widthIn(min = 280.dp, max = 420.dp), shape = AlertDialogDefaults.shape,
            color = PiliPlusTheme.surfaces.dialogBackgroundColor) {
            Column(Modifier.padding(top = 16.dp, bottom = 10.dp)) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 22.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("举报", Modifier.weight(1f), style = MaterialTheme.typography.headlineSmall)
                    webAction?.invoke()
                }
                Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()).animateContentSize()) {
                    Text("请选择举报的理由：", Modifier.padding(start = 22.dp, bottom = 5.dp))
                    Column(Modifier.selectableGroup()) {
                        for ((title, options) in reasons) {
                            if (title.isNotEmpty()) {
                                Text(title, Modifier.padding(start = 22.dp), color = colors.outline)
                            }
                            FlowRow(Modifier.padding(horizontal = 12.dp)) {
                                for ((code, label) in options) {
                                    Row(Modifier.selectable(reason == code, role = Role.RadioButton, onClick = {
                                        reason = code; error = false
                                    }).padding(end = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                                        RadioButton(reason == code, null, Modifier.size(40.dp))
                                        Text(label)
                                    }
                                }
                            }
                        }
                    }
                    if (descriptionRequired != null && reason != null) {
                        val focus = remember { FocusRequester() }
                        OutlinedTextField(description.orEmpty(), { description = it; error = false },
                            Modifier.padding(horizontal = 22.dp, vertical = 5.dp).fillMaxWidth().focusRequester(focus),
                            minLines = 2, maxLines = 4, isError = error,
                            label = { Text("为帮助审核人员更快处理，请补充问题类型和出现位置等详细信息", fontSize = 14.sp) },
                            supportingText = if (error) ({ Text("理由不能为空") }) else null)
                        LaunchedEffect(Unit) { if (required) focus.requestFocus() }
                    }
                }
                if (showBlacklist) {
                    Row(Modifier.padding(start = 14.dp, top = 6.dp).toggleable(blacklist, role = Role.Checkbox) {
                        blacklist = it
                    }.padding(4.dp), verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(blacklist, null, Modifier.size(22.dp))
                        Text(" 拉黑该用户", color = if (blacklist) colors.primary else colors.onSurface)
                    }
                }
                FlowRow(Modifier.fillMaxWidth().padding(horizontal = 16.dp), horizontalArrangement = Arrangement.End) {
                    if (onBlock != null) TextButton(onBlock) { Text("本地屏蔽") }
                    TextButton(onDismiss) { Text("取消", color = colors.outline) }
                    TextButton({
                        reason?.let {
                            error = required && description.isNullOrEmpty()
                            if (!error) {
                                onSubmit(it, if (descriptionRequired != null) description else null, showBlacklist && blacklist)
                            }
                        }
                    }) { Text("确定") }
                }
            }
        }
    }
}
