package com.example.piliplus.feature.browse

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.piliplus.core.network.ApiException
import com.example.piliplus.core.network.BiliEndpoints
import com.example.piliplus.core.network.BiliHttp
import com.example.piliplus.core.network.BiliRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.intOrNull

internal data class SpaceSettingItem(
    val name: String,
    val key: String,
    val value: Int?,
    val isReverse: Boolean = false,
) {
    val boolVal: Boolean get() = if (isReverse) value == 0 else value == 1

    fun withChecked(checked: Boolean): SpaceSettingItem = copy(
        value = when {
            isReverse -> if (checked) 0 else 1
            checked -> 1
            else -> 0
        },
    )
}

internal data class SpaceSettingPrivacy(
    val list1: List<SpaceSettingItem>,
    val list2: List<SpaceSettingItem>,
    val list3: List<SpaceSettingItem>,
) {
    val allItems: List<SpaceSettingItem> get() = list1 + list2 + list3

    fun withChecked(key: String, checked: Boolean): SpaceSettingPrivacy = copy(
        list1 = list1.withChecked(key, checked),
        list2 = list2.withChecked(key, checked),
        list3 = list3.withChecked(key, checked),
    )
}

private fun List<SpaceSettingItem>.withChecked(key: String, checked: Boolean): List<SpaceSettingItem> =
    map { item -> if (item.key == key) item.withChecked(checked) else item }

internal fun parseSpaceSettingPrivacy(data: JsonObject): SpaceSettingPrivacy? {
    val privacy = data["privacy"]?.takeUnless { it == JsonNull } ?: return null
    val json = privacy as? JsonObject ?: throw ApiException(-32700, "空间设置响应格式错误", data)
    fun value(key: String): Int? {
        val element = json[key] ?: return null
        if (element == JsonNull) return null
        return (element as? JsonPrimitive)?.takeUnless { it.isString }?.intOrNull
            ?: throw ApiException(-32700, "空间设置响应 $key 格式错误", json)
    }
    return SpaceSettingPrivacy(
        list1 = listOf(
            SpaceSettingItem("公开我的收藏", "fav_video", value("fav_video")),
            SpaceSettingItem("公开我的追番追剧", "bangumi", value("bangumi")),
            SpaceSettingItem("公开我的追漫", "comic", value("comic")),
            SpaceSettingItem("公开最近投币的视频", "coins_video", value("coins_video")),
            SpaceSettingItem("公开最近点赞的视频", "likes_video", value("likes_video")),
            SpaceSettingItem("公开最近玩过的游戏", "played_game", value("played_game")),
            SpaceSettingItem("公开拥有的粉丝装扮", "dress_up", value("dress_up")),
            SpaceSettingItem("公开我的关注列表", "disable_following", value("disable_following"), isReverse = true),
            SpaceSettingItem("公开我的粉丝列表", "disable_show_fans", value("disable_show_fans"), isReverse = true),
        ),
        list2 = listOf(
            SpaceSettingItem("公开佩戴的粉丝勋章", "close_space_medal", value("close_space_medal"), isReverse = true),
            SpaceSettingItem("勋章墙公开显示所有粉丝勋章", "only_show_wearing", value("only_show_wearing"), isReverse = true),
            SpaceSettingItem("公开学校信息", "disable_show_school", value("disable_show_school"), isReverse = true),
        ),
        list3 = listOf(
            SpaceSettingItem("投稿视频列表中展现直播回放", "live_playback", value("live_playback")),
            SpaceSettingItem("投稿视频列表中展现包月充电专属视频", "charge_video", value("charge_video")),
            SpaceSettingItem("投稿视频列表中展现课堂视频", "lesson_video", value("lesson_video")),
        ),
    )
}

internal fun spaceSettingPayload(privacy: SpaceSettingPrivacy): Map<String, Int?> =
    privacy.allItems.associate { it.key to it.value }

