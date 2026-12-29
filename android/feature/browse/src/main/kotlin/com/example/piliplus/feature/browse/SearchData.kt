package com.example.piliplus.feature.browse

import com.example.piliplus.core.network.ApiException
import com.example.piliplus.core.network.BiliHttp
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull

internal val searchTabs = listOf("all" to "综合", "media_bangumi" to "番剧", "media_ft" to "影视",
    "live_room" to "直播间", "bili_user" to "用户", "article" to "专栏")
internal val videoOrders = linkedMapOf("" to "默认排序", "click" to "播放多", "pubdate" to "新发布",
    "dm" to "弹幕多", "stow" to "收藏多", "scores" to "评论多")
internal val videoDurations = listOf("全部时长", "0-10分钟", "10-30分钟", "30-60分钟", "60分钟+")
internal val videoZones = linkedMapOf(0 to "全部", 1 to "动画", 13 to "番剧", 167 to "国创", 3 to "音乐",
    129 to "舞蹈", 4 to "游戏", 36 to "知识", 188 to "科技", 234 to "运动", 223 to "汽车", 160 to "生活",
    221 to "美食", 217 to "动物", 119 to "鬼畜", 115 to "时尚", 202 to "资讯", 5 to "娱乐", 181 to "影视",
    177 to "记录", 23 to "电影", 11 to "电视")
internal val userOrders = listOf("默认排序", "粉丝数由高到低", "粉丝数由低到高", "Lv等级由高到低", "Lv等级由低到高")
internal val userTypes = listOf("全部用户", "UP主", "普通用户", "认证用户")
internal val articleOrders = linkedMapOf("totalrank" to "综合排序", "pubdate" to "最新发布", "click" to "最多点击",
    "attention" to "最多喜欢", "scores" to "最多评论")
internal val articleZones = linkedMapOf(0 to "全部分区", 2 to "动画", 1 to "游戏", 28 to "影视", 3 to "生活",
    29 to "兴趣", 16 to "轻小说", 17 to "科技", 41 to "笔记")

internal fun searchDateRange(start: LocalDate, end: LocalDate, zone: ZoneId = ZoneId.systemDefault()): Map<String, String> {
    require(!start.isAfter(end))
    return mapOf("pubtime_begin_s" to start.atStartOfDay(zone).toEpochSecond().toString(),
        "pubtime_end_s" to end.atTime(23, 59, 59).atZone(zone).toEpochSecond().toString())
}

internal fun searchQuery(request: BrowseRequest): Map<String, Any> {
    val p = request.parameters
    val tab = p["type"] ?: "all"
    val order = p["order"].orEmpty()
    val filters = buildMap<String, Any> {
        fun number(key: String, default: Int = 0) = p[key]?.toInt() ?: default
        // SearchPanelController starts the first request before the subclass initializes its default filters.
        val initialized = request.page > 1 || p["initialized"] == "true"
        when (tab) {
            "all", "video" -> {
                require(order in videoOrders)
                val duration = number("duration")
                val zone = number("tids")
                require(duration in videoDurations.indices && zone in videoZones)
                if (initialized || duration != 0) put("duration", duration)
                if (zone != 0) put("tids", zone)
                val begin = p["pubtime_begin_s"]?.takeIf(String::isNotEmpty)?.toLong()
                val end = p["pubtime_end_s"]?.takeIf(String::isNotEmpty)?.toLong()
                if (begin != null || end != null) {
                    require(begin != null && end != null && begin > 0 && end >= begin)
                    put("pubtime_begin_s", begin)
                    put("pubtime_end_s", end)
                }
                val video = tab == "video" || request.page > 1 || order.isNotEmpty() ||
                    duration != 0 || zone != 0 || begin != null
                put("search_type", if (video) "video" else "all")
            }
            "article" -> {
                require(order.isEmpty() || order in articleOrders)
                val category = number("category_id")
                require(category in articleZones)
                if (initialized || category != 0 || order.isNotEmpty()) put("category_id", category)
            }
            "bili_user" -> {
                val user = number("user_type")
                val sort = number("order_sort")
                require(user in userTypes.indices && sort in 0..1 && order in setOf("", "fans", "level"))
                if (initialized || order.isNotEmpty() || user != 0) {
                    put("user_type", user)
                    put("order_sort", sort)
                }
            }
            "media_bangumi", "media_ft", "live_room" -> require(order.isEmpty())
            else -> throw IllegalArgumentException("搜索分类无效")
        }
        if (order.isNotEmpty()) put("order", order)
    }
    return mapOf("search_type" to tab, "keyword" to p["keyword"].orEmpty(), "page" to request.page,
        "page_size" to 20, "platform" to "pc", "web_location" to 1430654) + filters
}

