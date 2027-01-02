package com.example.piliplus.feature.tools

import java.net.URI
import java.net.URLDecoder
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.util.Locale
import kotlin.math.max

data class DeepLinkTarget(val route: String, val arguments: Map<String, String> = emptyMap())

internal fun String.isMusicId() = matches(Regex("MA[0-9A-Za-z_-]+"))

internal fun musicShareUrl(musicId: String): String {
    require(musicId.isMusicId())
    return "https://music.bilibili.com/h5/music-detail?music_id=$musicId"
}

internal fun musicReplyUri(musicId: String, type: Int, oid: Long, id: Long, root: Long = 0): String {
    require(type > 0 && oid > 0 && id > 0 && root >= 0)
    val anchor = if (root > 0) "anchor=$id&" else ""
    val source = URLEncoder.encode(musicShareUrl(musicId), "UTF-8")
    return "bilibili://comment/detail/$type/$oid/${root.takeIf { it > 0 } ?: id}/?${anchor}enterUri=$source"
}

/** Pure JVM parser. Opening links and resolving short-link redirects belong to the Android UI. */
object DeepLinkParser {
    private val bv = Regex("(?i)bv1[0-9a-z]{9}")
    private val playlistId = Regex("(?i)/pl([0-9]+)")
    private val av = Regex("(?i)^av([0-9]+)$")
    private val au = Regex("(?i)^au([0-9]+)$")
    private val digits = Regex("^[0-9]+$")
    private val shortLinkHosts = setOf("b23.tv", "www.b23.tv", "bili2233.cn", "www.bili2233.cn")
    private val sharedLinks = Regex(
        "(?i)(?:https?://|(?:bilibili|piliplus)://|(?:www\\.)?(?:b23\\.tv|bili2233\\.cn)/)[^\\s<>]+|" +
            "(?<![0-9a-z])(?:BV1[0-9a-z]{9}|(?:av|au|ep|ss|md|cv)[0-9]+)(?![0-9a-z])",
    )
    private val localRoutes = listOf(
        "videoV", "video", "audio", "musicDetail", "search", "searchResult", "searchTrending",
        "setting", "settings", "settingsSearch", "colorSetting", "fontSetting", "displayModeSetting",
        "playSpeedSet", "barSetting", "webdavSetting", "history", "historySearch", "later", "laterSearch",
        "fav", "favDetail", "favSearch", "download", "loginPage", "account", "member", "liveRoom",
        "dynamicDetail", "articlePage", "articleList", "tools", "webview", "dlna", "sponsorBlock",
        "danmakuBlock", "liveDmBlockPage", "logs", "rank", "dmBlock",
        "dynamic", "dynamics", "profile", "mine", "liveHome", "live", "hot", "zone", "bangumi", "cinema", "pgc",
        "popularSeries", "popularWeekly", "popularPrecious", "about", "aboutPage", "webdav", "login",
        "library", "favoriteFolder", "dynTopic", "dynTopicRcmd", "topic", "topicSearch", "vote", "createVote",
        "memberDynamics", "memberVideos", "videoWeb", "follow", "fan", "following", "fans", "followSearch",
        "blackListPage", "blacklist", "followGroups", "subscription", "subDetail", "subscriptionDetail",
        "messages", "message", "replyMe", "atMe", "likeMe", "sysMsg", "msgLikeDetail", "whisper", "whisperDetail",
        "reply", "replyDetail", "mainReply", "myReply", "article", "dynamicEditor",
    ).associateBy { it.lowercase(Locale.ROOT) }

    fun parse(input: String): DeepLinkTarget? = try { parseInternal(input) } catch (_: Exception) { null }

    fun parseRegionalViewLink(input: String): DeepLinkTarget? {
        val uri = try { URI(input) } catch (_: java.net.URISyntaxException) { return null }
        if (uri.scheme?.lowercase(Locale.ROOT) !in setOf("http", "https") || uri.userInfo != null || uri.port > 65535) return null
        val host = uri.host?.lowercase(Locale.ROOT) ?: return null
        if (host != "bilibili.cn" && !host.endsWith(".bilibili.cn") &&
            host != "bilibili.tv" && !host.endsWith(".bilibili.tv")) return null
        return DeepLinkTarget("/webview", mapOf("url" to input))
    }

    fun commentSource(value: String?): DeepLinkTarget? {
        if (value == null || !isCommentSource(value)) return null
        return parse(value)?.takeUnless { it.route == "/replyDetail" }
    }

