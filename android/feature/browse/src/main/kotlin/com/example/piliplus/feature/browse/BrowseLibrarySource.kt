package com.example.piliplus.feature.browse

import com.example.piliplus.core.network.BiliEndpoints
import com.example.piliplus.core.network.BiliRepository
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * Library routes backed by the same Bilibili endpoints and pagination rules as Flutter 72422c23.
 * Hosts compose this source with the existing browse source; capabilities only list implemented actions.
 */
internal class BrowseLibrarySource(private val repository: BiliRepository) {
    val routes: Set<String> = setOf(
        "favorite", "favoriteFolder", "subscription", "subscriptionDetail", "later", "history",
    )
    val capabilities: Set<String> = setOf(
        "createFolder", "deleteFolder", "removeFavorite", "removeLater", "clearLater", "removeHistory", "clearHistory",
    )

    suspend fun load(route: String, request: BrowseRequest): BrowsePage {
        require(request.page > 0) { "页码无效" }
        return when (BrowseRoutes.normalize(route)) {
            "favorite" -> loadFavorite(request)
            "favoriteFolder" -> loadFavoriteFolder(request)
            "subscription" -> loadSubscription(request)
            "subscriptionDetail" -> loadSubscriptionDetail(request)
            "later" -> loadLater(request)
            "history" -> loadHistory(request)
            else -> throw UnsupportedOperationException("此内容尚未迁移")
        }
    }

    suspend fun perform(action: BrowseAction): BrowseActionResult {
        if (action.name !in capabilities) throw UnsupportedOperationException("此操作尚未迁移")
        return when (action.name) {
            "createFolder" -> createFolder(action)
            "deleteFolder" -> deleteFolder(action)
            "removeFavorite" -> removeFavorite(action)
            "removeLater" -> removeLater(action)
            "clearLater" -> clearLater(action)
            "removeHistory" -> removeHistory(action)
            "clearHistory" -> clearHistory()
            else -> throw UnsupportedOperationException("此操作尚未迁移")
        }
    }

    suspend fun destinations(mid: Long): List<BrowseItem> {
        require(mid > 0) { "账号未登录" }
        val data = repository.api.get(BiliEndpoints.favFolder, mapOf("up_mid" to mid))
        return BrowseParsers.objects(data, "list").map { BrowseParsers.folder(it) }
    }

    suspend fun editSelection(
        route: String, items: List<BrowseItem>, mid: Long?, folder: Long?,
        target: Long? = null, copy: Boolean = false,
    ) {
        require(items.isNotEmpty() && (!copy || target != null)) { "请选择内容" }
        val favorites = route == "favoriteFolder"
        val history = route == "history"
        require(favorites || history || route == "later")
        if (favorites) require(folder != null && folder > 0) { "收藏夹标识缺失" }
        val ordered = if (favorites && target != null) items.asReversed() else items
        val resources = ordered.map { item ->
            val raw = item.raw
            when {
                favorites -> {
                    val id = positiveId(raw.str("id"), "收藏内容标识缺失")
                    val type = positiveId(raw.str("type"), "收藏内容类型无效")
                    "$id:$type"
                }
                history -> {
                    val business = raw.textAt("history", "business")
                    require(business.isNotBlank() && ',' !in business) { "观看历史业务缺失" }
                    business + "_" + positiveId(raw.str("kid"), "观看历史标识缺失")
                }
                else -> positiveId(raw.str("aid"), "稍后再看标识缺失").toString()
            }
        }
        if (target != null) {
            require(target > 0 && !history && mid != null && mid > 0)
            val endpoint = when {
                favorites && copy -> BiliEndpoints.copyFav
                favorites -> BiliEndpoints.moveFav
                copy -> BiliEndpoints.copyToview
                else -> BiliEndpoints.moveToview
            }
            repository.api.post(endpoint, buildMap<String, Any?> {
                if (favorites) put("src_media_id", folder)
                put("tar_media_id", target)
                if (copy) put("mid", mid)
                put("resources", resources.joinToString(","))
                put("platform", "web")
            })
        } else when {
            history -> repository.api.post(BiliEndpoints.delHistory,
                mapOf("kid" to resources.joinToString(","), "jsonp" to "jsonp"))
            favorites -> repository.api.post(BiliEndpoints.favVideo,
                mapOf("resources" to resources.joinToString(","), "add_media_ids" to "", "del_media_ids" to folder))
            else -> repository.deleteWatchLater(resources.map(String::toLong))
        }
    }

