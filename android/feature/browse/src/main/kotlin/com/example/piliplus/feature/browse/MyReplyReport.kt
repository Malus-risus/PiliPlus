package com.example.piliplus.feature.browse

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Language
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
import com.example.piliplus.core.designsystem.Dialog
import com.example.piliplus.core.designsystem.PiliPlusTheme

private val reportReasons = mapOf(
    "违反法律法规" to mapOf(9 to "违法违规", 2 to "色情", 10 to "低俗", 12 to "赌博诈骗", 23 to "违法信息外链"),
    "谣言类不实信息" to mapOf(19 to "涉政谣言", 22 to "虚假不实信息*", 20 to "涉社会事件谣言"),
    "侵犯个人权益" to mapOf(7 to "人身攻击", 15 to "侵犯隐私"),
    "有害社区环境" to mapOf(1 to "垃圾广告", 4 to "引战", 5 to "剧透", 3 to "刷屏", 8 to "视频不相关",
        18 to "违规抽奖", 17 to "青少年不良信息"),
    "其他" to mapOf(0 to "其他*"),
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun MyReplyReport(
    dismiss: () -> Unit, web: () -> Unit, block: () -> Unit,
    submit: (Int, String?, Boolean) -> Unit,
) {
    var reason by rememberSaveable { mutableStateOf<Int?>(null) }
    var description by rememberSaveable { mutableStateOf<String?>(null) }
    var blacklist by rememberSaveable { mutableStateOf(false) }
    var error by rememberSaveable { mutableStateOf(false) }
    val required = reason == 0 || reason == 22
    val colors = MaterialTheme.colorScheme
    Dialog(onDismissRequest = dismiss) {
        Surface(Modifier.widthIn(min = 280.dp, max = 420.dp), shape = AlertDialogDefaults.shape,
            color = PiliPlusTheme.surfaces.dialogBackgroundColor) {
            Column(Modifier.padding(top = 16.dp, bottom = 10.dp)) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 22.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("举报", Modifier.weight(1f), style = MaterialTheme.typography.headlineSmall)
                    IconButton(web) { Icon(Icons.Outlined.Language, "网页举报", Modifier.size(22.dp)) }
                }
                Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()).animateContentSize()) {
                    Text("请选择举报的理由：", Modifier.padding(start = 22.dp, bottom = 5.dp))
                    Column(Modifier.selectableGroup()) {
                        for ((title, options) in reportReasons) {
                            Text(title, Modifier.padding(start = 22.dp), color = colors.outline)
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
                    if (reason != null) {
                        val focus = remember { FocusRequester() }
                        OutlinedTextField(description.orEmpty(), { description = it; error = false },
                            Modifier.padding(horizontal = 22.dp, vertical = 5.dp).fillMaxWidth().focusRequester(focus),
                            minLines = 2, maxLines = 4, isError = error,
                            label = { Text("为帮助审核人员更快处理，请补充问题类型和出现位置等详细信息", fontSize = 14.sp) },
                            supportingText = if (error) ({ Text("理由不能为空") }) else null)
                        LaunchedEffect(Unit) { if (required) focus.requestFocus() }
                    }
                }
                Row(Modifier.padding(start = 14.dp, top = 6.dp).toggleable(blacklist, role = Role.Checkbox) {
                    blacklist = it
                }.padding(4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(blacklist, null, Modifier.size(22.dp))
                    Text(" 拉黑该用户", color = if (blacklist) colors.primary else colors.onSurface)
                }
                FlowRow(Modifier.fillMaxWidth().padding(horizontal = 16.dp), horizontalArrangement = Arrangement.End) {
                    TextButton(block) { Text("本地屏蔽") }
                    TextButton(dismiss) { Text("取消", color = colors.outline) }
                    TextButton({
                        reason?.let {
                            error = required && description.isNullOrEmpty()
                            if (!error) submit(it, description, blacklist)
                        }
                    }) { Text("确定") }
                }
            }
        }
    }
}
