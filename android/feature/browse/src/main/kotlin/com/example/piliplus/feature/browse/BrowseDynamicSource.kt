package com.example.piliplus.feature.browse

import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.lifecycle.ViewModel
import com.example.piliplus.core.data.AppPreferences
import com.example.piliplus.core.network.ApiException
import com.example.piliplus.core.network.BiliEndpoints
import com.example.piliplus.core.network.BiliHttp
import com.example.piliplus.core.network.BiliRepository
import com.example.piliplus.core.network.NetworkSession
import java.time.Duration
import java.time.ZonedDateTime
import java.util.UUID
import java.util.concurrent.ThreadLocalRandom
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject

internal fun defaultVoteDurationSeconds(now: ZonedDateTime = ZonedDateTime.now()): Long =
    Duration.between(now, now.plusDays(1).withSecond(0).withNano(0)).seconds

private fun dynamicCsrf(bound: NetworkSession, url: String, mid: Long): String {
    val account = browseAccountMetadata(bound, url)
    val csrf = bound.csrfFor(url)
    require(mid > 0 && account.loggedIn && account.mid == mid && !csrf.isNullOrBlank()) { "账号未登录" }
    return csrf
}

internal suspend fun BrowseHttpReader.thumbDynamic(id: String?, liked: Boolean, mid: Long? = null) {
    val envelope = post(BiliEndpoints.thumbDynamic, parameters = { account, url ->
        mapOf("csrf" to if (mid == null) account.csrfFor(url).orEmpty() else dynamicCsrf(account, url, mid))
    }, headers = { account, url ->
        BiliBrowseDataSource.headers(browseAccountMetadata(account, url)) + ("Referer" to BiliHttp.dynamicShareBaseUrl)
    }, json = buildJsonObject {
        put("dyn_id_str", id)
        put("up", if (liked) 1 else 2)
        put("spmid", "333.1365.0.0")
    })
    BiliBrowseDataSource.checkCode(envelope)
}

private object DynamicDetailHandoff {
    private data class Entry(val owner: String, val id: String?, val rid: String?, val item: JsonObject)

    private const val MAX_ENTRIES = 32
    private val entries = LinkedHashMap<String, Entry>()

    @Synchronized
    fun put(owner: String, args: Map<String, String>, item: JsonObject): String {
        if (entries.size >= MAX_ENTRIES) entries.remove(entries.keys.first())
        return UUID.randomUUID().toString().also { entries[it] = Entry(owner, args["id"], args["rid"], item) }
    }

    @Synchronized
    fun take(owner: String?, args: Map<String, String>): JsonObject? {
        val entry = entries.remove(args["detailToken"] ?: return null) ?: return null
        return entry.item.takeIf { entry.owner == owner && entry.id == args["id"] && entry.rid == args["rid"] }
    }
}

internal val BrowseItem.dynamicLike get() = raw.obj("modules").obj("module_stat").obj("like")

internal data class ShareComment(val oid: Long, val type: Int, val missingIdMessage: String)

internal fun BrowseItem.dynamicComment(resolved: Map<String, String>? = null): ShareComment? {
    val basic = raw.obj("basic")
    val oid = (resolved?.get("oid") ?: basic.str("comment_id_str")).toLongOrNull() ?: return null
    val type = (resolved?.get("type") ?: basic.str("comment_type")).toIntOrNull() ?: return null
    return if (oid > 0 && type > 0) ShareComment(oid, type, "动态评论标识无效") else null
}

internal fun JsonObject.dynamicMedia(): JsonObject? {
    val major = obj("modules").obj("module_dynamic").obj("major")
    return when (str("type")) {
        "DYNAMIC_TYPE_AV" -> major.obj("archive")
        "DYNAMIC_TYPE_UGC_SEASON" -> major.obj("ugc_season")
        "DYNAMIC_TYPE_PGC", "DYNAMIC_TYPE_PGC_UNION" -> major.obj("pgc")
        "DYNAMIC_TYPE_COURSES_SEASON" -> major.obj("courses")
        "DYNAMIC_TYPE_LIVE" -> major.obj("live")
        "DYNAMIC_TYPE_LIVE_RCMD", "DYNAMIC_TYPE_SUBSCRIPTION_NEW" -> {
            val source = if (str("type") == "DYNAMIC_TYPE_SUBSCRIPTION_NEW") major.obj("subscription_new") else major
            val content = source.textAt("live_rcmd", "content")
            try {
                (Json.parseToJsonElement(content) as? JsonObject)?.obj("live_play_info")
            } catch (_: IllegalArgumentException) {
                null
            }
        }
        else -> null
    }
}

internal fun BrowseItem.updateDynamicStat(key: String): BrowseItem {
    val modules = raw.obj("modules")
    val stat = modules.obj("module_stat")
    if (key == "forward" && stat[key] !is JsonObject) return this
    val current = stat.obj(key)
    val increment = key == "forward" || current.flag("status") != true
    val count = current.number("count") + if (increment) 1 else -1
    val updated = JsonObject(current + buildJsonObject {
        if (key == "like") put("status", increment)
        put("count", count.coerceAtLeast(0))
    })
    val next = JsonObject(stat + (key to updated))
    return copy(raw = JsonObject(raw + ("modules" to JsonObject(modules + ("module_stat" to next)))))
}

internal fun BrowseItem.ownedDynamic(mid: Long?): Boolean =
    kind == BrowseKind.Dynamic && id.isNotBlank() && mid != null && mid > 0 &&
        raw.obj("modules").obj("module_author").number("mid") == mid

internal fun BrowseItem.canDeleteDynamic(route: String, mid: Long?): Boolean =
    (route == "dynamic" || route == "memberDynamics") && ownedDynamic(mid)

