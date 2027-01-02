package com.example.piliplus.feature.browse

import android.content.ContentResolver
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.piliplus.core.data.LocalHistoryRepository
import com.example.piliplus.core.data.SettingsRepository
import com.example.piliplus.core.network.BiliRepository
import com.example.piliplus.core.network.ReplyVisibility
import com.example.piliplus.core.network.checkReply
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject

internal fun myReplyDestination(row: JsonObject): Pair<String, Map<String, String>> {
    val oid = row.str("oid")
    val root = row.number("root")
    val args = buildMap {
        put("rootRpId", if (root > 0) root.toString() else row.str("id"))
        if (root > 0) put("secondRpId", row.str("id"))
    }
    return when (row.number("type")) {
        1L -> "video" to args + ("aid" to oid)
        12L -> "article" to args + mapOf("id" to oid, "type" to "read")
        // PageUtils.pushDynFromId always resolves a rid with type 2.
        11L, 17L -> "dynamicDetail" to args + mapOf("rid" to oid, "type" to "2")
        else -> "replyDetail" to args + mapOf("oid" to oid, "type" to row.str("type"))
    }
}

internal fun myReplyUri(row: JsonObject): String {
    val root = row.number("root")
    val id = row.number("id")
    return "bilibili://comment/detail/" + row.number("type") + "/" + row.number("oid") + "/" +
        if (root > 0) "$root/?anchor=$id" else "$id/"
}

internal data class MyReplyState(
    val rows: List<JsonObject>? = null,
    val notice: String? = null,
    val error: String? = null,
    val loading: String? = null,
    val check: Pair<JsonObject, ReplyVisibility>? = null,
    val clipboard: String? = null,
    val share: BrowseCoverShare? = null,
    val pendingSave: List<String> = emptyList(),
)

internal class MyReplyViewModel(
    private val history: LocalHistoryRepository,
    private val repository: BiliRepository,
    private val settings: SettingsRepository,
    private val resolver: ContentResolver,
    private val pictures: BrowseCoverRepository,
) : ViewModel() {
    private val mutable = MutableStateFlow(MyReplyState())
    val state = mutable.asStateFlow()
    private val pretty = Json { prettyPrint = true }
    private var busy = false

    init { refresh() }

    private fun runAction(failure: String, onStarted: ((Job) -> Unit)? = null, action: suspend () -> Unit) {
        if (busy) return
        busy = true
        val job = viewModelScope.launch {
            try {
                action()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                val message = failure + error.message.orEmpty()
                mutable.update { if (it.rows == null) it.copy(error = message) else it.copy(notice = message) }
            } finally {
                busy = false
                mutable.update { it.copy(loading = null) }
            }
        }
        onStarted?.invoke(job)
    }

    private suspend fun load() {
        val rows = history.savedReplies()
        mutable.update { it.copy(rows = rows, error = null) }
    }

    fun refresh() = runAction("读取失败：") { load() }
    fun clear() = runAction("清空失败：") { history.clearSavedReplies(); load() }
    fun dismissCheck() = mutable.update { it.copy(check = null) }
    fun notice(value: String?) = mutable.update { it.copy(notice = value) }
    fun copied() = mutable.update { it.copy(clipboard = null) }

    fun addFilter(previous: String, selection: String) = runAction("保存失败：") {
        settings.addReplyFilter(previous, selection)
        notice("已保存")
    }

    fun awaitPermission(urls: List<String>) = mutable.update { it.copy(pendingSave = urls.toList()) }

    fun permissionResult(granted: Boolean) {
        val urls = state.value.pendingSave
        mutable.update { it.copy(pendingSave = emptyList()) }
        if (granted && urls.isNotEmpty()) pictureAction(urls, false)
    }

    fun shared() = mutable.update { it.copy(share = null) }

    fun pictureAction(urls: List<String>, share: Boolean) = runAction(if (share) "分享失败：" else "保存失败：") {
        if (share) {
            mutable.update { it.copy(loading = "loading...") }
            val result = pictures.share(urls.single())
            mutable.update { it.copy(share = result) }
        } else {
            if (!settings.preferences.value.bool("silentDownImg")) mutable.update { it.copy(loading = "正在下载原图") }
            pictures.savePictures(urls)
            notice(" 已保存 ")
        }
    }

    private fun hide(row: JsonObject) = mutable.update { s -> s.copy(rows = s.rows?.minus(row)) }

    fun block(row: JsonObject, notify: Boolean = true) = runAction("屏蔽失败：") {
        val mid = row.number("mid")
        settings.blockUser(mid)
        hide(row)
        if (notify) notice("屏蔽成功")
    }

    fun report(row: JsonObject, reason: Int, description: String?, blacklist: Boolean, onStarted: ((Job) -> Unit)?) =
        runAction("提交失败：", onStarted) {
            mutable.update { it.copy(loading = "loading...") }
            repository.reportReply(row.number("oid"), row.number("id"), reason, description, blacklist)
            hide(row)
            notice("举报成功")
        }

    fun delete(row: JsonObject, localOnly: Boolean, onStarted: ((Job) -> Unit)? = null) {
        val localDelete = if (localOnly) history.acceptOperation() else null
        runAction("删除失败, ", onStarted) {
            if (localDelete != null) history.deleteSavedReply(row.number("id"), localDelete) else {
                mutable.update { it.copy(loading = "删除中...") }
                val type = row.number("type")
                require(row.number("oid") > 0 && type in 1..Int.MAX_VALUE.toLong()) { "评论标识缺失" }
                repository.deleteReply(row.number("oid"), row.number("id"), type.toInt())
                notice("删除成功")
            }
            hide(row)
        }
    }

    fun check(row: JsonObject) = runAction("获取评论主列表时发生错误：") {
        val result = repository.checkReply(row.number("oid"), row.number("type").toInt(), row.number("id"), row.number("root"))
        mutable.update { it.copy(check = row to result) }
    }

    fun export(uri: Uri? = null) = runAction("导出失败：") {
        val rows = checkNotNull(state.value.rows)
        val text = withContext(Dispatchers.Default) { pretty.encodeToString(JsonArray.serializer(), JsonArray(rows)) }
        if (uri == null) mutable.update { it.copy(clipboard = text) } else {
            withContext(Dispatchers.IO) {
                require(uri.scheme == "content")
                requireNotNull(resolver.openOutputStream(uri, "wt")).bufferedWriter().use { it.write(text) }
            }
            notice("已保存")
        }
    }

    fun importText(text: String) = importReplies { text }
    fun importFile(uri: Uri) = importReplies {
        withContext(Dispatchers.IO) {
            require(uri.scheme == "content")
            java.io.InputStreamReader(requireNotNull(resolver.openInputStream(uri)), Charsets.UTF_8.newDecoder()).buffered().use { input ->
                val buffer = CharArray(8192)
                buildString {
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        require(length + count <= 64 * 1024 * 1024) { "数据包过大" }
                        append(buffer, 0, count)
                    }
                }
            }
        }
    }

    private fun importReplies(read: suspend () -> String) {
        val operation = history.acceptOperation()
        runAction("导入失败：") {
            val text = read()
            val values = withContext(Dispatchers.Default) {
                try { Json.parseToJsonElement(text.removePrefix("\uFEFF")) as? JsonArray } catch (_: IllegalArgumentException) { null }
            }
            if (values == null) return@runAction notice("解析json失败：需要评论列表")
            history.importSavedReplies(values, operation)
            load()
            notice("导入成功")
        }
    }
}
