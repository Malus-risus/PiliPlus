package com.example.piliplus.feature.account

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccountBox
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Password
import androidx.compose.material.icons.filled.Phone
import androidx.compose.material.icons.filled.QrCode
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.outlined.Cookie
import androidx.compose.material.icons.outlined.DesktopWindows
import androidx.compose.material.icons.outlined.Login
import androidx.compose.material.icons.outlined.Smartphone
import androidx.compose.material.icons.outlined.Sms
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.autofill.ContentType
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalAutofillManager
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.contentType
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.piliplus.core.data.SessionRepository
import com.example.piliplus.core.data.SettingsRepository
import com.example.piliplus.core.designsystem.Dialog
import com.example.piliplus.core.designsystem.PiliPlusTheme
import com.example.piliplus.core.network.BiliRepository
import kotlinx.coroutines.launch

internal const val TRUST = "请务必在 PiliPlus 开源仓库等可信渠道下载安装。"
private val tabs = listOf(
    "密码" to Icons.Filled.Password, "短信" to Icons.Outlined.Sms,
    "扫码" to Icons.Filled.QrCode, "Cookie" to Icons.Outlined.Cookie,
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LoginScreen(
    sessions: SessionRepository,
    repository: BiliRepository,
    onBack: () -> Unit,
    onNotice: (String) -> Unit,
    modifier: Modifier = Modifier,
    settings: SettingsRepository? = null,
    onOpenWebView: ((Map<String, String>) -> Unit)? = null,
    initialPage: Int = 0,
) {
    val model: LoginViewModel = viewModel { LoginViewModel(sessions, repository, settings) }
    val state by model.state.collectAsStateWithLifecycle()
    val owner = LocalLifecycleOwner.current
    val notice by rememberUpdatedState(onNotice)
    val back by rememberUpdatedState(onBack)
    val autofill = LocalAutofillManager.current
    val pager = rememberPagerState(initialPage = initialPage.coerceIn(tabs.indices), pageCount = { tabs.size })
    val scope = rememberCoroutineScope()
    val focus = LocalFocusManager.current
    val configuration = LocalConfiguration.current
    val portrait = configuration.screenHeightDp > configuration.screenWidthDp
    var forgot by rememberSaveable { mutableStateOf(false) }
    var recovery by remember { mutableStateOf<Map<String, String>?>(null) }
    var returnToRoles by rememberSaveable { mutableStateOf(false) }
    var showRoles by rememberSaveable { mutableStateOf<Boolean?>(null) }
    var showPassword by rememberSaveable { mutableStateOf(false) }
    var region by rememberSaveable { mutableIntStateOf(0) }
    var username by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var phone by remember { mutableStateOf("") }
    var sms by remember { mutableStateOf("") }
    var cookie by remember { mutableStateOf("") }

    fun close() {
        model.close()
        if (returnToRoles) {
            returnToRoles = false
            showRoles = true
        } else back()
    }

    BackHandler { close() }
    LaunchedEffect(model, owner) {
        owner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            model.notices.collect { notice(it) }
        }
    }
    LaunchedEffect(pager.isScrollInProgress) {
        if (pager.isScrollInProgress) focus.clearFocus()
    }
    LifecycleStartEffect(model, pager.settledPage, state.busy, state.done) {
        val active = pager.settledPage == 2 && !state.busy && !state.done
        if (active) model.qrVisibility(true)
        onStopOrDispose { if (active) model.qrVisibility(false) }
    }
    LaunchedEffect(state.done) {
        if (state.done) {
            if (pager.currentPage == 0) autofill?.commit()
            username = ""
            password = ""
            phone = ""
            sms = ""
            cookie = ""
            if (!state.cookieNotice) notice(if (state.chooseRoles) "登录成功, 请先设置账号模式" else "登录成功")
            if (state.chooseRoles) showRoles = true else close()
        }
    }

    @Composable
    fun LoginTabs() {
        @Composable
        fun Items() {
            tabs.forEachIndexed { index, (title, icon) ->
                val select: () -> Unit = {
                    focus.clearFocus()
                    scope.launch { pager.animateScrollToPage(index) }
                }
                if (portrait) {
                    Tab(selected = index == pager.currentPage, onClick = select,
                        text = { Text(title, maxLines = 1) }, icon = { Icon(icon, null) })
                } else {
                    Tab(selected = index == pager.currentPage, onClick = select) {
                        Row(Modifier.height(48.dp).padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                            Icon(icon, null)
                            Text(" $title", style = MaterialTheme.typography.titleSmall)
                        }
                    }
                }
            }
        }
        if (portrait) PrimaryTabRow(pager.currentPage) { Items() }
        else PrimaryScrollableTabRow(pager.currentPage, edgePadding = 0.dp, divider = {}) { Items() }
    }

    Scaffold(modifier = modifier, topBar = {
        TopAppBar(
            title = {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text("登录")
                    if (!portrait) Box(Modifier.weight(1f), contentAlignment = Alignment.CenterEnd) {
                        LoginTabs()
                    }
                }
            },
            navigationIcon = { IconButton(onClick = ::close) { Icon(Icons.Filled.Close, "关闭") } },
            expandedHeight = 56.dp,
        )
    }) { padding ->
        Column(Modifier.fillMaxSize().padding(padding).consumeWindowInsets(padding).imePadding()) {
            if (portrait) LoginTabs()
            HorizontalPager(pager, Modifier.fillMaxSize(), verticalAlignment = Alignment.Top) { page ->
                Column(
                    Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 25.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Column(Modifier.widthIn(max = 625.dp).fillMaxWidth().padding(top = 20.dp),
                        horizontalAlignment = Alignment.CenterHorizontally) {
                        when (page) {
                            0 -> {
                                Text("使用账号密码登录")
                                Spacer(Modifier.height(20.dp))
                                LoginField("账号", username, { username = it }, Icons.Filled.AccountBox,
                                    Modifier.padding(horizontal = 20.dp).semantics {
                                        contentType = ContentType.PhoneNumber + ContentType.EmailAddress
                                    }, hint = "邮箱/手机号")
                                Spacer(Modifier.height(10.dp))
                                LoginField("密码", password, { password = it }, Icons.Filled.Password,
                                    Modifier.padding(horizontal = 20.dp).semantics { contentType = ContentType.Password },
                                    hide = !showPassword, keyboard = KeyboardType.Password)
                                Row(Modifier.fillMaxWidth().padding(start = 10.dp, end = 20.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Checkbox(showPassword, { showPassword = it })
                                    Text("显示密码")
                                    Spacer(Modifier.weight(1f))
                                    TextButton(onClick = { forgot = true }) { Text("忘记密码") }
                                }
                                LoginButton { model.password(username, password) }
                                Spacer(Modifier.height(20.dp))
                                LoginHint("根据 bilibili 官方登录接口规范，密码将在本地加盐、加密后传输。\n" +
                                    "盐与公钥均由官方提供；以 RSA/ECB/PKCS1Padding 方式加密。\n" +
                                    "账号密码仅用于该登录接口，不予保存；本地仅存储登录凭证。\n$TRUST")
                            }
                            1 -> {
                                Text("使用手机短信验证码登录")
                                Spacer(Modifier.height(10.dp))
                                val prefix = dialPrefixes[region]
                                SmsRow {
                                    Spacer(Modifier.width(12.dp))
                                    DialPicker(region) { region = it }
                                    Spacer(Modifier.width(14.dp))
                                    VerticalDivider(Modifier.height(24.dp), color = MaterialTheme.colorScheme.outline.copy(alpha = .5f))
                                    LoginField("手机号", phone, { phone = it }, null,
                                        Modifier.weight(1f), keyboard = KeyboardType.Number)
                                }
                                SmsRow {
                                    LoginField("验证码", sms, { sms = it }, Icons.Outlined.Sms,
                                        Modifier.weight(1f), keyboard = KeyboardType.Number, clear = false)
                                    TextButton(onClick = { model.sendSms(prefix.code, phone) }, enabled = state.cooldown == 0) {
                                        Icon(Icons.AutoMirrored.Filled.Send, null, Modifier.size(18.dp))
                                        Spacer(Modifier.width(8.dp))
                                        Text(if (state.cooldown > 0) "等待${state.cooldown}秒" else "获取验证码")
                                    }
                                }
                                Spacer(Modifier.height(20.dp))
                                LoginButton { model.sms(prefix.code, phone, sms) }
                                Spacer(Modifier.height(20.dp))
                                LoginHint("手机号仅用于 bilibili 官方发送验证码与登录接口，不予保存；\n本地仅存储登录凭证。\n$TRUST")
                            }
                            2 -> QrTab(state, model, onNotice)
                            3 -> {
                                Text("使用Cookie登录")
                                Spacer(Modifier.height(10.dp))
                                Text("使用App端Api实现的功能将不可用", Modifier.padding(horizontal = 20.dp),
                                    color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelMedium)
                                Spacer(Modifier.height(10.dp))
                                LoginField("Cookie", cookie, { cookie = it }, Icons.Outlined.Cookie,
                                    Modifier.padding(horizontal = 20.dp, vertical = 10.dp), multiline = true)
                                LoginButton { model.cookie(cookie) }
                            }
                        }
                    }
                }
            }
        }
    }
    if (forgot) ForgotPassword(onDismiss = { forgot = false }) { args ->
        forgot = false
        if (onOpenWebView != null) onOpenWebView(args) else recovery = args
    }
    recovery?.let { RecoveryPage(it) { recovery = null } }
    state.checkPhone?.let { PhoneCheckDialog(it, model) }
    state.captcha?.let { captcha ->
        key(captcha) { GeetestDialog(captcha) { result, failed -> model.captchaResult(captcha, result, failed) } }
    }
    LaunchedEffect(showRoles) {
        if (showRoles == false) {
            if (state.cookieNotice) notice("登录成功")
            close()
        }
    }
    if (showRoles == true) {
        AccountActionDialog(
            sessions, repository, AccountDialogAction.SWITCH,
            onDismiss = { showRoles = false },
            onNotice = onNotice, onRemoteLoading = {},
            onLogin = {
                showRoles = null
                returnToRoles = true
                model.close()
                region = 0
                showPassword = false
                scope.launch { pager.scrollToPage(0) }
            },
        )
    }
}

