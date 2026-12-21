package com.example.piliplus.feature.account

import android.content.Intent
import android.graphics.Bitmap
import android.webkit.CookieManager
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.piliplus.core.data.AccountRole
import com.example.piliplus.core.data.JsonBackup
import com.example.piliplus.core.data.SessionRepository
import com.example.piliplus.core.network.BiliRepository
import com.google.zxing.BarcodeFormat
import com.google.zxing.MultiFormatWriter
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private enum class LoginMethod(val title: String) { QR("扫码"), COOKIE("Cookie"), WEB("网页登录") }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AccountScreen(
    sessions: SessionRepository,
    repository: BiliRepository,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val factory = remember(sessions, repository) { object : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T = AccountViewModel(sessions, repository) as T
    } }
    val model: AccountViewModel = viewModel(factory = factory)
    val state by model.state.collectAsStateWithLifecycle()
    val accounts by sessions.accounts.collectAsStateWithLifecycle()
    val roles by sessions.roleAccounts.collectAsStateWithLifecycle()
    val storageError by sessions.storageError.collectAsStateWithLifecycle()
    val ready by sessions.ready.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var method by remember { mutableStateOf(LoginMethod.COOKIE) }
    var cookie by remember { mutableStateOf("") }
    var exporting by remember { mutableStateOf(false) }
    var removing by remember { mutableStateOf<String?>(null) }
    var fileMessage by remember { mutableStateOf<String?>(null) }
    val exportLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null) scope.launch {
            fileMessage = runCatching {
                withContext(Dispatchers.IO) {
                    context.contentResolver.openOutputStream(uri)?.bufferedWriter()?.use { it.write(sessions.exportAccounts()) }
                        ?: error("无法写入所选文件")
                }
                "已导出账号"
            }.getOrElse {
                if (it is CancellationException) throw it
                it.message ?: "账号导出失败"
            }
        }
    }
    val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            runCatching {
                withContext(Dispatchers.IO) {
                    context.contentResolver.openInputStream(uri)?.use { JsonBackup.readText(it) }
                        ?: error("无法读取所选文件")
                }
            }.onSuccess { model.importAccounts(it) }.onFailure {
                if (it is CancellationException) throw it
                fileMessage = it.message ?: "账号导入失败"
            }
        }
    }
    LaunchedEffect(method, ready) {
        if (ready && method == LoginMethod.QR) model.generateQr() else model.cancelPolling()
    }
    DisposableEffect(model) { onDispose { model.cancelPolling() } }

    Scaffold(modifier = modifier, topBar = { TopAppBar(title = { Text("账号管理") }, navigationIcon = { TextButton(onClick = onBack) { Text("返回") } }) }) { padding ->
        Column(Modifier.padding(padding).fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (!ready) CircularProgressIndicator()
            storageError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            Text("账号模式", style = MaterialTheme.typography.titleLarge)
            Text("主账号、观看记录、推荐和视频取流可分别使用不同账号或游客。", style = MaterialTheme.typography.bodyMedium)
            AccountRole.entries.forEach { role ->
                var expanded by remember(role) { mutableStateOf(false) }
                Box {
                    OutlinedButton(onClick = { expanded = true }, modifier = Modifier.fillMaxWidth()) {
                        Text("${role.title}：${roles[role]?.name ?: "游客"}")
                    }
                    DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                        DropdownMenuItem(text = { Text("游客") }, onClick = { model.select(null, role); expanded = false })
                        accounts.forEach { account -> DropdownMenuItem(text = { Text("${account.name} · ${account.mid}") }, onClick = { model.select(account.id, role); expanded = false }) }
                    }
                }
            }
            accounts.forEach { account ->
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(account.name, style = MaterialTheme.typography.titleMedium)
                        Text("UID ${account.mid}")
                        if (account.needsLogin) Text("登录已失效，请重新登录", color = MaterialTheme.colorScheme.error)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            TextButton(onClick = { model.selectAll(account.id) }) { Text("应用到全部模式") }
                            TextButton(onClick = { removing = account.id }) { Text("移除账号") }
                        }
                    }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(onClick = { importLauncher.launch(arrayOf("application/json", "text/plain")) }) { Text("导入账号") }
                TextButton(onClick = { exporting = true }, enabled = accounts.isNotEmpty()) { Text("导出账号") }
                TextButton(onClick = { model.selectAll(null) }) { Text("全部使用游客") }
            }
            HorizontalDivider()
            Text("添加账号", style = MaterialTheme.typography.titleLarge)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                LoginMethod.entries.forEach { item -> FilterChip(selected = method == item, onClick = { method = item }, label = { Text(if (item == LoginMethod.QR) "扫码（暂不可用）" else item.title) }, enabled = item != LoginMethod.QR) }
            }
            when (method) {
                LoginMethod.QR -> {
                    state.qrUrl?.let { QrCode(it) }
                    Text("二维码登录暂不可用，请使用 Cookie 或网页登录。")
                }
                LoginMethod.COOKIE -> {
                    OutlinedTextField(value = cookie, onValueChange = { cookie = it }, label = { Text("Cookie") }, supportingText = { Text("粘贴包含 SESSDATA、bili_jct 和 DedeUserID 的 Cookie") }, visualTransformation = PasswordVisualTransformation(), modifier = Modifier.fillMaxWidth(), minLines = 3, maxLines = 6)
                    Button(onClick = { model.loginCookie(cookie); cookie = "" }, enabled = ready && cookie.isNotBlank() && !state.loading) { Text("验证并登录") }
                }
                LoginMethod.WEB -> LoginWebView(sessions, onCookie = model::loginCookie)
            }
            if (state.loading) CircularProgressIndicator()
            state.message?.let { Text(it) }
            state.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            fileMessage?.let { Text(it) }
            if (roles[AccountRole.MAIN] != null) {
                OutlinedButton(onClick = {
                    val id = roles[AccountRole.MAIN]?.id ?: return@OutlinedButton
                    scope.launch {
                        if (model.logoutCurrent(id).await()) {
                            if (method == LoginMethod.WEB) {
                                method = LoginMethod.COOKIE
                            } else {
                                val manager = CookieManager.getInstance()
                                manager.removeAllCookies {
                                    sessions.webViewCookies().forEach { manager.setCookie("https://www.bilibili.com", it) }
                                    manager.flush()
                                }
                            }
                        }
                    }
                }, enabled = ready && !state.loading, modifier = Modifier.fillMaxWidth()) { Text("退出主账号登录") }
            }
        }
    }
    removing?.let { id -> AlertDialog(onDismissRequest = { removing = null }, title = { Text("移除账号") }, text = { Text("将移除本机保存的登录凭据，并把使用此账号的模式切换为游客。") }, confirmButton = { TextButton(onClick = { model.logout(id); removing = null }) { Text("移除") } }, dismissButton = { TextButton(onClick = { removing = null }) { Text("取消") } }) }
    if (exporting) AlertDialog(onDismissRequest = { exporting = false }, title = { Text("导出账号") }, text = { Text("账号备份包含登录凭据。请保存到私人位置，避免分享给他人。") }, confirmButton = { TextButton(onClick = { exporting = false; exportLauncher.launch("PiliPlus-accounts.json") }) { Text("选择保存位置") } }, dismissButton = { TextButton(onClick = { exporting = false }) { Text("取消") } })
}