internal fun BrowseItem.dynamicEditArgs(commentsClosed: Boolean): Map<String, String> = buildMap {
    val modules = raw.obj("modules")
    val dynamic = modules.obj("module_dynamic")
    val opus = dynamic.obj("major").obj("opus")
    val desc = dynamic.obj("desc")
    val summary = opus.obj("summary")
    val nodes = desc.at("rich_text_nodes") ?: summary.at("rich_text_nodes")
    put("id", id)
    // The display string includes the quoted post, which is not part of the editable text.
    require(nodes == null || nodes is JsonArray) { "动态正文数据无效" }
    if (nodes is JsonArray && nodes.isNotEmpty()) {
        put("editNodes", JsonArray(nodes.map { node ->
            require(node is JsonObject && (node["orig_text"] as? JsonPrimitive)?.isString == true) { "动态正文数据无效" }
            buildJsonObject {
                put("text", node.str("orig_text"))
                put("type", node.str("type"))
                node.at("rid")?.let { put("rid", node.str("rid")) }
                replyImage(node.textAt("emoji", "url"))?.let { put("image", it) }
            }
        }).toString())
    } else {
        put("text", desc.str("text", summary.str("text")))
    }
    put("title", opus.str("title"))
    opus.at("pics")?.let { pics ->
        require(pics is JsonArray) { "动态图片数据无效" }
        if (pics.isNotEmpty()) put("editPics", JsonArray(pics.map { picture ->
            require(picture is JsonObject && replyImage(picture.str("url")) != null) { "动态图片地址无效" }
            buildJsonObject {
                put("img_src", picture.str("url"))
                put("img_width", picture.str("width").toIntOrNull())
                put("img_height", picture.str("height").toIntOrNull())
                put("img_size", picture.at("size") as? JsonPrimitive ?: JsonNull)
            }
        }).toString())
    }
    raw.textAt("orig", "id_str").takeIf { it.isNotBlank() }?.let { put("repostId", it) }
    val topic = dynamic.obj("topic")
    if (topic.number("id") > 0 && topic.str("name").isNotEmpty()) {
        put("topicId", topic.str("id"))
        put("topicName", topic.str("name"))
    }
    if (modules.textAt("module_author", "icon_badge", "text").isNotEmpty()) put("private", "1")
    if (commentsClosed) put("closeComments", "1")
}

internal fun editPictures(encoded: String?): List<JsonObject> {
    if (encoded.isNullOrEmpty()) return emptyList()
    val pictures = Json.parseToJsonElement(encoded)
    require(pictures is JsonArray)
    return pictures.map { picture ->
        require(picture is JsonObject && replyImage(picture.str("img_src")) != null)
        require(picture.keys.all { it in setOf("img_src", "img_width", "img_height", "img_size") })
        for (key in listOf("img_width", "img_height", "img_size")) {
            val number = picture.at(key) ?: continue
            require(number is JsonPrimitive && !number.isString && number.content.toDoubleOrNull()?.isFinite() == true)
        }
        picture
    }
}

internal fun dynamicBody(args: Map<String, String>): ReplyDraft {
    val encoded = args["editNodes"]
    if (encoded == null) {
        val draft = ReplyDraft(value = TextFieldValue(args["text"].orEmpty()))
        val voteId = args["voteId"]?.takeIf(String::isNotBlank) ?: return draft
        val title = args["voteTitle"].orEmpty()
        return draft.insert(" $title ", title, range = TextRange(draft.value.text.length), voteId = voteId)
    }
    val nodes = Json.parseToJsonElement(encoded)
    require(nodes is JsonArray && nodes.isNotEmpty())
    val blocks = mutableListOf<ReplyBlock>()
    val text = buildString {
        for (node in nodes) {
            require(node is JsonObject && (node["text"] as? JsonPrimitive)?.isString == true)
            val raw = node.str("text")
            val start = length
            val type = node.str("type")
            val image = if (type == "RICH_TEXT_NODE_TYPE_EMOJI") replyImage(node.str("image")) else null
            append(if (image != null) REPLY_IMAGE_PLACEHOLDER else raw)
            if (length == start) continue
            val block = ReplyBlock(start, length, raw)
            blocks += when (type) {
                "RICH_TEXT_NODE_TYPE_AT" -> block.copy(mid = node.number("rid").also { require(it > 0) })
                "RICH_TEXT_NODE_TYPE_VOTE" -> block.copy(voteId = node.str("rid").also { require(it.isNotBlank()) })
                "RICH_TEXT_NODE_TYPE_EMOJI" -> block.copy(image = image, emote = true)
                "RICH_TEXT_NODE_TYPE_BV", "RICH_TEXT_NODE_TYPE_TOPIC", "RICH_TEXT_NODE_TYPE_LOTTERY",
                "RICH_TEXT_NODE_TYPE_VIEW_PICTURE" -> block
                else -> continue
            }
        }
    }
    return ReplyDraft(value = TextFieldValue(text), blocks = blocks)
}

internal val ReplyDraft.vote get() = blocks.firstOrNull { it.voteId != null }

internal fun ReplyDraft.insertVote(id: String, title: String) =
    insert("我发起了一个投票").insert(" $title ", title, voteId = id)

internal fun ReplyDraft.dynamicContents(
    voteId: String = "", voteTitle: String = "", repost: BrowseItem? = null,
): List<JsonObject> = buildList {
    fun part(text: String, type: Int = 1, id: String = "") {
        add(buildJsonObject { put("raw_text", text); put("type", type); put("biz_id", id) })
    }
    var cursor = 0
    for (block in blocks) {
        if (cursor < block.start) part(value.text.substring(cursor, block.start))
        when {
            block.mid != null -> part("@${block.raw}", 2, block.mid.toString())
            block.voteId != null -> part(block.raw, 4, block.voteId)
            block.emote || block.image != null -> part(block.raw, 9)
            else -> part(block.raw)
        }
        if (block.mid != null || block.voteId != null) part(" ")
        cursor = block.end
    }
    if (cursor < value.text.length || isEmpty()) part(value.text.substring(cursor))
    if (voteId.isNotBlank()) {
        part(voteTitle, 4, voteId)
        part(" ")
    }
    // Reposting a repost quotes the visible author's nodes, never the nested original or the comment draft.
    if (repost == null || repost.raw["orig"] !is JsonObject) return@buildList
    val modules = repost.raw.obj("modules")
    val author = modules["module_author"] as? JsonObject ?: return@buildList
    if (author.str("name").isBlank() || author.number("mid") <= 0) return@buildList
    val nodes = modules.at("module_dynamic", "desc", "rich_text_nodes") as? JsonArray ?: return@buildList
    if (nodes.any { it !is JsonObject || (it["orig_text"] as? JsonPrimitive)?.isString != true }) return@buildList
    part("//")
    part("@${author.str("name")}", 2, author.str("mid"))
    part(":")
    for (node in nodes) {
        node as JsonObject
        val text = node.str("orig_text")
        when (node.str("type")) {
            "RICH_TEXT_NODE_TYPE_EMOJI" -> part(text, 9)
            "RICH_TEXT_NODE_TYPE_AT" -> part(text, 2, node.str("rid"))
            else -> part(text)
        }
    }
}

