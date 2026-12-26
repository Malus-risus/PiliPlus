package com.example.piliplus.core.data

import androidx.room.withTransaction
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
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
    fun playbackAccountId(): String {
        val roles = sessions.roleAccounts.value
        return roles[AccountRole.HEARTBEAT]?.id ?: roles[AccountRole.MAIN]?.id ?: "guest"
    }
    private fun mainAccountId(): String = sessions.roleAccounts.value[AccountRole.MAIN]?.id ?: "guest"

    val records: Flow<List<WatchHistory>> = sessions.roleAccounts
        .map { roles -> roles[AccountRole.HEARTBEAT]?.id ?: roles[AccountRole.MAIN]?.id ?: "guest" }
        .distinctUntilChanged().flatMapLatest(dao::history)
    val searches: Flow<List<SearchHistory>> = dao.searchHistory()

    suspend fun progress(bvid: String, cid: Long, accountId: String = playbackAccountId()): PlaybackProgress? =
        dao.progress(accountId, bvid, cid)

    suspend fun saveProgress(bvid: String, cid: Long, positionMs: Long, durationMs: Long, title: String, cover: String, accountId: String = playbackAccountId()) {
        if (bvid.isBlank() || cid <= 0 || positionMs < 0 || durationMs < 0) return
        dao.save(WatchHistory(accountId, bvid, cid, title, cover, positionMs, durationMs, System.currentTimeMillis()))
    }

    suspend fun delete(bvid: String, cid: Long) = dao.delete(playbackAccountId(), bvid, cid)
    suspend fun clear() = dao.clear(playbackAccountId())

    internal suspend fun importLegacySearches(terms: List<String>) {
        if (terms.isEmpty()) return
        database.withTransaction {
            dao.importSearches(legacySearchRecords(terms, dao.oldestSearchTime() ?: System.currentTimeMillis()))
        }
    }

    suspend fun addSearch(term: String) {
        if (settings.preferences.value.recordSearchHistory && term.isNotEmpty()) {
            dao.saveSearch(SearchHistory(term, System.currentTimeMillis()))
        }
    }
    suspend fun deleteSearch(term: String) = dao.deleteSearch(term)
    suspend fun clearSearch() = dao.clearSearch()

    internal suspend fun importLegacyReplies(records: List<SavedReply>) {
        if (records.isNotEmpty()) local.importReplies(records)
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
        if (replyHistoryEnabled) local.clearSavedReplies()
    }

    suspend fun exportSavedReplies(): JsonArray? {
        if (!replyHistoryEnabled) return null
        return withContext(Dispatchers.Default) {
            // The archive iterates Hive keys; the on-screen list instead sorts by ctime.
            val rows = local.savedReplies().sortedByDescending { it.storageKey.toLong() }
            JsonArray(rows.map(SavedReplyCodec::decode))
        }
    }

    suspend fun importSavedReplies(values: JsonArray) {
        if (!replyHistoryEnabled) return
        val records = withContext(Dispatchers.Default) { SavedReplyCodec.records(values) }
        if (records.isNotEmpty()) local.saveReplies(records)
    }

    suspend fun savePostedReply(reply: JsonObject) {
        if (!replyHistoryEnabled) return
        val record = withContext(Dispatchers.Default) { SavedReplyCodec.fromPostedReply(reply) }
        local.saveReplies(listOf(record))
    }

    suspend fun deleteSavedReply(replyId: Long) {
        if (replyHistoryEnabled) local.deleteSavedReply(replyId.toString())
    }

    suspend fun draft(oid: Long, parentId: Long = 0): ReplyDraft? = local.draft(mainAccountId(), oid, parentId)
    suspend fun saveDraft(oid: Long, parentId: Long = 0, text: String) {
        if (settings.preferences.value.saveReply) {
            local.saveDraft(ReplyDraft(mainAccountId(), oid, parentId, text, System.currentTimeMillis()))
        }
    }
    suspend fun deleteDraft(oid: Long, parentId: Long = 0) = local.deleteDraft(mainAccountId(), oid, parentId)
    suspend fun cache(key: String): String? = local.cache(mainAccountId(), key, System.currentTimeMillis())?.json
    suspend fun putCache(key: String, json: String, ttlMs: Long = 60 * 60 * 1000) = local.saveCache(
        LocalCacheEntry(mainAccountId(), key, json, System.currentTimeMillis() + ttlMs),
    )
    suspend fun clearCache() = local.clearCache()
}

internal fun legacySearchRecords(terms: List<String>, before: Long): List<SearchHistory> =
    terms.distinct().mapIndexed { index, term ->
        SearchHistory(term, Math.subtractExact(before, index + 1L))
    }
