package com.example.piliplus.feature.browse

import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Language
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.example.piliplus.core.designsystem.ReportDialog

private val reportReasons = mapOf(
    "违反法律法规" to mapOf(9 to "违法违规", 2 to "色情", 10 to "低俗", 12 to "赌博诈骗", 23 to "违法信息外链"),
    "谣言类不实信息" to mapOf(19 to "涉政谣言", 22 to "虚假不实信息*", 20 to "涉社会事件谣言"),
    "侵犯个人权益" to mapOf(7 to "人身攻击", 15 to "侵犯隐私"),
    "有害社区环境" to mapOf(1 to "垃圾广告", 4 to "引战", 5 to "剧透", 3 to "刷屏", 8 to "视频不相关",
        18 to "违规抽奖", 17 to "青少年不良信息"),
    "其他" to mapOf(0 to "其他*"),
)

@Composable
internal fun MyReplyReport(
    dismiss: () -> Unit, web: () -> Unit, block: () -> Unit,
    submit: (Int, String?, Boolean) -> Unit,
) {
    ReportDialog(
        reasons = reportReasons,
        onDismiss = dismiss,
        onSubmit = submit,
        showDescription = { true },
        descriptionRequired = { it == 0 || it == 22 },
        showBlacklist = true,
        onBlock = block,
        webAction = {
            IconButton(web) { Icon(Icons.Outlined.Language, "网页举报", Modifier.size(22.dp)) }
        },
    )
}
