package com.example.piliplus

import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import android.database.sqlite.SQLiteConstraintException
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.piliplus.core.data.DanmakuRuleFilter
import com.example.piliplus.core.data.LegacyHiveImporter
import com.example.piliplus.core.data.LegacyHiveMigrationCoordinator
import com.example.piliplus.core.data.LocalHistoryRepository
import com.example.piliplus.core.data.PiliDatabase
import com.example.piliplus.core.data.SettingsRepository
import com.example.piliplus.core.data.WebDavRepository
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.UUID
import java.util.zip.CRC32
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class LegacyHistoryResetTest {
    @get:Rule val temporary = TemporaryFolder(InstrumentationRegistry.getInstrumentation().targetContext.cacheDir)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private lateinit var settings: SettingsRepository

    @Before fun openSettings() = runBlocking {
        val store = PreferenceDataStoreFactory.create(scope = scope) { temporary.root.resolve("history.preferences_pb") }
        settings = SettingsRepository(store, scope)
        withTimeout(10_000) { settings.ready.first { it } }
        check(settings.storageError.value == null)
    }

    @After fun closeSettings() = runBlocking { scope.coroutineContext.job.cancelAndJoin() }

    @Test fun replacingSearchesRefreshesAnAlreadyOpenObserverAndItsNextEdit() = runBlocking {
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as PiliPlusApplication
        val graph = withTimeout(30_000) { app.graph.filterNotNull().first() }
        val name = "search-history-archive-${UUID.randomUUID()}.db"
        val database = PiliDatabase.create(app, name)
        val history = LocalHistoryRepository(database, graph.sessions, settings)
        val observed = Channel<List<String>>(Channel.CONFLATED)
        val observer = launch { history.searches.collect { rows -> observed.send(rows.map { it.term }) } }
        try {
            assertEquals(emptyList<String>(), withTimeout(10_000) { observed.receive() })
            assertTrue(history.replaceSearches(listOf("restored", "keep", "restored")))
            assertEquals(listOf("restored", "keep", "restored"), withTimeout(10_000) { observed.receive() })
            val pendingRestore = history.acceptOperation()
            assertTrue(history.deleteSearch("restored"))
            assertFalse(history.replaceSearches(listOf("stale"), pendingRestore))
            assertEquals(listOf("keep", "restored"), withTimeout(10_000) { observed.receive() })
            val reopened = PiliDatabase.create(app, name)
            try {
                assertEquals(listOf("keep", "restored"), reopened.historyDao().listSearches().map { it.term })
            } finally {
                reopened.close()
            }
        } finally {
            observer.cancelAndJoin()
            observed.close()
            database.close()
            app.deleteDatabase(name)
        }
    }

    @Test fun submittingAnImportedSearchMovesOneOccurrenceWithoutCreatingAnother() = runBlocking {
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as PiliPlusApplication
        val graph = withTimeout(30_000) { app.graph.filterNotNull().first() }
        val name = "search-history-submit-${UUID.randomUUID()}.db"
        val database = PiliDatabase.create(app, name)
        val history = LocalHistoryRepository(database, graph.sessions, settings)
        try {
            assertTrue(history.replaceSearches(listOf("other", "same", "middle", "same")))
            settings.setBoolean("recordSearchHistory", false)
            history.addSearch("private")
            assertEquals(listOf("other", "same", "middle", "same"), history.searches.first().map { it.term })
            settings.setBoolean("recordSearchHistory", true)
            history.addSearch("same")
            assertEquals(listOf("same", "other", "middle", "same"), history.searches.first().map { it.term })
        } finally {
            database.close()
            app.deleteDatabase(name)
        }
    }

    @Test fun removingAnImportedTermDeletesItsFirstOccurrenceAndResetRejectsAnOldReplacement() = runBlocking {
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as PiliPlusApplication
        val graph = withTimeout(30_000) { app.graph.filterNotNull().first() }
        val name = "search-history-operations-${UUID.randomUUID()}.db"
        val database = PiliDatabase.create(app, name)
        val history = LocalHistoryRepository(database, graph.sessions, settings)
        try {
            assertTrue(history.replaceSearches(listOf("same", "middle", "same")))
            val entries = history.searches.first()
            assertEquals(listOf("same", "middle", "same"), entries.map { it.term })
            assertTrue(history.deleteSearch(entries.last().term))
            assertEquals(listOf("middle", "same"), history.searches.first().map { it.term })

            val acceptedBeforeReset = history.acceptOperation()
            val files = File(app.cacheDir, "search-history-reset-${UUID.randomUUID()}").apply { check(mkdir()) }
            try {
                history.clearLocalData(object : ContextWrapper(app) {
                    override fun getApplicationContext(): Context = this
                    override fun getFilesDir(): File = files
                    override fun getSharedPreferences(name: String, mode: Int): SharedPreferences =
                        app.getSharedPreferences("$name-${files.name}", mode)
                })
                assertFalse(history.replaceSearches(listOf("late"), acceptedBeforeReset))
                assertTrue(history.searches.first().isEmpty())
                assertTrue(history.replaceSearches(listOf("new")))
                assertEquals(listOf("new"), history.searches.first().map { it.term })
            } finally {
                app.deleteSharedPreferences("playback-progress-${files.name}")
                files.deleteRecursively()
            }
        } finally {
            database.close()
            app.deleteDatabase(name)
        }
    }

    @Test fun upgradingHistoricalRoomSchemasPreservesNativeRows() = runBlocking {
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as PiliPlusApplication
        val graph = withTimeout(30_000) { app.graph.filterNotNull().first() }
        for (version in 1..3) {
            val name = "legacy-history-v$version-${UUID.randomUUID()}.db"
            val files = File(app.cacheDir, name).apply { check(mkdir()) }
            val context = object : ContextWrapper(app) {
                override fun getApplicationContext(): Context = this
                override fun getFilesDir(): File = files
            }
            val hive = File(files, "hive").apply { check(mkdir()) }
            val native = "native term".encodeToByteArray()
            val old = "old".encodeToByteArray()
            File(hive, "historyword.hive").writeBytes(
                frame("cacheList", byteArrayOf(9) + int(3) + int(native.size) + native + int(old.size) + old + int(old.size) + old),
            )
            val done = File(files, "legacy-hive-v1.historyword")
            val repliesDone = File(files, "legacy-hive-v1.reply")
            if (version == 1) check(File(files, "legacy-hive-v1.historyword.pending").createNewFile())
            if (version == 2) {
                check(done.createNewFile())
                check(repliesDone.createNewFile())
                settings.setBoolean("saveReply", false)
                File(files, "hive/reply.hive").writeBytes(
                    frame("43", byteArrayOf(5) + int(4) + byteArrayOf(16, 43, 80, 1)),
                )
            }
            try {
                app.openOrCreateDatabase(name, Context.MODE_PRIVATE, null).use { old ->
                    // Recreate the first Compose database and the table added by the v1-to-v2 migration.
                    old.execSQL("CREATE TABLE watch_history (accountId TEXT NOT NULL, bvid TEXT NOT NULL, cid INTEGER NOT NULL, title TEXT NOT NULL, cover TEXT NOT NULL, positionMs INTEGER NOT NULL, durationMs INTEGER NOT NULL, watchedAt INTEGER NOT NULL, PRIMARY KEY (accountId, bvid, cid))")
                    old.execSQL("CREATE TABLE search_history (term TEXT NOT NULL PRIMARY KEY, searchedAt INTEGER NOT NULL)")
                    old.execSQL("CREATE TABLE reply_drafts (accountId TEXT NOT NULL, oid INTEGER NOT NULL, parentId INTEGER NOT NULL, text TEXT NOT NULL, updatedAt INTEGER NOT NULL, PRIMARY KEY (accountId, oid, parentId))")
                    old.execSQL("CREATE TABLE local_cache (accountId TEXT NOT NULL, key TEXT NOT NULL, json TEXT NOT NULL, expiresAt INTEGER NOT NULL, PRIMARY KEY (accountId, key))")
                    old.execSQL("INSERT INTO search_history VALUES ('native term', 12)")
                    if (version == 3) {
                        old.execSQL("INSERT INTO search_history VALUES ('tie older', 12)")
                        old.execSQL("INSERT INTO search_history VALUES ('tie newest', 12)")
                    }
                    old.execSQL("INSERT INTO watch_history VALUES ('guest', 'BV1', 42, 'Title', '', 123, 456, 12)")
                    old.execSQL("INSERT INTO reply_drafts VALUES ('guest', 42, 0, 'draft', 12)")
                    old.execSQL("INSERT INTO local_cache VALUES ('guest', 'example', '{}', 13)")
                    if (version >= 2) {
                        old.execSQL("CREATE TABLE saved_replies (storageKey TEXT NOT NULL PRIMARY KEY, proto BLOB NOT NULL, ctime INTEGER NOT NULL)")
                        old.execSQL("INSERT INTO saved_replies VALUES ('42', X'102A5001', 1)")
                    }
                    if (version >= 3) {
                        old.execSQL("CREATE TABLE legacy_imports (source TEXT NOT NULL PRIMARY KEY)")
                        old.execSQL("INSERT INTO legacy_imports VALUES ('historyword')")
                    }
                    old.version = version
                }
                val upgraded = PiliDatabase.create(app, name)
                try {
                    val migratedSearches = upgraded.historyDao().searchHistory().first().map { it.term }
                    if (version == 3) assertEquals(listOf("tie newest", "tie older", "native term"), migratedSearches)
                    else assertEquals(listOf("native term"), migratedSearches)
                    assertEquals(123L, upgraded.historyDao().progress("guest", "BV1", 42)?.positionMs)
                    assertEquals("draft", upgraded.localDataDao().draft("guest", 42, 0)?.text)
                    assertEquals("{}", upgraded.localDataDao().cache("guest", "example", 12)?.json)
                    assertEquals(if (version >= 2) listOf("42") else emptyList<String>(), upgraded.localDataDao().savedReplies().map { it.storageKey })
                    assertEquals(version == 3, upgraded.legacyImportDao().completed("historyword"))
                    val history = LocalHistoryRepository(upgraded, graph.sessions, settings)
                    val coordinator = LegacyHiveMigrationCoordinator(context, settings, graph.sessions, history)
                    assertTrue(coordinator.migrate().isEmpty())
                    val expected = if (version == 1) migratedSearches + listOf("old", "old") else migratedSearches
                    assertEquals(expected, history.searches.first().map { it.term })
                    assertTrue(upgraded.legacyImportDao().completed("historyword"))
                    if (version == 2) {
                        assertFalse(history.replyHistoryEnabled)
                        assertTrue(upgraded.legacyImportDao().completed("reply"))
                    }
                    if (version == 1) {
                        // Simulate the filesystem marker missing after Room has committed the import.
                        assertTrue(done.delete())
                        assertTrue(coordinator.migrate().isEmpty())
                        assertEquals(expected, history.searches.first().map { it.term })
                    }
                } finally {
                    upgraded.close()
                }
                if (version == 2) {
                    // The legacy Hive file still contains a term the user had already removed.
                    assertTrue(done.delete())
                    assertTrue(repliesDone.delete())
                    settings.setBoolean("saveReply", true)
                    val reopened = PiliDatabase.create(app, name)
                    try {
                        val history = LocalHistoryRepository(reopened, graph.sessions, settings)
                        assertTrue(LegacyHiveMigrationCoordinator(context, settings, graph.sessions, history).migrate().isEmpty())
                        assertEquals(listOf("native term"), history.searches.first().map { it.term })
                        assertTrue(history.replyHistoryEnabled)
                        assertEquals(listOf("42"), reopened.localDataDao().savedReplies().map { it.storageKey })
                    } finally {
                        reopened.close()
                    }
                }
            } finally {
                app.deleteDatabase(name)
                files.deleteRecursively()
            }
        }
    }

    private fun historyContext(app: Context, files: File) = object : ContextWrapper(app) {
        override fun getApplicationContext(): Context = this
        override fun getFilesDir(): File = files
        override fun getSharedPreferences(name: String, mode: Int): SharedPreferences =
            app.getSharedPreferences("${files.name}-$name", mode)
    }

    private fun oldSearchFrame() = frame("cacheList", byteArrayOf(9) + int(1) + int(3) + "old".encodeToByteArray())

    private suspend fun withHistory(
        context: Context,
        check: suspend (LocalHistoryRepository, LegacyHiveMigrationCoordinator, PiliDatabase) -> Unit,
    ) {
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as PiliPlusApplication
        val graph = withTimeout(30_000) { app.graph.filterNotNull().first() }
        val db = PiliDatabase.create(app, "${context.filesDir.name}.db")
        try {
            val history = LocalHistoryRepository(db, graph.sessions, settings)
            check(history, LegacyHiveMigrationCoordinator(context, settings, graph.sessions, history), db)
        } finally {
            db.close()
        }
    }

    @Test fun clearingOrReplacingSearchesPreventsReplayAfterHiveRepair() = runBlocking {
        for (terms in listOf(emptyList(), listOf("same", "middle", "same"))) {
            checkSearchRetry(replacement = terms) { history, _, _ ->
                assertTrue(history.replaceSearches(terms))
            }
        }
    }

    @Test fun staleReplacementAfterAddingASearchStillAllowsLegacyRetry() = runBlocking {
        checkSearchRetry { history, _, beforeAdd ->
            assertFalse(history.replaceSearches(listOf("stale"), beforeAdd))
        }
    }

    @Test fun failedSearchReceiptRollsBackReplacementAndAllowsLegacyRetry() = runBlocking {
        checkSearchRetry { history, db, _ ->
            val before = db.historyDao().listSearches()
            val sql = db.openHelper.writableDatabase
            sql.execSQL(
                """CREATE TRIGGER reject_search_receipt AFTER INSERT ON legacy_imports
                   WHEN NEW.source = 'historyword'
                   BEGIN SELECT RAISE(ABORT, 'search receipt blocked'); END""",
            )
            try {
                history.replaceSearches(listOf("replacement"))
                fail("Expected the historyword receipt to abort the replacement")
            } catch (failure: SQLiteConstraintException) {
                assertTrue(failure.message.orEmpty().contains("search receipt blocked"))
            }
            sql.execSQL("DROP TRIGGER reject_search_receipt")
            assertEquals(before, db.historyDao().listSearches())
        }
    }

    @Test fun deletingOneSearchDuringHiveFailureKeepsOtherTermsEligibleForRetry() = runBlocking {
        val old = frame("cacheList", byteArrayOf(9) + int(2) + int(3) + "new".encodeToByteArray() + int(3) + "old".encodeToByteArray())
        checkSearchRetry(old = old, beforeRetry = emptyList(), afterRetry = listOf("old")) { history, db, _ ->
            assertTrue(history.deleteSearch("old"))
            assertEquals(listOf("new"), history.searches.first().map { it.term })
            assertTrue(db.legacyImportDao().deletedKeys("historyword").isEmpty())
            val sql = db.openHelper.writableDatabase
            sql.execSQL(
                """CREATE TRIGGER reject_search_deletion AFTER INSERT ON legacy_imports
                   WHEN NEW.source GLOB 'historyword.deleted:*'
                   BEGIN SELECT RAISE(ABORT, 'search deletion blocked'); END""",
            )
            try {
                history.deleteSearch("new")
                fail("Expected the receipt to abort the deletion")
            } catch (failure: SQLiteConstraintException) {
                assertTrue(failure.message.orEmpty().contains("search deletion blocked"))
            }
            sql.execSQL("DROP TRIGGER reject_search_deletion")
            assertEquals(listOf("new"), history.searches.first().map { it.term })
            assertTrue(db.legacyImportDao().deletedKeys("historyword").isEmpty())
            assertTrue(history.deleteSearch("new"))
            assertEquals(1, db.legacyImportDao().deletedKeys("historyword").size)
        }
    }

    @Test fun duplicateSearchesAfterHiveRepairMatchAnUninterruptedImport() = runBlocking {
        val newer = int(3) + "new".encodeToByteArray()
        val older = int(3) + "old".encodeToByteArray()
        val source = frame("cacheList", byteArrayOf(9) + int(3) + newer + older + newer)
        val original = listOf("new", "old", "new")
        val normal = mutableListOf<List<String>>()
        withHiveBox("historyword") { context, search ->
            search.writeBytes(source)
            withHistory(context) { history, migrator, _ ->
                assertTrue(migrator.migrate().isEmpty())
                assertEquals(original, history.searches.first().map { it.term })
                repeat(2) {
                    history.addSearch("new")
                    normal.add(history.searches.first().map { it.term })
                    assertTrue(history.deleteSearch("new"))
                    normal.add(history.searches.first().map { it.term })
                }
            }
        }
        assertEquals(listOf(original, listOf("old", "new"), listOf("new", "old"), listOf("old")), normal)

        for (step in 1..normal.size) {
            val beforeRetry = if (step % 2 == 1) listOf("new") else emptyList()
            checkSearchRetry(old = source, beforeRetry = beforeRetry, afterRetry = normal[step - 1]) { history, db, _ ->
                if (step >= 2) assertTrue(history.deleteSearch("new"))
                if (step >= 3) assertTrue(history.addSearch("new"))
                if (step >= 4) assertTrue(history.deleteSearch("new"))
                assertEquals(step / 2, db.legacyImportDao().deletedKeys("historyword").size)
            }
        }
    }

    private suspend fun withHiveBox(box: String, block: suspend (Context, File) -> Unit) {
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext
        val fixture = "$box-retry-${UUID.randomUUID()}"
        val files = temporary.newFolder(fixture)
        val context = historyContext(app, files)
        val hive = files.resolve("hive").apply { check(mkdir()) }.resolve("$box.hive")
        try {
            block(context, hive)
        } finally {
            app.deleteDatabase("$fixture.db")
            app.deleteSharedPreferences("$fixture-compose-danmaku-rules")
        }
    }

    private suspend fun checkSearchRetry(
        replacement: List<String>? = null,
        old: ByteArray = oldSearchFrame(),
        beforeRetry: List<String> = replacement ?: listOf("new"),
        afterRetry: List<String> = replacement ?: listOf("new", "old"),
        edit: suspend (LocalHistoryRepository, PiliDatabase, LocalHistoryRepository.HistoryOperation) -> Unit,
    ) {
        withHiveBox("historyword") { context, search ->
            search.writeBytes(old.copyOf(old.size - 1))
            withHistory(context) { history, migrator, db ->
                assertEquals("historyword", migrator.migrate().single().box)
                val beforeAdd = history.acceptOperation()
                assertTrue(history.addSearch("new"))
                assertEquals(listOf("new"), history.searches.first().map { it.term })
                assertFalse(db.legacyImportDao().completed("historyword"))
                edit(history, db, beforeAdd)
                assertEquals(replacement != null, db.legacyImportDao().completed("historyword"))
                assertEquals(beforeRetry, history.searches.first().map { it.term })
            }
            search.writeBytes(old)
            repeat(2) {
                withHistory(context) { history, migrator, db ->
                    assertTrue(migrator.migrate().isEmpty())
                    assertEquals(afterRetry, history.searches.first().map { it.term })
                    assertTrue(db.legacyImportDao().completed("historyword"))
                    assertTrue(db.legacyImportDao().deletedKeys("historyword").isEmpty())
                }
            }
        }
    }

    @Test fun repairedHiveHonorsTheSameDeletedKeyAsAnOpenReplyBox() = runBlocking {
        // Flutter's debug bulk save copies one reply to multiple keys. Deletion targets just the decimal key.
        fun reply(key: String, id: Byte) = frame(key, byteArrayOf(5) + int(4) + byteArrayOf(16, id, 80, 1))
        suspend fun LocalHistoryRepository.replyIds() = savedReplies().map { (it["id"] as JsonPrimitive).content }
        val source = reply("42", 43) + reply("43", 42) + reply("44", 42) + reply("45", 45)
        for (damaged in listOf(false, true)) {
            withHiveBox("reply") { context, hive ->
                hive.writeBytes(if (damaged) source.copyOf(source.size - 1) else source)
                context.filesDir.resolve("legacy-data-archive").apply { check(mkdir()) }
                    .resolve("reply.json").writeText("""[{"id":"42","ctime":"1"}]""")
                withHistory(context) { history, migrator, db ->
                    assertEquals(if (damaged) listOf("reply") else emptyList(), migrator.migrate().map { it.box })
                    val rows = db.localDataDao().savedReplies()
                    assertEquals(if (damaged) listOf("42") else listOf("45", "44", "43", "42"), rows.map { it.storageKey })
                    assertEquals(if (damaged) listOf("42") else listOf("45", "42", "42", "43"), history.replyIds())
                    history.deleteSavedReply(42, history.acceptOperation())
                    assertEquals(if (damaged) 1 else 0, db.legacyImportDao().deletedKeys("reply").size)
                }
                hive.writeBytes(source)
                repeat(2) {
                    withHistory(context) { history, migrator, db ->
                        assertTrue(migrator.migrate().isEmpty())
                        assertEquals(listOf("45", "44", "43"), db.localDataDao().savedReplies().map { it.storageKey })
                        assertEquals(listOf("45", "42", "42"), history.replyIds())
                        assertTrue(db.legacyImportDao().completed("reply"))
                        assertTrue(db.legacyImportDao().deletedKeys("reply").isEmpty())
                    }
                }
            }
        }
    }

    @Test fun deletingAnArchivedReplyLocallyPreventsReplayAfterHiveRepair() = runBlocking {
        checkReplyRetry("reply") { it.deleteSavedReply(42, it.acceptOperation()) }
    }

    @Test fun successfulServerDeletionPreventsReplayAfterReplyArchiveRepair() = runBlocking {
        checkReplyRetry("reply.json") { checkNotNull(it.bindReplyHistory()).deleted(42) }
    }

    @Test fun serverDeletionBeforeEitherImportSurvivesSeparateRepairs() = runBlocking {
        checkReplyRetry("reply", "reply.json") { checkNotNull(it.bindReplyHistory()).deleted(42) }
    }

    private suspend fun checkReplyRetry(vararg failed: String, delete: suspend (LocalHistoryRepository) -> Unit) {
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext
        val fixture = "reply-retry-${UUID.randomUUID()}"
        val files = temporary.newFolder(fixture)
        val context = historyContext(app, files)
        val hive = files.resolve("hive").apply { check(mkdir()) }.resolve("reply.hive")
        val archive = files.resolve("legacy-data-archive").apply { check(mkdir()) }.resolve("reply.json")
        val hiveReply = frame("42", byteArrayOf(5) + int(4) + byteArrayOf(16, 42, 80, 1))
        val jsonReply = """{"id":"42","ctime":"1"}"""
        val pending = failed.toMutableSet()
        hive.writeBytes(if ("reply" in pending) hiveReply.copyOf(hiveReply.size - 1) else hiveReply)
        archive.writeText(if ("reply.json" in pending) "[" else "[$jsonReply]")

        val imported = mutableListOf<String>()
        suspend fun checkDeletion(db: PiliDatabase) {
            assertEquals(imported, db.localDataDao().savedReplies().map { it.storageKey })
            val legacy = db.legacyImportDao()
            for (box in listOf("reply", "reply.json")) {
                assertEquals(box, box !in pending, legacy.completed(box))
                assertEquals(box, if (box in pending) 1 else 0, legacy.deletedKeys(box).size)
            }
        }

        try {
            withHistory(context) { history, migrator, db ->
                assertEquals(pending.size, migrator.migrate().size)
                val before = if (pending.size == 2) emptyList() else listOf("42")
                assertEquals(before, db.localDataDao().savedReplies().map { it.storageKey })
                val sql = db.openHelper.writableDatabase
                sql.execSQL(
                    """CREATE TRIGGER reject_reply_deletion AFTER INSERT ON legacy_imports
                       WHEN NEW.source GLOB '${failed.last()}.deleted:*'
                       BEGIN SELECT RAISE(ABORT, 'reply deletion blocked'); END""",
                )
                try {
                    delete(history)
                    fail("Expected the receipt to abort the reply deletion")
                } catch (failure: SQLiteConstraintException) {
                    assertTrue(failure.message.orEmpty().contains("reply deletion blocked"))
                }
                sql.execSQL("DROP TRIGGER reject_reply_deletion")
                assertEquals(before, db.localDataDao().savedReplies().map { it.storageKey })
                for (box in failed) assertTrue(db.legacyImportDao().deletedKeys(box).isEmpty())
                delete(history)
                checkDeletion(db)
            }
            for (box in failed) {
                if (box == "reply") {
                    hive.writeBytes(hiveReply + frame("43", byteArrayOf(5) + int(4) + byteArrayOf(16, 43, 80, 2)))
                    imported.add("43")
                } else {
                    archive.writeText("""[$jsonReply,{"id":"44","ctime":"3"}]""")
                    imported.add(0, "44")
                }
                pending.remove(box)
                withHistory(context) { _, migrator, db ->
                    assertEquals(pending.size, migrator.migrate().size)
                    checkDeletion(db)
                }
            }
            withHistory(context) { history, migrator, db ->
                assertTrue(migrator.migrate().isEmpty())
                checkDeletion(db)
                history.importSavedReplies(Json.parseToJsonElement("[$jsonReply]").jsonArray)
            }
            imported.add("42")
            withHistory(context) { _, migrator, db ->
                assertTrue(migrator.migrate().isEmpty())
                checkDeletion(db)
            }
        } finally {
            app.deleteDatabase("$fixture.db")
            app.deleteSharedPreferences("$fixture-compose-danmaku-rules")
        }
    }

    @Test fun reopeningAfterResetCannotReplaySearchOrSavedReplies() = runBlocking {
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext
        val fixture = "legacy-history-reset-${UUID.randomUUID()}"
        val files = File(app.cacheDir, fixture).apply { check(mkdir()) }
        val context = historyContext(app, files)
        val hive = File(files, "hive").apply { check(mkdir()) }
        val search = File(hive, "historyword.hive").apply { writeBytes(oldSearchFrame()) }
        val reply = File(hive, "reply.hive").apply {
            writeBytes(frame("42", byteArrayOf(5) + int(4) + byteArrayOf(16, 42, 80, 1)))
        }
        val archive = File(files, "legacy-data-archive/reply.json").apply {
            check(parentFile!!.mkdir())
            writeText("""[{"id":"52","ctime":"2","content":{"message":"old archive"}}]""")
        }
        val oldArchive = archive.readText()

        try {
            withHistory(context) { history, migrator, db ->
                assertTrue(migrator.migrate().isEmpty())
                assertEquals(listOf("old"), history.searches.first().map { it.term })
                assertEquals(listOf("52", "42"), db.localDataDao().savedReplies().map { it.storageKey })
            }
            withHistory(context) { history, _, db ->
                assertFalse(history.replyHistoryEnabled)
                history.clearLocalData(context)
                assertTrue(history.searches.first().isEmpty())
                assertEquals(listOf("52", "42"), db.localDataDao().savedReplies().map { it.storageKey })
                assertTrue(archive.resolveSibling("reply.json.migrated").isFile)
            }
            withHistory(context) { history, migrator, db ->
                assertTrue(migrator.migrate().isEmpty())
                val beforeReset = history.acceptOperation()
                history.clearLocalData(context)
                val replies = Json.parseToJsonElement(oldArchive).jsonArray
                val result = runCatching { history.importSavedReplies(replies, beforeReset) }
                assertEquals("历史评论已清空，已取消导入", result.exceptionOrNull()?.message)
                assertTrue(db.localDataDao().savedReplies().isEmpty())
            }
            assertTrue(File(files, "legacy-hive-v1.historyword").delete())
            assertTrue(File(files, "legacy-hive-v1.reply").delete())
            archive.writeText(oldArchive)
            assertTrue(search.isFile && reply.isFile)
            withHistory(context) { history, migrator, db ->
                assertTrue(migrator.migrate().isEmpty())
                assertTrue(history.searches.first().isEmpty())
                assertTrue(db.localDataDao().savedReplies().isEmpty())
                history.addSearch("new")
                history.importSavedReplies(Json.parseToJsonElement("""[{"id":"42","ctime":"3"}]""").jsonArray)
                assertEquals(listOf("new"), history.searches.first().map { it.term })
                assertEquals(3L, db.localDataDao().savedReplies().single().ctime)
                val pending = history.acceptOperation()
                history.clearSavedReplies()
                history.importSavedReplies(Json.parseToJsonElement("""[{"id":"42","ctime":"4"}]""").jsonArray)
                history.deleteSavedReply(42, pending)
                assertEquals(4L, db.localDataDao().savedReplies().single().ctime)
            }
        } finally {
            app.deleteDatabase("$fixture.db")
            app.deleteSharedPreferences("$fixture-playback-progress")
            files.deleteRecursively()
        }
    }

    @Test fun emptyRestoredVideoBoxSurvivesLegacyRetry() = runBlocking {
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as PiliPlusApplication
        val graph = withTimeout(30_000) { app.graph.filterNotNull().first() }
        val phase = InstrumentationRegistry.getArguments().getString("restorePhase")
        val fixture = if (phase == null) "restore-${UUID.randomUUID()}" else "restore-video-process"
        val files = File(app.cacheDir, fixture).apply { check(if (phase == "read") isDirectory else mkdir()) }
        val context = object : ContextWrapper(app) {
            override fun getApplicationContext(): Context = this
            override fun getFilesDir(): File = files
            override fun getSharedPreferences(name: String, mode: Int): SharedPreferences =
                app.getSharedPreferences("$fixture-$name", mode)
        }
        val database = PiliDatabase.create(app, "$fixture.db")
        val hive = files.resolve("hive")
        val process = files.resolve("pid")
        val videoKey = stringPreferencesKey("video_json")
        val marker = files.resolve("legacy-hive-v1.video")
        val store = PreferenceDataStoreFactory.create(scope = scope) { files.resolve("restore.preferences_pb") }
        try {
            withTimeout(30_000) {
                if (phase != "read") {
                    check(hive.mkdir())
                    val speed = ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).putDouble(2.0).array()
                    hive.resolve("video.hive").writeBytes(frame("playSpeedDefault", byteArrayOf(2) + speed))
                    store.edit { it[videoKey] = "[]" }
                } else {
                    assertTrue(process.readText() != android.os.Process.myPid().toString())
                }
                val source = LegacyHiveImporter.importDirectory(hive)
                assertTrue(source.issues.isEmpty())
                assertEquals(2f, source.preferences.playbackSpeed, 0f)
                val repository = SettingsRepository(store, scope)
                val history = LocalHistoryRepository(database, graph.sessions, repository)
                val migrator = LegacyHiveMigrationCoordinator(context, repository, graph.sessions, history)
                if (phase != "read") {
                    assertEquals("video", migrator.migrate().single().box)
                    assertTrue(repository.storageError.value != null)
                    assertFalse(marker.exists())
                    MockWebServer().use { server ->
                        server.start()
                        repository.set("webdavUri", JsonPrimitive(server.url("/dav/").toString()))
                        server.enqueue(MockResponse.Builder().code(207).body("""
                            <d:multistatus xmlns:d="DAV:"><d:response><d:href>/dav/</d:href><d:propstat>
                            <d:status>HTTP/1.1 200 OK</d:status><d:prop><d:resourcetype><d:collection/>
                            </d:resourcetype></d:prop></d:propstat></d:response></d:multistatus>
                        """.trimIndent()).build())
                        server.enqueue(MockResponse.Builder().code(201).build())
                        server.enqueue(MockResponse.Builder().code(200).body("""{"setting":{},"video":{}}""").build())
                        WebDavRepository(repository).restore()
                    }
                    assertEquals("{}", store.data.first()[videoKey])
                    assertTrue(repository.storageError.value == null)
                    if (phase == "write") {
                        process.writeText(android.os.Process.myPid().toString())
                        return@withTimeout
                    }
                }
                assertFalse(marker.exists())
                assertTrue(migrator.migrate().isEmpty())
                assertTrue(repository.storageError.value == null)
                assertEquals("{}", store.data.first()[videoKey])
                assertEquals(1f, repository.preferences.value.playbackSpeed, 0f)
                repository.importJson("""{"setting":{},"video":{"playSpeedDefault":1.5}}""")
                assertEquals(1.5f, repository.preferences.value.playbackSpeed, 0f)
            }
        } finally {
            scope.coroutineContext.job.cancelAndJoin()
            database.close()
            if (phase != "write") {
                app.deleteDatabase("$fixture.db")
                app.deleteSharedPreferences("$fixture-compose-danmaku-rules")
                files.deleteRecursively()
            }
        }
        reportRestartPhase("restore", phase)
    }

    @Test fun videoRulesRetryAfterCacheMigrationAndKeepTheStoredRegexPattern() = runBlocking {
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as PiliPlusApplication
        val graph = withTimeout(30_000) { app.graph.filterNotNull().first() }
        val files = temporary.newFolder("video-rules")
        val fixture = "legacy-video-rules-${UUID.randomUUID()}"
        val preferencesName = "$fixture-compose-danmaku-rules"
        val context = object : ContextWrapper(app) {
            override fun getApplicationContext(): Context = this
            override fun getFilesDir(): File = files
            override fun getSharedPreferences(name: String, mode: Int): SharedPreferences =
                app.getSharedPreferences("$fixture-$name", mode)
        }
        val hive = File(files, "hive").apply { check(mkdir()) }
        val pattern = "/spam/".encodeToByteArray()
        File(hive, "localcache.hive").writeBytes(
            frame("historyPause", byteArrayOf(3, 1)) +
                frame("danmakuFilterRules", byteArrayOf(44) + int(0) + int(1) + int(pattern.size) + pattern + int(0)),
        )
        val legacyRules = app.getSharedPreferences(preferencesName, Context.MODE_PRIVATE)
        val database = PiliDatabase.create(app, "$fixture.db")
        suspend fun openRules(check: suspend (SettingsRepository, LegacyHiveMigrationCoordinator) -> Unit) {
            val ruleScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
            try {
                val store = PreferenceDataStoreFactory.create(scope = ruleScope) { files.resolve("rules.preferences_pb") }
                val repository = SettingsRepository(store, ruleScope)
                val history = LocalHistoryRepository(database, graph.sessions, repository)
                withTimeout(15_000) { check(repository, LegacyHiveMigrationCoordinator(context, repository, graph.sessions, history)) }
            } finally {
                ruleScope.coroutineContext.job.cancelAndJoin()
            }
        }

        try {
            assertTrue(legacyRules.edit().putString("rules", "[").commit())
            openRules { repository, migrator ->
                val issues = migrator.migrate()
                assertEquals("Unable to migrate video danmaku rules", issues.single().reason)
                assertTrue(repository.preferences.value.bool("historyPause"))
                assertTrue(files.resolve("legacy-hive-v1.localcache").isFile)
                assertTrue(repository.videoDanmakuRules.value.isEmpty())
            }
            assertTrue(legacyRules.edit().remove("rules").commit())
            openRules { _, migrator -> assertTrue(migrator.migrate().isEmpty()) }
            openRules { repository, _ ->
                repository.ready.first { it }
                val filter = DanmakuRuleFilter(repository.videoDanmakuRules.value)
                assertTrue(filter.blocks("/SPAM/"))
                assertFalse(filter.blocks("SPAM"))
                repository.resetAll()
            }
            openRules { repository, migrator ->
                assertTrue(migrator.migrate().isEmpty())
                assertTrue(repository.videoDanmakuRules.value.isEmpty())
                assertFalse(repository.preferences.value.bool("historyPause"))
            }
        } finally {
            database.close()
            app.deleteDatabase("$fixture.db")
            app.deleteSharedPreferences(preferencesName)
        }
    }

    private fun int(value: Int) = ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(value).array()

    private fun frame(key: String, value: ByteArray): ByteArray {
        val payload = byteArrayOf(1, key.length.toByte()) + key.encodeToByteArray() + value
        val frame = int(payload.size + 8) + payload
        return frame + int(CRC32().apply { update(frame) }.value.toInt())
    }
}
