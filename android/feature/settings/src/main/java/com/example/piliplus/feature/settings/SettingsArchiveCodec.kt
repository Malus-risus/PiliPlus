package com.example.piliplus.feature.settings

import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull

internal data class SettingsArchiveContents(val files: Map<String, ByteArray>, val meta: JsonObject) {
    fun json(name: String) = files[name]?.let { Json.parseToJsonElement(SettingsArchiveCodec.utf8(it)) }
}

internal object SettingsArchiveCodec {
    const val MAX_BYTES = 64 * 1024 * 1024
    const val FONT_FILE = "customFont.otf"
    val fileNames = setOf("meta.json", "setting.json", "account.json", "blacklist.json", "reply.json", "search.json", FONT_FILE, "local_data.json")
    private const val SEARCH_TABLE = "search_history"
    val tableColumns = mapOf(
        "watch_history" to listOf("accountId", "bvid", "cid", "title", "cover", "positionMs", "durationMs", "watchedAt"),
        SEARCH_TABLE to listOf("term", "searchedAt"),
        "reply_drafts" to listOf("accountId", "oid", "parentId", "text", "updatedAt"),
        "local_cache" to listOf("accountId", "key", "json", "expiresAt"),
    )
    private val stringColumns = setOf("accountId", "bvid", "title", "cover", "text", "key", "json")

    fun decode(input: InputStream): SettingsArchiveContents {
        val files = mutableMapOf<String, ByteArray>()
        var total = 0L
        var entries = 0
        val buffer = ByteArray(8192)
        ZipInputStream(input).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                require(++entries <= 4096) { "数据包文件过多" }
                val output = if (entry.name in fileNames && !entry.isDirectory) ByteArrayOutputStream() else null
                require(output == null || entry.name !in files) { "数据包包含重复文件" }
                while (true) {
                    val count = zip.read(buffer)
                    if (count < 0) break
                    total += count
                    require(total <= MAX_BYTES) { "数据包过大" }
                    output?.write(buffer, 0, count)
                }
                if (output != null) files[entry.name] = output.toByteArray()
                zip.closeEntry()
            }
        }
        val metaBytes = files["meta.json"] ?: error("不是有效的数据包（缺少 meta.json）")
        val meta = Json.parseToJsonElement(utf8(metaBytes)) as? JsonObject ?: error("不是有效的数据包")
        require((meta["type"] as? JsonPrimitive)?.content == "data_archive") { "不是有效的数据包" }
        val version = (meta["formatVersion"] as? JsonPrimitive)?.takeUnless { it.isString }?.intOrNull
            ?: error("不是有效的数据包（缺少合法的 formatVersion）")
        require(version >= 0 && (version ushr 16) <= 1) { "数据包格式过新，请升级应用后再导入" }
        return SettingsArchiveContents(files.toMap(), meta)
    }

    fun encode(files: Map<String, ByteArray>, output: OutputStream) {
        require(files.keys.all { it in fileNames } && "meta.json" in files)
        require(files.values.sumOf { it.size.toLong() } <= MAX_BYTES) { "数据包过大" }
        ZipOutputStream(output).use { zip ->
            files.forEach { (name, bytes) ->
                zip.putNextEntry(ZipEntry(name))
                zip.write(bytes)
                zip.closeEntry()
            }
        }
    }

    fun utf8(bytes: ByteArray): String = Charsets.UTF_8.newDecoder()
        .onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT)
        .decode(ByteBuffer.wrap(bytes)).toString().removePrefix("\uFEFF")

    fun searchTerms(contents: SettingsArchiveContents): List<String>? {
        contents.json("search.json")?.let { searches ->
            require(searches is JsonArray) { "搜索记录数据格式不正确" }
            return searches.map { value ->
                val term = (value as? JsonPrimitive)?.takeIf { it.isString }
                require(term != null) { "搜索记录数据格式不正确" }
                term.content
            }
        }

        val data = contents.json("local_data.json") ?: return null
        require(data is JsonObject) { "本地数据格式不正确" }
        val searches = data[SEARCH_TABLE] ?: return null
        require(searches is JsonArray) { "搜索记录数据格式不正确" }
        val columns = tableColumns.getValue(SEARCH_TABLE).toSet()
        return searches.map { value ->
            val row = value as? JsonObject
            require(row != null && row.keys == columns) { "搜索记录数据格式不正确" }
            val term = (row["term"] as? JsonPrimitive)?.takeIf { it.isString }?.content
            val searchedAt = (row["searchedAt"] as? JsonPrimitive)?.takeUnless { it.isString }?.longOrNull
            require(term != null && searchedAt != null) { "搜索记录数据格式不正确" }
            term to searchedAt
        }.sortedByDescending { it.second }.map { it.first }
    }

    fun validateNativeTables(data: JsonObject) {
        require(data.keys - SEARCH_TABLE == tableColumns.keys - SEARCH_TABLE) { "本地数据格式不正确" }
        for ((table, columns) in tableColumns) {
            if (table == SEARCH_TABLE) continue
            val rows = data[table] as? JsonArray ?: error("本地数据格式不正确")
            rows.forEach { element ->
                val row = element as? JsonObject ?: error("本地数据格式不正确")
                require(row.keys == columns.toSet()) { "本地数据字段不正确" }
                row.forEach { (column, value) ->
                    val primitive = value as? JsonPrimitive ?: error("本地数据字段不正确")
                    require(if (column in stringColumns) primitive.isString else !primitive.isString && primitive.longOrNull != null) { "本地数据字段类型不正确" }
                }
            }
        }
    }

    fun warning(contents: SettingsArchiveContents, versionCode: Long, versionName: String): String? {
        val meta = contents.meta
        val format = (meta["formatVersion"] as JsonPrimitive).intOrNull!!
        val warnings = buildList {
            if ((format ushr 16) == 1 && (format and 0xFFFF) > 0) add("此数据包使用更新的归档格式（1.${format and 0xFFFF}），部分数据可能无法识别")
            val app = (meta["appName"] as? JsonPrimitive)?.content
            if (app != "PiliPlus") add("此数据包来自「$app」，与当前应用不同，可能不完全兼容")
            val sourceCode = (meta["versionCode"] as? JsonPrimitive)?.longOrNull
            if (sourceCode != null && sourceCode > versionCode) {
                val sourceVersion = (meta["versionName"] as? JsonPrimitive)?.content
                add("此数据包来自更新版本（v$sourceVersion，构建号 $sourceCode），当前应用较旧（v$versionName，构建号 $versionCode），部分数据可能无法正确还原")
            }
        }
        return warnings.takeIf { it.isNotEmpty() }?.joinToString("\n")
    }
}