    private fun isCommentSource(value: String): Boolean {
        val uri = try { URI(value) } catch (_: java.net.URISyntaxException) { return false }
        return uri.userInfo == null && (uri.scheme == "bilibili" ||
            (uri.scheme == "https" && uri.host?.let(::ownedHost) == true))
    }

    fun parseSharedText(input: String): DeepLinkTarget? {
        parse(input)?.let { return it }
        return sharedLinks.findAll(input.take(16_384))
            .mapNotNull { parse(it.value.trimEnd('。', '，', ',', '.', ')', '）', '】', ']', '>', '"', '\'')) }
            .firstOrNull()
    }

    private fun parseInternal(input: String): DeepLinkTarget? {
        val raw = input.trim().takeIf { it.isNotEmpty() && it.length <= 16_384 } ?: return null
        identifier(raw, emptyMap())?.let { return it }
        val authority = raw.substringBefore('/').substringBefore('?').substringBefore('#').substringBefore(':').lowercase(Locale.ROOT)
        val normalized = when {
            raw.startsWith("//") -> "https:$raw"
            !raw.contains("://") && (ownedHost(authority) || authority in shortLinkHosts) -> "https://$raw"
            else -> raw
        }
        val uri = URI(normalized.replace(" ", "%20"))
        if (uri.userInfo != null || uri.port > 65535) return null
        val host = uri.host?.lowercase(Locale.ROOT) ?: return null
        val query = query(uri.rawQuery)
        val path = uri.path.orEmpty().trim('/').split('/').filter(String::isNotEmpty)
        val scheme = uri.scheme?.lowercase(Locale.ROOT)
        if (scheme in setOf("piliplus", "bilibili") && uri.port != -1) return null
        if (scheme == "piliplus") return local(host, path, query)
        if (scheme == "bilibili") return app(host, path, query)
        if (scheme !in setOf("http", "https")) return null
        if (host in shortLinkHosts) return DeepLinkTarget("/webview", mapOf("url" to normalized, "resolveShortLink" to "true"))
        if (!ownedHost(host)) return null
        if (host == "live.bilibili.com") return path.firstNotNullOfOrNull { it.numeric() }
            ?.let { DeepLinkTarget("/liveRoom", mapOf("roomId" to it)) }
        if (host == "space.bilibili.com") return space(path, query)
        if (host == "t.bilibili.com") {
            if (path.firstOrNull() == "vote") return vote(query)
            return path.firstOrNull()?.numeric()?.let { dynamic(it, query) }
        }
        if (host == "search.bilibili.com") {
            return searchResult(query) ?: DeepLinkTarget("/webview", mapOf("url" to normalized))
        }
        if (host == "music.bilibili.com") {
            if (path.none { it.contains("music-detail") }) return null
            return query["music_id"]?.takeIf { it.isMusicId() }?.let {
                DeepLinkTarget("/musicDetail", mapOf("musicId" to it))
            }
        }
        val parts = if (path.firstOrNull()?.lowercase(Locale.ROOT) in setOf("mobile", "h5", "v")) path.drop(1) else path
        return when (parts.firstOrNull()?.lowercase(Locale.ROOT)) {
            "video" -> parts.getOrNull(1)?.let { videoIdentifier(it, query) }
            "bangumi", "cheese" -> parts.lastOrNull()?.let { id ->
                if (id.startsWith("md", ignoreCase = true) && id.drop(2).numeric() != null && parts.first().equals("bangumi", true)) {
                    DeepLinkTarget("/webview", mapOf("url" to normalized))
                } else episode(id, query, parts.first().equals("cheese", true))
            }
            "opus", "dynamic" -> parts.firstNotNullOfOrNull { it.numeric() }?.let { dynamic(it, query) }
            "read", "article" -> parts.lastOrNull()?.let { article(it, query) }
            "readlist" -> parts.lastOrNull()?.withoutPrefix("rl")?.numeric()?.let { DeepLinkTarget("/articleList", mapOf("id" to it)) }
            "note", "note-app" -> query["cvid"]?.numeric()?.let { article(it, query) }
            "medialist" -> favorite(parts.lastOrNull())
            "playlist" -> (query["bvid"] ?: bv.find(uri.path)?.value)?.let { videoIdentifier(it, emptyMap()) }?.let { target ->
                playlistId.find(uri.path)?.groupValues?.get(1)?.numeric()?.let { mediaId ->
                    target.copy(arguments = target.arguments + mapOf(
                        "mediaId" to mediaId, "sourceType" to "playlist", "favTitle" to "播放列表",
                        "desc" to "true", "isContinuePlaying" to "true",
                    ))
                } ?: target
            }
            "space" -> space(parts.drop(1), query)
            "audio" -> parts.getOrNull(1)?.let { audio(it) }
            "comment" -> comment(query)
            "vote" -> vote(query)
            "topic", "topic-detail" -> query["topic_id"]?.numeric()?.let { DeepLinkTarget("/dynTopic", mapOf("id" to it)) }
            "bubble", "tribee" -> parts.lastOrNull()?.numeric()?.let { DeepLinkTarget("/bubble", mapOf("id" to it)) }
            "watchlater", "watchlaterlist", "later" -> DeepLinkTarget("/later", query)
            "history" -> DeepLinkTarget("/history", query)
            "fav", "favorite", "favorites" -> DeepLinkTarget("/fav", favoriteArgs(query))
            "match", "game" -> matchInfo(uri.path.orEmpty())
            "setting", "settings", "barsetting" -> local(parts.first().lowercase(Locale.ROOT), parts.drop(1), query)
            // Passport QR login and other owned web pages remain ordinary browser destinations.
            else -> parts.firstOrNull()?.let { identifier(it, query) } ?: DeepLinkTarget("/webview", mapOf("url" to normalized))
        }
    }