    private suspend fun loadFavorite(request: BrowseRequest): BrowsePage {
        val mid = request.currentMid?.takeIf { it > 0 } ?: throw IllegalArgumentException("账号未登录")
        val data = repository.favoriteFolders(mid, request.page)
        val items = BrowseParsers.objects(data, "list").map { BrowseParsers.folder(it) }
        val page = BrowsePaging.page(data, items, request.page, PAGE_SIZE, previousCursor = request.cursor)
        return page.copy(
            hasMore = items.isNotEmpty() && page.hasMore,
            advancePage = items.isNotEmpty(),
            totalResults = data.textAt("count").toIntOrNull(),
        )
    }

    private suspend fun loadFavoriteFolder(request: BrowseRequest): BrowsePage {
        val mediaId = positiveId(
            firstText(
                request.arguments["mediaId"].orEmpty(),
                request.arguments["id"].orEmpty(),
                request.arguments["media_id"].orEmpty(),
                request.filters["mediaId"].orEmpty(),
                request.filters["id"].orEmpty(),
                request.filters["media_id"].orEmpty(),
            ),
            "收藏夹标识缺失",
        )
        val keyword = request.parameters["keyword"].orEmpty()
        val order = firstText(request.parameters["order"].orEmpty(), "mtime")
        require(order in FAVORITE_ORDERS) { "收藏排序无效" }
        val type = if (request.parameters["searchType"] == "1") 1 else 0
        val data = repository.favoriteVideos(mediaId, request.page, keyword, order, type)
        val info = data.obj("info").takeIf { it.isNotEmpty() }
        val items = BrowseParsers.objects(data, "medias").map { favoriteMedia(it) }
        val total = info?.textAt("media_count")?.toLongOrNull() ?: data.textAt("count").toLongOrNull()
        val declared = data.flag("has_more")
        val loaded = (request.page - 1).toLong() * PAGE_SIZE + items.size
        val hasMore = items.isNotEmpty() && (total == null || loaded < total) && when {
            declared != null -> declared
            else -> items.size >= PAGE_SIZE
        }
        return BrowsePage(
            items = items,
            hasMore = hasMore,
            header = info?.let { folderHeader(it) },
            advancePage = items.isNotEmpty(),
            totalResults = total?.toInt(),
        )
    }

    private suspend fun loadSubscription(request: BrowseRequest): BrowsePage {
        val mid = request.currentMid?.takeIf { it > 0 } ?: throw IllegalArgumentException("账号未登录")
        val data = repository.subscribedFolders(mid, request.page)
        val items = BrowseParsers.objects(data, "list").map { entry ->
            val type = entry.number("type")
            val item = BrowseParsers.folder(entry, subscription = true)
            val args = buildMap {
                putAll(item.arguments)
                if (type == 11L) put("mediaId", item.id)
                else {
                    put("seasonId", item.id)
                    entry.textAt("media_count").toLongOrNull()?.let { put("count", it.toString()) }
                }
            }
            item.copy(destination = if (type == 11L) "favoriteFolder" else "subscriptionDetail", arguments = args)
        }
        val page = BrowsePaging.page(data, items, request.page, PAGE_SIZE, previousCursor = request.cursor)
        return page.copy(
            hasMore = items.isNotEmpty() && page.hasMore,
            advancePage = items.isNotEmpty(),
            totalResults = data.textAt("count").toIntOrNull(),
        )
    }

