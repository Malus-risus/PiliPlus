package com.example.piliplus.feature.tools

import java.net.URI
import java.net.URLDecoder
import java.nio.charset.StandardCharsets
import kotlin.math.max

data class DeepLinkTarget(val route: String, val arguments: Map<String, String> = emptyMap())

/** Pure JVM parser. Opening links and resolving short-link redirects belong to the Android UI. */
object DeepLinkParser {
    private val bv = Regex("(?i)^bv1[0-9a-z]{9}$")
    private val av = Regex("(?i)^av([0-9]+)$")
    private val au = Regex("(?i)^au([0-9]+)$")
    private val digits = Regex("^[0-9]+$")
    private val shortLinkHosts = setOf("b23.tv", "www.b23.tv", "bili2233.cn", "www.bili2233.cn")

    fun parse(input: String): DeepLinkTarget? = try { parseInternal(input) } catch (_: Exception) { null }

    fun parseSharedText(input: String): DeepLinkTarget? {
        parse(input)?.let { return it }
        return Regex("(?:https?://|bilibili://)[^\\s]+|(?i:BV1[0-9a-z]{9}|av[0-9]+)").findAll(input.take(16_384))
            .mapNotNull { parse(it.value.trimEnd('。', '，', ',', '.', ')', '）', '】')) }.firstOrNull()
    }

    private fun parseInternal(input: String): DeepLinkTarget? {
        val raw = input.trim().takeIf { it.isNotEmpty() && it.length <= 16_384 } ?: return null
        if (bv.matches(raw)) return video(raw.replaceRange(0, 2, "BV"), null, emptyMap())
        av.matchEntire(raw)?.groupValues?.get(1)?.let { return video(null, it, emptyMap()) }
        val normalized = when {
            raw.startsWith("//") -> "https:$raw"
            !raw.contains("://") && (
                raw.substringBefore('/').endsWith("bilibili.com") ||
                    raw.substringBefore('/').lowercase() in shortLinkHosts
            ) -> "https://$raw"
            else -> raw
        }
        val uri = URI(normalized.replace(" ", "%20"))
        if (uri.userInfo != null) return null
        val host = uri.host?.lowercase() ?: return null
        val query = query(uri.rawQuery)
        val path = uri.path.orEmpty().trim('/').split('/').filter(String::isNotEmpty)
        val scheme = uri.scheme?.lowercase()
        if (scheme == "bilibili") return app(host, path, query)
        if (scheme !in setOf("http", "https")) return null
        if (host in shortLinkHosts) return DeepLinkTarget("/webview", mapOf("url" to normalized, "resolveShortLink" to "true"))
        if (host != "bilibili.com" && !host.endsWith(".bilibili.com")) return null
        if (host == "live.bilibili.com") return path.firstOrNull()?.numeric()?.let { DeepLinkTarget("/liveRoom", mapOf("roomId" to it)) }
        if (host == "space.bilibili.com") return path.firstOrNull()?.numeric()?.let { DeepLinkTarget("/member", mapOf("mid" to it)) }
        if (host == "t.bilibili.com") return path.firstOrNull()?.numeric()?.let { dynamic(it, query) }
        if (host == "search.bilibili.com") return search(query)
        if (host == "music.bilibili.com") {
            if (path.lastOrNull() !in setOf("music-detail", "h5-music-detail")) return null
            return query["music_id"]?.takeIf { it.startsWith("MA") }?.let {
                DeepLinkTarget("/musicDetail", mapOf("musicId" to it))
            }
        }
        return when (path.firstOrNull()?.lowercase()) {
            "video" -> path.getOrNull(1)?.let { id ->
                if (bv.matches(id)) video(id.replaceRange(0, 2, "BV"), null, query)
                else av.matchEntire(id)?.groupValues?.get(1)?.let { video(null, it, query) }
            }
            "bangumi", "cheese" -> path.lastOrNull()?.let { episode(it, query, path.first() == "cheese") }
            "opus", "dynamic" -> path.getOrNull(1)?.numeric()?.let { dynamic(it, query) }
            "read" -> path.lastOrNull()?.let { article(it, query) }
            "readlist" -> path.lastOrNull()?.removePrefix("rl")?.numeric()?.let { DeepLinkTarget("/articleList", mapOf("id" to it)) }
            "medialist" -> path.lastOrNull()?.removePrefix("ml")?.numeric()?.let { DeepLinkTarget("/favDetail", mapOf("mediaId" to it)) }
            "space" -> path.getOrNull(1)?.numeric()?.let { DeepLinkTarget("/member", mapOf("mid" to it)) }
            "search" -> search(query)
            "audio" -> path.getOrNull(1)?.let { au.matchEntire(it)?.groupValues?.get(1) }?.numeric()
                ?.let { DeepLinkTarget("/audio", mapOf("oid" to it, "itemType" to "3")) }
            "h5" -> when (path.getOrNull(1)) {
                "comment" -> comment(query)
                "vote" -> query["vote_id"]?.numeric()?.let { DeepLinkTarget("/createVote", query + ("voteId" to it)) }
                else -> null
            }
            "topic", "topic-detail" -> query["topic_id"]?.numeric()?.let { DeepLinkTarget("/dynTopic", mapOf("id" to it)) }
            "bubble", "tribee" -> path.lastOrNull()?.numeric()?.let { DeepLinkTarget("/bubble", mapOf("id" to it)) }
            else -> null
        }
    }

