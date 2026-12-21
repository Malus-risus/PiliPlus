package com.example.piliplus.feature.tools

import android.content.Context
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.CreationExtras
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

internal data class DlnaUiState(
    val mediaUrl: String = "",
    val title: String = "PiliPlus",
    val seekSeconds: String = "",
    val devices: List<DlnaDevice> = emptyList(),
    val currentDevice: DlnaDevice? = null,
    val position: DlnaPosition? = null,
    val discoveryAttempted: Boolean = false,
    val scanning: Boolean = false,
    val busy: Boolean = false,
    val message: String = "",
)

internal class DlnaViewModel(
    private val client: DlnaClient,
    private val savedStateHandle: SavedStateHandle,
    args: Map<String, String>,
) : ViewModel() {
    private val mutableState = MutableStateFlow(
        DlnaUiState(
            mediaUrl = savedStateHandle.get<String>(MEDIA_URL) ?: args["url"] ?: args["mediaUrl"].orEmpty(),
            title = savedStateHandle.get<String>(TITLE) ?: args["title"] ?: "PiliPlus",
            seekSeconds = savedStateHandle.get<String>(SEEK_SECONDS) ?: "",
        ),
    )
    val state: StateFlow<DlnaUiState> = mutableState.asStateFlow()

    fun setMediaUrl(value: String) {
        savedStateHandle[MEDIA_URL] = value
        mutableState.update { it.copy(mediaUrl = value) }
    }

    fun setTitle(value: String) {
        savedStateHandle[TITLE] = value
        mutableState.update { it.copy(title = value) }
    }

    fun setSeekSeconds(value: String) {
        savedStateHandle[SEEK_SECONDS] = value
        mutableState.update { it.copy(seekSeconds = value) }
    }

    fun onLocalNetworkPermissionDenied() {
        mutableState.update {
            it.copy(discoveryAttempted = true, message = "请允许局域网权限后重试搜索")
        }
    }

    fun discover() {
        if (mutableState.value.scanning) return
        mutableState.update {
            it.copy(discoveryAttempted = true, scanning = true, message = "正在搜索局域网中的投屏设备")
        }
        viewModelScope.launch {
            try {
                val devices = client.discover().toList()
                mutableState.update {
                    it.copy(
                        devices = devices,
                        message = if (devices.isEmpty()) "没有找到设备，请确认电视和手机连接同一网络"
                        else "已发现 ${devices.size} 台设备",
                    )
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                reportFailure(error, "设备搜索失败")
            } finally {
                mutableState.update { it.copy(scanning = false) }
            }
        }
    }

    fun castTo(device: DlnaDevice) {
        val request = mutableState.value
        perform {
            request.currentDevice?.takeIf { it.id != device.id }?.let { client.pause(it) }
            client.setMedia(device, request.mediaUrl, request.title)
            client.play(device)
            mutableState.update { it.copy(currentDevice = device, position = null) }
            "正在 ${device.name} 播放"
        }
    }

    fun play() = performOnCurrent { device ->
        client.play(device)
        "已继续播放"
    }

    fun pause() = performOnCurrent { device ->
        client.pause(device)
        "已暂停"
    }

    fun stop() = performOnCurrent { device ->
        client.stop(device)
        "已停止"
    }

    fun refreshPosition() = performOnCurrent { device ->
        val position = client.position(device)
        mutableState.update { it.copy(position = position) }
        "${position.positionMs / 1_000} / ${position.durationMs / 1_000} 秒"
    }

    fun seek() {
        val request = mutableState.value
        val device = request.currentDevice ?: return
        perform {
            val seconds = request.seekSeconds.toLongOrNull()
                ?.takeIf { it >= 0 && it <= Long.MAX_VALUE / 1_000 }
                ?: error("请输入有效的秒数")
            client.seek(device, seconds * 1_000)
            "已跳转到 $seconds 秒"
        }
    }

    private fun performOnCurrent(action: suspend (DlnaDevice) -> String) {
        val device = mutableState.value.currentDevice ?: return
        perform { action(device) }
    }

    private fun perform(action: suspend () -> String) {
        if (mutableState.value.busy) return
        mutableState.update { it.copy(busy = true) }
        viewModelScope.launch {
            try {
                val message = action()
                mutableState.update { it.copy(message = message) }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                reportFailure(error, "投屏失败")
            } finally {
                mutableState.update { it.copy(busy = false) }
            }
        }
    }

    private fun reportFailure(error: Exception, fallback: String) {
        val message = error.message ?: fallback
        mutableState.update { it.copy(message = message) }
        ToolLog.add("DLNA", message)
    }

    class Factory(context: Context, args: Map<String, String>) : ViewModelProvider.Factory {
        private val applicationContext = context.applicationContext
        private val initialArgs = args.toMap()

        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>, extras: CreationExtras): T {
            require(modelClass.isAssignableFrom(DlnaViewModel::class.java))
            return DlnaViewModel(
                client = DlnaClient(applicationContext),
                savedStateHandle = extras.createSavedStateHandle(),
                args = initialArgs,
            ) as T
        }
    }

    private companion object {
        const val MEDIA_URL = "dlna_media_url"
        const val TITLE = "dlna_title"
        const val SEEK_SECONDS = "dlna_seek_seconds"
    }
}