@Composable
private fun QrCode(url: String) {
    val bitmap by produceState<Bitmap?>(null, url) {
        value = withContext(Dispatchers.Default) {
            val matrix = MultiFormatWriter().encode(url, BarcodeFormat.QR_CODE, 512, 512)
            val pixels = IntArray(512 * 512) { index -> if (matrix[index % 512, index / 512]) android.graphics.Color.BLACK else android.graphics.Color.WHITE }
            Bitmap.createBitmap(pixels, 512, 512, Bitmap.Config.ARGB_8888)
        }
    }
    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        bitmap?.let { Image(it.asImageBitmap(), contentDescription = "哔哩哔哩登录二维码", modifier = Modifier.size(256.dp).background(Color.White)) }
    }
}

@Composable
private fun LoginWebView(sessions: SessionRepository, onCookie: (String) -> Unit) {
    val context = LocalContext.current
    var webView by remember { mutableStateOf<WebView?>(null) }
    var prepared by remember { mutableStateOf(false) }
    DisposableEffect(Unit) {
        val manager = CookieManager.getInstance()
        manager.removeAllCookies { prepared = true }
        onDispose {
            webView?.stopLoading()
            webView?.destroy()
            manager.removeAllCookies {
                sessions.webViewCookies().forEach { manager.setCookie("https://www.bilibili.com", it) }
                manager.flush()
            }
        }
    }
    Text("在哔哩哔哩官方网页完成密码、短信或验证码登录后，点击下方按钮。")
    if (prepared) AndroidView(modifier = Modifier.fillMaxWidth().height(520.dp), factory = { host ->
        WebView(host).apply {
            webView = this
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.allowFileAccess = false
            settings.allowContentAccess = false
            settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            CookieManager.getInstance().setAcceptCookie(true)
            webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                    if (request.url.scheme == "https") return false
                    runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, request.url)) }
                    return true
                }
            }
            loadUrl("https://passport.bilibili.com/login")
        }
    })
    Button(onClick = { onCookie(CookieManager.getInstance().getCookie("https://www.bilibili.com").orEmpty()) }, enabled = prepared) { Text("已完成网页登录") }
}
