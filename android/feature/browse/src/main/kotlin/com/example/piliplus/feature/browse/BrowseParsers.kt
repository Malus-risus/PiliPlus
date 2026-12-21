package com.example.piliplus.feature.browse

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

internal object BrowseParsers {
    private val json = Json { ignoreUnknownKeys = true }

    fun video(value: JsonObject): BrowseItem {
        val item = (value["archive"] as? JsonObject) ?: value
        val owner = item.obj("owner").ifEmpty { item.obj("upper") }
        val aid = firstText(item.str("aid"), item.str("id"))
        val bvid = item.str("bvid")
        val stats = item.obj("stat")
        val view = firstText(stats.str("view"), item.str("play"))
        val author = firstText(owner.str("name"), item.str("author"), item.str("uname"))
        val destination = if (bvid.isNotBlank() || aid.isNotBlank()) "video" else null
        return BrowseItem(
            id = firstText(bvid, aid, item.str("uri"), item.str("title")),
            title = plainText(firstText(item.str("title"), item.str("name"), "视频")),
            subtitle = listOf(author, view.toLongOrNull()?.let { shortCount(it) + "播放" }.orEmpty())
                .filter(String::isNotBlank).joinToString(" · "),
            cover = secureImage(firstText(item.str("pic"), item.str("cover"))),
            kind = BrowseKind.Video,
            destination = destination,
            arguments = mapOf("bvid" to bvid, "aid" to aid, "cid" to item.str("cid")),
            raw = value,
        )
    }

    fun season(item: JsonObject) = BrowseItem(
        id = firstText(item.str("season_id"), item.str("media_id"), item.str("id")),
        title = plainText(firstText(item.str("title"), item.str("name"), "番剧")),
        subtitle = firstText(item.str("index_show"), item.textAt("new_ep", "index_show"),
            item.textAt("new_ep", "desc"), item.str("evaluate")),
        cover = secureImage(firstText(item.str("cover"), item.str("square_cover"))),
        kind = BrowseKind.Season,
        destination = "video",
        arguments = mapOf("seasonId" to firstText(item.str("season_id"), item.str("id")),
            "epid" to firstText(item.textAt("new_ep", "id"), item.str("ep_id"))),
        raw = item,
    )

    fun member(item: JsonObject) = BrowseItem(
        id = firstText(item.str("mid"), item.str("uid")),
        title = plainText(firstText(item.str("name"), item.str("uname"), "用户")),
        subtitle = plainText(firstText(item.str("sign"), item.str("usign"))),
        cover = secureImage(firstText(item.str("face"), item.str("upic"), item.str("avatar"))),
        kind = BrowseKind.Member,
        destination = "member",
        arguments = mapOf("mid" to firstText(item.str("mid"), item.str("uid"))),
        raw = item,
    )

    fun dynamic(item: JsonObject): BrowseItem {
        val modules = item.obj("modules")
        val author = modules.obj("module_author")
        val dynamicModule = modules.obj("module_dynamic")
        val major = dynamicModule.obj("major")
        val opus = major.obj("opus")
        val archive = major.obj("archive")
        val original = item.obj("orig")
        val body = firstText(dynamicModule.textAt("desc", "text"), opus.textAt("summary", "text"),
            major.textAt("common", "desc"), major.textAt("article", "desc"))
        val pictures = (major.obj("draw").list("items").map { secureImage(it.str("src")) } +
            opus.list("pics").map { secureImage(it.str("url")) }).filter(String::isNotBlank)
        val id = firstText(item.str("id_str"), item.str("id"))
        val text = listOf(
            plainText(body),
            if (original.isNotEmpty()) "转发： " + dynamic(original).content else "",
        ).filter(String::isNotBlank).joinToString("\n")
        return BrowseItem(
            id = id,
            title = firstText(author.str("name"), "动态"),
            subtitle = firstText(author.str("pub_action"), author.str("pub_time")),
            cover = secureImage(author.str("face")),
            content = text.ifBlank { plainText(firstText(archive.str("title"), opus.str("title"))) },
            pictures = pictures,
            kind = BrowseKind.Dynamic,
            destination = "dynamicDetail",
            arguments = mapOf("id" to id),
            raw = item,
        )
    }