    private suspend fun loadSubscriptionDetail(request: BrowseRequest): BrowsePage {
        val seasonId = positiveId(
            firstText(
                request.arguments["seasonId"].orEmpty(),
                request.arguments["id"].orEmpty(),
                request.arguments["mediaId"].orEmpty(),
                request.filters["seasonId"].orEmpty(),
                request.filters["id"].orEmpty(),
            ),
            "合集标识缺失",
        )
        val count = firstText(
            request.arguments["count"].orEmpty(),
            request.arguments["mediaCount"].orEmpty(),
            request.arguments["media_count"].orEmpty(),
            request.filters["count"].orEmpty(),
            request.cursor["count"].orEmpty(),
        ).toLongOrNull()
        val totalPages = if (count != null && count > 0) {
            ((count + PAGE_SIZE - 1) / PAGE_SIZE).coerceAtLeast(1L)
        } else null
        if (totalPages != null && request.page.toLong() > totalPages) {
            return BrowsePage(emptyList(), hasMore = false, advancePage = false)
        }
        val pageNumber = if (totalPages != null) totalPages - request.page.toLong() + 1 else request.page.toLong()
        val data = repository.api.get(
            BiliEndpoints.favSeasonList,
            mapOf("season_id" to seasonId, "ps" to PAGE_SIZE, "pn" to pageNumber),
        )
        val info = data.obj("info").takeIf { it.isNotEmpty() }
        val raw = BrowseParsers.objects(data, "medias")
        val items = (if (totalPages != null) raw.asReversed() else raw).map { subscriptionMedia(it) }
        val total = info?.textAt("media_count")?.toLongOrNull() ?: count
        val hasMore = items.isNotEmpty() && when {
            totalPages != null -> request.page.toLong() < totalPages
            total != null -> request.page.toLong() * PAGE_SIZE < total
            else -> raw.size >= PAGE_SIZE
        }
        return BrowsePage(
            items = items,
            hasMore = hasMore,
            header = info?.let { folderHeader(it, subscription = true) },
            advancePage = items.isNotEmpty(),
            totalResults = total?.toInt(),
        )
    }

    private suspend fun loadLater(request: BrowseRequest): BrowsePage {
        val viewed = firstText(request.parameters["viewed"].orEmpty(), "0")
        require(viewed in LATER_VIEWED) { "稍后再看筛选无效" }
        val keyword = request.parameters["keyword"].orEmpty()
        val asc = booleanFlag(request.parameters["asc"].orEmpty())
        val data = repository.api.get(
            BiliEndpoints.seeYouLater,
            mapOf(
                "pn" to request.page,
                "ps" to PAGE_SIZE,
                "viewed" to viewed.toInt(),
                "key" to keyword,
                "asc" to asc,
                "need_split" to true,
                "web_location" to 333.881,
            ),
            wbi = true,
        )
        val items = BrowseParsers.objects(data, "list").map { laterItem(it) }
        val count = data.textAt("count").toLongOrNull()
        val loaded = (request.page - 1).toLong() * PAGE_SIZE + items.size
        val hasMore = items.isNotEmpty() && count != null && loaded < count
        return BrowsePage(items, hasMore = hasMore, advancePage = items.isNotEmpty(), totalResults = count?.toInt())
    }

