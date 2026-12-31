package com.example.piliplus.feature.browse

import java.net.URI
import java.net.URLDecoder
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale

/** NumUtils.parseNum reads the first number and its Chinese unit, including app cover statistics. */
internal fun parseDisplayCount(text: String): Long {
    val match = Regex("""([\d.]+)([千万亿])?""").find(text) ?: return 0
    val value = match.groupValues[1].toDoubleOrNull() ?: return 0
    val multiplier = when (match.groupValues[2]) { "千" -> 1_000; "万" -> 10_000; "亿" -> 100_000_000; else -> 1 }
    return (value * multiplier).toLong()
}

internal fun browseAvToBv(aid: Long): String = com.example.piliplus.core.network.avToBv(aid)

internal fun browseIsVerticalFromUri(value: String): Boolean {
    val query = runCatching { URI(value).rawQuery }.getOrNull() ?: return false
    val parameters = runCatching {
        query.split('&').mapNotNull { part ->
            if ('=' !in part) null else
                URLDecoder.decode(part.substringBefore('='), "UTF-8") to
                    URLDecoder.decode(part.substringAfter('='), "UTF-8")
        }.toMap()
    }.getOrNull() ?: return false
    val width = parameters["player_width"]?.toIntOrNull() ?: return false
    val height = parameters["player_height"]?.toIntOrNull() ?: return false
    return if (parameters["player_rotate"] == "1") width > height else height > width
}

private val episodeLink = Regex("(ep|ss)([0-9]+)")

internal fun episodeArgs(uri: String): Map<String, String>? {
    val (kind, id) = episodeLink.find(uri)?.destructured ?: return null
    if ((id.toLongOrNull() ?: 0L) <= 0L) return null
    return mapOf((if (kind == "ss") "seasonId" else "epId") to id)
}

/** Keep season/episode URLs and app schemes playable through the existing video contract. */
internal fun browseUrlDestination(value: String): Pair<String, Map<String, String>>? {
    if (value.isBlank()) return null
    val url = if (value.startsWith("//")) "https:$value" else value
    val uri = runCatching { URI(url) }.getOrNull() ?: return null
    val scheme = uri.scheme?.lowercase(Locale.ROOT) ?: return null
    val host = uri.host.orEmpty().lowercase(Locale.ROOT)
    val path = uri.path.orEmpty()
    val bili = host == "bilibili.com" || host.endsWith(".bilibili.com")
    if (scheme == "bilibili") {
        val id = Regex("""\d+""").find(path)?.value
        when (host) {
            "cheese" -> if (id != null) return "video" to mapOf("videoType" to "pugv",
                (if ("/ep/" in path || "/ep$id" in path) "epid" else "seasonId") to id)
            "pgc" -> if (id != null) return "video" to mapOf(
                (if ("/ep/" in path) "epid" else "seasonId") to id)
            "bangumi" -> if (id != null && path.startsWith("/season")) return "video" to mapOf("seasonId" to id)
            "video" -> {
                val bvid = Regex("""(?i)BV1[0-9a-z]{9}""").find(path)?.value
                if (bvid != null) return "video" to mapOf("bvid" to bvid)
                if (id != null) return "video" to mapOf("aid" to id)
            }
            "opus" -> if (id != null) return "dynamicDetail" to mapOf("id" to id)
            "space" -> if (id != null) return "member" to mapOf("mid" to id)
        }
        return null
    }
    if (scheme !in setOf("https", "http") || host.isBlank()) return null
    if (bili) {
        Regex("""/(bangumi|cheese)/play/(ss|ep)(\d+)""").find(path)?.let {
            val (type, kind, id) = it.destructured
            return "video" to buildMap {
                put(if (kind == "ss") "seasonId" else "epid", id)
                if (type == "cheese") put("videoType", "pugv")
            }
        }
        Regex("""/video/(BV[0-9A-Za-z]+|av\d+)""").find(path)?.groupValues?.get(1)?.let {
            return "video" to if (it.startsWith("av")) mapOf("aid" to it.removePrefix("av"))
                else mapOf("bvid" to it)
        }
        if (host == "t.bilibili.com" || path.startsWith("/opus/")) {
            Regex("""\d+""").find(path)?.value?.let { return "dynamicDetail" to mapOf("id" to it) }
        }
    }
    return "webview" to mapOf("url" to url)
}

internal fun browseDuration(seconds: Long): String {
    val duration = seconds.coerceAtLeast(0)
    val minutes = (duration / 60 % 60).toString().padStart(2, '0')
    val remainder = (duration % 60).toString().padStart(2, '0')
    return if (duration < 3600) "$minutes:$remainder"
        else (duration / 3600).toString().padStart(2, '0') + ":$minutes:$remainder"
}

internal fun historyViewTime(seconds: Long, nowSeconds: Long = System.currentTimeMillis() / 1000): String {
    if (seconds == 0L) return ""
    val zone = ZoneId.systemDefault()
    val today = Instant.ofEpochSecond(nowSeconds).atZone(zone).toLocalDate()
    val date = Instant.ofEpochSecond(seconds).atZone(zone)
    val pattern = when (date.toLocalDate()) {
        today -> "今天 HH:mm"
        today.minusDays(1) -> "昨天 HH:mm"
        else -> if (date.year == today.year) "MM-dd HH:mm" else "yyyy-MM-dd HH:mm"
    }
    return date.format(DateTimeFormatter.ofPattern(pattern, Locale.ROOT))
}

internal fun browsePubdate(
    seconds: Long?, nowSeconds: Long = System.currentTimeMillis() / 1000, compact: Boolean = false,
): String {
    if (seconds == null || seconds == 0L) return ""
    val minutes = (nowSeconds - seconds) / 60
    if (minutes < 1) return "刚刚"
    if (minutes < 60) return "${minutes}分钟前"
    val hours = minutes / 60
    if (hours < 24) return "${hours}小时前"
    val zone = ZoneId.systemDefault()
    val now = Instant.ofEpochSecond(nowSeconds).atZone(zone)
    val date = Instant.ofEpochSecond(seconds).atZone(zone)
    val days = ChronoUnit.DAYS.between(date.toLocalDate().atStartOfDay(zone).toInstant(),
        now.toLocalDate().atStartOfDay(zone).toInstant())
    if (days == 1L) return "昨天 " + date.format(DateTimeFormatter.ofPattern("HH:mm", Locale.ROOT))
    if (days < 4) return "${days}天前"
    return date.format(DateTimeFormatter.ofPattern(
        if (now.year == date.year) { if (compact) "M-d" else "MM-dd" }
        else if (compact) "yy-M-d" else "yyyy-MM-dd", Locale.ROOT))
}
