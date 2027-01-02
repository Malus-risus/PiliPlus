package com.example.piliplus.feature.settings

import android.content.res.Configuration
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.outlined.Comment
import androidx.compose.material.icons.outlined.Explore
import androidx.compose.material.icons.outlined.Extension
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Logout
import androidx.compose.material.icons.outlined.PrivacyTip
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Style
import androidx.compose.material.icons.outlined.SwitchAccount
import androidx.compose.material.icons.outlined.TouchApp
import androidx.compose.material.icons.outlined.VideoSettings
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.piliplus.core.data.AppPreferences
import com.example.piliplus.core.data.LocalHistoryRepository
import com.example.piliplus.core.data.SessionRepository
import com.example.piliplus.core.data.SettingDescriptor
import com.example.piliplus.core.data.SettingsCatalog
import com.example.piliplus.core.data.SettingsRepository
import com.example.piliplus.core.designsystem.AlertDialog
import com.example.piliplus.core.network.BiliRepository
import com.example.piliplus.feature.account.AccountActionDialog
import com.example.piliplus.feature.account.AccountDialogAction
import kotlinx.coroutines.CoroutineScope
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    settings: SettingsRepository,
    history: LocalHistoryRepository,
    onBack: () -> Unit,
    onAccount: () -> Unit,
    onOpenTool: (String) -> Unit = {},
    modifier: Modifier = Modifier,
    sessions: SessionRepository? = null,
    operationScope: CoroutineScope? = null,
    onLogout: (() -> Unit)? = null,
    repository: BiliRepository? = null,
    onNotice: ((String) -> Unit)? = null,
    onRemoteLoading: ((Boolean) -> Unit)? = null,
    onClearLogs: (() -> Unit)? = null,
    initialRoute: String? = null,
) {
    val context = LocalContext.current
    val factory = remember(context.applicationContext, settings, sessions, operationScope, repository) {
        object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T {
                require(modelClass.isAssignableFrom(SettingsViewModel::class.java))
                return SettingsViewModel(context.applicationContext, settings, sessions, operationScope, repository) as T
            }
        }
    }
    val model: SettingsViewModel = viewModel(factory = factory)
    val state by model.state.collectAsStateWithLifecycle()
    val preferences by settings.preferences.collectAsStateWithLifecycle()
    val storageError by settings.storageError.collectAsStateWithLifecycle()
    val accounts by model.sessions.accounts.collectAsStateWithLifecycle()
    val isPortrait = LocalConfiguration.current.orientation != Configuration.ORIENTATION_LANDSCAPE
    var selectedCategory by rememberSaveable { mutableStateOf("privacySetting") }
    val startSearch = initialRoute?.removePrefix("/") == SETTINGS_SEARCH_ROUTE
    var page by rememberSaveable { mutableStateOf(SETTINGS_SEARCH_ROUTE.takeIf { startSearch }) }
    var detail by rememberSaveable { mutableStateOf(settingsDetailRoute(initialRoute)) }
    val pages = rememberSaveableStateHolder()
    var editingId by rememberSaveable { mutableStateOf<String?>(null) }
    var pendingSslConfirmation by remember { mutableStateOf<SettingDescriptor?>(null) }
    var accountAction by rememberSaveable { mutableStateOf<AccountDialogAction?>(null) }
    var remoteLoading by remember { mutableStateOf(false) }
    val navigation = SettingsNavigationState(selectedCategory, page, detail)
    val backToRoot: () -> Unit = {
        if (settingsDetailRoute(initialRoute) != null || (startSearch && detail == null)) {
            onBack()
        } else {
            (detail ?: page)?.let(pages::removeState)
            val next = navigation.back()
            detail = next.detail
            page = next.page
        }
    }
    val showNotice: (String) -> Unit = onNotice ?: { Toast.makeText(context, it, Toast.LENGTH_SHORT).show() }
    val change: (SettingDescriptor, JsonElement) -> Unit = { descriptor, value ->
        if (descriptor.key == "badCertificateCallback" && value == JsonPrimitive(true)) {
            pendingSslConfirmation = descriptor
        } else model.set(descriptor, value)
    }
    val edit: (SettingDescriptor) -> Unit = { descriptor ->
        if (descriptor.key == "buvid") {
            model.refreshBuvidTargets { editingId = settingId(descriptor) }
        } else editingId = settingId(descriptor)
    }
    val open: (String) -> Unit = { route ->
        val next = navigation.open(route, isPortrait)
        selectedCategory = next.selectedCategory
        page = next.page
        detail = next.detail
    }
    val openTool: (String) -> Unit = { route ->
        when (settingsDialogRoute(route)) {
            PROXY_ROUTE -> state.catalog.firstOrNull { it.key == "enableSystemProxy" }?.let { editingId = settingId(it) }
            DYNAMIC_PERIOD_ROUTE -> state.catalog.firstOrNull { it.key == "checkDynamic" }?.let { editingId = settingId(it) }
            QUICK_FAV_ROUTE -> model.openQuickFav()
            else -> if (settingsDetailRoute(route) != null) open(route) else onOpenTool(route)
        }
    }
    LaunchedEffect(state.messageId) {
        state.message?.let {
            showNotice(it)
            model.consumeMessage(state.messageId)
        }
    }
    BackHandler(enabled = page != null || detail != null, onBack = backToRoot)

    pages.SaveableStateProvider(detail ?: page ?: "settings") {
    when (val currentPage = detail ?: page) {
        COLOR_ROUTE -> ColorSelectScreen(preferences, model, backToRoot, modifier)
        FONT_ROUTE -> FontSizeSelectScreen(settings, backToRoot, showNotice, modifier, onRemoteLoading)
        DISPLAY_ROUTE -> DisplayModeScreen(model, backToRoot, modifier)
        SPEED_ROUTE -> PlaySpeedSetScreen(PlaySpeedState.from(preferences), model, backToRoot, modifier)
        SETTINGS_SEARCH_ROUTE -> SettingsSearchScreen(
            state.catalog, preferences, backToRoot, change, edit, openTool, modifier,
        )
        ABOUT_ROUTE -> AboutScreen(
            settings = settings, sessions = model.sessions, history = history, onBack = backToRoot,
            onOpenTool = openTool, onClearLogs = onClearLogs, modifier = modifier,
        )
        "webdavSetting" -> WebDavScreen(
            settings, backToRoot, model.operationScope, modifier = modifier,
        )
        null -> Scaffold(
            modifier = modifier,
            contentWindowInsets = WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal),
            topBar = {
                SettingsAppBar(navigation.title(isPortrait), onBack)
            },
        ) { padding ->
            val contentModifier = Modifier.fillMaxSize().padding(padding).consumeWindowInsets(padding)
            val list: @Composable (Modifier) -> Unit = { listModifier ->
                SettingsRootList(
                    selected = selectedCategory.takeIf { navigation.isSplit(isPortrait) },
                    loggedIn = accounts.isNotEmpty(),
                    onSelect = open,
                    onSearch = { page = navigation.search().page },
                    onSwitchAccount = { accountAction = AccountDialogAction.SWITCH },
                    onLogout = { if (onLogout != null) onLogout() else accountAction = AccountDialogAction.LOGOUT },
                    error = storageError ?: state.catalogError,
                    modifier = listModifier,
                )
            }
            if (navigation.isSplit(isPortrait)) {
                Row(contentModifier) {
                    list(Modifier.fillMaxHeight().fillMaxWidth(SETTINGS_LEFT_FRACTION))
                    VerticalDivider(
                        Modifier.fillMaxHeight(), thickness = 1.dp,
                        color = MaterialTheme.colorScheme.outline.copy(alpha = 0.1f),
                    )
                    Box(Modifier.weight(1f).fillMaxHeight()) {
                        when (selectedCategory) {
                            ABOUT_ROUTE -> AboutScreen(
                                settings, model.sessions, history, backToRoot, openTool, onClearLogs,
                                showTopBar = false,
                            )
                            "webdavSetting" -> WebDavScreen(
                                settings, backToRoot, model.operationScope, showTopBar = false,
                            )
                            else -> CommonSettingScreen(
                                selectedCategory, state.catalog, preferences, backToRoot,
                                change, edit, openTool, showTopBar = false,
                            )
                        }
                    }
                }
            } else list(contentModifier)
        }
        else -> CommonSettingScreen(
            currentPage, state.catalog, preferences, backToRoot,
            change, edit, openTool, modifier = modifier,
        )
    }
    }

    state.catalog.firstOrNull { settingId(it) == editingId }?.let { descriptor ->
        // A restored dialog ID alone cannot identify the accounts from the original editor.
        if (descriptor.key == "buvid" && state.deviceIds == null) {
            LaunchedEffect(Unit) { editingId = null }
            return@let
        }
        SettingEditor(
            descriptor, settingValue(descriptor, preferences),
            onDismiss = { editingId = null },
            onSave = { value -> model.set(descriptor, value) {
                editingId = null
                if (descriptor.key in setOf("reduceLuxColor", "springDescription")) model.showMessage("设置成功")
                if (descriptor.model == "getBanWordModel") model.showMessage("已保存")
            } },
            onReset = { model.reset(descriptor) {
                editingId = null
                if (descriptor.key == "reduceLuxColor") model.showMessage("设置成功")
                if (descriptor.key == "springDescription") model.showMessage("重置成功，重启生效")
            } },
            preferences = preferences,
            onNotice = showNotice,
            onSaveFields = { fields, done -> model.setFields(fields, done) },
            buvidTargets = state.buvidTargets,
            onSaveBuvid = { targets -> model.saveBuvid(targets) { editingId = null } },
        )
    }
    state.quickFavFolders?.let { folders ->
        QuickFavDialog(
            folders,
            preferences.long("quickFavId").takeIf { it > 0 },
            onDismiss = model::dismissQuickFav,
            onSelect = { id ->
                model.dismissQuickFav()
                model.setFields(
                    mapOf<String, JsonElement>("quickFavId" to if (id == null) JsonNull else JsonPrimitive(id)),
                ) { showNotice("设置成功") }
            },
        )
    }
    pendingSslConfirmation?.let { descriptor ->
        AlertDialog(
            onDismissRequest = { pendingSslConfirmation = null },
            title = { Text("确定禁用 SSL 证书验证？") },
            text = { Text("禁用容易受到中间人攻击") },
            confirmButton = {
                androidx.compose.material3.TextButton(onClick = {
                    pendingSslConfirmation = null
                    model.set(descriptor, JsonPrimitive(true))
                }) { Text("确定") }
            },
            dismissButton = {
                androidx.compose.material3.TextButton(onClick = { pendingSslConfirmation = null }) { Text("取消") }
            },
        )
    }
    accountAction?.let { action ->
        AccountActionDialog(
            sessions = model.sessions, repository = model.repository, action = action,
            onDismiss = { accountAction = null },
            onNotice = showNotice,
            onRemoteLoading = { loading ->
                if (onRemoteLoading != null) onRemoteLoading(loading) else remoteLoading = loading
            },
            onLogin = onAccount,
        )
    }
    if (remoteLoading) {
        AlertDialog(
            onDismissRequest = {},
            text = { Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) { CircularProgressIndicator() } },
            confirmButton = {},
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SettingsAppBar(title: String, onBack: () -> Unit, actions: @Composable RowScope.() -> Unit = {}) {
    TopAppBar(
        title = { Text(title) },
        actions = actions,
        navigationIcon = {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
            }
        },
        expandedHeight = 56.dp,
    )
}

