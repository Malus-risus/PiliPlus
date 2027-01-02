package com.example.piliplus.core.data

import java.io.File
import java.io.IOException
import java.math.BigInteger
import java.nio.file.Files
import java.util.Locale
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.Cookie

internal fun backupCookie(name: String, value: String): Cookie {
    require(name.isNotEmpty() && name.all { it in '!'..'~' && it !in "()<>@,;:\\\"/[]?={}" })
    require(value.all { it in ' '..'~' && it != ';' })
    return Cookie.Builder().name(name).value(value).domain("bilibili.com").path("/").secure().build()
}

internal fun accountMid(text: String?): Long? =
    text?.takeIf { it.all { char -> char in '0'..'9' } }?.toLongOrNull()

data class LegacyHiveAccount(
    val mid: Long,
    val cookies: Map<String, String>,
    val accessKey: String?,
    val refresh: String?,
    val buvid: String?,
    val types: Set<Int>,
    val name: String = "",
    val face: String = "",
    val expiresIn: Long? = null, // Flutter stores an absolute Unix timestamp in seconds.
) {
    /** Same shape as LoginAccount.toJson() and SessionRepository.importAccounts(). */
    fun toJson(): JsonObject = buildJsonObject {
        put("cookies", JsonObject(cookies.mapValues { JsonPrimitive(it.value) }))
        put("accessKey", accessKey?.let(::JsonPrimitive) ?: JsonNull)
        put("refresh", refresh?.let(::JsonPrimitive) ?: JsonNull)
        buvid?.let { put("buvid", it) }
        put("type", JsonArray(types.sorted().map(::JsonPrimitive)))
        expiresIn?.let { put("expires_in", it) }
        if (name.isNotEmpty()) put("name", name)
        if (face.isNotEmpty()) put("face", face)
    }

    override fun toString(): String = "LegacyHiveAccount(mid=" + mid + ", types=" + types + ")"
}

/** Flutter only stores CID -> milliseconds; it does not store BV IDs or history metadata here. */
data class LegacyHiveWatchProgress(val cid: Long, val positionMs: Long)

class LegacyHiveImportResult(
    val preferences: AppPreferences,
    val accounts: List<LegacyHiveAccount>,
    val watchProgress: List<LegacyHiveWatchProgress>,
    val searchHistory: List<String>,
    val boxes: Map<String, LegacyHiveBox>,
    val issues: List<LegacyHiveIssue>,
) {
    fun accountsJson(): JsonObject = JsonObject(accounts.associate { it.mid.toString() to it.toJson() })

    override fun toString(): String = "LegacyHiveImportResult(accounts=" + accounts.size +
        ", progress=" + watchProgress.size + ", searches=" + searchHistory.size + ", issues=" + issues + ")"
}

/**
 * Reads the Flutter app-support /hive directory without modifying any source files or repositories.
 * Callers can review issues before applying preferences/accounts through the existing import APIs.
 */
object LegacyHiveImporter {
    // Hive.openBox lowercases names, including userInfo, historyWord, localCache and watchProgress.
    val BOX_FILES: Map<String, String> = linkedMapOf(
        "setting" to "setting.hive",
        "video" to "video.hive",
        "account" to "account.hive",
        "userinfo" to "userinfo.hive",
        "historyword" to "historyword.hive",
        "watchprogress" to "watchprogress.hive",
        "localcache" to "localcache.hive",
        "reply" to "reply.hive",
    )

    fun importDirectory(
        directory: File,
        base: AppPreferences = AppPreferences(),
        names: Set<String> = BOX_FILES.keys,
    ): LegacyHiveImportResult {
        val boxes = linkedMapOf<String, LegacyHiveBox>()
        val issues = mutableListOf<LegacyHiveIssue>()
        if (!directory.isDirectory || Files.isSymbolicLink(directory.toPath())) {
            issues += LegacyHiveIssue(0, "Hive directory does not exist")
            return importParsed(boxes, base, issues)
        }
        for ((name, filename) in BOX_FILES) {
            if (name !in names) continue
            val file = File(directory, filename)
            if (!file.exists()) continue
            if (!file.isFile || Files.isSymbolicLink(file.toPath()) || file.length() > LegacyHiveReader.MAX_BOX_BYTES) {
                issues += LegacyHiveIssue(0, "Not a regular box file or box exceeds the import size limit", name)
                continue
            }
            try {
                boxes[name] = file.inputStream().buffered().use { LegacyHiveReader.read(it) }
            } catch (_: IOException) {
                issues += LegacyHiveIssue(0, "Unable to read box file", name)
            } catch (_: SecurityException) {
                issues += LegacyHiveIssue(0, "Box file is not readable", name)
            }
        }
        return importParsed(boxes, base, issues)
    }

    /** Accepts logical box names or .hive filenames; no Android runtime is needed. */
    fun importBoxes(boxes: Map<String, ByteArray>, base: AppPreferences = AppPreferences()): LegacyHiveImportResult {
        val parsed = linkedMapOf<String, LegacyHiveBox>()
        boxes.forEach { (filename, bytes) ->
            val name = filename.lowercase(Locale.ROOT).removeSuffix(".hive")
            if (name in BOX_FILES) parsed[name] = LegacyHiveReader.read(bytes)
        }
        return importParsed(parsed, base, mutableListOf())
    }

