package com.example.piliplus.feature.browse

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.CheckBox
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.outlined.CheckBoxOutlineBlank
import androidx.compose.material3.AlertDialogDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.piliplus.core.designsystem.AlertDialog
import com.example.piliplus.core.designsystem.BiliColors
import com.example.piliplus.core.designsystem.Dialog
import com.example.piliplus.core.designsystem.PiliPlusTheme
import com.example.piliplus.core.network.BiliEndpoints
import com.example.piliplus.core.network.BiliRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

private const val FANS_MEDAL_PAGE_SIZE = 20
private const val CLOSE_SPACE_MEDAL_KEY = "close_space_medal"
private const val ONLY_SHOW_WEARING_KEY = "only_show_wearing"
private const val BLOCKED_WALL_NOTICE = "需先开启\"个人空间公开显示佩戴的粉丝勋章\""

internal data class FansMedalInfo(
    val intimacy: Int,
    val nextIntimacy: Int,
    val todayFeed: Int,
    val dayLimit: Int,
    val wearingStatus: Int,
)

internal data class FansMedalItem(
    val id: Long,
    val name: String,
    val level: Int,
    val ruid: Long,
    val colorStart: String,
    val colorText: String,
    val medal: FansMedalInfo,
    val anchorName: String,
    val roomId: Long?,
)

internal data class FansMedalPage(
    val items: List<FansMedalItem>,
    val totalNumber: Int?,
    val hasMore: Boolean?,
)

internal data class FansMedalConfig(
    val closeSpaceMedal: Boolean = false,
    val onlyShowWearing: Boolean = false,
)

internal object FansMedalParser {
    fun page(data: JsonObject): FansMedalPage {
        val special = entries(data, "special_list")
        val regular = entries(data, "list")
        val items = if (special.isNotEmpty()) special + regular else regular
        val total = (data["total_number"] as? JsonPrimitive)?.contentOrNull?.toIntOrNull()
        return FansMedalPage(items.map(::item), total, data.obj("page_info").flag("has_more"))
    }

    fun item(raw: JsonObject): FansMedalItem {
        val medal = required(raw, "medal")
        val anchor = required(raw, "anchor_info")
        val uinfo = required(raw, "uinfo_medal")
        val id = uinfo.str("id").toLongOrNull() ?: 0L
        val ruid = firstPositive(uinfo, "ruid") ?: firstPositive(anchor, "ruid", "uid", "mid") ?: 0L
        val roomId = firstPositive(anchor, "room_id", "roomid", "roomId")
            ?: firstPositive(raw, "room_id", "roomid", "roomId")
        return FansMedalItem(
            id = id,
            name = firstText(uinfo.str("name"), "粉丝勋章"),
            level = uinfo.str("level").toIntOrNull() ?: 0,
            ruid = ruid,
            colorStart = uinfo.str("v2_medal_color_start"),
            colorText = uinfo.str("v2_medal_color_text"),
            medal = FansMedalInfo(
                intimacy = medal.str("intimacy").toIntOrNull() ?: 0,
                nextIntimacy = medal.str("next_intimacy").toIntOrNull() ?: 0,
                todayFeed = medal.str("today_feed").toIntOrNull() ?: 0,
                dayLimit = medal.str("day_limit").toIntOrNull() ?: 0,
                wearingStatus = medal.str("wearing_status").toIntOrNull() ?: 0,
            ),
            anchorName = firstText(anchor.str("nick_name"), anchor.str("uname"), "主播"),
            roomId = roomId,
        )
    }

    private fun entries(data: JsonObject, key: String): List<JsonObject> = when (val value = data[key]) {
        null, JsonNull -> emptyList()
        is JsonArray -> value.map { it as? JsonObject ?: throw IllegalArgumentException("粉丝勋章响应 ${key} 条目格式错误") }
        else -> emptyList()
    }

    private fun required(data: JsonObject, key: String): JsonObject =
        data[key] as? JsonObject ?: throw IllegalArgumentException("粉丝勋章响应 ${key} 格式错误")

    private fun firstPositive(data: JsonObject, vararg keys: String): Long? =
        keys.firstNotNullOfOrNull { key -> data.str(key).toLongOrNull()?.takeIf { it > 0 } }
}

