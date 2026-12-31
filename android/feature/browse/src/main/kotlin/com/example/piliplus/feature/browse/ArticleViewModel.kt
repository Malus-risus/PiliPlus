package com.example.piliplus.feature.browse

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.piliplus.core.data.SettingsRepository
import kotlin.math.roundToInt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

internal data class ArticleState(
    val page: BrowseArticlePage? = null,
    val error: String? = null,
    val sharing: Boolean = false,
    val message: JsonObject? = null,
    val notice: String? = null,
    val favoritePending: Boolean = false,
    val likePending: Boolean = false,
)

internal class ArticleViewModel(
    private val source: BrowseArticleSource,
    private val id: Long,
    private val type: String,
    private val settings: SettingsRepository,
) : ViewModel() {
    private val mutableState = MutableStateFlow(ArticleState())
    val state = mutableState.asStateFlow()
    private var load: Job? = null

    init { retry() }

    fun retry() {
        load?.cancel()
        mutableState.value = ArticleState()
        load = viewModelScope.launch {
            try {
                val page = source.load(id, type) { content ->
                    mutableState.update { it.copy(page = content) }
                    viewModelScope.launch {
                        try {
                            source.reportHistory(content.commentId)
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (_: Exception) {
                            // History reporting must not interrupt article reading.
                        }
                    }
                }
                mutableState.update { it.copy(page = page) }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                mutableState.update { it.copy(error = error.message ?: "专栏加载失败") }
            }
        }
    }

    fun shareToMessage() {
        val page = mutableState.value.page?.takeIf { it.canShareToMessage } ?: return
        if (mutableState.value.sharing || mutableState.value.message != null) return
        mutableState.update { it.copy(sharing = true) }
        viewModelScope.launch {
            try {
                val (updated, content) = page.messageShare(source::loadViewInfo)
                mutableState.update { state ->
                    val current = state.page ?: return@update state
                    if (current.commentId != updated.commentId) state
                    else state.copy(page = current.copy(viewInfo = updated.viewInfo), message = content)
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                mutableState.update { it.copy(notice = error.message ?: "分享失败") }
            } finally {
                mutableState.update { it.copy(sharing = false) }
            }
        }
    }

    fun toggleFavorite() = toggleStat(favorite = true)
    fun toggleLike() = toggleStat(favorite = false)

    private fun toggleStat(favorite: Boolean) {
        val current = mutableState.value
        val page = current.page ?: return
        val stats = page.stats ?: return
        val stat = (if (favorite) stats.favorite else stats.like) ?: return
        if (if (favorite) current.favoritePending else current.likePending) return
        mutableState.update { if (favorite) it.copy(favoritePending = true) else it.copy(likePending = true) }
        val enabled = stat.status != true
        viewModelScope.launch {
            try {
                if (favorite) source.setFavorite(page, enabled) else source.setLike(page, enabled)
                val updated = stat.copy(status = enabled, count = (stat.count ?: 0) + if (enabled) 1 else -1)
                val notice = if (favorite) {
                    if (enabled) "收藏成功" else "取消收藏成功"
                } else if (enabled) "点赞成功" else "取消赞"
                mutableState.update { state ->
                    val activePage = state.page ?: return@update state
                    val activeStats = activePage.stats ?: return@update state
                    if (activePage.commentId != page.commentId) return@update state
                    state.copy(page = activePage.copy(stats = if (favorite) activeStats.copy(favorite = updated)
                        else activeStats.copy(like = updated)), notice = notice)
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                mutableState.update { it.copy(notice = error.message ?: "操作失败") }
            } finally {
                mutableState.update { if (favorite) it.copy(favoritePending = false) else it.copy(likePending = false) }
            }
        }
    }

    fun saveRatio(ratio: Float) {
        viewModelScope.launch {
            settings.set("dynamicDetailRatioV2", JsonPrimitive((ratio * 100).roundToInt() / 100.0))
        }
    }

    fun reposted() {
        mutableState.update { state ->
            val page = state.page ?: return@update state
            val stats = page.stats ?: return@update state
            val forward = stats.forward ?: return@update state
            state.copy(page = page.copy(stats = stats.copy(forward = forward.copy(count = (forward.count ?: 0) + 1))))
        }
    }

    fun dismissMessage() { mutableState.update { it.copy(message = null) } }
    fun clearNotice() { mutableState.update { it.copy(notice = null) } }
}
