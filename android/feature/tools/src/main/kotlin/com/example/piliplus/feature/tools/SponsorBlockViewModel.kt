package com.example.piliplus.feature.tools

import android.content.Context
import android.content.SharedPreferences
import android.content.pm.ApplicationInfo
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.CreationExtras
import com.example.piliplus.core.data.SettingsRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive

internal data class SponsorBlockUiState(
    val server: String = SponsorBlockClient.DEFAULT_SERVER,
    val userId: String = "",
    val bvid: String = "",
    val cid: String = "",
    val duration: String = "",
    val start: String = "",
    val end: String = "",
    val category: String = "sponsor",
    val action: String = "skip",
    val youtubeId: String = "",
    val segments: List<SponsorSegment> = emptyList(),
    val message: String = "",
    val fetched: Boolean = false,
    val busy: Boolean = false,
    val config: SponsorBlockConfig = SponsorBlockConfig(),
    val ready: Boolean = false,
    val storageError: String? = null,
    val serverStatus: Boolean? = null,
    val userInfo: String = "",
    val userInfoLoading: Boolean = true,
    val userInfoError: Boolean = false,
) {
    val actionOptions: Map<String, String>
        get() = SponsorBlockClient.ACTIONS.filterKeys { it in allowedSponsorActions(category) }
}

