package com.example.piliplus.core.data

import com.example.piliplus.core.network.ApiException
import com.example.piliplus.core.network.BiliRepository
import com.example.piliplus.core.network.array
import com.example.piliplus.core.network.asObject
import com.example.piliplus.core.network.boolean
import com.example.piliplus.core.network.int
import com.example.piliplus.core.network.long
import com.example.piliplus.core.network.obj
import com.example.piliplus.core.network.string
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject

/** lib/grpc/reply.dart, including the equivalent REST member and link fields. */
internal class ReplyFilter(preferences: AppPreferences) {
    private val blockedMids = preferences.blackMids
    private val atLimit = preferences.int("blockReplyAtCount").takeIf { it > 0 }
    private val onlyMentions = preferences.bool("blockAtOnlyReply")
    private val goods = preferences.bool("antiGoodsReply")
    private val pattern = preferences.banWordForReply.takeIf(String::isNotEmpty)?.let {
        try {
            if (preferences.replyFilterCaseSensitive) Regex(it) else Regex(it, RegexOption.IGNORE_CASE)
        } catch (_: IllegalArgumentException) { null }
    }

    fun blocked(row: JsonObject): Boolean {
        if (row.long("mid", row.obj("member").long("mid")) in blockedMids) return true
        val content = row.obj("content")
        val message = content.string("message")
        if (atLimit != null || onlyMentions) {
            val names = content.obj("atNameToMid").keys + content.obj("at_name_to_mid").keys +
                content.array("members").mapNotNull { it.asObject().string("uname").takeIf(String::isNotEmpty) }
            if (atLimit != null && names.size >= atLimit) return true
            if (onlyMentions && names.isNotEmpty() && content.array("pictures").isEmpty() &&
                content.obj("emote").isEmpty() && content.obj("emotes").isEmpty()) {
                val root = row.long("root", row.long("root_str"))
                val parent = row.long("parent", row.long("parent_str"))
                val body = if (root == parent) message else message.substringAfter(':', "")
                if (mentionsOnly(body, names)) return true
            }
        }
        if (goods && (message.contains("https://gaoneng.bilibili.com/tetris") ||
                content.obj("urls").values.any(::hasGoods) || content.obj("jump_url").values.any(::hasGoods))) return true
        return pattern?.containsMatchIn(message) == true
    }

    private fun hasGoods(link: JsonElement): Boolean {
        val extra = link.asObject().obj("extra")
        return extra.int("goods_cm_control", extra.int("goodsCmControl")) == 1 ||
            extra.any { (key, value) -> value != JsonNull && key in goodsKeys }
    }

    private fun mentionsOnly(text: String, names: Set<String>): Boolean {
        var index = 0
        var found = false
        while (index < text.length) {
            when (text[index++]) {
                ' ', '\n' -> continue
                '@' -> {
                    val start = index
                    while (index < text.length && text[index] !in " @\n") index++
                    if (start == index || text.substring(start, index) !in names) return false
                    found = true
                }
                else -> return false
            }
        }
        return found
    }

    fun visible(row: JsonObject, keepRoot: Boolean = false): JsonObject? {
        if (!keepRoot && blocked(row)) return null
        val children = row["replies"] as? JsonArray ?: return row
        val kept = children.filterIsInstance<JsonObject>().filterNot(::blocked)
        return if (kept.size == children.size) row else JsonObject(row + ("replies" to JsonArray(kept)))
    }
}

private val goodsKeys = setOf("goods_item_id", "goodsItemId", "goods_prefetched_cache", "goodsPrefetchedCache")

// Dart RegExp.escape stores individual escapes rather than Java's quoted blocks in shared backups.
fun replyFilterAddition(pattern: String, selection: String): String = buildString {
    require(selection.isNotEmpty())
    if (pattern.isNotEmpty()) append('|')
    for (ch in selection) {
        if (ch in "()[]{}*+?.^$|\\") append('\\')
        append(ch)
    }
}

data class ReplyPage(
    val rows: List<JsonObject>, val count: Long?, val upperMid: Long,
    val nextPage: Int, val nextOffset: String?, val hasMore: Boolean,
    val removedRows: List<JsonObject> = emptyList(),
    val foldText: String? = null, val foldToken: String? = null, val foldTitle: String? = null,
    val inputDisabled: Boolean = false, val rootText: String? = null,
    val replyTitle: String? = null,
)

