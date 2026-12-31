package com.example.piliplus.feature.browse

import android.net.Uri
import androidx.lifecycle.viewModelScope
import com.example.piliplus.core.data.SettingsJsonCodec
import com.example.piliplus.core.data.SettingsRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.longOrNull

internal fun encodeBlacklist(mids: Set<Long>): String = SettingsJsonCodec.json.encodeToString(
    JsonArray.serializer(), JsonArray(mids.map(::JsonPrimitive)),
)

internal data class BlacklistTransferState(
    val entering: Boolean = false, val preview: JsonArray? = null, val inputError: String? = null,
)

internal class BlacklistViewModel(
    source: BrowseDataSource,
    currentMid: Long?,
    private val settings: SettingsRepository,
    private val files: SearchHistoryStore,
    private val operations: CoroutineScope,
    private val owner: Long,
    private val isCurrent: () -> Boolean,
    private val saveError: (String) -> Unit,
) : BrowseViewModel(source, "blacklist", emptyMap(), currentMid) {
    private val transfer = MutableStateFlow(BlacklistTransferState())
    val transferState = transfer.asStateFlow()

    fun notice(text: String) = replyNotice(text)
    fun add(mid: Long) = edit(add = setOf(mid))
    fun remove(mid: Long) = edit(remove = mid)

    private fun edit(add: Set<Long> = emptySet(), remove: Long? = null) {
        if (!isCurrent()) return
        operations.launch(Dispatchers.Main.immediate) {
            settings.editBlockedUsers(owner, add, remove)
        }
    }

    override fun onCleared() {
        super.onCleared()
        // A trip to a member page keeps the navigation entry and its online list alive.
        val online = state.value.items.mapNotNullTo(linkedSetOf()) { it.id.toLongOrNull() }
        operations.launch(Dispatchers.Main.immediate) {
            try {
                settings.finishBlacklist(owner, online, isCurrent)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                saveError(error.message ?: "保存失败")
            }
        }
    }

    fun showInput(entering: Boolean) {
        transfer.value = BlacklistTransferState(entering)
    }

    private fun importError(message: String) {
        if (transfer.value.entering) transfer.value = BlacklistTransferState(true, inputError = message)
        else notice(message)
    }

    fun importText(text: String, preview: Boolean = false) {
        val data = try {
            Json.parseToJsonElement(text) as? JsonArray ?: return importError("解析json失败：需要 UID 列表")
        } catch (failure: IllegalArgumentException) {
            return importError("解析json失败：" + failure.message)
        }
        if (preview) transfer.value = BlacklistTransferState(preview = data) else merge(data)
    }

    fun confirmPreview() {
        transfer.value.preview?.let { data ->
            showInput(false)
            merge(data)
        }
    }

    private fun merge(data: JsonArray) {
        val mids = data.mapTo(linkedSetOf()) {
            (it as? JsonPrimitive)?.takeUnless(JsonPrimitive::isString)?.longOrNull
                ?: return importError("导入失败：黑名单数据格式不正确")
        }
        edit(add = mids)
        showInput(false)
        notice("导入成功")
    }

    fun importFile(uri: Uri) = fileOperation("导入失败") { importText(files.read(uri)) }
    fun exportFile(uri: Uri) = fileOperation("保存失败") {
        files.write(uri, encodeBlacklist(settings.preferences.value.blackMids))
        notice("已保存")
    }

    private fun fileOperation(message: String, block: suspend () -> Unit) {
        viewModelScope.launch {
            try { block() }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (failure: Exception) { notice("$message：" + failure.message) }
        }
    }
}
