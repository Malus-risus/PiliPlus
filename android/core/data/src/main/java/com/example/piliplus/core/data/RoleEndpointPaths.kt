package com.example.piliplus.core.data

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/** Generated from the pinned Flutter account API role map. */
private val rolePaths: Map<AccountRole, Set<String>> = mapOf(
    AccountRole.HEARTBEAT to setOf(
        "/av/v1/SuperChat/getMessageList",
        "/pgc/view/web/season",
        "/pugv/view/web/season",
        "/x/click-interface/web/heartbeat",
        "/x/player/online/total",
        "/x/player/pagelist",
        "/x/polymer/web-dynamic/v1/detail",
        "/x/polymer/web-space/seasons_archives_list",
        "/x/series/archives",
        "/x/v1/medialist/history",
        "/x/v2/history/report",
        "/x/v2/reply",
        "/x/v2/reply/reply",
        "/x/web-interface/view/conclusion/get",
        "/x/web-interface/wbi/view",
        "/xlive/app-ucenter/v1/like_info_v3/like/likeReportV3",
        "/xlive/data-interface/v1/x25Kn/E",
        "/xlive/data-interface/v1/x25Kn/X",
        "/xlive/web-room/v1/dM/gethistory",
        "/xlive/web-room/v1/index/getDanmuInfo",
        "/xlive/web-room/v1/index/getH5InfoByRoom",
        "/xlive/web-room/v1/index/getInfoByUser",
        "/xlive/web-room/v1/index/roomEntryAction",
        "/xlive/web-room/v2/index/getRoomPlayInfo",
    ),
    AccountRole.RECOMMEND to setOf(
        "/main/hotword",
        "/pgc/season/index/result",
        "/pgc/season/rank/web/list",
        "/pgc/web/rank/list",
        "/room/v1/Area/getList",
        "/x/copyright-music-publicity/bgm/recommend_list",
        "/x/feed/dislike",
        "/x/feed/dislike/cancel",
        "/x/polymer/web-dynamic/v1/feed/space/search",
        "/x/polymer/web-dynamic/v1/feed/topic",
        "/x/space/wbi/arc/search",
        "/x/topic/web/details/top",
        "/x/topic/web/dynamic/rcmd",
        "/x/v2/feed/index",
        "/x/v2/search/recommend",
        "/x/v2/search/trending/ranking",
        "/x/web-interface/archive/related",
        "/x/web-interface/popular",
        "/x/web-interface/popular/precious",
        "/x/web-interface/popular/series/list",
        "/x/web-interface/popular/series/one",
        "/x/web-interface/ranking/v2",
        "/x/web-interface/suggest",
        "/x/web-interface/wbi/index/top/feed/rcmd",
        "/x/web-interface/wbi/search/all/v2",
        "/x/web-interface/wbi/search/default",
        "/x/web-interface/wbi/search/type",
        "/xlive/app-interface/v2/index/feed",
        "/xlive/app-interface/v2/index/feedback",
        "/xlive/app-interface/v2/index/getAreaList",
        "/xlive/app-interface/v2/search_live",
        "/xlive/app-interface/v2/second/getList",
        "/xlive/web-interface/v1/second/getUserRecommend",
    ),
    AccountRole.VIDEO to setOf(
        "/ogv/player/playview",
        "/pgc/player/web/v2/playurl",
        "/pugv/player/web/playurl",
        "/x/player/videoshot",
        "/x/player/wbi/playurl",
        "/x/tv/playurl",
    ),
)

// UserHttp explicitly uses Accounts.history for these calls, including management actions.
private val historyPaths = setOf(
    "/x/web-interface/history/cursor", "/x/web-interface/history/search",
    "/x/v2/history/shadow", "/x/v2/history/shadow/set", "/x/v2/history/delete", "/x/v2/history/clear",
)

internal fun roleForUrl(url: String, hasWatchAccount: Boolean = false): AccountRole {
    val path = url.toHttpUrlOrNull()?.encodedPath ?: return AccountRole.MAIN
    if (path in historyPaths) return if (hasWatchAccount) AccountRole.HEARTBEAT else AccountRole.MAIN
    return rolePaths.entries.firstOrNull { path in it.value }?.key ?: AccountRole.MAIN
}