private fun JsonObject.replyRows(key: String): List<JsonObject> {
    val value = this[key]
    if (value == null || value == JsonNull) return emptyList()
    val rows = value as? JsonArray ?: throw ApiException(-32700, "浏览响应 $key 格式错误", this)
    return rows.map { it as? JsonObject ?: throw ApiException(-32700, "浏览响应 $key 条目格式错误", this) }
}

/** Filter display lists only. Visibility checks must still inspect the unfiltered server response. */
suspend fun BiliRepository.loadReplyPage(
    preferences: AppPreferences, oid: Long, type: Int, page: Int, sort: Int = 1,
    offset: String? = null, root: Long? = null, fallbackCount: Long? = null,
): ReplyPage = withContext(Dispatchers.Default) {
    val filter = ReplyFilter(preferences)
    var number = page
    var token = offset?.takeIf(String::isNotBlank)
    val offsets = mutableSetOf<String>()
    token?.let(offsets::add)
    val seenPages = mutableSetOf<List<String>>()
    var count: Long? = null
    var upperMid = 0L
    val removed = mutableListOf<JsonObject>()
    var result: ReplyPage
    do {
        val data = if (root == null) replies(oid, number, type, sort, token) else replyReplies(oid, root, number, type, sort)
        val cursor = data.obj("cursor")
        val meta = data.obj("page")
        val raw = data.replyRows("replies")
        val size = meta.int("size").takeIf { it > 0 } ?: 20
        val total = meta.long("count", -1).takeIf { it >= 0 }
            ?: data.long("count", -1).takeIf { it >= 0 } ?: data.long("total", -1).takeIf { it >= 0 }
        count = cursor.long("all_count", -1).takeIf { it >= 0 } ?: total ?:
            data.obj("subject_control").long("count", -1).takeIf { it >= 0 } ?: count
        upperMid = data.obj("upper").long("mid", upperMid)
        val detailRoot = if (root != null && number == 1) (data["root"] as? JsonObject)?.takeIf { it.isNotEmpty() } else null
        val rows = buildList<JsonObject> {
            if (root == null) {
                if (number == 1) data.obj("top").obj("upper").takeIf { it.isNotEmpty() }?.let { add(it) }
                addAll(data.replyRows("top_replies"))
            } else if (detailRoot != null) add(detailRoot)
            addAll(raw)
        }.distinctBy { it.replyId() }.mapNotNull { row ->
            val visible = filter.visible(row, keepRoot = row === detailRoot)
            if (visible == null && root != null) {
                // Preserve the blocked ancestor's position without retaining its text or attachments.
                removed += JsonObject(row.filterKeys { it in threadAncestorFields })
            }
            visible
        }
        val next = if (root != null) null else sequenceOf(data.string("offset"), cursor.string("next_offset"),
            cursor.obj("pagination_reply").string("next_offset"), data.obj("pagination_reply").string("next_offset"))
            .firstOrNull(String::isNotBlank)
        // Count server rows, never filtered children, pins or the detail root, when advancing.
        val advanced = if (next != null) offsets.add(next) else
            token == null && raw.isNotEmpty() && seenPages.add(raw.map { it.replyId() })
        val more = advanced && !cursor.boolean("is_end") && when {
            "has_more" in data -> data.boolean("has_more")
            "hasMore" in data -> data.boolean("hasMore")
            next != null -> true
            data.int("numPages") > 0 -> number < data.int("numPages")
            total != null -> number.toLong() * size < total
            fallbackCount != null && fallbackCount >= 0 -> raw.size >= size && number.toLong() * size < fallbackCount
            else -> raw.size >= size
        }
        number++
        token = next
        result = ReplyPage(rows, count, upperMid, number, next, more, removed)
    } while (result.rows.isEmpty() && result.hasMore)
    result
}

internal val threadAncestorFields = setOf(
    "rpid", "rpid_str", "root", "root_str", "parent", "parent_str", "dialog", "dialog_str", "ctime", "member", "mid",
)

private fun JsonObject.replyId() = string("rpid_str").ifBlank { string("rpid") }