internal fun spaceSettingDiff(
    before: SpaceSettingPrivacy,
    after: SpaceSettingPrivacy,
): Map<String, Int?> {
    val previous = before.allItems.associate { it.key to it.value }
    val current = after.allItems.associate { it.key to it.value }
    return buildMap<String, Int?> {
        for (key in previous.keys + current.keys) {
            if (previous[key] != current[key]) put(key, current[key])
        }
    }
}

private fun spaceSettingMid(repository: BiliRepository): Long {
    val url = BiliHttp.apiBaseUrl + BiliEndpoints.spaceSetting
    val cookie = repository.api.session.bind(url).cookieHeader(url).orEmpty()
    return cookie.split(';').mapNotNull { entry ->
        val separator = entry.indexOf('=')
        if (separator < 0) null else entry.substring(0, separator).trim() to entry.substring(separator + 1).trim()
    }.firstOrNull { (name, _) -> name.equals("DedeUserID", ignoreCase = true) }?.second?.toLongOrNull() ?: 0L
}

private fun spaceSettingCsrf(repository: BiliRepository): String {
    val url = BiliHttp.apiBaseUrl + BiliEndpoints.spaceSettingMod
    return repository.api.session.bind(url).csrfFor(url).orEmpty()
}

// Leave-save must outlive the popped screen and its ViewModel.
private val spaceSettingSaveScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

internal data class SpaceSettingState(
    val loading: Boolean = true,
    val privacy: SpaceSettingPrivacy? = null,
    val error: String? = null,
    val modified: Boolean = false,
)

internal class SpaceSettingViewModel(
    private val repository: BiliRepository,
) : ViewModel() {
    private val mutableState = MutableStateFlow(SpaceSettingState())
    val state = mutableState.asStateFlow()
    private var original: SpaceSettingPrivacy? = null
    private var submitted = false
    private var noticeHandler: (String) -> Unit = {}
    private var loadJob: Job? = null

    init {
        load()
    }

    fun load() {
        if (loadJob?.isActive == true) return
        original = null
        submitted = false
        mutableState.update { it.copy(loading = true, privacy = null, error = null, modified = false) }
        loadJob = viewModelScope.launch {
            try {
                val data = repository.api.get(
                    BiliEndpoints.spaceSetting,
                    mapOf("mid" to spaceSettingMid(repository)),
                )
                val privacy = parseSpaceSettingPrivacy(data)
                original = privacy
                mutableState.update {
                    it.copy(loading = false, privacy = privacy, error = null, modified = false)
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                original = null
                mutableState.update {
                    it.copy(
                        loading = false,
                        privacy = null,
                        error = failure.message?.takeIf(String::isNotBlank) ?: "加载失败",
                        modified = false,
                    )
                }
            }
        }
    }

    fun setChecked(key: String, checked: Boolean) {
        mutableState.update { current ->
            val privacy = current.privacy ?: return@update current
            val updated = privacy.withChecked(key, checked)
            if (updated == privacy) return@update current
            val changed = original?.let { spaceSettingDiff(it, updated).isNotEmpty() } ?: true
            current.copy(privacy = updated, modified = current.modified || changed)
        }
    }

    fun setNoticeHandler(handler: (String) -> Unit) {
        noticeHandler = handler
    }

    fun commitOnLeave(onNotice: (String) -> Unit = {}) {
        val snapshot = mutableState.value
        val privacy = snapshot.privacy ?: return
        if (!snapshot.modified || submitted) return
        submitted = true
        val payload = spaceSettingPayload(privacy)
        val csrf = spaceSettingCsrf(repository)
        spaceSettingSaveScope.launch {
            try {
                repository.api.post(
                    path = BiliEndpoints.spaceSettingMod,
                    parameters = payload,
                    query = mapOf("csrf" to csrf),
                )
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                val message = failure.message?.takeIf(String::isNotBlank) ?: "保存失败"
                runCatching { withContext(Dispatchers.Main.immediate) { onNotice(message) } }
            }
        }
    }

    override fun onCleared() {
        commitOnLeave(noticeHandler)
        super.onCleared()
    }

    class Factory(private val repository: BiliRepository) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            require(modelClass.isAssignableFrom(SpaceSettingViewModel::class.java))
            return SpaceSettingViewModel(repository) as T
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SpaceSettingScreen(
    repository: BiliRepository,
    onBack: () -> Unit,
    onNotice: (String) -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val factory = remember(repository) { SpaceSettingViewModel.Factory(repository) }
    val model: SpaceSettingViewModel = viewModel(
        key = "space-setting:" + System.identityHashCode(repository),
        factory = factory,
    )
    val state by model.state.collectAsStateWithLifecycle()
    val currentBack = rememberUpdatedState(onBack)
    val currentNotice = rememberUpdatedState(onNotice)
    val leave = {
        model.commitOnLeave { currentNotice.value(it) }
        currentBack.value()
    }
    SideEffect { model.setNoticeHandler { currentNotice.value(it) } }
    BackHandler(onBack = leave)
    Scaffold(
        modifier = modifier,
        topBar = {
            TopAppBar(
                title = { Text("空间设置") },
                navigationIcon = {
                    IconButton(onClick = leave) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                    }
                },
            )
        },
    ) { padding ->
        val privacy = state.privacy
        when {
            state.loading -> Box(Modifier.fillMaxSize().padding(padding))
            privacy == null -> Column(
                Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()),
            ) {
                BrowseFeedError(message = state.error, onRetry = model::load)
            }
            else -> SpaceSettingList(privacy, model::setChecked, Modifier.padding(padding))
        }
    }
}

