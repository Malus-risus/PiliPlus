package com.example.piliplus.core.data

import com.example.piliplus.core.network.BiliApiClient
import java.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject

class ReplyGrpc(api: BiliApiClient, buvid: suspend () -> String) {
    private val grpc = BiliGrpc(api, buvid)

    suspend fun search(
        page: Int, itemType: ReplySearchType, oid: Long, type: Int, keyword: String,
    ): ReplySearchPage = withContext(Dispatchers.Default) {
        val request = ReplySearchWire.request(page, itemType, oid, type, keyword)
        val response = grpc.request("bilibili.main.community.reply.v1.Reply", "SearchItem", request)
        ReplySearchWire.parse(response, itemType)
    }

    suspend fun load(
        preferences: AppPreferences, oid: Long, type: Int, page: Int, sort: Int,
        root: Long?, dialog: Long?, anchor: Long, offset: String?, foldToken: String?,
    ): ReplyPage = withContext(Dispatchers.Default) {
        val method = when {
            foldToken != null -> "FoldList"
            dialog != null -> "DialogList"
            root != null -> "DetailList"
            else -> "MainList"
        }
        val filter = ReplyFilter(preferences)
        val removed = mutableListOf<JsonObject>()
        val seen = mutableSetOf<String>()
        var token = offset
        var number = page
        var result: ReplyPage
        do {
            token?.let(seen::add)
            val request = ReplyWire.request(method, oid, type, root ?: 0, dialog ?: anchor, sort, token,
                foldToken?.let { Base64.getDecoder().decode(it) })
            val data = ReplyWire.parse(method, grpc.request("bilibili.main.community.reply.v1.Reply", method, request))
            fun decode(bytes: ByteArray) = grpcReplyRow(SavedReplyCodec.decodeReply(bytes), data.upMid)
            val rows = buildList<JsonObject> {
                if (page == 1) {
                    data.root?.let { add(decode(it)) }
                    data.pinned?.let { filter.visible(decode(it))?.let(::add) }
                }
                for (bytes in data.rows) {
                    val row = decode(bytes)
                    val visible = filter.visible(row)
                    if (visible != null) add(visible)
                    else if (method == "DetailList") removed += JsonObject(row.filterKeys { it in threadAncestorFields })
                }
            }
            val shown = rows.size - if (page == 1 && data.root != null) 1 else 0
            token = data.offset.takeIf {
                !data.end && it.isNotEmpty() && it !in seen &&
                    (shown == 0 || data.count == null || data.count < 0 || shown < data.count)
            }
            number++
            result = ReplyPage(rows, data.count, data.upMid, number, token, token != null, removed,
                foldText = data.foldText, foldToken = data.fold?.let { Base64.getEncoder().encodeToString(it) },
                foldTitle = data.title.takeIf { method == "FoldList" },
                inputDisabled = data.inputDisabled, rootText = data.hint,
                replyTitle = data.title.takeIf { method == "MainList" })
        } while (method == "MainList" && result.rows.isEmpty() && result.hasMore)
        result
    }
}
