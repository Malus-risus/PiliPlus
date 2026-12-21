package com.example.piliplus.feature.tools

import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.roundToLong

data class SponsorSegment(
    val uuid: String,
    val startMs: Long,
    val endMs: Long,
    val category: String,
    val actionType: String,
    val votes: Int = 0,
) {
    fun contains(positionMs: Long) = positionMs >= startMs && positionMs < endMs
}

data class SponsorSubmission(val startMs: Long, val endMs: Long, val category: String, val actionType: String)
data class PortVideo(val bvid: String, val cid: String, val youtubeId: String, val uuid: String, val votes: Int)

/** Ports lib/http/sponsor_block.dart, including its Bilibili-specific cid parameter. */
class SponsorBlockClient(
    baseUrl: String = DEFAULT_SERVER,
    private val versionName: String = "compose-migration",
) {
    private val server = baseUrl.trimEnd('/').also { ToolsHttp.httpUri(it) }
    private val headers get() = mapOf("origin" to "PiliPlus", "x-ext-version" to versionName)

    suspend fun getSkipSegments(bvid: String, cid: Long): List<SponsorSegment> {
        requireVideo(bvid, cid)
        val reply = ToolsHttp.request("$server/api/skipSegments", query = mapOf("videoID" to bvid, "cid" to cid.toString()), headers = headers)
        if (reply.status == 404) return emptyList()
        return segments(JSONArray(reply.requireSuccess()))
    }

    suspend fun ready() { ToolsHttp.request("$server/api/ready", headers = headers).requireSuccess() }

    suspend fun vote(uuid: String, userId: String, type: Int? = null, category: String? = null) {
        require(uuid.isNotBlank() && userId.isNotBlank() && (type == null) != (category == null))
        require(type == null || type in setOf(0, 1, 20, 30))
        val parameters = mutableMapOf("UUID" to uuid, "userID" to userId)
        type?.let { parameters["type"] = it.toString() }
        category?.let { require(it in CATEGORIES.keys); parameters["category"] = it }
        ToolsHttp.request("$server/api/voteOnSponsorTime", method = "POST", query = parameters, headers = headers).requireSuccess()
    }

    suspend fun viewed(uuid: String) {
        require(uuid.isNotBlank())
        ToolsHttp.request("$server/api/viewedVideoSponsorTime", method = "POST", json = JSONObject().put("UUID", uuid), headers = headers).requireSuccess()
    }

    suspend fun userInfo(userId: String, values: List<String> = listOf("userID", "segmentCount", "viewCount", "minutesSaved")): JSONObject {
        require(userId.isNotBlank())
        val reply = ToolsHttp.request("$server/api/userInfo", query = mapOf("userID" to userId, "values" to JSONArray(values).toString()), headers = headers)
        return JSONObject(reply.requireSuccess())
    }

    suspend fun submit(bvid: String, cid: Long, userId: String, videoDurationMs: Long, submissions: List<SponsorSubmission>): List<SponsorSegment> {
        requireVideo(bvid, cid)
        require(userId.isNotBlank() && videoDurationMs > 0 && submissions.isNotEmpty())
        val payload = JSONArray()
        submissions.forEach {
            require(it.startMs >= 0 && it.endMs >= it.startMs && it.endMs <= videoDurationMs)
            require(it.category in CATEGORIES.keys && it.actionType in ACTIONS.keys)
            payload.put(JSONObject().put("segment", JSONArray().put(it.startMs / 1_000.0).put(it.endMs / 1_000.0)).put("category", it.category).put("actionType", it.actionType))
        }
        val body = JSONObject().put("videoID", bvid).put("cid", cid.toString()).put("userID", userId)
            .put("userAgent", "PiliPlus/$versionName").put("videoDuration", videoDurationMs / 1_000.0).put("segments", payload)
        return segments(JSONArray(ToolsHttp.request("$server/api/skipSegments", method = "POST", json = body, headers = headers).requireSuccess()))
    }

    suspend fun getPortVideo(bvid: String, cid: Long): PortVideo? {
        requireVideo(bvid, cid)
        val reply = ToolsHttp.request("$server/api/portVideo", query = mapOf("videoID" to bvid, "cid" to cid.toString()), headers = headers)
        if (reply.status == 404) return null
        val json = JSONObject(reply.requireSuccess())
        return PortVideo(json.optString("bvID", bvid), json.optString("cid", cid.toString()), json.getString("ytbID"), json.optString("UUID"), json.optInt("votes"))
    }

    suspend fun postPortVideo(bvid: String, cid: Long, userId: String, youtubeId: String, durationMs: Long): String {
        requireVideo(bvid, cid)
        require(userId.isNotBlank() && youtubeId.isNotBlank() && durationMs > 0)
        val body = JSONObject().put("bvID", bvid).put("cid", cid.toString()).put("ytbID", youtubeId).put("userID", userId).put("biliDuration", durationMs / 1_000)
        return JSONObject(ToolsHttp.request("$server/api/portVideo", method = "POST", json = body, headers = headers).requireSuccess()).getString("UUID")
    }

    private fun requireVideo(bvid: String, cid: Long) {
        require(Regex("(?i)^bv1[0-9a-z]{9}$").matches(bvid) && cid > 0) { "请填写有效的 BV 号和 CID" }
    }

    private fun segments(array: JSONArray): List<SponsorSegment> = buildList {
        for (index in 0 until array.length()) {
            val row = array.getJSONObject(index)
            val range = row.getJSONArray("segment")
            val start = (range.getDouble(0) * 1_000).roundToLong()
            val end = (range.getDouble(1) * 1_000).roundToLong()
            require(start >= 0 && end >= start) { "服务器返回了无效片段" }
            add(SponsorSegment(row.getString("UUID"), start, end, row.getString("category"), row.optString("actionType", "skip"), row.optInt("votes")))
        }
    }.sortedBy { it.startMs }

    companion object {
        const val DEFAULT_SERVER = "https://bsb.prts.cc"
        val CATEGORIES = linkedMapOf("sponsor" to "赞助/恰饭", "selfpromo" to "无偿/自我推广", "exclusive_access" to "独家访问/抢先体验", "interaction" to "三连/互动提醒", "poi_highlight" to "精彩时刻/重点", "intro" to "过场/开场动画", "outro" to "鸣谢/结束画面", "preview" to "回顾/概要", "padding" to "填充内容", "filler" to "离题闲聊", "music_offtopic" to "音乐:非音乐部分", "jumpscare" to "惊吓片段")
        val ACTIONS = linkedMapOf("skip" to "跳过", "mute" to "静音", "full" to "整个视频", "poi" to "精彩时刻")
    }
}
