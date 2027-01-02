package com.example.piliplus.feature.browse

import com.example.piliplus.core.data.AppPreferences
import com.example.piliplus.core.network.ApiException
import com.example.piliplus.core.network.BiliEndpoints
import com.example.piliplus.core.network.BiliHttp
import com.example.piliplus.core.network.BiliRepository
import com.example.piliplus.core.network.NetworkSession
import com.example.piliplus.core.network.int
import com.example.piliplus.core.network.resolveEpisode
import java.util.Base64
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.longOrNull

/**
 * Home, Rank/Zone, search and popular readers use the Flutter request conventions.
 * Requests reuse the host's role-bound session and WBI/app signers.
 */
class BiliBrowseDataSource(
    private val repository: BiliRepository,
    private val preferenceProvider: () -> BrowsePreferences = { BrowsePreferences() },
    clockSeconds: () -> Long = { System.currentTimeMillis() / 1000 },
    replyGrpc: com.example.piliplus.core.data.ReplyGrpc? = null,
    replyContext: android.content.Context? = null,
    private val replyPreferences: () -> AppPreferences = { AppPreferences() },
    private val inbox: com.example.piliplus.core.data.ShareGrpc? = null,
    blacklistSettings: com.example.piliplus.core.data.SettingsRepository? = null,
    isCurrentMain: () -> Boolean = { true },
    historyRepository: BiliRepository = repository,
    private val dynamicFilters: DynamicFeedFilters? = null,
    dynamicDetailOwner: String? = null,
    private val dynamicLists: com.example.piliplus.core.data.DynamicListGrpc? = null,
) : BrowseDataSource {
    private val reader = BrowseHttpReader(repository.api, clockSeconds)
    internal val replyApi get() = repository.api
    private val dynamicSource = BrowseDynamicSource(repository, dynamicFilters, reader, dynamicDetailOwner)
    private val memberSource = BrowseMemberSource(repository, blacklistSettings, isCurrentMain)
    private val librarySource = BrowseLibrarySource(repository, clockSeconds)
    private val historySource = if (historyRepository === repository) librarySource else BrowseLibrarySource(historyRepository, clockSeconds)
    private val messageSource = BrowseMessageSource(repository, replyPreferences, replyGrpc, replyContext?.applicationContext)
    private var seriesList: List<JsonObject>? = null
    private var selectedNumber: Long? = null
    override suspend fun feedUnread(): Map<String, Long> = inbox?.feedUnread().orEmpty()
    override suspend fun dynamicList(id: String, reposts: Boolean, page: Int, uidOffset: Long?, offset: String?) =
        checkNotNull(dynamicLists).load(id, reposts, page, uidOffset, offset)
    override val preferences: BrowsePreferences get() = preferenceProvider()
    override val replySettings: AppPreferences get() = replyPreferences()
    override val dynamicSettings: AppPreferences get() = dynamicFilters?.settings ?: replySettings
    override fun initialReplySort(detail: Boolean): Int {
        val prefs = replyPreferences()
        return if (detail) prefs.defaultThreadSort else prefs.defaultReplySort
    }
    override val capabilities: Set<String> = setOf("addLater") +
        dynamicSource.capabilities + memberSource.capabilities +
        librarySource.capabilities + messageSource.capabilities

    /** PageUtils.viewPgc / VideoCardV.pushDetail resolve the actual episode/CID before navigation. */
    override suspend fun resolveDestination(item: BrowseItem, currentMid: Long?): Pair<String, Map<String, String>>? {
        item.chatShare?.let { return resolveChatShare(it) }
        if (item.kind == BrowseKind.Dynamic) return resolveDynamic(item)
        if (item.destination != "video") return super.resolveDestination(item, currentMid)
        return resolveVideoDestination(item)
    }

    private suspend fun resolveDynamic(item: BrowseItem): Pair<String, Map<String, String>>? {
        // Both “查看更多” and the comment button bypass media playback. Only the latter scrolls.
        val forceDetail = "viewComment" in item.arguments
        val module = item.raw.obj("modules").obj("module_dynamic")
        val type = item.raw.str("type")
        if (!forceDetail) {
            val media = item.raw.dynamicMedia()
            when (type) {
                "DYNAMIC_TYPE_AV", "DYNAMIC_TYPE_UGC_SEASON" -> {
                    media ?: return null
                    val season = type == "DYNAMIC_TYPE_UGC_SEASON"
                    val video = if (season) {
                        val aid = media.number("aid").takeIf { it > 0 } ?: return null
                        mapOf("aid" to aid.toString(), "bvid" to browseAvToBv(aid))
                    } else {
                        val bvid = media.str("bvid").takeIf(String::isNotBlank) ?: return null
                        if (media.number("type") == 2L) {
                            dynamicEpisode(media.str("jump_url"), bvid)?.let {
                                return resolveVideoDestination(item.copy(arguments = it))
                            }
                        }
                        mapOf("bvid" to bvid)
                    }
                    return resolveVideoDestination(item.copy(arguments = video, title = media.str("title"),
                        cover = secureImage(media.str("cover"))))
                }
                "DYNAMIC_TYPE_PGC" -> throw UnsupportedOperationException("暂未支持的类型，请联系开发者")
                "DYNAMIC_TYPE_PGC_UNION", "DYNAMIC_TYPE_COURSES_SEASON" -> {
                    val course = type == "DYNAMIC_TYPE_COURSES_SEASON"
                    val id = media?.number(if (course) "id" else "epid")?.takeIf { it > 0 } ?: return null
                    val target = if (course) mapOf("seasonId" to id.toString(), "videoType" to "pugv")
                        else mapOf("epId" to id.toString())
                    return resolveVideoDestination(item.copy(arguments = target))
                }
                "DYNAMIC_TYPE_LIVE", "DYNAMIC_TYPE_LIVE_RCMD", "DYNAMIC_TYPE_SUBSCRIPTION_NEW" -> {
                    val id = media?.number(if (type == "DYNAMIC_TYPE_LIVE") "id" else "room_id")?.takeIf { it > 0 }
                        ?: return null
                    return "liveRoom" to mapOf("roomId" to id.toString())
                }
                "DYNAMIC_TYPE_MEDIALIST" -> {
                    val list = module.obj("major").obj("medialist")
                    val url = secureImage(list.str("jump_url"))
                    if ("medialist/detail/ml" in url) {
                        val id = list.number("id").takeIf { it > 0 } ?: return null
                        return "favoriteFolder" to mapOf("mediaId" to id.toString(), "heroTag" to list.str("cover"))
                    }
                    val (route, args) = browseUrlDestination(url) ?: return null
                    return if (route == "webview") route to args + ("inApp" to "true") else route to args
                }
            }
        }
        require(item.id.isNotBlank()) { "动态标识缺失" }
        val args = buildMap {
            put("id", item.id)
            if (item.arguments["viewComment"] == "true") put("viewComment", "true")
        }
        if (item.raw.obj("basic").number("comment_type") == 12L ||
            !forceDetail && type == "DYNAMIC_TYPE_ARTICLE") {
            return "article" to args + ("type" to "opus")
        }
        val body = module["desc"] as? JsonObject ?: module.obj("major").obj("opus").obj("summary")
        val folded = body.list("rich_text_nodes").any {
            when (it.str("type")) {
                "RICH_TEXT_NODE_TYPE_WEB" -> it.str("jump_url").isEmpty()
                "RICH_TEXT_NODE_TYPE_TEXT" -> it.str("orig_text") == "网页链接"
                else -> false
            }
        }
        return if (folded) resolveDynamicId(item.id, byRid = false) else dynamicSource.detailDestination(args, item.raw)
    }

    private suspend fun dynamicEpisode(jump: String, bvid: String): Map<String, String>? {
        episodeArgs(jump)?.let { return it }
        val redirect = try {
            repository.video(bvid).str("redirect_url")
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            ""
        }
        return episodeArgs(redirect) ?: reader.anonymousRedirect(secureImage(jump))?.let(::episodeArgs)
    }

    private suspend fun resolveDynamicId(id: String, byRid: Boolean): Pair<String, Map<String, String>> {
        val data = repository.dynamicDetail(id, byRid = byRid)
        val detail = data["item"] as? JsonObject
            ?: throw ApiException(-32700, "浏览响应 item 格式错误", data)
        if (detail.obj("basic").number("comment_type") == 12L) {
            // An album rid is not an opus id.
            require(!byRid) { "动态标识缺失" }
            return "article" to mapOf("id" to id, "type" to "opus")
        }
        return dynamicSource.detailDestination(mapOf((if (byRid) "rid" else "id") to id), detail)
    }

    private suspend fun resolveChatShare(card: ChatShareContent): Pair<String, Map<String, String>>? = when (card.source) {
        2, 11 -> resolveDynamicId(requireNotNull(card.id) { "动态标识缺失" }, byRid = card.source == 2)
        5 -> {
            val aid = card.id?.toLongOrNull()?.takeIf { it > 0 }
            require(aid != null || card.bvid != null) { "null" }
            val args = buildMap {
                aid?.let { put("aid", it.toString()) }
                card.bvid?.let { put("bvid", it) }
            }
            resolveVideoDestination(BrowseItem(card.id.orEmpty(), card.title, cover = card.thumb, arguments = args),
                chatVideo = true)
        }
        6 -> "article" to mapOf("id" to requireNotNull(card.id) { "专栏标识缺失" }, "type" to "read")
        16 -> {
            // The Flutter sender writes epId.toString(), while viewPgc takes int?. Accept either wire form.
            val epId = requireNotNull(card.id?.toLongOrNull()?.takeIf { it > 0 }) { "剧集编号缺失" }
            resolveVideoDestination(BrowseItem(epId.toString(), card.title, arguments = mapOf("epId" to epId.toString())))
        }
        else -> throw UnsupportedOperationException("unsupported source type: ${card.sourceText}")
    }

    private suspend fun resolveVideoDestination(
        item: BrowseItem, chatVideo: Boolean = false,
    ): Pair<String, Map<String, String>>? {
        val args = item.arguments
        val seasonId = args["seasonId"]?.toLongOrNull()?.takeIf { it > 0 }
        val epId = (args["epId"] ?: args["epid"])?.toLongOrNull()?.takeIf { it > 0 }
        if (seasonId != null || epId != null) {
            val pugv = args["videoType"] == "pugv" || args["isPgc"] == "false"
            val data = requireNotNull(readData(if (pugv) BiliEndpoints.pugvInfo else BiliEndpoints.pgcInfo,
                mapOf("season_id" to seasonId, "ep_id" to epId), field = if (pugv) "data" else "result"))
            return "video" to data.resolveEpisode(args)
        }
        val aid = args["aid"]?.toLongOrNull()?.takeIf { it > 0 }
        val bvid = args["bvid"]?.takeIf(String::isNotEmpty) ?: aid?.let(::browseAvToBv)
        if (aid == null && bvid == null) return null
        val watchLater = args["viewLater"] == "true" || args["sourceType"] == "watchLater"
        val resolved = args.toMutableMap().apply {
            bvid?.let { put("bvid", it) }
            put("cover", item.cover)
            if (!chatVideo) put("title", item.title)
            put("isVertical", item.metadata.isVertical.toString())
            if (watchLater) putVideoDimension(item.raw.obj("dimension"))
        }
        if (args["cid"]?.toLongOrNull()?.takeIf { it > 0 } == null) {
            val byBvid = chatVideo || item.kind == BrowseKind.Dynamic
            val envelope = reader.get(BiliEndpoints.ab2c,
                parameters = { _, _ -> mapOf("aid" to aid.takeUnless { byBvid }, "bvid" to bvid) },
                headers = { bound, url -> headers(browseAccountMetadata(bound, url)) })
            val history = item.raw["history"] is JsonObject && !watchLater && !chatVideo
            if ((byBvid || history || watchLater) && envelope.int("code") != 0) {
                throw ApiException(envelope.int("code"), "ab2c error: ${envelope.str("message")}", envelope)
            }
            checkCode(envelope)
            val list = envelope["data"]
            if (list == null || list == JsonNull) return null
            val pages = list as? JsonArray ?: return null
            val index = if (history) (resolved.remove("p")?.toIntOrNull() ?: 1) - 1 else 0
            val page = (pages.getOrNull(index) ?: pages.firstOrNull()) as? JsonObject ?: return null
            val cid = optionalNumber(page, "cid")?.takeIf { it > 0 } ?: return null
            resolved["cid"] = cid.toString()
            if (byBvid || history) resolved.putVideoDimension(page.obj("dimension"))
        }
        return "video" to resolved.toMap()
    }

    private fun MutableMap<String, String>.putVideoDimension(dimension: JsonObject) {
        val width = dimension.number("width")
        val height = dimension.number("height")
        if (width <= 0 || height <= 0) return
        val rotated = dimension.number("rotate") == 1L
        val displayWidth = if (rotated) height else width
        val displayHeight = if (rotated) width else height
        put("dimensionWidth", displayWidth.toString())
        put("dimensionHeight", displayHeight.toString())
        put("isVertical", (displayHeight > displayWidth).toString())
    }

    override suspend fun perform(action: BrowseAction): BrowseActionResult {
        when (action.name) {
            in dynamicSource.capabilities -> return dynamicSource.perform(action)
            in memberSource.capabilities -> return memberSource.perform(action)
            in librarySource.capabilities -> return (if (action.route == "history") historySource else librarySource).perform(action)
            in messageSource.capabilities -> return messageSource.perform(action)
        }
        if (action.name != "addLater") return super.perform(action)
        val item = requireNotNull(action.item) { "视频标识缺失" }
        val aid = item.arguments["aid"]?.takeIf(String::isNotEmpty)
        val bvid = item.arguments["bvid"]?.takeIf(String::isNotEmpty)
        require(aid != null || bvid != null) { "视频标识缺失" }
        val envelope = reader.post(BiliEndpoints.toViewLater,
            parameters = { bound, url -> mapOf("aid" to aid, "bvid" to bvid, "csrf" to bound.csrfFor(url).orEmpty()) },
            headers = { bound, url -> headers(browseAccountMetadata(bound, url)) })
        checkCode(envelope)
        return BrowseActionResult("yeah！稍后再看", refresh = false)
    }

    override suspend fun load(request: BrowseRequest): BrowsePage {
        require(request.page > 0)
        return when (val route = BrowseRoutes.normalize(request.route)) {
            "home" -> loadRecommend(request)
            "hot" -> {
                val data = requireNotNull(readData(BiliEndpoints.hotList,
                    mapOf("pn" to request.page, "ps" to 20)))
                val items = BrowseParsers.hotVideos(data, preferences)
                // CommonListController ends on an empty response, not on a short page.
                BrowsePage(items, hasMore = items.isNotEmpty(), retainDuplicates = true,
                    advancePage = items.isNotEmpty())
            }
            "rank", "zone" -> loadRank(request)
            "liveHome" -> loadLive(request)
            "pgc", "bangumi", "cinema" -> loadPgc(request)
            "popularWeekly" -> loadWeekly(request.parameters)
            "popularPrecious" -> popularPrecious(request.page)
            "searchTrending" -> {
                val full = request.parameters["limit"] != "10"
                val data = requireNotNull(readData(BiliEndpoints.searchTrending, mapOf("limit" to if (full) 30 else 10)))
                searchKeywords(data, full)
            }
            "searchRecommend" -> searchKeywords(requireNotNull(readData(BiliEndpoints.searchRecommend, mapOf(
                "build" to 8430300, "channel" to "master", "version" to "8.43.0", "c_locale" to "zh_CN",
                "mobi_app" to "android", "platform" to "android", "s_locale" to "zh_CN", "from" to 2,
            ))), full = false)
            "searchSuggest" -> {
                val term = requireNotNull(request.parameters["term"])
                val data = requireNotNull(readData(BiliEndpoints.searchSuggest, mapOf(
                    "term" to term, "highlight" to 0, "spmid" to 333.1365, "web_location" to 333.1365,
                ), wbi = true))
                BrowsePage(BrowseParsers.objects(data.obj("result"), "tag").mapNotNull { entry ->
                    val word = entry.str("term").takeIf(String::isNotEmpty) ?: return@mapNotNull null
                    BrowseItem(word, entry.str("name", word), kind = BrowseKind.Text)
                })
            }
            "searchResult" -> {
                val query = searchQuery(request)
                val type = query.getValue("search_type").toString()
                val origin = "https://search.bilibili.com"
                val keyword = searchRefererKeyword(query.getValue("keyword").toString())
                val data = requireNotNull(readData(
                    if (type == "all") BiliEndpoints.searchAll else BiliEndpoints.searchByType, query,
                    wbi = true, extraHeaders = mapOf("User-Agent" to PC_USER_AGENT, "Origin" to origin,
                        "Referer" to "$origin/$type?keyword=$keyword"),
                ))
                searchResultPage(data, type, preferences.blackMids)
            }
            in dynamicSource.routes -> dynamicSource.load(route, request)
            in memberSource.routes -> memberSource.load(route, request)
            "history" -> historySource.load(route, request)
            in librarySource.routes -> librarySource.load(route, request)
            in messageSource.routes -> messageSource.load(route, request)
            else -> BrowseDataSource.Unavailable.load(request)
        }
    }

    override fun sectionIds(request: BrowseRequest): List<String> = when (BrowseRoutes.normalize(request.route)) {
        "pgc", "bangumi", "cinema" -> buildList {
            if (hasMainAccount(request)) add("pgcFollow")
            if (!isCinema(request) && preferences.showPgcTimeline) add("pgcTimeline")
        }
        "liveHome" -> if (hasLiveArea(request)) listOf("liveTop") else emptyList()
        "topic" -> listOf("topicTop")
        else -> emptyList()
    }

    override suspend fun loadSection(id: String, request: BrowseRequest): BrowseSection = when (id) {
        "topicTop" -> BrowseSection(id, items = listOfNotNull(dynamicSource.loadTopicTop(request)))
        "followeeVotes" -> {
            require(request.route == "vote" && (request.currentMid ?: 0L) > 0)
            val voteId = requireNotNull(request.arguments["id"]?.toLongOrNull()?.takeIf { it > 0 })
            val data = repository.api.get(BiliEndpoints.followeeVotes, mapOf("vote_id" to voteId))
            BrowseSection(id, items = BrowseParsers.objects(data, "votes").mapNotNull { entry ->
                val mid = entry.number("uid").takeIf { it > 0 } ?: return@mapNotNull null
                BrowseItem(mid.toString(), entry.str("name"), cover = replyImage(entry.str("face")).orEmpty(),
                    kind = BrowseKind.Member, raw = entry)
            })
        }
        "pgcFollow" -> {
            val mid = requireNotNull(request.currentMid) { "账号未登录" }
            require(mid > 0) { "账号未登录" }
            val data = requireNotNull(readData(BiliEndpoints.favPgc,
                mapOf("vmid" to mid, "type" to if (isCinema(request)) 2 else 1, "pn" to request.page), accountMid = mid))
            BrowseParsers.followedPgc(data, request, isCinema(request))
        }
        "pgcTimeline" -> coroutineScope {
            val bangumi = async { timeline(1) }
            val guochuang = async { timeline(4) }
            BrowseSection("pgcTimeline", "追番时间表",
                timeline = BrowseParsers.mergeTimeline(bangumi.await(), guochuang.await()))
        }
        "liveTop" -> {
            val page = liveFeedIndex(request.page, moduleSelect = true)
            val follow = page.sections.firstOrNull { it.id == "liveFollow" }
            val areas = page.sections.firstOrNull { it.id == "liveAreas" }
            BrowseSection("liveTop", "我的关注", items = follow?.items.orEmpty(),
                filters = areas?.filters.orEmpty(), count = follow?.count)
        }
        else -> throw UnsupportedOperationException("此内容尚未迁移")
    }

    private suspend fun loadRecommend(request: BrowseRequest): BrowsePage {
        val freshIndex = request.page - 1
        val source = when (request.parameters["rcmdSource"] ?: request.parameters["source"]) {
            null -> preferences.recommendSource
            "app", "0" -> BrowseRecommendSource.APP
            "web", "1" -> BrowseRecommendSource.WEB
            "desktop", "2" -> BrowseRecommendSource.DESKTOP
            else -> throw IllegalArgumentException("推荐来源无效")
        }
        val items = when (source) {
            BrowseRecommendSource.APP -> {
                val data = requireNotNull(readData(BiliEndpoints.recommendListApp, mapOf(
                    "build" to 8430300, "c_locale" to "zh_CN", "channel" to "master", "column" to 2,
                    "device" to "phone", "device_name" to "android", "device_type" to 0,
                    "disable_rcmd" to 0, "flush" to 8, "fnval" to 976, "fnver" to 0,
                    "force_host" to 2, "fourk" to 1, "guidance" to 1, "https_url_req" to 1,
                    "idx" to freshIndex, "mobi_app" to "android_i", "network" to "wifi",
                    "platform" to "android", "player_net" to 1, "pull" to (freshIndex == 0).toString(),
                    "qn" to 32, "recsys_mode" to 0, "s_locale" to "zh_CN", "splash_id" to "",
                    "statistics" to STATISTICS_APP, "voice_balance" to 0,
                ), appSigned = true))
                BrowseParsers.recommendApp(data, preferences)
            }
            BrowseRecommendSource.WEB, BrowseRecommendSource.DESKTOP -> {
                val parameters = if (source == BrowseRecommendSource.DESKTOP) mapOf(
                    "plat" to 1, "feed_version" to "V1", "ps" to 30, "fresh_idx" to freshIndex,
                    "fresh_type" to if (freshIndex == 0) 0 else 4,
                    "x_num" to 3, "y_num" to 4, "pc_wx_install" to 0, "pc_wx_gm_install" to 0,
                ) else mapOf(
                    "version" to 1, "feed_version" to "V8", "homepage_ver" to 1, "ps" to 20,
                    "fresh_idx" to freshIndex, "brush" to freshIndex, "fresh_type" to 4,
                )
                val data = requireNotNull(readData(BiliEndpoints.recommendListWeb, parameters, wbi = true))
                BrowseParsers.recommendWeb(data, preferences)
            }
        }
        // RcmdController.isEnd always returns false, even when all received cards are filtered.
        return BrowsePage(items, hasMore = true, endless = true, advancePage = items.isNotEmpty())
    }

    private suspend fun loadRank(request: BrowseRequest): BrowsePage {
        val params = request.parameters
        val rid = params["rid"]?.let { it.toIntOrNull() ?: throw IllegalArgumentException("分区无效") }
            ?: if (params["season_type"] == null && BrowseRoutes.normalize(request.route) == "rank") 0 else null
        if (rid != null) {
            require(rid >= 0) { "分区无效" }
            val data = requireNotNull(readData(BiliEndpoints.getRankApi,
                mapOf("rid" to rid, "type" to "all"), wbi = true))
            return BrowsePage(BrowseParsers.hotVideos(data, preferences))
        }
        val season = params["season_type"]?.toIntOrNull()
            ?: throw IllegalArgumentException("番剧分区无效")
        require(season in setOf(1, 2, 3, 4, 5, 7)) { "番剧分区无效" }
        val data = readData(
            if (season == 1) BiliEndpoints.pgcRank else BiliEndpoints.pgcSeasonRank,
            mapOf("day" to 3, "season_type" to season), wbi = true,
            field = if (season == 1) "result" else "data", nullable = true,
        )
        // ZonePage has refresh but no load-more trigger for any of its 21 sub-tabs.
        return BrowsePage(BrowseParsers.pgcRank(data))
    }

    private suspend fun loadPgc(request: BrowseRequest): BrowsePage {
        val parameters = buildMap<String, Any?> {
            putAll(mapOf(
                "st" to 1, "order" to 3, "season_version" to -1, "spoken_language_type" to -1,
                "area" to -1, "is_finish" to -1, "copyright" to -1, "season_status" to -1,
                "season_month" to -1, "year" to -1, "style_id" to -1, "sort" to 0,
                "season_type" to 1, "pagesize" to 20, "type" to 1, "page" to request.page,
            ))
            if (isCinema(request)) put("index_type", 102)
        }
        val data = requireNotNull(readData(BiliEndpoints.pgcIndexResult, parameters))
        val items = BrowseParsers.pgcIndex(data)
        return BrowsePage(items, hasMore = items.isNotEmpty(), retainDuplicates = true,
            advancePage = items.isNotEmpty())
    }

    private fun isCinema(request: BrowseRequest): Boolean =
        BrowseRoutes.normalize(request.route) == "cinema" || request.parameters["tabType"] == "cinema" ||
            request.parameters["index_type"] == "102"

    private fun hasMainAccount(request: BrowseRequest): Boolean {
        val mid = request.currentMid?.takeIf { it > 0 } ?: return false
        val url = BiliHttp.apiBaseUrl + BiliEndpoints.favPgc
        val account = browseAccountMetadata(repository.api.session.bind(url), url)
        return account.loggedIn && (account.mid == null || account.mid == mid)
    }

    private fun hasLiveArea(request: BrowseRequest): Boolean =
        request.parameters["area_id"]?.isNotEmpty() == true || request.parameters["parent_area_id"]?.isNotEmpty() == true

    private suspend fun loadLive(request: BrowseRequest): BrowsePage {
        if (!hasLiveArea(request)) return liveFeedIndex(request.page)
        val parameters = liveParameters(request.page).toMutableMap().apply {
            request.parameters["area_id"]?.takeIf(String::isNotEmpty)?.let {
                put("area_id", it.toIntOrNull() ?: throw IllegalArgumentException("直播分区无效"))
            }
            request.parameters["parent_area_id"]?.takeIf(String::isNotEmpty)?.let {
                put("parent_area_id", it.toIntOrNull() ?: throw IllegalArgumentException("直播分区无效"))
            }
            put("module_select", 0)
            put("page_size", 20)
            put("qn", 0)
            put("tag_version", 1)
            request.parameters["sort_type"]?.takeIf(String::isNotEmpty)?.let { put("sort_type", it) }
        }
        val data = requireNotNull(readData(BiliEndpoints.liveSecondList, parameters,
            appSigned = true, live = true))
        return BrowseParsers.liveSecond(data, preferences, request)
    }

    private suspend fun liveFeedIndex(page: Int, moduleSelect: Boolean = false): BrowsePage {
        val parameters = liveParameters(page).toMutableMap().apply {
            if (moduleSelect) put("module_select", 1)
        }
        val data = requireNotNull(readData(BiliEndpoints.liveFeedIndex, parameters,
            appSigned = true, live = true, relationPage = true))
        return BrowseParsers.liveIndex(data, preferences, page)
    }

    private fun liveParameters(page: Int): Map<String, Any?> = mapOf(
        "actionKey" to "appkey", "channel" to "master", "build" to 8430300, "version" to "8.43.0",
        "c_locale" to "zh_CN", "device" to "android", "device_name" to "android", "device_type" to 0,
        "fnval" to 912, "disable_rcmd" to 0, "https_url_req" to 1, "mobi_app" to "android",
        "network" to "wifi", "page" to page, "platform" to "android", "s_locale" to "zh_CN",
        "scale" to 2, "statistics" to STATISTICS_APP,
    )

    private suspend fun timeline(type: Int): List<BrowseTimelineDay>? = try {
        val envelope = reader.get(BiliEndpoints.pgcTimeline,
            parameters = { _, _ -> mapOf("types" to type, "before" to 6, "after" to 6) },
            headers = { bound, url -> headers(browseAccountMetadata(bound, url)) })
        checkCode(envelope)
        val result = envelope["result"]
        if (result == null || result == JsonNull) null
        else BrowseParsers.timeline(result as? JsonArray
            ?: throw ApiException(-32700, "时间表 result 格式错误", envelope))
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        // PgcController uses dataOrNull for each response and retains whichever type succeeded.
        null
    }

    private suspend fun readData(
        path: String, parameters: Map<String, Any?>, wbi: Boolean = false, appSigned: Boolean = false,
        live: Boolean = false, field: String = "data", nullable: Boolean = false,
        relationPage: Boolean = false,
        accountMid: Long? = null,
        extraHeaders: Map<String, String> = emptyMap(),
    ): JsonObject? {
        val envelope = reader.get(path, parameters = { bound, url ->
            if (accountMid != null) {
                val account = browseAccountMetadata(bound, url)
                require(account.loggedIn && (account.mid == null || account.mid == accountMid)) { "账号未登录" }
            }
            val values = if (appSigned && live) parameters + ("access_key" to bound.accessKeyFor(url)) else parameters
            if (relationPage && browseAccountMetadata(bound, url).loggedIn) values + ("relation_page" to 1)
            else values
        }, wbi = wbi, appSigned = appSigned,
            headers = { bound, url ->
                val buvid = if (appSigned) bound.buvidFor(url).orEmpty() else null
                headers(browseAccountMetadata(bound, url), buvid, live) + extraHeaders
            })
        checkCode(envelope)
        val data = envelope[field]
        if (nullable && (data == null || data == JsonNull)) return null
        return data as? JsonObject ?: throw ApiException(-32700, "浏览响应 $field 格式错误", envelope)
    }

    /** The source permits both a null list and an empty list; neither invents an edition. */
    suspend fun popularSeriesList(): List<JsonObject>? {
        val data = getData(
            BiliEndpoints.popularSeriesList,
            mapOf("web_location" to 333.934),
            "weekly",
            nullable = true,
        )
        val editions = data?.let { objectList(it, "list") }
        editions?.forEach {
            optionalNumber(it, "number")
            optionalText(it, "name")
        }
        return editions
    }

    suspend fun popularSeriesOne(number: Long): BrowsePage {
        val data = requireNotNull(getData(
            BiliEndpoints.popularSeriesOne,
            mapOf("number" to number, "web_location" to 333.934),
            "weekly?num=$number",
        ))
        val config = optionalObject(data, "config")
        config?.let { optionalNumber(it, "media_id") }
        val name = config?.let { optionalText(it, "name") }
        val label = config?.let { optionalText(it, "label") }
        val reminder = optionalText(data, "reminder")
        val items = hotVideoItems(data)
        val metadata = JsonObject(data + ("series_list" to
            (seriesList?.let { JsonArray(it) } ?: JsonNull)))
        return BrowsePage(
            items = items,
            // lib/pages/popular_series/view.dart exposes refresh and edition selection, no load-more.
            hasMore = false,
            header = BrowseItem(
                id = number.toString(),
                title = name ?: "每周必看",
                subtitle = label.orEmpty(),
                content = reminder.orEmpty(),
                kind = BrowseKind.Text,
                arguments = mapOf("number" to number.toString()),
                raw = metadata,
            ),
        )
    }

    suspend fun popularPrecious(page: Int): BrowsePage {
        require(page > 0)
        val data = requireNotNull(getData(
            BiliEndpoints.popularPrecious,
            mapOf("page_size" to 100, "page" to page, "web_location" to 333.934),
            "history",
        ))
        optionalNumber(data, "media_id")
        return BrowsePage(
            items = hotVideoItems(data),
            // The source view has no load-more trigger, despite the HTTP method accepting a page.
            hasMore = false,
            header = BrowseItem(
                id = "popularPrecious",
                title = "入站必刷",
                kind = BrowseKind.Text,
                raw = data,
            ),
        )
    }

    private suspend fun loadWeekly(parameters: Map<String, String>): BrowsePage {
        if (seriesList.isNullOrEmpty()) {
            val editions = popularSeriesList()
            if (editions.isNullOrEmpty()) return BrowsePage(emptyList())
            // PopularSeriesController selects response.first.number!, never a guessed fallback.
            selectedNumber = optionalNumber(editions.first(), "number")
                ?: throw ApiException(-32700, "每周必看期数缺失", editions.first())
            seriesList = editions
        }
        val number = parameters["number"]?.let {
            it.toLongOrNull() ?: throw IllegalArgumentException("每周必看期数无效")
        } ?: requireNotNull(selectedNumber)
        selectedNumber = number
        return popularSeriesOne(number)
    }

    private suspend fun getData(
        path: String,
        parameters: Map<String, Any?>,
        referer: String,
        nullable: Boolean = false,
    ): JsonObject? {
        // Reuse the bound session and WBI signer; these paths select the source's recommend role.
        val envelope = reader.get(
            path, parameters = { _, _ -> parameters },
            wbi = true,
            headers = { bound, url -> headers(browseAccountMetadata(bound, url)) + mapOf(
                "User-Agent" to PC_USER_AGENT,
                "Origin" to BiliHttp.baseUrl,
                "Referer" to "${BiliHttp.baseUrl}/v/popular/$referer",
            ) },
        )
        val code = envelope.int("code")
        if (code != 0) throw ApiException(code, envelope.str("message"), envelope)
        val data = envelope["data"]
        if (nullable && (data == null || data == JsonNull)) return null
        return data as? JsonObject
            ?: throw ApiException(-32700, "浏览响应 data 格式错误", envelope)
    }

    private fun optionalObject(data: JsonObject, key: String): JsonObject? {
        val value = data[key]
        if (value == null || value == JsonNull) return null
        return value as? JsonObject
            ?: throw ApiException(-32700, "浏览响应 $key 格式错误", data)
    }

    private fun optionalNumber(data: JsonObject, key: String): Long? {
        val value = data[key]
        if (value == null || value == JsonNull) return null
        val number = value as? JsonPrimitive
        return number?.takeUnless { it.isString }?.longOrNull
            ?: throw ApiException(-32700, "浏览响应 $key 格式错误", data)
    }

    private fun optionalText(data: JsonObject, key: String): String? {
        val value = data[key]
        if (value == null || value == JsonNull) return null
        return (value as? JsonPrimitive)?.takeIf { it.isString }?.content
            ?: throw ApiException(-32700, "浏览响应 $key 格式错误", data)
    }

    private fun hotVideoItems(data: JsonObject): List<BrowseItem> =
        objectList(data, "list").orEmpty().map { item ->
            // HotVideoItemModel.fromJson constructs Owner and HotStat from required JSON maps.
            if (item["owner"] !is JsonObject || item["stat"] !is JsonObject) {
                throw ApiException(-32700, "浏览视频 owner/stat 格式错误", item)
            }
            BrowseParsers.video(item)
        }

    private fun objectList(data: JsonObject, key: String): List<JsonObject>? {
        val value = data[key]
        if (value == null || value == JsonNull) return null
        val list = value as? JsonArray
            ?: throw ApiException(-32700, "浏览响应 $key 格式错误", data)
        return list.map {
            it as? JsonObject ?: throw ApiException(-32700, "浏览响应 $key 条目格式错误", data)
        }
    }

    internal companion object {
        fun checkCode(envelope: JsonObject) {
            val code = envelope.int("code")
            if (code != 0) throw ApiException(code, firstText(envelope.str("message"), envelope.str("msg")), envelope)
        }

        fun headers(account: BrowseAccountMetadata, appBuvid: String? = null, live: Boolean = false): Map<String, String> {
            return buildMap {
                put("User-Agent", when { live -> LIVE_USER_AGENT; appBuvid != null -> APP_USER_AGENT; else -> DART_USER_AGENT })
                put("Referer", BiliHttp.baseUrl)
                if (appBuvid != null) {
                    put("buvid", appBuvid)
                    put("fp_local", "1".repeat(64))
                    put("fp_remote", "1".repeat(64))
                    put("session_id", "11111111")
                    put("x-bili-trace-id", "11111111111111111111111111111111:1111111111111111:0:0")
                    put("x-bili-aurora-eid", "")
                    put("bili-http-engine", "cronet")
                }
                // AccountManager.addAll(account.headers) runs after the per-reader headers in Flutter.
                put("env", "prod")
                put("app-key", "android64")
                put("x-bili-aurora-zone", "sh001")
                if (account.loggedIn) account.mid?.let {
                    put("x-bili-mid", it.toString())
                    put("x-bili-aurora-eid", browseAuroraEid(it))
                }
            }
        }

        // lib/http/browser_ua.dart BrowserUa.pc; the shared client's default UA is mobile.
        const val PC_USER_AGENT = "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) " +
            "AppleWebKit/605.1.15 (KHTML, like Gecko) Version/15.2 Safari/605.1.15"
        const val DART_USER_AGENT = "Dart/3.6 (dart:io)"
        const val APP_USER_AGENT = "Mozilla/5.0 BiliDroid/2.0.1 (bbcallen@gmail.com) os/android " +
            "model/android_hd mobi_app/android_hd build/2001100 channel/master innerVer/2001100 osVer/15 network/2"
        const val LIVE_USER_AGENT = "Mozilla/5.0 BiliDroid/8.43.0 (bbcallen@gmail.com) os/android " +
            "model/android mobi_app/android build/8430300 channel/master innerVer/8430300 osVer/15 network/2"
        const val STATISTICS_APP = """{"appId":1,"platform":3,"version":"8.43.0","abtest":""}"""
    }
}

internal fun browseAccountMetadata(session: NetworkSession, url: String): BrowseAccountMetadata {
    val cookies = session.cookieHeader(url).orEmpty().split(';').mapNotNull { entry ->
        val separator = entry.indexOf('=')
        if (separator < 0) null else entry.substring(0, separator).trim() to entry.substring(separator + 1).trim()
    }.toMap()
    val mid = cookies["DedeUserID"]?.toLongOrNull()
    return BrowseAccountMetadata(
        mid = mid,
        loggedIn = mid != null && mid > 0 && !cookies["SESSDATA"].isNullOrEmpty(),
    )
}

private fun browseAuroraEid(mid: Long): String {
    val bytes = mid.toString().toByteArray(Charsets.US_ASCII)
    val key = "ad1va46a7lza"
    bytes.indices.forEach { index -> bytes[index] = (bytes[index].toInt() xor key[index % key.length].code).toByte() }
    return Base64.getEncoder().withoutPadding().encodeToString(bytes)
}
