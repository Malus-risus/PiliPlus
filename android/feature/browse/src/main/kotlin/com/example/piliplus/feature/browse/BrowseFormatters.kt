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

internal fun browseAvToBv(aid: Long): String {
    require(aid in 0..2_251_799_813_685_247L) { "视频 aid 无效" }
    val alphabet = "FcwAPNKTMug3GV5Lj7EJnHpWsx4tb8haYeviqBz6rkCy12mUSDQX9RdoZf"
    val result = "BV1000000000".toCharArray()
    var index = result.lastIndex
    var value = ((1L shl 51) or aid) xor 23_442_827_791_579L
    while (value > 0) {
        result[index--] = alphabet[(value % 58).toInt()]
        value /= 58
    }
    fun swap(first: Int, second: Int) {
        val before = result[first]
        result[first] = result[second]
        result[second] = before
    }
    swap(3, 9)
    swap(4, 7)
    return result.concatToString()
}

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
        Regex("""/bangumi/play/(ss|ep)(\d+)""").find(path)?.let {
            return "video" to mapOf((if (it.groupValues[1] == "ss") "seasonId" else "epid") to it.groupValues[2])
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
