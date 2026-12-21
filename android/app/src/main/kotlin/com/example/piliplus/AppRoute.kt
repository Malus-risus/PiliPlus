package com.example.piliplus

import androidx.navigation3.runtime.NavKey
import java.util.UUID
import kotlinx.serialization.Serializable

@Serializable
data class AppRoute(
    val name: String,
    val arguments: Map<String, String> = emptyMap(),
    val instanceId: String = UUID.randomUUID().toString(),
) : NavKey

/** Normalize legacy names; unsupported destinations remain explicit in the native router. */
fun canonicalRoute(source: String): String = when (source.trimStart('/').substringBefore('?')) {
    "", "root", "main" -> "home"
    "videoV", "video" -> "video"
    "liveRoom", "live" -> "live"
    "audio", "musicDetail" -> "audio"
    "setting", "settings", "colorSetting", "fontSetting", "displayModeSetting",
    "playSpeedSet", "barSetting", "settingsSearch" -> "settings"
    "webdavSetting", "webdav" -> "webdav"
    "loginPage", "account", "login" -> "account"
    "mine", "profile" -> "profile"
    "dmBlock", "danmakuBlock" -> "danmakuBlock"
    "fav", "library", "favorite" -> "favorite"
    "favDetail", "favoriteFolder" -> "favoriteFolder"
    "favSearch", "laterSearch", "historySearch", "searchResult", "searchTrending" -> "search"
    "dynamics" -> "dynamic"
    "dynamicDetail" -> "dynamicDetail"
    "dynTopic" -> "topic"
    "dynTopicRcmd" -> "topicSearch"
    "createVote" -> "vote"
    "follow" -> "following"
    "fan" -> "fans"
    "blackListPage" -> "blacklist"
    "followSearch" -> "following"
    "memberDynamics" -> "memberDynamics"
    "videoWeb" -> "memberVideos"
    "articlePage" -> "article"
    "subscription" -> "subscription"
    "subDetail" -> "subscriptionDetail"
    "popularSeries" -> "popularWeekly"
    "popularPrecious" -> "popularPrecious"
    "messages", "replyMe", "atMe", "likeMe", "sysMsg", "msgLikeDetail" -> "message"
    "mainReply", "myReply" -> "reply"
    else -> source.trimStart('/').substringBefore('?')
}