@Composable
private fun LoginButton(onClick: () -> Unit) {
    OutlinedButton(onClick = onClick) {
        Icon(Icons.Outlined.Login, null, Modifier.size(18.dp))
        Spacer(Modifier.width(8.dp))
        Text("登录")
    }
}

@Composable
internal fun LoginHint(text: String) {
    Text(text, Modifier.padding(horizontal = 20.dp), textAlign = TextAlign.Center,
        color = MaterialTheme.colorScheme.onSurface.copy(alpha = .4f), style = MaterialTheme.typography.labelSmall)
}

@Composable
private fun LoginField(
    label: String,
    value: String,
    onValue: (String) -> Unit,
    icon: ImageVector?,
    modifier: Modifier,
    hint: String? = null,
    hide: Boolean = false,
    keyboard: KeyboardType = KeyboardType.Text,
    multiline: Boolean = false,
    clear: Boolean = true,
) {
    val digits = keyboard == KeyboardType.Number
    TextField(
        value = value,
        onValueChange = { input -> onValue(if (digits) input.filter { it in '0'..'9' } else input.filterNot(Char::isWhitespace)) },
        modifier = modifier.fillMaxWidth(),
        singleLine = !multiline,
        maxLines = if (multiline) 10 else 1,
        label = { Text(label) },
        placeholder = if (hint == null) null else { { Text(hint) } },
        leadingIcon = if (icon == null) null else { { Icon(icon, null) } },
        trailingIcon = if (!clear) null else {
            { IconButton(onClick = { onValue("") }) { Icon(Icons.Filled.Clear, "清空 $label") } }
        },
        visualTransformation = if (hide) PasswordVisualTransformation() else VisualTransformation.None,
        keyboardOptions = KeyboardOptions(keyboardType = keyboard),
        colors = TextFieldDefaults.colors(
            focusedContainerColor = Color.Transparent, unfocusedContainerColor = Color.Transparent,
            focusedIndicatorColor = if (digits) Color.Transparent else MaterialTheme.colorScheme.primary,
            unfocusedIndicatorColor = if (digits) Color.Transparent else MaterialTheme.colorScheme.onSurfaceVariant,
        ),
    )
}

