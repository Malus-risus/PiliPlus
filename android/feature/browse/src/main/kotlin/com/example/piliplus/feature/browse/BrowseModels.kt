package com.example.piliplus.feature.browse

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/** Server JSON is mapped into typed UI cards and destinations. */
data class BrowseItem(
    val id: String,
    val title: String,
    val subtitle: String = "",
    val cover: String = "",
    val content: String = "",
    val pictures: List<String> = emptyList(),
    val kind: BrowseKind = BrowseKind.Video,
    val destination: String? = null,
    val arguments: Map<String, String> = emptyMap(),
    val raw: JsonObject = JsonObject(emptyMap()),
    val metadata: BrowseCardMetadata = BrowseCardMetadata(),
    val chatShare: ChatShareContent? = null,
    internal val rowId: Long? = null,
)

data class ChatShareContent(
    val source: Int?,
    val sourceText: String,
    val id: String?,
    val bvid: String?,
    val thumb: String,
    val title: String,
    val headline: String?,
    val author: String?,
    val isOwner: Boolean,
    val timestampSeconds: Long,
    val revoked: Boolean,
    val autoReply: Boolean,
) {
    internal val authorLine: String?
        get() = author?.let {
            when (source) {
                2 -> "$it · 相簿"
                5 -> "$it · 视频"
                6 -> "$it · 专栏"
                11 -> "$it · 动态"
                else -> it
            }
        }
}

enum class BrowseKind { Video, Season, Dynamic, Member, Folder, Reply, Message, Article, Topic, Vote, Text, Live }

data class BrowsePage(
    val items: List<BrowseItem>,
    val cursor: Map<String, String> = emptyMap(),
    val hasMore: Boolean = false,
    val header: BrowseItem? = null,
    val sections: List<BrowseSection> = emptyList(),
    val endless: Boolean = false,
    val retainDuplicates: Boolean = false,
    val advancePage: Boolean = true,
    val totalResults: Int? = null,
    val nextPage: Int? = null,
    val replySort: Int? = null,
    val foldToken: String? = null, val foldText: String? = null, val foldTitle: String? = null,
    val inputDisabled: Boolean = false, val rootText: String? = null,
    val replyTitle: String? = null,
    val removedReplies: List<BrowseItem> = emptyList(),
    val replyUpperMid: Long = 0,
    val historyTabs: List<Pair<String, String>> = emptyList(),
    val topicSortBy: Int? = null,
    val topicSortOptions: List<Pair<String, String>> = emptyList(),
    val suppliedDynamic: Boolean = false,
)

data class BrowseState(
    val items: List<BrowseItem> = emptyList(),
    val header: BrowseItem? = null,
    val loading: Boolean = false,
    val loadingMore: Boolean = false,
    val busy: Boolean = false,
    val error: String? = null,
    val notice: String? = null,
    val hasMore: Boolean = true,
    val page: Int = 1,
    val cursor: Map<String, String> = emptyMap(),
    val filters: Map<String, String> = emptyMap(),
    val sections: List<BrowseSection> = emptyList(),
    val lastRecommendAt: Int? = null,
    val endless: Boolean = false,
    val liveSelectionVersion: Int = 0,
    val totalResults: Int? = null,
    val fetchingThread: Boolean = false,
    val foldToken: String? = null, val foldText: String? = null,
    val inputDisabled: Boolean = false, val rootText: String? = null,
    val replyTitle: String? = null,
    val threadConfirmation: Boolean = false,
    val replyTree: ReplyTree? = null,
    val showThread: Boolean = false,
    val removedReplies: List<BrowseItem> = emptyList(),
    val replyUpperMid: Long = 0,
    val feedUnread: Map<String, Long> = emptyMap(),
    val historyPaused: Boolean = false,
    val historyPauseTarget: Boolean? = null,
    val historyTabs: List<Pair<String, String>> = emptyList(),
    val pendingVote: Pair<String, String>? = null,
    val topicSortOptions: List<Pair<String, String>> = emptyList(),
) {
    internal val topicTop get() = sections.firstOrNull { it.id == "topicTop" }
    internal val featuredReplies: Boolean get() = replyTitle == "精选评论"
    internal val threadReady: Boolean get() = replyTree != null
    internal val threadRoot: BrowseItem?
        get() = items.firstOrNull()?.takeIf { it.kind == BrowseKind.Reply && it.id == it.arguments["root"] }

    internal fun parentChain(item: BrowseItem): List<BrowseItem> {
        val chain = mutableListOf(item)
        for (index in items.indexOfFirst { it.id == item.id } - 1 downTo 0) {
            val row = items[index]
            val child = chain.last().raw
            if (row.id == firstText(child.str("parent_str"), child.str("parent"))) chain.add(row)
        }
        threadRoot?.takeIf { it.id != chain.last().id }?.let(chain::add)
        return chain.asReversed()
    }

    internal val threadProgress: Float
        get() {
            if (!hasMore || threadReady) return 1f
            val count = totalResults?.takeIf { it > 0 } ?: return 0f
            val children = items.size - if (threadRoot == null) 0 else 1
            return (children.toFloat() / count).coerceIn(0f, 1f)
        }
}

