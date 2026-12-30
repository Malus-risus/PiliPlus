package com.example.piliplus

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.SharedPreferences
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.Process
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.isEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.core.app.ActivityOptionsCompat
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.test.platform.app.InstrumentationRegistry
import com.example.piliplus.core.data.AccountRole
import com.example.piliplus.core.data.LegacyHiveMigrationCoordinator
import com.example.piliplus.core.data.LocalCacheEntry
import com.example.piliplus.core.data.LocalHistoryRepository
import com.example.piliplus.core.data.OfflinePlaybackProgress
import com.example.piliplus.core.data.PiliDatabase
import com.example.piliplus.core.data.ReplyDraft
import com.example.piliplus.core.data.SessionRepository
import com.example.piliplus.core.data.SettingsRepository
import com.example.piliplus.core.designsystem.PiliPlusTheme
import com.example.piliplus.feature.settings.AboutScreen
import java.io.File
import java.io.IOException
import java.util.UUID
import java.util.zip.ZipFile
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class AboutResetTest {
    @get:Rule val compose = createComposeRule()

    private enum class Failure { ACCOUNTS, SETTINGS, SEARCH, PLAYBACK, PROFILE }

    @Test fun accountWriteFailureDoesNotPreventOtherStoresFromClearing() = resetWithFailure(Failure.ACCOUNTS)

    @Test fun settingsWriteFailureDoesNotPreventOtherStoresFromClearing() = resetWithFailure(Failure.SETTINGS)

    @Test fun failedSearchDeletionStillRetiresOfflineProgressAndPreservesDownloads() = resetWithFailure(Failure.SEARCH)

    @Test fun failedPlaybackDeletionKeepsItsBindingButClearsSearchAndCache() = resetWithFailure(Failure.PLAYBACK)

    @Test fun failedCacheDeletionRetiresProfilesAndClearsTheOtherStores() = resetWithFailure(Failure.PROFILE)

    private fun resetWithFailure(failure: Failure) {
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext
        val phaseArgument = when (failure) {
            Failure.SEARCH -> "resetPhase"
            Failure.PROFILE -> "profileResetPhase"
            else -> null
        }
        val phase = phaseArgument?.let { InstrumentationRegistry.getArguments().getString(it) }
        check(phase == null || phase == "write" || phase == "read")
        val name = when {
            phase == null -> "about-reset-${UUID.randomUUID()}"
            failure == Failure.PROFILE -> "about-profile-reset-process-test"
            else -> "about-reset-process-test"
        }
        val files = File(app.cacheDir, name).apply { check(if (phase == "read") isDirectory else mkdir()) }
        val context = object : ContextWrapper(app) {
            override fun getApplicationContext(): Context = this
            override fun getFilesDir(): File = files
            override fun getSharedPreferences(name: String, mode: Int): SharedPreferences =
                app.getSharedPreferences("${name}-${files.name}", mode)
        }
        val job = SupervisorJob()
        val scope = CoroutineScope(job + Dispatchers.IO)
        val database = PiliDatabase.create(app, "$name.db")
        try {
            val settingsStore = ResetStore(PreferenceDataStoreFactory.create(scope = scope) { files.resolve("settings.preferences_pb") })
            val accountsStore = ResetStore(PreferenceDataStoreFactory.create(scope = scope) { files.resolve("accounts.preferences_pb") })
            val settings = SettingsRepository(settingsStore, scope)
            val sessions = SessionRepository(context, scope, store = accountsStore, deviceBuvid = settings::deviceBuvid,
                profileCache = database.localDataDao())
            val history = LocalHistoryRepository(database, sessions, settings)
            val failAccounts = failure == Failure.ACCOUNTS
            val failSettings = failure == Failure.SETTINGS
            val failSearch = failure == Failure.SEARCH
            val failPlayback = failure == Failure.PLAYBACK
            val failProfile = failure == Failure.PROFILE
            val accountsKey = stringPreferencesKey("encrypted_accounts_v1")
            val settingsKey = stringPreferencesKey("setting_json")
            val profileDeletesKey = stringPreferencesKey("encrypted_profile_deletes_v1")
            val process = files.resolve("process-id")
            val download = files.resolve("offline-media/fixture.bin")
            val originalProfile = """{"mid":100,"name":"旧资料","face":""}"""
            val freshProfile = """{"mid":100,"name":"新资料","face":""}"""
            val cleanupError = "账号资料缓存清理失败"
            suspend fun assertCleared(db: PiliDatabase) {
                assertNull(db.localDataDao().draft("100", 42, 0))
                val row = db.localDataDao().cache("100", "userInfoCache:100", 0)
                if (failProfile) {
                    assertEquals(originalProfile, row?.json)
                    assertFalse(history.canArchiveCacheEntry("100", "userInfoCache:100"))
                } else assertNull(row)
                if (!failPlayback) assertNull(db.historyDao().progress("100", "BV17x411w7KC", 42))
            }
            fun verifyReopened(db: PiliDatabase, owner: LocalHistoryRepository) {
                assertTrue(files.resolve("hive/watchprogress.hive").isFile)
                assertNull(OfflinePlaybackProgress.read(context, 42))
                runBlocking { withTimeout(15_000) {
                    val migrator = LegacyHiveMigrationCoordinator(context, settings, sessions, owner)
                    assertTrue(migrator.migrate().isEmpty())
                    assertEquals(listOf("old"), owner.searches.first().map { it.term })
                    assertCleared(db)
                    assertEquals("新归档", owner.draft(42)?.text)
                    assertEquals(5_000L, owner.bindPlaybackProgress().read("BV17x411w7KC", 42)?.positionMs)
                } }
                assertNull(OfflinePlaybackProgress.read(context, 42))
                OfflinePlaybackProgress.save(context, 42, 4_000, OfflinePlaybackProgress.generation)
                assertEquals(4_000L, OfflinePlaybackProgress.read(context, 42))
                assertEquals("cached media", download.readText())
            }
            suspend fun restoreProfileOwner(): LocalHistoryRepository.BoundProfile {
                sessions.importAccounts("""{"100":{"cookies":{"SESSDATA":"restored"},"type":[0]}}""")
                val newBuvid = checkNotNull(settings.preferences.value.buvid)
                assertTrue(newBuvid.startsWith("XY"))
                assertEquals(newBuvid, sessions.buvidFor("https://api.bilibili.com/"))
                assertEquals(JsonPrimitive(newBuvid), settingsStore.data.first()[settingsKey]?.let {
                    Json.parseToJsonElement(it).jsonObject["buvid"]
                })
                return history.bindProfile(100).also {
                    assertTrue(it.isCurrent())
                    assertNull(it.read())
                }
            }
            fun showAbout(picker: ActivityResultRegistryOwner? = null) {
                compose.setContent {
                    // Keep About's offline SharedPreferences and files out of the real app stores.
                    val host = LocalContext.current
                    val isolatedHost = object : ContextWrapper(host) {
                        override fun getApplicationContext(): Context = context
                    }
                    CompositionLocalProvider(
                        LocalContext provides isolatedHost,
                        LocalActivityResultRegistryOwner provides checkNotNull(picker ?: LocalActivityResultRegistryOwner.current),
                    ) {
                        PiliPlusTheme { AboutScreen(settings, sessions, history, onBack = {}) }
                    }
                }
            }
            if (phase == "read") {
                val writePid = process.readText().toInt()
                assertTrue("Reset write and read must run in different processes", writePid != Process.myPid())
                runBlocking {
                    withTimeout(10_000) {
                        assertNull(accountsStore.data.first()[accountsKey])
                        assertNull(settingsStore.data.first()[settingsKey])
                        sessions.ready.first { it }
                        settings.ready.first { it }
                    }
                }
                assertNull(sessions.storageError.value)
                assertNull(settings.storageError.value)
                assertTrue(sessions.accounts.value.isEmpty())
                assertNull(settings.preferences.value.buvid)
                if (failProfile) {
                    assertNull(sessions.accountFor(AccountRole.MAIN))
                    assertEquals(cleanupError, sessions.profileCleanupError.value)
                    assertNull(OfflinePlaybackProgress.read(context, 42))
                    assertEquals("cached media", download.readText())
                    val owner = runBlocking { withTimeout(10_000) {
                        assertTrue(accountsStore.data.first().contains(profileDeletesKey))
                        assertCleared(database)
                        assertNull(history.bindProfile(100).read())
                        assertTrue(database.historyDao().listSearches().isEmpty())
                        assertTrue(database.legacyImportDao().completed("historyword"))
                        restoreProfileOwner().also {
                            assertTrue(accountsStore.data.first().contains(accountsKey))
                            assertTrue(accountsStore.data.first().contains(profileDeletesKey))
                            assertEquals(cleanupError, sessions.profileCleanupError.value)
                            assertCleared(database)
                        }
                    } }
                    val zip = files.resolve("profile-reset.zip")
                    showAbout(archivePicker(zip))
                    val archive = hasText("导入/导出所有数据")
                    compose.onNode(hasScrollToIndexAction()).performScrollToNode(archive)
                    compose.onNode(archive).performClick()
                    compose.onNode(hasAnyAncestor(isDialog()) and hasText("导出到压缩包")).performClick()
                    compose.waitUntil(15_000) {
                        zip.isFile && runCatching { ZipFile(zip).use { it.getEntry("local_data.json") != null } }.getOrDefault(false)
                    }
                    ZipFile(zip).use { result ->
                        fun read(name: String) = result.getInputStream(result.getEntry(name)).bufferedReader().use {
                            Json.parseToJsonElement(it.readText()).jsonObject
                        }
                        assertEquals(JsonPrimitive("restored"), read("account.json").getValue("100")
                            .jsonObject.getValue("cookies").jsonObject["SESSDATA"])
                        assertTrue(read("local_data.json").getValue("local_cache").jsonArray.isEmpty())
                    }
                    runBlocking { withTimeout(10_000) {
                        assertCleared(database)
                        assertNull(owner.read())
                        database.openHelper.writableDatabase.execSQL("DROP TRIGGER reject_profile")
                        owner.save(freshProfile)
                        assertEquals(freshProfile, history.bindProfile(100).read())
                        assertFalse(accountsStore.data.first().contains(profileDeletesKey))
                        assertNull(sessions.profileCleanupError.value)
                        assertTrue(history.canArchiveCacheEntry("100", "userInfoCache:100"))
                        val playback = history.bindPlaybackProgress()
                        playback.save("BV17x411w7KC", 42, 5_000, 20_000, "新采样", "")
                        assertEquals(5_000L, playback.read("BV17x411w7KC", 42)?.positionMs)
                    } }
                    OfflinePlaybackProgress.save(context, 42, 4_000, OfflinePlaybackProgress.generation)
                    assertEquals(4_000L, OfflinePlaybackProgress.read(context, 42))
                    assertEquals("cached media", download.readText())
                    reportProfileResetPhase("read")
                } else verifyReopened(database, history)
                return
            }
            runBlocking {
                withTimeout(10_000) {
                    settings.ready.first { it }
                    settings.set("buvid", JsonPrimitive("fixture-device"))
                    sessions.importAccounts("""{"100":{"cookies":{"DedeUserID":"100","SESSDATA":"fixture"},"type":[0]}}""")
                    assertTrue(accountsStore.data.first().contains(accountsKey))
                    assertTrue(settingsStore.data.first().contains(settingsKey))
                    assertTrue(history.replaceSearches(listOf("old")))
                }
            }
            val pendingArchive = history.acceptSearchOperation()
            val oldBinding = history.bindPlaybackProgress()
            runBlocking {
                oldBinding.save("BV17x411w7KC", 42, 1_000, 20_000, "视频", "")
                assertEquals(1_000L, database.historyDao().progress("100", "BV17x411w7KC", 42)?.positionMs)
                val local = database.localDataDao()
                local.saveDraft(ReplyDraft("100", 42, 0, "旧草稿", 1))
                local.saveCache(LocalCacheEntry("100", "userInfoCache:100", originalProfile, Long.MAX_VALUE))
                assertEquals("旧草稿", local.draft("100", 42, 0)?.text)
                assertEquals(originalProfile, local.cache("100", "userInfoCache:100", 0)?.json)
                if (failProfile) assertEquals(originalProfile, history.bindProfile(100).read())
            }
            val generation = OfflinePlaybackProgress.generation
            OfflinePlaybackProgress.save(context, 42, 1_000, generation)
            assertEquals(1_000L, OfflinePlaybackProgress.read(context, 42))
            download.apply {
                check(parentFile!!.mkdir())
                writeText("cached media")
            }
            if (failProfile) runBlocking { history.blockProfileDelete() }
            if (failPlayback) {
                database.openHelper.writableDatabase.execSQL(
                    "CREATE TRIGGER reject_reset BEFORE DELETE ON watch_history BEGIN SELECT RAISE(ABORT, 'history reset failed'); END",
                )
            }
            if (failSearch) {
                database.openHelper.writableDatabase.execSQL(
                    "CREATE TRIGGER reject_reset BEFORE DELETE ON search_history BEGIN SELECT RAISE(ABORT, 'search reset failed'); END",
                )
                files.resolve("hive/watchprogress.hive").apply {
                    check(parentFile!!.mkdir())
                    writeBytes(watchProgressFrame())
                }
            }
            accountsStore.rejectWrites = failAccounts
            settingsStore.rejectWrites = failSettings

            showAbout()
            val reset = hasText("重置所有设置")
            val fullReset = hasText("重置所有数据（含登录信息）")
            compose.onNode(hasScrollToIndexAction()).performScrollToNode(reset)
            compose.onNode(reset).performClick()
            compose.onNode(fullReset and isEnabled()).performClick()
            compose.waitUntil(10_000) {
                when (failure) {
                    Failure.ACCOUNTS -> accountsStore.rejected
                    Failure.SETTINGS -> settingsStore.rejected
                    Failure.SEARCH, Failure.PLAYBACK, Failure.PROFILE -> OfflinePlaybackProgress.generation != generation
                }
            }
            compose.onNode(reset).performClick()
            compose.waitUntil(10_000) {
                compose.onAllNodes(fullReset and isEnabled()).fetchSemanticsNodes(atLeastOneRootRequired = false).isNotEmpty()
            }

            runBlocking {
                withTimeout(10_000) {
                    accountsStore.data.first {
                        it.contains(accountsKey) == failAccounts
                    }
                    val savedSettings = settingsStore.data.first {
                        it.contains(settingsKey) == failSettings
                    }
                    val expectedBuvid = if (failSettings) "fixture-device" else null
                    assertEquals(expectedBuvid?.let(::JsonPrimitive), savedSettings[settingsKey]?.let {
                        Json.parseToJsonElement(it).jsonObject["buvid"]
                    })
                    assertEquals(expectedBuvid, settings.preferences.value.buvid)
                    sessions.accounts.first {
                        it.map { account -> account.id } == if (failAccounts) listOf("100") else emptyList()
                    }
                    while (OfflinePlaybackProgress.read(context, 42) != null) delay(10)
                    assertEquals(if (failSearch) listOf("old") else emptyList(), database.historyDao().listSearches().map { it.term })
                    assertEquals(!failSearch, database.legacyImportDao().completed("historyword"))
                    assertCleared(database)
                    assertNull(history.replaceArchiveSnapshot(pendingArchive) { db ->
                        db.localDataDao().saveDraft(ReplyDraft("100", 42, 0, "迟到归档", 2))
                    })
                    assertEquals(if (failPlayback) 1_000L else null, oldBinding.read("BV17x411w7KC", 42)?.positionMs)
                    if (failPlayback) database.openHelper.writableDatabase.execSQL("DROP TRIGGER reject_reset")
                    oldBinding.save("BV17x411w7KC", 42, 2_000, 20_000, "旧采样", "")
                    assertEquals(if (failPlayback) 2_000L else null, oldBinding.read("BV17x411w7KC", 42)?.positionMs)
                    assertCleared(database)
                    if (failProfile) {
                        assertEquals(cleanupError, sessions.profileCleanupError.value)
                        if (phase == "write") {
                            assertTrue(accountsStore.data.first().contains(profileDeletesKey))
                            assertNull(sessions.accountFor(AccountRole.MAIN))
                            assertNull(sessions.storageError.value)
                            assertEquals("cached media", download.readText())
                            return@withTimeout
                        }
                        val owner = restoreProfileOwner()
                        database.openHelper.writableDatabase.execSQL("DROP TRIGGER reject_profile")
                        owner.save(freshProfile)
                        assertEquals(freshProfile, owner.read())
                    }
                    if (failSearch) {
                        assertEquals(Unit, history.replaceArchiveSnapshot(history.acceptSearchOperation()) { db ->
                            db.localDataDao().saveDraft(ReplyDraft("guest", 42, 0, "新归档", 3))
                        })
                        assertEquals("新归档", history.draft(42)?.text)
                    }
                    val fresh = history.bindPlaybackProgress()
                    fresh.save("BV17x411w7KC", 42, 5_000, 20_000, "新采样", "")
                    assertEquals(5_000L, fresh.read("BV17x411w7KC", 42)?.positionMs)
                }
            }
            OfflinePlaybackProgress.save(context, 42, 3_000, generation)
            assertNull(OfflinePlaybackProgress.read(context, 42))
            if (failProfile && phase == null) {
                // Confirm the second reset after the cache has recovered and received new data.
                val beforeRetry = OfflinePlaybackProgress.generation
                compose.onNode(fullReset and isEnabled()).performClick()
                compose.waitUntil(10_000) { OfflinePlaybackProgress.generation != beforeRetry }
                compose.onNode(reset).performClick()
                compose.waitUntil(10_000) {
                    compose.onAllNodes(fullReset and isEnabled()).fetchSemanticsNodes(atLeastOneRootRequired = false).isNotEmpty()
                }
                runBlocking {
                    assertFalse(accountsStore.data.first().contains(accountsKey))
                    assertFalse(settingsStore.data.first().contains(settingsKey))
                    assertNull(settings.preferences.value.buvid)
                    assertTrue(sessions.accounts.value.isEmpty())
                    assertNull(sessions.storageError.value)
                    assertNull(sessions.profileCleanupError.value)
                    assertNull(database.localDataDao().cache("100", "userInfoCache:100", 0))
                    assertNull(database.historyDao().progress("100", "BV17x411w7KC", 42))
                }
            }
            if (phase == "write") {
                process.writeText(Process.myPid().toString())
                if (failProfile) reportProfileResetPhase("write")
                return
            }
            if (failSearch) {
                database.close()
                val reopened = PiliDatabase.create(app, "$name.db")
                try {
                    verifyReopened(reopened, LocalHistoryRepository(reopened, sessions, settings))
                } finally { reopened.close() }
            }
            assertEquals("cached media", download.readText())
        } finally {
            runBlocking { job.cancelAndJoin() }
            database.close()
            if (phase != "write") {
                app.deleteDatabase("$name.db")
                app.deleteSharedPreferences("playback-progress-$name")
                files.deleteRecursively()
            }
        }
    }

    private fun reportProfileResetPhase(phase: String) {
        InstrumentationRegistry.getInstrumentation().sendStatus(0, Bundle().apply {
            putString("profile_reset_phase", phase)
        })
    }

    private fun archivePicker(file: File) = object : ActivityResultRegistryOwner {
        override val activityResultRegistry = object : ActivityResultRegistry() {
            override fun <I, O> onLaunch(
                requestCode: Int, contract: ActivityResultContract<I, O>, input: I,
                options: ActivityOptionsCompat?,
            ) {
                val intent = contract.createIntent(InstrumentationRegistry.getInstrumentation().targetContext, input)
                assertEquals(Intent.ACTION_CREATE_DOCUMENT, intent.action)
                assertEquals("application/zip", intent.type)
                Handler(Looper.getMainLooper()).post {
                    dispatchResult(requestCode, Activity.RESULT_OK, Intent().setData(Uri.fromFile(file)))
                }
            }
        }
    }

    private class ResetStore(private val store: DataStore<Preferences>) : DataStore<Preferences> by store {
        @Volatile var rejectWrites = false
        @Volatile var rejected = false
            private set

        override suspend fun updateData(transform: suspend (Preferences) -> Preferences): Preferences {
            if (rejectWrites) {
                rejected = true
                throw IOException("Reset write failed")
            }
            return store.updateData(transform)
        }
    }
}