private fun parseFansMedalConfig(data: JsonObject): FansMedalConfig {
    val configs = data.obj("configs")
    return FansMedalConfig(
        closeSpaceMedal = configs.obj(CLOSE_SPACE_MEDAL_KEY).str("status").toIntOrNull() == 1,
        onlyShowWearing = configs.obj(ONLY_SHOW_WEARING_KEY).str("status").toIntOrNull() == 1,
    )
}

internal data class FansMedalState(
    val items: List<FansMedalItem> = emptyList(),
    val count: Int? = null,
    val loading: Boolean = true,
    val refreshing: Boolean = false,
    val loadingMore: Boolean = false,
    val error: String? = null,
    val notice: String? = null,
    val pendingDelete: FansMedalItem? = null,
    val deleteChecked: Boolean = false,
    val pendingDeleteSnackbar: FansMedalItem? = null,
    val config: FansMedalConfig? = null,
    val configLoading: Boolean = false,
    val configLoadFailed: Boolean = false,
    val showSettings: Boolean = false,
)

internal fun FansMedalState.shouldDismissLivePicker(): Boolean =
    !loading && (error != null || items.isEmpty() || configLoadFailed)

internal class FansMedalViewModel(private val repository: BiliRepository) : ViewModel() {
    private val mutableState = MutableStateFlow(FansMedalState())
    val state = mutableState.asStateFlow()
    private var page = 1
    private var ended = false
    private var loadJob: Job? = null

    init {
        refresh()
    }

