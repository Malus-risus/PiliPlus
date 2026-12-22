package com.example.piliplus.feature.tools

import com.example.piliplus.core.network.BiliApiClient
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import kotlin.math.roundToLong

data class SponsorSegment(
    val uuid: String,
    val startMs: Long,
    val endMs: Long,
    val category: String,
    val actionType: String,
    val votes: Int = 0,
    val cid: String? = null,
    val videoDurationMs: Double? = null,
) {
    fun contains(positionMs: Long) = positionMs >= startMs && positionMs < endMs
}

data class SponsorSubmission(val startMs: Long, val endMs: Long, val category: String, val actionType: String)
data class PortVideo(val bvid: String, val cid: String, val youtubeId: String, val uuid: String, val votes: Int)

/** Ports lib/http/sponsor_block.dart, including its Bilibili-specific cid parameter. */
class SponsorBlockClient(
    baseUrl: String = DEFAULT_SERVER,
    private val versionName: String = "compose-migration",
    private val debug: Boolean = false,
) {
    private val server = baseUrl.trimEnd('/').also { ToolsHttp.httpUri(it) }
    private val headers get() = if (debug) emptyMap() else mapOf("origin" to "PiliPlus", "x-ext-version" to versionName)

    suspend fun getSkipSegments(bvid: String, cid: Long): List<SponsorSegment> {
        requireVideo(bvid, cid)
        val reply = request("skipSegments", query = mapOf("videoID" to bvid, "cid" to cid.toString()))
        return segments(reply)
    }

    suspend fun ready() { request("ready").requireSponsorSuccess() }

    suspend fun vote(uuid: String, userId: String, type: Int? = null, category: String? = null) {
        require(uuid.isNotBlank() && userId.isNotBlank() && (type == null) != (category == null))
        require(type == null || type in setOf(0, 1, 20, 30))
        val parameters = mutableMapOf("UUID" to uuid, "userID" to userId)
        type?.let { parameters["type"] = it.toString() }
        category?.let { require(it in CATEGORIES.keys); parameters["category"] = it }
        request("voteOnSponsorTime", method = "POST", query = parameters).requireSponsorSuccess()
    }

    suspend fun viewed(uuid: String) {
        require(uuid.isNotBlank())
        request("viewedVideoSponsorTime", method = "POST", json = JSONObject().put("UUID", uuid)).requireSponsorSuccess()
    }

    suspend fun userInfo(userId: String, values: List<String> = listOf("viewCount", "minutesSaved", "segmentCount")): JSONObject {
        require(userId.isNotBlank())
        val reply = request("userInfo", query = mapOf("userID" to userId, "values" to JSONArray(values).toString()))
        return JSONObject(reply.requireSponsorSuccess())
    }

    suspend fun submit(bvid: String, cid: Long, userId: String, videoDurationMs: Long, submissions: List<SponsorSubmission>): List<SponsorSegment> {
        requireVideo(bvid, cid)
        require(userId.isNotBlank() && videoDurationMs > 0 && submissions.isNotEmpty())
        val payload = JSONArray()
        submissions.forEach {
            require(it.startMs >= 0 && it.endMs >= it.startMs && it.endMs <= videoDurationMs)
            require(it.category in CATEGORIES.keys && it.actionType in allowedActions(it.category))
            payload.put(JSONObject().put("segment", JSONArray().put(it.startMs / 1_000.0).put(it.endMs / 1_000.0)).put("category", it.category).put("actionType", it.actionType))
        }
        val body = JSONObject().put("videoID", bvid).put("cid", cid.toString()).put("userID", userId)
            .put("userAgent", if (debug) BiliApiClient.APP_USER_AGENT else "PiliPlus/$versionName").put("videoDuration", videoDurationMs / 1_000.0).put("segments", payload)
        return segments(request("skipSegments", method = "POST", json = body))
    }

    suspend fun getPortVideo(bvid: String, cid: Long): PortVideo? {
        requireVideo(bvid, cid)
        val reply = request("portVideo", query = mapOf("videoID" to bvid, "cid" to cid.toString()))
        val json = JSONObject(reply.requireSponsorSuccess())
        return PortVideo(json.optString("bvID", bvid), json.optString("cid", cid.toString()), json.getString("ytbID"), json.optString("UUID"), json.optInt("votes"))
    }

    suspend fun postPortVideo(bvid: String, cid: Long, userId: String, youtubeId: String, durationMs: Long): String {
        requireVideo(bvid, cid)
        require(userId.isNotBlank() && youtubeId.isNotBlank() && durationMs > 0)
        val body = JSONObject().put("bvID", bvid).put("cid", cid.toString()).put("ytbID", youtubeId).put("userID", userId).put("biliDuration", durationMs / 1_000)
        return JSONObject(request("portVideo", method = "POST", json = body).requireSponsorSuccess()).getString("UUID")
    }

    private fun requireVideo(bvid: String, cid: Long) {
        require(Regex("(?i)^bv1[0-9a-z]{9}$").matches(bvid) && cid > 0) { "请填写有效的 BV 号和 CID" }
    }

    private fun segments(response: ToolHttpResponse): List<SponsorSegment> {
        val array = try { JSONArray(response.requireSponsorSuccess()) }
        catch (error: JSONException) { throw IllegalStateException(sponsorBlockError(response), error) }
        return buildList {
            for (index in 0 until array.length()) {
                val row = array.getJSONObject(index)
                val range = row.getJSONArray("segment")
                require(range.length() == 2) { "服务器返回了无效片段" }
                val start = milliseconds((range.get(0) as? Number ?: error("服务器返回了无效片段时间")).toDouble())
                val end = milliseconds((range.get(1) as? Number ?: error("服务器返回了无效片段时间")).toDouble())
                require(start >= 0 && end >= start) { "服务器返回了无效片段" }
                val duration = if (row.has("videoDuration") && !row.isNull("videoDuration")) {
                    ((row.get("videoDuration") as? Number ?: error("服务器返回了无效视频时长")).toDouble() * 1_000).also { require(it.isFinite() && it >= 0) }
                } else null
                add(SponsorSegment(
                    row.getString("UUID"), start, end, row.getString("category"),
                    row.optString("actionType", "skip"), row.optInt("votes"),
                    if (row.has("cid") && !row.isNull("cid")) row.getString("cid") else null, duration,
                ))
            }
        }
    }

    private suspend fun request(
        path: String,
        method: String = "GET",
        query: Map<String, String> = emptyMap(),
        json: JSONObject? = null,
    ): ToolHttpResponse = ToolsHttp.request(
        "$server/api/$path", method = method, query = query, json = json, headers = headers, followRedirects = true,
    )

    companion object {
        const val DEFAULT_SERVER = "https://bsb.prts.cc"
        val CATEGORIES = linkedMapOf("sponsor" to "赞助/恰饭", "selfpromo" to "无偿/自我推广", "exclusive_access" to "独家访问/抢先体验", "interaction" to "三连/互动提醒", "poi_highlight" to "精彩时刻/重点", "intro" to "过场/开场动画", "outro" to "鸣谢/结束画面", "preview" to "回顾/概要", "padding" to "填充内容/前黑/后黑", "filler" to "离题闲聊/玩笑", "music_offtopic" to "音乐:非音乐部分", "jumpscare" to "惊吓片段")
        val ACTIONS: Map<String, String> = linkedMapOf("skip" to "跳过", "mute" to "静音", "full" to "整个视频", "poi" to "精彩时刻")

        fun allowedActions(category: String): List<String> = when (category) {
            "exclusive_access" -> listOf("full")
            "poi_highlight" -> listOf("poi")
            "padding", "music_offtopic" -> listOf("skip")
            "jumpscare" -> listOf("mute")
            "sponsor", "selfpromo" -> listOf("skip", "mute", "full")
            "interaction", "intro", "outro", "preview", "filler" -> listOf("skip", "mute")
            else -> throw IllegalArgumentException("未知片段类别")
        }

        internal fun milliseconds(seconds: Double): Long {
            require(seconds.isFinite() && seconds >= 0 && seconds < Long.MAX_VALUE / 1_000.0) { "服务器返回了无效片段时间" }
            return (seconds * 1_000).roundToLong()
        }
    }
}

private fun ToolHttpResponse.requireSponsorSuccess(): String {
    check(status == 200) { sponsorBlockError(this) }
    return body
}

/** lib/http/sponsor_block.dart's status messages, including short server explanations. */
internal fun sponsorBlockError(response: ToolHttpResponse): String {
    val message = when (response.status) {
        200 -> "意料之外的响应"
        400 -> "参数错误"
        403 -> "被自动审核机制拒绝"
        404 -> "未找到数据"
        409 -> "重复提交"
        429 -> "提交太快（触发速率控制）"
        500 -> "服务器无法获取信息"
        else -> response.statusMessage ?: response.status.toString()
    }
    return if (response.status == 200 || (response.body.isNotEmpty() && response.body.length < 200)) {
        message + "：" + response.body
    } else message
}
