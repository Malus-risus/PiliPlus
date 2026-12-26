package com.example.piliplus.feature.tools

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.piliplus.core.data.SettingsRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

internal data class ToolLogsUiState(
    val entries: List<ToolLogEntry> = emptyList(),
    val info: ToolLogInfo? = null,
    val enabled: Boolean = true,
    val ready: Boolean = false,
    val failed: Boolean = false,
    val busy: Boolean = false,
)

internal class ToolLogsViewModel(
    private val context: Context,
    private val settings: SettingsRepository?,
) : ViewModel() {
    private val mutable = MutableStateFlow(ToolLogsUiState())
    val state = mutable.asStateFlow()
    private val notices = Channel<String>(Channel.BUFFERED)
    val messages = notices.receiveAsFlow()

    init { load() }

    fun load() {
        if (state.value.busy || state.value.ready) return
        mutable.update { it.copy(busy = true, failed = false) }
        viewModelScope.launch {
            try {
                ToolLog.initialize(context, settings)
                val preferences = (settings ?: ToolLog.settings()).preferences
                combine(ToolLog.entries, preferences) { entries, prefs ->
                    entries to prefs.bool("enableLog", true)
                }.collect { (entries, enabled) ->
                    mutable.update { it.copy(entries = entries, enabled = enabled, info = ToolLog.info,
                        ready = true, busy = it.ready && it.busy) }
                }
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { mutable.update { it.copy(busy = false, failed = true) } }
        }
    }

    private fun change(failure: String, action: suspend () -> String) {
        if (!state.value.ready || state.value.busy) return
        mutable.update { it.copy(busy = true) }
        viewModelScope.launch {
            try { notices.send(action()) }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { notices.send(failure) }
            finally { mutable.update { it.copy(busy = false) } }
        }
    }

    fun toggle() = change("保存失败") {
        val next = !state.value.enabled
        (settings ?: ToolLog.settings()).setBoolean("enableLog", next)
        mutable.update { it.copy(enabled = next) }
        if (next) "已开启，重启生效" else "已关闭，重启生效"
    }

    fun clear() = change("清除失败") {
        ToolLog.clearLogs()
        "已清空"
    }

    fun reportManual() {
        if (!BuildConfig.DEBUG) return
        viewModelScope.launch {
            repeat(4) {
                delay(3_500)
                ToolLog.report("Manual", "Manual", Throwable("Manual"))
            }
        }
    }
}
