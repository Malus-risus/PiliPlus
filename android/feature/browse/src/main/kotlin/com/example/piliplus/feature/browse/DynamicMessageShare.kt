package com.example.piliplus.feature.browse

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put

private const val DYNAMIC_MESSAGE_SOURCE = 11

internal fun canShareDynamicToMessage(item: JsonObject): Boolean = dynamicMessageShareSource(item) != null

private fun dynamicMessageShareSource(item: JsonObject): Int? {
    val source = when (item.obj("basic").shareInteger("comment_type")) {
        11L -> 2
        12L -> 6
        17L -> DYNAMIC_MESSAGE_SOURCE
        else -> return null
    }
    return source.takeIf { item.at("modules", "module_dynamic", "major", "blocked") == null }
}

internal fun dynamicMessageShareContent(item: JsonObject): JsonObject? {
    val source = dynamicMessageShareSource(item) ?: return null
    val basic = item.obj("basic")
    val modules = item.obj("modules")
    val dynamic = modules.obj("module_dynamic")
    val major = dynamic.obj("major")
    val isDynamic = source == DYNAMIC_MESSAGE_SOURCE
    val id = if (isDynamic) {
        item["id_str"] ?: JsonNull
    } else {
        JsonPrimitive(basic.shareText("rid_str") ?: return null)
    }
    val author = modules["module_author"] as? JsonObject ?: return null
    val opus = major.obj("opus")
    val title = dynamic.obj("desc").shareText("text") ?: opus.obj("summary").shareText("text") ?: return null
    val thumb = if (isDynamic) author.shareText("face") else {
        ((opus["pics"] as? JsonArray)?.firstOrNull() as? JsonObject)?.shareText("url")
    }
    return buildJsonObject {
        put("id", id)
        put("title", title)
        put("headline", "")
        put("source", source)
        if (!thumb.isNullOrEmpty()) put("thumb", thumb)
        put("author", author.shareText("name"))
        put("author_id", author.shareInteger("mid").toString())
    }
}

private fun JsonObject.shareText(key: String): String? =
    (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content

private fun JsonObject.shareInteger(key: String): Long? {
    val value = this[key] as? JsonPrimitive ?: return null
    val text = value.contentOrNull ?: return null
    return text.trim().toLongOrNull()
        ?: if (value.isString) null else text.toDoubleOrNull()?.takeIf(Double::isFinite)?.toLong()
}
