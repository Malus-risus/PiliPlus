package com.example.piliplus.feature.tools

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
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
    val title: String = "",
    val devices: List<DlnaDevice> = emptyList(),
    val currentDevice: DlnaDevice? = null,
    val discoveryAttempted: Boolean = false,
    val permissionPermanentlyDenied: Boolean = false,
    val scanning: Boolean = false,
    val busy: Boolean = false,
    val message: String = "",
)

internal class DlnaViewModel(private val client: DlnaClient, args: Map<String, String>) : ViewModel() {
    private val mutableState = MutableStateFlow(DlnaUiState(
        mediaUrl = args["url"] ?: args["mediaUrl"].orEmpty(),
        title = args["title"].orEmpty(),
    ))
    val state: StateFlow<DlnaUiState> = mutableState.asStateFlow()

    fun onLocalNetworkPermissionDenied(permanentlyDenied: Boolean) {
        mutableState.update { it.copy(
            discoveryAttempted = true, permissionPermanentlyDenied = permanentlyDenied,
            message = if (permanentlyDenied) "局域网权限未授权，请在系统设置中允许附近的设备，返回后点击搜索"
                else "需要局域网权限才能搜索投屏设备",
        ) }
    }

    fun discover() {
        if (state.value.scanning || state.value.busy) return
        mutableState.update { it.copy(
            discoveryAttempted = true, permissionPermanentlyDenied = false,
            scanning = true, devices = emptyList(), currentDevice = null, message = "",
        ) }
        viewModelScope.launch {
            try {
                val devices = client.discover { found -> mutableState.update { it.copy(devices = found) } }
                mutableState.update { it.copy(devices = devices, message = if (devices.isEmpty()) "没有设备" else "") }
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (error: Exception) { reportFailure(error, "搜索设备失败，请检查网络后重试") }
            finally { mutableState.update { it.copy(scanning = false) } }
        }
    }

    fun castTo(device: DlnaDevice) {
        val request = state.value
        if (request.busy || request.currentDevice?.id == device.id) return
        mutableState.update { it.copy(busy = true, message = "") }
        viewModelScope.launch {
            try {
                request.currentDevice?.let { client.pause(it) }
                client.setMedia(device, request.mediaUrl, request.title)
                client.play(device)
                mutableState.update { it.copy(currentDevice = device) }
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (error: Exception) { reportFailure(error, "投屏失败") }
            finally { mutableState.update { it.copy(busy = false) } }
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
            return DlnaViewModel(DlnaClient(applicationContext), initialArgs) as T
        }
    }
}
