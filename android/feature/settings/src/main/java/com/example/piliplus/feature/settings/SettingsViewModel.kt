package com.example.piliplus.feature.settings

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.piliplus.core.data.SettingDescriptor
import com.example.piliplus.core.data.SessionRepository
import com.example.piliplus.core.data.SettingsCatalog
import com.example.piliplus.core.data.SettingsRepository
import com.example.piliplus.core.network.BiliApiClient
import com.example.piliplus.core.network.BiliRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonElement

internal data class SettingsUiState(
    val catalog: List<SettingDescriptor> = SettingsCatalog.normalize(emptyList()),
    val catalogError: String? = null,
    val message: String? = null,
    val messageId: Long = 0,
)

internal class SettingsViewModel(
    context: Context,
    private val settings: SettingsRepository,
    providedSessions: SessionRepository? = null,
    providedOperationScope: CoroutineScope? = null,
    providedRepository: BiliRepository? = null,
) : ViewModel() {
    val operationScope = providedOperationScope ?: viewModelScope
    val sessions = providedSessions ?: SessionRepository(context.applicationContext, operationScope)
    val repository = providedRepository ?: BiliRepository(BiliApiClient(session = sessions))
    private val mutableState = MutableStateFlow(SettingsUiState())
    val state = mutableState.asStateFlow()

    init {
        val applicationContext = context.applicationContext
        viewModelScope.launch {
            try {
                val catalog = withContext(Dispatchers.IO) { SettingsCatalog.read(applicationContext) }
                mutableState.update { it.copy(catalog = catalog, catalogError = null) }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                mutableState.update { it.copy(catalogError = "无法读取设置目录，请重新打开设置") }
            }
        }
    }

    fun set(descriptor: SettingDescriptor, value: JsonElement, onSaved: () -> Unit = {}) {
        viewModelScope.launch {
            try {
                settings.set(descriptor.key, value, descriptor.box)
                if (descriptor.needReboot) showMessage("重启生效")
                onSaved()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                showMessage(error.message ?: "设置保存失败")
            }
        }
    }

    fun reset(descriptor: SettingDescriptor, onSaved: () -> Unit = {}) {
        viewModelScope.launch {
            try {
                settings.reset(descriptor.key, descriptor.box)
                onSaved()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                showMessage(error.message ?: "设置重置失败")
            }
        }
    }

    fun showMessage(message: String) {
        mutableState.update { it.copy(message = message, messageId = it.messageId + 1) }
    }

    fun consumeMessage(messageId: Long) {
        mutableState.update { if (it.messageId == messageId) it.copy(message = null) else it }
    }
}
