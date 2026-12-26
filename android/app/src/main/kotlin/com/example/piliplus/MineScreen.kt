package com.example.piliplus

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.outlined.Message
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.SwitchAccount
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PlainTooltip
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TooltipBox
import androidx.compose.material3.TooltipDefaults
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.rememberTooltipState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.piliplus.core.data.ThemeMode
import com.example.piliplus.core.designsystem.Dialog
import com.example.piliplus.core.designsystem.PiliPlusTheme
import com.example.piliplus.feature.account.AccountActionDialog
import com.example.piliplus.feature.account.AccountDialogAction
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun MineScreen(
    graph: AppGraph,
    navigate: (String, Map<String, String>) -> Unit,
    onBack: () -> Unit = { navigate("back", emptyMap()) },
    showBackBtn: Boolean = false,
    bars: RootBarState? = null,
    bottomNavigation: Boolean = true,
    header: RootHeaderState = RootHeaderState(),
    onMessage: () -> Unit = { navigate("whisper", emptyMap()) },
    onNotice: (String) -> Unit = {},
    onRemoteLoading: (Boolean) -> Unit = {},
) {
    val model: MineViewModel = viewModel { MineViewModel(graph.mine) }
    val state by model.state.collectAsStateWithLifecycle()
    val preferences by model.preferences.collectAsStateWithLifecycle()
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val currentNavigate by rememberUpdatedState(navigate)
    val notice by rememberUpdatedState(onNotice)
    LaunchedEffect(model, lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            model.resumed()
            launch { model.notices.collect { notice(it) } }
            launch {
                model.navigation.collect { (tab, target) ->
                    model.leaving(tab)
                    currentNavigate(target.route, target.args)
                }
            }
        }
    }

    val density = LocalDensity.current.density
    val scroll = if (bars != null && !showBackBtn && bottomNavigation && preferences.hideTabBar) {
        val connection = remember(bars, density, preferences.barHideType) {
            rootScrollConnection(bars, density, true, preferences.barHideType == 1, collapseHeader = false)
        }
        Modifier.nestedScroll(connection)
    } else Modifier
    val safe = if (showBackBtn) Modifier.windowInsetsPadding(
        WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal),
    ) else Modifier
    val images = MineImages(preferences.int("defaultPicQa", 10), preferences.long("reduceLuxColor", 0xffffffffL))
    val profile = state.profile
    Surface(Modifier.fillMaxSize()) {
        Column(safe.fillMaxSize()) {
            MineHeader(
                if (showBackBtn) onBack else null, RootTab.HOME.id !in preferences.navigationTabs,
                header.copy(loggedIn = profile != null), preferences.msgBadgeMode, onMessage, graph.history.replyHistoryEnabled,
                preferences.themeMode, model::cycleTheme, state.anonymous, model::togglePrivacy,
                onSwitch = { model.switchAccount(true) }, navigate = { navigate(it, emptyMap()) },
            )
            PullToRefreshBox(state.refreshing, model::refresh, scroll.fillMaxSize()) {
                LazyColumn(Modifier.fillMaxSize()) {
                    item("profile") {
                        MineIdentity(profile, state.stats, images, navigate)
                        MineActions(profile != null) { navigate(it, emptyMap()) }
                    }
                    model.tabs.forEach { tab ->
                        val section = state.sections[tab] ?: return@forEach
                        if (section.cards.isEmpty() && section.error == null) return@forEach
                        item("mine-${profile?.mid}-$tab") {
                            MineShelf(
                                tab, section, images,
                                onDetail = {
                                    model.leaving(tab)
                                    navigate(tab.route, emptyMap())
                                },
                                onRefresh = { model.refresh(tab) },
                                onMore = { model.more(tab) },
                                onOpen = { model.open(tab, it) },
                            )
                        }
                    }
                    item("bottom") {
                        Spacer(Modifier.windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom))
                            .height(100.dp))
                    }
                }
            }
        }
    }
    if (state.switching) {
        AccountActionDialog(
            graph.sessions, graph.repository, AccountDialogAction.SWITCH,
            onDismiss = { model.switchAccount(false) }, onNotice = onNotice, onRemoteLoading = onRemoteLoading,
            onLogin = {
                model.addingAccount()
                navigate("loginPage", emptyMap())
            },
        )
    }
    state.privacy?.let { MinePrivacyBanner(it, model::choosePrivacy) }
    if (state.resolving) {
        Dialog(onDismissRequest = model::cancelResolution) {
            Column(
                Modifier.background(PiliPlusTheme.surfaces.dialogBackgroundColor, RoundedCornerShape(15.dp))
                    .padding(horizontal = 30.dp, vertical = 20.dp),
                horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(20.dp),
            ) {
                CircularProgressIndicator(Modifier.size(48.dp).padding(4.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text("资源获取中", color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
}

@Composable
internal fun MineHeader(
    back: (() -> Unit)?,
    showSearch: Boolean,
    header: RootHeaderState,
    badgeMode: Int,
    onMessage: () -> Unit,
    showReplies: Boolean,
    mode: ThemeMode,
    cycleTheme: () -> Unit,
    anonymous: Boolean,
    togglePrivacy: () -> Unit,
    onSwitch: () -> Unit,
    navigate: (String) -> Unit,
) {
    val next = when (mode.mineNext) {
        ThemeMode.LIGHT -> "浅色"
        ThemeMode.DARK -> "深色"
        ThemeMode.SYSTEM -> "跟随系统"
    }
    val color = MaterialTheme.colorScheme.onSurfaceVariant
    Layout(
        modifier = Modifier.fillMaxWidth().padding(vertical = 10.dp),
        content = {
            Box {
                if (back != null) MineButton("返回", back, Modifier.padding(start = 8.dp).size(48.dp)) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, null)
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                if (showSearch) {
                    MineButton("搜索", { navigate("search") }) {
                        Icon(Icons.Default.Search, null, Modifier.size(22.dp), tint = color)
                    }
                    if (header.loggedIn) RootMessageButton(header, badgeMode, onMessage) else Spacer(Modifier.width(0.dp))
                }
                if (showReplies) MineButton("评论记录", { navigate("myReply") }) {
                    Icon(Icons.Outlined.Message, null, Modifier.size(22.dp), tint = color)
                }
                MineButton(if (anonymous) "退出无痕模式" else "进入无痕模式", togglePrivacy) {
                    MineGlyph(if (anonymous) 0xf05f9 else 0xf0075, 22, color)
                }
                MineButton("切换账号", onSwitch) {
                    Icon(Icons.Outlined.SwitchAccount, null, Modifier.size(22.dp), tint = color)
                }
                MineButton("切换至${next}主题", cycleTheme) {
                    MineGlyph(when (mode) {
                        ThemeMode.LIGHT -> 0xf0599
                        ThemeMode.DARK -> 0xf0594
                        ThemeMode.SYSTEM -> 0xf050e
                    }, 22, color)
                }
                MineButton("设置", { navigate("settings") }, Modifier.testTag("profile-settings")) {
                    Icon(Icons.Outlined.Settings, null, Modifier.size(22.dp), tint = color)
                }
                Spacer(Modifier.width(16.dp))
            }
        },
    ) { children, constraints ->
        val left = children[0].measure(Constraints())
        val right = children[1].measure(Constraints())
        val width = constraints.maxWidth
        val height = maxOf(left.height, right.height)
        val scale = (width.toFloat() / (left.width + right.width)).coerceAtMost(1f)
        layout(width, height) {
            left.placeWithLayer(0, (height - left.height) / 2) {
                transformOrigin = androidx.compose.ui.graphics.TransformOrigin(0f, .5f)
                scaleX = scale
                scaleY = scale
            }
            right.placeWithLayer(width - right.width, (height - right.height) / 2) {
                transformOrigin = androidx.compose.ui.graphics.TransformOrigin(1f, .5f)
                scaleX = scale
                scaleY = scale
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun MineButton(
    label: String,
    click: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    TooltipBox(
        positionProvider = TooltipDefaults.rememberPlainTooltipPositionProvider(),
        tooltip = { PlainTooltip { Text(label) } }, state = rememberTooltipState(),
    ) {
        Box(
            modifier.size(40.dp).clip(CircleShape).clickable(role = Role.Button, onClick = click)
                .semantics { contentDescription = label },
            contentAlignment = Alignment.Center,
        ) { content() }
    }
}

@Composable
internal fun MinePrivacyBanner(mode: MinePrivacy, choose: (Boolean) -> Unit) {
    val entering = mode == MinePrivacy.ENTER
    val colors = MaterialTheme.colorScheme
    Popup(alignment = Alignment.BottomCenter, properties = PopupProperties(
        focusable = false, dismissOnClickOutside = false, clippingEnabled = false,
    )) {
        Column(
            Modifier.fillMaxWidth().background(colors.secondaryContainer)
                .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom))
                .padding(vertical = 15.dp, horizontal = 20.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                MineGlyph(if (entering) 0xf05f9 else 0xf0075, 20, colors.onSurface)
                Text(if (entering) "已进入无痕模式" else "已退出无痕模式",
                    style = MaterialTheme.typography.titleMedium, color = colors.onSurface)
            }
            if (entering) {
                Spacer(Modifier.height(10.dp))
                Text(
                    "搜索不携带身份信息\n不产生查询或播放记录\n点赞等其它操作不受影响\n" +
                        "播放进度信息跟随视频取流\n上次观看分p信息跟随主账号\n(前往隐私设置了解详情)",
                    style = MaterialTheme.typography.bodySmall, color = colors.onSurface,
                )
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                    TextButton(onClick = { choose(true) }) { Text("保存为永久", color = colors.onSecondaryContainer) }
                    Spacer(Modifier.width(10.dp))
                    TextButton(onClick = { choose(false) }) { Text("仅本次（默认）", color = colors.onSecondaryContainer) }
                }
            }
        }
    }
}