internal val BrowseItem.myVotes: List<String>
    get() = (raw["my_votes"] as? JsonArray).orEmpty().mapNotNull {
        (it as? JsonPrimitive)?.content?.toIntOrNull()?.toString()
    }

internal fun BrowseItem.canVote(nowSeconds: Long) =
    kind == BrowseKind.Vote && myVotes.isEmpty() && raw.number("end_time") in (nowSeconds + 1)..8_640_000_000_000L &&
        raw.number("choice_cnt", 1) > 0

internal fun Map<String, String>.topicId() =
    firstText(get("id").orEmpty(), get("topicId").orEmpty(), get("topic_id").orEmpty()).trim()

internal val BrowseItem.isTopicFold get() = kind == BrowseKind.Text && raw["fold_card_item"] is JsonObject
internal val BrowseItem.hiddenDynamic get() = kind == BrowseKind.Dynamic && raw.flag("visible") == false

internal val dynamicTabs = listOf("all" to "全部", "video" to "投稿", "pgc" to "番剧", "article" to "专栏", "up" to "UP")

class DynamicFeedFilters(private val preferences: StateFlow<AppPreferences>) : ViewModel() {
    private val hiddenAuthors = java.util.concurrent.ConcurrentHashMap.newKeySet<Long>()
    internal val settings get() = preferences.value
    internal val defaultTab get() = settings.defaultDynamicType.takeIf { it in dynamicTabs.indices } ?: 0

    internal fun hide(mid: Long) {
        hiddenAuthors.add(mid)
    }

    internal fun visible(rows: List<JsonObject>, type: String): List<JsonObject> {
        val settings = preferences.value
        val goods = settings.bool("antiGoodsDyn")
        val keywords = try {
            settings.banWordForDyn.takeIf { it.isNotEmpty() }?.let { Regex(it, RegexOption.IGNORE_CASE) }
        } catch (_: java.util.regex.PatternSyntaxException) {
            throw IllegalArgumentException("动态关键词过滤正则表达式无效")
        }
        if (!goods && keywords == null && hiddenAuthors.isEmpty()) return rows
        fun excluded(row: JsonObject): Boolean {
            val module = row.obj("modules").obj("module_dynamic")
            if (goods && module.textAt("additional", "type") == "ADDITIONAL_TYPE_GOODS") return true
            if (keywords == null) return false
            val major = module.obj("major")
            val opus = major.obj("opus")
            val title = when (major.str("type")) {
                "MAJOR_TYPE_ARCHIVE" -> major.textAt("archive", "title")
                "MAJOR_TYPE_UGC_SEASON" -> major.textAt("ugc_season", "title")
                "MAJOR_TYPE_PGC" -> major.textAt("pgc", "title")
                "MAJOR_TYPE_COURSES" -> major.textAt("courses", "title")
                else -> ""
            }
            return keywords.containsMatchIn(opus.str("title") + opus.textAt("summary", "text") +
                module.textAt("desc", "text") + title)
        }
        return rows.filterNot { row ->
            type != "up" && row.obj("modules").obj("module_author").number("mid") in hiddenAuthors ||
                excluded(row) || (row["orig"] as? JsonObject)?.let(::excluded) == true
        }
    }
}