    private fun ownedHost(host: String) = host == "bilibili.com" || host.endsWith(".bilibili.com")

    private fun local(host: String, path: List<String>, query: Map<String, String>): DeepLinkTarget? {
        if (path.isNotEmpty()) return null
        if (host in setOf("root", "main", "home")) return DeepLinkTarget("/", query)
        if (host == "livearea") return DeepLinkTarget("/liveHome")
        if (host in setOf("watchlater", "watch-later")) return DeepLinkTarget("/later", query)
        if (host in setOf("favorite", "favorites")) return DeepLinkTarget("/fav", favoriteArgs(query))
        val route = localRoutes[host] ?: return null
        if (route == "barSetting" && query["key"] !in setOf("tabBarSort", "navBarSort")) return null
        if (route == "musicDetail") return query["musicId"]?.takeIf { it.isMusicId() }
            ?.let { DeepLinkTarget("/musicDetail", mapOf("musicId" to it)) }
        if (route == "dlna") {
            val url = query["url"] ?: query["mediaUrl"] ?: return null
            if (!httpUrl(url)) return null
            return DeepLinkTarget("/dlna", buildMap {
                put("url", url)
                query["title"]?.let { put("title", it) }
            })
        }
        if (route == "webview" && !httpUrl(query["url"] ?: return null)) return null
        return DeepLinkTarget("/$route", query)
    }

    private fun app(host: String, path: List<String>, query: Map<String, String>): DeepLinkTarget? = when (host) {
        "root" -> DeepLinkTarget("/")
        "video" -> path.firstOrNull()?.let { id -> videoIdentifier(id, query) ?: id.numeric()?.let { video(null, it, query) } }
        "live" -> path.firstNotNullOfOrNull { it.numeric() }?.let { DeepLinkTarget("/liveRoom", mapOf("roomId" to it)) }
        "space" -> path.firstNotNullOfOrNull { it.numeric() }?.let { DeepLinkTarget("/member", mapOf("mid" to it)) }
        "pgc" -> path.lastOrNull()?.let { episode(it, query) ?: it.numeric()?.let { n -> episode(if ("ep" in path) "ep$n" else "ss$n", query) } }
        "bangumi", "cheese" -> path.lastOrNull()?.let { episode(it, query, host == "cheese") ?: it.numeric()?.let { n -> episode("ss$n", query, host == "cheese") } }
        "opus", "following" -> path.lastOrNull()?.let { if (it.startsWith("cv", true)) article(it, query) else it.numeric()?.let { id -> dynamic(id, query) } }
        "album" -> path.firstNotNullOfOrNull { it.numeric() }?.let { DeepLinkTarget("/dynamicDetail", anchors(query) + mapOf("rid" to it)) }
        "article", "read" -> path.firstOrNull()?.let { article(it, query) }
        "audio" -> path.lastOrNull()?.let { audio(it) }
        "search" -> searchResult(query) ?: DeepLinkTarget("/search")
        "history" -> DeepLinkTarget("/history")
        "medialist" -> favorite(path.lastOrNull())
        "main" -> if (path.firstOrNull() == "favorite") DeepLinkTarget("/fav", favoriteArgs(query)) else null
        "browser" -> query["url"]?.takeIf(::httpUrl)?.let { DeepLinkTarget("/webview", mapOf("url" to it)) }
        "match", "game" -> matchInfo(path.joinToString("/"))
        "comment" -> if (path.size >= 4 && path[0] in setOf("detail", "msg_fold")) {
            comment(query + mapOf("pageType" to path[1], "oid" to path[2], "root" to path[3]), appLink = true)
        } else null
        "m.bilibili.com" -> query["topic_id"]?.numeric()?.let { DeepLinkTarget("/dynTopic", mapOf("id" to it)) }
        "music" -> if (path.firstOrNull() == "playlist") favorite(path.lastOrNull()) else null
        "rank" -> DeepLinkTarget("/rank", query)
        "livearea" -> DeepLinkTarget("/liveHome")
        "login" -> DeepLinkTarget("/loginPage")
        "download" -> DeepLinkTarget("/download")
        else -> local(host, path, query)
    }

