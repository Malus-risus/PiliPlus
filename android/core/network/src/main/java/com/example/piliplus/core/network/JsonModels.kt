package com.example.piliplus.core.network

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull

class ApiException(
    val code: Int,
    message: String,
    val payload: JsonObject? = null,
    cause: Throwable? = null,
) : Exception(message, cause)

fun JsonObject.string(key: String, default: String = ""): String =
    (this[key] as? JsonPrimitive)?.contentOrNull ?: default

fun JsonObject.long(key: String, default: Long = 0): Long =
    (this[key] as? JsonPrimitive)?.longOrNull ?: default

fun JsonObject.int(key: String, default: Int = 0): Int =
    (this[key] as? JsonPrimitive)?.intOrNull ?: default

fun JsonObject.boolean(key: String, default: Boolean = false): Boolean =
    (this[key] as? JsonPrimitive)?.let { it.booleanOrNull ?: it.intOrNull?.let { number -> number != 0 } } ?: default

fun JsonObject.obj(key: String): JsonObject = this[key] as? JsonObject ?: JsonObject(emptyMap())
fun JsonObject.array(key: String): JsonArray = this[key] as? JsonArray ?: JsonArray(emptyList())

fun JsonElement?.asObject(): JsonObject = this as? JsonObject ?: JsonObject(emptyMap())

data class VideoSummary(
    val bvid: String,
    val aid: Long,
    val title: String,
    val picture: String,
    val duration: Long,
    val ownerName: String,
    val ownerMid: Long,
    val views: Long,
    val danmaku: Long,
    val raw: JsonObject,
) {
    companion object {
        fun fromJson(item: JsonObject): VideoSummary {
            val owner = item.obj("owner")
            val stats = item.obj("stat")
            val duration = item.string("duration").let { raw ->
                if (':' in raw) raw.split(':').fold(0L) { total, field -> total * 60 + (field.toLongOrNull() ?: 0) }
                else raw.toLongOrNull() ?: 0
            }
            return VideoSummary(
                bvid = item.string("bvid"),
                aid = item.long("aid", item.long("id")),
                title = item.string("title"),
                picture = normalizeUrl(item.string("pic", item.string("cover"))),
                duration = duration,
                ownerName = owner.string("name", item.string("author")),
                ownerMid = owner.long("mid", item.long("mid")),
                views = stats.long("view", item.long("play")),
                danmaku = stats.long("danmaku", item.long("video_review")),
                raw = item,
            )
        }
    }
}

data class PagedVideos(val items: List<VideoSummary>, val hasMore: Boolean, val raw: JsonObject)

fun normalizeUrl(url: String): String = when {
    url.startsWith("//") -> "https:$url"
    url.startsWith("http://") -> "https://${url.removePrefix("http://")}"
    else -> url
}
