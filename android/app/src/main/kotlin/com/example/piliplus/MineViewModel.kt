package com.example.piliplus

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.piliplus.core.data.ThemeMode
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch

internal enum class MinePrivacy { ENTER, EXIT }

internal data class MineUiState(
    val profile: MineProfile? = null,
    val stats: MineStats? = null,
    val sections: Map<MineTab, MineSection> = emptyMap(),
    val refreshing: Boolean = false,
    val switching: Boolean = false,
    val resolving: Boolean = false,
    val anonymous: Boolean = false,
    val privacy: MinePrivacy? = null,
)

internal val ThemeMode.mineNext get() = ThemeMode.entries[(ordinal + 1) % ThemeMode.entries.size]

internal class MineViewModel(private val repository: MineRepository) : ViewModel() {
    val preferences = repository.preferences
    // Flutter reads the tab order when creating the controller.
    val tabs = preferences.value.mineTabs.map { MineTab.entries[it] }
    private val mutable = MutableStateFlow(MineUiState())
    val state = mutable.asStateFlow()
    private val messages = Channel<String>(Channel.BUFFERED)
    val notices = messages.receiveAsFlow()
    private data class Visit(val tab: MineTab, val owner: MineAccounts)
    private val destinations = Channel<Pair<Visit, MineTarget>>(Channel.BUFFERED)
    val navigation = destinations.receiveAsFlow().mapNotNull { (visit, target) ->
        if (!visit.owner.owns(visit.tab, repository.current())) return@mapNotNull null
        refreshOnReturn = visit
        target
    }

    private var accounts: MineAccounts? = null
    private val jobs = mutableMapOf<MineTab, Job>()
    private var profileJob: Job? = null
    private var refreshJob: Job? = null
    private var openJob: Job? = null
    private var privacyJob: Job? = null
    private var refreshOnReturn: Visit? = null
    private var switchOnReturn = false

    init {
        viewModelScope.launch { repository.accounts.collect(::changeAccount) }
        viewModelScope.launch {
            repository.identityChanges.collect { (owner, identity) ->
                if (!owner.isCurrent()) return@collect
                mutable.update { state ->
                    val profile = state.profile
                    if (profile == null || profile.mid != identity.mid) state
                    else state.copy(profile = profile.copy(name = identity.name, face = identity.face))
                }
            }
        }
    }

    private fun changeAccount(next: MineAccounts) {
        val old = accounts
        accounts = next
        val main = next.main
        val changedMain = old?.main?.roleKey != main?.roleKey
        if (changedMain || old?.heartbeat?.roleKey != next.heartbeat?.roleKey || !next.hasAccounts) {
            privacyJob?.cancel()
            mutable.update { it.copy(anonymous = next.anonymous, privacy = null) }
        }
        if (changedMain) {
            jobs.values.forEach { it.cancel() }
            jobs.clear()
            profileJob?.cancel()
            refreshJob?.cancel()
            openJob?.cancel()
            refreshOnReturn = null
            mutable.value = MineUiState(
                profile = main?.let { MineProfile(it.mid, it.name, it.avatarUrl) },
                anonymous = next.anonymous, switching = mutable.value.switching,
            )
            if (main != null) {
                loadProfile(readCache = true)
                tabs.forEach { load(it) }
            }
        } else if (main != null && old?.main?.credentialRevision != main.credentialRevision) {
            loadProfile()
        }
        if (!changedMain && old?.historyRoleKey != next.historyRoleKey && main != null && MineTab.HISTORY in tabs) {
            mutable.update { it.copy(sections = it.sections - MineTab.HISTORY) }
            load(MineTab.HISTORY)
        }
    }

    private fun loadProfile(readCache: Boolean = false) {
        val main = accounts?.main ?: return
        val owner = repository.bindProfile(main) ?: return
        profileJob?.cancel()
        profileJob = viewModelScope.launch {
            if (readCache) repository.cachedProfile(owner)?.let { cached ->
                if (owner.isCurrent()) mutable.update { it.copy(profile = cached) }
            }
            try {
                val profile = repository.profile(owner) ?: return@launch
                if (!owner.isCurrent()) return@launch
                val changed = mutable.value.profile != profile
                mutable.update { it.copy(profile = profile) }
                if (changed) repository.cache(owner, profile)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                if (owner.isCurrent()) messages.trySend(error.message ?: "请求失败")
            }
            if (!owner.isCurrent()) return@launch
            try {
                val stats = repository.stats()
                if (owner.isCurrent()) mutable.update { it.copy(stats = stats) }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                // UserStat failures keep the last values.
            }
        }
    }

