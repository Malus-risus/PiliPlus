package com.example.piliplus.feature.player

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.piliplus.core.network.BiliApiClient
import com.example.piliplus.core.network.BiliEndpoints
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

internal data class PugvFavoriteState(
    val seasonId: Long? = null,
    val accountId: String? = null,
    val favorited: Boolean = false,
    val busy: Boolean = false,
    val notice: String? = null,
)

/** Call from main. [apiForAccount] supplies the bound MAIN client, including for guests. */
internal class PugvFavoriteViewModel(private val apiForAccount: (String?) -> BiliApiClient) : ViewModel() {
    private val mutableState = MutableStateFlow(PugvFavoriteState())
    val state = mutableState.asStateFlow()
    private var requests = requestScope()
    private var pending = 0

    /** Seed from the initial user_status.favored for this season and account. */
    fun bind(seasonId: Long?, accountId: String?, favored: Long?) {
        val season = seasonId?.takeIf { it > 0 }
        val account = accountId?.takeIf(String::isNotBlank)
        val current = state.value
        if (season == current.seasonId && account == current.accountId) return

        val previous = requests
        requests = requestScope()
        pending = 0
        mutableState.value = PugvFavoriteState(season, account, favorited = season != null && favored == 1L)
        previous.cancel()
    }

    fun toggle() {
        val current = state.value
        val season = current.seasonId ?: return
        val path = if (current.favorited) BiliEndpoints.delFavPugv else BiliEndpoints.addFavPugv
        val batch = requests
        batch.launch(start = CoroutineStart.UNDISPATCHED) {
            ensureActive()
            pending++
            mutableState.value = state.value.copy(busy = true)
            var succeeded = false
            var notice: String? = null
            try {
                ensureActive()
                apiForAccount(current.accountId).post(path, mapOf("season_id" to season))
                ensureActive()
                succeeded = true
                notice = if (current.favorited) "取消收藏成功" else "收藏成功"
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                ensureActive()
                notice = failure.message ?: "操作失败"
            } finally {
                if (batch === requests) {
                    pending--
                    val latest = state.value
                    mutableState.value = latest.copy(
                        favorited = if (succeeded) !latest.favorited else latest.favorited,
                        busy = pending > 0,
                        notice = notice ?: latest.notice,
                    )
                }
            }
        }
    }

    fun clearNotice() {
        mutableState.value = state.value.copy(notice = null)
    }

    private fun requestScope() = CoroutineScope(viewModelScope.coroutineContext + Job(viewModelScope.coroutineContext[Job]))

    companion object {
        fun factory(apiForAccount: (String?) -> BiliApiClient): ViewModelProvider.Factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T = PugvFavoriteViewModel(apiForAccount) as T
        }
    }
}
