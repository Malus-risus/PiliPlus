package com.example.piliplus

import android.content.Context
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.piliplus.core.data.PiliDatabase
import com.example.piliplus.core.data.SavedReply
import java.util.UUID
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SavedReplyMigrationTest {
    @Test fun upgradeKeepsDraftsAndOrdersRepliesByTimeWithoutOverwritingNativeCopies() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val name = "reply-migration-${UUID.randomUUID()}.db"
        try {
            context.openOrCreateDatabase(name, Context.MODE_PRIVATE, null).use { old ->
                old.execSQL("""CREATE TABLE watch_history (
                    accountId TEXT NOT NULL, bvid TEXT NOT NULL, cid INTEGER NOT NULL,
                    title TEXT NOT NULL, cover TEXT NOT NULL, positionMs INTEGER NOT NULL,
                    durationMs INTEGER NOT NULL, watchedAt INTEGER NOT NULL, PRIMARY KEY(accountId, bvid, cid))""")
                old.execSQL("CREATE TABLE search_history (term TEXT NOT NULL PRIMARY KEY, searchedAt INTEGER NOT NULL)")
                old.execSQL("""CREATE TABLE reply_drafts (
                    accountId TEXT NOT NULL, oid INTEGER NOT NULL, parentId INTEGER NOT NULL,
                    text TEXT NOT NULL, updatedAt INTEGER NOT NULL, PRIMARY KEY(accountId, oid, parentId))""")
                old.execSQL("""CREATE TABLE local_cache (
                    accountId TEXT NOT NULL, key TEXT NOT NULL, json TEXT NOT NULL,
                    expiresAt INTEGER NOT NULL, PRIMARY KEY(accountId, key))""")
                old.execSQL("INSERT INTO reply_drafts VALUES ('guest', 9, 0, '草稿', 7)")
                old.version = 1
            }
            val newest = SavedReply("2", byteArrayOf(16, 2, 80, 30), 30)
            val database = PiliDatabase.create(context, name)
            try {
                val dao = database.localDataDao()
                assertEquals("草稿", dao.draft("guest", 9, 0)?.text)
                dao.importReplies(listOf(newest))
                dao.importReplies(listOf(
                    SavedReply("2", byteArrayOf(16, 2, 80, 1), 1),
                    SavedReply("9", byteArrayOf(16, 9, 80, 10), 10),
                    SavedReply("100", byteArrayOf(16, 100, 80, 10), 10),
                ))
                dao.clearCache()
                val rows = dao.savedReplies()
                assertEquals(listOf("2", "100", "9"), rows.map { it.storageKey })
                assertArrayEquals(newest.proto, rows.first().proto)
                dao.deleteSavedReply("9")
                dao.deleteSavedReply("9")
                assertEquals(listOf("2", "100"), dao.savedReplies().map { it.storageKey })
                dao.saveReplies(listOf(SavedReply("100", byteArrayOf(16, 100, 80, 40), 40)))
                assertEquals(listOf("100", "2"), dao.savedReplies().map { it.storageKey })
                dao.clearSavedReplies()
                assertEquals(0, dao.savedReplies().size)
                assertEquals("草稿", dao.draft("guest", 9, 0)?.text)
            } finally {
                database.close()
            }
        } finally {
            context.deleteDatabase(name)
        }
    }
}
