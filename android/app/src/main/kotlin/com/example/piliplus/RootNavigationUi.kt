package com.example.piliplus

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.PathEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.clickable
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.NotificationsNone
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.BiasAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.piliplus.feature.browse.BrowseAvatarImage
import com.example.piliplus.feature.browse.BrowseScrollAction
import com.example.piliplus.feature.settings.R as SettingsResources
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch

/** IDs are the source NavigationBarType ordinals, independent of their visible position. */
internal enum class RootTab(val id: Int, val route: String, val label: String, val tag: String) {
    HOME(0, "home", "首页", "nav-home"),
    DYNAMICS(1, "dynamic", "动态", "nav-dynamics"),
    MINE(2, "profile", "我的", "nav-profile");
}

internal fun initialRootTabId(ids: List<Int>, defaultId: Int): Int =
    defaultId.takeIf { it in ids } ?: ids.first()

internal enum class RootBackAction { FIRST_TAB, PLATFORM_HOME }

internal fun rootBackAction(ids: List<Int>, selectedId: Int, directExit: Boolean): RootBackAction =
    if (!directExit && selectedId != ids.first()) RootBackAction.FIRST_TAB else RootBackAction.PLATFORM_HOME

internal fun rootReselectAction(previousMs: Long?, nowMs: Long): BrowseScrollAction =
    if (previousMs != null && nowMs - previousMs < 500) BrowseScrollAction.REFRESH
    else BrowseScrollAction.TOP_OR_REFRESH

internal val emphasizedBarEasing by lazy {
    PathEasing(Path().apply {
        moveTo(0f, 0f)
        cubicTo(.05f, 0f, .133333f, .06f, .166666f, .4f)
        cubicTo(.208333f, .82f, .25f, 1f, 1f, 1f)
    })
}

/** Shared offset matches the original 0..52dp clamp for the Home header and bottom bar. */
@Stable
internal class RootBarState {
    var offset by mutableFloatStateOf(0f)
        private set
    var shown by mutableStateOf(true)
        private set

    fun drag(deltaDp: Float): Float {
        val before = offset
        offset = (offset - deltaDp).coerceIn(0f, 52f)
        return before - offset
    }

    fun direction(delta: Float) {
        if (delta != 0f) shown = delta > 0f
    }

    fun reset() {
        offset = 0f
        shown = true
    }
}

internal fun rootScrollConnection(
    bars: RootBarState,
    density: Float,
    enabled: Boolean,
    synchronize: Boolean,
    collapseHeader: Boolean,
): NestedScrollConnection = object : NestedScrollConnection {
    override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
        if (!enabled || source != NestedScrollSource.UserInput || !synchronize || !collapseHeader) return Offset.Zero
        return Offset(0f, bars.drag(available.y / density) * density)
    }

    override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
        if (!enabled || source != NestedScrollSource.UserInput) return Offset.Zero
        val delta = consumed.y.takeIf { it != 0f } ?: available.y
        if (synchronize) {
            if (!collapseHeader) bars.drag(delta / density)
            else if (available.y != 0f) bars.drag(available.y / density)
        } else {
            bars.direction(delta)
        }
        return Offset.Zero
    }
}

internal data class RootHeaderState(
    val loggedIn: Boolean,
    val avatarUrl: String = "",
    val searchHint: String = "",
    val unreadMessages: String? = null,
)

