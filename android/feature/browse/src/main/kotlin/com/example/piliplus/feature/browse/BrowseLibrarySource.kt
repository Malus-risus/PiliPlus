package com.example.piliplus.feature.browse

import com.example.piliplus.core.network.ApiException
import com.example.piliplus.core.network.AppSigner
import com.example.piliplus.core.network.BiliEndpoints
import com.example.piliplus.core.network.BiliRepository
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * Library routes backed by the same Bilibili endpoints and pagination rules as Flutter.
 * Hosts compose this source with the existing browse source; capabilities only list implemented actions.
 */
internal class BrowseLibrarySource(
    private val repository: BiliRepository,
    private val clockSeconds: () -> Long = { System.currentTimeMillis() / 1000 },
) {
    private val reader = BrowseHttpReader(repository.api, clockSeconds)
    val routes: Set<String> = setOf(
        "favorite", "favoriteFolder", "subscription", "subscriptionDetail", "later", "history",
    )
    val capabilities: Set<String> = setOf(
        "createFolder", "toggleFolderFavorite", "cleanFolder", "deleteFolder", "removeFavorite",
        "removeLater", "clearLater", "removeHistory", "clearHistory",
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
            "toggleFolderFavorite", "cleanFolder", "deleteFolder" -> performFolderAction(action)
            "removeFavorite" -> removeFavorite(action)
            "removeLater" -> removeLater(action)
            "clearLater" -> clearLater(action)
            "removeHistory" -> removeHistory(action)
            "clearHistory" -> clearHistory()
            else -> throw UnsupportedOperationException("此操作尚未迁移")
        }
    }

    private suspend fun getFavorites(path: String, fields: Map<String, Any>): JsonObject {
        val envelope = reader.get(path, parameters = { _, _ -> fields },
            headers = { account, url -> BiliBrowseDataSource.headers(browseAccountMetadata(account, url)) })
        BiliBrowseDataSource.checkCode(envelope)
        return envelope["data"] as? JsonObject ?: throw ApiException(-32700, "收藏响应格式错误", envelope)
    }

    private suspend fun postFavorite(mid: Long, path: String, fields: Map<String, Any?>) {
        val envelope = reader.post(path, parameters = { bound, url ->
            val account = browseAccountMetadata(bound, url)
            val csrf = bound.csrfFor(url)
            require(account.loggedIn && account.mid == mid && !csrf.isNullOrBlank()) { "账号未登录" }
            val form = fields + ("csrf" to csrf)
            if (path == BiliEndpoints.sortFav || path == BiliEndpoints.sortFavFolder) AppSigner.sign(form, clockSeconds()) else form
        }, headers = { account, url -> BiliBrowseDataSource.headers(browseAccountMetadata(account, url)) })
        BiliBrowseDataSource.checkCode(envelope)
    }

    suspend fun sortFolder(mid: Long, folder: Long, moves: String) {
        require(folder > 0 && moves.isNotBlank()) { "排序信息无效" }
        postFavorite(mid, BiliEndpoints.sortFav, mapOf("media_id" to folder, "sort" to moves))
    }

    suspend fun sortFolders(mid: Long, folders: List<BrowseItem>) {
        val ids = folders.map { positiveId(it.id, "收藏夹标识缺失") }
        require(ids.isNotEmpty() && ids.distinct().size == ids.size) { "排序信息无效" }
        postFavorite(mid, BiliEndpoints.sortFavFolder, mapOf("sort" to ids.joinToString(",")))
    }

    suspend fun destinations(mid: Long): List<BrowseItem> {
        require(mid > 0) { "账号未登录" }
        val data = getFavorites(BiliEndpoints.favFolder, mapOf("up_mid" to mid))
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
            val fields = buildMap<String, Any?> {
                if (favorites) put("src_media_id", folder)
                put("tar_media_id", target)
                if (copy) put("mid", mid)
                put("resources", resources.joinToString(","))
                put("platform", "web")
            }
            if (favorites) postFavorite(mid, endpoint, fields) else repository.api.post(endpoint, fields)
        } else when {
            history -> repository.api.post(BiliEndpoints.delHistory,
                mapOf("kid" to resources.joinToString(","), "jsonp" to "jsonp"))
            favorites -> postFavorite(requireNotNull(mid) { "账号未登录" }, BiliEndpoints.favVideo,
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
        val reverse = request.filters["pageDesc"] == "true"
        val page = if (!reverse) request.page else request.cursor["previousPage"]?.toIntOrNull()
            ?: ((request.filters["count"]?.toIntOrNull()?.coerceAtLeast(1) ?: 1) - 1) / PAGE_SIZE + 1
        require(page > 0) { "页码无效" }
        val data = getFavorites(BiliEndpoints.favResourceList, mapOf(
            "media_id" to mediaId, "pn" to page, "ps" to PAGE_SIZE, "keyword" to keyword,
            "order" to order, "type" to type, "tid" to 0, "platform" to "web",
        ))
        val info = data.obj("info").takeIf { it.isNotEmpty() }
        val rows = BrowseParsers.objects(data, "medias")
        val items = (if (reverse) rows.asReversed() else rows).map { favoriteMedia(it) }
        val total = info?.textAt("media_count")?.toLongOrNull() ?: data.textAt("count").toLongOrNull()
        val declared = data.flag("has_more")
        val loaded = (request.page - 1).toLong() * PAGE_SIZE + items.size
        val hasMore = items.isNotEmpty() && when {
            reverse -> page > 1
            total != null && loaded >= total -> false
            declared != null -> declared
            else -> items.size >= PAGE_SIZE
        }
        return BrowsePage(
            items = items,
            cursor = if (reverse && hasMore) mapOf("previousPage" to (page - 1).toString()) else emptyMap(),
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
            return BrowsePage(items, hasMore = items.isNotEmpty(), advancePage = items.isNotEmpty(), retainDuplicates = true)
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

    private suspend fun performFolderAction(action: BrowseAction): BrowseActionResult {
        require(action.route == "favoriteFolder") { "请在收藏夹详情页操作" }
        val mid = action.currentMid
        require(mid != null && mid > 0) { "账号未登录" }
        val header = requireNotNull(action.item) { "收藏夹信息缺失" }
        val info = header.raw
        val id = positiveId(info.str("id"), "收藏夹标识缺失")
        val routeIds = listOfNotNull(action.arguments["mediaId"], action.arguments["id"], action.arguments["media_id"])
        require(header.kind == BrowseKind.Text && header.id.toLongOrNull() == id &&
            routeIds.isNotEmpty() && routeIds.all { it.toLongOrNull() == id }) { "收藏夹信息不匹配" }
        val owner = positiveId(info.str("mid"), "收藏夹创建者信息缺失")

        if (action.name == "toggleFolderFavorite") {
            require(owner != mid) { "不能收藏自己的收藏夹" }
            val isFavorite = info.number("fav_state") == 1L
            val path = if (isFavorite) BiliEndpoints.unfavFavFolder else BiliEndpoints.favFavFolder
            postFavorite(mid, path, mapOf("media_id" to id))
            return BrowseActionResult(if (isFavorite) "取消收藏成功" else "收藏成功", refresh = false)
        }
        require(owner == mid) { "只能操作自己的收藏夹" }
        if (action.name == "cleanFolder") {
            postFavorite(mid, BiliEndpoints.cleanFav, mapOf("media_id" to id, "platform" to "web"))
            return BrowseActionResult("清除成功", refresh = true)
        }
        require(action.name == "deleteFolder")
        val attr = info.number("attr")
        require(attr > 0 && (attr and 2L) != 0L) { "不能删除默认收藏夹" }
        postFavorite(mid, BiliEndpoints.deleteFolder, mapOf("media_ids" to id, "platform" to "web"))
        return BrowseActionResult("删除成功", refresh = false,
            navigation = "back" to mapOf("deletedFolderId" to id.toString()))
    }

    private suspend fun removeFavorite(action: BrowseAction): BrowseActionResult {
        require(action.route == "favoriteFolder") { "请在收藏夹详情页操作" }
        val mediaId = positiveId(
            firstText(
                action.arguments["mediaId"].orEmpty(),
                action.arguments["id"].orEmpty(),
                action.arguments["media_id"].orEmpty(),
            ),
            "收藏夹标识缺失",
        )
        val item = requireNotNull(action.item) { "收藏内容标识缺失" }
        editSelection("favoriteFolder", listOf(item), action.currentMid, mediaId)
        return BrowseActionResult("取消收藏", refresh = false)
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
        editSelection("history", listOf(item), null, null)
        return BrowseActionResult("已删除")
    }

    private suspend fun clearHistory(): BrowseActionResult {
        repository.clearHistory()
        return BrowseActionResult("清空观看历史")
    }

    private fun folderHeader(info: JsonObject, subscription: Boolean = false): BrowseItem {
        val folder = BrowseParsers.folder(info, subscription)
        return folder.copy(
            title = if (subscription) folder.title else info.str("title"),
            cover = if (subscription) folder.cover else secureImage(info.str("cover")),
            // FavFolderInfo.fromJson defaults attr to zero only after loading the folder.
            raw = if (!subscription && (info["attr"] == null || info["attr"] == JsonNull))
                JsonObject(info + ("attr" to JsonPrimitive(0))) else info,
            kind = BrowseKind.Text,
            destination = null,
            arguments = emptyMap(),
            content = info.str("intro"),
            subtitle = if (subscription) folder.subtitle else favoriteFolderSubtitle(info),
            metadata = BrowseCardMetadata(
                ownerName = info.textAt("upper", "name"),
                ownerMid = if (subscription) info.textAt("upper", "mid").toLongOrNull() else info.str("mid").toLongOrNull(),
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
            invalid -> "member"
            type == 12L -> "audio"
            type == 24L || bvid.isNotBlank() || aid.isNotBlank() -> "video"
            else -> parsed.destination
        }
        val finalArgs = when {
            invalid -> mapOf("mid" to upperMid)
            type == 12L -> mapOf("oid" to entry.str("id"), "itemType" to "3")
            else -> args
        }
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

internal fun favoriteFolderSubtitle(info: JsonObject): String =
    "共${info.number("media_count")}条视频 · ${if (isPublicFavoriteFolder(info.number("attr").toInt())) "公开" else "私密"}"

private fun positiveId(value: String, message: String): Long =
    value.trim().toLongOrNull()?.takeIf { it > 0 } ?: throw IllegalArgumentException(message)

private fun booleanFlag(value: String): Boolean = when (value.trim().lowercase()) {
    "true", "1" -> true
    "false", "0", "" -> false
    else -> throw IllegalArgumentException("排序方向无效")
}
