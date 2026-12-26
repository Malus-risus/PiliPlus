package com.example.piliplus.core.network

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.longOrNull

fun avToBv(aid: Long): String {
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

private fun JsonObject.invalid(key: String): Nothing = throw ApiException(-32700, "浏览响应 $key 格式错误", this)

private fun JsonObject.optionalId(key: String): Long? {
    val value = this[key]?.takeUnless { it == JsonNull } ?: return null
    return (value as? JsonPrimitive)?.takeUnless { it.isString }?.longOrNull ?: invalid(key)
}

private fun JsonObject.optionalText(key: String): String? {
    val value = this[key]?.takeUnless { it == JsonNull } ?: return null
    return (value as? JsonPrimitive)?.takeIf { it.isString }?.content ?: invalid(key)
}

private fun JsonObject.objectList(key: String): List<JsonObject> {
    val values = this[key]?.takeUnless { it == JsonNull } ?: return emptyList()
    return (values as? JsonArray ?: invalid(key)).map { it as? JsonObject ?: invalid(key) }
}

fun JsonObject.episodeId(pugv: Boolean): Long? =
    (if (pugv) optionalId("id") else optionalId("ep_id") ?: optionalId("id"))?.takeIf { it > 0 }

data class SeasonEpisode(val episode: JsonObject, val episodes: List<JsonObject>, val sectionIndex: Int?)

/** PageUtils.viewPugv prefers aid; PgcInfoModel.findEpisode searches the main list before sections. */
fun JsonObject.findEpisode(epId: Long?, pugv: Boolean, aid: Long? = null): SeasonEpisode? {
    val preferred = epId ?: obj("user_status").obj("progress").optionalId("last_ep_id")
    val main = objectList("episodes")
    fun List<JsonObject>.match(): JsonObject? = firstOrNull {
        if (pugv && aid != null) it.optionalId("aid") == aid
        else preferred != null && it.episodeId(pugv) == preferred
    }
    main.match()?.let { return SeasonEpisode(it, main, null) }
    val sections = if (pugv) emptyList() else objectList("section").map { it.objectList("episodes") }
    sections.forEachIndexed { index, episodes ->
        episodes.match()?.let { return SeasonEpisode(it, episodes, index) }
    }
    main.firstOrNull()?.let { return SeasonEpisode(it, main, null) }
    val first = sections.firstOrNull() ?: return null
    return first.firstOrNull()?.let { SeasonEpisode(it, first, 0) }
}

fun JsonObject.resolveEpisode(args: Map<String, String>): Map<String, String> {
    val pugv = args["videoType"] == "pugv" || args["isPgc"] == "false"
    val epId = (args["epId"] ?: args["epid"])?.toLongOrNull()?.takeIf { it > 0 }
    val selected = findEpisode(epId, pugv, args["aid"]?.toLongOrNull()?.takeIf { it > 0 })
        ?: throw ApiException(-32700, if (pugv) "资源加载失败" else "剧集为空", this)
    val episode = selected.episode
    val id = episode.episodeId(pugv) ?: throw ApiException(-32700, "剧集编号缺失", episode)
    val cid = episode.optionalId("cid")?.takeIf { it > 0 } ?: throw ApiException(-32700, "剧集 cid 缺失", episode)
    val aid = episode.optionalId("aid")?.takeIf { it > 0 }
    val bvid = if (pugv) aid?.let(::avToBv) ?: throw ApiException(-32700, "资源加载失败", episode)
        else episode.optionalText("bvid")?.takeIf(String::isNotBlank) ?: throw ApiException(-32700, "剧集 bvid 缺失", episode)
    val seasonId = optionalId("season_id") ?: args["seasonId"]?.toLongOrNull()
    return buildMap {
        putAll(args - "sectionIndex" - "aid")
        put("videoType", if (pugv) "pugv" else "pgc")
        put("epId", id.toString())
        put("epid", id.toString())
        put("cid", cid.toString())
        put("bvid", bvid)
        aid?.let { put("aid", it.toString()) }
        seasonId?.let { put("seasonId", it.toString()) }
        selected.sectionIndex?.let { put("sectionIndex", it.toString()) }
        put("cover", episode.optionalText("cover").orEmpty())
        if (!pugv) put("title", episode.optionalText("title").orEmpty())
    }
}