// Dart Uri.encodeFull keeps URI delimiters, including literal "+".
internal fun searchRefererKeyword(keyword: String) = buildString {
    val hex = "0123456789ABCDEF"
    for (byte in keyword.toByteArray()) {
        val n = byte.toInt() and 255
        val ch = n.toChar()
        if (ch in 'a'..'z' || ch in 'A'..'Z' || ch in '0'..'9' || ch in "!#$&'()*+,-./:;=?@_~") append(ch)
        else append('%').append(hex[n shr 4]).append(hex[n and 15])
    }
}

internal fun searchKeywords(data: JsonObject, full: Boolean): BrowsePage {
    val top = if (full) BrowseParsers.objects(data, "top_list") else emptyList()
    val words = (top + BrowseParsers.objects(data, "list")).mapIndexed { index, entry ->
        val keyword = (entry["keyword"] as? JsonPrimitive)?.takeIf { it.isString }?.content
            ?: throw ApiException(-32700, "浏览响应 keyword 格式错误", entry)
        BrowseItem(keyword, entry.str("show_name", keyword), entry.str("recommend_reason").replaceFirst("·", " "),
            secureImage(entry.str("icon")), kind = BrowseKind.Text, destination = "searchResult",
            arguments = mapOf("keyword" to keyword), raw = entry,
            metadata = BrowseCardMetadata(trendingRank = if (full && index >= top.size) index - top.size + 1 else null))
    }
    return BrowsePage(words)
}

private val searchMarkup = Regex("<[^>]*>([^<]*)</[^>]*>")
private val entities = Regex("""&(lt|gt|quot|apos|nbsp|amp|#x[a-fA-F\d]{2,4});""")

internal fun searchSpans(value: String, emit: (String, Boolean) -> Unit) {
    fun part(text: String, bold: Boolean) {
        if (text.isEmpty()) return
        emit(entities.replace(text) { match ->
            when (val code = match.groupValues[1]) {
                "lt" -> "<"
                "gt" -> ">"
                "quot" -> "\""
                "apos" -> "'"
                "nbsp" -> " "
                "amp" -> "&"
                else -> code.drop(2).toInt(16).toChar().toString()
            }
        }, bold)
    }
    var start = 0
    for (span in searchMarkup.findAll(value)) {
        part(value.substring(start, span.range.first), false)
        part(span.groupValues[1], true)
        start = span.range.last + 1
    }
    part(value.substring(start), false)
}