@Composable
internal fun RootAvatar(state: RootHeaderState, onMine: () -> Unit) {
    if (state.loggedIn) {
        Box(
            Modifier.size(34.dp).clickable(role = Role.Button, onClick = onMine)
                .semantics { contentDescription = "我的" },
            contentAlignment = Alignment.Center,
        ) {
            if (state.avatarUrl.isNotBlank()) BrowseAvatarImage(state.avatarUrl, Modifier.fillMaxSize())
            else Icon(Icons.Default.Person, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
        }
    } else {
        IconButton(
            onClick = onMine,
            modifier = Modifier.size(38.dp).background(MaterialTheme.colorScheme.onInverseSurface, RoundedCornerShape(50)),
        ) {
            Icon(Icons.Default.Person, contentDescription = "点击登录", modifier = Modifier.size(22.dp), tint = MaterialTheme.colorScheme.primary)
        }
    }
}

@Composable
internal fun RootMessageButton(state: RootHeaderState, badgeMode: Int, onMessage: () -> Unit) {
    if (!state.loggedIn) return
    IconButton(onClick = onMessage) {
        if (badgeMode != 0 && state.unreadMessages != null) {
            BadgedBox(badge = { if (badgeMode == 2) Badge { Text(state.unreadMessages) } else Badge() }) {
                Icon(Icons.Default.NotificationsNone, contentDescription = "消息")
            }
        } else Icon(Icons.Default.NotificationsNone, contentDescription = "消息")
    }
}

@Composable
private fun RootTabIcon(tab: RootTab, selected: Boolean, sizeDp: Int = 24) {
    if (tab == RootTab.DYNAMICS) {
        val font = remember { FontFamily(Font(SettingsResources.font.custom_icon)) }
        Text(
            text = if (selected) "\uE80A" else "\uE80B",
            fontFamily = font, fontSize = sizeDp.sp, lineHeight = sizeDp.sp,
            modifier = Modifier.size(sizeDp.dp),
        )
    } else {
        Icon(
            imageVector = when (tab) {
                RootTab.HOME -> if (selected) Icons.Filled.Home else Icons.Outlined.Home
                else -> if (selected) Icons.Filled.Person else Icons.Outlined.Person
            },
            contentDescription = null, modifier = Modifier.size(sizeDp.dp),
        )
    }
}

@Composable
internal fun RootBottomNavigation(
    tabs: List<RootTab>,
    selectedId: Int,
    material3: Boolean,
    floating: Boolean,
    onSelect: (RootTab) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (tabs.size <= 1) return
    if (floating) {
        val bottomInset = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
        Box(modifier.padding(bottom = maxOf(8.dp, bottomInset)), contentAlignment = Alignment.Center) {
            FloatingRootNavigation(tabs, selectedId, onSelect)
        }
    } else if (material3) {
        NavigationBar(modifier.testTag("root-navigation")) {
            tabs.forEach { tab ->
                NavigationBarItem(
                    selected = selectedId == tab.id,
                    onClick = { onSelect(tab) },
                    icon = { RootTabIcon(tab, selectedId == tab.id) },
                    label = { Text(tab.label) },
                    modifier = Modifier.testTag(tab.tag),
                )
            }
        }
    } else {
        Surface(modifier.testTag("root-navigation"), color = MaterialTheme.colorScheme.surface) {
            Row(
                Modifier.padding(WindowInsets.navigationBars.asPaddingValues()).height(56.dp).selectableGroup(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                tabs.forEach { tab ->
                    val selected = selectedId == tab.id
                    val color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                    Column(
                        Modifier.weight(1f).fillMaxHeight().testTag(tab.tag)
                            .selectable(selected, role = Role.Tab, onClick = { onSelect(tab) }),
                        verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        androidx.compose.runtime.CompositionLocalProvider(androidx.compose.material3.LocalContentColor provides color) {
                            RootTabIcon(tab, selected, 16)
                            Text(tab.label, fontSize = 12.sp)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun FloatingRootNavigation(tabs: List<RootTab>, selectedId: Int, onSelect: (RootTab) -> Unit) {
    val colors = MaterialTheme.colorScheme
    val density = LocalDensity.current
    val labelDensity = remember(density) {
        if (density.fontScale > 1.3f) Density(density.density, 1.3f) else density
    }
    val dark = colors.surface.luminanceForNavigation() < .5f
    val border = if (dark) Color(0x08FFFFFF) else Color(0x08000000)
    val indicator = if (dark) Color(0x15FFFFFF) else Color(0x10000000)
    Row(
        Modifier.width((86 * tabs.size).dp).height(64.dp)
            .background(colors.surfaceContainer, FloatingNavigationShape)
            .border(1.dp, border, FloatingNavigationShape).padding(4.dp)
            .testTag("root-navigation").selectableGroup(),
    ) {
        tabs.forEach { tab ->
            val selected = selectedId == tab.id
            val selection = remember { Animatable(if (selected) 1f else 0f) }
            val opacity = remember { Animatable(if (selected) 1f else 0f) }
            LaunchedEffect(selected) {
                val target = if (selected) 1f else 0f
                coroutineScope {
                    launch {
                        if (selection.value != target) {
                            val remainingDuration = (500f * abs(target - selection.value)).roundToInt()
                            selection.animateTo(target, tween(remainingDuration, easing = LinearEasing))
                        }
                    }
                    launch {
                        if (opacity.targetValue != target) {
                            opacity.snapTo(1f - target)
                            opacity.animateTo(target, tween(100, easing = LinearEasing))
                        }
                    }
                }
            }
            Box(
                Modifier.weight(1f).fillMaxHeight().testTag(tab.tag)
                    .selectable(selected, role = Role.Tab, onClick = { onSelect(tab) }),
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    Modifier.fillMaxSize().graphicsLayer {
                        val progress = selection.value
                        scaleX = if (progress == 0f) 0f else .5f + .5f * emphasizedBarEasing.transform(progress)
                        alpha = opacity.value
                    }.background(indicator, RoundedCornerShape(50)),
                )
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                    androidx.compose.runtime.CompositionLocalProvider(
                        androidx.compose.material3.LocalContentColor provides if (selected) colors.onSecondaryContainer else colors.onSurfaceVariant,
                    ) { RootTabIcon(tab, selected) }
                    CompositionLocalProvider(LocalDensity provides labelDensity) {
                        Text(tab.label, Modifier.padding(top = 2.dp), style = MaterialTheme.typography.labelMedium,
                            color = if (selected) colors.onSurface else colors.onSurfaceVariant)
                    }
                }
            }
        }
    }
}

private fun Color.luminanceForNavigation(): Float = .2126f * red + .7152f * green + .0722f * blue


@Composable
internal fun RootSideNavigation(
    tabs: List<RootTab>,
    selectedId: Int,
    hideLabels: Boolean,
    tabletDrawer: Boolean,
    header: RootHeaderState,
    messageBadgeMode: Int,
    onSelect: (RootTab) -> Unit,
    onMine: () -> Unit,
    onMessage: () -> Unit,
    onSearch: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val width = if (tabletDrawer && tabs.size > 1 && !hideLabels) 130.dp else 80.dp
    Column(
        modifier.width(width).fillMaxHeight().padding(top = if (tabletDrawer && tabs.size > 1) 25.dp else 12.dp)
            .testTag("root-navigation"),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        val leading: @Composable () -> Unit = {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                RootAvatar(header, onMine)
                Spacer(Modifier.height(8.dp))
                RootMessageButton(header, messageBadgeMode, onMessage)
                IconButton(onClick = onSearch) { Icon(Icons.Default.Search, contentDescription = "搜索") }
            }
        }
        if (tabletDrawer && tabs.size > 1) {
            Box(Modifier.weight(4f), contentAlignment = Alignment.TopCenter) { leading() }
            Column(Modifier.weight(5f).selectableGroup(), verticalArrangement = Arrangement.Top) {
                tabs.forEach { tab ->
                    val selected = selectedId == tab.id
                    Row(
                        Modifier.padding(horizontal = 12.dp, vertical = 5.dp)
                            .height(56.dp).width(width - 24.dp).testTag(tab.tag)
                            .background(if (selected) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent,
                                RoundedCornerShape(if (hideLabels) 12.dp else 16.dp))
                            .selectable(selected, role = Role.Tab, onClick = { onSelect(tab) })
                            .padding(horizontal = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = if (hideLabels) Arrangement.Center else Arrangement.spacedBy(12.dp),
                    ) {
                        RootTabIcon(tab, selected)
                        if (!hideLabels) Text(tab.label, style = MaterialTheme.typography.labelLarge, maxLines = 1)
                        else Box(Modifier.semantics { contentDescription = tab.label })
                    }
                }
            }
        } else {
            leading()
            if (tabs.size > 1) Box(Modifier.weight(1f).selectableGroup(), contentAlignment = BiasAlignment(0f, .5f)) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    tabs.forEach { tab ->
                        NavigationRailItem(
                            selected = selectedId == tab.id, onClick = { onSelect(tab) },
                            icon = { RootTabIcon(tab, selectedId == tab.id) },
                            label = if (hideLabels) null else { { Text(tab.label) } },
                            alwaysShowLabel = !hideLabels && selectedId == tab.id,
                            modifier = Modifier.testTag(tab.tag),
                        )
                    }
                }
            }
        }
    }
}

