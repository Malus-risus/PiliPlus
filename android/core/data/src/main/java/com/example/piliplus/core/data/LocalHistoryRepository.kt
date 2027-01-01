package com.example.piliplus.core.data

import android.content.Context
import androidx.room.withTransaction
import com.example.piliplus.core.network.BiliApiClient
import com.example.piliplus.core.network.BiliEndpoints
import com.example.piliplus.core.network.BiliRepository
import com.example.piliplus.core.network.ReplyHistoryWrite
import java.io.File
import java.nio.file.Files
import java.security.MessageDigest
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject

@OptIn(ExperimentalCoroutinesApi::class)
class LocalHistoryRepository(
    private val database: PiliDatabase,
    private val sessions: SessionRepository,
    private val settings: SettingsRepository,
) {
    private val dao = database.historyDao()
    private val local = database.localDataDao()
    private val legacy = database.legacyImportDao()
    private val snapshotWrites = Mutex()
    private val searchGate = SearchHistoryOperationGate()
    internal var pendingImports = emptySet<String>()
    private var progressClearedThrough = 0L
    @Volatile private var profileGeneration = 0L
    @Volatile private var snapshotClearedThrough = 0L
    private var repliesClearedThrough = 0L

    /** Capture this when a UI/user operation is accepted, before parsing or other asynchronous work. */
    class HistoryOperation internal constructor(internal val ticket: SearchHistoryOperationGate.Ticket)

    fun acceptOperation(): HistoryOperation = HistoryOperation(searchGate.accept())

    private suspend fun <T> withSnapshotAccess(operation: HistoryOperation, action: suspend () -> T): T? =
        snapshotWrites.withLock {
            if (operation.ticket.sequence <= snapshotClearedThrough) return@withLock null
            searchGate.run(operation.ticket, action)
        }

    suspend fun <T> withArchiveTransaction(operation: HistoryOperation, action: suspend (PiliDatabase) -> T): T? =
        withSnapshotAccess(operation) {
            // Snapshot the cache policy and credentials before a concurrent logout can retire them.
            sessions.withProfileCleanupState { database.withTransaction { action(database) } }
        }

    fun canArchiveCacheEntry(accountId: String, key: String) =
        key != "userInfoCache:$accountId" || !sessions.profilePending(accountId)

    suspend fun <T> replaceArchiveSnapshot(operation: HistoryOperation, write: suspend (PiliDatabase) -> T): T? =
        withSnapshotAccess(operation) {
            sessions.retryProfileDeletes()
            sessions.withProfileCleanupState {
                currentCoroutineContext().ensureActive()
                withContext(NonCancellable) {
                    val result = database.withTransaction { write(database) }
                    // A committed archive supersedes playback samples bound before this replacement.
                    progressClearedThrough = searchGate.accept().sequence
                    profileGeneration++
                    result
                }
            }
        }

    private fun playbackAccountId(): String {
        val roles = sessions.roleAccounts.value
        return roles[AccountRole.HEARTBEAT]?.id ?: roles[AccountRole.MAIN]?.id ?: "guest"
    }
    private fun mainAccountId(): String = sessions.roleAccounts.value[AccountRole.MAIN]?.id ?: "guest"

    suspend fun syncHistoryPause(api: BiliApiClient, paused: Boolean? = null): Boolean? {
        val roles = sessions.roleAccounts.value
        val main = roles[AccountRole.MAIN]?.takeUnless { it.needsLogin }
        val role = if (roles[AccountRole.HEARTBEAT] != null) AccountRole.HEARTBEAT else AccountRole.MAIN
        val owner = roles[role]?.takeUnless { it.needsLogin } ?: return null
        val mainKey = main?.roleKey ?: sessions.guestMainKey
        val bound = api.boundTo(if (paused == null) BiliEndpoints.historyStatus else BiliEndpoints.pauseHistory)
        if (!sessions.isCurrent(bound.session, role)) return null
        // A successful pause response belongs to the role assignment across a credential refresh.
        return settings.updateHistoryPause(toggle = paused != null, roleChanges = sessions.roleChanges, isCurrent = {
            sessions.ownsPage(mainKey, owner.roleKey)
        }) {
            val repository = BiliRepository(bound)
            if (paused == null) repository.historyStatus()
            else {
                repository.pauseHistory(paused)
                paused
            }
        }
    }

    val records: Flow<List<WatchHistory>> = sessions.roleAccounts
        .map { roles -> roles[AccountRole.HEARTBEAT]?.id ?: roles[AccountRole.MAIN]?.id ?: "guest" }
        .distinctUntilChanged().flatMapLatest(dao::history)
    val searches: Flow<List<SearchHistory>> = dao.searchHistory()

    fun bindPlaybackProgress(): BoundPlaybackProgress {
        val sequence = searchGate.accept().sequence
        val writer = sessions.playbackWriteAccountId()
        return BoundPlaybackProgress(writer ?: playbackAccountId(), sequence, canSave = writer != null)
    }

    inner class BoundPlaybackProgress internal constructor(
        private val accountId: String, private val sequence: Long, private val canSave: Boolean,
    ) {
        suspend fun read(bvid: String, cid: Long): PlaybackProgress? = dao.progress(accountId, bvid, cid)

        suspend fun save(bvid: String, cid: Long, positionMs: Long, durationMs: Long, title: String, cover: String) {
            if (!canSave || bvid.isBlank() || cid <= 0 || positionMs < 0 || durationMs < 0) return
            snapshotWrites.withLock {
                if (sequence <= progressClearedThrough) return
                dao.save(WatchHistory(accountId, bvid, cid, title, cover, positionMs, durationMs, System.currentTimeMillis()))
            }
        }
    }

    suspend fun clearLocalData(
        context: Context,
        operation: HistoryOperation = acceptOperation(),
    ) {
        require(searchGate.owns(operation.ticket))
        val offlineReset = OfflinePlaybackProgress.beginClear()
        // Queue both clears at confirmation. Search edits do not take the snapshot lock.
        clearIndependentStores(
            {
                searchGate.reset(operation.ticket) {
                    database.withTransaction {
                        dao.clearSearch()
                        completeImport("historyword")
                    }
                }
            },
            { clearSnapshot(context, operation.ticket.sequence, offlineReset) },
        )
    }

    private suspend fun clearSnapshot(context: Context, cutoff: Long, offlineReset: Long) {
        snapshotWrites.withLock {
            withContext(Dispatchers.IO) {
                clearIndependentStores(
                    {
                        dao.clearAll()
                        // Samples bound after confirmation may already be waiting behind this clear.
                        progressClearedThrough = maxOf(progressClearedThrough, cutoff)
                        snapshotClearedThrough = cutoff
                    },
                    {
                        local.clearAllDrafts()
                        snapshotClearedThrough = cutoff
                    },
                    {
                        local.clearCache()
                        profileGeneration++
                        snapshotClearedThrough = cutoff
                    },
                    {
                        // Flutter only clears the reply box if it opened at startup.
                        if (replyHistoryEnabled) {
                            clearSavedRepliesLocked(cutoff)
                            deletePreservedReplies(context.filesDir)
                        }
                    },
                    { OfflinePlaybackProgress.clear(context, offlineReset) },
                )
            }
        }
    }

    suspend fun delete(bvid: String, cid: Long) = dao.delete(playbackAccountId(), bvid, cid)
    suspend fun clear() = dao.clear(playbackAccountId())

    private fun deletedKey(source: String, key: String) =
        "$source.deleted:" + MessageDigest.getInstance("SHA-256").digest(key.encodeToByteArray()).toHexString()

    private suspend fun rememberDeletion(source: String, key: String) {
        if (source in pendingImports && !legacy.completed(source)) {
            val receipt = deletedKey(source, key)
            // A term can be searched and deleted again before Hive recovers.
            val repeated = source == "historyword" && legacy.completed(receipt)
            legacy.complete(LegacyImport(if (repeated) "$receipt#${UUID.randomUUID()}" else receipt))
        }
    }

    private suspend fun completeImport(source: String) {
        legacy.complete(LegacyImport(source))
        legacy.clearDeletedKeys(source)
    }

    internal suspend fun importLegacySearches(
        terms: List<String>,
        operation: HistoryOperation = acceptOperation(),
    ): Boolean = searchGate.run(operation.ticket) {
        database.withTransaction {
            if (!legacy.completed("historyword")) {
                if (terms.isNotEmpty()) {
                    val existing = dao.listSearches()
                    // Each native row or deletion consumes only the first remaining match, including old unsuffixed receipts.
                    val skip = legacy.deletedKeys("historyword").groupingBy { it.substringBefore('#') }.eachCountTo(mutableMapOf())
                    existing.groupingBy { deletedKey("historyword", it.term) }.eachCountTo(skip)
                    val missing = if (skip.isEmpty()) terms else terms.filter { term ->
                        val key = deletedKey("historyword", term)
                        val count = skip[key] ?: 0
                        if (count > 0) skip[key] = count - 1
                        count == 0
                    }
                    if (missing.isNotEmpty()) {
                        dao.importSearches(legacySearchRecords(missing, existing.lastOrNull()?.searchedAt ?: System.currentTimeMillis()))
                    }
                }
                completeImport("historyword")
            }
            true
        }
    } ?: false

    suspend fun addSearch(
        term: String,
        operation: HistoryOperation = acceptOperation(),
    ): Boolean = writeSearch(operation) {
        if (settings.preferences.value.recordSearchHistory && term.isNotEmpty()) {
            database.withTransaction {
                val first = dao.newestSearch()
                if (first?.term == term) false else {
                    // Like long press, move only the first match; imports can contain duplicates.
                    dao.deleteSearch(term)
                    val now = System.currentTimeMillis()
                    val newest = first?.searchedAt
                    val searchedAt = newest?.let { if (it == Long.MAX_VALUE) it else maxOf(now, it + 1) } ?: now
                    dao.saveSearch(SearchHistory(term, searchedAt))
                    true
                }
            }
        } else false
    }

    /** Flutter removes the first matching term, even when a later duplicate was pressed. */
    suspend fun deleteSearch(
        term: String,
        operation: HistoryOperation = acceptOperation(),
    ): Boolean = writeSearch(operation) {
        database.withTransaction {
            if (dao.deleteSearch(term) == 0) return@withTransaction false
            rememberDeletion("historyword", term)
            true
        }
    }

    suspend fun replaceSearches(
        terms: List<String>,
        operation: HistoryOperation = acceptOperation(),
    ): Boolean = writeSearch(operation, replaces = true) {
        database.withTransaction {
            dao.clearSearch()
            if (terms.isNotEmpty()) dao.importSearches(searchRecords(terms, System.currentTimeMillis()))
            completeImport("historyword")
        }
        true
    }

    private suspend fun writeSearch(
        operation: HistoryOperation,
        replaces: Boolean = false,
        write: suspend () -> Boolean,
    ): Boolean = searchGate.write(operation.ticket, replaces) {
        currentCoroutineContext().ensureActive()
        // Once the DAO starts, account for its commit even if the caller goes away.
        withContext(NonCancellable) { write() }
    }

    internal suspend fun importLegacyReplies(records: List<SavedReply>, source: String = "reply") {
        database.withTransaction {
            if (!legacy.completed(source)) {
                val deleted = legacy.deletedKeys(source).toHashSet()
                val remaining = if (deleted.isEmpty()) records else records.filterNot { deletedKey(source, it.storageKey) in deleted }
                if (remaining.isNotEmpty()) local.importReplies(remaining)
                completeImport(source)
            }
        }
    }

    internal suspend fun hasLegacyImport(source: String): Boolean = legacy.completed(source)

    internal suspend fun rememberLegacyImport(source: String) {
        database.withTransaction { completeImport(source) }
    }

    var replyHistoryEnabled: Boolean = false
        private set

    // Flutter opens the reply box once at startup; changing saveReply requires a restart.
    internal fun openReplyHistory(): Boolean {
        replyHistoryEnabled = settings.storageError.value == null && settings.preferences.value.saveReply
        return replyHistoryEnabled
    }

    suspend fun savedReplies(): List<JsonObject> = withContext(Dispatchers.Default) {
        if (replyHistoryEnabled) local.savedReplies().map(SavedReplyCodec::decode) else emptyList()
    }

    suspend fun clearSavedReplies() {
        if (!replyHistoryEnabled) return
        val cutoff = searchGate.accept().sequence
        snapshotWrites.withLock { clearSavedRepliesLocked(cutoff) }
    }

    private suspend fun clearSavedRepliesLocked(cutoff: Long) {
        currentCoroutineContext().ensureActive()
        withContext(NonCancellable) {
            database.withTransaction {
                local.clearSavedReplies()
                completeImport("reply")
                completeImport(PRESERVED_REPLIES_SOURCE)
            }
            repliesClearedThrough = maxOf(repliesClearedThrough, cutoff)
        }
    }

    suspend fun exportSavedReplies(): JsonArray? {
        if (!replyHistoryEnabled) return null
        return withContext(Dispatchers.Default) {
            // The archive iterates Hive keys; the on-screen list instead sorts by ctime.
            val rows = local.savedReplies().sortedByDescending { it.storageKey.toLong() }
            JsonArray(rows.map(SavedReplyCodec::decode))
        }
    }

    private fun canWriteReplies(operation: HistoryOperation) =
        searchGate.owns(operation.ticket) && operation.ticket.sequence > repliesClearedThrough

    suspend fun importSavedReplies(values: JsonArray, operation: HistoryOperation = acceptOperation()) {
        if (!replyHistoryEnabled) return
        val records = withContext(Dispatchers.Default) { SavedReplyCodec.records(values) }
        snapshotWrites.withLock {
            check(canWriteReplies(operation)) { "历史评论已清空，已取消导入" }
            if (records.isNotEmpty()) local.saveReplies(records)
        }
    }

    // The request may still be uploading pictures when the user clears reply history.
    fun bindReplyHistory(): ReplyHistoryWrite? {
        if (!replyHistoryEnabled) return null
        val operation = acceptOperation()
        return ReplyHistoryWrite(
            added = { reply ->
                val record = withContext(Dispatchers.Default) { SavedReplyCodec.fromPostedReply(reply) }
                snapshotWrites.withLock {
                    if (canWriteReplies(operation)) local.saveReplies(listOf(record))
                }
            },
            deleted = { id -> deleteSavedReply(id, operation) },
        )
    }

    suspend fun deleteSavedReply(replyId: Long, operation: HistoryOperation) {
        if (!replyHistoryEnabled) return
        snapshotWrites.withLock {
            if (!canWriteReplies(operation)) return
            val key = replyId.toString()
            database.withTransaction {
                local.deleteSavedReply(key)
                // A server deletion can precede the first successful import of this ID from either source.
                rememberDeletion("reply", key)
                rememberDeletion(PRESERVED_REPLIES_SOURCE, key)
            }
        }
    }

    suspend fun draft(oid: Long, parentId: Long = 0): ReplyDraft? = local.draft(mainAccountId(), oid, parentId)
    suspend fun saveDraft(oid: Long, parentId: Long = 0, text: String) {
        if (settings.preferences.value.saveReply) {
            local.saveDraft(ReplyDraft(mainAccountId(), oid, parentId, text, System.currentTimeMillis()))
        }
    }
    suspend fun deleteDraft(oid: Long, parentId: Long = 0) = local.deleteDraft(mainAccountId(), oid, parentId)

    fun bindProfile(mid: Long) = BoundProfile(mid)

    inner class BoundProfile internal constructor(val mid: Long) {
        private val generation = profileGeneration
        val roleKey = sessions.accountFor(AccountRole.MAIN)?.takeIf { it.mid == mid && !it.needsLogin }?.roleKey
        private val id = mid.toString()
        private val key = "userInfoCache:$mid"
        val session = sessions.sessionForAccount(id)

        fun isCurrent() = roleKey != null && generation == profileGeneration &&
            sessions.isCurrent(session, AccountRole.MAIN) && sessions.accountFor(AccountRole.MAIN)?.roleKey == roleKey

        suspend fun read(): String? {
            if (!isCurrent() || sessions.profilePending(id)) return null
            return local.cache(id, key, System.currentTimeMillis())?.json?.takeIf {
                isCurrent() && !sessions.profilePending(id)
            }
        }

        suspend fun save(json: String) = snapshotWrites.withLock {
            if (sessions.profilePending(id)) sessions.retryProfileDeletes()
            // Serialize the credential check with logout's DELETE in the same Room database.
            database.withTransaction {
                if (isCurrent() && !sessions.profilePending(id)) {
                    local.saveCache(LocalCacheEntry(id, key, json, Long.MAX_VALUE))
                }
            }
        }
    }

    suspend fun clearCache() = local.clearNetworkCache()
}

