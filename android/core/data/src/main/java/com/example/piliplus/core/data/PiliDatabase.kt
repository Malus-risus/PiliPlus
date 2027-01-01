package com.example.piliplus.core.data

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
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

@Entity(tableName = "search_history")
data class SearchHistory(
    val term: String,
    val searchedAt: Long,
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
)

@Entity(tableName = "reply_drafts", primaryKeys = ["accountId", "oid", "parentId"])
data class ReplyDraft(val accountId: String, val oid: Long, val parentId: Long, val text: String, val updatedAt: Long)

// Flutter shares one reply box across accounts. Debug copies may have different keys for the same reply.
@Entity(tableName = "saved_replies", primaryKeys = ["storageKey"])
class SavedReply(val storageKey: String, val proto: ByteArray, val ctime: Long)

@Entity(tableName = "local_cache", primaryKeys = ["accountId", "key"])
data class LocalCacheEntry(val accountId: String, val key: String, val json: String, val expiresAt: Long)

@Entity(tableName = "legacy_imports")
data class LegacyImport(@PrimaryKey val source: String)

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
    @Query("SELECT * FROM search_history ORDER BY searchedAt DESC, id DESC")
    fun searchHistory(): Flow<List<SearchHistory>>
    @Query("SELECT * FROM search_history ORDER BY searchedAt DESC, id DESC")
    suspend fun listSearches(): List<SearchHistory>
    @Query("SELECT * FROM search_history ORDER BY searchedAt DESC, id DESC LIMIT 1")
    suspend fun newestSearch(): SearchHistory?
    @Insert
    suspend fun importSearches(records: List<SearchHistory>)
    @Insert
    suspend fun saveSearch(record: SearchHistory)
    @Query("DELETE FROM search_history WHERE id = (SELECT id FROM search_history WHERE term = :term ORDER BY searchedAt DESC, id DESC LIMIT 1)")
    suspend fun deleteSearch(term: String): Int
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
    @Query("SELECT accountId FROM local_cache WHERE `key` = 'userInfoCache:' || accountId")
    suspend fun profileCacheAccountIds(): List<String>
    @Query("DELETE FROM local_cache WHERE accountId IN (:accountIds) AND `key` = 'userInfoCache:' || accountId")
    suspend fun deleteProfiles(accountIds: Set<String>)
    @Query("DELETE FROM local_cache WHERE `key` = 'userInfoCache:' || accountId")
    suspend fun deleteAllProfiles()
    @Query("DELETE FROM local_cache WHERE `key` != 'userInfoCache:' || accountId")
    suspend fun clearNetworkCache()
    @Query("DELETE FROM local_cache")
    suspend fun clearCache()
    @Query("DELETE FROM reply_drafts WHERE accountId = :accountId")
    suspend fun clearDrafts(accountId: String)
    @Query("DELETE FROM reply_drafts")
    suspend fun clearAllDrafts()
}

@Dao
interface LegacyImportDao {
    @Query("SELECT EXISTS(SELECT 1 FROM legacy_imports WHERE source = :source)")
    suspend fun completed(source: String): Boolean

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun complete(vararg imports: LegacyImport)

    @Query("SELECT source FROM legacy_imports WHERE source GLOB (:box || '.deleted:*')")
    suspend fun deletedKeys(box: String): List<String>

    @Query("DELETE FROM legacy_imports WHERE source GLOB (:box || '.deleted:*')")
    suspend fun clearDeletedKeys(box: String)
}

@Database(entities = [WatchHistory::class, SearchHistory::class, ReplyDraft::class, SavedReply::class, LocalCacheEntry::class, LegacyImport::class], version = 4, exportSchema = true)
abstract class PiliDatabase : RoomDatabase() {
    abstract fun historyDao(): HistoryDao
    abstract fun localDataDao(): LocalDataDao
    abstract fun legacyImportDao(): LegacyImportDao

    companion object {
        private val migration1To2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("CREATE TABLE saved_replies (storageKey TEXT NOT NULL PRIMARY KEY, proto BLOB NOT NULL, ctime INTEGER NOT NULL)")
            }
        }
        private val migration2To3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("CREATE TABLE legacy_imports (source TEXT NOT NULL PRIMARY KEY)")
            }
        }
        private val migration3To4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("CREATE TABLE search_history_new (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, term TEXT NOT NULL, searchedAt INTEGER NOT NULL)")
                // Older queries had no tiebreaker. Use the newest rowid first when timestamps match.
                db.execSQL("INSERT INTO search_history_new (term, searchedAt) SELECT term, searchedAt FROM search_history ORDER BY searchedAt DESC, rowid ASC")
                db.execSQL("DROP TABLE search_history")
                db.execSQL("ALTER TABLE search_history_new RENAME TO search_history")
            }
        }

        fun create(context: Context, name: String = "piliplus.db"): PiliDatabase = Room.databaseBuilder(
            context.applicationContext, PiliDatabase::class.java, name,
        ).addMigrations(migration1To2, migration2To3, migration3To4).build()
    }
}