internal class SponsorBlockViewModel(
    private val preferences: SharedPreferences,
    args: Map<String, String>,
    private val savedStateHandle: SavedStateHandle,
    context: Context? = null,
    private val versionName: String = "compose-migration",
    private val debug: Boolean = false,
) : ViewModel() {
    private val settings = context?.let { SettingsRepository(it, viewModelScope) }
    private var serverJob: Job? = null
    private var userInfoJob: Job? = null
    private val mutableState = MutableStateFlow(
        SponsorBlockUiState(
            server = savedStateHandle.get<String>("server") ?: args["server"]
                ?: preferences.getString("server", SponsorBlockClient.DEFAULT_SERVER).orEmpty(),
            userId = savedStateHandle.get<String>("userId") ?: args["userId"]
                ?: if (settings == null) preferences.getString("userId", null) ?: createUserId() else "",
            bvid = savedStateHandle.get<String>("bvid") ?: args["bvid"].orEmpty(),
            cid = savedStateHandle.get<String>("cid") ?: args["cid"].orEmpty(),
            duration = savedStateHandle.get<String>("duration") ?: args["durationMs"]?.toLongOrNull()
                ?.let { (it / 1_000.0).toString() }.orEmpty(),
            start = savedStateHandle.get<String>("start") ?: args["startMs"]?.toLongOrNull()
                ?.let { (it / 1_000.0).toString() }.orEmpty(),
            end = savedStateHandle.get<String>("end").orEmpty(),
            category = savedStateHandle.get<String>("category") ?: "sponsor",
            action = savedStateHandle.get<String>("action") ?: "skip",
            youtubeId = savedStateHandle.get<String>("youtubeId").orEmpty(),
        )
    )
    val state = mutableState.asStateFlow()

    init {
        saveInputs(mutableState.value)
        val repository = settings
        if (repository == null) {
            mutableState.update { it.copy(ready = true) }
            checkServer()
            loadUserStats()
        } else viewModelScope.launch {
            var generatedId: String? = null
            combine(repository.preferences, repository.ready, repository.storageError) { prefs, ready, error ->
                Triple(prefs, ready, error)
            }.collect { (prefs, ready, error) ->
                if (!ready || error != null) {
                    mutableState.update { it.copy(ready = ready, storageError = error) }
                    return@collect
                }
                val id = prefs.string("blockUserID").ifEmpty {
                    generatedId ?: createSponsorUserId().also {
                        generatedId = it
                        repository.set("blockUserID", JsonPrimitive(it))
                    }
                }
                val server = prefs.sponsorBlockServer
                val previous = state.value
                mutableState.update {
                    it.copy(server = server, userId = id, config = SponsorBlockConfig.fromPreferences(prefs, !debug),
                        ready = true, storageError = null)
                }
                if (!previous.ready || previous.server != server) checkServer()
                if (!previous.ready || previous.server != server || previous.userId != id) loadUserStats()
            }
        }
    }

    fun updateServer(value: String) = saveSetting("blockServer", JsonPrimitive(value)) {
        it.copy(server = value)
    }
    fun resetServer() = saveSetting("blockServer", null) { it.copy(server = SponsorBlockClient.DEFAULT_SERVER) }
    fun updateUserId(value: String) = saveSetting("blockUserID", JsonPrimitive(value)) { it.copy(userId = value) }
    fun randomizeUserId() = updateUserId(createSponsorUserId())
    fun setLimit(value: Double) {
        require(value.isFinite() && value >= 0)
        saveSetting("blockLimit", JsonPrimitive(value)) { it.copy(config = it.config.copy(limitSeconds = value)) }
    }
    fun setToast(value: Boolean) = saveSetting("blockToast", JsonPrimitive(value)) { it.copy(config = it.config.copy(toast = value)) }
    fun setTrack(value: Boolean) = saveSetting("blockTrack", JsonPrimitive(value)) { it.copy(config = it.config.copy(track = value)) }
    fun setSkipType(index: Int, value: SponsorSkipType) {
        val types = state.value.config.skipTypes.mapIndexed { i, type -> if (i == index) value else type }
        saveSetting("blockSettings", JsonArray(types.map { JsonPrimitive(it.ordinal) })) {
            it.copy(config = it.config.copy(skipTypes = types))
        }
    }
    fun setColor(index: Int, color: Long?) {
        if (index !in sponsorCategories.indices) return
        val colors = state.value.config.colors.mapIndexed { i, current -> if (i == index) color ?: sponsorCategories[i].color else current }
        saveSetting("blockColor", JsonArray(colors.map { JsonPrimitive((it and 0xffffff).toString(16).padStart(6, '0')) })) {
            it.copy(config = it.config.copy(colors = colors))
        }
    }
    fun updateBvid(value: String) = updateInputs { it.copy(bvid = value.trim()) }
    fun updateCid(value: String) = updateInputs { it.copy(cid = value.trim()) }
    fun updateDuration(value: String) = updateInputs { it.copy(duration = value) }
    fun updateStart(value: String) = updateInputs { it.copy(start = value) }
    fun updateEnd(value: String) = updateInputs { it.copy(end = value) }
    fun updateYoutubeId(value: String) = updateInputs { it.copy(youtubeId = value.trim()) }
    fun updateAction(value: String) = updateInputs { it.copy(action = value) }
    fun updateCategory(value: String) = updateInputs {
        val allowed = allowedSponsorActions(value)
        it.copy(category = value, action = it.action.takeIf { action -> action in allowed } ?: allowed.first())
    }

    fun checkServer() {
        if (!state.value.ready || state.value.storageError != null) return
        serverJob?.cancel()
        val server = state.value.server
        mutableState.update { it.copy(serverStatus = null) }
        serverJob = viewModelScope.launch {
            val status = try {
                SponsorBlockClient(server, versionName, debug).ready()
                true
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { false }
            if (state.value.server == server) mutableState.update { it.copy(serverStatus = status) }
        }
    }
    fun loadUserStats() {
        if (!state.value.ready || state.value.storageError != null) return
        userInfoJob?.cancel()
        val input = state.value
        mutableState.update { it.copy(userInfoLoading = true, userInfo = "", userInfoError = false) }
        userInfoJob = viewModelScope.launch {
            try {
                val info = sponsorUserInfo(SponsorBlockClient(input.server, versionName, debug).userInfo(input.userId))
                if (state.value.server == input.server && state.value.userId == input.userId) {
                    mutableState.update { it.copy(userInfo = info, userInfoLoading = false) }
                }
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (error: Exception) {
                if (state.value.server == input.server && state.value.userId == input.userId) {
                    mutableState.update { it.copy(userInfo = error.message ?: "服务器错误", userInfoLoading = false, userInfoError = true) }
                }
            }
        }
    }
    fun fetchSegments() = perform { input ->
        val segments = getSkipSegments(input.bvid, requireCid(input))
        OperationResult("已读取 ${segments.size} 个片段", segments = segments, fetched = true)
    }
    fun vote(uuid: String, type: Int) = perform { input ->
        vote(uuid, input.userId, type = type)
        OperationResult(if (type == 1) "已赞同" else "已反对")
    }
    fun submitSegment() = perform { input ->
        val cid = requireCid(input)
        val submitted = submit(
            input.bvid, cid, input.userId, milliseconds(input.duration),
            listOf(SponsorSubmission(milliseconds(input.start), milliseconds(input.end), input.category, input.action)),
        )
        val segments = getSkipSegments(input.bvid, cid)
        OperationResult("已提交 ${submitted.size} 个片段", segments = segments, fetched = true)
    }
    fun fetchPortVideo() = perform { input ->
        val binding = getPortVideo(input.bvid, requireCid(input))
        if (binding == null) OperationResult("未找到关联")
        else OperationResult("已关联 ${binding.youtubeId} · ${binding.votes} 票", youtubeId = binding.youtubeId)
    }
    fun submitPortVideo() = perform { input ->
        OperationResult("关联已提交: ${postPortVideo(input.bvid, requireCid(input), input.userId, input.youtubeId, milliseconds(input.duration))}")
    }

    private fun perform(block: suspend SponsorBlockClient.(SponsorBlockUiState) -> OperationResult) {
        val input = mutableState.value
        if (input.busy) return
        mutableState.update { it.copy(busy = true) }
        viewModelScope.launch {
            try {
                val result = withContext(Dispatchers.IO) {
                    val client = SponsorBlockClient(input.server, versionName, debug)
                    preferences.edit().putString("server", input.server).putString("userId", input.userId).apply()
                    client.block(input)
                }
                mutableState.update {
                    it.copy(
                        message = result.message,
                        segments = result.segments?.toList() ?: it.segments,
                        fetched = result.fetched ?: it.fetched,
                        youtubeId = result.youtubeId ?: it.youtubeId,
                    )
                }
                saveInputs(mutableState.value)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                val message = error.message ?: "SponsorBlock 操作失败"
                mutableState.update { it.copy(message = message) }
                ToolLog.add("SponsorBlock", message)
            } finally {
                mutableState.update { it.copy(busy = false) }
            }
        }
    }

    private fun updateInputs(update: (SponsorBlockUiState) -> SponsorBlockUiState) {
        mutableState.update(update)
        saveInputs(mutableState.value)
    }

    private fun saveSetting(key: String, value: JsonElement?, update: (SponsorBlockUiState) -> SponsorBlockUiState) {
        if (!state.value.ready || state.value.storageError != null) return
        viewModelScope.launch {
            try {
                if (value == null) settings?.reset(key) else settings?.set(key, value)
                val before = state.value
                mutableState.update(update)
                saveInputs(state.value)
                preferences.edit().putString("server", state.value.server).putString("userId", state.value.userId).apply()
                if (before.server != state.value.server) checkServer()
                if (before.server != state.value.server || before.userId != state.value.userId) loadUserStats()
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (error: Exception) { mutableState.update { it.copy(message = error.message ?: "保存设置失败") } }
        }
    }

    private fun saveInputs(value: SponsorBlockUiState) {
        savedStateHandle["server"] = value.server
        savedStateHandle["userId"] = value.userId
        savedStateHandle["bvid"] = value.bvid
        savedStateHandle["cid"] = value.cid
        savedStateHandle["duration"] = value.duration
        savedStateHandle["start"] = value.start
        savedStateHandle["end"] = value.end
        savedStateHandle["category"] = value.category
        savedStateHandle["action"] = value.action
        savedStateHandle["youtubeId"] = value.youtubeId
    }

    private fun createUserId(): String = createSponsorUserId()
        .also { preferences.edit().putString("userId", it).apply() }

    private fun requireCid(value: SponsorBlockUiState) =
        value.cid.toLongOrNull()?.takeIf { it > 0 } ?: error("请输入有效的 CID")

    private fun milliseconds(value: String) =
        value.toDoubleOrNull()?.takeIf { it.isFinite() && it >= 0 && it <= Long.MAX_VALUE / 1_000.0 }
            ?.times(1_000)?.toLong() ?: error("请输入有效的秒数")

    private data class OperationResult(
        val message: String,
        val segments: List<SponsorSegment>? = null,
        val fetched: Boolean? = null,
        val youtubeId: String? = null,
    )

    class Factory(context: Context, private val args: Map<String, String>) : ViewModelProvider.Factory {
        private val appContext = context.applicationContext

        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>, extras: CreationExtras): T {
            require(modelClass.isAssignableFrom(SponsorBlockViewModel::class.java))
            return SponsorBlockViewModel(
                appContext.getSharedPreferences("compose-sponsor-block", Context.MODE_PRIVATE),
                args,
                extras.createSavedStateHandle(),
                appContext,
                appContext.packageManager.getPackageInfo(appContext.packageName, 0).versionName.orEmpty(),
                (appContext.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0,
            ) as T
        }
    }
}

private fun allowedSponsorActions(category: String): List<String> = SponsorBlockClient.allowedActions(category)