@Composable
private fun SpaceSettingList(
    privacy: SpaceSettingPrivacy,
    onCheckedChange: (String, Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    LazyColumn(modifier = modifier.fillMaxSize()) {
        item(key = "space-setting-divider-top") { SpaceSettingSectionDivider() }
        spaceSettingGroup(privacy.list1, onCheckedChange)
        item(key = "space-setting-divider-1") { SpaceSettingSectionDivider() }
        spaceSettingGroup(privacy.list2, onCheckedChange)
        item(key = "space-setting-divider-2") { SpaceSettingSectionDivider() }
        spaceSettingGroup(privacy.list3, onCheckedChange)
        item(key = "space-setting-divider-bottom") { SpaceSettingSectionDivider() }
        item(key = "space-setting-bottom") {
            Spacer(Modifier.navigationBarsPadding().heightIn(min = 100.dp))
        }
    }
}

private fun LazyListScope.spaceSettingGroup(
    items: List<SpaceSettingItem>,
    onCheckedChange: (String, Boolean) -> Unit,
) {
    itemsIndexed(items, key = { _, item -> item.key }) { index, item ->
        if (index > 0) SpaceSettingDivider()
        SpaceSettingRow(item, onCheckedChange = { onCheckedChange(item.key, it) })
    }
}

@Composable
private fun SpaceSettingRow(item: SpaceSettingItem, onCheckedChange: (Boolean) -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth()
            .toggleable(value = item.boolVal, role = Role.Switch, onValueChange = onCheckedChange)
            .heightIn(min = 48.dp)
            .padding(horizontal = 16.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = item.name,
            modifier = Modifier.weight(1f),
            fontSize = 14.sp,
            color = MaterialTheme.colorScheme.onSurface,
        )
        Switch(
            checked = item.boolVal,
            onCheckedChange = null,
            modifier = Modifier.graphicsLayer {
                scaleX = 0.8f
                scaleY = 0.8f
                transformOrigin = TransformOrigin(1f, 0.5f)
            },
        )
    }
}

@Composable
private fun SpaceSettingDivider() {
    HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.1f))
}

@Composable
private fun SpaceSettingSectionDivider() {
    HorizontalDivider(
        modifier = Modifier.height(12.dp),
        thickness = 12.dp,
        color = MaterialTheme.colorScheme.outline.copy(alpha = 0.1f),
    )
}