    fun reply(item: JsonObject, args: Map<String, String>): BrowseItem {
        val member = item.obj("member")
        return BrowseItem(
            id = firstText(item.str("rpid_str"), item.str("rpid")),
            title = firstText(member.str("uname"), member.str("name"), "评论"),
            subtitle = shortCount(item.number("like")) + "赞 · " + item.str("rcount", "0") + "回复",
            cover = secureImage(member.str("avatar")),
            content = item.textAt("content", "message"),
            pictures = item.obj("content").list("pictures").map { secureImage(it.str("img_src")) },
            kind = BrowseKind.Reply,
            destination = "replyDetail",
            arguments = args + mapOf("root" to firstText(item.str("rpid_str"), item.str("rpid"))),
            raw = item,
        )
    }

    fun folder(item: JsonObject, subscription: Boolean = false) = BrowseItem(
        id = firstText(item.str("id"), item.str("season_id")),
        title = firstText(item.str("title"), item.str("name"), "收藏夹"),
        subtitle = firstText(item.str("media_count"), item.str("count"), item.str("total")) + "个内容",
        cover = secureImage(firstText(item.str("cover"), item.textAt("upper", "face"))),
        kind = BrowseKind.Folder,
        destination = if (subscription) "subscriptionDetail" else "favoriteFolder",
        arguments = mapOf("id" to firstText(item.str("id"), item.str("season_id")),
            "type" to item.str("type"), "name" to item.str("title")),
        raw = item,
    )

    fun topic(item: JsonObject): BrowseItem {
        val topic = (item["topic"] as? JsonObject) ?: item
        return BrowseItem(
            id = firstText(topic.str("id"), topic.str("topic_id")),
            title = firstText(topic.str("name"), topic.str("topic_name"), "话题"),
            subtitle = plainText(firstText(topic.str("description"), topic.str("desc"))),
            cover = secureImage(firstText(topic.str("cover"), topic.str("icon"))),
            kind = BrowseKind.Topic,
            destination = "topic",
            arguments = mapOf("id" to firstText(topic.str("id"), topic.str("topic_id"))),
            raw = item,
        )
    }

    fun article(item: JsonObject) = BrowseItem(
        id = firstText(item.str("id"), item.str("cvid")),
        title = plainText(firstText(item.str("title"), item.str("name"), "专栏")),
        subtitle = firstText(item.textAt("author", "name"), item.str("desc")),
        cover = secureImage(firstText(item.str("banner_url"),
            (item["image_urls"] as? JsonArray)?.firstOrNull()?.let { (it as? JsonPrimitive)?.content }.orEmpty())),
        content = plainText(firstText(item.str("content"), item.str("summary"))),
        kind = BrowseKind.Article,
        destination = "article",
        arguments = mapOf("id" to firstText(item.str("id"), item.str("cvid"))),
        raw = item,
    )

    fun search(item: JsonObject, type: String): BrowseItem = when (type) {
        "bili_user" -> member(item)
        "media_bangumi", "media_ft" -> season(item)
        "article" -> article(item)
        "live_room" -> BrowseItem(
            id = item.str("roomid"),
            title = plainText(firstText(item.str("title"), "直播")),
            subtitle = item.str("uname"),
            cover = secureImage(firstText(item.str("user_cover"), item.str("cover"))),
            destination = "live",
            arguments = mapOf("roomId" to item.str("roomid")),
            raw = item,
        )
        else -> video(item)
    }

    fun searchResults(data: JsonObject, type: String): List<BrowseItem> {
        val results = data.list("result")
        return if (type == "all") results.flatMap { group ->
            if (group["data"] is JsonArray) group.list("data").map { search(it, group.str("result_type")) }
            else listOf(search(group, group.str("type", "video")))
        } else results.map { search(it, type) }
    }

