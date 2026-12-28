package com.example.piliplus.core.data

import java.util.zip.CRC32
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** Both the rule editor and the player use the unpadded CRC32 of the decimal UID. */
fun videoUidHash(uid: String): String {
    require(uid.isNotEmpty() && uid.all { it in '0'..'9' }) { "请输入用户UID" }
    return CRC32().apply { update(uid.toByteArray(Charsets.US_ASCII)) }.value.toString(16)
}

@Serializable
enum class DanmakuRuleType(val label: String) { WORD("关键词"), REGEX("正则"), USER("用户") }

@Serializable
data class DanmakuRule(
    val id: String,
    val type: DanmakuRuleType,
    val value: String,
    val enabled: Boolean = true,
    val cloud: Boolean = false,
    @SerialName("name") val displayName: String? = null,
    val regexIsPattern: Boolean = false,
)

/** Video rules match raw words and sender hashes exactly; only regexes ignore case. */
class DanmakuRuleFilter(rules: List<DanmakuRule>) {
    private val words = rules.filter { it.enabled && it.type == DanmakuRuleType.WORD }.map { it.value }
    private val users = rules.filter { it.enabled && it.type == DanmakuRuleType.USER }.map { it.value }.toSet()
    private val expressions = rules.filter { it.enabled && it.type == DanmakuRuleType.REGEX }.mapNotNull { rule ->
        runCatching { Regex(if (rule.regexIsPattern) rule.value else normalizeRegex(rule.value), RegexOption.IGNORE_CASE) }.getOrNull()
    }

    val count: Int get() = words.size + users.size + expressions.size

    fun blocks(content: String, midHash: String = "") = midHash in users ||
        words.any { content.contains(it) } || expressions.any { it.containsMatchIn(content) }

    companion object {
        fun normalizeRegex(value: String) = if (value.length >= 2 && value.startsWith('/') && value.endsWith('/')) {
            value.substring(1, value.length - 1)
        } else value
    }
}

internal fun LegacyHiveRuleFilter.toDanmakuRules(): List<DanmakuRule> = buildList {
    words.forEachIndexed { index, value -> add(DanmakuRule("hive:word:$index", DanmakuRuleType.WORD, value)) }
    // Hive stores RegExp.pattern, not the slash-delimited text from the cloud.
    regexes.forEachIndexed { index, value ->
        add(DanmakuRule("hive:regex:$index", DanmakuRuleType.REGEX, value, regexIsPattern = true))
    }
    userHashes.forEach { value -> add(DanmakuRule("hive:user:$value", DanmakuRuleType.USER, value)) }
}