    private suspend fun loadHistory(request: BrowseRequest): BrowsePage {
        val keyword = request.parameters["keyword"].orEmpty()
        if (keyword.isNotEmpty()) {
            val data = repository.api.get(
                BiliEndpoints.searchHistory,
                mapOf("keyword" to keyword, "pn" to request.page, "business" to "all"),
            )
            val items = BrowseParsers.objects(data, "list").map { historyItem(it) }
            return BrowsePage(items, hasMore = items.isNotEmpty(), advancePage = items.isNotEmpty())
        }
        val type = firstText(request.parameters["type"].orEmpty(), "all")
        val max = request.cursor["max"]?.toLongOrNull() ?: request.cursor["oid"]?.toLongOrNull() ?: 0L
        val viewAt = request.cursor["view_at"]?.toLongOrNull() ?: request.cursor["viewAt"]?.toLongOrNull() ?: 0L
        val data = repository.history(max = max, viewAt = viewAt, type = type, pageSize = PAGE_SIZE)
        val raw = BrowseParsers.objects(data, "list")
        val items = raw.map { historyItem(it) }
        val last = raw.lastOrNull()
        // Flutter HistoryController advances from the last item, never from a cached or fabricated page.
        val cursor = if (last == null) emptyMap() else mapOf(
            "max" to last.obj("history").str("oid"),
            "view_at" to last.str("view_at"),
        )
        val hasMore = items.isNotEmpty() && cursor.isNotEmpty() && cursor != request.cursor
        return BrowsePage(items, cursor = cursor, hasMore = hasMore, advancePage = items.isNotEmpty())
    }

    private suspend fun createFolder(action: BrowseAction): BrowseActionResult {
        val title = action.values["title"] ?: action.arguments["title"] ?: ""
        require(title.isNotBlank()) { "名称不能为空" }
        val intro = action.values["intro"] ?: action.arguments["intro"] ?: ""
        repository.addFavoriteFolder(title, intro)
        return BrowseActionResult("创建成功")
    }

    private suspend fun deleteFolder(action: BrowseAction): BrowseActionResult {
        val item = action.item
        val raw = item?.raw
        val mediaId = positiveId(
            firstText(
                raw?.str("id").orEmpty(),
                item?.arguments?.get("mediaId").orEmpty(),
                item?.arguments?.get("id").orEmpty(),
                item?.id.orEmpty(),
                action.values["mediaId"].orEmpty(),
                action.values["id"].orEmpty(),
                action.arguments["mediaId"].orEmpty(),
                action.arguments["id"].orEmpty(),
            ),
            "收藏夹标识缺失",
        )
        repository.api.post(BiliEndpoints.deleteFolder, mapOf("media_ids" to mediaId.toString(), "platform" to "web"))
        return BrowseActionResult("删除成功")
    }

    private suspend fun removeFavorite(action: BrowseAction): BrowseActionResult {
        val mediaId = positiveId(
            firstText(
                action.arguments["mediaId"].orEmpty(),
                action.arguments["id"].orEmpty(),
                action.values["mediaId"].orEmpty(),
                action.values["folderId"].orEmpty(),
            ),
            "收藏夹标识缺失",
        )
        val item = requireNotNull(action.item) { "收藏内容标识缺失" }
        val raw = item.raw
        val resourceId = positiveId(
            firstText(raw.str("id"), raw.str("aid"), item.arguments["aid"].orEmpty(), item.id),
            "收藏内容标识缺失",
        )
        val resourceType = firstText(raw.str("type"), item.arguments["type"].orEmpty(), "2")
            .toIntOrNull()?.takeIf { it > 0 } ?: throw IllegalArgumentException("收藏内容类型无效")
        repository.api.post(
            BiliEndpoints.favVideo,
            mapOf(
                "resources" to "$resourceId:$resourceType",
                "add_media_ids" to "",
                "del_media_ids" to mediaId.toString(),
            ),
        )
        return BrowseActionResult("取消收藏")
    }

    private suspend fun removeLater(action: BrowseAction): BrowseActionResult {
        val item = requireNotNull(action.item) { "稍后再看标识缺失" }
        val raw = item.raw
        val aid = positiveId(
            firstText(raw.str("aid"), item.arguments["aid"].orEmpty(), action.values["aid"].orEmpty(), item.id),
            "稍后再看标识缺失",
        )
        repository.deleteWatchLater(listOf(aid))
        return BrowseActionResult("yeah！成功移除")
    }

    private suspend fun clearLater(action: BrowseAction): BrowseActionResult {
        val rawType = action.values["clean_type"] ?: action.arguments["clean_type"]
        val cleanType = rawType?.takeIf(String::isNotBlank)?.let {
            it.toIntOrNull()?.takeIf { value -> value in setOf(1, 2) }
                ?: throw IllegalArgumentException("清理类型无效")
        }
        repository.clearWatchLater(cleanType)
        return BrowseActionResult("已清空")
    }

