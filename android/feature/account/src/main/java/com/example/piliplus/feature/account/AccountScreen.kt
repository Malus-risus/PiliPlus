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
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import com.example.piliplus.core.designsystem.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.outlined.Cookie
import androidx.compose.material.icons.outlined.Login
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.piliplus.core.data.AccountRole
import com.example.piliplus.core.data.Account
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

@Composable
private fun rememberAccountModel(sessions: SessionRepository, repository: BiliRepository): AccountViewModel {
    val factory = remember(sessions, repository) { object : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T = AccountViewModel(sessions, repository) as T
    } }
    return viewModel(factory = factory)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AccountScreen(
    sessions: SessionRepository,
    repository: BiliRepository,
    onBack: () -> Unit,
    onNotice: (String) -> Unit,
    onRemoteLoading: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    val model = rememberAccountModel(sessions, repository)
    val state by model.state.collectAsStateWithLifecycle()
    val actions by model.actions.collectAsStateWithLifecycle()
    val accounts by sessions.accounts.collectAsStateWithLifecycle()
    val roles by sessions.roleAccounts.collectAsStateWithLifecycle()
    val storageError by sessions.storageError.collectAsStateWithLifecycle()
    val ready by sessions.ready.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var method by rememberSaveable { mutableStateOf(LoginMethod.COOKIE) }
    var cookie by rememberSaveable { mutableStateOf("") }
    var clearedLogin by rememberSaveable { mutableIntStateOf(0) }
    LaunchedEffect(state.successfulLogins) {
        if (state.signedIn && state.successfulLogins != clearedLogin) {
            cookie = ""
            clearedLogin = state.successfulLogins
        }
    }
    var exporting by remember { mutableStateOf(false) }
    var fileMessage by remember { mutableStateOf<String?>(null) }
    var webLoginGeneration by remember { mutableIntStateOf(0) }
    var previousMain by remember { mutableStateOf(roles[AccountRole.MAIN]?.id) }
    LaunchedEffect(roles[AccountRole.MAIN]?.id) {
        val id = roles[AccountRole.MAIN]?.id
        if (previousMain != id) {
            previousMain = id
            webLoginGeneration++
            if (method != LoginMethod.WEB) restoreMainCookies(sessions)
        }
    }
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
            AccountRole.entries.forEach { role -> Text("${role.title}：${roles[role]?.name ?: "游客"}") }
            OutlinedButton(onClick = { model.openAction(AccountDialogAction.SWITCH) }, enabled = ready && !state.loading && !actions.loading, modifier = Modifier.fillMaxWidth()) { Text("切换账号") }
            accounts.forEach { account ->
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(account.name, style = MaterialTheme.typography.titleMedium)
                        Text("UID ${account.mid}")
                        if (account.needsLogin) Text("登录已失效，请重新登录", color = MaterialTheme.colorScheme.error)
                    }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(onClick = { importLauncher.launch(arrayOf("application/json", "text/plain")) }, enabled = !state.loading && !actions.loading) { Text("导入账号") }
                TextButton(onClick = { exporting = true }, enabled = accounts.isNotEmpty()) { Text("导出账号") }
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
                    Text("使用App端Api实现的功能将不可用", color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelMedium)
                    OutlinedTextField(
                        value = cookie, onValueChange = { cookie = it.filterNot(Char::isWhitespace) },
                        label = { Text("Cookie") }, leadingIcon = { Icon(Icons.Outlined.Cookie, contentDescription = null) },
                        trailingIcon = { IconButton(onClick = { cookie = "" }) { Icon(Icons.Filled.Clear, contentDescription = "清空 Cookie") } },
                        modifier = Modifier.fillMaxWidth(), minLines = 1, maxLines = 10,
                    )
                    OutlinedButton(onClick = { model.loginCookie(cookie) }, enabled = ready && cookie.isNotBlank() && !state.loading && !actions.loading) { Icon(Icons.Outlined.Login, contentDescription = null); Text("登录") }
                }
                LoginMethod.WEB -> androidx.compose.runtime.key(webLoginGeneration) { LoginWebView(sessions, onCookie = model::loginCookie, enabled = !actions.loading && !state.loading) }
            }
            if (state.loading) CircularProgressIndicator()
            state.message?.let { Text(it) }
            state.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            fileMessage?.let { Text(it) }
            if (accounts.isNotEmpty()) OutlinedButton(onClick = { model.openAction(AccountDialogAction.LOGOUT) }, enabled = ready && !state.loading && !actions.loading, modifier = Modifier.fillMaxWidth()) { Text("退出登录") }
        }
    }
    AccountActionContent(model, accounts, onNotice = onNotice, onRemoteLoading = onRemoteLoading, onLogin = { model.dismissAction(); method = LoginMethod.COOKIE })
    if (exporting) AlertDialog(onDismissRequest = { exporting = false }, title = { Text("导出账号") }, text = { Text("账号备份包含登录凭据。请保存到私人位置，避免分享给他人。") }, confirmButton = { TextButton(onClick = { exporting = false; exportLauncher.launch("PiliPlus-accounts.json") }) { Text("选择保存位置") } }, dismissButton = { TextButton(onClick = { exporting = false }) { Text("取消") } })
}

