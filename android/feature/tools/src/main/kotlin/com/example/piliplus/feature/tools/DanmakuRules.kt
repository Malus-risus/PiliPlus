package com.example.piliplus.feature.tools

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID
import java.util.zip.CRC32
import kotlinx.coroutines.flow.asStateFlow

enum class DanmakuRuleType(val label: String) { WORD("关键词"), REGEX("正则"), USER("用户") }
data class DanmakuRule(val id: String, val type: DanmakuRuleType, val value: String, val enabled: Boolean = true, val cloud: Boolean = false, val displayName: String? = null)

/** The video API accepts CRC32 of the ASCII UID, not the UID itself (or a padded hash). */
internal fun videoUidHash(uid: String): String {
    require(uid.isNotEmpty() && uid.all { it in '0'..'9' }) { "请输入用户UID" }
    return CRC32().apply { update(uid.toByteArray(Charsets.US_ASCII)) }.value.toString(16)
}

/** Equivalent to the original RuleFilter: words are literal; regexes ignore case. */
class DanmakuRuleFilter(rules: List<DanmakuRule>) {
    private val words = rules.filter { it.enabled && it.type == DanmakuRuleType.WORD }.map { it.value }
    private val users = rules.filter { it.enabled && it.type == DanmakuRuleType.USER }.map { it.value }.toSet()
    private val expressions = rules.filter { it.enabled && it.type == DanmakuRuleType.REGEX }.mapNotNull { rule ->
        runCatching { Regex(normalizeRegex(rule.value), RegexOption.IGNORE_CASE) }.getOrNull()
    }
    fun blocks(content: String, midHash: String = "") = midHash in users || words.any { content.contains(it) } || expressions.any { it.containsMatchIn(content) }
    companion object {
        fun normalizeRegex(value: String) = if (value.length >= 2 && value.startsWith('/') && value.endsWith('/')) value.substring(1, value.length - 1) else value
    }
}

class DanmakuRuleStore(context: Context, name: String = "compose-danmaku-rules") : AutoCloseable {
    private val preferences = context.applicationContext.getSharedPreferences(name, Context.MODE_PRIVATE)
    private val mutableRules = MutableStateFlow(load())
    val rules: StateFlow<List<DanmakuRule>> = mutableRules.asStateFlow()
    private val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, key -> if (key == "rules") mutableRules.value = load() }
    init { preferences.registerOnSharedPreferenceChangeListener(listener) }

    fun add(type: DanmakuRuleType, value: String) {
        val trimmed = value.trim()
        require(trimmed.isNotEmpty()) { "请输入屏蔽内容" }
        if (type == DanmakuRuleType.REGEX) Regex(DanmakuRuleFilter.normalizeRegex(trimmed), RegexOption.IGNORE_CASE).let { }
        save(rules.value + DanmakuRule(UUID.randomUUID().toString(), type, trimmed))
    }
    fun remove(id: String) = save(rules.value.filterNot { it.id == id })
    fun setEnabled(id: String, enabled: Boolean) = save(rules.value.map { if (it.id == id) it.copy(enabled = enabled) else it })
    fun replaceCloud(cloudRules: List<DanmakuRule>) = save(rules.value.filterNot { it.cloud } + cloudRules)
    fun filter() = DanmakuRuleFilter(rules.value)

    private fun save(items: List<DanmakuRule>) {
        val array = JSONArray()
        items.distinctBy { it.id }.forEach { array.put(JSONObject().put("id", it.id).put("type", it.type.name).put("value", it.value).put("enabled", it.enabled).put("cloud", it.cloud).put("name", it.displayName)) }
        preferences.edit().putString("rules", array.toString()).apply()
        mutableRules.value = items.distinctBy { it.id }
    }
    private fun load(): List<DanmakuRule> = runCatching {
        val array = JSONArray(preferences.getString("rules", "[]"))
        (0 until array.length()).map { index ->
            array.getJSONObject(index).let { DanmakuRule(it.getString("id"), DanmakuRuleType.valueOf(it.getString("type")), it.getString("value"), it.optBoolean("enabled", true), it.optBoolean("cloud"), if (it.has("name") && !it.isNull("name")) it.getString("name") else null) }
        }
    }.getOrDefault(emptyList())
    override fun close() { preferences.unregisterOnSharedPreferenceChangeListener(listener) }
}

interface DanmakuCloudGateway {
    suspend fun rules(): List<DanmakuRule>
    suspend fun add(type: DanmakuRuleType, value: String)
    suspend fun remove(id: String)
}

class DanmakuCloudClient(
    private val cookieHeader: (String) -> String?,
    private val baseUrl: String = "https://api.bilibili.com",
) : DanmakuCloudGateway {
    override suspend fun rules(): List<DanmakuRule> {
        val root = request("/x/dm/filter/user")
        val array = root.getJSONObject("data").optJSONArray("rule") ?: JSONArray()
        return (0 until array.length()).mapNotNull { i ->
            val item = array.getJSONObject(i)
            DanmakuRuleType.entries.getOrNull(item.getInt("type"))?.let { type -> DanmakuRule("cloud:${item.getLong("id")}", type, item.getString("filter"), cloud = true) }
        }
    }

    override suspend fun add(type: DanmakuRuleType, value: String) {
        require(value.isNotBlank())
        if (type == DanmakuRuleType.REGEX) Regex(DanmakuRuleFilter.normalizeRegex(value), RegexOption.IGNORE_CASE)
        request("/x/dm/filter/user/add", mapOf("type" to type.ordinal.toString(), "filter" to if (type == DanmakuRuleType.USER) videoUidHash(value) else value))
    }

    override suspend fun remove(id: String) {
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
        check(json.opt("code") == 0) { json.optString("message", "弹幕规则请求失败") }
        return json
    }
}
