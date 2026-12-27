package com.example.piliplus.feature.settings

import android.content.Context
import android.database.Cursor
import android.net.Uri
import android.os.Build
import androidx.room.withTransaction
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
) : AutoCloseable {
    private val databaseDelegate = lazy { PiliDatabase.create(context) }
    private val database by databaseDelegate
    private val prettyJson = Json { prettyPrint = true }

    suspend fun read(uri: Uri): SettingsArchiveContents = withContext(Dispatchers.IO) {
        val input = context.contentResolver.openInputStream(uri) ?: throw IOException("无法打开所选文件")
        input.use { SettingsArchiveCodec.decode(BoundedArchiveInput(it)) }
    }

    @Suppress("DEPRECATION")
    suspend fun export(uri: Uri, isTablet: Boolean) = withContext(Dispatchers.IO) {
        val snapshot = snapshot()
        val files = linkedMapOf(
            "setting.json" to settings.exportJson().toByteArray(Charsets.UTF_8),
            "account.json" to sessions.exportAccounts().toByteArray(Charsets.UTF_8),
            "blacklist.json" to jsonBytes(settings.preferences.value.value("blackMids") as? JsonArray ?: JsonArray(emptyList())),
            "search.json" to jsonBytes(JsonArray((snapshot.getValue("search_history") as JsonArray)
                .map { it as JsonObject }.sortedByDescending { (it["searchedAt"] as JsonPrimitive).longOrNull }
                .map { it.getValue("term") })),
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

    suspend fun importArchive(contents: SettingsArchiveContents): String = withContext(Dispatchers.IO) {
        val errors = mutableListOf<String>()
        suspend fun restore(name: String, action: suspend () -> Unit) {
            if (name !in contents.files) return
            try { action() }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (error: Exception) { errors += "$name：${error.message ?: error.javaClass.simpleName}" }
        }
        restore("setting.json") { settings.importJson(SettingsArchiveCodec.utf8(contents.files.getValue("setting.json"))) }
        restore("account.json") { sessions.importAccounts(SettingsArchiveCodec.utf8(contents.files.getValue("account.json"))) }
        restore("blacklist.json") { settings.restoreBlockedUsers(contents.json("blacklist.json") as JsonArray) }
        restore("local_data.json") { restoreSnapshot(contents.json("local_data.json") as JsonObject) }
        if ("local_data.json" !in contents.files) {
            restore("search.json") {
                val searches = contents.json("search.json") as JsonArray
                database.withTransaction {
                    val sql = database.openHelper.writableDatabase
                    sql.execSQL("DELETE FROM search_history")
                    searches.forEachIndexed { index, term ->
                        sql.execSQL("INSERT OR REPLACE INTO search_history (term, searchedAt) VALUES (?, ?)",
                            arrayOf<Any>((term as JsonPrimitive).content, System.currentTimeMillis() - index))
                    }
                }
            }
        }
        restore("reply.json") { history.importSavedReplies(contents.json("reply.json") as JsonArray) }
        restore(SettingsArchiveCodec.FONT_FILE) {
            require(settings.preferences.value.string("appFont").contains('/')) { "无法获取字体名" }
            writeFile(File(context.filesDir, SettingsArchiveCodec.FONT_FILE), contents.files.getValue(SettingsArchiveCodec.FONT_FILE))
        }
        if (errors.isEmpty()) "导入成功" else "导入成功，但${errors.joinToString("\n")}"
    }

    suspend fun clearLocalData() = withContext(Dispatchers.IO) {
        database.withTransaction {
            val sql = database.openHelper.writableDatabase
            SettingsArchiveCodec.tableColumns.keys.forEach { sql.execSQL("DELETE FROM \"$it\"") }
            resetSavedReplies(context.filesDir, history.replyHistoryEnabled) {
                database.localDataDao().clearSavedReplies()
            }
        }
    }

    private suspend fun snapshot(): JsonObject = database.withTransaction {
        val tables = SettingsArchiveCodec.tableColumns.mapValues { (table, columns) ->
            val rows = mutableListOf<JsonElement>()
            database.openHelper.readableDatabase.query("SELECT ${columns.joinToString(",") { "\"$it\"" }} FROM \"$table\"").use { cursor ->
                while (cursor.moveToNext()) rows += JsonObject(columns.mapIndexed { index, column ->
                    column to when (cursor.getType(index)) {
                        Cursor.FIELD_TYPE_NULL -> JsonNull
                        Cursor.FIELD_TYPE_INTEGER -> JsonPrimitive(cursor.getLong(index))
                        Cursor.FIELD_TYPE_FLOAT -> JsonPrimitive(cursor.getDouble(index))
                        Cursor.FIELD_TYPE_STRING -> JsonPrimitive(cursor.getString(index))
                        else -> throw IOException("无法导出本地数据字段")
                    }
                }.toMap())
            }
            JsonArray(rows.toList())
        }
        JsonObject(tables)
    }

    private suspend fun restoreSnapshot(data: JsonObject) {
        SettingsArchiveCodec.validateLocalData(data)
        database.withTransaction {
            val sql = database.openHelper.writableDatabase
            SettingsArchiveCodec.tableColumns.forEach { (table, columns) ->
                sql.execSQL("DELETE FROM \"$table\"")
                (data.getValue(table) as JsonArray).forEach { element ->
                    val row = element as JsonObject
                    val values = columns.map { column ->
                        val value = row.getValue(column) as JsonPrimitive
                        if (value.isString) value.content else value.longOrNull!!
                    }.toTypedArray<Any>()
                    sql.execSQL("INSERT OR REPLACE INTO \"$table\" (${columns.joinToString(",") { "\"$it\"" }}) VALUES (${columns.joinToString(",") { "?" }})", values)
                }
            }
        }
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

    override fun close() { if (databaseDelegate.isInitialized()) database.close() }
}

internal suspend fun resetSavedReplies(filesDir: File, enabled: Boolean, clear: suspend () -> Unit) {
    // Flutter's GStorage.clear only touches the reply box if it opened at startup.
    if (!enabled) return
    val directory = File(filesDir, "legacy-data-archive")
    require(!Files.isSymbolicLink(directory.toPath()))
    clear()
    Files.deleteIfExists(File(directory, "reply.json").toPath())
    Files.deleteIfExists(File(directory, "reply.json.migrated").toPath())
}

private class BoundedArchiveInput(input: InputStream) : FilterInputStream(input) {
    private var count = 0L
    override fun read(): Int = super.read().also { if (it >= 0) record(1) }
    override fun read(buffer: ByteArray, offset: Int, length: Int): Int = `in`.read(buffer, offset, length)
        .also { if (it > 0) record(it) }
    private fun record(read: Int) { count += read; require(count <= SettingsArchiveCodec.MAX_BYTES) { "数据包过大" } }
}
