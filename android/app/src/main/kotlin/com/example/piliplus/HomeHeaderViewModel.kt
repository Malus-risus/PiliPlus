package com.example.piliplus

import android.os.SystemClock
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.piliplus.core.data.AppPreferences
import com.example.piliplus.core.data.SessionRepository
import com.example.piliplus.core.network.BiliApiClient
import com.example.piliplus.core.network.BiliEndpoints
import com.example.piliplus.core.network.long
import com.example.piliplus.core.network.string
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject

internal fun homeUnreadCount(
    privateMessages: JsonObject,
    feed: JsonObject,
    types: Set<Int>,
    disableLike: Boolean,
): String? {
    var count = 0L
    if (0 in types) {
        count += listOf(
            "follow_unread", "unfollow_unread", "biz_msg_follow_unread",
            "biz_msg_unfollow_unread", "unfollow_push_msg", "custom_unread",
        ).sumOf { privateMessages.long(it) }
    }
    if (1 in types) count += feed.long("reply")
    if (2 in types) count += feed.long("at")
    if (3 in types && !disableLike) count += feed.long("like")
    if (4 in types) count += feed.long("sys_msg")
    return when {
        count == 0L -> null
        count > 99L -> "99+"
        else -> count.toString()
    }
}

/** Search and badge requests stay in the root ViewModel and use the repository's bound account. */
internal class HomeHeaderViewModel(
    private val api: BiliApiClient,
    private val sessions: SessionRepository,
) : ViewModel() {
    private val mutableState = MutableStateFlow(RootHeaderState())
    val state = mutableState.asStateFlow()
    private var preferences = AppPreferences()
    private var lastSearchAt: Long? = null
    private var lastUnreadAt: Long? = null
    private var searchJob: Job? = null
    private var unreadJob: Job? = null
    private var unreadGeneration = 0
    private var rootVisible = false
    private var bottomNavigation = true
    private var selectedId = RootTab.HOME.id

    init {
        viewModelScope.launch {
            sessions.currentAccount.collect { account ->
                unreadGeneration++
                unreadJob?.cancel()
                lastUnreadAt = null
                mutableState.update {
                    it.copy(
                        loggedIn = account != null && !account.needsLogin,
                        avatarUrl = account?.avatarUrl.orEmpty(),
                        unreadMessages = null,
                    )
                }
                queryUnread()
            }
        }
    }

    fun configure(preferences: AppPreferences) {
        val searchChanged = preferences.enableSearchWord != this.preferences.enableSearchWord
        val badgesChanged = preferences.msgBadgeMode != this.preferences.msgBadgeMode ||
            preferences.value("msgUnReadTypeV2") != this.preferences.value("msgUnReadTypeV2") ||
            preferences.bool("disableLikeMsg") != this.preferences.bool("disableLikeMsg") ||
            preferences.navigationTabs != this.preferences.navigationTabs
        this.preferences = preferences
        if (searchChanged) {
            searchJob?.cancel()
            lastSearchAt = null
            if (!preferences.enableSearchWord) mutableState.update { it.copy(searchHint = "") }
        }
        if (badgesChanged) {
            unreadGeneration++
            unreadJob?.cancel()
            lastUnreadAt = null
        }
        checkSearch()
        queryUnread()
    }

    fun visible(visible: Boolean, bottom: Boolean, selectedId: Int) {
        rootVisible = visible
        bottomNavigation = bottom
        this.selectedId = selectedId
        if (visible) {
            checkSearch()
            queryUnread()
        }
    }

    fun resumed() {
        if (!rootVisible) return
        if (selectedId == RootTab.HOME.id) checkSearch()
        if (!bottomNavigation || selectedId == RootTab.HOME.id) queryUnread()
    }

    fun clearUnread() {
        unreadGeneration++
        unreadJob?.cancel()
        lastUnreadAt = SystemClock.uptimeMillis()
        mutableState.update { it.copy(unreadMessages = null) }
    }

    private fun checkSearch() {
        if (!preferences.enableSearchWord || RootTab.HOME.id !in preferences.navigationTabs) return
        val now = SystemClock.uptimeMillis()
        if (searchJob?.isActive == true || lastSearchAt?.let { now - it < PERIOD_MS } == true) return
        lastSearchAt = now
        searchJob = viewModelScope.launch {
            val data = optionalData {
                api.get(BiliEndpoints.searchDefault, mapOf("web_location" to 333.1365), wbi = true)
            }
            if (data != null) mutableState.update { it.copy(searchHint = data.string("name")) }
        }
    }

    private fun queryUnread() {
        val types = preferences.indexList("msgUnReadTypeV2", 5)?.toSet() ?: setOf(0, 1, 2, 3, 4)
        if (!mutableState.value.loggedIn || RootTab.HOME.id !in preferences.navigationTabs ||
            preferences.msgBadgeMode == 0 || types.isEmpty()) {
            mutableState.update { it.copy(unreadMessages = null) }
            return
        }
        val now = SystemClock.uptimeMillis()
        if (unreadJob?.isActive == true || lastUnreadAt?.let { now - it < PERIOD_MS } == true) return
        lastUnreadAt = now
        val generation = unreadGeneration
        val accountId = sessions.currentAccount.value?.id
        val disableLike = preferences.bool("disableLikeMsg")
        unreadJob = viewModelScope.launch {
            val count = coroutineScope {
                val privateMessages = async {
                    if (0 in types) optionalData {
                        api.get(BiliEndpoints.msgUnread, mapOf(
                            "build" to 0, "mobi_app" to "web", "unread_type" to 0, "web_location" to 333.1365,
                        ))
                    } else null
                }
                val feed = async {
                    if (types.any { it != 0 }) optionalData {
                        api.get(BiliEndpoints.msgFeedUnread, mapOf(
                            "build" to 0, "mobi_app" to "web", "web_location" to 333.1365,
                        ))
                    } else null
                }
                homeUnreadCount(
                    privateMessages.await() ?: JsonObject(emptyMap()),
                    feed.await() ?: JsonObject(emptyMap()), types, disableLike,
                )
            }
            if (generation == unreadGeneration && sessions.currentAccount.value?.id == accountId) {
                mutableState.update { it.copy(unreadMessages = count) }
            }
        }
    }

    private suspend fun optionalData(load: suspend () -> JsonObject): JsonObject? = try {
        load()
    } catch (error: CancellationException) {
        throw error
    } catch (_: Exception) {
        null
    }

    companion object {
        private const val PERIOD_MS = 5 * 60 * 1000L

        fun factory(api: BiliApiClient, sessions: SessionRepository): ViewModelProvider.Factory =
            object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: Class<T>): T {
                    require(modelClass.isAssignableFrom(HomeHeaderViewModel::class.java))
                    return HomeHeaderViewModel(api, sessions) as T
                }
            }
    }
}