    fun refresh() {
        loadJob?.cancel()
        page = 1
        ended = false
        val hasItems = mutableState.value.items.isNotEmpty()
        mutableState.update {
            it.copy(loading = !hasItems, refreshing = hasItems, loadingMore = false, error = null)
        }
        loadJob = viewModelScope.launch {
            try {
                val result = fetch(1)
                page = if (result.items.isEmpty()) 1 else 2
                ended = result.items.isEmpty() || (result.totalNumber?.let { result.items.size >= it } == true)
                mutableState.update {
                    it.copy(items = result.items, count = result.totalNumber, loading = false, refreshing = false, error = null)
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                mutableState.update {
                    it.copy(loading = false, refreshing = false, error = failure.fansMedalMessage("加载失败，请重试"))
                }
            }
        }
    }

    fun loadMore() {
        val current = mutableState.value
        if (current.loading || current.refreshing || current.loadingMore || ended) return
        val next = page
        mutableState.update { it.copy(loadingMore = true) }
        loadJob = viewModelScope.launch {
            try {
                val result = fetch(next)
                if (result.items.isEmpty()) {
                    ended = true
                    mutableState.update { it.copy(loadingMore = false) }
                    return@launch
                }
                val merged = mutableState.value.items + result.items
                page = next + 1
                ended = result.totalNumber?.let { merged.size >= it } == true
                mutableState.update { old ->
                    old.copy(items = old.items + result.items, count = result.totalNumber, loadingMore = false)
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                mutableState.update { it.copy(loadingMore = false) }
            }
        }
    }

    fun wear(item: FansMedalItem) = changeWearing(item, wear = true)

    fun takeOff(item: FansMedalItem) = changeWearing(item, wear = false)

    fun toggleWearing(item: FansMedalItem, onChanged: (Long?) -> Unit) =
        changeWearing(item, wear = item.medal.wearingStatus != 1, onChanged = onChanged)

    private fun changeWearing(item: FansMedalItem, wear: Boolean, onChanged: (Long?) -> Unit = {}) {
        if (wear && item.id <= 0L) {
            notice("勋章信息无效")
            return
        }
        viewModelScope.launch {
            try {
                if (wear) {
                    repository.wearFansMedal(item.id)
                } else {
                    repository.api.post(BiliEndpoints.takeOffFansMedal, mapOf("target_id" to 0, "room_id" to 0))
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                notice(failure.fansMedalMessage(if (wear) "佩戴失败" else "取消佩戴失败"))
                return@launch
            }
            ensureActive()
            mutableState.update { old ->
                val previouslyWorn = if (wear) old.items.indexOfFirst { it.medal.wearingStatus == 1 } else -1
                old.copy(items = old.items.mapIndexed { index, current ->
                    val status = when {
                        current.id == item.id -> if (wear) 1 else 0
                        index == previouslyWorn -> 0
                        else -> current.medal.wearingStatus
                    }
                    if (status == current.medal.wearingStatus) current else current.copy(medal = current.medal.copy(wearingStatus = status))
                })
            }
            onChanged(if (wear) item.id else null)
        }
    }

    fun delete(item: FansMedalItem) {
        if (item.id <= 0L) {
            notice("勋章信息无效")
            return
        }
        viewModelScope.launch {
            try {
                repository.api.post(BiliEndpoints.delFansMedal, mapOf("medal_id" to item.id))
                mutableState.update { old -> old.copy(items = old.items.filterNot { it.id == item.id }) }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                notice(failure.fansMedalMessage("删除失败"))
            }
        }
    }

    fun requestDelete(item: FansMedalItem) {
        mutableState.update { it.copy(pendingDelete = item, deleteChecked = false) }
    }

    fun dismissDelete() {
        mutableState.update { it.copy(pendingDelete = null, deleteChecked = false) }
    }

    fun setDeleteChecked(value: Boolean) {
        mutableState.update { if (it.pendingDelete == null) it else it.copy(deleteChecked = value) }
    }

    fun toggleDeleteChecked() {
        mutableState.update { if (it.pendingDelete == null) it else it.copy(deleteChecked = !it.deleteChecked) }
    }

    fun confirmDelete() {
        val current = mutableState.value
        val item = current.pendingDelete ?: return
        if (!current.deleteChecked) return
        mutableState.update { it.copy(pendingDelete = null, deleteChecked = false, pendingDeleteSnackbar = item) }
    }

    fun resolveDeleteSnackbar(cancelled: Boolean) {
        val item = mutableState.value.pendingDeleteSnackbar ?: return
        mutableState.update { it.copy(pendingDeleteSnackbar = null) }
        if (!cancelled) delete(item)
    }

    fun openSettings() {
        val current = mutableState.value
        if (current.config != null) {
            mutableState.update { it.copy(showSettings = true) }
            return
        }
        if (current.configLoading) return
        mutableState.update { it.copy(configLoading = true, configLoadFailed = false) }
        viewModelScope.launch {
            try {
                val config = parseFansMedalConfig(repository.api.get(BiliEndpoints.liveConfigPlugs))
                mutableState.update { it.copy(config = config, configLoading = false, showSettings = true) }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                mutableState.update {
                    it.copy(
                        configLoading = false,
                        configLoadFailed = true,
                        showSettings = false,
                        notice = failure.fansMedalMessage("加载展示设置失败"),
                    )
                }
            }
        }
    }

    fun dismissSettings() {
        mutableState.update { it.copy(showSettings = false) }
    }

    fun setPublicSpace(enabled: Boolean) {
        updateConfig(CLOSE_SPACE_MEDAL_KEY, !enabled)
    }

    fun setWallShowAll(showAll: Boolean) {
        if (mutableState.value.config?.closeSpaceMedal == true) {
            notice(BLOCKED_WALL_NOTICE)
            return
        }
        updateConfig(ONLY_SHOW_WEARING_KEY, !showAll)
    }

    private fun updateConfig(key: String, status: Boolean) {
        viewModelScope.launch {
            try {
                repository.api.post(
                    BiliEndpoints.liveEditPlugs,
                    mapOf("key" to key, "status" to if (status) 1 else 0),
                )
                mutableState.update { old ->
                    val config = old.config ?: return@update old
                    val next = when (key) {
                        CLOSE_SPACE_MEDAL_KEY -> config.copy(closeSpaceMedal = status)
                        ONLY_SHOW_WEARING_KEY -> config.copy(onlyShowWearing = status)
                        else -> config
                    }
                    old.copy(config = next)
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                notice(failure.fansMedalMessage("保存展示设置失败"))
            }
        }
    }

    fun clearNotice() {
        mutableState.update { it.copy(notice = null) }
    }

    private suspend fun fetch(pageNumber: Int): FansMedalPage =
        FansMedalParser.page(
            repository.api.get(
                BiliEndpoints.fansMedalPanel,
                mapOf("page" to pageNumber, "page_size" to FANS_MEDAL_PAGE_SIZE),
            ),
        )

    private fun notice(message: String) {
        mutableState.update { it.copy(notice = message) }
    }

    companion object {
        fun factory(repository: BiliRepository): ViewModelProvider.Factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T {
                require(modelClass.isAssignableFrom(FansMedalViewModel::class.java))
                return FansMedalViewModel(repository) as T
            }
        }
    }
}

private fun Throwable.fansMedalMessage(fallback: String): String =
    message?.takeIf(String::isNotBlank) ?: fallback

// shortcut: fan-medal panel items do not always carry room_id, so fall back to the anchor's member space until a room lookup endpoint is wired.
internal fun fansMedalDestination(item: FansMedalItem): Pair<String, Map<String, String>>? =
    item.roomId?.takeIf { it > 0 }?.let { "live" to mapOf("roomId" to it.toString()) }
        ?: item.ruid.takeIf { it > 0 }?.let { "member" to mapOf("mid" to it.toString()) }

internal fun parseFansMedalColor(raw: String, medalBackground: Boolean): Color {
    val hex = raw.trim().removePrefix("#")
    val value = hex.toLongOrNull(16) ?: return if (medalBackground) Color(0xFFFB7299) else Color.White
    return if (medalBackground && hex.length == 8) {
        Color(
            red = ((value shr 24) and 0xFF).toInt(),
            green = ((value shr 16) and 0xFF).toInt(),
            blue = ((value shr 8) and 0xFF).toInt(),
            alpha = (value and 0xFF).toInt(),
        )
    } else {
        Color((0xFF000000L or value).toInt())
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FansMedalScreen(
    repository: BiliRepository,
    onBack: () -> Unit,
    navigate: (String, Map<String, String>) -> Unit,
    onNotice: (String) -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val factory = remember(repository) { FansMedalViewModel.factory(repository) }
    val model: FansMedalViewModel = viewModel(
        key = "fans-medal:${System.identityHashCode(repository)}",
        factory = factory,
    )
    val state by model.state.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    BackHandler(onBack = onBack)

    LaunchedEffect(state.notice) {
        state.notice?.let { message ->
            onNotice(message)
            model.clearNotice()
        }
    }
    val pendingDelete = state.pendingDeleteSnackbar
    LaunchedEffect(pendingDelete) {
        if (pendingDelete != null) {
            val result = snackbar.showSnackbar(
                message = "即将删除",
                actionLabel = "取消删除",
                withDismissAction = true,
                duration = SnackbarDuration.Short,
            )
            model.resolveDeleteSnackbar(result == SnackbarResult.ActionPerformed)
        }
    }

    Scaffold(
        modifier = modifier,
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = {
            TopAppBar(
                title = { Text("粉丝勋章" + (state.count?.let { "(${it})" } ?: "")) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                    }
                },
                actions = {
                    IconButton(onClick = model::openSettings) {
                        Icon(Icons.Filled.Settings, contentDescription = "展示设置")
                    }
                    Spacer(Modifier.width(16.dp))
                },
            )
        },
    ) { padding ->
        PullToRefreshBox(
            isRefreshing = state.refreshing,
            onRefresh = { model.refresh() },
            modifier = Modifier.fillMaxSize().padding(padding),
        ) {
            when {
                state.loading -> Box(Modifier.fillMaxSize()) {
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                }
                state.error != null || state.items.isEmpty() -> LazyColumn(Modifier.fillMaxSize()) {
                    item { BrowseFeedError(state.error) { model.refresh() } }
                }
                else -> LazyColumn(
                    Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(bottom = 16.dp),
                ) {
                    item { FansMedalHeader() }
                    itemsIndexed(
                        items = state.items,
                        key = { index, item -> "${item.id}:${item.ruid}:${index}" },
                    ) { index, item ->
                        val row = index + 1
                        val dark = MaterialTheme.colorScheme.surface.luminance() < 0.5f
                        val rowBackground = if (row % 2 == 1) {
                            if (dark) MaterialTheme.colorScheme.surfaceContainerHigh else MaterialTheme.colorScheme.surfaceContainer
                        } else {
                            Color.Transparent
                        }
                        FansMedalRow(
                            item = item,
                            background = rowBackground,
                            navigate = navigate,
                            onWear = model::wear,
                            onTakeOff = model::takeOff,
                            onDelete = model::requestDelete,
                        )
                        if (index == state.items.lastIndex) {
                            LaunchedEffect(state.items.size, state.count) { model.loadMore() }
                        }
                    }
                    if (state.loadingMore) {
                        item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
                    }
                }
            }
        }
    }

    state.pendingDelete?.let { item ->
        FansMedalDeleteDialog(
            item = item,
            checked = state.deleteChecked,
            onCheckedChange = model::setDeleteChecked,
            onDismiss = model::dismissDelete,
            onConfirm = model::confirmDelete,
        )
    }
    if (state.showSettings) {
        state.config?.let { config ->
            FansMedalSettingsDialog(
                config = config,
                onPublicSpaceChange = model::setPublicSpace,
                onWallShowAllChange = model::setWallShowAll,
                onDismiss = model::dismissSettings,
            )
        }
    }
}

/** The live room hosts this picker in its dark theme and supplies its MAIN repository. */
@Composable
fun LiveMedalPicker(
    repository: BiliRepository,
    onChanged: (Long?) -> Unit,
    onManage: () -> Unit,
    onDismiss: () -> Unit,
    onNotice: (String) -> Unit,
) {
    // Closing this picker must cancel its work without leaving a ViewModel in the host store.
    val store = remember(repository) { ViewModelStore() }
    var model by remember(store) { mutableStateOf<FansMedalViewModel?>(null) }
    DisposableEffect(store) {
        model = ViewModelProvider.create(store, FansMedalViewModel.factory(repository))[FansMedalViewModel::class]
        onDispose { store.clear() }
    }
    val picker = model ?: return
    val state by picker.state.collectAsStateWithLifecycle()
    val latestChanged by rememberUpdatedState(onChanged)
    val latestDismiss by rememberUpdatedState(onDismiss)
    val latestNotice by rememberUpdatedState(onNotice)
    var dismissed by remember(store) { mutableStateOf(false) }
    val dismiss: () -> Unit = {
        if (!dismissed) {
            dismissed = true
            store.clear()
            latestDismiss()
        }
    }
    if (dismissed) return
    val shouldDismiss = state.shouldDismissLivePicker()
    LaunchedEffect(state.notice, shouldDismiss) {
        state.notice?.let {
            picker.clearNotice()
            latestNotice(it)
        }
        if (shouldDismiss) dismiss()
    }
    when {
        shouldDismiss || state.loading || state.configLoading -> Unit
        state.showSettings -> state.config?.let { config ->
            FansMedalSettingsDialog(
                config = config,
                onPublicSpaceChange = picker::setPublicSpace,
                onWallShowAllChange = picker::setWallShowAll,
                onDismiss = dismiss,
                live = true,
            )
        }
        else -> LiveMedalListDialog(
            items = state.items,
            onLoadMore = picker::loadMore,
            onToggle = { item -> picker.toggleWearing(item) { latestChanged(it) } },
            onSettings = picker::openSettings,
            onManage = {
                dismiss()
                onManage()
            },
            onDismiss = dismiss,
        )
    }
}

@Composable
private fun LiveMedalListDialog(
    items: List<FansMedalItem>,
    onLoadMore: () -> Unit,
    onToggle: (FansMedalItem) -> Unit,
    onSettings: () -> Unit,
    onManage: () -> Unit,
    onDismiss: () -> Unit,
) {
    val window = LocalConfiguration.current
    val width = (window.screenWidthDp.dp - 80.dp).coerceIn(0.dp, 380.dp)
    val height = (window.screenHeightDp.dp - 48.dp).coerceIn(0.dp, 420.dp)
    Dialog(onDismiss, DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(
            modifier = Modifier.width(width).heightIn(max = height),
            shape = AlertDialogDefaults.shape,
            color = PiliPlusTheme.surfaces.dialogBackgroundColor,
        ) {
            Column(Modifier.padding(top = 24.dp, bottom = 10.dp)) {
                Text(
                    "我的粉丝勋章",
                    Modifier.padding(horizontal = 24.dp).semantics { heading() },
                    style = MaterialTheme.typography.titleLarge.copy(fontSize = 18.sp),
                )
                Spacer(Modifier.size(10.dp))
                LazyColumn(Modifier.weight(1f, fill = false).fillMaxWidth().selectableGroup()) {
                    itemsIndexed(items, key = { index, item -> "${item.id}:${item.ruid}:$index" }) { index, item ->
                        val selected = item.medal.wearingStatus == 1
                        Row(
                            Modifier.fillMaxWidth().selectable(selected = selected, role = Role.RadioButton) { onToggle(item) }
                                .heightIn(min = 48.dp).padding(start = 16.dp, end = 24.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            RadioButton(selected = selected, onClick = null, modifier = Modifier.size(32.dp))
                            Spacer(Modifier.width(16.dp))
                            Box(Modifier.widthIn(min = 60.dp), contentAlignment = Alignment.CenterStart) {
                                FansMedalBadge(item, vertical = 3.dp)
                            }
                            Spacer(Modifier.width(10.dp))
                            Text(item.anchorName, fontSize = 14.sp)
                        }
                        if (index == items.lastIndex) LaunchedEffect(items.size) { onLoadMore() }
                    }
                }
                Row(Modifier.fillMaxWidth().padding(horizontal = 24.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                    LiveMedalDialogAction("展示设置", onSettings)
                    LiveMedalDialogAction("勋章管理", onManage)
                }
            }
        }
    }
}

@Composable
private fun LiveMedalDialogAction(label: String, onClick: () -> Unit) {
    Text(
        label,
        Modifier.clickable(role = Role.Button, onClick = onClick).padding(vertical = 8.dp),
        color = MaterialTheme.colorScheme.primary,
        style = MaterialTheme.typography.bodyMedium,
    )
}

@Composable
private fun FansMedalHeader() {
    val color = MaterialTheme.colorScheme.onSurfaceVariant
    Row(
        Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.weight(5f), contentAlignment = Alignment.CenterStart) {
            Text("勋章", fontSize = 13.sp, color = color)
        }
        Text("主播呢称", Modifier.weight(6f), fontSize = 13.sp, color = color)
        Text("累计", Modifier.weight(3f), fontSize = 13.sp, color = color)
        Text("获得", Modifier.weight(3f), fontSize = 13.sp, color = color)
        Text("操作", Modifier.weight(5f), fontSize = 13.sp, color = color)
    }
}

@Composable
private fun FansMedalRow(
    item: FansMedalItem,
    background: Color,
    navigate: (String, Map<String, String>) -> Unit,
    onWear: (FansMedalItem) -> Unit,
    onTakeOff: (FansMedalItem) -> Unit,
    onDelete: (FansMedalItem) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Row(
        Modifier.fillMaxWidth().background(background).padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.weight(5f), contentAlignment = Alignment.CenterStart) {
            FansMedalBadge(item, horizontal = 6.dp, vertical = 4.dp)
        }
        Text(
            text = item.anchorName,
            modifier = Modifier.weight(6f).clickable {
                fansMedalDestination(item)?.let { navigate(it.first, it.second) }
            }.padding(vertical = 12.dp),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            fontSize = 13.sp,
        )
        Text(
            text = "${item.medal.intimacy}/${shortCount(item.medal.nextIntimacy.toLong())}",
            modifier = Modifier.weight(3f),
            fontSize = 13.sp,
            color = colors.outline,
            maxLines = 1,
        )
        Text(
            text = "${item.medal.todayFeed}/${shortCount(item.medal.dayLimit.toLong())}",
            modifier = Modifier.weight(3f),
            fontSize = 13.sp,
            color = colors.outline,
            maxLines = 1,
        )
        Box(Modifier.weight(5f), contentAlignment = Alignment.CenterStart) {
            if (item.medal.wearingStatus == 1) {
                FansMedalAction("取消佩戴", BiliColors.linkBlue) { onTakeOff(item) }
            } else {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    FansMedalAction("佩戴", BiliColors.linkPurple) { onWear(item) }
                    FansMedalAction("删除", BiliColors.linkOrange) { onDelete(item) }
                }
            }
        }
    }
}

@Composable
private fun FansMedalBadge(
    item: FansMedalItem,
    horizontal: Dp = 6.dp,
    vertical: Dp = 4.dp,
    modifier: Modifier = Modifier,
) {
    val background = parseFansMedalColor(item.colorStart, medalBackground = true)
    val foreground = parseFansMedalColor(item.colorText, medalBackground = false)
    Text(
        text = buildAnnotatedString {
            append(item.name)
            withStyle(SpanStyle(fontWeight = FontWeight.Bold)) {
                append(" ")
                append(item.level.toString())
            }
        },
        modifier = modifier.clip(RoundedCornerShape(10.dp)).background(background).padding(horizontal = horizontal, vertical = vertical),
        color = foreground,
        fontSize = 10.sp,
        lineHeight = 10.sp,
        maxLines = 1,
    )
}

@Composable
private fun FansMedalAction(label: String, color: Color, onClick: () -> Unit) {
    Text(
        text = label,
        modifier = Modifier
            .clip(RoundedCornerShape(4.dp))
            .border(1.dp, color.copy(alpha = 0.6f), RoundedCornerShape(4.dp))
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 3.dp, vertical = 2.dp),
        color = color,
        fontSize = 12.sp,
        lineHeight = 12.sp,
        maxLines = 1,
    )
}

@Composable
private fun FansMedalSettingRow(
    title: String,
    subtitle: String? = null,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().toggleable(value = checked, role = Role.Switch, onValueChange = onCheckedChange).padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, fontSize = 14.sp)
            if (subtitle != null) Text(subtitle, style = MaterialTheme.typography.bodySmall)
        }
        Spacer(Modifier.width(12.dp))
        Switch(checked = checked, onCheckedChange = null)
    }
}

