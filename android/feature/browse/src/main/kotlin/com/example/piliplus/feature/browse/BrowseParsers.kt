package com.example.piliplus.feature.browse

import com.example.piliplus.core.network.ApiException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.longOrNull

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
            metadata = BrowseCardMetadata(
                durationSeconds = item.number("duration"),
                ownerName = author,
                ownerMid = owner.str("mid").toLongOrNull(),
                views = view.toLongOrNull(),
                danmaku = stats.str("danmaku").toLongOrNull(),
                likes = stats.str("like").toLongOrNull(),
                pubdate = item.str("pubdate").toLongOrNull(),
                badge = when {
                    item.obj("charging_pay")["level"] != null && item.obj("charging_pay")["level"] != JsonNull -> "充电专属"
                    item.obj("rights").number("is_cooperation") == 1L -> "合作"
                    else -> item.str("pgc_label")
                },
                recommendationReason = item.textAt("rcmd_reason", "content"),
                followed = item.number("is_followed") == 1L,
                progressSeconds = item.str("progress").toDoubleOrNull(),
            ),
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
        metadata = BrowseCardMetadata(badge = item.str("badge"), bottomBadge = item.str("order")),
    )

    fun recommendWeb(data: JsonObject, preferences: BrowsePreferences): List<BrowseItem> =
        objects(data, "item", required = true).filter { entry ->
            entry.str("goto") == "av" && entry.obj("owner").number("mid") !in preferences.blackMids
        }.map { entry ->
            validateVideoMetadata(entry)
            video(entry).copy(title = text(entry, "title"))
        }.filterNot { filteredRecommend(it, preferences) }

    fun recommendApp(data: JsonObject, preferences: BrowsePreferences): List<BrowseItem> =
        objects(data, "items", required = true).filter { entry ->
            entry.str("card_goto") !in setOf("ad_av", "ad_web_s") &&
                (entry["ad_info"] == null || entry["ad_info"] == JsonNull) &&
                (entry["can_play"] as? JsonPrimitive)?.takeUnless { it.isString }?.longOrNull == 1L &&
                entry.obj("args").number("up_id") !in preferences.blackMids &&
                !matchesZone(preferences.bannedZone, entry.obj("args"), "tname")
        }.map(::appVideo).filterNot { filteredRecommend(it, preferences) }

    private fun appVideo(entry: JsonObject): BrowseItem {
        val player = optionalObject(entry, "player_args")
        val args = optionalObject(entry, "args")
        val parameter = text(entry, "param").toLongOrNull()
            ?: throw ApiException(-32700, "推荐视频 param 格式错误", entry)
        val aid = player?.let { integer(it, "aid") } ?: parameter
        val bvid = text(entry, "bvid").ifBlank { browseAvToBv(aid) }
        val goto = text(entry, "card_goto")
        val originalReason = text(entry, "rcmd_reason")
        val followed = originalReason in setOf("已关注", "新关注")
        val reason = originalReason.takeUnless { followed || it == "竖屏" }.orEmpty()
        val author = if (goto == "av") args?.let { text(it, "up_name") }.orEmpty()
            else optionalObject(entry, "desc_button")?.let { text(it, "text") }.orEmpty()
        val uri = text(entry, "uri")
        val target = when (goto) {
            "av" -> "video" to mapOf("aid" to aid.toString(), "bvid" to bvid,
                "cid" to player?.let { integer(it, "cid") }?.toString().orEmpty())
            "bangumi" -> "video" to mapOf("epid" to parameter.toString())
            else -> browseUrlDestination(uri)
        }
        val metadata = BrowseCardMetadata(
            durationSeconds = player?.let { integer(it, "duration") } ?: 0,
            ownerName = author,
            ownerMid = args?.let { integer(it, "up_id") } ?: 0,
            views = parseDisplayCount(text(entry, "cover_left_text_1")),
            danmaku = parseDisplayCount(text(entry, "cover_left_text_2")),
            likes = originalReason.takeIf { "赞" in it }?.let(::parseDisplayCount),
            badge = when (goto) { "bangumi" -> text(entry, "cover_right_text"); "picture" -> "动态"; else -> "" },
            recommendationReason = reason,
            followed = followed,
            isVertical = browseIsVerticalFromUri(uri),
        )
        return BrowseItem(
            id = bvid,
            title = text(entry, "title"),
            subtitle = author,
            cover = secureImage(text(entry, "cover")),
            kind = BrowseKind.Video,
            destination = target?.first,
            arguments = target?.second.orEmpty(),
            raw = entry,
            metadata = metadata,
        )
    }

    fun hotVideos(data: JsonObject, preferences: BrowsePreferences): List<BrowseItem> =
        objects(data, "list", required = true).map { entry ->
            val owner = requiredObject(entry, "owner")
            val stat = requiredObject(entry, "stat")
            validateVideoMetadata(entry)
            Triple(entry, owner, stat)
        }.filter { (entry, owner, stat) ->
            owner.number("mid") !in preferences.blackMids &&
                !matches(preferences.bannedTitle, entry.str("title")) &&
                !filteredStats(stat.str("like").toLongOrNull(), stat.str("view").toLongOrNull(), preferences) &&
                !matchesZone(preferences.bannedZone, entry, "tname")
        }.map { (entry, _, _) ->
            val item = video(entry).copy(title = text(entry, "title"))
            val redirect = browseUrlDestination(entry.str("redirect_url"))
            if (redirect?.first == "video") item.copy(destination = redirect.first, arguments = redirect.second)
            else item
        }

    fun pgcRank(data: JsonObject?): List<BrowseItem> = data?.let {
        objects(it, "list").map { entry ->
            val episode = optionalObject(entry, "new_ep")
            val stat = optionalObject(entry, "stat")
            val url = text(entry, "url")
            val target = browseUrlDestination(url)
            BrowseItem(
                id = firstText(entry.str("season_id"), entry.str("media_id"), url,
                    episode?.str("id").orEmpty(), text(entry, "title")),
                title = text(entry, "title"),
                subtitle = episode?.let { ep -> text(ep, "index_show") }.orEmpty(),
                cover = secureImage(text(entry, "cover")),
                kind = BrowseKind.Season,
                destination = target?.first,
                arguments = target?.second.orEmpty(),
                raw = entry,
                metadata = BrowseCardMetadata(
                    views = stat?.let { stats -> integer(stats, "view") },
                    follows = stat?.let { stats -> integer(stats, "follow") },
                ),
            )
        }
    }.orEmpty()

    fun pgcIndex(data: JsonObject): List<BrowseItem> = objects(data, "list").map { entry ->
        pgcCard(entry, text(entry, "index_show"), BrowseCardMetadata(
            badge = text(entry, "badge"), bottomBadge = text(entry, "order")))
    }

    private fun pgcCard(entry: JsonObject, subtitle: String, metadata: BrowseCardMetadata): BrowseItem {
        val seasonId = integer(entry, "season_id")
        return BrowseItem(id = seasonId?.toString().orEmpty(), title = text(entry, "title"), subtitle = subtitle,
            cover = secureImage(text(entry, "cover")), kind = BrowseKind.Season,
            destination = seasonId?.let { "video" },
            arguments = seasonId?.let { mapOf("seasonId" to it.toString()) }.orEmpty(),
            raw = entry, metadata = metadata)
    }

    fun liveIndex(data: JsonObject, preferences: BrowsePreferences, page: Int): BrowsePage {
        val rooms = mutableListOf<BrowseItem>()
        var follow: BrowseSection? = null
        var areas: BrowseSection? = null
        objects(data, "card_list").forEach { card ->
            when (text(card, "card_type")) {
                "small_card_v1" -> {
                    val room = requiredObject(requiredObject(card, "card_data"), "small_card_v1")
                    if (integer(room, "uid") !in preferences.blackMids) rooms += live(room).copy(raw = card)
                }
                "my_idol_v1" -> {
                    val body = optionalObject(card, "card_data")?.let { optionalObject(it, "my_idol_v1") }
                    val count = body?.let { optionalObject(it, "extra_info") }?.let { integer(it, "total_count") } ?: 0
                    follow = BrowseSection(
                        id = "liveFollow", title = "我的关注", count = count,
                        items = body?.let { objects(it, "list").map(::live) }.orEmpty(),
                    )
                }
                "area_entrance_v3" -> {
                    val body = optionalObject(card, "card_data")?.let { optionalObject(it, "area_entrance_v3") }
                    areas = BrowseSection(id = "liveAreas",
                        filters = body?.let { objects(it, "list").map(::liveArea) }.orEmpty())
                }
            }
        }
        val sections = if (page == 1) listOfNotNull(follow, areas ?: defaultLiveAreas) else emptyList()
        return BrowsePage(
            rooms,
            hasMore = rooms.isNotEmpty() && (page != 1 || integer(data, "has_more") != 0L),
            sections = sections,
            retainDuplicates = true, advancePage = rooms.isNotEmpty(),
        )
    }

    fun liveSecond(data: JsonObject, preferences: BrowsePreferences, request: BrowseRequest): BrowsePage {
        val rooms = objects(data, "list").filter { integer(it, "uid") !in preferences.blackMids }.map(::live)
        val count = request.cursor["count"]?.toLongOrNull() ?: integer(data, "count")
        val loaded = (request.cursor["loaded"]?.toLongOrNull() ?: 0) + rooms.size
        val cursor = buildMap {
            put("loaded", loaded.toString())
            count?.let { put("count", it.toString()) }
        }
        return BrowsePage(
            rooms, cursor, rooms.isNotEmpty() && (count == null || loaded < count),
            sections = if (request.page == 1) listOf(BrowseSection(
                id = "liveTags", filters = objects(data, "new_tags").map { tag ->
                    val sort = text(tag, "sort_type")
                    BrowseFilter(sort, text(tag, "name"), mapOf("sort_type" to sort))
                },
            )) else emptyList(),
            retainDuplicates = true, advancePage = rooms.isNotEmpty(),
        )
    }

    fun live(entry: JsonObject): BrowseItem {
        val roomId = integer(entry, "roomid") ?: integer(entry, "id")
        val watched = optionalObject(entry, "watched_show")
        val cover = secureImage(text(entry, "cover"))
        return BrowseItem(
            id = roomId?.toString().orEmpty(),
            title = text(entry, "title"),
            subtitle = text(entry, "uname"),
            cover = cover,
            kind = BrowseKind.Live,
            destination = roomId?.let { "live" },
            arguments = roomId?.let { mapOf("roomId" to it.toString()) }.orEmpty(),
            raw = entry,
            metadata = BrowseCardMetadata(
                ownerName = text(entry, "uname"), ownerMid = integer(entry, "uid"),
                alternateCover = secureImage(text(entry, "system_cover")).ifBlank { cover },
                areaName = text(entry, "area_name"),
                watchedText = watched?.let { text(it, "text_large") }.orEmpty(),
            ),
        )
    }

    private fun liveArea(entry: JsonObject): BrowseFilter {
        val area = integer(entry, "area_v2_id")?.toString().orEmpty()
        val parent = integer(entry, "area_v2_parent_id")?.toString().orEmpty()
        return BrowseFilter(
            id = "$area:$parent",
            label = text(entry, "title"),
            // A parent-only selection must also drop the previous child filter.
            values = mapOf("area_id" to area, "parent_area_id" to parent, "sort_type" to ""),
        )
    }

    private val defaultLiveAreas = BrowseSection(
        id = "liveAreas",
        filters = listOf(
            Triple(0, 0, "人气"), Triple(0, 9, "虚拟主播"), Triple(0, 14, "聊天室"),
            Triple(145, 1, "颜值"), Triple(0, 1, "娱乐"), Triple(86, 2, "英雄联盟"),
            Triple(35, 3, "王者荣耀"), Triple(0, 5, "电台"), Triple(89, 2, "CS2"),
            Triple(0, 15, "互动玩法"), Triple(0, 6, "单机游戏"), Triple(21, 1, "视频唱见"),
            Triple(301000, 301, "帮我玩"), Triple(1013, 1, "团播"),
        ).map { (area, parent, label) ->
            BrowseFilter("$area:$parent", label, mapOf("area_id" to area.toString(),
                "parent_area_id" to parent.toString(), "sort_type" to ""))
        },
    )

    fun followedPgc(data: JsonObject, request: BrowseRequest, cinema: Boolean): BrowseSection {
        val items = objects(data, "list").map { entry ->
            val episode = optionalObject(entry, "new_ep")
            val progress = text(entry, "progress")
            val renewal = text(entry, "renewal_time")
            pgcCard(entry, progress.ifEmpty { episode?.let { text(it, "index_show") }.orEmpty() },
                BrowseCardMetadata(badge = text(entry, "badge"), bottomBadge =
                    if (integer(entry, "is_finish") == 0L) renewal else ""))
        }
        val count = integer(data, "total")
        val loaded = (request.cursor["loaded"]?.toLongOrNull() ?: 0) + items.size
        return BrowseSection(
            id = "pgcFollow", title = if (cinema) "最近追剧" else "最近追番",
            items = items, count = count, page = request.page,
            hasMore = items.isNotEmpty() && count != null && loaded < count,
        )
    }

    fun timeline(result: JsonArray?): List<BrowseTimelineDay>? = result?.map { value ->
        val day = value as? JsonObject ?: throw ApiException(-32700, "时间表条目格式错误")
        BrowseTimelineDay(
            date = text(day, "date"), timestamp = integer(day, "date_ts") ?: 0,
            dayOfWeek = (integer(day, "day_of_week") ?: 0).toInt(), today = integer(day, "is_today") == 1L,
            episodes = objects(day, "episodes").map { episode ->
                val epId = integer(episode, "episode_id")
                val item = pgcCard(episode, text(episode, "pub_index"), BrowseCardMetadata(
                        badge = if (integer(episode, "follow") == 1L) "已追番" else "",
                        bottomBadge = text(episode, "pub_time"),
                    ))
                item.copy(destination = if (item.destination != null || epId != null) "video" else null,
                    arguments = item.arguments + epId?.let { mapOf("epid" to it.toString()) }.orEmpty())
            },
        )
    }

    fun mergeTimeline(first: List<BrowseTimelineDay>?, second: List<BrowseTimelineDay>?): List<BrowseTimelineDay> {
        if (first.isNullOrEmpty() || second.isNullOrEmpty()) return first ?: second.orEmpty()
        return first.mapIndexed { index, day ->
            val other = second.getOrNull(index)
            if (other?.timestamp == day.timestamp) day.copy(episodes = day.episodes + other.episodes)
            else day
        }
    }

    private fun filteredRecommend(item: BrowseItem, preferences: BrowsePreferences): Boolean {
        val metadata = item.metadata
        if (metadata.followed && preferences.exemptFollowed) return false
        return metadata.durationSeconds in 1 until preferences.minimumDuration ||
            filteredStats(metadata.likes, metadata.views, preferences) ||
            matches(preferences.bannedTitle, item.title)
    }

    private fun filteredStats(likes: Long?, views: Long?, preferences: BrowsePreferences): Boolean =
        views != null && (views in 0 until preferences.minimumPlay ||
            likes != null && likes >= 0 && likes.toDouble() * 100 < preferences.minimumLikePercent.toDouble() * views)

    private fun matches(pattern: String, value: String): Boolean =
        pattern.isNotEmpty() && Regex(pattern, RegexOption.IGNORE_CASE).containsMatchIn(value)

    private fun matchesZone(pattern: String, value: JsonObject, key: String): Boolean =
        value[key] != null && value[key] != JsonNull && matches(pattern, text(value, key))

    private fun validateVideoMetadata(entry: JsonObject) {
        val owner = requiredObject(entry, "owner")
        val stat = requiredObject(entry, "stat")
        integer(owner, "mid")
        text(owner, "name")
        listOf("view", "like", "danmaku").forEach { integer(stat, it) }
        integer(entry, "duration")
        integer(entry, "pubdate")
        text(entry, "title")
    }

    fun objects(data: JsonObject, key: String, required: Boolean = false): List<JsonObject> {
        val value = data[key]
        if (!required && (value == null || value == JsonNull)) return emptyList()
        val list = value as? JsonArray ?: throw ApiException(-32700, "浏览响应 $key 格式错误", data)
        return list.map { it as? JsonObject ?: throw ApiException(-32700, "浏览响应 $key 条目格式错误", data) }
    }

    private fun requiredObject(data: JsonObject, key: String): JsonObject =
        data[key] as? JsonObject ?: throw ApiException(-32700, "浏览响应 $key 格式错误", data)

    private fun optionalObject(data: JsonObject, key: String): JsonObject? {
        if (data[key] == null || data[key] == JsonNull) return null
        return requiredObject(data, key)
    }

    private fun integer(data: JsonObject, key: String): Long? {
        val value = data[key]
        if (value == null || value == JsonNull) return null
        return (value as? JsonPrimitive)?.takeUnless { it.isString }?.longOrNull
            ?: throw ApiException(-32700, "浏览响应 $key 格式错误", data)
    }

    private fun text(data: JsonObject, key: String): String {
        val value = data[key]
        if (value == null || value == JsonNull) return ""
        return (value as? JsonPrimitive)?.takeIf { it.isString }?.content
            ?: throw ApiException(-32700, "浏览响应 $key 格式错误", data)
    }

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
            arguments = mapOf("root" to firstText(item.str("rpid_str"), item.str("rpid"))) + args,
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
            arguments = mapOf("id" to firstText(topic.str("id"), topic.str("topic_id")),
                "name" to firstText(topic.str("name"), topic.str("topic_name"))),
            raw = item,
        )
    }

    fun articleList(data: JsonObject, id: Long): BrowsePage {
        val header = optionalObject(data, "list")?.let { list ->
            val author = optionalObject(data, "author")
            BrowseItem(id.toString(), text(list, "name"), cover = secureImage(text(list, "image_url")),
                kind = BrowseKind.Article, raw = if (author == null) list else JsonObject(list + ("author" to author)))
        }
        return BrowsePage(objects(data, "articles").map(::article), header = header, advancePage = false)
    }

    fun article(item: JsonObject) = BrowseItem(
        id = firstText(item.str("id"), item.str("cvid")),
        title = plainText(firstText(item.str("title"), item.str("name"), "专栏")),
        subtitle = firstText(item.textAt("author", "name"), item.str("desc")),
        cover = secureImage(((item["image_urls"] as? JsonArray)?.firstOrNull() as? JsonPrimitive)?.contentOrNull.orEmpty()),
        content = plainText(firstText(item.str("content"), item.str("summary"))),
        kind = BrowseKind.Article,
        destination = "article",
        arguments = (item["dyn_id_str"] as? JsonPrimitive)?.takeIf { it.isString }?.let {
            mapOf("id" to it.content, "type" to "opus")
        } ?: mapOf("id" to firstText(item.str("id"), item.str("cvid")), "type" to "read"),
        raw = item,
    )

    fun search(item: JsonObject, type: String): BrowseItem = searchItem(item, type)

    fun searchResults(data: JsonObject, type: String): List<BrowseItem> =
        searchGroups(data, type, emptySet()).flatMap { it.items }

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
        val isOwner = currentMid?.toString() == sender
        val type = item.number("msg_type")
        val share = if (type == 7L && decoded != null) chatShare(decoded, item, isOwner) else null
        val content = when (type) {
            1L -> firstText(decoded?.str("content").orEmpty(), item.str("content"))
            2L -> "图片"
            5L -> "消息已撤回"
            7L -> if (share == null) "系统消息" else ""
            else -> plainText(firstText(decoded?.str("content").orEmpty(), decoded?.str("title").orEmpty(),
                decoded?.str("text").orEmpty(), "系统消息"))
        }
        return BrowseItem(
            id = firstText(item.str("msg_key"), item.str("msg_seqno")),
            title = if (isOwner) "我" else "对方",
            content = content,
            pictures = if (type == 2L) listOfNotNull(decoded?.str("url")?.takeIf(String::isNotBlank)) else emptyList(),
            kind = BrowseKind.Message,
            raw = item,
            chatShare = share,
        )
    }

    private fun chatShare(content: JsonObject, message: JsonObject, isOwner: Boolean): ChatShareContent {
        fun text(key: String) = (content[key] as? JsonPrimitive)?.takeIf { it.isString }?.content
        val sourceValue = content["source"] as? JsonPrimitive
        val source = sourceValue?.takeUnless { it.isString }?.doubleOrNull
            ?.let { value -> value.toInt().takeIf { it.toDouble() == value } }
        val id = content["id"] as? JsonPrimitive
        return ChatShareContent(
            source = source,
            sourceText = sourceValue?.contentOrNull ?: content["source"]?.toString() ?: "null",
            id = id?.takeIf { it.isString || it.longOrNull != null }?.content?.takeIf(String::isNotBlank),
            bvid = text("bvid")?.takeIf(String::isNotBlank),
            thumb = secureImage(text("thumb").orEmpty()),
            title = text("title").orEmpty(),
            headline = text("headline")?.takeIf { source == 6 && it.isNotEmpty() },
            author = (content["author"] as? JsonPrimitive)?.contentOrNull,
            isOwner = isOwner,
            timestampSeconds = message.number("timestamp"),
            revoked = message.number("msg_status") == 1L,
            autoReply = message.number("msg_source") in 8L..11L,
        )
    }

    fun systemNotice(row: JsonObject): BrowseItem {
        val id = integer(row, "id")
        integer(row, "cursor")
        text(row, "title")
        text(row, "time_at")
        val content = text(row, "content")
        val decoded = runCatching { json.parseToJsonElement(content) as? JsonObject }.getOrNull()
        val web = (decoded?.get("web") as? JsonPrimitive)?.takeIf { it.isString }?.content
        return BrowseItem(id?.toString().orEmpty(), row.str("title", "null"), content = web ?: content,
            kind = BrowseKind.Message, raw = row)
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