    private fun app(host: String, path: List<String>, query: Map<String, String>): DeepLinkTarget? = when (host) {
        "root" -> DeepLinkTarget("/")
        "video" -> path.firstOrNull()?.let { id ->
            when {
                bv.matches(id) -> video(id.replaceRange(0, 2, "BV"), null, query)
                id.numeric() != null -> video(null, id, query)
                else -> null
            }
        }
        "live" -> path.firstOrNull()?.numeric()?.let { DeepLinkTarget("/liveRoom", mapOf("roomId" to it)) }
        "space" -> path.lastOrNull()?.numeric()?.let { DeepLinkTarget("/member", mapOf("mid" to it)) }
        "pgc" -> path.lastOrNull()?.numeric()?.let { episode(if ("ep" in path) "ep$it" else "ss$it", query) }
        "bangumi", "cheese" -> path.lastOrNull()?.numeric()?.let { episode("ss$it", query, host == "cheese") }
        "opus", "following" -> path.lastOrNull()?.let { if (it.startsWith("cv")) article(it, query) else it.numeric()?.let { id -> dynamic(id, query) } }
        "album" -> path.lastOrNull()?.numeric()?.let { DeepLinkTarget("/dynamicDetail", anchors(query) + mapOf("rid" to it)) }
        "article" -> path.firstOrNull()?.numeric()?.let { article("cv$it", query) }
        "search" -> search(query)
        "history" -> DeepLinkTarget("/history")
        "medialist" -> path.lastOrNull()?.numeric()?.let { DeepLinkTarget("/favDetail", mapOf("mediaId" to it)) }
        "main" -> if (path.firstOrNull() == "favorite") DeepLinkTarget("/fav", query) else null
        "browser" -> query["url"]?.let { nested ->
            val uri = URI(nested)
            if (uri.scheme in setOf("http", "https") && uri.host != null) DeepLinkTarget("/webview", mapOf("url" to nested)) else null
        }
        "comment" -> if (path.size >= 4 && path[0] in setOf("detail", "msg_fold")) {
            comment(mapOf("pageType" to path[1], "oid" to path[2], "root" to path[3]) + query)
        } else null
        "m.bilibili.com" -> query["topic_id"]?.numeric()?.let { DeepLinkTarget("/dynTopic", mapOf("id" to it)) }
        "rank" -> DeepLinkTarget("/rank", query)
        "livearea" -> DeepLinkTarget("/unavailable", mapOf("reason" to "直播目录尚未完成迁移"))
        else -> null
    }