internal fun searchItem(entry: JsonObject, type: String): BrowseItem {
    val title = buildString { searchSpans(entry.str("title")) { text, _ -> append(text) } }
    fun positive(key: String) = entry.number(key).takeIf { it > 0 }?.toString()
    return when (type) {
        "bili_user" -> BrowseParsers.member(entry).copy(title = entry.str("uname"), cover = secureImage(entry.str("upic")),
            destination = positive("mid")?.let { "member" })
        "media_bangumi", "media_ft" -> BrowseParsers.season(entry).copy(title = title,
            destination = positive("season_id")?.let { "video" })
        "article" -> BrowseParsers.article(entry).copy(title = title, destination = positive("id")?.let { "articlePage" },
            cover = secureImage(((entry["image_urls"] as? JsonArray)?.firstOrNull() as? JsonPrimitive)?.content.orEmpty()),
            arguments = mapOf("id" to entry.str("id"), "cvid" to entry.str("id"), "type" to "read"))
        "live_room" -> BrowseItem(entry.str("roomid"), title, entry.str("uname"), secureImage(entry.str("cover")),
            kind = BrowseKind.Live, destination = positive("roomid")?.let { "liveRoom" },
            arguments = mapOf("roomId" to entry.str("roomid")), raw = entry,
            metadata = BrowseCardMetadata(views = entry.number("online"), areaName =
                searchMarkup.find(entry.str("cate_name"))?.groupValues?.get(1) ?: entry.str("cate_name")))
        "activity" -> (searchLink(entry.str("url")) ?: browseUrlDestination(entry.str("url"))).let { target ->
            BrowseItem(entry.str("id"), entry.str("title"), entry.str("desc"), secureImage(entry.str("cover")),
                kind = BrowseKind.Live, destination = target?.first, arguments = target?.second.orEmpty(), raw = entry)
        }
        "esports" -> BrowseItem(entry.str("ID"), entry.textAt("season", "title"), kind = BrowseKind.Text,
            destination = "matchInfo", arguments = mapOf("cid" to entry.str("ID")), raw = entry)
        else -> {
            val video = BrowseParsers.video(entry)
            val duration = entry.str("duration").split(':', '：').fold(0L) { total, part ->
                total * 60 + (part.toLongOrNull() ?: 0)
            }
            val live = entry.str("type") == "live_room"
            val course = entry.str("type") == "ketang"
            val aid = positive("aid")
            val redirect = Regex("""(?i)(ss|ep)(\d+)""").find(entry.str("redirect_url"))
            val args = when {
                live -> mapOf("roomId" to entry.str("roomid"))
                course -> mapOf("seasonId" to aid.orEmpty(), "isPgc" to "false")
                redirect != null -> buildMap {
                    val id = redirect.groupValues[2]
                    if (redirect.groupValues[1].equals("ss", true)) put("seasonId", id) else put("epid", id)
                    entry.str("cid").takeIf(String::isNotEmpty)?.let { put("cid", it) }
                    aid?.let { put("aid", it) }
                    entry.str("bvid").takeIf(String::isNotEmpty)?.let { put("bvid", it) }
                }
                else -> buildMap {
                    put("aid", aid.orEmpty())
                    put("bvid", entry.str("bvid"))
                    entry.str("cid").takeIf(String::isNotEmpty)?.let { put("cid", it) }
                }
            }
            video.copy(title = title, arguments = args, destination = when {
                live -> positive("roomid")?.let { "liveRoom" }
                course -> aid?.let { "video" }
                redirect != null || aid != null || entry.str("bvid").isNotEmpty() -> "video"
                else -> null
            }, metadata = video.metadata.copy(durationSeconds = duration, ownerMid = entry.number("mid").takeIf { it > 0 },
                danmaku = entry.str("danmaku").toLongOrNull(), likes = entry.str("like").toLongOrNull(),
                badge = when {
                    live -> "直播"
                    course -> "课堂"
                    entry.number("is_union_video") == 1L -> "合作"
                    else -> ""
                }))
        }
    }
}

internal fun searchGroups(data: JsonObject, type: String, blocked: Set<Long>): List<BrowseSection> {
    fun group(key: String, entries: List<JsonObject>): BrowseSection {
        val items = when (key) {
            "activity" -> entries.filter { it.str("url").startsWith(BiliHttp.liveUrl + "/") }
            "esports" -> entries.firstOrNull()?.list("contest").orEmpty().take(1).filter {
                it.number("ID") > 0 && it["homeTeam"] is JsonObject && it["awayTeam"] is JsonObject
            }
            "media_bangumi", "media_ft" -> entries
            "video", "bili_user", "article", "live_room" -> entries.filterNot {
                it.number(if (key == "live_room") "uid" else "mid") in blocked
            }
            else -> emptyList()
        }
        return BrowseSection(key, items = items.map { searchItem(it, key) })
    }
    val results = BrowseParsers.objects(data, "result")
    if (type != "all") return listOf(group(type, results))
    return results.map { group(it.str("result_type"), BrowseParsers.objects(it, "data")) }
}

internal fun searchResultPage(data: JsonObject, type: String, blocked: Set<Long>): BrowsePage {
    if (data.at("v_voucher") != null) throw ApiException(-1, "触发风控", data)
    val groups = searchGroups(data, type, blocked)
    val items = if (type == "all") groups.lastOrNull { it.id == "video" }?.items.orEmpty() else groups.single().items
    val sections = if (type == "all") listOf("esports", "activity", "bili_user", "media").mapNotNull { key ->
        val rows = groups.filter { if (key == "media") it.id.startsWith("media_") else it.id == key }.flatMap { it.items }
        if (rows.isEmpty()) null else BrowseSection(key, items = rows)
    } else emptyList()
    val total = data["numResults"]
    val count = if (total == null || total == JsonNull) 0 else
        (total as? JsonPrimitive)?.takeUnless { it.isString }?.doubleOrNull?.toInt()
            ?: throw ApiException(-32700, "浏览响应 numResults 格式错误", data)
    return BrowsePage(items, hasMore = items.isNotEmpty(), sections = sections, retainDuplicates = true,
        advancePage = items.isNotEmpty(), totalResults = count)
}