    private fun contentObject(content: String) = runCatching { json.parseToJsonElement(content) as? JsonObject }.getOrNull()
    fun session(item: JsonObject): BrowseItem {
        val account = item.obj("account_info")
        val content = contentObject(item.textAt("last_msg", "content"))
        val talker = item.str("talker_id")
        return BrowseItem(
            id = talker,
            title = firstText(account.str("name"), account.str("uname"), "用户 " + talker),
            subtitle = item.str("unread_count", "0") + "条未读",
            cover = secureImage(account.str("face")),
            content = firstText(content?.str("content").orEmpty(), content?.str("title").orEmpty(),
                if (content == null) plainText(item.textAt("last_msg", "content")) else "暂不支持此消息类型"),
            kind = BrowseKind.Message,
            destination = "whisperDetail",
            arguments = mapOf("talkerId" to talker, "name" to firstText(account.str("name"), "私信")),
            raw = item,
        )
    }

    fun chat(item: JsonObject, currentMid: Long?): BrowseItem {
        val decoded = contentObject(item.str("content"))
        val sender = item.str("sender_uid")
        val type = item.number("msg_type")
        val content = when (type) {
            1L -> firstText(decoded?.str("content").orEmpty(), item.str("content"))
            2L -> "图片"
            5L -> "消息已撤回"
            else -> plainText(firstText(decoded?.str("content").orEmpty(), decoded?.str("title").orEmpty(),
                decoded?.str("text").orEmpty(), "系统消息"))
        }
        return BrowseItem(
            id = firstText(item.str("msg_key"), item.str("msg_seqno")),
            title = if (currentMid?.toString() == sender) "我" else "对方",
            content = content,
            pictures = if (type == 2L) listOfNotNull(decoded?.str("url")?.takeIf(String::isNotBlank)) else emptyList(),
            kind = BrowseKind.Message,
            raw = item,
        )
    }

    fun message(item: JsonObject): BrowseItem {
        val detail = item.obj("item")
        val user = item.obj("user").ifEmpty { item.list("users").firstOrNull() ?: JsonObject(emptyMap()) }
        val content = firstText(detail.str("source_content"), detail.str("target_reply_content"),
            item.str("content"), detail.str("title"))
        val uri = firstText(detail.str("uri"), item.str("uri"))
        return BrowseItem(
            id = firstText(item.str("id"), item.str("notify_id")),
            title = plainText(firstText(user.str("nickname"), user.str("name"), item.str("title"), "消息")),
            subtitle = firstText(detail.str("title"), detail.str("business")),
            cover = secureImage(firstText(user.str("avatar"), user.str("face"), detail.str("image"))),
            content = plainText(content),
            kind = BrowseKind.Message,
            destination = if (uri.startsWith("https://") || uri.startsWith("http://")) "webview" else null,
            arguments = mapOf("url" to uri),
            raw = item,
        )
    }
}

/** Cursor advancement is taken from the response, never fabricated from an item ID. */
internal object BrowsePaging {
    fun page(
        data: JsonObject, items: List<BrowseItem>, pageNumber: Int, pageSize: Int = 20,
        paged: Boolean = true, previousCursor: Map<String, String> = emptyMap(),
    ): BrowsePage {
        val cursorData = data.obj("cursor")
        val cursor = buildMap {
            firstText(data.str("offset"), cursorData.str("next_offset"),
                cursorData.textAt("pagination_reply", "next_offset")).takeIf(String::isNotBlank)?.let { put("offset", it) }
            listOf("max", "view_at", "business", "id", "time").forEach { key ->
                cursorData.str(key).takeIf(String::isNotBlank)?.let { put(key, it) }
            }
        }
        val nextOffset = cursor["offset"]
        val cursorEnded = cursorData.flag("is_end")
        val pageCount = data.obj("page").number("count")
        val total = firstText(data.str("numResults"), data.str("count"), data.str("total")).toLongOrNull() ?: pageCount
        val hasMore = paged && when {
            cursorEnded == true -> false
            data.flag("has_more") != null -> data.flag("has_more") == true
            data.flag("hasMore") != null -> data.flag("hasMore") == true
            nextOffset != null -> nextOffset != previousCursor["offset"]
            data.number("numPages") > 0 -> pageNumber < data.number("numPages")
            total > 0 -> pageNumber.toLong() * pageSize < total
            else -> items.size >= pageSize
        } && !(cursor.isNotEmpty() && cursor == previousCursor)
        return BrowsePage(items, cursor, hasMore)
    }
}