/** Settings can open the original action directly without navigating to the account page. */
@Composable
fun AccountActionDialog(
    sessions: SessionRepository,
    repository: BiliRepository,
    action: AccountDialogAction,
    onDismiss: () -> Unit,
    onNotice: (String) -> Unit,
    onRemoteLoading: (Boolean) -> Unit,
    onLogin: () -> Unit = {},
) {
    val model = rememberAccountModel(sessions, repository)
    val accounts by sessions.accounts.collectAsStateWithLifecycle()
    val roles by sessions.roleAccounts.collectAsStateWithLifecycle()
    val ready by sessions.ready.collectAsStateWithLifecycle()
    val state by model.actions.collectAsStateWithLifecycle()
    var opened by remember(action) { mutableStateOf(false) }
    var previousMain by remember { mutableStateOf(roles[AccountRole.MAIN]?.id) }
    LaunchedEffect(ready, action) {
        if (ready && !opened) {
            model.openAction(action)
            opened = true
        }
    }
    LaunchedEffect(roles[AccountRole.MAIN]?.id) {
        val id = roles[AccountRole.MAIN]?.id
        if (previousMain != id) { previousMain = id; restoreMainCookies(sessions) }
    }
    LaunchedEffect(opened, state.action) {
        if (opened && model.actions.value.action == null) {
            opened = false
            onDismiss()
        }
    }
    AccountActionContent(model, accounts, onNotice = onNotice, onRemoteLoading = onRemoteLoading, onLogin = {
        opened = false
        onDismiss()
        onLogin()
    })
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AccountActionContent(
    model: AccountViewModel,
    accounts: List<Account>,
    onNotice: (String) -> Unit,
    onRemoteLoading: (Boolean) -> Unit,
    onLogin: () -> Unit,
) {
    val state by model.actions.collectAsStateWithLifecycle()
    when (state.action) {
        AccountDialogAction.SWITCH -> state.roleDraft?.let { draft ->
            AlertDialog(
                onDismissRequest = model::dismissAction,
                title = {
                    Row(verticalAlignment = Alignment.Top) {
                        Column(Modifier.weight(1f)) {
                            Text("账号切换")
                            Text("mid为0时使用匿名", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.outline)
                        }
                        TextButton(onClick = model::toggleRoleDetail, enabled = !state.loading) { Text(if (draft.quick) "详细" else "快速") }
                        IconButton(onClick = { model.dismissAction(); onLogin() }, enabled = !state.loading) { Icon(Icons.Outlined.Login, contentDescription = "登录") }
                    }
                },
                text = {
                    Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (draft.quick) {
                            Column(Modifier.selectableGroup()) {
                                AccountRadioOption("0", null, draft.roles[AccountRole.MAIN], !state.loading) { model.selectRoleDraft(it) }
                                accounts.forEach { account -> AccountRadioOption(account.mid.toString(), account.id, draft.roles[AccountRole.MAIN], !state.loading) { model.selectRoleDraft(it) } }
                            }
                        } else AccountRole.entries.forEach { role ->
                            Text(role.title, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.outline)
                            FlowRow(Modifier.selectableGroup()) {
                                AccountRadioOption("0", null, draft.roles[role], !state.loading, Modifier.padding(end = 10.dp)) { model.selectRoleDraft(it, role) }
                                accounts.forEach { account -> AccountRadioOption(account.mid.toString(), account.id, draft.roles[role], !state.loading, Modifier.padding(end = 10.dp)) { model.selectRoleDraft(it, role) } }
                            }
                        }
                        if (state.loading) CircularProgressIndicator(Modifier.size(24.dp))
                        state.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                    }
                },
                confirmButton = { TextButton(onClick = { model.confirmRoles() }, enabled = !state.loading) { Text("确定") } },
                dismissButton = { TextButton(onClick = model::dismissAction, enabled = !state.loading) { Text("取消") } },
            )
        }
        AccountDialogAction.LOGOUT -> if (!state.logoutConfirmation) {
            AlertDialog(
                onDismissRequest = model::dismissAction,
                title = { Text("选择要登出的账号uid") },
                text = {
                    Column(Modifier.verticalScroll(rememberScrollState())) {
                        accounts.forEach { account ->
                            Row(
                                Modifier.fillMaxWidth().toggleable(
                                    value = account.id in state.logoutSelection,
                                    role = Role.Checkbox,
                                    enabled = !state.loading,
                                    onValueChange = { model.toggleLogoutAccount(account.id) },
                                ),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Checkbox(checked = account.id in state.logoutSelection, onCheckedChange = null)
                                Text(account.mid.toString())
                            }
                        }
                        state.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                    }
                },
                confirmButton = { TextButton(onClick = model::confirmLogoutSelection, enabled = state.logoutSelection.isNotEmpty()) { Text("确定") } },
                dismissButton = { TextButton(onClick = model::dismissAction) { Text("取消") } },
            )
        } else {
            AlertDialog(
                onDismissRequest = model::dismissAction,
                title = { Text("提示") },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text("确认要退出以下账号登录吗\n\n${state.logoutSelection.joinToString("\n")}")
                        state.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                    }
                },
                confirmButton = {
                    Row {
                        TextButton(onClick = { model.logoutSelected(remote = false, onNotice = onNotice, onRemoteLoading = onRemoteLoading) }, enabled = !state.loading) { Text("仅登出", color = MaterialTheme.colorScheme.error) }
                        TextButton(onClick = { model.logoutSelected(remote = true, onNotice = onNotice, onRemoteLoading = onRemoteLoading) }, enabled = !state.loading) { Text("确认") }
                    }
                },
                dismissButton = { TextButton(onClick = model::dismissAction, enabled = !state.loading) { Text("点错了", color = MaterialTheme.colorScheme.outline) } },
            )
        }
        null -> Unit
    }
}

@Composable
private fun AccountRadioOption(
    label: String,
    accountId: String?,
    selected: String?,
    enabled: Boolean,
    modifier: Modifier = Modifier.fillMaxWidth(),
    onSelect: (String?) -> Unit,
) {
    Row(
        modifier.selectable(selected = selected == accountId, enabled = enabled, role = Role.RadioButton, onClick = { onSelect(accountId) }),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected = selected == accountId, onClick = null, enabled = enabled)
        Text(label)
    }
}

private fun restoreMainCookies(sessions: SessionRepository) {
    val manager = CookieManager.getInstance()
    manager.removeAllCookies {
        sessions.webViewCookies().forEach { manager.setCookie("https://www.bilibili.com", it) }
        manager.flush()
    }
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
private fun LoginWebView(sessions: SessionRepository, onCookie: (String) -> Unit, enabled: Boolean = true) {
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
    Button(onClick = { onCookie(CookieManager.getInstance().getCookie("https://www.bilibili.com").orEmpty()) }, enabled = prepared && enabled) { Text("已完成网页登录") }
}