object BrowseRoutes {
    val supported = setOf(
        "home", "hot", "rank", "zone", "pgc", "bangumi", "cinema", "liveHome",
        "popularWeekly", "popularPrecious", "search", "searchResult", "searchTrending",
        "dynamic", "dynamicDetail", "dynamicEditor", "topic", "topicSearch", "vote",
        "member", "memberVideos", "memberDynamics", "following", "fans", "blacklist",
        "followGroups", "favorite", "favoriteFolder", "later", "history", "message",
        "whisper", "whisperDetail", "reply", "replyDetail", "article", "articleList",
        "subscription", "subscriptionDetail",
    )
    fun normalize(route: String) = when (val name = route.removePrefix("/")) {
        "library", "fav" -> "favorite"
        "messages", "msgFeedTop", "replyMe" -> "message"
        "dynamics" -> "dynamic"
        "dynamicsDetail" -> "dynamicDetail"
        "rcmd" -> "home"
        "live", "liveFeed" -> "liveHome"
        "popularSeries" -> "popularWeekly"
        else -> name
    }
    fun title(route: String) = when (normalize(route)) {
        "home" -> "推荐"
        "hot" -> "热门"
        "rank" -> "排行榜"
        "zone" -> "排行榜"
        "liveHome" -> "直播"
        "bangumi" -> "番剧"
        "cinema" -> "影视"
        "pgc" -> "番剧与影视"
        "popularWeekly" -> "每周必看"
        "popularPrecious" -> "入站必刷"
        "search", "searchResult" -> "搜索"
        "searchTrending" -> "bilibili热搜"
        "dynamic" -> "动态"
        "dynamicDetail" -> "动态详情"
        "dynamicEditor" -> "发布动态"
        "topic", "topicSearch" -> "话题"
        "vote" -> "投票"
        "member", "memberVideos", "memberDynamics" -> "UP 主主页"
        "following" -> "关注"
        "fans" -> "粉丝"
        "blacklist" -> "黑名单"
        "followGroups" -> "关注分组"
        "favorite" -> "我的收藏"
        "favoriteFolder" -> "收藏内容"
        "later" -> "稍后再看"
        "history" -> "观看记录"
        "message" -> "消息"
        "whisper" -> "消息"
        "whisperDetail" -> "私信会话"
        "reply" -> "查看评论"
        "replyDetail" -> "评论详情"
        "article", "articleList" -> "专栏"
        "subscription", "subscriptionDetail" -> "订阅合集"
        else -> "浏览"
    }
}

internal fun JsonObject.obj(key: String): JsonObject = this[key] as? JsonObject ?: JsonObject(emptyMap())
internal fun JsonObject.list(key: String): List<JsonObject> = (this[key] as? JsonArray)?.mapNotNull { it as? JsonObject }.orEmpty()
internal fun JsonObject.str(key: String, default: String = ""): String = (this[key] as? JsonPrimitive)?.contentOrNull ?: default
internal fun JsonObject.number(key: String, default: Long = 0L) = str(key).toLongOrNull() ?: default
internal fun JsonObject.flag(key: String): Boolean? = when (str(key)) {
    "true", "1" -> true
    "false", "0" -> false
    else -> null
}
internal fun JsonObject.at(vararg keys: String): JsonElement? {
    var result: JsonElement? = this
    for (key in keys) result = (result as? JsonObject)?.get(key)
    return result?.takeUnless { it == JsonNull }
}
internal fun JsonObject.textAt(vararg keys: String) = (at(*keys) as? JsonPrimitive)?.contentOrNull.orEmpty()
internal fun firstText(vararg texts: String) = texts.firstOrNull(String::isNotBlank).orEmpty()
internal fun secureImage(url: String) = when {
    url.startsWith("//") -> "https:" + url
    url.startsWith("http://") -> "https://" + url.removePrefix("http://")
    else -> url
}
internal fun plainText(text: String) = text
    .replace(Regex("(?i)<br\\s*/?>|</p>|</div>"), "\n")
    .replace(Regex("<[^>]+>"), "")
    .replace("&nbsp;", " ").replace("&amp;", "&").replace("&lt;", "<")
    .replace("&gt;", ">").replace("&quot;", "\"").replace("&#39;", "'").trim()
internal fun shortCount(value: Long) = when {
    value >= 100_000_000 -> compactDecimal(value / 100_000_000.0) + "亿"
    value >= 10_000 -> compactDecimal(value / 10_000.0) + "万"
    else -> value.toString()
}
private fun compactDecimal(value: Double) =
    "%.1f".format(java.util.Locale.US, value).removeSuffix(".0")

/** Do not publish the adapter's mutable backing collections through StateFlow. */
internal fun snapshotBrowseItem(item: BrowseItem): BrowseItem = item.copy(
    pictures = item.pictures.toList(), arguments = item.arguments.toMap(),
    raw = snapshotBrowseJson(item.raw) as JsonObject,
)

private fun snapshotBrowseJson(value: JsonElement): JsonElement = when (value) {
    is JsonObject -> JsonObject(value.mapValues { snapshotBrowseJson(it.value) })
    is JsonArray -> JsonArray(value.map(::snapshotBrowseJson))
    else -> value
}
