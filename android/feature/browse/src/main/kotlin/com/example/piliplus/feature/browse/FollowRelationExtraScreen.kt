package com.example.piliplus.feature.browse

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import coil3.compose.AsyncImage
import com.example.piliplus.core.network.BiliEndpoints
import com.example.piliplus.core.network.BiliRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject

internal data class FollowRelationUser(
    val mid: Long,
    val uname: String,
    val face: String,
    val sign: String,
    val attribute: Int,
) {
    val following: Boolean get() = attribute == 2 || attribute == 6
}

internal data class FollowRelationExtraState(
    val name: String? = null,
    val total: Int = 0,
    val items: List<FollowRelationUser> = emptyList(),
    val loading: Boolean = false,
    val loadingMore: Boolean = false,
    val end: Boolean = false,
    val error: String? = null,
    val busyMids: Set<Long> = emptySet(),
    val notice: String? = null,
)

internal fun followRelationTitle(sameFollowing: Boolean, total: Int, name: String?): String =
    if (sameFollowing) "${if (name.isNullOrBlank()) "" else "我与${name}的"}共同关注"
    else "我关注的${total}人也关注了${name?.takeIf(String::isNotBlank) ?: "TA"}"

internal fun parseFollowRelationUsers(data: JsonObject): Pair<Int, List<FollowRelationUser>> {
    val total = data.number("total").toInt()
    val users = BrowseParsers.objects(data, "list").mapNotNull { entry ->
        val mid = entry.number("mid").takeIf { it > 0 } ?: return@mapNotNull null
        FollowRelationUser(
            mid = mid,
            uname = entry.str("uname"),
            face = secureImage(entry.str("face")),
            sign = entry.str("sign"),
            attribute = entry.number("attribute").toInt(),
        )
    }
    return total to users
}

