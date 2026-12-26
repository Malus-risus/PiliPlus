package com.example.piliplus.feature.tools

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

internal data class DlnaUiState(
    val devices: List<DlnaDevice> = emptyList(),
    val currentDevice: DlnaDevice? = null,
    val discoveryAttempted: Boolean = false,
    val permissionPermanentlyDenied: Boolean = false,
    val preparing: Boolean = false,
    val mediaFailed: Boolean = false,
    val scanning: Boolean = false,
    val busy: Boolean = false,
    val message: String = "",
)

internal class DlnaViewModel(
    private val client: DlnaClient,
    private val args: Map<String, String>,
    private val media: DlnaMediaRepository? = null,
) : ViewModel() {
    private var mediaUrl = args["url"] ?: args["mediaUrl"].orEmpty()
    private val mutableState = MutableStateFlow(DlnaUiState())
    val state = mutableState.asStateFlow()
    private val notices = Channel<String>(Channel.BUFFERED)
    val messages = notices.receiveAsFlow()

    init {
        if (mediaUrl.isNotBlank() || args.keys.any { it in setOf("cid", "aid", "epId") }) prepare()
    }

    fun prepare() {
        if (state.value.preparing) return
        mutableState.update { it.copy(preparing = true, mediaFailed = false, message = "") }
        viewModelScope.launch {
            try {
                if (mediaUrl.isBlank()) {
                    mediaUrl = media?.resolve(
                        cid = args["cid"]?.toLongOrNull() ?: 0L,
                        aid = args["aid"]?.toLongOrNull(),
                        epId = args["epId"]?.toLongOrNull(),
                        qn = args["qn"]?.toIntOrNull() ?: 80,
                    ).orEmpty()
                }
                ToolsHttp.httpUri(mediaUrl)
                mutableState.update { it.copy(preparing = false) }
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (e: Exception) {
                val message = if (e is com.example.piliplus.core.network.ApiException) e.toolError() else "不支持投屏"
                mutableState.update { it.copy(preparing = false, mediaFailed = true, message = message) }
            }
        }
    }

    fun onLocalNetworkPermissionDenied(permanentlyDenied: Boolean) {
        mutableState.update { it.copy(
            discoveryAttempted = true, permissionPermanentlyDenied = permanentlyDenied,
            devices = emptyList(), currentDevice = null,
            message = if (permanentlyDenied) "局域网权限未授权，请在系统设置中允许附近的设备，返回后点击搜索"
                else "需要局域网权限才能搜索投屏设备",
        ) }
    }

    fun discover() {
        val current = state.value
        if (current.scanning || current.busy || current.preparing || current.mediaFailed) return
        mutableState.update { it.copy(
            discoveryAttempted = true, permissionPermanentlyDenied = false,
            scanning = true, devices = emptyList(), currentDevice = null, message = "",
        ) }
        viewModelScope.launch {
            try {
                val devices = client.discover { found -> mutableState.update { it.copy(devices = found) } }
                mutableState.update { it.copy(devices = devices, message = if (devices.isEmpty()) "没有设备" else "") }
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (error: Exception) {
                val message = "搜索设备失败，请检查网络后重试"
                mutableState.update { it.copy(message = message) }
                ToolLog.report("DLNA", message, error)
            } finally { mutableState.update { it.copy(scanning = false) } }
        }
    }

    fun castTo(device: DlnaDevice) {
        val request = state.value
        if (request.busy || request.currentDevice?.id == device.id || device !in request.devices) return
        if (mediaUrl.isEmpty()) { notices.trySend("不支持投屏"); return }
        mutableState.update { it.copy(busy = true, currentDevice = device) }
        viewModelScope.launch {
            try {
                client.transfer(request.currentDevice, device, mediaUrl, args["title"].orEmpty())
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (error: Exception) {
                mutableState.update { it.copy(currentDevice = null) }
                notices.trySend("投屏失败")
                ToolLog.report("DLNA", "投屏失败", error)
            } finally { mutableState.update { it.copy(busy = false) } }
        }
    }
}
