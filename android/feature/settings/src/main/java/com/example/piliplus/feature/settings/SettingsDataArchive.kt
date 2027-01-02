package com.example.piliplus.feature.settings

import android.content.Context
import android.database.Cursor
import android.net.Uri
import android.os.Build
import com.example.piliplus.core.data.AccountRoleImportSnapshot
import com.example.piliplus.core.data.LocalHistoryRepository
import com.example.piliplus.core.data.PiliDatabase
import com.example.piliplus.core.data.SessionRepository
import com.example.piliplus.core.data.SettingsRepository
import java.io.File
import java.io.FilterInputStream
import java.io.InputStream
import java.io.IOException
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.time.LocalDateTime
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put

/** Keep Flutter's public archive files and add a logical snapshot of the native Room tables. */
internal class SettingsDataArchive(
    private val context: Context,
    private val settings: SettingsRepository,
    private val sessions: SessionRepository,
    private val history: LocalHistoryRepository,
) {
    private val prettyJson = Json { prettyPrint = true }

    suspend fun read(uri: Uri): SettingsArchiveContents = withContext(Dispatchers.IO) {
        val input = context.contentResolver.openInputStream(uri) ?: throw IOException("无法打开所选文件")
        input.use { SettingsArchiveCodec.decode(BoundedArchiveInput(it)) }
    }

    @Suppress("DEPRECATION")
    suspend fun export(uri: Uri, isTablet: Boolean) = withContext(Dispatchers.IO) {
        val searchOperation = history.acceptOperation()
        val (snapshot, searches, accounts) = checkNotNull(history.withArchiveTransaction(searchOperation) { database ->
            Triple(snapshot(database), database.historyDao().listSearches(), sessions.exportAccounts())
        }) { "搜索记录已因清除操作而取消导出" }
        val files = linkedMapOf(
            "setting.json" to settings.exportJson().toByteArray(Charsets.UTF_8),
            "account.json" to accounts.toByteArray(Charsets.UTF_8),
            "blacklist.json" to jsonBytes(settings.preferences.value.value("blackMids") as? JsonArray ?: JsonArray(emptyList())),
            "search.json" to jsonBytes(JsonArray(searches.map { JsonPrimitive(it.term) })),
            "local_data.json" to jsonBytes(snapshot),
        )
        history.exportSavedReplies()?.let { files["reply.json"] = jsonBytes(it) }
        val font = File(context.filesDir, SettingsArchiveCodec.FONT_FILE)
        if (font.isFile) {
            require(font.length() <= SettingsArchiveCodec.MAX_BYTES) { "数据包过大" }
            files[SettingsArchiveCodec.FONT_FILE] = font.readBytes()
        }
        val packageInfo = context.packageManager.getPackageInfo(context.packageName, 0)
        files["meta.json"] = jsonBytes(buildJsonObject {
            put("type", "data_archive")
            put("formatVersion", 0x00010000)
            put("appName", "PiliPlus")
            put("versionCode", if (Build.VERSION.SDK_INT >= 28) packageInfo.longVersionCode else packageInfo.versionCode.toLong())
            put("versionName", packageInfo.versionName.orEmpty())
            put("commitHash", BuildConfig.COMMIT_HASH)
            put("buildTime", BuildConfig.BUILD_TIME)
            put("platform", if (isTablet) "pad" else "phone")
            put("exportTime", LocalDateTime.now().toString())
            put("files", JsonArray(files.keys.map { JsonPrimitive(it) }))
        })
        val output = context.contentResolver.openOutputStream(uri, "wt") ?: throw IOException("无法打开所选文件")
        output.use { SettingsArchiveCodec.encode(files, it) }
    }

    suspend fun importArchive(
        contents: SettingsArchiveContents,
        operation: LocalHistoryRepository.HistoryOperation,
        accountRoleSnapshot: AccountRoleImportSnapshot,
    ): String {
        return withContext(Dispatchers.IO) {
            val errors = mutableListOf<String>()
            suspend fun restore(name: String, action: suspend () -> Unit) {
                if (name !in contents.files) return
                try { action() }
                catch (cancelled: CancellationException) { throw cancelled }
                catch (error: Exception) { errors += "$name：${error.message ?: error.javaClass.simpleName}" }
            }
            restore("setting.json") { settings.importJson(SettingsArchiveCodec.utf8(contents.files.getValue("setting.json"))) }
            var accountImportFailed = "account.json" in contents.files
            restore("account.json") {
                sessions.importAccounts(SettingsArchiveCodec.utf8(contents.files.getValue("account.json")), accountRoleSnapshot)
                accountImportFailed = false
            }
            restore("blacklist.json") {
                val mids = requireNotNull(contents.json("blacklist.json") as? JsonArray) { "黑名单数据格式不正确" }
                settings.restoreBlockedUsers(mids)
            }
            restore("reply.json") {
                val replies = requireNotNull(contents.json("reply.json") as? JsonArray) { "历史评论数据格式不正确" }
                history.importSavedReplies(replies, operation)
            }
            restore(if ("search.json" in contents.files) "search.json" else "local_data.json") {
                SettingsArchiveCodec.searchTerms(contents)?.let { terms ->
                    check(history.replaceSearches(terms, operation)) { "搜索记录已更改，已取消导入" }
                }
            }
            restore("local_data.json") {
                restoreSnapshot(contents.json("local_data.json") as JsonObject, operation, accountRoleSnapshot, accountImportFailed)
            }
            restore(SettingsArchiveCodec.FONT_FILE) {
                require(settings.preferences.value.string("appFont").contains('/')) { "无法获取字体名" }
                writeFile(File(context.filesDir, SettingsArchiveCodec.FONT_FILE), contents.files.getValue(SettingsArchiveCodec.FONT_FILE))
            }
            if (errors.isEmpty()) "导入成功" else "导入成功，但${errors.joinToString("\n")}"
        }
    }

    private fun snapshot(database: PiliDatabase): JsonObject {
        val tables = SettingsArchiveCodec.tableColumns.mapValues { (table, columns) ->
            val rows = mutableListOf<JsonElement>()
            val order = if (table == "search_history") " ORDER BY searchedAt DESC, id DESC" else ""
            database.openHelper.readableDatabase.query(
                "SELECT ${columns.joinToString(",") { "\"$it\"" }} FROM \"$table\"$order",
            ).use { cursor ->
                while (cursor.moveToNext()) {
                    if (table == "local_cache" && !history.canArchiveCacheEntry(
                            cursor.getString(cursor.getColumnIndexOrThrow("accountId")),
                            cursor.getString(cursor.getColumnIndexOrThrow("key")),
                        )) continue
                    rows += JsonObject(columns.mapIndexed { index, column ->
                        column to when (cursor.getType(index)) {
                            Cursor.FIELD_TYPE_NULL -> JsonNull
                            Cursor.FIELD_TYPE_INTEGER -> JsonPrimitive(cursor.getLong(index))
                            Cursor.FIELD_TYPE_FLOAT -> JsonPrimitive(cursor.getDouble(index))
                            Cursor.FIELD_TYPE_STRING -> JsonPrimitive(cursor.getString(index))
                            else -> throw IOException("无法导出本地数据字段")
                        }
                    }.toMap())
                }
            }
            JsonArray(rows.toList())
        }
        return JsonObject(tables)
    }

    private suspend fun restoreSnapshot(
        data: JsonObject,
        operation: LocalHistoryRepository.HistoryOperation,
        accounts: AccountRoleImportSnapshot,
        accountImportFailed: Boolean,
    ) {
        SettingsArchiveCodec.validateNativeTables(data)
        var changedProfile = false
        val skippedProfile = checkNotNull(history.replaceArchiveSnapshot(operation) { database ->
            val sql = database.openHelper.writableDatabase
            var skipped = false
            fun canRestore(id: String, key: String): Boolean {
                if (key == "userInfoCache:$id" && !sessions.canRestoreProfile(id, accounts, accountImportFailed)) {
                    changedProfile = true
                    return false
                }
                return history.canArchiveCacheEntry(id, key)
            }
            SettingsArchiveCodec.tableColumns.forEach { (table, columns) ->
                if (table == "search_history") return@forEach
                if (table == "local_cache") {
                    // Leave quarantined rows to the cleanup retry so a blocked DELETE cannot roll back other data.
                    val local = database.localDataDao()
                    local.clearNetworkCache()
                    local.profileCacheAccountIds().forEach { id ->
                        if (canRestore(id, "userInfoCache:$id")) local.deleteProfiles(setOf(id))
                    }
                } else sql.execSQL("DELETE FROM \"$table\"")
                val rows = data.getValue(table) as JsonArray
                for (element in rows) {
                    val row = element as JsonObject
                    if (table == "local_cache" && !canRestore(
                            (row.getValue("accountId") as JsonPrimitive).content,
                            (row.getValue("key") as JsonPrimitive).content,
                        )) {
                        skipped = true
                        continue
                    }
                    val values = columns.map { column ->
                        val value = row.getValue(column) as JsonPrimitive
                        if (value.isString) value.content else value.longOrNull!!
                    }.toTypedArray<Any>()
                    sql.execSQL("INSERT OR REPLACE INTO \"$table\" (${columns.joinToString(",") { "\"$it\"" }}) VALUES (${columns.joinToString(",") { "?" }})", values)
                }
            }
            skipped
        }) { "本地数据已因清除操作而取消导入" }
        check(!changedProfile) { "账号信息已更改，已跳过这些账号的资料" }
        check(!skippedProfile) { "部分账号资料缓存仍待清理，未导入这些资料。清理后可重新导入。" }
    }

    private fun writeFile(file: File, bytes: ByteArray) {
        val directory = checkNotNull(file.parentFile)
        Files.createDirectories(directory.toPath())
        val temporary = File.createTempFile(".archive-", ".tmp", directory)
        try {
            temporary.outputStream().use { it.write(bytes); it.fd.sync() }
            try { Files.move(temporary.toPath(), file.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING) }
            catch (_: AtomicMoveNotSupportedException) { Files.move(temporary.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING) }
        } finally { Files.deleteIfExists(temporary.toPath()) }
    }

    private fun jsonBytes(element: JsonElement): ByteArray =
        prettyJson.encodeToString(JsonElement.serializer(), element).toByteArray(Charsets.UTF_8)
}

private class BoundedArchiveInput(input: InputStream) : FilterInputStream(input) {
    private var count = 0L
    override fun read(): Int = super.read().also { if (it >= 0) record(1) }
    override fun read(buffer: ByteArray, offset: Int, length: Int): Int = `in`.read(buffer, offset, length)
        .also { if (it > 0) record(it) }
    private fun record(read: Int) { count += read; require(count <= SettingsArchiveCodec.MAX_BYTES) { "数据包过大" } }
}
