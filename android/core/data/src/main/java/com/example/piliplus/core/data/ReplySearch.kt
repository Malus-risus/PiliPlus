package com.example.piliplus.core.data

import com.example.piliplus.core.data.ReplyWire.blobs
import com.example.piliplus.core.data.ReplyWire.message
import com.example.piliplus.core.data.ReplyWire.number
import com.example.piliplus.core.data.ReplyWire.text
import com.google.protobuf.UnknownFieldSet

enum class ReplySearchType(val wireValue: Int) { VIDEO(2), ARTICLE(3) }
data class ReplySearchItem(val title: String, val url: String, val cover: String, val uploader: String?, val category: String?, val duration: Long?)
data class ReplySearchPage(val items: List<ReplySearchItem>, val hasNext: Boolean)

internal object ReplySearchWire {
    fun request(page: Int, itemType: ReplySearchType, oid: Long, type: Int, keyword: String): ByteArray =
        grpcProto(1 to grpcProto(1 to page, 2 to itemType.wireValue), 2 to oid, 3 to type, 4 to keyword)

    fun parse(bytes: ByteArray, itemType: ReplySearchType): ReplySearchPage {
        val response = UnknownFieldSet.parseFrom(bytes)
        val hasNext = (response.message(1)?.number(1) ?: 0L) != 0L
        val items = response.blobs(2).mapNotNull { raw ->
            val item = UnknownFieldSet.parseFrom(raw)
            val url = item.text(1).orEmpty()
            when (itemType) {
                ReplySearchType.VIDEO -> {
                    val content = item.message(3) ?: return@mapNotNull null
                    val ugc = (content.number(1) ?: 0L) == 0L
                    val video = content.message(if (ugc) 2 else 3) ?: return@mapNotNull null
                    val title = video.text(1).orEmpty()
                    val label = video.text(2).orEmpty()
                    if (ugc) ReplySearchItem(title, url, video.text(4).orEmpty(), label, null, video.number(3) ?: 0L)
                    else ReplySearchItem(title, url, video.text(3).orEmpty(), null, label, null)
                }
                ReplySearchType.ARTICLE -> {
                    val article = item.message(4) ?: return@mapNotNull null
                    val cover = article.blobs(3).firstOrNull()?.let {
                        require(it.isValidUtf8())
                        it.toStringUtf8()
                    }.orEmpty()
                    ReplySearchItem(article.text(1).orEmpty(), url, cover, article.text(2).orEmpty(), null, null)
                }
            }
        }
        return ReplySearchPage(items, hasNext)
    }
}
