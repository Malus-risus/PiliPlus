package com.example.piliplus.feature.tools

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.piliplus.core.data.AppPreferences
import com.example.piliplus.core.data.SettingsRepository
import com.example.piliplus.core.network.ApiException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonPrimitive

internal data class MusicUiState(
    val loading: Boolean = true,
    val error: String? = null,
    val detail: MusicDetail? = null,
    val showBar: Boolean = true,
    val ratio: Float = .6f,
    val hot: Boolean = true,
    val replies: List<MusicReply> = emptyList(),
    val replyLoading: Boolean = false,
    val replyError: String? = null,
    val end: Boolean = false,
    val busy: Boolean = false,
    val videos: List<MusicVideo>? = null,
    val videoLoading: Boolean = false,
    val videoError: String? = null,
    val composer: Boolean = false,
    val parent: MusicReply? = null,
    val draft: String = "",
)

internal fun Exception.toolError() = (this as? ApiException)?.message?.takeIf(String::isNotBlank) ?: "请求失败，请稍后重试"

internal class MusicViewModel(
    private val id: String,
    private val repo: MusicRepository,
    private val settings: SettingsRepository?,
) : ViewModel() {
    private val mutable = MutableStateFlow(MusicUiState())
    val state = mutable.asStateFlow()
    private val notices = Channel<String>(Channel.BUFFERED)
    val messages = notices.receiveAsFlow()
    private val targets = Channel<Map<String, String>>(Channel.BUFFERED)
    val videos = targets.receiveAsFlow()
    private var page = 1
    private var offset: String? = null
    private var replyJob: Job? = null

    init { load() }

    fun load() {
        viewModelScope.launch {
            mutable.update { it.copy(loading = true, error = null) }
            try {
                settings?.ready?.first { it }
                val prefs = settings?.preferences?.value
                val item = repo.detail(id)
                mutable.update { it.copy(detail = item, loading = false,
                    hot = prefs?.int("replySortType", 1) != 0,
                    ratio = prefs?.double("dynamicDetailRatioV2", .6)?.toFloat()?.coerceIn(.1f, .9f) ?: .6f,
                    showBar = prefs?.bool("showDynActionBar", true) ?: true) }
                replies(refresh = true)
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (e: Exception) { mutable.update { it.copy(loading = false, error = e.toolError()) } }
        }
    }

    fun ratio(value: Float, save: Boolean = false) {
        mutable.update { it.copy(ratio = value) }
        if (save && settings != null) viewModelScope.launch {
            try { settings.set("dynamicDetailRatioV2", JsonPrimitive(value)) }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { notices.send("保存失败") }
        }
    }

    fun replies(refresh: Boolean = false, changeSort: Boolean = false) {
        val current = state.value
        val item = current.detail ?: return
        if (item.oid <= 0 || (!refresh && (current.replyLoading || current.end))) return
        if (refresh) { replyJob?.cancel(); page = 1; offset = null }
        val hot = if (changeSort) !current.hot else current.hot
        mutable.update { it.copy(replyLoading = true, replyError = null, hot = hot, end = false,
            replies = if (changeSort) emptyList() else it.replies) }
        replyJob = viewModelScope.launch {
            try {
                val result = repo.replies(item, page, hot, offset, settings?.preferences?.value ?: AppPreferences())
                mutable.update { old ->
                    val rows = if (page == 1) result.list else old.replies + result.list
                    old.copy(replies = rows.distinctBy { it.id }, end = result.end, replyLoading = false,
                        detail = old.detail?.copy(comments = result.count))
                }
                page = result.nextPage
                offset = result.nextOffset
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (e: Exception) { mutable.update { it.copy(replyLoading = false, replyError = e.toolError()) } }
        }
    }

    fun loadVideos() {
        if (state.value.videoLoading) return
        mutable.update { it.copy(videoLoading = true, videoError = null) }
        viewModelScope.launch {
            try {
                val items = repo.videos(id)
                mutable.update { it.copy(videos = items, videoLoading = false) }
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (e: Exception) { mutable.update { it.copy(videoLoading = false, videoError = e.toolError()) } }
        }
    }

    private fun act(login: Boolean = true, action: suspend (MusicDetail) -> Unit) {
        val item = state.value.detail ?: return
        if (state.value.busy) return
        if (login && !repo.loggedIn()) { notices.trySend("请先登录"); return }
        mutable.update { it.copy(busy = true) }
        viewModelScope.launch {
            try { action(item) }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (e: Exception) { notices.send(e.toolError()) }
            finally { mutable.update { it.copy(busy = false) } }
        }
    }

    fun wish() = act { old ->
        val changed = repo.wish(id, old)
        mutable.update { it.copy(detail = it.detail?.copy(wished = changed.wished, wishes = changed.wishes)) }
    }

    fun play(video: MusicVideo) = act(login = false) { targets.send(repo.videoArgs(video)) }
    fun later(video: MusicVideo) = act { repo.later(video.bvid); notices.send("yeah！稍后再看") }

    fun react(reply: MusicReply, action: Int) = act { item ->
        val changed = repo.react(item, reply, action)
        mutable.update { it.copy(replies = it.replies.map { row -> if (row.id == changed.id) changed else row }) }
    }

    fun delete(reply: MusicReply) = act { item ->
        repo.delete(item, reply.id)
        replies(refresh = true)
    }

    fun compose(parent: MusicReply? = null) {
        if (!repo.loggedIn()) { notices.trySend("请先登录"); return }
        mutable.update { it.copy(composer = true, parent = parent, draft = if (parent?.id == it.parent?.id) it.draft else "") }
    }
    fun dismissComposer() = mutable.update { it.copy(composer = false) }
    fun edit(text: String) = mutable.update { it.copy(draft = text) }
    fun send() = act { item ->
        val input = state.value
        if (input.draft.isBlank()) return@act
        val root = input.parent?.id ?: 0L
        repo.send(item, input.draft, root, root)
        notices.send("发送成功")
        mutable.update { it.copy(composer = false, draft = "", parent = null) }
        replies(refresh = true)
    }
}
