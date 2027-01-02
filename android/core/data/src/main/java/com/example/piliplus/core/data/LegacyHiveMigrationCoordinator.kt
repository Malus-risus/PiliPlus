package com.example.piliplus.core.data

import android.content.Context
import java.io.File
import java.nio.ByteBuffer
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray

/** Run before publishing the app graph, while no login or player writes can race the import. */
class LegacyHiveMigrationCoordinator(
    context: Context,
    private val settings: SettingsRepository,
    private val sessions: SessionRepository,
    private val history: LocalHistoryRepository,
) {
    private val app = context.applicationContext

    suspend fun migrate(): List<LegacyHiveIssue> = withContext(Dispatchers.IO) {
        settings.ready.first { it }
        sessions.awaitReady()
        val directory = File(app.filesDir, "hive")
        val cacheFile = File(directory, LegacyHiveImporter.BOX_FILES.getValue("localcache"))
        var ruleSourcePrepared = false
        val ruleIssues = try {
            settings.prepareVideoDanmakuRulesImport(
                cacheFile.exists() && !File(app.filesDir, "legacy-hive-v1.localcache").exists(),
            )
            ruleSourcePrepared = true
            settings.importVideoDanmakuRules { canReadHive ->
                val native = app.getSharedPreferences("compose-danmaku-rules", Context.MODE_PRIVATE).getString("rules", null)
                if (native != null) return@importVideoDanmakuRules Json.decodeFromString<List<DanmakuRule>>(native)
                if (!canReadHive) return@importVideoDanmakuRules null
                check(cacheFile.isFile)
                val cache = LegacyHiveImporter.importDirectory(directory, names = setOf("localcache"))
                check(cache.issues.isEmpty())
                val rules = cache.boxes.getValue("localcache").entries["danmakuFilterRules"]
                require(rules == null || rules is LegacyHiveRuleFilter)
                (rules as? LegacyHiveRuleFilter)?.toDanmakuRules()
            }
            emptyList()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            listOf(LegacyHiveIssue(0, "Unable to migrate video danmaku rules", "localcache"))
        }
        val issues = ruleIssues + migrateLegacyHive(app.filesDir, saveReply = history::openReplyHistory, rememberCompletion = { name ->
            when (name) {
                "setting", "video", "localcache" -> settings.rememberLegacyImport(name)
                "account" -> sessions.rememberLegacyAccounts()
                "historyword", "reply" -> history.rememberLegacyImport(name)
                "watchprogress" -> OfflinePlaybackProgress.rememberLegacyImport(app)
                else -> error("Unknown migration target")
            }
        }, isComplete = { name ->
            when (name) {
                "setting", "video" -> settings.hasLegacyImport(name)
                // Don't create an ambiguous box receipt if the rule retry boundary could not be recorded.
                "localcache" -> !ruleSourcePrepared || settings.hasLegacyImport(name)
                "account" -> sessions.hasHandledLegacyAccounts()
                "historyword", "reply" -> history.hasLegacyImport(name)
                "watchprogress" -> OfflinePlaybackProgress.hasLegacyImport(app)
                else -> false
            }
        }) { name, data ->
            when (name) {
                "setting" -> settings.importLegacyPreferences(data.preferences.setting, PreferenceBox.SETTING)
                "video" -> settings.importLegacyPreferences(data.preferences.video, PreferenceBox.VIDEO)
                "localcache" -> settings.importLegacyLocalCache(data.cachedPreferences())
                "account" -> sessions.importLegacyAccounts(data, settings.preferences.value.buvid)
                "historyword" -> check(history.importLegacySearches(data.searchHistory))
                "reply" -> history.importLegacyReplies(data.legacyReplies())
                "watchprogress" -> OfflinePlaybackProgress.importLegacy(app, data)
                else -> error("Unknown migration target")
            }
        }
        history.pendingImports = issues.mapTo(mutableSetOf()) { it.box }
        if (history.replyHistoryEnabled) {
            try {
                if (!history.hasLegacyImport(PRESERVED_REPLIES_SOURCE)) {
                    migratePreservedReplies(app.filesDir) { history.importLegacyReplies(it, PRESERVED_REPLIES_SOURCE) }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                history.pendingImports += PRESERVED_REPLIES_SOURCE
                return@withContext issues + LegacyHiveIssue(0, "Unable to migrate saved reply archive", "reply")
            }
        }
        issues
    }
}

internal fun LegacyHiveImportResult.importProgress(contains: (String) -> Boolean, put: (String, Long) -> Unit) {
    val entries = boxes.getValue("watchprogress").entries
    for ((cid, position) in watchProgress) {
        val key = cid.toString()
        // Flutter reads the string key even if an older numeric key still exists.
        if (!contains(key)) put(key, entries[key] as? Long ?: position)
    }
}

internal fun LegacyHiveImportResult.cachedPreferences(): JsonObject = buildJsonObject {
    val cache = boxes.getValue("localcache").entries
    (cache["buvid"] as? String)?.let { put("buvid", JsonPrimitive(it)) }
    (cache["historyPause"] as? Boolean)?.let { put("historyPause", JsonPrimitive(it)) }
    cache["blackMids"]?.let { ids ->
        require(ids is Set<*>)
        put("blackMids", JsonArray(ids.map { id ->
            require(id is Long)
            JsonPrimitive(id)
        }))
    }
}

internal fun LegacyHiveImportResult.missingAccounts(existing: List<Account>, buvid: String?): JsonObject {
    val ids = existing.mapTo(mutableSetOf()) { it.mid }
    return JsonObject(accounts.filterNot { it.mid in ids }.associate { account ->
        // A null role on an existing installation is an explicit anonymous selection.
        account.mid.toString() to account.copy(
            types = if (ids.isEmpty()) account.types else emptySet(),
            buvid = account.buvid ?: buvid,
        ).toJson()
    })
}

// Older native versions kept Flutter archives as a file instead of merging them into Room.
internal const val PRESERVED_REPLIES_SOURCE = "reply.json"

internal suspend fun migratePreservedReplies(filesDir: File, write: suspend (List<SavedReply>) -> Unit) {
    val file = File(filesDir, "legacy-data-archive/reply.json")
    if (!file.exists()) return
    require(!Files.isSymbolicLink(file.parentFile!!.toPath()) && !Files.isSymbolicLink(file.toPath()) && file.isFile)
    require(file.length() <= 64L * 1024 * 1024)
    val json = file.readBytes().decodeToString(throwOnInvalidSequence = true)
    val records = SavedReplyCodec.records(Json.parseToJsonElement(json).jsonArray)
    write(records)
    // Do not replay the old snapshot after the user deletes a comment. Keep the original for recovery.
    Files.move(file.toPath(), File(file.parentFile, "reply.json.migrated").toPath(), StandardCopyOption.ATOMIC_MOVE)
}

internal fun LegacyHiveImportResult.legacyReplies(): List<SavedReply> =
    boxes.getValue("reply").entries.map { (key, bytes) ->
        require(key is String && (key.toLongOrNull() ?: 0L) > 0L)
        require(bytes is ByteArray)
        SavedReply(key, bytes, replyCreationTime(bytes))
    }

// Index only top-level ReplyInfo fields (v1.pb.dart); preserve the entire message for display and export.
internal fun replyCreationTime(proto: ByteArray): Long {
    val input = ByteBuffer.wrap(proto)
    fun varint(): Long {
        var value = 0L
        for (shift in 0..63 step 7) {
            require(input.hasRemaining())
            val byte = input.get().toInt() and 0xff
            require(shift != 63 || byte <= 1)
            value = value or ((byte and 0x7f).toLong() shl shift)
            if (byte < 128) return value
        }
        throw IllegalArgumentException("Invalid reply varint")
    }
    var id = 0L
    var ctime = 0L
    while (input.hasRemaining()) {
        val tag = varint()
        require(tag in 8L..0xffff_ffffL)
        val field = tag ushr 3
        val wire = (tag and 7L).toInt()
        if (field == 2L || field == 10L) require(wire == 0)
        val skip = when (wire) {
            0 -> {
                val number = varint()
                when (field) {
                    2L -> id = number
                    10L -> ctime = number
                }
                continue
            }
            1 -> 8L
            2 -> varint()
            5 -> 4L
            else -> throw IllegalArgumentException("Unsupported reply wire type")
        }
        require(skip in 0L..input.remaining().toLong())
        input.position(input.position() + skip.toInt())
    }
    require(id > 0L)
    return ctime
}

private val migrationMutex = Mutex()

internal suspend fun migrateLegacyHive(
    filesDir: File,
    saveReply: () -> Boolean = { true },
    rememberCompletion: suspend (String) -> Unit = {},
    isComplete: suspend (String) -> Boolean = { false },
    write: suspend (String, LegacyHiveImportResult) -> Unit,
): List<LegacyHiveIssue> = migrationMutex.withLock {
    val directory = File(filesDir, "hive")
    val issues = mutableListOf<LegacyHiveIssue>()
    for (name in listOf("setting", "video", "localcache", "account", "historyword", "watchprogress", "reply")) {
        currentCoroutineContext().ensureActive()
        try {
            // A closed reply box still has a migration history. Only open unmarked data when enabled.
            val enabled = name != "reply" || (issues.none { it.box == "setting" } && saveReply())
            val done = File(filesDir, "legacy-hive-v1.$name")
            val marked = done.isFile
            if (!marked && (!enabled || !File(directory, LegacyHiveImporter.BOX_FILES.getValue(name)).exists())) continue
            if (isComplete(name)) continue
            if (marked) {
                // Older installs recorded a successful write only in this file.
                rememberCompletion(name)
                continue
            }
            val names = if (name == "account") setOf(name, "userinfo") else setOf(name)
            val data = LegacyHiveImporter.importDirectory(directory, names = names)
            // A damaged suffix can contain a newer value or a tombstone, including logout.
            if (data.issues.isNotEmpty()) {
                issues += data.issues.map { if (it.box.isEmpty()) it.copy(box = name) else it }
                continue
            }
            check(name in data.boxes)
            if (name == "localcache" && issues.any { it.box == "setting" }) continue
            val pending = File(filesDir, "legacy-hive-v1.$name.pending")
            check(pending.createNewFile() || (pending.isFile && !Files.isSymbolicLink(pending.toPath())))
            write(name, data)
            // Each destination also tolerates a process death between its commit and this marker.
            Files.move(pending.toPath(), done.toPath(), StandardCopyOption.ATOMIC_MOVE)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            issues += LegacyHiveIssue(0, "Unable to migrate Hive box", name)
        }
    }
    issues.toList()
}
