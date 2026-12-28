package com.example.piliplus.feature.tools

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.piliplus.core.data.DanmakuRule
import com.example.piliplus.core.data.DanmakuRuleType
import com.example.piliplus.core.data.SettingsRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch

internal sealed interface DanmakuRulesRepository : AutoCloseable {
    val rules: StateFlow<List<DanmakuRule>>
    suspend fun synchronize(): String?
    suspend fun add(type: DanmakuRuleType, value: String)
    suspend fun remove(rule: DanmakuRule)
}

internal class VideoDanmakuRules(
    private val client: DanmakuCloudClient,
    private val settings: SettingsRepository,
    private val operationScope: CoroutineScope,
) : DanmakuRulesRepository {
    private val generation = settings.videoDanmakuRulesGeneration
    private val session = MutableStateFlow(emptyList<DanmakuRule>())
    override val rules = session.asStateFlow()

    override suspend fun synchronize(): String? {
        val result = client.rules()
        // A matching cloud row must not silently re-enable an old native opt-out.
        val disabled = settings.videoDanmakuRules.value.filter { it.cloud && !it.enabled }.associateBy { it.id }
        session.value += result.rules.map { rule ->
            val prior = disabled[rule.id]
            if (prior?.type == rule.type && prior.value == rule.value) rule.copy(enabled = false) else rule
        }
        return result.toast
    }

    override suspend fun add(type: DanmakuRuleType, value: String) {
        val added = client.add(type, value)
        session.value += added
    }

    override suspend fun remove(rule: DanmakuRule) {
        client.remove(rule.id)
        // Repeated fetches can append the same cloud ID. Remove only the selected row.
        val index = session.value.indexOfFirst { it === rule }
        if (index >= 0) session.value = session.value.toMutableList().apply { removeAt(index) }
    }

    override fun close() {
        val snapshot = session.value
        // The navigation entry's scope has already been cancelled by onCleared.
        operationScope.launch(start = CoroutineStart.UNDISPATCHED) {
            try {
                settings.editVideoDanmakuRules(generation) { snapshot }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                ToolLog.add("弹幕规则", "保存弹幕屏蔽规则失败")
            }
        }
    }
}

internal class DanmakuRulesViewModel(
    private val repository: DanmakuRulesRepository,
) : ViewModel() {
    val rules = repository.rules
    private val mutableLoading = MutableStateFlow<String?>(null)
    val loading = mutableLoading.asStateFlow()
    private val notices = Channel<String>(Channel.BUFFERED)
    val messages = notices.receiveAsFlow()
    val live = repository is LiveDanmakuRuleStore

    init {
        perform("正在同步弹幕屏蔽规则……") { repository.synchronize()?.let(::notice) }
    }

    fun remove(rule: DanmakuRule) = perform("正在删除弹幕屏蔽规则……") {
        repository.remove(rule)
        notice(when {
            !live -> "删除成功"
            rule.cloud -> "已删除云端规则"
            else -> "已删除本地规则"
        })
    }

    fun submit(type: DanmakuRuleType, value: String, previous: DanmakuRule?) {
        if (value.isBlank() || previous?.value == value) return
        if (previous != null && (live || previous.type != type || type == DanmakuRuleType.USER)) return
        val adding = "正在添加弹幕屏蔽规则……"
        perform(if (previous == null) adding else "正在删除弹幕屏蔽规则……") {
            if (previous != null) {
                // Do not delete a rule if local validation would prevent sending its replacement.
                validateVideoRule(type, value)
                try {
                    repository.remove(previous)
                    notice("删除成功")
                } catch (error: DanmakuRuleRejected) {
                    // Flutter still tries to add after a business rejection of the deletion.
                    notice(error.message ?: "删除失败")
                }
                mutableLoading.value = adding
            }
            repository.add(type, value)
            notice(if (live) "云端规则已添加" else "添加成功")
        }
    }

    private fun notice(message: String) { notices.trySend(message) }

    private fun perform(message: String, block: suspend () -> Unit) {
        if (loading.value != null) return
        mutableLoading.value = message
        viewModelScope.launch {
            try {
                block()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                val failure = error.message ?: "操作失败"
                notice(failure)
                ToolLog.add("弹幕规则", failure)
            } finally {
                mutableLoading.value = null
            }
        }
    }

    override fun onCleared() {
        repository.close()
        super.onCleared()
    }
}
