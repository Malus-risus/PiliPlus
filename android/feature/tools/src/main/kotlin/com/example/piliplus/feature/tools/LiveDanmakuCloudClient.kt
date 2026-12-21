package com.example.piliplus.feature.tools

import org.json.JSONArray
import org.json.JSONObject

/** Live rules have separate endpoints and UID semantics from video midHash rules. */
class LiveDanmakuCloudClient(
    private val roomId: String,
    private val cookieHeader: (String) -> String?,
    private val wbiQuery: (suspend (Map<String, String>) -> Map<String, String>)?,
) : DanmakuCloudGateway {
    override suspend fun rules(): List<DanmakuRule> {
        require(roomId.toLongOrNull()?.let { it > 0 } == true) { "请从直播间打开屏蔽管理，或填写直播间 ID" }
        val signer = wbiQuery ?: error("暂时无法读取直播屏蔽规则，请重试")
        val query = signer(mapOf("room_id" to roomId, "from" to "0", "not_mock_enter_effect" to "1", "web_location" to "444.8"))
        val response = request("/xlive/web-room/v1/index/getInfoByUser", query = query)
        val shield = response.getJSONObject("data").optJSONObject("shield_info") ?: return emptyList()
        val keywords = shield.optJSONArray("keyword_list") ?: JSONArray()
        val users = shield.optJSONArray("shield_user_list") ?: JSONArray()
        return buildList {
            for (index in 0 until keywords.length()) {
                val word = keywords.getString(index)
                add(DanmakuRule("live:word:$word", DanmakuRuleType.WORD, word, cloud = true))
            }
            for (index in 0 until users.length()) {
                val uid = users.getJSONObject(index).getLong("uid").toString()
                add(DanmakuRule("live:user:$uid", DanmakuRuleType.USER, uid, cloud = true))
            }
        }
    }

    override suspend fun add(type: DanmakuRuleType, value: String) {
        require(value.isNotBlank())
        when (type) {
            DanmakuRuleType.WORD -> request("/xlive/web-ucenter/v1/banned/AddShieldKeyword", form = mapOf("keyword" to value))
            DanmakuRuleType.USER -> {
                require(value.toLongOrNull()?.let { it > 0 } == true && roomId.toLongOrNull()?.let { it > 0 } == true) { "请输入有效的用户 UID 和直播间 ID" }
                request("/liveact/shield_user", form = mapOf("uid" to value, "roomid" to roomId, "type" to "1"))
            }
            DanmakuRuleType.REGEX -> error("直播云端屏蔽支持关键词和用户 UID")
        }
    }

    override suspend fun remove(id: String) {
        when {
            id.startsWith("live:word:") -> request("/xlive/web-ucenter/v1/banned/DelShieldKeyword", form = mapOf("keyword" to id.removePrefix("live:word:")))
            id.startsWith("live:user:") -> request("/liveact/shield_user", form = mapOf("uid" to id.removePrefix("live:user:"), "roomid" to roomId, "type" to "0"))
            else -> error("无效的直播屏蔽规则")
        }
    }

    private suspend fun request(path: String, query: Map<String, String> = emptyMap(), form: Map<String, String>? = null): JSONObject {
        val url = "https://api.live.bilibili.com$path"
        val cookie = cookieHeader(url)?.takeIf(String::isNotBlank) ?: error("请先登录 Bilibili")
        val csrf = cookie.split(';').map(String::trim).firstOrNull { it.startsWith("bili_jct=") }?.substringAfter('=')
        check(form == null || !csrf.isNullOrBlank()) { "账号缺少 CSRF 信息，请重新登录" }
        val body = form?.plus(mapOf("csrf" to csrf.orEmpty(), "csrf_token" to csrf.orEmpty()))
        val response = ToolsHttp.request(url, method = if (form == null) "GET" else "POST", query = query, form = body,
            headers = mapOf("Cookie" to cookie, "Referer" to "https://live.bilibili.com", "Origin" to "https://live.bilibili.com"))
        val json = JSONObject(response.requireSuccess())
        check(json.optInt("code", -1) == 0) { json.optString("message", "直播屏蔽规则请求失败") }
        return json
    }
}