@Composable
private fun SettingsRootList(
    selected: String?,
    loggedIn: Boolean,
    onSelect: (String) -> Unit,
    onSearch: () -> Unit,
    onSwitchAccount: () -> Unit,
    onLogout: () -> Unit,
    error: String?,
    modifier: Modifier,
) {
    LazyColumn(modifier.navigationBarsPadding()) {
        item {
            Surface(
                color = MaterialTheme.colorScheme.inverseOnSurface,
                shape = RoundedCornerShape(50),
                modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 8.dp)
                    .clickable(onClick = onSearch),
            ) {
                Row(Modifier.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = androidx.compose.foundation.layout.Arrangement.Center) {
                    Icon(Icons.Outlined.Search, contentDescription = null, modifier = Modifier.size(18.dp))
                    Text(" 搜索", Modifier.padding(start = 0.dp))
                }
            }
        }
        error?.let { item { Text(it, Modifier.padding(16.dp), color = MaterialTheme.colorScheme.error) } }
        items(settingsRootItems(loggedIn), key = { it.route }) { category ->
            SettingsRootRow(
                category.route, category.title, category.subtitle, selected == category.route,
                onClick = {
                    when (category.route) {
                        "switchAccount" -> onSwitchAccount()
                        "logout" -> onLogout()
                        else -> onSelect(category.route)
                    }
                },
            )
        }
    }
}