    private fun importParsed(
        boxes: Map<String, LegacyHiveBox>,
        base: AppPreferences,
        issues: MutableList<LegacyHiveIssue>,
    ): LegacyHiveImportResult {
        boxes.forEach { (name, box) -> issues += box.issues.map { it.copy(box = name) } }
        val setting = preferences(boxes["setting"], "setting", base.setting, issues)
        val video = preferences(boxes["video"], "video", base.video, issues)
        val info = boxes["userinfo"]?.entries?.values.orEmpty()
            .filterIsInstance<LegacyHiveObject>().filter { it.typeId == 4 }
            .mapNotNull { record -> long(record.fields[4])?.let { it to record } }.toMap()
        val accountIds = mutableSetOf<Long>()
        val accounts = boxes["account"]?.entries.orEmpty().mapNotNull { (key, value) ->
            try {
                account(key, value, info).also { require(accountIds.add(it.mid)) }
            } catch (_: IllegalArgumentException) {
                issues += LegacyHiveIssue(0, "Invalid LoginAccount record", "account")
                null
            }
        }
        val progress = boxes["watchprogress"]?.entries.orEmpty().mapNotNull { (key, value) ->
            val cid = if (key is String) key.toLongOrNull() else long(key)
            val position = long(value)
            if (cid == null || cid <= 0 || position == null || position < 0) {
                issues += LegacyHiveIssue(0, "Invalid CID/progress record", "watchprogress")
                null
            } else LegacyHiveWatchProgress(cid, position)
        }
        val history = boxes["historyword"]?.entries?.get("cacheList")
        val searches = if (history == null) emptyList() else {
            val list = history as? List<*>
            if (list != null && list.all { it is String }) list.map { it as String }
            else {
                issues += LegacyHiveIssue(0, "Invalid search cacheList", "historyword")
                emptyList()
            }
        }
        return LegacyHiveImportResult(
            AppPreferences(
                if ("setting" in boxes) SettingsJsonCodec.migrateLegacySetting(setting) else setting,
                video,
            ),
            accounts.toList(), progress.toList(), searches.toList(), boxes.toMap(), issues.toList(),
        )
    }

    private fun preferences(
        box: LegacyHiveBox?,
        name: String,
        base: JsonObject,
        issues: MutableList<LegacyHiveIssue>,
    ): JsonObject {
        val result = base.toMutableMap()
        box?.entries?.forEach { (key, value) ->
            try {
                require(key is String && key.isNotBlank() && key.length <= 128)
                result[key] = json(value)
            } catch (_: IllegalArgumentException) {
                issues += LegacyHiveIssue(0, "Preference cannot be represented in JSON", name)
            }
        }
        return JsonObject(result)
    }

    private fun account(key: Any, value: Any?, info: Map<Long, LegacyHiveObject>): LegacyHiveAccount {
        val record = value as? LegacyHiveObject
        require(record != null && record.typeId == 9)
        val rawCookies = record.fields[0] as? Map<*, *>
        require(rawCookies != null && rawCookies.all { it.key is String && it.value is String })
        val cookies = rawCookies.entries.associate { it.key as String to it.value as String }
        cookies.forEach { (name, cookie) -> backupCookie(name, cookie) }
        require(!cookies["SESSDATA"].isNullOrBlank())
        val keyMid = if (key is String) accountMid(key) else long(key)
        val mid = accountMid(cookies["DedeUserID"])
        require(mid != null && mid > 0 && keyMid == mid)
        val rawTypes = record.fields[3]
        require(rawTypes == null || rawTypes is Iterable<*>)
        val types = (rawTypes as? Iterable<*>)?.map {
            require(it is LegacyHiveAccountType)
            it.index
        }?.toSet().orEmpty()
        fun text(field: Int): String? {
            val text = record.fields[field]
            require(text == null || text is String)
            return text as? String
        }
        val user = info[mid]
        return LegacyHiveAccount(
            mid, cookies.toMap(), text(1), text(2), text(4), types.toSet(),
            user?.fields?.get(12) as? String ?: "",
            user?.fields?.get(2) as? String ?: "",
            expiresIn = record.fields[5]?.let { requireNotNull(it as? Long) },
        )
    }

    private fun long(value: Any?): Long? = when (value) {
        is Long -> value
        is Int -> value.toLong()
        is BigInteger -> value.takeIf { it.bitLength() <= 63 }?.toLong()
        else -> null
    }

    private fun json(value: Any?): JsonElement = when (value) {
        null -> JsonNull
        is String -> JsonPrimitive(value)
        is Boolean -> JsonPrimitive(value)
        is Long -> JsonPrimitive(value)
        is Int -> JsonPrimitive(value)
        is BigInteger -> JsonPrimitive(value)
        is Double -> {
            require(value.isFinite())
            JsonPrimitive(value)
        }
        is ByteArray -> JsonArray(value.map { JsonPrimitive(it.toInt() and 0xff) })
        is Iterable<*> -> JsonArray(value.map(::json))
        is Map<*, *> -> {
            val result = linkedMapOf<String, JsonElement>()
            value.forEach { (key, item) ->
                val name = when (key) {
                    is String -> key
                    is Long, is Int -> key.toString()
                    else -> throw IllegalArgumentException("Unsupported JSON map key")
                }
                require(name !in result) { "JSON map keys collide" }
                result[name] = json(item)
            }
            JsonObject(result)
        }
        is LegacyHiveDateTime -> JsonPrimitive(value.epochMillis)
        is LegacyHiveDuration -> JsonPrimitive(value.microseconds)
        else -> throw IllegalArgumentException("Unsupported preference adapter")
    }
}