internal class BrowseDynamicSource(
    private val repository: BiliRepository,
    private val filters: DynamicFeedFilters? = null,
    private val reader: BrowseHttpReader = BrowseHttpReader(repository.api) { System.currentTimeMillis() / 1000 },
    private val detailOwner: String? = null,
) {
    val routes: Set<String> = setOf("dynamic", "dynamicDetail", "topic", "topicSearch", "vote", "dynamicEditor")
    val capabilities: Set<String> = setOf("likeDynamic", "deleteDynamic", "publishDynamic", "vote", "createVote",
        "likeTopic", "favoriteTopic")

    fun detailDestination(args: Map<String, String>, item: JsonObject): Pair<String, Map<String, String>> {
        // Only MAIN-bound sources can pass a post across pages. Never persist the body in the back stack.
        val owner = detailOwner ?: return "dynamicDetail" to args
        return "dynamicDetail" to args + ("detailToken" to DynamicDetailHandoff.put(owner, args, item))
    }

    suspend fun load(route: String, request: BrowseRequest): BrowsePage {
        require(request.page > 0)
        return when (BrowseRoutes.normalize(route)) {
            "dynamic" -> loadDynamic(request)
            "dynamicDetail" -> loadDynamicDetail(request)
            "topic" -> loadTopic(request)
            "topicSearch" -> loadTopicSearch(request)
            "vote" -> loadVote(request)
            "dynamicEditor" -> BrowsePage(emptyList())
            else -> throw UnsupportedOperationException("此内容尚未迁移")
        }
    }

    suspend fun perform(action: BrowseAction): BrowseActionResult = when (action.name) {
        "likeDynamic" -> likeDynamic(action)
        "likeTopic", "favoriteTopic" -> toggleTopic(action)
        "deleteDynamic" -> deleteDynamic(action)
        "publishDynamic" -> {
            val data = publishDynamic(action)
            val edited = action.editId()
            BrowseActionResult("发布成功", refresh = false,
                navigation = if (action.route == "dynamicEditor") {
                    "back" to (edited?.let { mapOf("editedDynamicId" to it) } ?: emptyMap())
                } else null,
                createdDynamicId = data.str("dyn_id").takeIf { edited == null && it.isNotBlank() })
        }
        "vote" -> vote(action)
        "createVote" -> createVote(action)
        else -> throw UnsupportedOperationException("此操作尚未迁移")
    }

    private suspend fun loadDynamic(request: BrowseRequest): BrowsePage {
        val type = request.parameters["type"]?.trim().orEmpty().ifBlank { "all" }
        require(dynamicTabs.any { it.first == type }) { "无效的动态类型" }
        // DynamicsController starts with hostMid = -1 until the first UP selection.
        val hostMid = if (type == "up") optionalPositiveLong(request.parameters, "hostMid", "host_mid", "mid") ?: -1L else null
        var cursor = request.cursor
        val seen = mutableSetOf<String>()
        cursor["offset"]?.let(seen::add)
        while (true) {
            val offset = cursor["offset"]
            val data = try {
                repository.dynamicFeed(offset = offset, type = type, hostMid = hostMid)
            } catch (error: ApiException) {
                if (error.code == 4101132) throw ApiException(error.code, "没有数据", error.payload, error)
                throw error
            }
            val rows = BrowseParsers.objects(data, "items")
            val items = (filters?.visible(rows, type) ?: rows).map(BrowseParsers::dynamic)
            val page = BrowsePaging.page(data, items, request.page, previousCursor = cursor)
            val skipEmpty = rows.isNotEmpty() && data.flag("has_more") == true || data.flag("load_next") == true
            if (items.isNotEmpty() || !skipEmpty) {
                val total = data.str("total").toLongOrNull()?.takeIf { it >= 0L && it <= Int.MAX_VALUE.toLong() }?.toInt()
                return page.copy(totalResults = total, retainDuplicates = true,
                    hasMore = items.isNotEmpty() && page.hasMore && page.cursor["offset"]?.let { it != offset } == true)
            }
            val next = data.str("offset")
            if (next.isBlank() || next == offset || !seen.add(next)) return page.copy(hasMore = false)
            cursor = mapOf("offset" to next)
        }
    }

    private suspend fun loadDynamicDetail(request: BrowseRequest): BrowsePage {
        val args = request.arguments
        DynamicDetailHandoff.take(detailOwner, args)?.let {
            return BrowsePage(listOf(BrowseParsers.dynamic(it)), suppliedDynamic = true)
        }
        val id = firstText(
            args["id"].orEmpty(), args["dynId"].orEmpty(), args["dyn_id"].orEmpty(), args["id_str"].orEmpty(),
        ).trim()
        val data = if (id.isNotBlank()) {
            repository.dynamicDetail(id)
        } else {
            val rid = firstText(args["rid"].orEmpty(), args["ridStr"].orEmpty()).trim()
            repository.dynamicDetail(rid, byRid = true)
        }
        val item = (data["item"] as? JsonObject)
            ?: data.takeIf { it["id_str"] != null || it["modules"] != null }
            ?: throw ApiException(-32700, "浏览响应 item 格式错误", data)
        return BrowsePage(items = listOf(BrowseParsers.dynamic(item)), hasMore = false)
    }

    private suspend fun loadTopic(request: BrowseRequest): BrowsePage {
        val topicId = request.arguments.topicId()
        require(topicId.isNotBlank()) { "话题标识缺失" }
        val sortBy = request.parameters["sort_by"]?.trim().orEmpty().ifBlank { "0" }
            .toIntOrNull()?.takeIf { it >= 0 } ?: throw IllegalArgumentException("无效的排序方式")
        val fold = "fold" in request.cursor
        val parameters = buildMap<String, Any?> {
            put("topic_id", topicId)
            put("sort_by", sortBy)
            if (!fold) {
                request.cursor["offset"]?.let { put("offset", it) }
                put("page_size", 20)
                put("source", "Web")
                put("features", BiliRepository.DYNAMIC_FEATURES)
            }
        }
        val data = repository.api.get(if (fold) BiliEndpoints.topicFold else BiliEndpoints.topicFeed, parameters)
        val list = when (val value = data["topic_card_list"]) {
            null, JsonNull -> return BrowsePage(emptyList(), advancePage = false)
            is JsonObject -> value
            else -> throw ApiException(-32700, "浏览响应 topic_card_list 格式错误", data)
        }
        val items = BrowseParsers.objects(list, "items").map(::topicFeedItem)
        if (fold) return BrowsePage(items)
        val sort = list.obj("topic_sort_by_conf")
        val options = sort.list("all_sort_by").mapNotNull { option ->
            val value = option.str("sort_by").toIntOrNull()?.takeIf { it >= 0 } ?: return@mapNotNull null
            val label = option.str("sort_name").takeIf(String::isNotBlank) ?: return@mapNotNull null
            value.toString() to label
        }
        val offset = list.str("offset")
        return BrowsePage(
            items, cursor = if (offset.isBlank()) emptyMap() else mapOf("offset" to offset),
            hasMore = items.isNotEmpty() && list.flag("has_more") != false &&
                offset.isNotBlank() && offset != request.cursor["offset"],
            retainDuplicates = true, advancePage = items.isNotEmpty(),
            topicSortBy = sort.str("show_sort_by").toIntOrNull()?.takeIf { it >= 0 } ?: 0,
            topicSortOptions = options,
        )
    }

    suspend fun loadTopicTop(request: BrowseRequest): BrowseItem? {
        val topicId = request.arguments.topicId()
        require((topicId.toLongOrNull() ?: 0) > 0) { "话题标识格式错误" }
        var ownFlags = false
        val envelope = reader.get(BiliEndpoints.topicTop, appSigned = true,
            parameters = { _, _ -> mapOf("topic_id" to topicId, "source" to "Web") },
            headers = { bound, url ->
                val account = browseAccountMetadata(bound, url)
                ownFlags = account.loggedIn && account.mid == request.currentMid
                BiliBrowseDataSource.headers(account)
            })
        BiliBrowseDataSource.checkCode(envelope)
        val data = envelope.obj("data")
        val details = when (val value = data["top_details"]) {
            null, JsonNull -> return null
            is JsonObject -> value
            else -> throw ApiException(-32700, "浏览响应 top_details 格式错误", data)
        }
        val topic = details["topic_item"] as? JsonObject ?: return null
        if (topic.str("id") != topicId || topic.str("name").isBlank()) return null
        // The recommendation role may differ from MAIN. Never cancel a MAIN action based on another user's flags.
        val stats = if (ownFlags) topic + mapOf(
            "is_like" to JsonPrimitive(topic.flag("is_like") == true),
            "is_fav" to JsonPrimitive(topic.flag("is_fav") == true),
        ) else topic - "is_like" - "is_fav"
        return BrowseItem(topicId, topic.str("name"), topic.str("description"), kind = BrowseKind.Topic,
            raw = JsonObject(stats + ("topic_creator" to details.obj("topic_creator"))))
    }

    private suspend fun toggleTopic(action: BrowseAction): BrowseActionResult {
        val mid = requireNotNull(action.currentMid?.takeIf { it > 0 }) { "账号未登录" }
        val item = requireNotNull(action.item)
        require(action.route == "topic" && item.kind == BrowseKind.Topic &&
            item.id == action.arguments.topicId() && (item.id.toLongOrNull() ?: 0) > 0) { "话题标识格式错误" }
        val like = action.name == "likeTopic"
        val path = when {
            like -> BiliEndpoints.likeTopic
            item.raw.flag("is_fav") == true -> BiliEndpoints.delFavTopic
            else -> BiliEndpoints.addFavTopic
        }
        val response = reader.post(path, parameters = { bound, url ->
            buildMap {
                put("topic_id", item.id)
                put("csrf", dynamicCsrf(bound, url, mid))
                if (like) {
                    put("action", if (item.raw.flag("is_like") == true) "cancel_like" else "like")
                    put("up_mid", mid)
                    put("business", "topic")
                }
            }
        }, headers = { bound, url -> BiliBrowseDataSource.headers(browseAccountMetadata(bound, url)) })
        BiliBrowseDataSource.checkCode(response)
        return BrowseActionResult("", refresh = false)
    }

    private fun topicFeedItem(entry: JsonObject): BrowseItem {
        (entry["dynamic_card_item"] as? JsonObject)?.let { return BrowseParsers.dynamic(it) }
        val fold = entry["fold_card_item"] as? JsonObject
        if (fold != null) {
            return BrowseItem(
                id = firstText(fold.str("fold_desc"), fold.str("fold_count"), "fold") + ":" + fold.str("fold_count"),
                title = fold.str("fold_desc"),
                kind = BrowseKind.Text,
                raw = entry,
            )
        }
        val type = entry.str("topic_type", "err")
        return BrowseItem(id = type, title = type, kind = BrowseKind.Text, raw = entry)
    }

    private suspend fun loadTopicSearch(request: BrowseRequest): BrowsePage {
        val picking = request.arguments["returnTo"] == "dynamicEditor"
        val keyword = if (picking) request.parameters["keyword"].orEmpty()
            else firstText(request.parameters["keyword"].orEmpty(), request.parameters["keywords"].orEmpty()).trim()
        if (!picking && keyword.isBlank()) {
            val data = repository.api.get(
                BiliEndpoints.dynTopicRcmd,
                mapOf("source" to "Web", "page_size" to 25, "web_location" to 333.1365),
            )
            return BrowsePage(BrowseParsers.objects(data, "topic_items").map(BrowseParsers::topic))
        }
        val page = request.page
        val offset = request.cursor["offset"]?.trim()?.toIntOrNull() ?: (20 * (page - 1))
        val parameters = buildMap<String, Any?> {
            put("keywords", keyword)
            put("content", request.parameters["content"].orEmpty())
            if (page == 1) {
                put("page_size", 20)
                put("page_num", 1)
            } else {
                put("offset", offset)
            }
            put("web_location", 333.1365)
        }
        val data = repository.api.get(BiliEndpoints.topicPubSearch, parameters)
        val items = BrowseParsers.objects(data, "topic_items").map(BrowseParsers::topic)
        val hasMore = items.isNotEmpty() && data.obj("page_info").flag("has_more") != false
        val next = if (hasMore) mapOf("offset" to (offset + 20).toString()) else emptyMap()
        return BrowsePage(items = items, cursor = next, hasMore = hasMore)
    }
    private suspend fun loadVote(request: BrowseRequest): BrowsePage {
        val args = request.arguments
        val voteId = firstText(args["id"].orEmpty(), args["voteId"].orEmpty(), args["vote_id"].orEmpty()).trim()
            .ifBlank { request.parameters["voteId"].orEmpty() }.trim()
        require(voteId.isNotBlank()) { "投票标识缺失" }
        val expectedId = requireNotNull(voteId.toLongOrNull()?.takeIf { it > 0 }) { "无效的投票id" }
        val data = repository.api.get(BiliEndpoints.voteInfo, mapOf("vote_id" to voteId))
        val info = data["vote_info"] as? JsonObject ?: throw ApiException(-32700, "无效的投票id", data)
        if (info.number("vote_id") != expectedId) throw ApiException(-32700, "无效的投票id", data)
        // GET uses the outer my_votes even when vote_info has a conflicting value.
        val selected = when (val value = data["my_votes"]) {
            null, JsonNull -> JsonArray(emptyList())
            is JsonArray -> value
            else -> throw ApiException(-32700, "投票选项格式错误", data)
        }
        if (selected.any { (it as? JsonPrimitive)?.content?.toIntOrNull() == null }) {
            throw ApiException(-32700, "投票选项格式错误", data)
        }
        return votePage(info, selected)
    }

    private fun votePage(voteInfo: JsonObject, selected: JsonArray): BrowsePage {
        val resolvedId = voteInfo.str("vote_id")
        val options = BrowseParsers.objects(voteInfo, "options")
        val items = options.map(::voteOptionItem)
        if (items.any { it.id.toIntOrNull() == null } || items.distinctBy { it.id }.size != items.size) {
            throw ApiException(-32700, "投票选项格式错误", voteInfo)
        }
        val header = BrowseItem(
            id = resolvedId,
            title = voteInfo.str("title"),
            subtitle = voteInfo.str("desc"),
            cover = replyImage(voteInfo.str("face")).orEmpty(),
            kind = BrowseKind.Vote,
            raw = JsonObject(voteInfo + ("my_votes" to selected)),
        )
        return BrowsePage(items = items, header = header, hasMore = false)
    }

    private fun voteOptionItem(option: JsonObject): BrowseItem {
        val optionId = firstText(option.str("opt_idx"), option.str("id"))
        return BrowseItem(
            id = optionId,
            title = option.str("opt_desc"),
            subtitle = option.str("cnt"),
            cover = replyImage(option.str("img_url")).orEmpty(),
            kind = BrowseKind.Vote,
            raw = option,
        )
    }

    private suspend fun likeDynamic(action: BrowseAction): BrowseActionResult {
        val id = dynamicId(action)
        val currentLiked = action.item?.dynamicLike?.flag("status") == true
        val rawUp = action.values["up"]?.trim()
        val liked = when (rawUp?.lowercase()) {
            null, "" -> !currentLiked
            "1", "true" -> true
            "0", "2", "false" -> false
            else -> throw IllegalArgumentException("无效的点赞状态")
        }
        reader.thumbDynamic(id, liked, requireNotNull(action.currentMid) { "账号未登录" })
        return BrowseActionResult(if (liked) "点赞成功" else "取消赞", refresh = false)
    }

    private suspend fun deleteDynamic(action: BrowseAction): BrowseActionResult {
        val item = requireNotNull(action.item)
        val mid = requireNotNull(action.currentMid)
        require(item.canDeleteDynamic(action.route, mid)) { "无法删除该动态" }
        val api = repository.api.boundTo(BiliEndpoints.removeDynamic)
        dynamicCsrf(api.session, BiliHttp.apiBaseUrl + BiliEndpoints.removeDynamic, mid)
        BiliRepository(api).removeDynamic(item.id)
        return BrowseActionResult("删除成功", refresh = false)
    }

    private suspend fun vote(action: BrowseAction): BrowseActionResult {
        val voteId = voteId(action)
        val rawVotes = action.values["votes"] ?: action.arguments["votes"] ?: ""
        val votes = rawVotes.split(',').map { part ->
            part.trim().toIntOrNull() ?: throw IllegalArgumentException("投票选项格式错误")
        }
        require(votes.isNotEmpty() && votes.distinct().size == votes.size) { "投票选项格式错误" }
        val mid = requireNotNull(action.currentMid?.takeIf { it > 0 }) { "账号未登录" }
        val csrf = repository.api.session.csrf.orEmpty()
        require(csrf.isNotBlank()) { "账号未登录" }
        val anonymous = parseFlag(action.values["anonymous"] ?: action.arguments["anonymous"], "无效的匿名状态")
        val dynamicId = optionalLong(
            firstText(action.values["dynamicId"].orEmpty(), action.arguments["dynamicId"].orEmpty(),
                action.arguments["dynamic_id"].orEmpty()),
            "动态标识格式错误",
        ) ?: 0L
        val selected = JsonArray(votes.map { JsonPrimitive(it) })
        val body = buildJsonObject {
            put("vote_id", JsonPrimitive(voteId))
            put("votes", selected)
            put("voter_uid", JsonPrimitive(mid))
            put("status", JsonPrimitive(if (anonymous) 1 else 0))
            put("op_bit", JsonPrimitive(0))
            put("dynamic_id", JsonPrimitive(dynamicId))
            put("csrf_token", csrf)
            put("csrf", csrf)
        }
        val data = repository.api.postJson(BiliEndpoints.doVote, body, parameters = mapOf("csrf" to csrf))
        val voteInfo = data["vote_info"] as? JsonObject ?: throw ApiException(-32700, "浏览响应 vote_info 格式错误", data)
        if (voteInfo.str("vote_id") != voteId.toString()) throw ApiException(-32700, "浏览响应 vote_info 格式错误", data)
        // Flutter keeps the submitted groupValue even if the response omits or contradicts it.
        return BrowseActionResult("投票成功", refresh = false, voteResult = votePage(voteInfo, selected))
    }

    private suspend fun createVote(action: BrowseAction): BrowseActionResult {
        // The editor route describes the post, including any vote the author already removed.
        val values = action.values
        val title = values["title"].orEmpty()
        require(title.isNotBlank()) { "投票标题不能为空" }
        val options = values["options"].orEmpty().lines()
        require(options.size >= 2) { "投票选项不能少于2项" }
        require(options.size <= 20) { "投票选项不能超过20项" }
        require(options.all { it.isNotEmpty() }) { "投票选项不能为空" }
        val mid = requireNotNull(action.currentMid?.takeIf { it > 0 }) { "账号未登录" }
        val type = values["type"].orEmpty().trim().ifBlank { "0" }
            .toIntOrNull()?.takeIf { it == 0 || it == 1 } ?: throw IllegalArgumentException("无效的投票类型")
        val choiceCount = firstText(values["choice_cnt"].orEmpty(), values["choiceCnt"].orEmpty())
            .trim().ifBlank { "1" }.toIntOrNull()?.takeIf { it in 1..options.size }
            ?: throw IllegalArgumentException("无效的投票选项数量")
        val duration = values["duration"].orEmpty().trim()
            .ifBlank { defaultVoteDurationSeconds().toString() }.toIntOrNull()?.takeIf { it > 0 }
            ?: throw IllegalArgumentException("无效的投票时长")
        val existingVote = (values["voteId"] ?: values["vote_id"]).orEmpty().trim().takeIf(String::isNotBlank)?.let {
            it.toLongOrNull()?.takeIf { value -> value > 0 } ?: throw IllegalArgumentException("无效的投票id")
        }
        val endpoint = if (existingVote == null) BiliEndpoints.createVote else BiliEndpoints.updateVote
        val api = repository.api.boundTo(endpoint)
        val csrf = dynamicCsrf(api.session, BiliHttp.apiBaseUrl + endpoint, mid)
        val voteInfo = buildJsonObject {
            put("title", title)
            put("desc", values["desc"].orEmpty())
            put("type", JsonPrimitive(type))
            put("choice_cnt", JsonPrimitive(choiceCount))
            put("duration", JsonPrimitive(duration))
            put("options", JsonArray(options.map { option ->
                buildJsonObject {
                    put("opt_desc", option)
                    put("img_url", "")
                }
            }))
            put("only_fans_level", JsonPrimitive(0))
            put("vote_publisher", JsonPrimitive(mid))
            existingVote?.let { put("vote_id", JsonPrimitive(it)) }
        }
        val body = buildJsonObject { put("vote_info", voteInfo) }
        val data = api.postJson(endpoint, body, parameters = mapOf("csrf" to csrf))
        val resolvedId = firstText(data.str("vote_id"), data.str("id")).trim().ifBlank {
            existingVote?.toString().orEmpty()
        }
        if ((resolvedId.toLongOrNull() ?: 0L) <= 0L) throw ApiException(-32700, "浏览响应 vote_id 格式错误", data)
        return BrowseActionResult(
            if (existingVote == null) "创建成功" else "更新成功",
            refresh = false,
            createdVote = resolvedId to title,
        )
    }

    suspend fun shareFolder(folder: BrowseItem, mid: Long, draft: ReplyDraft): String? {
        val id = folder.raw.number("id")
        require(id > 0 && id == folder.id.toLongOrNull() && isPublicFavoriteFolder(folder.raw.number("attr", -1).toInt())) {
            "收藏夹不可分享"
        }
        // A folder's route id must never reach the dynamic edit endpoint as a post id.
        return shareByRid(mid, id, 4300, draft)
    }

    suspend fun shareVideo(
        mid: Long, rid: Long, dynType: Int, draft: ReplyDraft, commentAid: Long?,
        onPublished: (Result<String?>) -> Unit, onCommentFailure: suspend (Throwable) -> Unit,
    ) = share(mid, draft, commentAid?.let { ShareComment(it, 1, "视频标识缺失") }, onPublished, onCommentFailure) {
        require(rid > 0) { "视频标识缺失" }
        mapOf("rid" to rid.toString(), "dynType" to dynType.toString())
    }

    suspend fun repostArticle(
        mid: Long, page: BrowseArticlePage, draft: ReplyDraft, comment: Boolean,
        onPublished: (Result<String?>) -> Unit, onCommentFailure: suspend (Throwable) -> Unit,
    ) = share(mid, draft, if (comment) ShareComment(page.commentId, page.commentType, "专栏评论标识无效") else null,
        onPublished, onCommentFailure) {
        val id = requireNotNull(articleDynamicId(page)?.takeIf(String::isNotBlank)) { "err: ${page.resolvedId}" }
        mapOf("repostId" to id)
    }

    suspend fun repostDynamic(
        mid: Long, post: BrowseItem, draft: ReplyDraft, comment: ShareComment?,
        onPublished: (Result<String?>) -> Unit, onCommentFailure: suspend (Throwable) -> Unit,
    ) = share(mid, draft, comment, onPublished, onCommentFailure, post) {
        require(post.kind == BrowseKind.Dynamic && post.id.isNotBlank() &&
            post.id == post.raw.str("id_str", post.id)) { "动态标识无效" }
        mapOf("repostId" to post.id)
    }

    private suspend fun share(
        mid: Long, draft: ReplyDraft, commentTarget: ShareComment?,
        onPublished: (Result<String?>) -> Unit, onCommentFailure: suspend (Throwable) -> Unit,
        post: BrowseItem? = null,
        sourceValues: () -> Map<String, String>,
    ): Unit = coroutineScope {
        var comment: Deferred<Result<JsonObject>>? = null
        val publication = shareResult {
            val values = sourceValues()
            val api = repository.api.boundTo(BiliEndpoints.createDynamic)
            dynamicCsrf(api.session, BiliHttp.apiBaseUrl + BiliEndpoints.createDynamic, mid)
            val bound = BrowseDynamicSource(BiliRepository(api))
            if (commentTarget != null && draft.value.text.isNotEmpty()) {
                comment = async(start = CoroutineStart.UNDISPATCHED) {
                    shareResult { repository.submitReply { bound.commentOnShare(mid, commentTarget, draft) } }
                }
            }
            bound.publishShare(mid, draft, values, post)
        }
        onPublished(publication)
        // Report the publication before waiting for the optional comment.
        comment?.await()?.exceptionOrNull()?.let { onCommentFailure(it) }
    }

    private suspend fun commentOnShare(mid: Long, target: ShareComment, draft: ReplyDraft): JsonObject {
        require(target.oid > 0) { target.missingIdMessage }
        val response = reader.post(BiliEndpoints.replyAdd, parameters = { bound, url ->
            val csrf = dynamicCsrf(bound, url, mid)
            buildMap {
                put("type", target.type)
                put("oid", target.oid)
                put("message", draft.message)
                val mentions = draft.mentions
                if (mentions.isNotEmpty()) {
                    put("at_name_to_mid", JsonObject(mentions.mapValues { JsonPrimitive(it.value) }).toString())
                }
                put("csrf", csrf)
            }
        }, headers = { bound, url -> BiliBrowseDataSource.headers(browseAccountMetadata(bound, url)) })
        BiliBrowseDataSource.checkCode(response)
        return response.obj("data")
    }

    private suspend fun shareByRid(mid: Long, rid: Long, dynType: Int, draft: ReplyDraft): String? =
        publishShare(mid, draft, mapOf("rid" to rid.toString(), "dynType" to dynType.toString()))

    private suspend fun publishShare(mid: Long, draft: ReplyDraft, values: Map<String, String>, post: BrowseItem? = null): String? {
        val action = BrowseAction("publishDynamic", "", emptyMap(), item = post, values = values, currentMid = mid)
        return publishDynamic(action, draft).str("dyn_id").takeIf { it.isNotBlank() }
    }

    private suspend fun <T> shareResult(block: suspend () -> T): Result<T> = try {
        Result.success(block())
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (failure: Exception) {
        Result.failure(failure)
    }

    private fun BrowseAction.editId() = pick(this, "id", "dynId", "dyn_id").trim().takeIf(String::isNotBlank)

    private suspend fun publishDynamic(action: BrowseAction, share: ReplyDraft? = null): JsonObject {
        val text = pick(action, "text", "rawText")
        require(share != null || text.isNotBlank()) { "动态内容不能为空" }
        val mid = requireNotNull(action.currentMid?.takeIf { it > 0 }) { "账号未登录" }
        val title = pick(action, "title")
        val topicId = pick(action, "topicId", "topic_id").trim()
        val topicName = pick(action, "topicName", "topic_name")
        val voteId = pick(action, "voteId", "vote_id").trim()
        val voteTitle = pick(action, "voteTitle", "vote_title")
        val privatePost = parseFlag(pick(action, "private", "privatePost", "private_pub"), "无效的可见范围")
        val closeComments = parseFlag(pick(action, "closeComments", "close_comment"), "无效的评论设置")
        val chooseComments = parseFlag(pick(action, "chooseComments"), "无效的评论设置")
        require(!closeComments || !chooseComments) { "无效的评论设置" }
        val editId = action.editId()
        val pictures = if (editId == null) emptyList() else editPictures(pick(action, "editPics"))
        val repostId = pick(action, "repostId", "repost_id", "dynIdStr").trim().takeIf(String::isNotBlank)
        val rid = pick(action, "rid", "ridStr").trim().takeIf(String::isNotBlank)
        val dynType = pick(action, "dynType", "dyn_type")
        val scene = when {
            editId == null && rid != null -> 5
            repostId != null -> 4
            pictures.isNotEmpty() -> 2
            else -> 1
        }
        val uploadId = "${if (editId == null && rid != null) 0 else mid}_" +
            "${System.currentTimeMillis() / 1000}_${ThreadLocalRandom.current().nextInt(1000, 10000)}"
        val contents = share?.dynamicContents(repost = action.item) ?: action.dynamicContents.ifEmpty {
            ReplyDraft(value = TextFieldValue(text)).dynamicContents(voteId, voteTitle)
        }
        val body = dynamicRequestBody(
            contents = contents, title = title, topicId = topicId, topicName = topicName,
            privatePost = privatePost, closeComments = closeComments, chooseComments = chooseComments,
            scene = scene, uploadId = uploadId,
            dynId = editId, repostId = repostId, rid = rid, dynType = dynType, edit = editId != null,
            sharing = share != null, pictures = pictures,
        )
        if (share != null) {
            val response = reader.post(BiliEndpoints.createDynamic, json = body, parameters = { bound, url ->
                createParameters(dynamicCsrf(bound, url, mid))
            }, headers = { bound, url -> BiliBrowseDataSource.headers(browseAccountMetadata(bound, url)) })
            BiliBrowseDataSource.checkCode(response)
            return response.obj("data")
        }
        val endpoint = if (editId == null) BiliEndpoints.createDynamic else BiliEndpoints.editDyn
        val api = repository.api.boundTo(endpoint)
        val csrf = dynamicCsrf(api.session, BiliHttp.apiBaseUrl + endpoint, mid)
        val parameters = if (editId != null) {
            buildMap<String, Any?> {
                put("platform", "web")
                put("csrf", csrf)
                put("x-bili-device-req-json", """{"platform":"web","device":"pc","spmid":"333.1368"}""")
                put("w_dyn_req.upload_id", uploadId)
                put("w_dyn_req.meta", """{"app_meta":{"from":"create.dynamic.web","mobi_app":"web"}}""")
            }
        } else createParameters(csrf)
        return api.postJson(endpoint, body, parameters = parameters, wbi = editId != null)
    }

    private fun createParameters(csrf: String) = mapOf(
        "platform" to "web", "csrf" to csrf,
        "x-bili-device-req-json" to """{"platform": "web", "device": "pc"}""",
        "x-bili-web-req-json" to """{"spm_id": "333.999"}""",
    )

    private fun dynamicRequestBody(
        contents: List<JsonObject>, title: String, topicId: String, topicName: String,
        privatePost: Boolean, closeComments: Boolean, chooseComments: Boolean, scene: Int, uploadId: String,
        dynId: String?, repostId: String?, rid: String?, dynType: String, edit: Boolean, sharing: Boolean,
        pictures: List<JsonObject>,
    ): JsonObject = buildJsonObject {
        val content = buildJsonObject {
            put("contents", JsonArray(contents))
            if (title.isNotEmpty()) put("title", title)
        }
        val option = buildJsonObject {
            if (privatePost) put("private_pub", JsonPrimitive(1))
            if (closeComments) put("close_comment", JsonPrimitive(1))
            if (chooseComments) put("up_choose_comment", 1)
        }
        val topic = topicId.takeIf(String::isNotBlank)?.let { raw ->
            val id = raw.toLongOrNull() ?: throw IllegalArgumentException("话题标识格式错误")
            buildJsonObject {
                put("id", JsonPrimitive(id))
                put("name", topicName)
                put("from_source", "dyn.web.list")
                put("from_topic_id", JsonPrimitive(0))
            }
        }
        val meta = buildJsonObject {
            putJsonObject("app_meta") {
                put("from", "create.dynamic.web")
                put("mobi_app", "web")
            }
        }
        val dynReq = buildJsonObject {
            put("content", content)
            if (!sharing || option.isNotEmpty()) put("option", option)
            put("scene", JsonPrimitive(scene))
            if (pictures.isNotEmpty()) put("pics", JsonArray(pictures))
            put("attach_card", JsonNull)
            put("upload_id", uploadId)
            put("meta", meta)
            topic?.let { put("topic", it) }
        }
        put("dyn_req", dynReq)
        if (edit) put("dyn_id_str", requireNotNull(dynId))
        if (repostId != null || rid != null) {
            putJsonObject("web_repost_src") {
                repostId?.let { put("dyn_id_str", it) }
                if (rid != null) {
                    putJsonObject("revs_id") {
                        if (sharing) {
                            put("dyn_type", dynType.toInt())
                            put("rid", rid.toLong())
                        } else {
                            put("dyn_type", dynType)
                            put("rid", rid)
                        }
                    }
                }
            }
        }
    }

    private fun dynamicId(action: BrowseAction): String {
        val fromItem = action.item?.let {
            val target = it.arguments["id"].orEmpty()
            require(target.isBlank() || it.id.isBlank() || target == it.id) { "动态标识不一致" }
            firstText(it.id, target)
        }.orEmpty()
        val id = firstText(fromItem, action.arguments["id"].orEmpty(), action.values["id"].orEmpty()).trim()
        require(id.isNotBlank()) { "动态标识缺失" }
        return id
    }

    private fun voteId(action: BrowseAction): Long {
        val raw = firstText(
            action.arguments["id"].orEmpty(), action.arguments["voteId"].orEmpty(),
            action.arguments["vote_id"].orEmpty(), action.values["voteId"].orEmpty(),
            action.values["vote_id"].orEmpty(),
        ).trim()
        require(raw.isNotBlank()) { "投票标识缺失" }
        return raw.toLongOrNull()?.takeIf { it > 0 } ?: throw IllegalArgumentException("无效的投票id")
    }

    private fun pick(action: BrowseAction, vararg keys: String): String {
        for (key in keys) {
            if (action.values.containsKey(key)) return action.values[key].orEmpty()
            if (action.arguments.containsKey(key)) return action.arguments[key].orEmpty()
        }
        return ""
    }

    private fun parseFlag(value: String?, error: String): Boolean = when (value?.trim()?.lowercase(java.util.Locale.ROOT)) {
        null, "", "0", "false" -> false
        "1", "true" -> true
        else -> throw IllegalArgumentException(error)
    }

    private fun optionalPositiveLong(values: Map<String, String>, vararg keys: String): Long? {
        val raw = keys.firstNotNullOfOrNull { values[it]?.takeIf(String::isNotBlank) } ?: return null
        return raw.trim().toLongOrNull()?.takeIf { it > 0 } ?: throw IllegalArgumentException("无效的用户标识")
    }

    private fun optionalLong(value: String, error: String): Long? {
        val raw = value.trim()
        if (raw.isEmpty()) return null
        return raw.toLongOrNull() ?: throw IllegalArgumentException(error)
    }
}
