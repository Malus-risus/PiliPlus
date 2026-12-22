package com.example.piliplus.feature.settings

import androidx.lifecycle.ViewModel
import com.example.piliplus.core.data.WebDavConfig
import com.example.piliplus.core.data.WebDavDevice
import com.example.piliplus.core.data.WebDavRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class WebDavUiState(val configuration: WebDavConfig = WebDavConfig())

class WebDavViewModel(
    private val repository: WebDavRepository,
    private val operationScope: CoroutineScope,
    private val initialDevice: WebDavDevice = WebDavDevice.PHONE,
) : ViewModel() {
    private val _state = MutableStateFlow(WebDavUiState(repository.currentConfiguration))
    val state = _state.asStateFlow()

    fun setUri(value: String) = edit { it.copy(uri = value) }
    fun setUsername(value: String) = edit { it.copy(username = value) }
    fun setPassword(value: String) = edit { it.copy(password = value) }
    fun setDirectory(value: String) = edit { it.copy(directory = value) }

    fun save() {
        val configuration = _state.value.configuration
        operationScope.launch(start = CoroutineStart.UNDISPATCHED) {
            try {
                repository.saveConfiguration(configuration)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                error.printStackTrace()
                return@launch
            }
            if (_state.value.configuration.uri.isEmpty()) return@launch
            try {
                repository.checkConnection(repository.currentConfiguration)
                _notices.emit("配置成功")
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                _notices.emit("配置失败: $error")
            }
        }
    }

    fun backup() {
        transfer("备份成功", "备份失败") { repository.backup(initialDevice) }
    }

    fun restore() {
        transfer("恢复成功", "恢复失败") { repository.restore(initialDevice) }
    }

    private fun edit(transform: (WebDavConfig) -> WebDavConfig) {
        _state.update { it.copy(configuration = transform(it.configuration)) }
    }

    private fun transfer(success: String, failure: String, action: suspend () -> Unit) {
        operationScope.launch(start = CoroutineStart.UNDISPATCHED) {
            try {
                action()
                _notices.emit(success)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                _notices.emit((error as? WebDavRepository.Failure)?.notice ?: "$failure: $error")
            }
        }
    }

    companion object {
        private val _notices = MutableSharedFlow<String>(extraBufferCapacity = 32)
        val notices = _notices.asSharedFlow()
    }
}
