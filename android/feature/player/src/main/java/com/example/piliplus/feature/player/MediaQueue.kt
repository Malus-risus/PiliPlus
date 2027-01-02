package com.example.piliplus.feature.player

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.piliplus.core.network.BiliApiClient
import com.example.piliplus.core.network.BiliEndpoints
import com.example.piliplus.core.network.BiliRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject

internal data class MediaEntry(val id: Long, val type: Long, val raw: JsonObject) {
    val video: VideoPlaylistItem? = raw.objects("pages").firstOrNull()?.number("id")
        ?.takeIf { type == 2L && it > 0 && raw.text("bv_id").isNotBlank() }
        ?.let { VideoPlaylistItem(raw.text("bv_id"), it, raw.text("title")) }
}

internal fun mediaEntries(data: JsonObject) = data.objects("media_list").mapNotNull {
    val id = it.number("id")
    val type = it.number("type")
    if (id > 0 && type > 0) MediaEntry(id, type, it) else null
}

internal data class MediaQueue(
    val type: Int, val id: Long, val title: String, val count: Int?, val anchor: Long?,
    val descending: Boolean, val ownedFolder: Boolean = false, val entries: List<MediaEntry> = emptyList(),
    val loading: Boolean = false, val end: Boolean = false, val start: Boolean = true,
    val notice: String? = null, val pending: VideoPlaylistItem? = null,
) {
    val allowRemoval: Boolean get() = type == 2 || ownedFolder

    fun query(previous: Boolean = false): Map<String, Any?> {
        val cursor = if (previous) entries.firstOrNull() else entries.lastOrNull()
        return buildMap {
            put("mobi_app", "web")
            put("type", type)
            put("biz_id", id)
            (cursor?.id ?: anchor)?.let { put("oid", it) }
            cursor?.let { put("otype", it.type) }
            put("ps", 20)
            put("direction", previous)
            put("desc", descending)
            put("sort_field", 1)
            put("tid", 0)
            put("with_current", cursor == null && !start)
        }
    }

    fun merge(page: List<MediaEntry>, previous: Boolean): MediaQueue {
        val merged = (if (previous) page + entries else entries + page).distinctBy { it.type to it.id }
        val exhausted = merged.size == entries.size
        val complete = count != null && merged.size >= count
        return copy(entries = merged, loading = false, notice = null,
            start = start || complete || previous && exhausted, end = end || complete || !previous && exhausted)
    }

    fun reversed() = MediaQueue(type, id, title, count, null, !descending, ownedFolder)

    companion object {
        fun from(args: Map<String, String>): MediaQueue? {
            val type = when (args["sourceType"]) {
                "watchLater" -> 2
                "fav", "playlist" -> 3
                else -> return null
            }
            val id = args["mediaId"]?.toLongOrNull()?.takeIf { it > 0 } ?: return null
            // Playlist links request continuation without supplying an oid.
            val continuing = args["isContinuePlaying"] == "true"
            val anchor = args["oid"]?.toLongOrNull()?.takeIf { it > 0 && continuing }
            return MediaQueue(type, id, args["favTitle"].orEmpty().ifBlank { "稍后再看" },
                args["count"]?.toIntOrNull()?.takeIf { it > 0 }, anchor, args["desc"].toBoolean(),
                ownedFolder = args["sourceType"] == "fav" && args["isOwner"] == "true", start = !continuing)
        }
    }
}

internal class MediaQueueViewModel(initial: MediaQueue?, api: BiliApiClient?) : ViewModel() {
    private val mutable = MutableStateFlow(initial?.takeIf { api != null })
    val state = mutable.asStateFlow()
    private val bound = api?.let { BiliRepository(it) }

    init { load() }

    // The video survives a change of MAIN. Its original queue must never be rebound.
    fun retire() {
        if (mutable.value == null) return
        mutable.value = null
        viewModelScope.cancel()
    }

    fun load(previous: Boolean = false, reverse: Boolean = false) {
        val current = mutable.value ?: return
        if (current.loading || (!reverse && (if (previous) current.start else current.end))) return
        val request = if (reverse) current.reversed() else current
        fetch(current) { repository ->
            val page = mediaEntries(repository.api.get(BiliEndpoints.mediaList, request.query(previous)))
            val next = request.merge(page, previous)
            if (reverse) next.copy(pending = page.firstNotNullOfOrNull { it.video }) else next
        }
    }

    fun consumed() { mutable.value = mutable.value?.copy(pending = null) }

    fun clearNotice() { mutable.value = mutable.value?.copy(notice = null) }

    fun addLater(entry: MediaEntry) {
        val current = mutable.value ?: return
        if (current.loading || entry !in current.entries) return
        fetch(current) { repository ->
            val bvid = entry.raw.text("bv_id")
            require(bvid.isNotBlank()) { "视频标识缺失" }
            repository.addWatchLater(bvid)
            current.copy(notice = "yeah！稍后再看")
        }
    }

    fun remove(entry: MediaEntry) {
        val current = mutable.value ?: return
        if (current.loading || !current.allowRemoval || current.entries.size <= 1 || entry !in current.entries) return
        fetch(current) { repository ->
            if (current.type == 2) {
                repository.deleteWatchLater(listOf(entry.id))
            } else {
                // The route flag controls visibility only. Verify ownership against the pinned account.
                val mid = repository.nav().number("mid")
                val info = repository.favoriteVideos(current.id).obj("info")
                require(mid > 0 && info.number("id") == current.id && info.number("mid") == mid) {
                    "无法编辑此收藏夹"
                }
                repository.api.post(BiliEndpoints.favVideo, mapOf("resources" to "${entry.id}:${entry.type}",
                    "add_media_ids" to "", "del_media_ids" to current.id.toString()))
            }
            current.copy(entries = current.entries - entry, count = current.count?.minus(1),
                notice = if (current.ownedFolder) "取消收藏" else null)
        }
    }

    private fun fetch(current: MediaQueue, action: suspend (BiliRepository) -> MediaQueue) {
        val repository = bound ?: return
        mutable.value = current.copy(loading = true, notice = null)
        viewModelScope.launch {
            try {
                val result = action(repository)
                if (mutable.value != null) mutable.value = result
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                if (mutable.value != null) mutable.value = current.copy(notice = failure.message ?: "请求失败")
            }
        }
    }
}

internal fun queuePlayback(queue: MediaQueue?, current: String, parts: List<VideoPlaylistItem>): List<VideoPlaylistItem> {
    if (queue == null || queue.entries.none { it.video?.bvid == current }) return parts
    return queue.entries.flatMap { entry ->
        if (entry.video?.bvid == current && parts.isNotEmpty()) parts else listOfNotNull(entry.video)
    }
}
