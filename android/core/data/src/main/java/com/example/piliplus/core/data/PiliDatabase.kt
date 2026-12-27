package com.example.piliplus.core.data

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import kotlinx.coroutines.flow.Flow

@Entity(tableName = "watch_history", primaryKeys = ["accountId", "bvid", "cid"])
data class WatchHistory(
    val accountId: String,
    val bvid: String,
    val cid: Long,
    val title: String,
    val cover: String,
    val positionMs: Long,
    val durationMs: Long,
    val watchedAt: Long,
)

data class PlaybackProgress(val positionMs: Long, val durationMs: Long)

@Entity(tableName = "search_history", primaryKeys = ["term"])
data class SearchHistory(val term: String, val searchedAt: Long)

@Entity(tableName = "reply_drafts", primaryKeys = ["accountId", "oid", "parentId"])
data class ReplyDraft(val accountId: String, val oid: Long, val parentId: Long, val text: String, val updatedAt: Long)

// Flutter shares one reply box across accounts. Debug copies may have different keys for the same reply.
@Entity(tableName = "saved_replies", primaryKeys = ["storageKey"])
class SavedReply(val storageKey: String, val proto: ByteArray, val ctime: Long)

@Entity(tableName = "local_cache", primaryKeys = ["accountId", "key"])
data class LocalCacheEntry(val accountId: String, val key: String, val json: String, val expiresAt: Long)

@Dao
interface HistoryDao {
    @Query("SELECT * FROM watch_history WHERE accountId = :accountId ORDER BY watchedAt DESC LIMIT 500")
    fun history(accountId: String): Flow<List<WatchHistory>>
    @Query("SELECT positionMs, durationMs FROM watch_history WHERE accountId = :accountId AND bvid = :bvid AND cid = :cid")
    suspend fun progress(accountId: String, bvid: String, cid: Long): PlaybackProgress?
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun save(history: WatchHistory)
    @Query("DELETE FROM watch_history WHERE accountId = :accountId AND bvid = :bvid AND cid = :cid")
    suspend fun delete(accountId: String, bvid: String, cid: Long)
    @Query("DELETE FROM watch_history WHERE accountId = :accountId")
    suspend fun clear(accountId: String)
    @Query("DELETE FROM watch_history")
    suspend fun clearAll()
    @Query("SELECT * FROM search_history ORDER BY searchedAt DESC")
    fun searchHistory(): Flow<List<SearchHistory>>
    @Query("SELECT MIN(searchedAt) FROM search_history")
    suspend fun oldestSearchTime(): Long?
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun importSearches(records: List<SearchHistory>)
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun saveSearch(record: SearchHistory)
    @Query("DELETE FROM search_history WHERE term = :term")
    suspend fun deleteSearch(term: String)
    @Query("DELETE FROM search_history")
    suspend fun clearSearch()
}

@Dao
interface LocalDataDao {
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun importReplies(records: List<SavedReply>)
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun saveReplies(records: List<SavedReply>)
    @Query("SELECT * FROM saved_replies ORDER BY ctime DESC, CAST(storageKey AS INTEGER) DESC")
    suspend fun savedReplies(): List<SavedReply>
    @Query("DELETE FROM saved_replies WHERE storageKey = :storageKey")
    suspend fun deleteSavedReply(storageKey: String)
    @Query("DELETE FROM saved_replies")
    suspend fun clearSavedReplies()
    @Query("SELECT * FROM reply_drafts WHERE accountId = :accountId AND oid = :oid AND parentId = :parentId")
    suspend fun draft(accountId: String, oid: Long, parentId: Long): ReplyDraft?
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun saveDraft(draft: ReplyDraft)
    @Query("DELETE FROM reply_drafts WHERE accountId = :accountId AND oid = :oid AND parentId = :parentId")
    suspend fun deleteDraft(accountId: String, oid: Long, parentId: Long)
    @Query("SELECT * FROM local_cache WHERE accountId = :accountId AND `key` = :key AND expiresAt > :now")
    suspend fun cache(accountId: String, key: String, now: Long): LocalCacheEntry?
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun saveCache(entry: LocalCacheEntry)
    @Query("DELETE FROM local_cache")
    suspend fun clearCache()
    @Query("DELETE FROM reply_drafts WHERE accountId = :accountId")
    suspend fun clearDrafts(accountId: String)
    @Query("DELETE FROM reply_drafts")
    suspend fun clearAllDrafts()
}

@Database(entities = [WatchHistory::class, SearchHistory::class, ReplyDraft::class, SavedReply::class, LocalCacheEntry::class], version = 2, exportSchema = true)
abstract class PiliDatabase : RoomDatabase() {
    abstract fun historyDao(): HistoryDao
    abstract fun localDataDao(): LocalDataDao

    companion object {
        private val migration1To2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("CREATE TABLE saved_replies (storageKey TEXT NOT NULL PRIMARY KEY, proto BLOB NOT NULL, ctime INTEGER NOT NULL)")
            }
        }

        fun create(context: Context, name: String = "piliplus.db"): PiliDatabase = Room.databaseBuilder(
            context.applicationContext, PiliDatabase::class.java, name,
        ).addMigrations(migration1To2).build()
    }
}
