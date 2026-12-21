package com.example.piliplus.feature.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.piliplus.core.data.LocalHistoryRepository
import com.example.piliplus.core.data.SettingDescriptor
import com.example.piliplus.core.data.SettingsRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonElement

class SettingsViewModel(private val settings: SettingsRepository, private val history: LocalHistoryRepository) : ViewModel() {
    private val _message = MutableStateFlow<String?>(null)
    val message = _message.asStateFlow()
    fun set(descriptor: SettingDescriptor, value: JsonElement) = runAction {
        settings.set(descriptor.key, value, descriptor.box)
        "已保存 ${descriptor.label}"
    }
    fun reset(descriptor: SettingDescriptor) = runAction { settings.reset(descriptor.key, descriptor.box); "已恢复默认" }
    fun importJson(text: String) = runAction { settings.importJson(text); "已导入设置" }
    fun clearSearchHistory() = runAction { history.clearSearch(); "已清空搜索历史" }
    fun clearWatchHistory() = runAction { history.clear(); "已清空本地观看历史" }
    fun clearCache() = runAction { history.clearCache(); "已清空本地数据缓存" }
    fun resetAll() = runAction { settings.resetAll(); "已恢复全部设置默认值" }
    private fun runAction(action: suspend () -> String) = viewModelScope.launch {
        try { _message.value = action() }
        catch (cancelled: CancellationException) { throw cancelled }
        catch (error: Exception) { _message.value = error.message ?: "操作失败" }
    }
}
