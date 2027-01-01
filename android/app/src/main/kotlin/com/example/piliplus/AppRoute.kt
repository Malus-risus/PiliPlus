package com.example.piliplus

import android.net.Uri
import androidx.navigation3.runtime.NavKey
import java.util.UUID
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
data class AppRoute(
    val name: String,
    val arguments: Map<String, String> = emptyMap(),
    val instanceId: String = UUID.randomUUID().toString(),
    @SerialName("profileOwnerKey") val mainOwnerKey: String? = null,
) : NavKey {
    internal fun followingMid(mainMid: Long?): Long? {
        val target = listOf("mid", "uid", "vmid").firstNotNullOfOrNull { arguments[it]?.trim()?.takeIf(String::isNotEmpty) }
        return if (target == null) mainMid else target.toLongOrNull()?.takeIf { it > 0 }
    }

    internal val pickingDynamicTopic get() = name == "topicSearch" && arguments["returnTo"] == "dynamicEditor"
    private val dynamicDraft get() = name == "dynamicEditor" || pickingDynamicTopic
    private val requiresMain get() = name == "editProfile" || name == "followSearch" || name == "laterSearch" ||
        dynamicDraft || name == "webview" && arguments["inApp"] == "true" &&
        arguments["url"]?.startsWith("https://www.bilibili.com/h5/topic-active/topic-report?") == true

    internal fun forEntry(mainKey: String?, mainMid: Long? = null, guestKey: String? = null): AppRoute? = when {
        name == "video" && mainOwnerKey == null && arguments["sourceType"] in listOf("fav", "playlist") ->
            copy(mainOwnerKey = mainKey ?: guestKey)
        name == "video" && arguments["sourceType"] == "watchLater" && mainOwnerKey == null &&
            mainMid != null && arguments["mediaId"]?.toLongOrNull() == mainMid -> copy(mainOwnerKey = mainKey)
        !requiresMain -> this
        dynamicDraft && mainKey == null && guestKey != null ->
            if (mainOwnerKey == null || mainOwnerKey == guestKey) copy(mainOwnerKey = guestKey) else null
        mainKey == null -> null
        name == "followSearch" && (mainMid == null || followingMid(mainMid) != mainMid) -> null
        name == "laterSearch" && (mainMid == null || listOf("mid", "mediaId").any {
            it in arguments && arguments[it]?.toLongOrNull() != mainMid
        }) -> null
        mainOwnerKey == null -> copy(mainOwnerKey = mainKey)
        mainOwnerKey == mainKey -> this
        else -> null
    }

    internal fun expiredForMain(mainKey: String?, guestKey: String? = null) =
        requiresMain && (mainOwnerKey == null || mainOwnerKey != (mainKey ?: guestKey.takeIf { dynamicDraft }))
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
