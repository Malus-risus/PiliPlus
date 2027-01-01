package com.example.piliplus.core.network

import java.security.SecureRandom
import java.util.Base64
import java.util.logging.Logger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put

private const val PC_USER_AGENT = "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/605.1.15 " +
    "(KHTML, like Gecko) Version/15.2 Safari/605.1.15"

class ReplyHistoryWrite(
    val added: suspend (JsonObject) -> Unit = {},
    val deleted: suspend (Long) -> Unit = {},
)

/** Source-backed REST operations. JSON is retained for the feature modules' complete models. */
class BiliRepository(
    val api: BiliApiClient,
    private val bindReplyHistory: () -> ReplyHistoryWrite? = { null },
    private val operationScope: CoroutineScope? = null,
    private val heartbeatApi: (String) -> BiliApiClient? = { path -> api.takeUnless { it.session === AnonymousSession }?.boundTo(path) },
) {
    suspend fun recommend(freshIndex: Int = 0, pageSize: Int = 20): PagedVideos {
        val data = api.get(BiliEndpoints.recommendListWeb, mapOf(
            "version" to 1, "feed_version" to "V8", "homepage_ver" to 1,
            "ps" to pageSize, "fresh_idx" to freshIndex, "brush" to freshIndex, "fresh_type" to 4,
        ))
        val rawItems = data.array("item").mapNotNull { it as? JsonObject }
        val items = rawItems.filter { it.string("goto") == "av" && it["ad_info"] == null }.map(VideoSummary::fromJson)
        return PagedVideos(items, rawItems.isNotEmpty(), data)
    }

    suspend fun popular(page: Int = 1, pageSize: Int = 20): PagedVideos {
        val data = api.get(BiliEndpoints.hotList, mapOf("pn" to page, "ps" to pageSize))
        return videos(data, "list", !data.boolean("no_more") && data.array("list").isNotEmpty())
    }

    suspend fun ranking(typeId: Int = 0): PagedVideos =
        videos(api.get(BiliEndpoints.getRankApi, mapOf("rid" to typeId, "type" to "all")), "list", false)

    suspend fun popularSeries(): JsonObject = api.get(BiliEndpoints.popularSeriesList)
    suspend fun popularSeries(number: Int): JsonObject = api.get(BiliEndpoints.popularSeriesOne, mapOf("number" to number))
    suspend fun popularPrecious(page: Int = 1): JsonObject = api.get(BiliEndpoints.popularPrecious, mapOf("page" to page, "page_size" to 20))

    suspend fun search(
        keyword: String,
        page: Int = 1,
        type: String = "video",
        order: String = "totalrank",
        filters: Map<String, Any?> = emptyMap(),
    ): JsonObject {
        require(page > 0)
        val parameters = filters + mapOf(
            "keyword" to keyword, "page" to page, "page_size" to 20, "order" to order,
            "platform" to "pc", "web_location" to 1430654,
        ) + if (type == "all") emptyMap() else mapOf("search_type" to type)
        return api.get(if (type == "all") BiliEndpoints.searchAll else BiliEndpoints.searchByType, parameters,
            headers = mapOf("Origin" to "https://search.bilibili.com", "Referer" to "https://search.bilibili.com/"))
    }

    suspend fun searchSuggest(term: String): JsonObject = api.get(BiliEndpoints.searchSuggest, mapOf(
        "term" to term, "highlight" to 0, "spmid" to "333.1365", "web_location" to "333.1365",
    ), wbi = true)

    suspend fun searchTrending(limit: Int = 30): JsonObject = api.get(BiliEndpoints.searchTrending, mapOf("limit" to limit))
    suspend fun searchDefault(): JsonObject = api.get(BiliEndpoints.searchDefault)

    suspend fun video(bvid: String, aid: Long? = null): JsonObject {
        require(bvid.isNotBlank() || aid?.let { it > 0 } == true) { "视频链接缺少有效编号" }
        val parameters = if (bvid.isNotBlank()) mapOf("bvid" to bvid) else mapOf("aid" to aid)
        return api.get(BiliEndpoints.videoIntro, parameters)
    }
    suspend fun pages(bvid: String): JsonObject = api.get(BiliEndpoints.ab2c, mapOf("bvid" to bvid))
    suspend fun related(bvid: String): PagedVideos = videos(api.get(BiliEndpoints.relatedList, mapOf("bvid" to bvid)), "items", false)
    suspend fun videoRelation(bvid: String): JsonObject = api.get(BiliEndpoints.videoRelation, mapOf("bvid" to bvid))
    suspend fun videoTags(bvid: String): JsonObject = api.get(BiliEndpoints.videoTags, mapOf("bvid" to bvid))

    suspend fun playUrl(bvid: String, cid: Long, quality: Int = 80, tryLook: Boolean = false, voiceBalance: Boolean = false): JsonObject =
        api.get(BiliEndpoints.ugcUrl, gaiaParameters() + mapOf(
            "bvid" to bvid, "cid" to cid, "qn" to quality, "fnval" to 4048,
            "fourk" to 1, "fnver" to 0, "voice_balance" to if (voiceBalance) 1 else 0,
            "gaia_source" to "pre-load", "isGaiaAvoided" to true, "web_location" to 1315873,
        ) + if (tryLook) mapOf("try_look" to 1) else emptyMap())

    suspend fun playerInfo(bvid: String, cid: Long): JsonObject =
        api.get(BiliEndpoints.playInfo, mapOf("bvid" to bvid, "cid" to cid))

    suspend fun pgcPlayUrl(
        epId: Long, cid: Long? = null, quality: Int = 80, bvid: String? = null,
        seasonId: Long? = null, pugv: Boolean = false, voiceBalance: Boolean = false,
    ): JsonObject {
        val parameters = gaiaParameters() + mapOf(
            "bvid" to bvid?.takeIf(String::isNotEmpty), "season_id" to seasonId,
            "ep_id" to epId, "cid" to cid, "qn" to quality, "fnval" to 4048,
            "fourk" to 1, "fnver" to 0, "voice_balance" to if (voiceBalance) 1 else 0,
            "gaia_source" to "pre-load", "isGaiaAvoided" to true, "web_location" to 1315873,
        )
        val business = api.get(BiliEndpoints.ogvUrl, parameters + mapOf(
            "biz_type" to if (pugv) "pugv" else "ogv", "scene" to "normal",
            "from_client" to "BROWSER", "drm_tech_type" to 0, "app_id" to 100,
        ), wbi = true)
        val info = business["video_info"] as? JsonObject
        if (info != null) {
            val progress = business.obj("watch_progress")
            return JsonObject(info + mapOf(
                "business" to business,
                "last_play_time" to JsonPrimitive(progress.long("current_watch_progress", progress.long("current_progress"))),
            ))
        }
        if (business.obj("arc").boolean("is_drm")) {
            val fallback = api.get(if (pugv) BiliEndpoints.pugvUrl else BiliEndpoints.pgcUrl, parameters, wbi = true)
            val video = if (pugv) fallback else fallback["video_info"] as? JsonObject
                ?: throw ApiException(-32700, "服务器返回格式错误", fallback)
            val progress = fallback.obj("play_view_business_info").obj("user_status").obj("watch_progress")
            return JsonObject(video + ("last_play_time" to JsonPrimitive(progress.long("current_watch_progress"))))
        }
        val reason = business.obj("not_playable_reason")
        throw ApiException(reason.int("code", -1), reason.string("message", "该剧集当前无法播放"), business)
    }

    fun canReportPlayback(): Boolean = heartbeatApi(BiliEndpoints.heartBeat) != null

    suspend fun heartbeat(
        bvid: String, cid: Long, playedSeconds: Long,
        epId: Long? = null, seasonId: Long? = null, pugvAid: Long? = null,
    ): JsonObject? = heartbeat(bvid, cid, epId, seasonId, pugvAid) { playedSeconds }

    suspend fun heartbeat(
        bvid: String, cid: Long, epId: Long? = null, seasonId: Long? = null, pugvAid: Long? = null,
        playedSeconds: suspend () -> Long?,
    ): JsonObject? {
        // Pin the reporting account before waiting for the player's pause acknowledgement.
        val client = heartbeatApi(BiliEndpoints.heartBeat)
        val seconds = playedSeconds() ?: return null
        return client?.post(BiliEndpoints.heartBeat, mapOf(
            (if (pugvAid != null) "aid" to pugvAid else "bvid" to bvid),
            "cid" to cid, "played_time" to seconds,
            "type" to when { pugvAid != null -> 10; epId != null -> 4; else -> 3 },
            "epid" to epId, "sid" to seasonId,
        ))
    }

    suspend fun sendDanmaku(
        oid: Long, message: String, progressMs: Long, bvid: String,
        color: Int = 16777215, mode: Int = 1, fontSize: Int = 25,
    ): JsonObject = api.post(BiliEndpoints.shootDanmaku, mapOf(
        "type" to 1, "oid" to oid, "msg" to message, "bvid" to bvid,
        "progress" to progressMs, "color" to color, "mode" to mode, "fontsize" to fontSize,
        "pool" to 0, "rnd" to System.currentTimeMillis() * 1000,
    ))

    suspend fun triple(bvid: String): JsonObject = api.post(BiliEndpoints.ugcTriple, mapOf("bvid" to bvid))
    suspend fun likeVideo(bvid: String, liked: Boolean): JsonObject = api.post(BiliEndpoints.likeVideo,
        mapOf("bvid" to bvid, "like" to if (liked) 1 else 2), appSigned = true)
    suspend fun coinVideo(bvid: String, count: Int = 1, alsoLike: Boolean = false): JsonObject = api.post(BiliEndpoints.coinVideo,
        mapOf("bvid" to bvid, "multiply" to count, "select_like" to if (alsoLike) 1 else 0), appSigned = true)

    suspend fun dynamicFeed(offset: String = "", type: String = "all", hostMid: Long? = null): JsonObject =
        api.get(BiliEndpoints.followDynamic, mapOf("offset" to offset, "features" to DYNAMIC_FEATURES) +
            if (hostMid != null) mapOf("host_mid" to hostMid) else mapOf("type" to type))

    suspend fun dynamicDetail(id: String, byRid: Boolean = false): JsonObject {
        // Detail uses the heartbeat cookie, but the query carries the main account's CSRF.
        val csrf = api.session.csrf
        val client = api.boundTo(BiliEndpoints.dynamicDetail)
        return client.get(BiliEndpoints.dynamicDetail, dynamicDetailParameters(id, byRid, csrf))
    }

    suspend fun isDynamicPublic(id: String): Boolean {
        val result = api.anonymous().getEnvelope(BiliEndpoints.dynamicDetail, dynamicDetailParameters(id, false, null))
        return result.int("code") == 0 && result.obj("data")["item"] is JsonObject
    }

    private fun dynamicDetailParameters(id: String, byRid: Boolean, csrf: String?): Map<String, Any?> = buildMap {
        require(id.isNotBlank()) { "动态标识缺失" }
        put("timezone_offset", -480)
        if (byRid) {
            put("rid", id)
            put("type", 2)
        } else put("id", id)
        put("features", DYNAMIC_DETAIL_FEATURES)
        put("gaia_source", "Athena")
        put("web_location", "333.1330")
        put("x-bili-device-req-json", """{"platform":"web","device":"pc","spmid":"333.1330"}""")
        csrf?.takeIf(String::isNotEmpty)?.let { put("csrf", it) }
    }
    suspend fun dynamicPortal(): JsonObject = api.get(BiliEndpoints.followUp, mapOf("up_list_more" to 1, "web_location" to "333.1365"))
    suspend fun likeDynamic(id: String, liked: Boolean): JsonObject = api.post(BiliEndpoints.thumbDynamic,
        mapOf("dyn_id_str" to id, "up" to if (liked) 1 else 2))
    suspend fun removeDynamic(id: String): JsonObject = api.post(BiliEndpoints.removeDynamic,
        mapOf("dyn_id_str" to id), query = mapOf("platform" to "web", "csrf" to api.session.csrf))

    suspend fun member(mid: Long): JsonObject = api.get(BiliEndpoints.memberInfo,
        gaiaParameters() + mapOf("mid" to mid, "token" to "", "platform" to "web", "web_location" to 1550101))
    suspend fun memberCard(mid: Long): JsonObject = api.get(BiliEndpoints.memberCardInfo, mapOf("mid" to mid))
    suspend fun memberVideos(mid: Long, page: Int = 1, keyword: String = "", order: String = "pubdate"): JsonObject =
        api.get(BiliEndpoints.searchArchive, mapOf("mid" to mid, "pn" to page, "ps" to 30, "tid" to 0,
            "keyword" to keyword, "order" to order, "platform" to "web", "web_location" to 1550101))
    suspend fun memberDynamics(mid: Long, offset: String = ""): JsonObject = api.get(BiliEndpoints.memberDynamic,
        mapOf("host_mid" to mid, "offset" to offset, "features" to DYNAMIC_FEATURES))
    suspend fun memberStats(mid: Long): JsonObject = api.get(BiliEndpoints.userStat, mapOf("vmid" to mid))
    suspend fun followings(mid: Long, page: Int = 1, pageSize: Int = 20): JsonObject = api.get(BiliEndpoints.followings,
        mapOf("vmid" to mid, "pn" to page, "ps" to pageSize, "order" to "desc", "order_type" to ""))
    suspend fun fans(mid: Long, page: Int = 1): JsonObject = api.get(BiliEndpoints.fans,
        mapOf("vmid" to mid, "pn" to page, "ps" to 20, "order" to "desc"))
    suspend fun relation(mid: Long): JsonObject = api.get(BiliEndpoints.relation, mapOf("fid" to mid))
    suspend fun modifyRelation(mid: Long, action: Int): JsonObject = api.post(BiliEndpoints.relationMod,
        mapOf(
            "fid" to mid, "act" to action, "re_src" to 11, "gaia_source" to "web_main", "spmid" to "333.1387",
            "extend_content" to buildJsonObject {
                put("entity", "user")
                put("entity_id", mid)
                put("fp", PC_USER_AGENT)
            }.toString(),
        ),
        query = mapOf(
            "statistics" to """{"appId":100,"platform":5}""",
            "x-bili-device-req-json" to """{"platform":"web","device":"pc","spmid":"333.1387"}""",
        ),
        headers = mapOf("Origin" to "https://space.bilibili.com", "User-Agent" to PC_USER_AGENT,
            "Referer" to "https://space.bilibili.com/$mid/dynamic"),
    )
    suspend fun followTags(): JsonObject = api.get(BiliEndpoints.followUpTag)
    suspend fun followTag(tagId: Long, page: Int = 1): JsonObject = api.get(BiliEndpoints.followUpGroup,
        mapOf("tagid" to tagId, "pn" to page, "ps" to 20))
    suspend fun blacklist(page: Int = 1): JsonObject {
        val client = api.boundTo(BiliEndpoints.blackList)
        return client.get(BiliEndpoints.blackList, mapOf(
            "pn" to page, "ps" to 50, "re_version" to 0, "jsonp" to "jsonp", "csrf" to client.session.csrf,
        ))
    }

    suspend fun favoriteFolders(mid: Long, page: Int = 1): JsonObject = api.get(BiliEndpoints.userFavFolder,
        mapOf("up_mid" to mid, "pn" to page, "ps" to 20))
    suspend fun favoriteFolderChoices(mid: Long, aid: Long? = null, type: Int = 2): JsonObject = api.get(BiliEndpoints.favFolder,
        mapOf("up_mid" to mid, "rid" to aid, "type" to type))
    suspend fun favoriteVideos(mediaId: Long, page: Int = 1, keyword: String = "", order: String = "mtime", type: Int = 0): JsonObject =
        api.get(BiliEndpoints.favResourceList, mapOf("media_id" to mediaId, "pn" to page, "ps" to 20,
            "keyword" to keyword, "order" to order, "tid" to 0, "platform" to "web", "type" to type))
    suspend fun addFavoriteFolder(title: String, description: String = "", isPrivate: Boolean = false): JsonObject =
        api.post(BiliEndpoints.addFolder, mapOf("title" to title, "intro" to description, "privacy" to if (isPrivate) 1 else 0))
    suspend fun editFavoriteFolder(mediaId: Long, title: String, description: String = "", isPrivate: Boolean = false): JsonObject =
        api.post(BiliEndpoints.editFolder, mapOf("media_id" to mediaId, "title" to title, "intro" to description,
            "privacy" to if (isPrivate) 1 else 0))
    suspend fun favorite(aid: Long, addMediaIds: List<Long>, removeMediaIds: List<Long> = emptyList(), type: Int = 2): JsonObject =
        api.post(BiliEndpoints.favVideo, mapOf("resources" to "$aid:$type", "add_media_ids" to addMediaIds.joinToString(","),
            "del_media_ids" to removeMediaIds.joinToString(",")))
    suspend fun unfavoriteAll(rid: Long, type: Int): JsonObject =
        api.post(BiliEndpoints.unfavAll, mapOf("rid" to rid, "type" to type))
    suspend fun subscribedFolders(mid: Long, page: Int = 1): JsonObject = api.get(BiliEndpoints.userSubFolder,
        mapOf("up_mid" to mid, "pn" to page, "ps" to 20, "platform" to "web"))

    suspend fun history(max: Long = 0, viewAt: Long = 0, type: String = "all", pageSize: Int = 20): JsonObject =
        api.get(BiliEndpoints.historyList, mapOf("max" to max, "view_at" to viewAt, "type" to type, "ps" to pageSize))
    suspend fun historySearch(keyword: String, page: Int = 1): JsonObject = api.get(BiliEndpoints.searchHistory,
        mapOf("keyword" to keyword, "pn" to page, "ps" to 20))
    suspend fun deleteHistory(keys: List<String>): JsonObject = api.post(BiliEndpoints.delHistory,
        mapOf("kid" to keys.joinToString(","), "jsonp" to "jsonp"))
    suspend fun clearHistory(): JsonObject = api.post(BiliEndpoints.clearHistory, mapOf("jsonp" to "jsonp"))
    suspend fun historyStatus(): Boolean {
        val response = api.getEnvelope(BiliEndpoints.historyStatus)
        val code = response.int("code")
        if (code != 0) throw ApiException(code, response.string("message", "请求失败（$code）"), response)
        return (response["data"] as? JsonPrimitive)?.takeUnless { it.isString }?.booleanOrNull
            ?: throw ApiException(-32700, "服务器返回格式错误", response)
    }
    suspend fun pauseHistory(paused: Boolean): JsonObject = api.post(BiliEndpoints.pauseHistory,
        mapOf("switch" to paused, "jsonp" to "jsonp"))
    suspend fun watchLater(): JsonObject = api.get(BiliEndpoints.seeYouLater)
    suspend fun addWatchLater(bvid: String): JsonObject = api.post(BiliEndpoints.toViewLater, mapOf("bvid" to bvid))
    suspend fun deleteWatchLater(aids: List<Long>): JsonObject = api.post(BiliEndpoints.toViewDel,
        mapOf("resources" to aids.joinToString(",")))
    suspend fun clearWatchLater(cleanType: Int? = null): JsonObject = api.post(BiliEndpoints.toViewClear, mapOf("clean_type" to cleanType))

    suspend fun replies(oid: Long, page: Int = 1, type: Int = 1, sort: Int = 1, offset: String? = null): JsonObject =
        if (offset != null) api.get("${BiliEndpoints.replyList}/main", mapOf("oid" to oid, "type" to type,
            "mode" to sort + 2, "pagination_str" to buildJsonObject { put("offset", offset) }.toString()))
        else api.get(BiliEndpoints.replyList, mapOf("oid" to oid, "type" to type, "sort" to sort, "pn" to page, "ps" to 20))
    suspend fun replyReplies(oid: Long, root: Long, page: Int = 1, type: Int = 1, sort: Int = 1): JsonObject =
        api.get(BiliEndpoints.replyReplyList, mapOf("oid" to oid, "root" to root, "pn" to page, "type" to type, "sort" to sort))
    suspend fun addReply(
        oid: Long, message: String, type: Int = 1, root: Long = 0, parent: Long = 0,
        mentions: Map<String, Long> = emptyMap(), syncToDynamic: Boolean = false,
        upload: (suspend (BiliApiClient) -> JsonArray)? = null,
    ): JsonObject = submitReply {
        val client = if (upload == null) api else api.boundTo(BiliEndpoints.replyAdd)
        val pictures = upload?.invoke(client)
        client.post(BiliEndpoints.replyAdd, buildMap {
            put("type", type)
            put("oid", oid)
            if (root != 0L) put("root", root)
            if (parent != 0L) put("parent", parent)
            put("message", message)
            if (mentions.isNotEmpty()) put("at_name_to_mid", JsonObject(mentions.mapValues { JsonPrimitive(it.value) }).toString())
            if (pictures != null) put("pictures", pictures.toString())
            if (syncToDynamic) put("sync_to_dynamic", 1)
        })
    }

    /** Reposts use their already bound MAIN transport and return the same successful data object. */
    suspend fun submitReply(send: suspend () -> JsonObject): JsonObject {
        val history = bindReplyHistory()
        val response = send()
        val reply = response["reply"] as? JsonObject
        if (history != null && reply != null) updateSavedReplies { history.added(reply) }
        return response
    }
    suspend fun reportReply(oid: Long, replyId: Long, reason: Int, description: String?, blacklist: Boolean) {
        require(oid > 0 && replyId > 0)
        require(reason in setOf(0, 1, 2, 3, 4, 5, 7, 8, 9, 10, 12, 15, 17, 18, 19, 20, 22, 23))
        require(reason != 0 && reason != 22 || !description.isNullOrEmpty()) { "理由不能为空" }
        api.post(BiliEndpoints.replyReport, buildMap<String, Any> {
            put("add_blacklist", blacklist)
            put("gaia_source", "main_h5")
            put("oid", oid)
            put("platform", "android")
            put("reason", reason)
            put("rpid", replyId)
            put("scene", "main")
            // ReplyHttp.report always uses 1, including comments on dynamics and articles.
            put("type", 1)
            if (description != null) put("content", description)
        })
    }

    suspend fun deleteReply(oid: Long, replyId: Long, type: Int = 1): JsonObject {
        val history = bindReplyHistory()
        val response = api.post(BiliEndpoints.replyDel, mapOf("oid" to oid, "rpid" to replyId, "type" to type))
        if (history != null) updateSavedReplies { history.deleted(replyId) }
        return response
    }

    private suspend fun updateSavedReplies(update: suspend () -> Unit) {
        try {
            update()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            // The server committed the mutation. A local failure must not trigger another submission.
            Logger.getLogger("BiliRepository").warning("Unable to update saved replies in local storage")
        }
    }
    suspend fun likeReply(oid: Long, replyId: Long, liked: Boolean, type: Int = 1): JsonObject = api.post(BiliEndpoints.likeReply,
        mapOf("oid" to oid, "rpid" to replyId, "type" to type, "action" to if (liked) 1 else 0))

    suspend fun messageUnread(): JsonObject = api.get(BiliEndpoints.msgUnread)
    suspend fun feedUnread(): JsonObject = api.get(BiliEndpoints.msgFeedUnread)
    suspend fun messageFeed(type: String, id: Long? = null, timestamp: Long? = null): JsonObject {
        val (path, timeKey) = when (type) {
            "reply" -> BiliEndpoints.msgFeedReply to "reply_time"
            "at" -> BiliEndpoints.msgFeedAt to "at_time"
            "like" -> BiliEndpoints.msgFeedLike to "like_time"
            else -> throw IllegalArgumentException("Unknown message feed: $type")
        }
        return api.get(path, mapOf("id" to id, timeKey to timestamp, "platform" to "web", "build" to 0,
            "mobi_app" to "web", "web_location" to "333.40164"))
    }
    suspend fun <T> systemMessages(cursor: Long? = null, parse: (JsonObject) -> T): T {
        val client = api.boundTo(BiliEndpoints.msgSysNotify)
        val data = client.get(BiliEndpoints.msgSysNotify,
            mapOf("cursor" to cursor, "page_size" to 20, "mobi_app" to "web", "build" to 0, "web_location" to "333.40164"))
        // A malformed later row must not mark an unreadable page as read.
        val page = parse(data)
        if (cursor == null) {
            val first = data.array("items").firstOrNull() as? JsonObject
            val readCursor = (first?.get("cursor") as? JsonPrimitive)?.longOrNull
            if (readCursor != null) {
                // The inbox need not wait for the best-effort write, even when it closes.
                if (operationScope == null) acknowledgeSystemMessages(client, readCursor)
                else operationScope.launch { acknowledgeSystemMessages(client, readCursor) }
            }
        }
        return page
    }

    private suspend fun acknowledgeSystemMessages(client: BiliApiClient, cursor: Long) {
        val path = BiliEndpoints.msgSysUpdateCursor
        val csrf = client.session.csrfFor(path)?.takeIf(String::isNotBlank) ?: return
        try {
            client.get(path, mapOf("csrf" to csrf, "cursor" to cursor))
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            Logger.getLogger("BiliRepository").warning("Unable to acknowledge system notices")
        }
    }

    suspend fun deleteSystemNotice(id: Long) {
        val path = BiliHttp.messageBaseUrl + BiliEndpoints.delSysMsg
        val client = api.boundTo(path)
        val csrf = client.session.csrfFor(path)?.takeIf(String::isNotBlank)
            ?: throw IllegalStateException("请先登录")
        client.postJson(path, buildJsonObject {
            put("csrf", csrf)
            put("ids", JsonArray(listOf(JsonPrimitive(id))))
            put("station_ids", JsonArray(emptyList()))
            put("type", 4)
            put("mobi_app", "android")
        }, mapOf("mobi_app" to "android"))
    }

    suspend fun messageSessions(timestamp: Long? = null): JsonObject = api.get(BiliEndpoints.sessionList,
        mapOf("session_type" to 1, "group_fold" to 1, "unfollow_fold" to 0, "sort_rule" to 2,
            "begin_ts" to timestamp, "build" to 0, "mobi_app" to "web"))
    suspend fun sessionMessages(talkerId: Long, maxSequence: Long? = null, sessionType: Int = 1): JsonObject =
        api.get(BiliEndpoints.sessionMsg, mapOf("talker_id" to talkerId, "session_type" to sessionType,
            "size" to 20, "max_seqno" to maxSequence, "build" to 0, "mobi_app" to "web"))

    suspend fun pgcSeason(seasonId: Long? = null, epId: Long? = null, pugv: Boolean = false): JsonObject = api.get(
        if (pugv) BiliEndpoints.pugvInfo else BiliEndpoints.pgcInfo,
        mapOf("season_id" to seasonId, "ep_id" to epId))
    suspend fun pgcIndex(page: Int = 1, seasonType: Int = 1, filters: Map<String, Any?> = emptyMap()): JsonObject =
        api.get(BiliEndpoints.pgcIndexResult, filters + mapOf("page" to page, "pagesize" to 21,
            "season_type" to seasonType, "type" to 1))
    suspend fun pgcIndexConditions(seasonType: Int = 1): JsonObject = api.get(BiliEndpoints.pgcIndexCondition,
        mapOf("season_type" to seasonType, "type" to 1))
    suspend fun pgcTimeline(type: Int = 1, before: Int = 6, after: Int = 6): JsonObject =
        api.get(BiliEndpoints.pgcTimeline, mapOf("types" to type, "before" to before, "after" to after))
    suspend fun followedPgc(mid: Long, type: Int = 1, page: Int = 1): JsonObject = api.get(BiliEndpoints.favPgc,
        mapOf("vmid" to mid, "type" to type, "pn" to page, "ps" to 15))
    suspend fun followPgc(seasonId: Long, following: Boolean): JsonObject = api.post(
        if (following) BiliEndpoints.pgcAdd else BiliEndpoints.pgcDel, mapOf("season_id" to seasonId))

    suspend fun liveList(page: Int = 1): JsonObject = api.get(BiliEndpoints.liveList,
        mapOf("page" to page, "page_size" to 30, "platform" to "web"))
    suspend fun liveFollow(page: Int = 1): JsonObject = api.get(BiliEndpoints.liveFollow,
        mapOf("page" to page, "page_size" to 9, "ignoreRecord" to 1, "hit_ab" to true))
    suspend fun reportLiveEntry(roomId: Long) {
        val path = BiliEndpoints.roomEntryAction
        val client = heartbeatApi(path) ?: return
        suspend fun send() {
            try {
                client.postJson(path, buildJsonObject {
                    put("room_id", roomId)
                    put("platform", "pc")
                })
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                // Flutter leaves live playback unaffected by history failures.
            }
        }
        if (operationScope == null) send() else operationScope.launch(start = CoroutineStart.UNDISPATCHED) { send() }
    }

    suspend fun livePlayInfo(roomId: Long, quality: Int = 10000, onlyAudio: Boolean = false): JsonObject =
        api.get(BiliEndpoints.liveRoomInfo, mapOf("room_id" to roomId, "protocol" to "0,1", "format" to "0,1,2",
            "codec" to "0,1,2", "qn" to quality, "platform" to "web", "ptype" to 8, "dolby" to 5,
            "panorama" to 1, "only_audio" to if (onlyAudio) 1 else 0, "web_location" to "444.8"), wbi = true)
    suspend fun liveInfo(roomId: Long): JsonObject = api.get(BiliEndpoints.liveRoomInfoH5, mapOf("room_id" to roomId))
    suspend fun liveDanmakuToken(roomId: Long): JsonObject = api.get(BiliEndpoints.liveRoomDmToken,
        mapOf("id" to roomId, "web_location" to "444.8"), wbi = true)
    suspend fun liveDanmakuHistory(roomId: Long): JsonObject = api.get(BiliEndpoints.liveRoomDmPrefetch,
        mapOf("roomid" to roomId), headers = mapOf(
            "Referer" to "https://live.bilibili.com/$roomId",
            "User-Agent" to PC_USER_AGENT,
        ))
    suspend fun liveViewerInfo(roomId: Long): JsonObject = api.get(BiliEndpoints.getLiveInfoByUser,
        mapOf("room_id" to roomId, "from" to 0, "not_mock_enter_effect" to 1, "web_location" to 444.8), wbi = true)

    suspend fun likeLiveRoom(roomId: Long, mid: Long, anchorId: Long?, clicks: Int) = api.post(
        BiliEndpoints.liveLikeReport, mapOf("click_time" to clicks, "room_id" to roomId, "uid" to mid,
            "anchor_id" to anchorId, "web_location" to 444.8), wbi = true,
    )

    suspend fun liveEmoticons(roomId: Long): JsonObject = api.get(BiliEndpoints.liveEmoticons,
        mapOf("platform" to "pc", "room_id" to roomId))

    suspend fun sendLiveDanmaku(
        roomId: Long, message: String, replyMid: Long = 0, replyId: String = "", uniqueEmote: Boolean = false,
    ): JsonObject {
        val payload = if (uniqueEmote) mapOf("dm_type" to 1, "emoticonOptions" to "[object Object]")
        else mapOf("room_type" to 0, "jumpfrom" to 0, "reply_mid" to replyMid, "reply_attr" to 0,
            "replay_dmid" to replyId, "statistics" to "{\"appId\":100,\"platform\":5}",
            "reply_type" to 0, "reply_uname" to "")
        return api.post(BiliEndpoints.sendLiveMsg,
            mapOf("bubble" to 0, "msg" to message, "color" to 16777215, "mode" to 1,
                "fontsize" to 25, "rnd" to System.currentTimeMillis() / 1000, "roomid" to roomId) + payload,
            query = api.signWbi(mapOf("web_location" to 444.8)))
    }

    suspend fun shieldLiveSender(roomId: Long, mid: Long) = api.post(BiliEndpoints.liveShieldUser,
        mapOf("uid" to mid, "roomid" to roomId, "type" to 1))

    suspend fun reportLiveSuperChat(
        roomId: Long, id: Long, uid: Long, message: String, reason: String, ts: Long, token: String,
    ) = api.post(BiliEndpoints.superChatReport, mapOf(
        "id" to id, "roomid" to roomId, "uid" to uid, "msg" to message, "reason" to reason,
        "ts" to ts, "sign" to "", "reason_id" to reason, "token" to token, "id_str" to id.toString(), "visit_id" to "",
    ))

    suspend fun liveUserMedal(mid: Long, anchorId: Long) = api.get(BiliEndpoints.userMedalInfo,
        mapOf("uid" to mid, "up_uid" to anchorId))

    suspend fun wearFansMedal(id: Long) = api.post(BiliEndpoints.wearFansMedal,
        mapOf("medal_id" to id, "target_id" to 0, "room_id" to 0))

    suspend fun reportLiveDanmaku(
        roomId: Long, message: String, extra: JsonObject, reasonId: Int, reason: String,
    ) = api.post(BiliEndpoints.liveDmReport, mapOf(
        "id" to 0, "roomid" to roomId, "tuid" to extra.string("mid"), "msg" to message,
        "reason" to reason, "ts" to extra.string("ts"), "sign" to extra.string("ct"),
        "reason_id" to reasonId, "token" to "", "dm_type" to extra.string("dm_type"),
        "id_str" to extra.string("id"), "visit_id" to "",
    ))

    suspend fun nav(): JsonObject = api.get(BiliEndpoints.userInfo)
    suspend fun ownerStats(): JsonObject = api.get(BiliEndpoints.userStatOwner)
    suspend fun logout(): JsonObject = api.post(BiliEndpoints.logout, mapOf("biliCSRF" to api.session.csrf))


    private fun videos(data: JsonObject, key: String, hasMore: Boolean): PagedVideos = PagedVideos(
        data.array(key).mapNotNull { it as? JsonObject }.map(VideoSummary::fromJson), hasMore, data)

    private fun gaiaParameters(): Map<String, Any?> {
        fun randomImage(length: Int): String = Base64.getEncoder().withoutPadding().encodeToString(
            ByteArray(length).also { random.nextBytes(it) })
        return mapOf("dm_img_list" to "[]", "dm_img_str" to randomImage(32),
            "dm_cover_img_str" to randomImage(64), "dm_img_inter" to "{\"ds\":[],\"wh\":[0,0,0],\"of\":[0,0,0]}")
    }

    companion object {
        private val random = SecureRandom()
        private const val DYNAMIC_DETAIL_FEATURES = "itemOpusStyle,opusBigCover,onlyfansVote,endFooterHidden," +
            "decorationCard,onlyfansAssetsV2,ugcDelete,onlyfansQaCard,editable,opusPrivateVisible," +
            "avatarAutoTheme,sunflowerStyle,cardsEnhance,eva3CardOpus,eva3CardVideo,eva3CardComment," +
            "eva3CardVote,eva3CardUser"
        const val DYNAMIC_FEATURES = "itemOpusStyle,listOnlyfans,opusBigCover,onlyfansVote,decorationCard,onlyfansAssetsV2,forwardListHidden,ugcDelete,onlyfansQaCard,commentsNewVersion,avatarAutoTheme,sunflowerStyle,cardsEnhance,eva3CardOpus,eva3CardVideo,eva3CardComment,eva3CardVote,eva3CardUser"
    }
}