/** Rejects late replacements without reserving a queue slot for work that may be cancelled. */
internal class SearchHistoryOperationGate {
    class Ticket internal constructor(internal val owner: Any, internal val sequence: Long)

    private val mutex = Mutex()
    private val owner = Any()
    private var next = 0L
    private var clearedThrough = 0L
    private var latestEdit = 0L
    private var latestReplacement = 0L

    fun accept(): Ticket = synchronized(owner) { Ticket(owner, ++next) }
    fun owns(ticket: Ticket) = ticket.owner === owner

    suspend fun <T> run(ticket: Ticket, action: suspend () -> T): T? {
        if (!owns(ticket)) return null
        return mutex.withLock { if (ticket.sequence <= clearedThrough) null else action() }
    }

    suspend fun write(ticket: Ticket, replaces: Boolean = false, action: suspend () -> Boolean): Boolean = run(ticket) {
        val supersededBy = if (replaces) latestEdit else latestReplacement
        if (ticket.sequence <= supersededBy) return@run false
        if (action()) {
            latestEdit = maxOf(latestEdit, ticket.sequence)
            if (replaces) latestReplacement = ticket.sequence
        }
        true
    } ?: false

    suspend fun <T> reset(cutoff: Ticket = accept(), action: suspend () -> T): T {
        require(owns(cutoff))
        // Mutex resumes suspended callers in FIFO order, including consecutive resets.
        return mutex.withLock { action().also { clearedThrough = maxOf(clearedThrough, cutoff.sequence) } }
    }
}

internal fun deletePreservedReplies(filesDir: File) {
    val directory = File(filesDir, "legacy-data-archive")
    require(!Files.isSymbolicLink(directory.toPath()))
    Files.deleteIfExists(File(directory, "reply.json").toPath())
    Files.deleteIfExists(File(directory, "reply.json.migrated").toPath())
}

internal fun legacySearchRecords(terms: List<String>, before: Long): List<SearchHistory> =
    terms.mapIndexed { index, term ->
        SearchHistory(term, Math.subtractExact(before, index + 1L))
    }

internal fun searchRecords(terms: List<String>, newestAt: Long): List<SearchHistory> =
    terms.mapIndexed { index, term -> SearchHistory(term, Math.subtractExact(newestAt, index.toLong())) }
