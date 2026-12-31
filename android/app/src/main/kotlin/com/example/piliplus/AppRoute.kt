package com.example.piliplus

import android.net.Uri
import androidx.navigation3.runtime.NavKey
import java.util.UUID
import kotlinx.serialization.Serializable

@Serializable
data class AppRoute(
    val name: String,
    val arguments: Map<String, String> = emptyMap(),
    val instanceId: String = UUID.randomUUID().toString(),
    val profileOwnerKey: String? = null,
) : NavKey {
    internal fun forEntry(mainKey: String?): AppRoute? = when {
        name != "editProfile" -> this
        mainKey == null -> null
        profileOwnerKey == null -> copy(profileOwnerKey = mainKey)
        profileOwnerKey == mainKey -> this
        else -> null
    }

    internal fun expiredEditor(mainKey: String?) =
        name == "editProfile" && (mainKey == null || profileOwnerKey != mainKey)
}

internal fun routeFromTarget(target: String, arguments: Map<String, String> = emptyMap()): AppRoute {
    val uri = Uri.parse(target)
    val query = uri.queryParameterNames.associateWith { uri.getQueryParameter(it).orEmpty() }
    val parameters = query + arguments
    val type = when (target.trimStart('/').substringBefore('?')) {
        "sysMsg" -> "sys"
        "replyMe" -> "reply"
        "atMe" -> "at"
        "likeMe" -> "like"
        else -> null
    }
    return AppRoute(canonicalRoute(target), if (type == null) parameters else parameters + ("type" to type))
}

/** Normalize legacy names; unsupported destinations remain explicit in the native router. */
fun canonicalRoute(source: String): String = when (source.trimStart('/').substringBefore('?')) {
    "", "root", "main" -> "home"
    "videoV", "video" -> "video"
    "liveRoom", "live" -> "live"
    "setting", "settings" -> "settings"
    "colorSetting", "fontSetting", "displayModeSetting", "playSpeedSet", "settingsSearch" ->
        source.trimStart('/').substringBefore('?')
    "webdavSetting", "webdav" -> "webdav"
    "about", "aboutPage" -> "about"
    "loginPage", "login" -> "loginPage"
    "account" -> "account"
    "mine", "profile" -> "profile"
    "dmBlock", "danmakuBlock" -> "danmakuBlock"
    "fav", "library", "favorite" -> "favorite"
    "favDetail", "favoriteFolder" -> "favoriteFolder"
    "searchResult" -> "searchResult"
    "searchTrending" -> "searchTrending"
    "dynamics" -> "dynamic"
    "dynamicDetail" -> "dynamicDetail"
    "dynTopic" -> "topic"
    "dynTopicRcmd" -> "topicSearch"
    "createVote" -> "vote"
    "follow" -> "following"
    "fan" -> "fans"
    "blackListPage" -> "blacklist"
    "memberDynamics" -> "memberDynamics"
    "videoWeb" -> "memberVideos"
    "articlePage" -> "article"
    "subscription" -> "subscription"
    "subDetail" -> "subscriptionDetail"
    "popularSeries" -> "popularWeekly"
    "popularPrecious" -> "popularPrecious"
    "messages", "replyMe", "atMe", "likeMe", "sysMsg", "msgLikeDetail" -> "message"
    "mainReply" -> "reply"
    else -> source.trimStart('/').substringBefore('?')
}