@Composable
private fun SettingsRootRow(
    route: String,
    title: String,
    subtitle: String? = null,
    selected: Boolean = false,
    onClick: () -> Unit,
) {
    ListItem(
        headlineContent = { Text(title, style = MaterialTheme.typography.titleMedium) },
        supportingContent = subtitle?.let { { Text(it, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.outline) } },
        leadingContent = { SettingsCategoryIcon(route) },
        colors = ListItemDefaults.colors(
            containerColor = if (selected) MaterialTheme.colorScheme.inverseOnSurface else Color.Transparent,
        ),
        modifier = Modifier.clickable(onClick = onClick),
    )
}

@Composable
private fun SettingsCategoryIcon(route: String) {
    when (route) {
        "dmSetting" -> SettingsCustomIcon('\uE803')
        "dynSetting" -> SettingsCustomIcon('\uE80B')
        "webdavSetting" -> SettingsMdiIcon(0xf164c)
        else -> Icon(
            when (route) {
                "privacySetting" -> Icons.Outlined.PrivacyTip
                "recommendSetting" -> Icons.Outlined.Explore
                "videoSetting" -> Icons.Outlined.VideoSettings
                "playSetting" -> Icons.Outlined.TouchApp
                "replySetting" -> Icons.Outlined.Comment
                "styleSetting" -> Icons.Outlined.Style
                "extraSetting" -> Icons.Outlined.Extension
                "switchAccount" -> Icons.Outlined.SwitchAccount
                "logout" -> Icons.Outlined.Logout
                else -> Icons.Outlined.Info
            },
            contentDescription = null,
        )
    }
}

@Composable
private fun CommonSettingScreen(
    category: String,
    catalog: List<SettingDescriptor>,
    preferences: AppPreferences,
    onBack: () -> Unit,
    onChange: (SettingDescriptor, JsonElement) -> Unit,
    onEdit: (SettingDescriptor) -> Unit,
    onOpenTool: (String) -> Unit,
    modifier: Modifier = Modifier,
    showTopBar: Boolean = true,
) {
    Scaffold(
        modifier = modifier,
        contentWindowInsets = WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal),
        topBar = { if (showTopBar) SettingsAppBar(SettingsCatalog.title(category), onBack) },
    ) { padding ->
        androidx.compose.runtime.key(category) {
            LazyColumn(Modifier.fillMaxSize().padding(padding).navigationBarsPadding()) {
                settingRows(SettingsCatalog.categoryItems(catalog, category), preferences, onChange, onEdit, onOpenTool)
            }
        }
    }
}