    private suspend fun removeHistory(action: BrowseAction): BrowseActionResult {
        val item = requireNotNull(action.item) { "观看历史标识缺失" }
        val raw = item.raw
        val history = raw.obj("history")
        val composite = item.id
        val fallbackBusiness = if ('_' in composite) composite.substringBefore('_') else ""
        val fallbackOid = if ('_' in composite) composite.substringAfter('_') else composite
        val business = firstText(
            history.str("business"),
            raw.str("business"),
            item.arguments["business"].orEmpty(),
            action.values["business"].orEmpty(),
            fallbackBusiness,
        )
        val oid = firstText(
            history.str("oid"),
            raw.str("oid"),
            raw.str("kid"),
            item.arguments["oid"].orEmpty(),
            action.values["oid"].orEmpty(),
            fallbackOid,
        )
        require(business.isNotBlank()) { "观看历史业务缺失" }
        require(oid.isNotBlank()) { "观看历史标识缺失" }
        repository.api.post(BiliEndpoints.delHistory, mapOf("kid" to "${business}_${oid}", "jsonp" to "jsonp"))
        return BrowseActionResult("已删除")
    }

    private suspend fun clearHistory(): BrowseActionResult {
        repository.clearHistory()
        return BrowseActionResult("清空观看历史")
    }

    private fun folderHeader(info: JsonObject, subscription: Boolean = false): BrowseItem {
        val folder = BrowseParsers.folder(info, subscription)
        return folder.copy(
            kind = BrowseKind.Text,
            destination = null,
            arguments = emptyMap(),
            content = info.str("intro"),
            metadata = BrowseCardMetadata(
                ownerName = info.textAt("upper", "name"),
                ownerMid = info.textAt("upper", "mid").toLongOrNull(),
            ),
        )
    }

    private fun favoriteMedia(entry: JsonObject): BrowseItem {
        val parsed = BrowseParsers.video(entry)
        val bvid = firstText(entry.str("bvid"), entry.str("bv_id"), parsed.arguments["bvid"].orEmpty())
        val aid = firstText(entry.str("aid"), entry.str("id"), parsed.arguments["aid"].orEmpty())
        val cid = firstText(entry.textAt("ugc", "first_cid"), entry.str("cid"), parsed.arguments["cid"].orEmpty())
        val stats = entry.obj("cnt_info")
        val views = firstText(stats.str("play"), stats.str("view"), parsed.metadata.views?.toString().orEmpty()).toLongOrNull()
        val danmaku = firstText(stats.str("danmaku"), parsed.metadata.danmaku?.toString().orEmpty()).toLongOrNull()
        val ogv = entry.obj("ogv")
        val type = entry.number("type")
        val args = buildMap {
            put("bvid", bvid)
            put("aid", aid)
            put("cid", cid)
            if (type == 24L) {
                ogv.str("season_id").takeIf(String::isNotBlank)?.let { put("seasonId", it) }
                firstText(entry.str("id"), aid).takeIf(String::isNotBlank)?.let {
                    put("epId", it)
                    put("epid", it)
                }
            }
        }
        val attr = entry.str("attr").toIntOrNull()
        val upperMid = entry.textAt("upper", "mid")
        val invalid = attr == 1 || attr == 9
        val destination = when {
            invalid && upperMid.isNotBlank() -> "member"
            type == 24L || bvid.isNotBlank() || aid.isNotBlank() -> "video"
            else -> parsed.destination
        }
        val finalArgs = if (invalid && upperMid.isNotBlank()) mapOf("mid" to upperMid) else args
        return parsed.copy(
            id = firstText(bvid, aid, parsed.id),
            destination = destination,
            arguments = finalArgs,
            metadata = parsed.metadata.copy(
                views = views ?: parsed.metadata.views,
                danmaku = danmaku ?: parsed.metadata.danmaku,
                pubdate = entry.str("fav_time").toLongOrNull() ?: parsed.metadata.pubdate,
                badge = firstText(parsed.metadata.badge, ogv.str("type_name")),
            ),
        )
    }

