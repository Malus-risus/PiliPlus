package com.example.piliplus.feature.tools

import android.content.Context
import android.content.SharedPreferences
import com.example.piliplus.core.data.DanmakuRule
import com.example.piliplus.core.data.DanmakuRuleFilter
import com.example.piliplus.core.data.DanmakuRuleType
import java.util.zip.CRC32
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject

/** The video API accepts CRC32 of the ASCII UID, not the UID itself (or a padded hash). */
internal fun videoUidHash(uid: String): String {
    require(uid.isNotEmpty() && uid.all { it in '0'..'9' }) { "请输入用户UID" }
    return CRC32().apply { update(uid.toByteArray(Charsets.US_ASCII)) }.value.toString(16)
}

internal class LiveDanmakuRuleStore(
    context: Context,
    private val roomId: String,
    private val cookieHeader: (String) -> String?,
    wbiQuery: (suspend (Map<String, String>) -> Map<String, String>)?,
) : DanmakuRulesRepository {
    private val client = LiveDanmakuCloudClient(roomId, cookieHeader, wbiQuery)
    private val preferences = context.applicationContext.getSharedPreferences("compose-live-danmaku-rules", Context.MODE_PRIVATE)
    private val mutableRules = MutableStateFlow(load())
    override val rules: StateFlow<List<DanmakuRule>> = mutableRules.asStateFlow()
    private val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, key -> if (key == "rules") mutableRules.value = load() }
    init { preferences.registerOnSharedPreferenceChangeListener(listener) }

    override suspend fun synchronize(): String? {
        if (cookieHeader("https://api.live.bilibili.com").isNullOrBlank() || (roomId.toLongOrNull() ?: 0) <= 0) return null
        refresh()
        return "云端规则已同步"
    }

    override suspend fun add(type: DanmakuRuleType, value: String) {
        client.add(type, value)
        refresh()
    }

    override suspend fun remove(rule: DanmakuRule) {
        if (rule.cloud) client.remove(rule.id)
        edit { rules -> rules.filterNot { it.id == rule.id } }
    }

    private suspend fun refresh() {
        val cloud = client.rules()
        edit { current ->
            val disabled = current.filter { it.cloud && !it.enabled }.mapTo(mutableSetOf()) { it.id }
            current.filterNot { it.cloud } + cloud.map { if (it.id in disabled) it.copy(enabled = false) else it }
        }
    }

    private fun edit(transform: (List<DanmakuRule>) -> List<DanmakuRule>) {
        val items = transform(rules.value).distinctBy { it.id }
        val array = JSONArray()
        items.forEach { array.put(JSONObject().put("id", it.id).put("type", it.type.name).put("value", it.value).put("enabled", it.enabled).put("cloud", it.cloud).put("name", it.displayName)) }
        preferences.edit().putString("rules", array.toString()).apply()
        mutableRules.value = items
    }
    private fun load(): List<DanmakuRule> = runCatching {
        val array = JSONArray(preferences.getString("rules", "[]"))
        (0 until array.length()).map { index ->
            array.getJSONObject(index).let { DanmakuRule(it.getString("id"), DanmakuRuleType.valueOf(it.getString("type")), it.getString("value"), it.optBoolean("enabled", true), it.optBoolean("cloud"), if (it.has("name") && !it.isNull("name")) it.getString("name") else null) }
        }
    }.getOrDefault(emptyList())
    override fun close() { preferences.unregisterOnSharedPreferenceChangeListener(listener) }
}

internal class DanmakuRuleRejected(message: String) : IllegalStateException(message)

internal fun validateVideoRule(type: DanmakuRuleType, value: String) {
    require(value.isNotBlank())
    if (type == DanmakuRuleType.REGEX) Regex(DanmakuRuleFilter.normalizeRegex(value), RegexOption.IGNORE_CASE).let { }
}

internal data class VideoRuleList(val rules: List<DanmakuRule>, val toast: String?)

internal class DanmakuCloudClient(
    private val cookieHeader: (String) -> String?,
    private val baseUrl: String = "https://api.bilibili.com",
) {
    private fun JSONObject.rule(): DanmakuRule? {
        val type = DanmakuRuleType.entries.getOrNull(getInt("type")) ?: return null
        val id = getLong("id").also { require(it > 0) }
        return DanmakuRule("cloud:$id", type, getString("filter"), cloud = true)
    }

    suspend fun rules(): VideoRuleList {
        val data = request("/x/dm/filter/user").getJSONObject("data")
        val array = data.optJSONArray("rule") ?: JSONArray()
        val rules = (0 until array.length()).mapNotNull { i ->
            array.getJSONObject(i).rule()
        }
        return VideoRuleList(rules, (data.opt("toast") as? String)?.takeIf { it.isNotEmpty() })
    }

    suspend fun add(type: DanmakuRuleType, value: String): DanmakuRule {
        validateVideoRule(type, value)
        val filter = if (type == DanmakuRuleType.USER) videoUidHash(value) else value
        val response = request("/x/dm/filter/user/add", mapOf("type" to type.ordinal.toString(), "filter" to filter))
        return requireNotNull(response.getJSONObject("data").rule()?.takeIf { it.type == type }) { "无效的弹幕规则" }
    }

    suspend fun remove(id: String) {
        val number = id.removePrefix("cloud:").toLongOrNull()
        require(number != null && number > 0)
        request("/x/dm/filter/user/del", mapOf("ids" to number.toString()))
    }

    private suspend fun request(path: String, form: Map<String, String>? = null): JSONObject {
        val url = baseUrl.trimEnd('/') + path
        val cookie = cookieHeader(url)?.takeIf(String::isNotBlank) ?: error("请先登录 Bilibili")
        val csrf = cookie.split(';').map(String::trim).firstOrNull { it.startsWith("bili_jct=") }?.substringAfter('=')
        check(form == null || !csrf.isNullOrBlank()) { "账号缺少 CSRF 信息，请重新登录" }
        val body = form?.plus("csrf" to csrf.orEmpty())
        val response = ToolsHttp.request(url, method = if (form == null) "GET" else "POST", form = body,
            headers = mapOf("Cookie" to cookie, "Referer" to "https://www.bilibili.com", "Origin" to "https://www.bilibili.com"))
        val json = JSONObject(response.requireSuccess())
        val code = json.opt("code")
        if (code is Int && code != 0) throw DanmakuRuleRejected(json.optString("message", "弹幕规则请求失败"))
        check(code == 0) { json.optString("message", "弹幕规则请求失败") }
        return json
    }
}