internal class FollowRelationExtraViewModel(
    private val repository: BiliRepository,
    private val sameFollowing: Boolean,
    private val mid: Long,
    initialName: String,
) : ViewModel() {
    private val mutable = MutableStateFlow(FollowRelationExtraState(name = initialName.takeIf(String::isNotBlank)))
    val state = mutable.asStateFlow()
    private var page = 1

    init {
        if (initialName.isBlank() && mid > 0) loadUserName()
        refresh()
    }

    private fun loadUserName() {
        viewModelScope.launch {
            try {
                val card = repository.memberCard(mid).obj("card")
                val fetched = card.str("name").takeIf(String::isNotBlank) ?: return@launch
                mutable.update { it.copy(name = fetched) }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
            }
        }
    }

    fun refresh(clear: Boolean = false) {
        if (mutable.value.loading) return
        page = 1
        mutable.update {
            it.copy(
                loading = true,
                loadingMore = false,
                end = false,
                error = null,
                items = if (clear) emptyList() else it.items,
            )
        }
        loadPage(reset = true)
    }

    fun loadMore() {
        val current = mutable.value
        if (current.loading || current.loadingMore || current.end) return
        mutable.update { it.copy(loadingMore = true) }
        loadPage(reset = false)
    }

    private fun loadPage(reset: Boolean) {
        val requestedPage = page
        viewModelScope.launch {
            try {
                val endpoint = if (sameFollowing) BiliEndpoints.sameFollowing else BiliEndpoints.followedUp
                val data = repository.api.get(
                    endpoint,
                    mapOf(
                        "csrf" to repository.api.session.csrf,
                        "pn" to requestedPage,
                        "vmid" to mid,
                        "web_location" to 333.789,
                        "x-bili-device-req-json" to "{\"platform\":\"web\",\"device\":\"pc\",\"spmid\":\"333.789\"}",
                    ),
                )
                val (total, fetched) = parseFollowRelationUsers(data)
                mutable.update { current ->
                    val merged = if (reset) fetched else (current.items + fetched).distinctBy(FollowRelationUser::mid)
                    val reachedEnd = fetched.isEmpty() || (total > 0 && merged.size >= total)
                    current.copy(
                        total = total,
                        items = merged,
                        loading = false,
                        loadingMore = false,
                        end = reachedEnd,
                        error = null,
                    )
                }
                if (fetched.isNotEmpty()) page = requestedPage + 1
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                mutable.update { current ->
                    current.copy(
                        loading = false,
                        loadingMore = false,
                        error = if (reset && current.items.isEmpty()) failure.message ?: "加载失败" else current.error,
                        notice = if (!reset || current.items.isNotEmpty()) failure.message ?: "加载失败" else current.notice,
                    )
                }
            }
        }
    }

    fun toggleFollow(user: FollowRelationUser) {
        if (user.mid in mutable.value.busyMids) return
        val unfollow = user.following
        mutable.update { it.copy(busyMids = it.busyMids + user.mid) }
        viewModelScope.launch {
            try {
                repository.modifyRelation(user.mid, if (unfollow) 2 else 1)
                mutable.update { current ->
                    current.copy(
                        items = current.items.map {
                            if (it.mid == user.mid) it.copy(attribute = if (unfollow) 0 else 2) else it
                        },
                        busyMids = current.busyMids - user.mid,
                        notice = if (unfollow) "已取消关注" else "关注成功",
                    )
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                mutable.update {
                    it.copy(
                        busyMids = it.busyMids - user.mid,
                        notice = failure.message ?: "操作失败",
                    )
                }
            }
        }
    }

    fun consumeNotice() {
        mutable.update { it.copy(notice = null) }
    }

    companion object {
        fun factory(
            repository: BiliRepository,
            sameFollowing: Boolean,
            mid: Long,
            name: String,
        ): ViewModelProvider.Factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T =
                FollowRelationExtraViewModel(repository, sameFollowing, mid, name) as T
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FollowRelationExtraScreen(
    repository: BiliRepository,
    sameFollowing: Boolean,
    mid: Long,
    name: String = "",
    onBack: () -> Unit,
    navigate: (String, Map<String, String>) -> Unit,
    onNotice: (String) -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val factory = remember(repository, sameFollowing, mid, name) {
        FollowRelationExtraViewModel.factory(repository, sameFollowing, mid, name)
    }
    val model: FollowRelationExtraViewModel = viewModel(
        key = "follow-extra:${System.identityHashCode(repository)}:$sameFollowing:$mid",
        factory = factory,
    )
    val state by model.state.collectAsStateWithLifecycle()
    LaunchedEffect(state.notice) {
        state.notice?.let {
            onNotice(it)
            model.consumeNotice()
        }
    }
    Scaffold(
        modifier = modifier,
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        followRelationTitle(sameFollowing, state.total, state.name),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                    }
                },
            )
        },
    ) { padding ->
        PullToRefreshBox(
            isRefreshing = state.loading && state.items.isNotEmpty(),
            onRefresh = { model.refresh() },
            modifier = Modifier.fillMaxSize().padding(padding),
        ) {
            when {
                state.loading && state.items.isEmpty() -> LinearProgressIndicator(Modifier.fillMaxWidth())
                state.error != null && state.items.isEmpty() -> BrowseFeedError(state.error) { model.refresh(clear = true) }
                state.items.isEmpty() -> BrowseFeedError("暂无数据") { model.refresh(clear = true) }
                else -> LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(bottom = 80.dp),
                ) {
                    itemsIndexed(state.items, key = { _, user -> user.mid }) { index, user ->
                        if (index == state.items.lastIndex && !state.end) {
                            LaunchedEffect(state.items.size) { model.loadMore() }
                        }
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { navigate("member", mapOf("mid" to user.mid.toString())) }
                                .padding(horizontal = 16.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            AsyncImage(
                                model = user.face,
                                contentDescription = user.uname,
                                modifier = Modifier.size(44.dp).clip(CircleShape),
                                contentScale = ContentScale.Crop,
                            )
                            Spacer(Modifier.width(12.dp))
                            Column(
                                modifier = Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(2.dp),
                            ) {
                                Text(user.uname, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                if (user.sign.isNotBlank()) {
                                    Text(
                                        user.sign,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                            Spacer(Modifier.width(8.dp))
                            val busy = user.mid in state.busyMids
                            if (user.following) {
                                OutlinedButton(onClick = { model.toggleFollow(user) }, enabled = !busy) {
                                    Text("已关注")
                                }
                            } else {
                                FilledTonalButton(onClick = { model.toggleFollow(user) }, enabled = !busy) {
                                    Text("关注")
                                }
                            }
                        }
                    }
                    if (state.loadingMore) {
                        item(key = "loading-more") {
                            Box(Modifier.fillMaxWidth().padding(vertical = 12.dp)) {
                                LinearProgressIndicator(Modifier.fillMaxWidth())
                            }
                        }
                    }
                }
            }
        }
    }
}