    fun refresh() {
        if (accounts?.main == null || refreshJob?.isActive == true) return
        loadProfile()
        refreshJob = viewModelScope.launch {
            mutable.update { it.copy(refreshing = true) }
            try {
                tabs.mapNotNull { load(it, manual = true) }.joinAll()
            } finally {
                mutable.update { it.copy(refreshing = false) }
            }
        }
    }

    fun refresh(tab: MineTab) { load(tab, manual = true) }
    fun more(tab: MineTab) { load(tab, append = true) }

    private fun load(tab: MineTab, manual: Boolean = false, append: Boolean = false): Job? {
        val owner = accounts ?: return null
        if (tab !in tabs || !owner.owns(tab, repository.current())) return null
        val current = mutable.value.sections[tab] ?: MineSection()
        if (append && (current.end || current.cards.isEmpty() || jobs[tab]?.isActive == true)) return null
        jobs[tab]?.cancel()
        val previous = if (append) current else MineSection(
            scrollReset = current.scrollReset + if (manual) 1 else 0,
        )
        return viewModelScope.launch {
            val result = try {
                repository.section(owner, tab, previous)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                if (append) return@launch
                previous.copy(error = error.message)
            }
            if (!owner.owns(tab, repository.current())) return@launch
            mutable.update { it.copy(sections = it.sections + (tab to result)) }
        }.also { jobs[tab] = it }
    }

    fun open(tab: MineTab, card: MineCard) {
        val owner = accounts ?: return
        val section = mutable.value.sections[tab] ?: return
        if (section.cards.none { it === card } || !owner.owns(tab, repository.current())) return
        val visit = Visit(tab, owner)
        card.notice?.let {
            messages.trySend(it)
            if (tab == MineTab.HISTORY) refreshLater(visit)
            return
        }
        val target = card.target ?: return
        if (openJob?.isActive == true) return
        openJob = viewModelScope.launch {
            val loading = "epId" in target.args || "seasonId" in target.args
            if (loading) mutable.update { it.copy(resolving = true) }
            try {
                val resolved = repository.resolve(owner, tab, card) ?: return@launch
                if (owner.owns(tab, repository.current())) destinations.send(visit to resolved)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                if (owner.owns(tab, repository.current())) messages.trySend(error.message ?: "资源加载失败")
            } finally {
                if (loading) mutable.update { it.copy(resolving = false) }
            }
        }
    }

    fun cancelResolution() { openJob?.cancel() }

    fun leaving(tab: MineTab) { refreshOnReturn = accounts?.let { Visit(tab, it) } }

    fun switchAccount(show: Boolean) { mutable.update { it.copy(switching = show) } }

    fun addingAccount() {
        switchOnReturn = true
        switchAccount(false)
    }

    fun resumed() {
        if (switchOnReturn) {
            switchOnReturn = false
            switchAccount(true)
        }
        refreshOnReturn?.let {
            refreshOnReturn = null
            refreshLater(it)
        }
    }

    private fun refreshLater(visit: Visit) {
        viewModelScope.launch {
            delay(150)
            if (visit.owner.owns(visit.tab, repository.current())) load(visit.tab)
        }
    }

    fun cycleTheme() {
        val next = preferences.value.themeMode.mineNext
        viewModelScope.launch {
            try {
                repository.theme(next)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                messages.trySend(error.message ?: "设置保存失败")
            }
        }
    }

    fun togglePrivacy() {
        if (!repository.current().hasAccounts) {
            messages.trySend("请先登录")
            return
        }
        privacyJob?.cancel()
        if (mutable.value.anonymous) {
            mutable.update { it.copy(privacy = MinePrivacy.EXIT, anonymous = false) }
            privacyJob = viewModelScope.launch {
                setPrivacy(anonymous = false, permanent = true)
                delay(1_000)
                mutable.update { it.copy(privacy = null) }
            }
        } else {
            mutable.update { it.copy(privacy = MinePrivacy.ENTER, anonymous = true) }
            privacyJob = viewModelScope.launch {
                delay(2_000)
                setPrivacy(anonymous = true, permanent = false)
            }
        }
    }

    fun choosePrivacy(permanent: Boolean) {
        if (mutable.value.privacy != MinePrivacy.ENTER) return
        privacyJob?.cancel()
        privacyJob = viewModelScope.launch {
            setPrivacy(anonymous = true, permanent = permanent, notify = true)
        }
    }

    private suspend fun setPrivacy(anonymous: Boolean, permanent: Boolean, notify: Boolean = false) {
        if (anonymous) mutable.update { it.copy(privacy = null) }
        try {
            if (permanent) repository.heartbeat(anonymous) else repository.temporaryHeartbeat()
            if (notify) messages.trySend(if (permanent) "已设为永久无痕模式" else "已设为临时无痕模式")
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            mutable.update { it.copy(anonymous = repository.current().anonymous, privacy = null) }
            messages.trySend(error.message ?: "切换账号失败")
        }
    }
}
