package com.example.piliplus.feature.player

import com.example.piliplus.core.network.ApiException
import com.example.piliplus.core.network.BiliEndpoints
import com.example.piliplus.core.network.BiliRepository
import kotlin.random.Random
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.json.*

internal data class LiveSuperChat(
    val id: Long,
    val uid: Long,
    val price: Long,
    val backgroundImage: String?,
    val backgroundColor: String,
    val backgroundBottomColor: String,
    val backgroundPriceColor: String,
    val messageFontColor: String,
    val startTime: Long,
    val endTime: Long,
    val message: String,
    val token: String,
    val ts: Long,
    val userInfo: LiveSuperChatUser,
    val medal: JsonObject?,
    val roomId: Long,
) : LiveRoomMessage {
    fun copyJson(): String = superChatCopyJson.encodeToString(JsonObject.serializer(), buildJsonObject {
        put("id", id)
        put("uid", uid)
        put("price", price)
        put("background_image", backgroundImage)
        put("background_color", backgroundColor)
        put("background_bottom_color", backgroundBottomColor)
        put("background_price_color", backgroundPriceColor)
        put("message_font_color", messageFontColor)
        put("start_time", startTime)
        put("end_time", endTime)
        put("message", message)
        put("token", token)
        put("ts", ts)
        putJsonObject("user_info") {
            put("face", userInfo.face)
            put("face_frame", userInfo.faceFrame)
            put("uname", userInfo.name)
            put("name_color", userInfo.nameColor)
        }
        medal?.let { put("medal", it) }
        put("roomid", roomId)
    })
}

internal data class LiveSuperChatUser(val face: String, val faceFrame: String?, val name: String, val nameColor: String)

@OptIn(ExperimentalSerializationApi::class)
private val superChatCopyJson = Json {
    prettyPrint = true
    prettyPrintIndent = "    "
}

internal suspend fun BiliRepository.liveSuperChatHistory(roomId: Long, showMedal: Boolean): List<LiveSuperChat> {
    // get() normalizes null or non-object data into an object, hiding a malformed batch.
    val envelope = api.getEnvelope(BiliEndpoints.superChatMsg, mapOf("room_id" to roomId))
    val code = (envelope.getValue("code") as JsonPrimitive).int
    if (code != 0) throw ApiException(code, envelope.text("message", "请求失败（$code）"), envelope)
    val data = envelope["data"] as? JsonObject ?: invalidSuperChat("data")
    val list = data["list"].nonNull() ?: return emptyList()
    return (list as? JsonArray ?: invalidSuperChat("list")).map { entry ->
        (entry as? JsonObject ?: invalidSuperChat("list[]")).parseSuperChat(roomId, showMedal)
    }
}

internal fun liveSuperChat(event: JsonObject, roomId: Long, showMedal: Boolean): LiveSuperChat? {
    if (event["cmd"] != JsonPrimitive("SUPER_CHAT_MESSAGE")) return null
    val data = event["data"] as? JsonObject ?: return null
    return try {
        data.parseSuperChat(roomId, showMedal)
    } catch (_: ApiException) {
        null
    }
}

private fun JsonObject.parseSuperChat(roomId: Long, showMedal: Boolean): LiveSuperChat {
    val user = this["user_info"] as? JsonObject ?: invalidSuperChat("user_info")
    return LiveSuperChat(
        // Flutter generates an ID only when the server ID cannot be parsed.
        id = this["id"].safeSuperChatInt() ?: Random.nextInt(Int.MAX_VALUE).toLong(),
        uid = this["uid"].safeSuperChatInt() ?: invalidSuperChat("uid"),
        price = optionalSuperChatInt("price") ?: invalidSuperChat("price"),
        backgroundImage = optionalSuperChatText("background_image")?.takeUnless(String::isEmpty),
        backgroundColor = optionalSuperChatText("background_color") ?: "#EDF5FF",
        backgroundBottomColor = optionalSuperChatText("background_bottom_color") ?: "#2A60B2",
        backgroundPriceColor = optionalSuperChatText("background_price_color") ?: "#7497CD",
        messageFontColor = optionalSuperChatText("message_font_color") ?: "#FFFFFF",
        startTime = this["start_time"].safeSuperChatInt() ?: invalidSuperChat("start_time"),
        endTime = this["end_time"].safeSuperChatInt() ?: invalidSuperChat("end_time"),
        message = optionalSuperChatText("message") ?: invalidSuperChat("message"),
        token = optionalSuperChatText("token") ?: invalidSuperChat("token"),
        ts = this["ts"].safeSuperChatInt() ?: invalidSuperChat("ts"),
        userInfo = LiveSuperChatUser(
            face = user.optionalSuperChatText("face") ?: invalidSuperChat("face"),
            faceFrame = user.optionalSuperChatText("face_frame"),
            name = user.optionalSuperChatText("uname") ?: invalidSuperChat("uname"),
            nameColor = user.optionalSuperChatText("name_color") ?: "#666666",
        ),
        medal = if (showMedal) superChatMedal() else null,
        roomId = roomId,
    )
}

private fun JsonObject.superChatMedal(): JsonObject? {
    val uinfo = this["uinfo"].nonNull() ?: return null
    val value = (uinfo as? JsonObject ?: invalidSuperChat("uinfo"))["medal"].nonNull() ?: return null
    val medal = value as? JsonObject ?: invalidSuperChat("medal")
    val lit = (medal["is_light"] as? JsonPrimitive)?.takeUnless { it.isString }?.doubleOrNull == 1.0
    if (!lit) return null
    return buildJsonObject {
        put("name", medal.optionalSuperChatText("name"))
        put("level", JsonPrimitive(medal.optionalSuperChatInt("level")))
        put("id", JsonPrimitive(medal.optionalSuperChatInt("id")))
        put("ruid", JsonPrimitive(medal.optionalSuperChatInt("ruid")))
        put("v2_medal_color_start", medal.optionalSuperChatText("v2_medal_color_start"))
        put("v2_medal_color_text", medal.optionalSuperChatText("v2_medal_color_text"))
    }
}

private fun JsonElement?.nonNull(): JsonElement? = takeUnless { it == JsonNull }

private fun JsonObject.optionalSuperChatText(key: String): String? {
    val value = this[key].nonNull() ?: return null
    return (value as? JsonPrimitive)?.takeIf { it.isString }?.content ?: invalidSuperChat(key)
}

private fun JsonObject.optionalSuperChatInt(key: String): Long? {
    val value = this[key].nonNull() ?: return null
    return (value as? JsonPrimitive)?.takeUnless { it.isString }?.longOrNull ?: invalidSuperChat(key)
}

private val superChatHexInt = Regex("([+-]?)0[xX]([0-9a-fA-F]+)")

private fun JsonElement?.safeSuperChatInt(): Long? {
    val value = this as? JsonPrimitive ?: return null
    if (!value.isString) return value.longOrNull ?: value.doubleOrNull?.takeIf { it.isFinite() }?.toLong()
    val text = value.content.trim()
    text.toLongOrNull()?.let { return it }
    val (_, sign, digits) = superChatHexInt.matchEntire(text)?.groupValues ?: return null
    val number = digits.toULongOrNull(16)?.toLong() ?: return null
    return if (sign == "-") -number else number
}

private fun invalidSuperChat(field: String): Nothing = throw ApiException(-32700, "SC 响应 $field 格式错误")
