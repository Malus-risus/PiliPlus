package com.example.piliplus.feature.tools

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.example.piliplus.core.designsystem.RootFeedbackState
import kotlinx.coroutines.CoroutineScope

@Composable
fun ToolsScreen(
    route: String,
    args: Map<String, String>,
    navigate: (String, Map<String, String>) -> Unit,
    feedback: RootFeedbackState,
    operationScope: CoroutineScope,
    cookieHeader: (String) -> String? = { null },
    webViewCookies: (() -> List<String>)? = null,
    webViewSession: Pair<String, Long>? = null,
    wbiQuery: (suspend (Map<String, String>) -> Map<String, String>)? = null,
    repository: com.example.piliplus.core.network.BiliRepository? = null,
    settings: com.example.piliplus.core.data.SettingsRepository? = null,
    onBack: (() -> Unit)? = null,
) {
    val context = LocalContext.current.applicationContext
    val logs = viewModel<ToolLogsViewModel> { ToolLogsViewModel(context, settings) }
    when (route.substringBefore('?')) {
        "/webview" -> BrowserScreen(args, navigate, webViewCookies, webViewSession, onBack, feedback::showNotice)
        "/musicDetail" -> MusicScreen(args["musicId"].orEmpty(), repository, settings, navigate, onBack)
        "/dlna" -> DlnaScreen(args, repository, settings, onBack)
        "/sponsorBlock" -> SponsorBlockScreen(args, navigate)
        "/danmakuBlock" -> DanmakuRulesScreen(
            model = viewModel {
                DanmakuRulesViewModel(VideoDanmakuRules(DanmakuCloudClient(cookieHeader), requireNotNull(settings), operationScope))
            },
            feedback = feedback,
        )
        "/liveDmBlockPage" -> DanmakuRulesScreen(
            model = viewModel {
                DanmakuRulesViewModel(LiveDanmakuRuleStore(context, args["roomId"].orEmpty(), cookieHeader, wbiQuery))
            },
            feedback = feedback,
        )
        "/logs" -> LogsScreen(logs, onBack)
        else -> ToolsHomeScreen(navigate)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ToolsHomeScreen(navigate: (String, Map<String, String>) -> Unit) {
    var link by rememberSaveable { mutableStateOf("") }
    var message by remember { mutableStateOf("") }
    LazyColumn(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item { Text("工具", style = MaterialTheme.typography.headlineSmall) }
        item { OutlinedTextField(link, { link = it }, label = { Text("视频链接、BV 或 AV 号") }, modifier = Modifier.fillMaxWidth()) }
        item { Button(onClick = {
            val target = DeepLinkParser.parseSharedText(link)
            if (target != null) navigate(target.route, target.arguments) else message = "未识别 Bilibili 链接"
        }) { Text("打开链接") } }
        if (message.isNotBlank()) item { ToolMessage(message) }
        items(listOf("浏览网页" to "/webview", "投屏" to "/dlna", "SponsorBlock" to "/sponsorBlock", "弹幕屏蔽" to "/danmakuBlock", "直播弹幕屏蔽" to "/liveDmBlockPage", "日志" to "/logs")) { (title, route) ->
            Card(onClick = { navigate(route, emptyMap()) }, modifier = Modifier.fillMaxWidth()) { Text(title, Modifier.padding(20.dp)) }
        }
    }
}

@Composable
internal fun ToolMessage(message: String, error: Boolean = false) {
    if (message.isNotBlank()) Text(message, color = if (error) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(vertical = 8.dp))
}
