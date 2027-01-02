package com.example.piliplus.core.data

import com.example.piliplus.core.data.ReplyWire.blobs
import com.example.piliplus.core.data.ReplyWire.message
import com.example.piliplus.core.data.ReplyWire.number
import com.example.piliplus.core.data.ReplyWire.text
import com.google.protobuf.UnknownFieldSet

internal fun parseDynamicList(bytes: ByteArray, reposts: Boolean): DynamicListPage {
    val response = UnknownFieldSet.parseFrom(bytes)
    val rawRows = response.blobs(1)
    val hasMore = (response.number(if (reposts) 3 else 2) ?: 0L) != 0L
    val rows = if (reposts) {
        rawRows.mapNotNull(::parseRepost)
    } else {
        rawRows.map(::parseLike)
    }
    return DynamicListPage(
        rows = rows,
        total = response.number(if (reposts) 4 else 3) ?: 0L,
        hasMore = rawRows.isNotEmpty() && hasMore,
        offset = if (reposts) response.text(2) else null,
    )
}

private fun parseLike(bytes: com.google.protobuf.ByteString): DynamicListRow {
    val item = UnknownFieldSet.parseFrom(bytes)
    return parseAuthorRow(
        author = item.message(3),
        mid = item.number(1) ?: 0L,
    )
}

private fun parseRepost(bytes: com.google.protobuf.ByteString): DynamicListRow? {
    val item = UnknownFieldSet.parseFrom(bytes)
    val extend = item.message(4)
    var author: UnknownFieldSet? = null
    var description: UnknownFieldSet? = null
    var summary = extend?.message(20)
    for (moduleBytes in item.blobs(3)) {
        val module = UnknownFieldSet.parseFrom(moduleBytes)
        when (module.number(1)) {
            1L -> author = module.message(2) ?: UnknownFieldSet.getDefaultInstance()
            3L -> description = module.message(4) ?: UnknownFieldSet.getDefaultInstance()
            30L -> if (summary == null) summary = module.message(30) ?: UnknownFieldSet.getDefaultInstance()
        }
    }
    val moduleAuthor = author ?: return null
    val user = moduleAuthor.message(3)
    return parseAuthorRow(
        author = user,
        mid = user?.number(1) ?: 0L,
        time = moduleAuthor.text(2).orEmpty(),
        repostId = extend?.text(1).orEmpty(),
        content = summary?.let(::parseSummary) ?: description?.let(::parseDescription).orEmpty(),
    )
}

private fun parseAuthorRow(
    author: UnknownFieldSet?,
    mid: Long,
    time: String = "",
    repostId: String? = null,
    content: List<DynamicListNode> = emptyList(),
) = DynamicListRow(
    mid = mid,
    name = author?.text(2).orEmpty(),
    face = author?.text(3).orEmpty(),
    level = (author?.number(10) ?: 0L).toInt(),
    senior = (author?.number(15) ?: 0L) == 1L,
    vipType = author?.message(5)?.number(1)?.toInt() ?: 0,
    vipStatus = author?.message(5)?.let { (it.number(2) ?: 0L).toInt() },
    official = author?.message(4)?.let { (it.number(1) ?: 0L).toInt() },
    pendant = author?.message(8)?.let { it.text(3).orEmpty() },
    sign = author?.text(11),
    repostId = repostId,
    time = time,
    content = content,
)

private fun parseSummary(summary: UnknownFieldSet): List<DynamicListNode> =
    summary.message(2)?.message(3)?.blobs(1)?.map { parseTextNode(UnknownFieldSet.parseFrom(it)) }.orEmpty()

private fun parseDescription(description: UnknownFieldSet): List<DynamicListNode> =
    description.blobs(1).map { bytes ->
        val item = UnknownFieldSet.parseFrom(bytes)
        val emoji = item.number(2) == 9L
        DynamicListNode(
            text = item.text(1).orEmpty(),
            url = if (emoji) null else item.text(3),
            emote = if (emoji) item.text(3) else null,
            emojiSize = (item.number(11) ?: 1L).toInt(),
        )
    }

private fun parseTextNode(node: UnknownFieldSet): DynamicListNode {
    val type = node.number(1)
    val emote = node.message(4)
    if (type == 2L && emote != null) {
        return DynamicListNode(
            text = emote.message(1)?.text(1).orEmpty(),
            emote = emote.text(2),
            emojiSize = (emote.message(3)?.number(2) ?: 1L).toInt(),
        )
    }

    val link = node.message(5)
    if (link != null) {
        val linkType = link.number(6)?.toInt()
        val bizId = if (linkType == 3) link.text(7) else null
        val showText = link.message(1)?.let { it.text(1).orEmpty() }
        return DynamicListNode(
            text = if (bizId == null && showText != null) showText else node.text(2).orEmpty(),
            url = link.text(2),
            linkType = linkType,
            voteId = bizId?.let { it.toLongOrNull() ?: -1L },
            pictures = if (linkType == 32 || linkType == 33) {
                parsePictures(link.message(12))
            } else {
                emptyList()
            },
        )
    }

    return DynamicListNode(text = node.text(2).orEmpty())
}

private fun parsePictures(draw: UnknownFieldSet?): List<DynamicListPicture> =
    draw?.blobs(1)?.map { bytes ->
        val item = UnknownFieldSet.parseFrom(bytes)
        DynamicListPicture(
            src = item.text(1).orEmpty(),
            width = item.number(2) ?: 0L,
            height = item.number(3) ?: 0L,
        )
    }.orEmpty()
