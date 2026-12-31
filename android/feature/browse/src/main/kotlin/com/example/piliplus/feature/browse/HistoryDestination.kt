package com.example.piliplus.feature.browse

import kotlinx.serialization.json.JsonObject

fun JsonObject.offlineHistoryRoom() =
    firstText(obj("history").str("business"), str("business")) == "live" && number("live_status") != 1L

/** Mine, history and history search all call Flutter's onPushHistory. */
fun JsonObject.historyDestination(): Pair<String, Map<String, String>>? {
    val record = obj("history")
    val business = firstText(record.str("business"), str("business"))
    val oid = record.number("oid", number("oid"))
    if ("article" in business) {
        val id = if (business == "article-list") record.number("cid") else oid
        if (id <= 0) return null
        return "article" to mapOf("id" to id.toString(), "type" to "read")
    }
    if (business == "live") {
        if (number("live_status") != 1L || oid <= 0) return null
        return "live" to mapOf("roomId" to oid.toString())
    }
    val args = buildMap {
        str("progress").toLongOrNull()?.let { put("startMs", (it.coerceAtLeast(0) * 1000).toString()) }
        when (business) {
            "pgc" -> {
                val episode = firstText(record.str("epid"), str("epid"))
                if ((episode.toLongOrNull() ?: 0L) <= 0) return null
                put("epId", episode)
            }
            "cheese" -> {
                putAll(episodeArgs(str("uri")) ?: return null)
                put("videoType", "pugv")
                if (oid > 0) put("aid", oid.toString())
            }
            else -> {
                val bvid = firstText(record.str("bvid"), str("bvid"))
                if (oid <= 0 && bvid.isBlank()) return null
                if (oid > 0) put("aid", oid.toString())
                if (bvid.isNotBlank()) put("bvid", bvid)
                if (record.number("cid") > 0) put("cid", record.str("cid"))
                else if (record.number("page") > 0) put("p", record.str("page"))
            }
        }
    }
    return "video" to args
}
