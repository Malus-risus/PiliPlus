package com.example.piliplus.feature.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.piliplus.core.data.WebDavConfig
import com.example.piliplus.core.data.WebDavDevice
import com.example.piliplus.core.data.WebDavRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

enum class WebDavOperation { SAVE, CHECK, BACKUP, RESTORE }

data class WebDavUiState(
    val configuration: WebDavConfig = WebDavConfig(),
    val device: WebDavDevice = WebDavDevice.PHONE,
    val ready: Boolean = false,
    val storageError: String? = null,
    val credentialError: String? = null,
    val dirty: Boolean = false,
    val operation: WebDavOperation? = null,
    val includeConnection: Boolean = false,
    val backupLocation: String? = null,
    val message: String? = null,
    val error: String? = null,
)

class WebDavViewModel(private val repository: WebDavRepository, initialDevice: WebDavDevice = WebDavDevice.PHONE) : ViewModel() {
    private val _state = MutableStateFlow(WebDavUiState(device = initialDevice))
    val state = _state.asStateFlow()
    private var operation: Job? = null

    init {
        viewModelScope.launch {
            combine(repository.configuration, repository.ready, repository.storageError, repository.credentialError) { config, ready, storage, credentials ->
                WebDavUiState(configuration = config, ready = ready, storageError = storage, credentialError = credentials)
            }.collect { stored ->
                _state.update { previous ->
                    val displayed = if (previous.dirty || previous.operation != null) previous.configuration else stored.configuration
                    previous.copy(configuration = displayed, ready = stored.ready, storageError = stored.storageError,
                        credentialError = stored.credentialError,
                        backupLocation = repository.backupLocation(displayed, previous.device))
                }
            }
        }
    }

    fun setUri(value: String) = edit { it.copy(uri = value) }
    fun setUsername(value: String) = edit { it.copy(username = value) }
    fun setPassword(value: String) = edit { it.copy(password = value) }
    fun setDirectory(value: String) = edit { it.copy(directory = value) }

    fun setDevice(value: WebDavDevice) {
        if (_state.value.operation == null) _state.update {
            it.copy(device = value, backupLocation = repository.backupLocation(it.configuration, value))
        }
    }

    fun setIncludeConnection(value: Boolean) {
        if (_state.value.operation == null) _state.update { it.copy(includeConnection = value) }
    }

    fun save(checkConnection: Boolean = false) = runAction(WebDavOperation.SAVE) { before ->
        val config = repository.saveConfiguration(before.configuration)
        _state.update { it.copy(configuration = config, dirty = false, message = "配置已保存",
            backupLocation = repository.backupLocation(config, it.device)) }
        if (checkConnection && config.uri.isNotEmpty()) {
            repository.checkConnection(config)
            "配置已保存，连接与备份目录检查成功"
        } else "配置已保存"
    }

    fun checkConnection() = runAction(WebDavOperation.CHECK) { before ->
        check(before.credentialError == null || before.dirty) { "请先重新保存 WebDAV 登录配置" }
        repository.checkConnection(before.configuration)
        "连接成功，备份目录已就绪"
    }

    fun backup() = runAction(WebDavOperation.BACKUP, requireSaved = true) { before ->
        repository.backup(before.includeConnection, before.device)
        "设置备份已上传"
    }

    fun restore() = runAction(WebDavOperation.RESTORE, requireSaved = true) { before ->
        repository.restore(before.includeConnection, before.device)
        "设置已恢复"
    }

    fun cancelOperation() { operation?.cancel() }

    private fun edit(transform: (WebDavConfig) -> WebDavConfig) {
        if (!_state.value.ready || _state.value.operation != null) return
        _state.update {
            val config = transform(it.configuration)
            it.copy(configuration = config, dirty = true, message = null, error = null,
                backupLocation = repository.backupLocation(config, it.device))
        }
    }

    private fun runAction(
        action: WebDavOperation,
        requireSaved: Boolean = false,
        block: suspend (WebDavUiState) -> String,
    ) {
        val before = _state.value
        if (!before.ready || before.operation != null) return
        if (requireSaved && (before.dirty || before.storageError != null || before.credentialError != null)) {
            _state.update { it.copy(error = before.credentialError ?: "请先成功保存配置并恢复本地设置存储") }
            return
        }
        _state.update { it.copy(operation = action, message = null, error = null) }
        operation = viewModelScope.launch {
            try {
                val message = block(before)
                _state.update { it.copy(message = message, error = null) }
            } catch (cancelled: CancellationException) {
                _state.update { it.copy(message = "操作已取消") }
                throw cancelled
            } catch (error: Exception) {
                _state.update { it.copy(error = error.message ?: "WebDAV 操作失败") }
            } finally {
                _state.update {
                    val config = if (it.dirty || action == WebDavOperation.SAVE) it.configuration else repository.currentConfiguration
                    it.copy(operation = null, configuration = config, backupLocation = repository.backupLocation(config, it.device))
                }
                operation = null
            }
        }
    }
}