    private fun identifier(id: String, query: Map<String, String>): DeepLinkTarget? = videoIdentifier(id, query) ?: audio(id) ?: when (id.take(2).lowercase(Locale.ROOT)) {
        "ep", "ss" -> episode(id, query)
        "cv" -> article(id, query)
        "md" -> id.drop(2).numeric()?.let { DeepLinkTarget("/webview", mapOf("url" to "https://www.bilibili.com/bangumi/media/md$it")) }
        else -> null
    }

    private fun videoIdentifier(id: String, query: Map<String, String>): DeepLinkTarget? = when {
        bv.matches(id) -> video(id.replaceRange(0, 2, "BV"), null, query)
        else -> av.matchEntire(id)?.groupValues?.get(1)?.let { video(null, it, query) }
    }

    private fun audio(id: String): DeepLinkTarget? = au.matchEntire(id)?.groupValues?.get(1)?.numeric()
        ?.let { DeepLinkTarget("/audio", mapOf("oid" to it, "itemType" to "3")) }

    private fun favorite(id: String?): DeepLinkTarget? = id?.withoutPrefix("ml")?.numeric()
        ?.let { DeepLinkTarget("/favDetail", mapOf("mediaId" to it)) }

    private fun matchInfo(path: String): DeepLinkTarget? = when {
        "match/data/detail" in path || "match/singledata" in path ->
            Regex("/?(\\d+)").find(path)?.groupValues?.get(1)?.numeric()?.let { DeepLinkTarget("/matchInfo", mapOf("cid" to it)) }
        else -> null
    }

    private fun favoriteArgs(query: Map<String, String>): Map<String, String> {
        val tab = query["tab"] ?: return query
        val index = listOf("video", "bangumi", "cinema", "article", "note", "topic", "cheese")
            .indexOfFirst { it.equals(tab, ignoreCase = true) }.takeIf { it >= 0 } ?: return query
        return query + ("tabIndex" to index.toString())
    }

    private fun space(path: List<String>, query: Map<String, String>): DeepLinkTarget? {
        val sid = query["sid"]?.numeric() ?: path.indexOf("lists").takeIf { it >= 0 }?.let { path.getOrNull(it + 1)?.numeric() }
        if (sid != null) return DeepLinkTarget("/subDetail", mapOf("id" to sid, "seasonId" to sid))
        val mid = query["mid"]?.numeric() ?: path.firstNotNullOfOrNull { it.numeric() } ?: return null
        val type = query["type"] ?: path.indexOf("relation").takeIf { it >= 0 }?.let { path.getOrNull(it + 1) }
        val route = when (type) { "follow" -> "/follow"; "fans" -> "/fan"; "followed" -> "/followed"; else -> "/member" }
        return DeepLinkTarget(route, mapOf("mid" to mid))
    }

    private fun vote(query: Map<String, String>) = query["vote_id"]?.numeric()?.let { DeepLinkTarget("/createVote", query + ("voteId" to it)) }

    private fun video(bvid: String?, aid: String?, query: Map<String, String>): DeepLinkTarget? {
        if (aid != null && aid.numeric() == null) return null
        val args = mutableMapOf<String, String>()
        bvid?.let { args["bvid"] = it }
        aid?.let { args["aid"] = it }
        listOf("cid", "p").forEach { key -> query[key]?.numeric()?.let { args[key] = it } }
        query["page"]?.takeIf { digits.matches(it) && it.toLongOrNull()?.let { n -> n >= 0 } == true }?.let { args["page"] = it }
        progress(query)?.let { args["progress"] = it.toString(); args["startMs"] = it.toString() }
        args.putAll(anchors(query))
        return DeepLinkTarget("/videoV", args)
    }

    private fun dynamic(id: String, query: Map<String, String>) = DeepLinkTarget(
        "/dynamicDetail", anchors(query) + if (query["type"] == "2") mapOf("rid" to id) else mapOf("id" to id, "dynId" to id),
    )