@Composable
private fun SmsRow(content: @Composable RowScope.() -> Unit) {
    Column(Modifier.padding(horizontal = 20.dp, vertical = 10.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, content = content)
        HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = .4f))
    }
}

@Composable
private fun DialPicker(selected: Int, onSelect: (Int) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    val prefix = dialPrefixes[selected]
    val scroll = rememberScrollState()
    val itemHeight = with(androidx.compose.ui.platform.LocalDensity.current) { 48.dp.roundToPx() }
    Box {
        Row(Modifier.clickable { expanded = true }.height(48.dp).semantics {
            contentDescription = "选择国际冠码，当前为${prefix.name}，+${prefix.code}"
        }, verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Filled.Phone, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.width(12.dp))
            Text("+${prefix.code}")
        }
        DropdownMenu(expanded, onDismissRequest = { expanded = false }, scrollState = scroll,
            modifier = Modifier.width(280.dp)) {
            LaunchedEffect(selected) { scroll.scrollTo((selected - 2).coerceAtLeast(0) * itemHeight) }
            dialPrefixes.forEachIndexed { index, item ->
                DropdownMenuItem(
                    text = { Text(item.name) },
                    trailingIcon = { Text("+${item.code}") },
                    onClick = { expanded = false; onSelect(index) },
                )
            }
        }
    }
}

