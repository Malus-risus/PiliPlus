package com.example.piliplus.feature.tools

import android.content.Context
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.CreationExtras
import com.example.piliplus.core.data.DanmakuRule
import com.example.piliplus.core.data.DanmakuRuleFilter
import com.example.piliplus.core.data.DanmakuRuleType
import com.example.piliplus.core.data.SettingsRepository
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

internal data class DanmakuRulesUiState(
    val roomId: String = "",
    val type: DanmakuRuleType = DanmakuRuleType.WORD,
    val value: String = "",
    val sample: String = "",
    val rules: List<DanmakuRule> = emptyList(),
    val busy: Boolean = false,
    val message: String = "",
    val isError: Boolean = false,
) {
    val sampleBlocked: Boolean get() = DanmakuRuleFilter(rules).blocks(sample)
}

private class DanmakuRulesRepository(
    context: Context,
    private val live: Boolean,
    private val cookieHeader: (String) -> String?,
    private val wbiQuery: (suspend (Map<String, String>) -> Map<String, String>)?,
    settings: SettingsRepository?,
) : AutoCloseable {
    private val liveStore = if (live) LiveDanmakuRuleStore(context) else null
    private val videoSettings = if (live) null else requireNotNull(settings)
    private val generation = videoSettings?.videoDanmakuRulesGeneration
    val rules: StateFlow<List<DanmakuRule>> = liveStore?.rules ?: requireNotNull(videoSettings).videoDanmakuRules

    fun canSynchronize(roomId: String): Boolean {
        val domain = if (live) "https://api.live.bilibili.com" else "https://api.bilibili.com"
        return !cookieHeader(domain).isNullOrBlank() &&
            (!live || roomId.toLongOrNull()?.let { it > 0 } == true)
    }

    private suspend fun edit(transform: (List<DanmakuRule>) -> List<DanmakuRule>) {
        if (liveStore != null) liveStore.edit(transform)
        else requireNotNull(videoSettings).editVideoDanmakuRules(requireNotNull(generation), transform)
    }

    private suspend fun replaceCloud(cloudRules: List<DanmakuRule>) = edit { current ->
        val disabled = current.filter { it.cloud && !it.enabled }.mapTo(mutableSetOf()) { it.id }
        current.filterNot { it.cloud } + cloudRules.distinctBy { it.id }.map {
            if (it.id in disabled) it.copy(enabled = false) else it
        }
    }

    suspend fun synchronize(roomId: String) {
        replaceCloud(cloud(roomId).rules())
    }

    suspend fun addCloud(roomId: String, type: DanmakuRuleType, value: String) {
        val gateway = cloud(roomId)
        gateway.add(type, value)
        replaceCloud(gateway.rules())
    }

    suspend fun remove(roomId: String, rule: DanmakuRule) {
        if (rule.cloud) cloud(roomId).remove(rule.id)
        edit { rules -> rules.filterNot { it.id == rule.id } }
    }

    suspend fun editLocal(rule: DanmakuRule, value: String) {
        val trimmed = value.trim()
        require(trimmed.isNotEmpty()) { "请输入屏蔽内容" }
        if (rule.type == DanmakuRuleType.REGEX) Regex(DanmakuRuleFilter.normalizeRegex(trimmed), RegexOption.IGNORE_CASE)
        edit { rules -> rules.map { if (it.id == rule.id) it.copy(id = UUID.randomUUID().toString(), value = trimmed) else it } }
    }

    private fun cloud(roomId: String): DanmakuCloudGateway =
        if (live) LiveDanmakuCloudClient(roomId, cookieHeader, wbiQuery)
        else DanmakuCloudClient(cookieHeader)

    override fun close() { liveStore?.close() }
}

