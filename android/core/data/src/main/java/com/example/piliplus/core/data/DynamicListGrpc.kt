package com.example.piliplus.core.data

import com.example.piliplus.core.network.BiliApiClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

internal const val DYNAMIC_SERVICE = "bilibili.app.dynamic.v2.Dynamic"

data class DynamicListPage(
    val rows: List<DynamicListRow>,
    val total: Long,
    val hasMore: Boolean,
    val offset: String? = null,
)

data class DynamicListRow(
    val mid: Long,
    val name: String,
    val face: String,
    val level: Int = 0,
    val senior: Boolean = false,
    val vipType: Int = 0,
    val vipStatus: Int? = null,
    val official: Int? = null,
    val pendant: String? = null,
    val sign: String? = null,
    val repostId: String? = null,
    val time: String = "",
    val content: List<DynamicListNode> = emptyList(),
)

data class DynamicListNode(
    val text: String,
    val url: String? = null,
    val linkType: Int? = null,
    val voteId: Long? = null,
    val emote: String? = null,
    val emojiSize: Int = 1,
    val pictures: List<DynamicListPicture> = emptyList(),
)

data class DynamicListPicture(val src: String, val width: Long, val height: Long)

class DynamicListGrpc(api: BiliApiClient, buvid: suspend () -> String) {
    private val grpc = BiliGrpc(api, buvid)

    suspend fun load(id: String, reposts: Boolean, page: Int, uidOffset: Long?, offset: String?): DynamicListPage =
        withContext(Dispatchers.Default) {
            require(id.isNotBlank() && page > 0)
            val response = if (reposts) {
                grpc.request(DYNAMIC_SERVICE, "RepostList", grpcProto(1 to id, 4 to offset, 6 to 1))
            } else {
                grpc.request(DYNAMIC_SERVICE, "LikeList", grpcProto(1 to id, 4 to uidOffset, 5 to page))
            }
            ensureActive()
            parseDynamicList(response, reposts)
        }
}