    private fun subscriptionMedia(entry: JsonObject): BrowseItem {
        val parsed = BrowseParsers.video(entry)
        val bvid = firstText(entry.str("bvid"), parsed.arguments["bvid"].orEmpty())
        val aid = firstText(entry.str("aid"), entry.str("id"), parsed.arguments["aid"].orEmpty())
        val stats = entry.obj("cnt_info")
        val views = firstText(stats.str("play"), parsed.metadata.views?.toString().orEmpty()).toLongOrNull()
        val danmaku = firstText(stats.str("danmaku"), parsed.metadata.danmaku?.toString().orEmpty()).toLongOrNull()
        return parsed.copy(
            id = firstText(bvid, aid, parsed.id),
            destination = if (bvid.isNotBlank() || aid.isNotBlank()) "video" else parsed.destination,
            arguments = mapOf("bvid" to bvid, "aid" to aid, "cid" to entry.str("cid")),
            metadata = parsed.metadata.copy(
                views = views ?: parsed.metadata.views,
                danmaku = danmaku ?: parsed.metadata.danmaku,
                pubdate = entry.str("pubtime").toLongOrNull() ?: parsed.metadata.pubdate,
            ),
        )
    }

    private fun laterItem(entry: JsonObject): BrowseItem {
        val parsed = BrowseParsers.video(entry)
        val aid = firstText(entry.str("aid"), parsed.arguments["aid"].orEmpty())
        val bvid = firstText(entry.str("bvid"), parsed.arguments["bvid"].orEmpty())
        val bangumi = entry.obj("bangumi")
        val seasonTitle = bangumi.obj("season").str("title")
        val subtitle = if (bangumi.isNotEmpty() && seasonTitle.isNotBlank()) entry.str("title").replaceFirst("${seasonTitle} ", "")
            else ""
        val isPugv = entry.flag("is_pugv") == true
        val isPgc = entry.flag("is_pgc") == true
        val args = buildMap {
            putAll(parsed.arguments)
            put("viewLater", "true")
            if (isPugv && aid.isNotBlank()) {
                put("videoType", "pugv")
                put("seasonId", aid)
            }
            if (isPgc) {
                val epId = firstText(bangumi.str("ep_id"), bangumi.str("episode_id"), parsed.arguments["epid"].orEmpty())
                if (epId.isNotBlank()) {
                    put("epId", epId)
                    put("epid", epId)
                } else {
                    browseUrlDestination(entry.str("redirect_url"))?.let { (route, redirectArgs) ->
                        if (route == "video") putAll(redirectArgs)
                    }
                }
            }
        }
        val metadata = parsed.metadata.copy(
            badge = firstText(parsed.metadata.badge, if (isPugv) "课堂" else ""),
            progressSeconds = entry.str("progress").toDoubleOrNull() ?: parsed.metadata.progressSeconds,
            pubdate = entry.str("pubdate").toLongOrNull() ?: parsed.metadata.pubdate,
        )
        val destination = if (isPugv || isPgc || bvid.isNotBlank() || aid.isNotBlank()) "video" else parsed.destination
        return parsed.copy(
            id = firstText(bvid, aid, parsed.id),
            subtitle = subtitle,
            destination = destination,
            arguments = args,
            metadata = metadata,
        )
    }