@Composable
private fun FansMedalDeleteDialog(
    item: FansMedalItem,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("删除粉丝勋章须知") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("粉丝勋章:  ", fontSize = 13.sp, color = colors.onSurfaceVariant)
                    FansMedalBadge(item)
                    Spacer(Modifier.width(12.dp))
                    Text("主播:  ", fontSize = 13.sp, color = colors.onSurfaceVariant)
                    Text(item.anchorName, fontWeight = FontWeight.Bold)
                }
                Text(
                    "确认删除后，该粉丝勋章将从「我的勋章」中删除，该粉丝勋章的所有升级进度将会清零，同时将失去该粉丝勋章目前相关的所有权益，包括特权礼物、榜单排行等，删除后不可恢复。请勾选须知，阅读10秒，谨慎操作。",
                    fontSize = 13.sp,
                    color = colors.onSurfaceVariant,
                )
                Row(
                    Modifier.toggleable(value = checked, role = Role.Checkbox, onValueChange = onCheckedChange),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        imageVector = if (checked) Icons.Filled.CheckBox else Icons.Outlined.CheckBoxOutlineBlank,
                        contentDescription = null,
                        modifier = Modifier.size(20.dp),
                        tint = if (checked) colors.primary else colors.outline,
                    )
                    Text("已知晓", color = if (checked) colors.primary else colors.outline)
                }
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消", color = colors.outline) } },
        confirmButton = { TextButton(onClick = onConfirm, enabled = checked) { Text("确认删除") } },
    )
}

