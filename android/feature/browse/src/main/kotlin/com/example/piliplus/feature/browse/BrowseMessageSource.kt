package com.example.piliplus.feature.browse
import com.example.piliplus.core.data.AppPreferences
import com.example.piliplus.core.data.loadReplyPage
import com.example.piliplus.core.network.BiliEndpoints
import com.example.piliplus.core.network.BiliRepository
import java.util.UUID
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
internal class BrowseMessageSource(
    private val repository: BiliRepository,
    private val replyPreferences: () -> AppPreferences = { AppPreferences() },
    private val grpc: com.example.piliplus.core.data.ReplyGrpc? = null,
    private val context: android.content.Context? = null,
) {
    val routes: Set<String> = setOf("message", "whisper", "whisperDetail", "reply", "replyDetail", "article", "articleList")
    val capabilities: Set<String> = setOf("sendReply", "likeReply", "deleteReply", "sendMessage", "deleteSession", "deleteSystemNotice")
    suspend fun load(route: String, request: BrowseRequest): BrowsePage {
        require(request.page > 0) { "页码无效" }
        return when (BrowseRoutes.normalize(route)) {
            "message" -> loadMessage(request)
            "whisper" -> loadWhisper(request)
            "whisperDetail" -> loadWhisperDetail(request)
            "reply" -> loadReply(request, detail = false)
            "replyDetail" -> loadReply(request, detail = true)
            "article" -> loadArticle(request)
            "articleList" -> loadArticleList(request)
            else -> throw UnsupportedOperationException("此内容尚未迁移")
        }
    }
    suspend fun perform(action: BrowseAction): BrowseActionResult {
        if (action.name !in capabilities) throw UnsupportedOperationException("此操作尚未迁移")
        return when (action.name) {
            "sendReply" -> sendReply(action)
            "likeReply" -> likeReply(action)
            "deleteReply" -> deleteReply(action)
            "sendMessage" -> sendMessage(action)
            "deleteSession" -> deleteSession(action)
            "deleteSystemNotice" -> {
                require(action.route == "message" && action.arguments["type"] == "sys")
                repository.deleteSystemNotice(positiveId(action.item?.id.orEmpty(), "通知标识无效"))
                BrowseActionResult("删除成功", refresh = false)
            }
            else -> throw UnsupportedOperationException("此操作尚未迁移")
        }
    }
    private suspend fun loadMessage(request: BrowseRequest): BrowsePage {
        val type = firstText(request.parameters["type"].orEmpty(), "reply").trim()
        if (type == "sys") {
            return repository.systemMessages(request.cursor["cursor"]?.toLongOrNull()) { data ->
                val items = BrowseParsers.objects(data, "items").map(BrowseParsers::systemNotice)
                val next = items.lastOrNull()?.raw?.str("cursor")?.toLongOrNull()
                val cursor = if (next == null) emptyMap() else mapOf("cursor" to next.toString())
                BrowsePage(items, cursor, hasMore = items.isNotEmpty(),
                    retainDuplicates = true, advancePage = items.isNotEmpty())
            }
        }
        require(type in setOf("reply", "at", "like")) { "消息类型无效" }
        val previous = request.cursor
        val data = repository.messageFeed(type, previous["id"]?.toLongOrNull(), previous["time"]?.toLongOrNull())
        if (type == "like") {
            val total = data.obj("total").takeIf { it.isNotEmpty() } ?: data
            val raw = BrowseParsers.objects(data.obj("latest"), "items") + BrowseParsers.objects(total, "items")
            return cursorPage(total, raw.map(::messageItem), request)
        }
        return cursorPage(data, BrowseParsers.objects(data, "items").map(::messageItem), request)
    }
    private fun cursorPage(data: JsonObject, items: List<BrowseItem>, request: BrowseRequest): BrowsePage {
        val page = BrowsePaging.page(data, items, request.page, previousCursor = request.cursor)
        val ended = data.obj("cursor").flag("is_end")
        val more = ended?.not() ?: (data.flag("has_more") ?: true)
        val hasMore = items.isNotEmpty() && more && page.cursor.isNotEmpty() && page.cursor != request.cursor
        return page.copy(hasMore = hasMore, advancePage = items.isNotEmpty())
    }
    private fun messageItem(raw: JsonObject): BrowseItem {
        val detail = raw.obj("item")
        val uri = firstText(raw.str("uri"), detail.str("uri"), detail.str("native_uri"), raw.str("native_uri"))
        val text = raw.str("content")
        val decoded = runCatching { Json.parseToJsonElement(text) as? JsonObject }.getOrNull()
        val content = firstText(decoded?.str("web").orEmpty(), text)
        return BrowseParsers.message(JsonObject(raw + mapOf("uri" to JsonPrimitive(uri), "content" to JsonPrimitive(content))))
    }
    private suspend fun loadWhisper(request: BrowseRequest): BrowsePage {
        val data = repository.messageSessions(request.cursor["begin_ts"]?.toLongOrNull())
        val raw = BrowseParsers.objects(data, "session_list").ifEmpty { BrowseParsers.objects(data, "sessions") }
        val items = raw.map(BrowseParsers::session)
        val last = raw.lastOrNull()
        val next = firstText(data.str("begin_ts"), data.obj("cursor").str("begin_ts"),
            last?.str("session_ts").orEmpty(), last?.obj("last_msg")?.str("timestamp").orEmpty())
        val cursor = if (next.isBlank()) emptyMap() else mapOf("begin_ts" to next)
        val more = data.flag("has_more") ?: true
        return BrowsePage(items, cursor, items.isNotEmpty() && more && cursor.isNotEmpty() && cursor != request.cursor, advancePage = items.isNotEmpty())
    }
    private suspend fun loadWhisperDetail(request: BrowseRequest): BrowsePage {
        val talker = positiveId(firstText(request.arguments["talkerId"].orEmpty(), request.arguments["talker_id"].orEmpty(),
            request.arguments["mid"].orEmpty(), request.arguments["uid"].orEmpty(), request.filters["talkerId"].orEmpty(),
            request.filters["talker_id"].orEmpty()), "会话对象缺失")
        val type = firstText(request.parameters["sessionType"].orEmpty(), "1").trim().toIntOrNull()?.takeIf { it > 0 }
            ?: throw IllegalArgumentException("会话类型无效")
        val data = repository.sessionMessages(talker, request.cursor["max_seqno"]?.toLongOrNull(), type)
        val raw = BrowseParsers.objects(data, "messages")
        val items = raw.map { BrowseParsers.chat(it, request.currentMid) }
        val next = firstText(data.str("min_seqno"), raw.minOfOrNull { it.str("msg_seqno").toLongOrNull() ?: Long.MAX_VALUE }?.takeIf { it != Long.MAX_VALUE }?.toString().orEmpty())
        val cursor = if (next.isBlank()) emptyMap() else mapOf("max_seqno" to next)
        val more = data.flag("has_more") ?: true
        return BrowsePage(items, cursor, items.isNotEmpty() && more && cursor.isNotEmpty() && cursor != request.cursor, advancePage = items.isNotEmpty())
    }
    private suspend fun loadReply(request: BrowseRequest, detail: Boolean): BrowsePage {
        val oid = replyTarget(request.arguments, request.filters)
        val type = replyTypeValue(request.parameters)
        val preferences = replyPreferences()
        val defaultSort = if (detail) preferences.defaultThreadSort else preferences.defaultReplySort
        // A main-list sort carried in the route is not a thread preference.
        val requested = if (detail) request.filters["threadSort"] else request.parameters["sort"]
        val sort = requested?.trim()?.takeIf(String::isNotEmpty)?.let {
            it.toIntOrNull()?.takeIf { value -> value in 0..1 } ?: throw IllegalArgumentException("评论排序无效")
        } ?: defaultSort
        val root = if (detail) threadRoot(request.arguments, request.filters["root"]) else null
        val dialog = if (detail) request.arguments["dialog"]?.takeIf(String::isNotBlank)?.let {
            positiveId(it, "对话标识无效")
        } else null
        val anchor = if (request.page != 1) 0L else {
            val keys = if (detail) listOf("secondRpId", "comment_secondary_id", "anchor")
                else listOf("rootRpId", "comment_root_id", "anchor")
            keys.firstNotNullOfOrNull { request.arguments[it]?.toLongOrNull()?.takeIf { id -> id > 0 } } ?: 0L
        }
        val page = if (grpc != null) grpc.load(preferences, oid, type, request.page, sort, root, dialog,
            anchor, request.cursor["offset"], request.cursor["fold"])
        else repository.loadReplyPage(preferences, oid, type, request.page, sort, request.cursor["offset"], root)
        val args = mapOf("oid" to oid.toString(), "type" to type.toString()) +
            if (root == null) emptyMap() else mapOf("root" to root.toString())
        val intro = request.arguments["intro"]?.trim()?.takeIf {
            !detail && it.isNotEmpty() && preferences.bool("filterIntro")
        }
        val rows = if (intro == null) page.rows else page.rows.filterNot { it.textAt("content", "message").trim() == intro }
        return BrowsePage(rows.map { BrowseParsers.reply(it, args) },
            cursor = page.nextOffset?.let { mapOf("offset" to it) }.orEmpty(), hasMore = page.hasMore,
            totalResults = page.count?.takeIf { it in 0L..Int.MAX_VALUE.toLong() }?.toInt(), nextPage = page.nextPage,
            replySort = sort, removedReplies = page.removedRows.map { BrowseParsers.reply(it, args) },
            foldToken = page.foldToken, foldText = page.foldText, foldTitle = page.foldTitle,
            inputDisabled = page.inputDisabled, rootText = page.rootText, replyTitle = page.replyTitle,
            replyUpperMid = page.upperMid)
    }
    private suspend fun loadArticle(request: BrowseRequest): BrowsePage {
        val id = articleId(firstText(request.arguments["id"].orEmpty(), request.arguments["cvid"].orEmpty(),
            request.arguments["cvId"].orEmpty(), request.filters["id"].orEmpty(), request.filters["cvid"].orEmpty()), "cv", "专栏标识缺失")
        val type = firstText(request.parameters["type"].orEmpty(), "read").trim().lowercase()
        val item = when (type) {
            "read" -> {
                val data = repository.api.get(BiliEndpoints.articleInfo,
                    mapOf("id" to id, "mobi_app" to "pc", "from" to "web", "gaia_source" to "main_web"), wbi = true)
                val cover = (data["origin_image_urls"] as? JsonArray)?.firstOrNull()?.let { (it as? JsonPrimitive)?.content }.orEmpty()
                BrowseParsers.article(JsonObject(data + mapOf("id" to JsonPrimitive(id), "cvid" to JsonPrimitive(id),
                    "banner_url" to JsonPrimitive(firstText(data.str("banner_url"), cover)))))
            }
            "opus" -> {
                val data = repository.api.get(BiliEndpoints.opusDetail,
                    mapOf("timezone_offset" to "-480", "features" to OPUS_FEATURES, "id" to id), wbi = true)
                val detail = (data["item"] as? JsonObject) ?: data
                val modules = detail.obj("modules"); val author = modules.obj("module_author")
                val opus = modules.obj("module_dynamic").obj("major").obj("opus")
                BrowseParsers.article(JsonObject(detail + mapOf("id" to JsonPrimitive(id),
                    "title" to JsonPrimitive(firstText(modules.obj("module_tag").str("text"), opus.str("title"), author.str("name"), "专栏")),
                    "author" to author, "banner_url" to JsonPrimitive(opus.list("pics").firstOrNull()?.str("url").orEmpty()),
                    "content" to JsonPrimitive(firstText(opus.textAt("summary", "text"), modules.obj("module_dynamic").textAt("desc", "text"))))))
            }
            else -> throw IllegalArgumentException("专栏类型无效")
        }
        return BrowsePage(listOf(item.copy(destination = "article", arguments = mapOf("id" to id.toString(), "type" to type))),
            hasMore = false, advancePage = false)
    }
    private suspend fun loadArticleList(request: BrowseRequest): BrowsePage {
        val id = articleId(firstText(request.arguments["id"].orEmpty(), request.arguments["listId"].orEmpty(),
            request.arguments["rlId"].orEmpty(), request.filters["id"].orEmpty()), "rl", "文集标识缺失")
        val data = repository.api.get(BiliEndpoints.articleList, mapOf("id" to id, "web_location" to 333.1400))
        return BrowsePage(BrowseParsers.objects(data, "articles").map(BrowseParsers::article), hasMore = false, advancePage = false)
    }
    private suspend fun sendReply(action: BrowseAction): BrowseActionResult {
        val message = action.values["message"] ?: action.arguments["message"].orEmpty()
        require(message.isNotBlank()) { "评论内容不能为空" }
        val detail = BrowseRoutes.normalize(action.route) == "replyDetail"
        val item = action.item
        val itemRoot = item?.arguments?.get("root").orEmpty()
        val root = if (detail) threadRoot(action.arguments, firstText(action.values["root"].orEmpty(), itemRoot))
            else replyNumber(firstText(action.values["root"].orEmpty(), action.arguments["root"].orEmpty(), itemRoot))
        val parent = if (item != null) positiveId(item.id, "评论标识无效")
            else replyNumber(firstText(action.values["parent"].orEmpty(), if (detail) root.toString() else ""))
        val text = if (item != null && item.raw.number("root_str", item.raw.number("root")) != 0L) {
            val member = item.raw.obj("member")
            val author = firstText(member.str("name"), member.str("uname"))
            " 回复 @$author : $message"
        } else message
        val oid = replyOid(action)
        val type = replyType(action)
        val upload = action.pictureUris.isNotEmpty()
        require(!upload || root == 0L && parent == 0L && action.pictureUris.size <= REPLY_PICTURE_LIMIT) { "当前评论区不支持发送图片" }
        val response = repository.addReply(oid, text, type, if (item != null) parent else root, parent,
            mentions = action.mentions, syncToDynamic = action.syncToDynamic,
            upload = if (!upload) null else { client ->
                uploadReplyPictures(requireNotNull(context), client, action.pictureUris)
            })
        val posted = response["reply"] as? JsonObject
        val reply = if (posted != null) {
            val row = JsonObject(posted + ("parent_str" to JsonPrimitive(parent.toString())))
            val args = mapOf("oid" to oid.toString(), "type" to type.toString())
            BrowseParsers.reply(row, if (root > 0) args + ("root" to root.toString()) else args)
                .takeIf { (it.id.toLongOrNull() ?: 0L) > 0L }
        } else null
        return BrowseActionResult("发送成功", reply = reply)
    }
    private suspend fun likeReply(action: BrowseAction): BrowseActionResult {
        val raw = action.item?.raw
        val current = raw?.flag("action") ?: raw?.obj("reply_control")?.flag("action") ?: false
        val requested = firstText(action.values["liked"].orEmpty(), action.values["up"].orEmpty(), action.values["action"].orEmpty()).trim().lowercase()
        val liked = when (requested) {
            "" -> !current
            "1", "true" -> true
            "0", "false", "2" -> false
            else -> throw IllegalArgumentException("无效的点赞状态")
        }
        repository.likeReply(replyOid(action), replyRpid(action), liked, replyType(action))
        val updated = action.item?.let { item ->
            val count = item.raw.number("like") + when {
                current == liked -> 0
                liked -> 1
                else -> -1
            }
            val row = JsonObject(item.raw + mapOf("action" to JsonPrimitive(if (liked) 1 else 0),
                "like" to JsonPrimitive(count.coerceAtLeast(0))))
            BrowseParsers.reply(row, item.arguments)
        }
        return BrowseActionResult(if (liked) "点赞成功" else "取消赞", reply = updated)
    }
    private suspend fun deleteReply(action: BrowseAction): BrowseActionResult {
        repository.deleteReply(replyOid(action), replyRpid(action), replyType(action))
        return BrowseActionResult("删除成功")
    }
    private suspend fun sendMessage(action: BrowseAction): BrowseActionResult {
        val mid = action.currentMid?.takeIf { it > 0 } ?: throw IllegalArgumentException("账号未登录")
        val csrf = repository.api.session.csrf?.takeIf { it.isNotBlank() } ?: throw IllegalArgumentException("账号未登录")
        val message = firstText(action.values["message"].orEmpty(), action.arguments["message"].orEmpty()).trim()
        require(message.isNotBlank()) { "私信内容不能为空" }
        val talker = talkerId(action)
        val devId = UUID.randomUUID().toString()
        val msg = buildJsonObject {
            put("sender_uid", mid); put("receiver_id", talker); put("receiver_type", 1); put("msg_type", 1)
            put("msg_status", 0); put("dev_id", devId); put("timestamp", System.currentTimeMillis() / 1000)
            put("new_face_version", 1); put("content", buildJsonObject { put("content", message) }.toString())
        }
        val payload = mapOf<String, Any?>("msg" to msg.toString(), "from_firework" to 0, "build" to 0,
            "mobi_app" to "web", "csrf_token" to csrf, "csrf" to csrf)
        val signed = repository.api.signWbi(payload)
        repository.api.post(BiliEndpoints.sendMsg, payload, query = mapOf("w_sender_uid" to mid,
            "w_receiver_id" to talker, "w_dev_id" to devId, "w_rid" to signed["w_rid"], "wts" to signed["wts"]))
        return BrowseActionResult("发送成功")
    }
    private suspend fun deleteSession(action: BrowseAction): BrowseActionResult {
        repository.api.post(BiliEndpoints.removeMsg, mapOf("talker_id" to talkerId(action),
            "session_type" to 1, "build" to 0, "mobi_app" to "web"), wbi = true)
        return BrowseActionResult("删除成功")
    }
    private fun talkerId(action: BrowseAction): Long = positiveId(firstText(
        action.item?.arguments?.get("talkerId").orEmpty(), action.item?.arguments?.get("talker_id").orEmpty(),
        action.item?.raw?.str("talker_id").orEmpty(), action.item?.id.orEmpty(),
        action.arguments["talkerId"].orEmpty(), action.arguments["talker_id"].orEmpty(),
        action.values["talkerId"].orEmpty(), action.values["talker_id"].orEmpty(), action.arguments["mid"].orEmpty()), "会话对象缺失")
    private fun replyOid(action: BrowseAction): Long = replyTarget(action.arguments, action.item?.arguments.orEmpty())
    private fun replyRpid(action: BrowseAction): Long = positiveId(firstText(
        action.item?.raw?.str("rpid_str").orEmpty(), action.item?.raw?.str("rpid").orEmpty(),
        action.item?.id.orEmpty(), action.values["rpid"].orEmpty(), action.arguments["rpid"].orEmpty()), "评论标识缺失")
    private fun replyType(action: BrowseAction): Int = replyTypeValue(action.arguments, action.item, action.values)
    private fun replyTarget(args: Map<String, String>, fallback: Map<String, String>): Long = positiveId(
        firstText(args["oid"].orEmpty(), args["id"].orEmpty(), args["subjectId"].orEmpty(), fallback["oid"].orEmpty()), "评论目标缺失")
    private fun replyTypeValue(parameters: Map<String, String>, item: BrowseItem? = null, values: Map<String, String> = emptyMap()): Int {
        return firstText(item?.arguments?.get("type").orEmpty(), item?.raw?.str("type").orEmpty(),
            item?.arguments?.get("replyType").orEmpty(), item?.raw?.str("replyType").orEmpty(),
            parameters["type"].orEmpty(), values["type"].orEmpty(),
            parameters["replyType"].orEmpty(), values["replyType"].orEmpty(), "1")
            .trim().toIntOrNull()?.takeIf { it > 0 }
            ?: throw IllegalArgumentException("评论区类型无效")
    }
    private fun threadRoot(args: Map<String, String>, fallback: String?): Long = positiveId(firstText(
        args["root"].orEmpty(), args["rootRpId"].orEmpty(), args["comment_root_id"].orEmpty(),
        args["rpid"].orEmpty(), fallback.orEmpty()), "评论标识缺失")
    private fun replyNumber(value: String): Long {
        val raw = value.trim()
        return if (raw.isEmpty()) 0L else raw.toLongOrNull()?.takeIf { it >= 0 } ?: throw IllegalArgumentException("评论标识无效")
    }
}
private fun positiveId(value: String, message: String): Long =
    value.trim().toLongOrNull()?.takeIf { it > 0 } ?: throw IllegalArgumentException(message)
private fun articleId(value: String, prefix: String, message: String): Long {
    val raw = value.trim()
    return positiveId(if (raw.startsWith(prefix, ignoreCase = true)) raw.drop(prefix.length) else raw, message)
}

private const val OPUS_FEATURES = "onlyfansVote,onlyfansAssetsV2,onlyfansOpusCard,decorationCard,htmlNewStyle,ugcDelete,editable,opusPrivateVisible,opusTribeeApprovedThread,opusTribeeRejectThread,opusTribeeFeatured,opusTribeeModifyCategory,opusTribeeRemoveThread,opusTribeeCoin,tribeeEdit,avatarAutoTheme,avatarTypeOpus,sunflowerStyle,articleEnhance,cardsEnhance,eva3CardOpus,eva3CardVideo,eva3CardComment,eva3CardVote,eva3CardUser"