    private fun historyItem(entry: JsonObject): BrowseItem {
        val history = entry.obj("history")
        val business = firstText(history.str("business"), entry.str("business"))
        val oid = firstText(history.str("oid"), entry.str("kid"), entry.str("oid"))
        val kid = entry.str("kid")
        val bvid = firstText(history.str("bvid"), entry.str("bvid"))
        val cid = history.str("cid").takeIf { it != "0" }.orEmpty()
        val page = history.str("page")
        val epid = firstText(history.str("epid"), entry.str("epid"))
        val uri = entry.str("uri")
        val covers = (entry["covers"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }.orEmpty()
        val cover = secureImage(firstText(entry.str("cover"), covers.firstOrNull().orEmpty()))
        val progress = entry.str("progress").toLongOrNull()
        val target: Pair<String, Map<String, String>>? = when {
            business.contains("article") -> {
                val id = firstText(if (business == "article-list") history.str("cid") else oid, oid)
                if (id.isNotBlank()) "article" to mapOf("id" to id) else null
            }
            business == "live" -> if (entry.number("live_status") == 1L && oid.isNotBlank()) {
                "live" to mapOf("roomId" to oid)
            } else null
            business == "pgc" -> if (epid.isNotBlank()) "video" to mapOf("epid" to epid, "epId" to epid) else null
            business == "cheese" -> {
                val args = buildMap {
                    put("videoType", "pugv")
                    if (oid.isNotBlank()) put("aid", oid)
                    browseUrlDestination(uri)?.let { (route, redirectArgs) ->
                        if (route == "video") putAll(redirectArgs)
                    }
                }
                "video" to args
            }
            else -> {
                val args = buildMap {
                    if (bvid.isNotBlank()) put("bvid", bvid)
                    if (oid.isNotBlank()) put("aid", oid)
                    if (cid.isNotBlank()) put("cid", cid)
                    if (page.isNotBlank() && page != "0") put("p", page)
                    if (progress != null) {
                        put("startMs", (if (progress == -1L) 0L else progress.coerceAtLeast(0) * 1000).toString())
                    }
                }
                if (bvid.isNotBlank() || oid.isNotBlank()) "video" to args else null
            }
        }
        val args = buildMap {
            target?.second?.let { putAll(it) }
            if (business.isNotBlank()) put("business", business)
            if (oid.isNotBlank()) put("oid", oid)
            if (kid.isNotBlank()) put("kid", kid)
        }
        val kind = when {
            business.contains("article") -> BrowseKind.Article
            business == "live" -> BrowseKind.Live
            else -> BrowseKind.Video
        }
        val badge = if (entry.number("is_fav") == 1L) "已收藏" else entry.str("badge")
        val subtitle = listOf(entry.str("show_title"), entry.str("author_name"), entry.str("badge"))
            .filter(String::isNotBlank).joinToString(" · ")
        val id = firstText(
            if (business.isNotBlank() && oid.isNotBlank()) "${business}_${oid}" else "",
            kid,
            oid,
            uri,
            entry.str("title"),
        )
        return BrowseItem(
            id = id,
            title = plainText(firstText(entry.str("title"), entry.str("show_title"), "观看记录")),
            subtitle = subtitle,
            cover = cover,
            kind = kind,
            destination = target?.first,
            arguments = args,
            raw = entry,
            metadata = BrowseCardMetadata(
                durationSeconds = entry.str("duration").toLongOrNull() ?: 0L,
                ownerName = entry.str("author_name"),
                ownerMid = entry.str("author_mid").toLongOrNull(),
                badge = badge,
                progressSeconds = entry.str("progress").toDoubleOrNull(),
                watchedText = when {
                    progress == -1L -> "已看完"
                    entry.str("badge").isNotBlank() -> entry.str("badge")
                    else -> ""
                },
            ),
        )
    }

    private companion object {
        const val PAGE_SIZE = 20
        val FAVORITE_ORDERS = setOf("mtime", "view", "pubtime")
        val LATER_VIEWED = setOf("0", "1", "2")
    }
}

private fun positiveId(value: String, message: String): Long =
    value.trim().toLongOrNull()?.takeIf { it > 0 } ?: throw IllegalArgumentException(message)

private fun booleanFlag(value: String): Boolean = when (value.trim().lowercase()) {
    "true", "1" -> true
    "false", "0", "" -> false
    else -> throw IllegalArgumentException("排序方向无效")
}