@Composable
private fun ForgotPassword(onDismiss: () -> Unit, onOpen: (Map<String, String>) -> Unit) {
    Dialog(onDismissRequest = onDismiss) {
        Surface(Modifier.widthIn(min = 280.dp, max = 420.dp), shape = AlertDialogDefaults.shape,
            color = PiliPlusTheme.surfaces.dialogBackgroundColor) {
            Column(Modifier.verticalScroll(rememberScrollState()).padding(top = 24.dp, bottom = 16.dp)) {
                Text("忘记密码？", Modifier.padding(horizontal = 24.dp), style = MaterialTheme.typography.titleLarge, fontSize = 18.sp)
                Text("试试扫码、手机号登录，或选择", Modifier.padding(start = 25.dp, top = 2.dp, end = 25.dp, bottom = 10.dp))
                listOf(false, true).forEach { pc ->
                    val url = "https://passport.bilibili.com/" +
                        if (pc) "pc/passport/findPassword" else "h5-app/passport/login/findPassword"
                    ListItem(
                        headlineContent = { Text(if (pc) "找回密码（电脑版）" else "找回密码（手机版）") },
                        leadingContent = { Icon(if (pc) Icons.Outlined.DesktopWindows else Icons.Outlined.Smartphone, null) },
                        supportingContent = { Text(url) },
                        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                        modifier = Modifier.clickable {
                            onOpen(buildMap {
                                put("url", url)
                                put("type", "url")
                                put("pageTitle", "忘记密码")
                                if (pc) put("uaType", "pc")
                            })
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun PhoneCheckDialog(phone: String, model: LoginViewModel) {
    var code by remember { mutableStateOf("") }
    Dialog(onDismissRequest = model::dismissCheck) {
        Surface(Modifier.widthIn(min = 280.dp, max = 420.dp), shape = AlertDialogDefaults.shape,
            color = PiliPlusTheme.surfaces.dialogBackgroundColor) {
            Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 16.dp),
                horizontalAlignment = Alignment.CenterHorizontally) {
                Spacer(Modifier.height(18.dp))
                Text("本次登录需要验证您的手机号", fontSize = 18.sp, textAlign = TextAlign.Center)
                Spacer(Modifier.height(12.dp))
                Text(phone, fontSize = 18.sp)
                TextField(
                    value = code, onValueChange = { code = it },
                    textStyle = MaterialTheme.typography.bodyMedium.copy(fontSize = 15.sp, textAlign = TextAlign.Center),
                    placeholder = { Text("请输入短信验证码", Modifier.fillMaxWidth(), fontSize = 15.sp, textAlign = TextAlign.Center) },
                    trailingIcon = { IconButton(onClick = { code = "" }, modifier = Modifier.size(32.dp)) { Icon(Icons.Filled.Clear, "清空验证码") } },
                    colors = TextFieldDefaults.colors(focusedContainerColor = Color.Transparent, unfocusedContainerColor = Color.Transparent),
                    singleLine = true,
                )
                Row(Modifier.fillMaxWidth().padding(vertical = 12.dp), horizontalArrangement = Arrangement.End) {
                    TextButton(onClick = model::sendCheck) { Text("发送验证码") }
                    TextButton(onClick = model::dismissCheck) { Text("取消", color = MaterialTheme.colorScheme.outline) }
                    TextButton(onClick = { model.verifyCheck(code) }) { Text("确认") }
                }
            }
        }
    }
}