    private fun episode(id: String, query: Map<String, String>, cheese: Boolean = false): DeepLinkTarget? {
        val kind = id.take(2).lowercase(Locale.ROOT)
        val number = id.drop(2).numeric() ?: return null
        if (kind !in setOf("ep", "ss")) return null
        val args = mutableMapOf(if (kind == "ep") "epId" to number else "seasonId" to number)
        if (cheese) args["isPgc"] = "false"
        progress(query)?.let { args["progress"] = it.toString(); args["startMs"] = it.toString() }
        return DeepLinkTarget("/videoV", args)
    }

    private fun article(id: String, query: Map<String, String>): DeepLinkTarget? {
        if (id.startsWith("rl", true)) return id.drop(2).numeric()?.let { DeepLinkTarget("/articleList", mapOf("id" to it)) }
        val number = id.withoutPrefix("cv").numeric() ?: return null
        return DeepLinkTarget("/articlePage", anchors(query) + mapOf("id" to number, "cvid" to number, "type" to "read"))
    }

    private fun searchResult(query: Map<String, String>) = query["keyword"]
        ?.let { DeepLinkTarget("/searchResult", mapOf("keyword" to it)) }

    private fun comment(query: Map<String, String>, appLink: Boolean = false): DeepLinkTarget? {
        val oid = query["oid"]?.numeric() ?: return null
        val root = query["root"]?.numeric() ?: return null
        val anchor = query["anchor"] ?: query["comment_secondary_id"]
        val args = mapOf("rootRpId" to root, "comment_root_id" to root) +
            (anchor?.numeric()?.let { mapOf("secondRpId" to it, "comment_secondary_id" to it) } ?: emptyMap())
        val type = query["pageType"]
        if (appLink && (type?.toIntOrNull() ?: 0) <= 0) return null
        return if (type in setOf("11", "12", "17")) {
            val id = if (appLink && type != "17") {
                query["enterUri"]?.let { URI(it).path.orEmpty().trim('/').split('/').firstNotNullOfOrNull { part -> part.numeric() } } ?: return null
            } else oid
            dynamic(id, emptyMap()).let { it.copy(arguments = it.arguments + args) }
        } else if (appLink && type != "1" && type != null) {
            val source = if (type == "16" && "enterUri" !in query) "bilibili://following/detail/$oid"
            else query["enterUri"]?.removePrefix("enterUri=")?.let { value ->
                if (value.startsWith("https%3A", true)) URLDecoder.decode(value, "UTF-8") else value
            }?.takeIf(::isCommentSource)
            DeepLinkTarget("/replyDetail", args + buildMap {
                put("oid", oid)
                put("root", root)
                put("type", type)
                if (source != null) put("enterUri", source)
            })
        } else video(null, oid, emptyMap())?.let { it.copy(arguments = it.arguments + args) }
    }

    private fun anchors(query: Map<String, String>): Map<String, String> = buildMap {
        query["comment_root_id"]?.numeric()?.let { put("rootRpId", it); put("comment_root_id", it) }
        query["comment_secondary_id"]?.numeric()?.let { put("secondRpId", it); put("comment_secondary_id", it) }
    }

    private fun progress(query: Map<String, String>): Long? {
        query["start_progress"]?.let { return it.toLongOrNull()?.coerceAtLeast(0) }
        query["dm_progress"]?.let { return it.toLongOrNull()?.let { ms -> max(0, max(0, ms) - 3_000) } }
        return query["t"]?.toDoubleOrNull()?.takeIf { it.isFinite() && it >= 0 && it < Long.MAX_VALUE / 1_000.0 }?.times(1_000)?.toLong()
    }

    private fun httpUrl(value: String): Boolean = URI(value).let {
        it.scheme?.lowercase(Locale.ROOT) in setOf("http", "https") && it.host != null && it.userInfo == null
    }

    private fun query(raw: String?): Map<String, String> = buildMap {
        raw?.split('&')?.forEach { pair ->
            val parts = pair.split('=', limit = 2)
            val key = URLDecoder.decode(parts[0], StandardCharsets.UTF_8.name())
            val value = URLDecoder.decode(parts.getOrElse(1) { "" }, StandardCharsets.UTF_8.name())
            if (!containsKey(key)) put(key, value)
        }
    }

    private fun String.withoutPrefix(prefix: String): String = if (startsWith(prefix, ignoreCase = true)) drop(prefix.length) else this
    private fun String.numeric(): String? = takeIf { digits.matches(it) && it.toLongOrNull()?.let { n -> n > 0 } == true }
}