internal class DanmakuRulesViewModel private constructor(
    context: Context,
    private val savedStateHandle: SavedStateHandle,
    private val live: Boolean,
    args: Map<String, String>,
    cookieHeader: (String) -> String?,
    wbiQuery: (suspend (Map<String, String>) -> Map<String, String>)?,
    settings: SettingsRepository?,
) : ViewModel() {
    private val repository = DanmakuRulesRepository(context, live, cookieHeader, wbiQuery, settings)
    private val mutableState = MutableStateFlow(
        DanmakuRulesUiState(
            roomId = savedStateHandle.get<String>(ROOM_ID) ?: args["roomId"].orEmpty(),
            type = savedStateHandle.get<String>(RULE_TYPE)?.let {
                runCatching { DanmakuRuleType.valueOf(it) }.getOrNull()
            } ?: DanmakuRuleType.WORD,
            value = savedStateHandle.get<String>(RULE_VALUE).orEmpty(),
            sample = savedStateHandle.get<String>(SAMPLE).orEmpty(),
        ),
    )
    val state: StateFlow<DanmakuRulesUiState> = mutableState.asStateFlow()

    init {
        viewModelScope.launch {
            repository.rules.collect { rules -> mutableState.update { it.copy(rules = rules) } }
        }
        if (repository.canSynchronize(state.value.roomId)) synchronize()
    }

    fun setRoomId(value: String) {
        if (state.value.busy) return
        savedStateHandle[ROOM_ID] = value
        mutableState.update { it.copy(roomId = value) }
    }
    fun setValue(value: String) { if (!state.value.busy) updateValue(value) }
    fun setSample(value: String) {
        savedStateHandle[SAMPLE] = value
        mutableState.update { it.copy(sample = value) }
    }
    fun selectType(type: DanmakuRuleType) {
        if (!state.value.busy && (!live || type != DanmakuRuleType.REGEX)) {
            savedStateHandle[RULE_TYPE] = type.name
            mutableState.update { it.copy(type = type) }
        }
    }

    fun addCloud() {
        val snapshot = state.value
        perform {
            repository.addCloud(snapshot.roomId, snapshot.type, snapshot.value)
            updateValue("")
            "云端规则已添加"
        }
    }

    fun synchronize() {
        val roomId = state.value.roomId
        perform { repository.synchronize(roomId); "云端规则已同步" }
    }

    fun remove(rule: DanmakuRule) {
        val roomId = state.value.roomId
        perform {
            repository.remove(roomId, rule)
            if (rule.cloud) "已删除云端规则" else "已删除本地规则"
        }
    }

    fun edit(rule: DanmakuRule, value: String) {
        if (live || rule.type == DanmakuRuleType.USER || value == rule.value || value.isBlank()) return
        val roomId = state.value.roomId
        perform {
            if (rule.cloud) {
                repository.addCloud(roomId, rule.type, value)
                repository.remove(roomId, rule)
            } else repository.editLocal(rule, value)
            "添加成功"
        }
    }

    fun clearMessage() { mutableState.update { it.copy(message = "") } }

    private fun updateValue(value: String) {
        savedStateHandle[RULE_VALUE] = value
        mutableState.update { it.copy(value = value) }
    }

    private fun perform(block: suspend () -> String) {
        if (state.value.busy) return
        mutableState.update { it.copy(busy = true, message = "", isError = false) }
        viewModelScope.launch {
            try {
                val message = block()
                mutableState.update { it.copy(message = message) }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                val message = error.message ?: "操作失败"
                mutableState.update { it.copy(message = message, isError = true) }
                ToolLog.add("弹幕规则", message)
            } finally {
                mutableState.update { it.copy(busy = false) }
            }
        }
    }

    override fun onCleared() {
        repository.close()
        super.onCleared()
    }

    companion object {
        private const val ROOM_ID = "danmaku_room_id"
        private const val RULE_TYPE = "danmaku_rule_type"
        private const val RULE_VALUE = "danmaku_rule_value"
        private const val SAMPLE = "danmaku_sample"

        fun factory(
            context: Context,
            live: Boolean,
            args: Map<String, String>,
            cookieHeader: (String) -> String?,
            wbiQuery: (suspend (Map<String, String>) -> Map<String, String>)?,
            settings: SettingsRepository?,
        ): ViewModelProvider.Factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>, extras: CreationExtras): T {
                require(modelClass.isAssignableFrom(DanmakuRulesViewModel::class.java))
                return DanmakuRulesViewModel(context.applicationContext, extras.createSavedStateHandle(), live, args, cookieHeader, wbiQuery, settings) as T
            }
        }
    }
}