    private fun video(bvid: String?, aid: String?, query: Map<String, String>): DeepLinkTarget? {
        if (aid != null && aid.numeric() == null) return null
        val args = mutableMapOf<String, String>()
        bvid?.let { args["bvid"] = it }
        aid?.let { args["aid"] = it }
        listOf("cid", "p", "page").forEach { key -> query[key]?.numeric()?.let { args[key] = it } }
        progress(query)?.let { args["progress"] = it.toString(); args["startMs"] = it.toString() }
        args.putAll(anchors(query))
        return DeepLinkTarget("/videoV", args)
    }

    private fun dynamic(id: String, query: Map<String, String>) = DeepLinkTarget("/dynamicDetail", anchors(query) + mapOf("id" to id, "dynId" to id))

    private fun episode(id: String, query: Map<String, String>, cheese: Boolean = false): DeepLinkTarget? {
        val kind = id.take(2).lowercase()
        val number = id.drop(2).numeric() ?: return null
        if (kind !in setOf("ep", "ss")) return null
        val args = mutableMapOf(if (kind == "ep") "epId" to number else "seasonId" to number)
        if (cheese) args["isPgc"] = "false"
        progress(query)?.let { args["progress"] = it.toString(); args["startMs"] = it.toString() }
        return DeepLinkTarget("/videoV", args)
    }

    private fun article(id: String, query: Map<String, String>): DeepLinkTarget? {
        if (id.startsWith("rl")) return id.drop(2).numeric()?.let { DeepLinkTarget("/articleList", mapOf("id" to it)) }
        val number = id.removePrefix("cv").numeric() ?: return null
        return DeepLinkTarget("/articlePage", anchors(query) + mapOf("id" to number, "cvid" to number, "type" to "read"))
    }

    private fun search(query: Map<String, String>) = query["keyword"]?.takeIf(String::isNotBlank)
        ?.let { DeepLinkTarget("/searchResult", mapOf("keyword" to it)) } ?: DeepLinkTarget("/search")

    private fun comment(query: Map<String, String>): DeepLinkTarget? {
        val oid = query["oid"]?.numeric() ?: return null
        val root = query["root"]?.numeric() ?: return null
        val anchor = query["comment_secondary_id"] ?: query["anchor"]
        val args = mapOf("rootRpId" to root, "comment_root_id" to root) +
            (anchor?.numeric()?.let { mapOf("secondRpId" to it, "comment_secondary_id" to it) } ?: emptyMap())
        return if (query["pageType"] in setOf("11", "16", "17")) dynamic(oid, emptyMap()).let { it.copy(arguments = it.arguments + args) }
        else video(null, oid, emptyMap())?.let { it.copy(arguments = it.arguments + args) }
    }

    private fun anchors(query: Map<String, String>): Map<String, String> = buildMap {
        query["comment_root_id"]?.numeric()?.let { put("rootRpId", it); put("comment_root_id", it) }
        query["comment_secondary_id"]?.numeric()?.let { put("secondRpId", it); put("comment_secondary_id", it) }
    }

    private fun progress(query: Map<String, String>): Long? {
        query["start_progress"]?.toLongOrNull()?.let { return max(0, it) }
        query["dm_progress"]?.toLongOrNull()?.let { return max(0, max(0, it) - 3_000) }
        return query["t"]?.toDoubleOrNull()?.takeIf { it.isFinite() && it >= 0 && it <= Long.MAX_VALUE / 1_000.0 }?.times(1_000)?.toLong()
    }

    private fun query(raw: String?): Map<String, String> = buildMap {
        raw?.split('&')?.forEach { pair ->
            val parts = pair.split('=', limit = 2)
            val key = URLDecoder.decode(parts[0], StandardCharsets.UTF_8.name())
            val value = URLDecoder.decode(parts.getOrElse(1) { "" }, StandardCharsets.UTF_8.name())
            if (!containsKey(key)) put(key, value)
        }
    }

    private fun String.numeric(): String? = takeIf { digits.matches(it) && it.toLongOrNull()?.let { n -> n > 0 } == true }
}