@Composable
private fun FansMedalSettingsDialog(
    config: FansMedalConfig,
    onPublicSpaceChange: (Boolean) -> Unit,
    onWallShowAllChange: (Boolean) -> Unit,
    onDismiss: () -> Unit,
    live: Boolean = false,
) {
    if (live) {
        Dialog(onDismiss) {
            Surface(shape = AlertDialogDefaults.shape, color = PiliPlusTheme.surfaces.dialogBackgroundColor) {
                Column(Modifier.widthIn(min = 280.dp, max = 420.dp).width(IntrinsicSize.Max)
                    .verticalScroll(rememberScrollState()).padding(top = 24.dp, bottom = 12.dp)) {
                    Text(
                        "展示设置",
                        Modifier.padding(start = 24.dp, end = 24.dp, bottom = 8.dp).semantics { heading() },
                        style = MaterialTheme.typography.titleLarge.copy(fontSize = 18.sp),
                    )
                    Column(Modifier.padding(horizontal = 16.dp)) { FansMedalSettingsRows(config, onPublicSpaceChange, onWallShowAllChange) }
                }
            }
        }
    } else {
        AlertDialog(
            onDismissRequest = onDismiss,
            title = { Text("展示设置") },
            text = { Column { FansMedalSettingsRows(config, onPublicSpaceChange, onWallShowAllChange) } },
            confirmButton = {},
        )
    }
}

@Composable
private fun FansMedalSettingsRows(
    config: FansMedalConfig,
    onPublicSpaceChange: (Boolean) -> Unit,
    onWallShowAllChange: (Boolean) -> Unit,
) {
    FansMedalSettingRow(
        title = "个人空间公开显示佩戴的粉丝勋章",
        checked = !config.closeSpaceMedal,
        onCheckedChange = onPublicSpaceChange,
    )
    FansMedalSettingRow(
        title = "勋章墙公开显示所有的粉丝勋章",
        subtitle = "关闭后，勋章墙仅显示佩戴中的勋章",
        checked = !config.closeSpaceMedal && !config.onlyShowWearing,
        onCheckedChange = onWallShowAllChange,
    )
}
