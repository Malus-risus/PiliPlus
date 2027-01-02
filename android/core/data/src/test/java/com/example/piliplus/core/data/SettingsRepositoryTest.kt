package com.example.piliplus.core.data

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.job
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class SettingsRepositoryTest {
    @get:Rule val temporary = TemporaryFolder()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val store = openStore(scope)
    private val roleChanges = Mutex()
    private fun openStore(scope: CoroutineScope) = PreferenceDataStoreFactory.create(scope = scope) {
        temporary.root.resolve("settings.preferences_pb")
    }
    private val settings by lazy { SettingsRepository(store, scope) }

    @After fun closeStore() = runBlocking { scope.coroutineContext.job.cancelAndJoin() }

    @Test fun singleEditsPublishBeforeTheNextReadEvenWithoutACollector() = runBlocking {
        withTimeout(10_000) {
            // Keep DataStore running, but prevent the observer from publishing on behalf of the writer.
            val observer = SupervisorJob()
            observer.cancel()
            val repository = SettingsRepository(store, CoroutineScope(observer + Dispatchers.IO))
            repository.setBoolean("recordSearchHistory", false)
            assertEquals(false, repository.preferences.value.recordSearchHistory)
            repository.set("playSpeedDefault", JsonPrimitive(1.5), PreferenceBox.VIDEO)
            assertEquals(1.5f, repository.preferences.value.playbackSpeed, 0f)
            repository.reset("recordSearchHistory")
            assertTrue(repository.preferences.value.recordSearchHistory)
            assertEquals(1.5f, repository.preferences.value.playbackSpeed, 0f)
            repository.reset("playSpeedDefault", PreferenceBox.VIDEO)
            assertTrue(repository.preferences.value.video.isEmpty())
        }
    }

    @Test fun quickFavoriteCleanupOnlyRemovesTheOriginalOwnersUnchangedSetting() = runBlocking {
        withTimeout(10_000) {
            val key = "quickFavId"
            val generation = settings.settingsGeneration.value
            settings.set(key, JsonPrimitive(8))
            settings.clearQuickFavorite(8, generation) { false }
            assertEquals(8L, settings.preferences.value.long(key))
            settings.set(key, JsonPrimitive(9))
            settings.clearQuickFavorite(8, generation) { true }
            assertEquals(9L, settings.preferences.value.long(key))
            settings.importJson("""{"setting":{"quickFavId":8},"video":{}}""")
            settings.clearQuickFavorite(8, generation) { true }
            assertEquals(8L, settings.preferences.value.long(key))
            settings.clearQuickFavorite(8, settings.settingsGeneration.value) { true }
            assertNull(settings.preferences.value.value(key))
            val fresh = SettingsRepository(store, scope)
            fresh.ready.first { it }
            assertNull(fresh.preferences.value.value(key))
        }
    }

    @Test fun concurrentFirstReadsPersistOneDeviceBuvid() = runBlocking {
        withTimeout(10_000) {
            val start = CompletableDeferred<Unit>()
            val reads = listOf(settings, SettingsRepository(store, scope)).map { repository ->
                async(Dispatchers.Default, start = CoroutineStart.UNDISPATCHED) {
                    start.await()
                    repository.deviceBuvid()
                }
            }
            start.complete(Unit)
            val (first, second) = reads.awaitAll()
            assertEquals(first, second)
            assertTrue(first.matches(Regex("XY[0-9A-F]{35}")))
            val digest = first.takeLast(32)
            assertEquals("XY${digest[2]}${digest[12]}${digest[22]}$digest", first)

            scope.coroutineContext.job.cancelAndJoin()
            val reopenedScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
            try {
                val reloaded = SettingsRepository(openStore(reopenedScope), reopenedScope)
                reloaded.ready.first { it }
                assertEquals(first, reloaded.preferences.value.buvid)
                assertEquals(first, reloaded.deviceBuvid())
            } finally {
                reopenedScope.coroutineContext.job.cancelAndJoin()
            }
        }
    }

    @Test fun deviceBuvidPublishesBeforeReturningWithoutAnObserver() = runBlocking {
        withTimeout(10_000) {
            val observer = SupervisorJob(scope.coroutineContext.job)
            val repository = SettingsRepository(store, CoroutineScope(scope.coroutineContext + observer))
            repository.ready.first { it }
            observer.cancelAndJoin()

            val buvid = repository.deviceBuvid()
            assertEquals(buvid, repository.preferences.value.buvid)
            settings.set("buvid", JsonPrimitive("edited-by-another-repository"))
            assertEquals("edited-by-another-repository", repository.deviceBuvid())
        }
    }

    @Test fun deviceBuvidPreservesEmptyAndCustomValues() = runBlocking {
        withTimeout(10_000) {
            for (value in listOf("", "custom-device")) {
                settings.set("buvid", JsonPrimitive(value))
                assertEquals(value, settings.deviceBuvid())
                val reloaded = SettingsRepository(store, scope)
                reloaded.ready.first { it }
                assertEquals(value, reloaded.preferences.value.buvid)
            }
        }
    }

    @Test fun localRestorePreservesCacheAndIgnoresCacheInOldBackups() = runBlocking {
        withTimeout(10_000) {
            seedSettings()
            for (backup in listOf(
                """{"setting":{"themeMode":1,"unknown":42},"video":{"playSpeedDefault":1.5}}""",
                """{"setting":{"themeMode":1,"unknown":42,"blackMids":[7],"historyPause":false},"video":{"playSpeedDefault":1.5,"blackMids":[8]}}""",
            )) {
                settings.importJson(backup)
                val restored = settings.preferences.value
                assertEquals(ThemeMode.DARK, restored.themeMode)
                assertEquals(1.5f, restored.playbackSpeed, 0f)
                assertEquals(42, restored.int("unknown"))
                assertNull(restored.buvid)
                assertNull(restored.value("blackMids", PreferenceBox.VIDEO))
                assertStoredCache()
            }
        }
    }

    @Test fun restoreRetiresOnlyReplacedHiveBoxesAfterSuccessfulCommit() = runBlocking {
        withTimeout(10_000) {
            val imports = stringSetPreferencesKey("legacy_settings_imports")
            settings.prepareVideoDanmakuRulesImport(hasUnmarkedHive = true)
            val pending = setOf("localcache.danmakuFilterRules.pending")
            assertTrue(runCatching { settings.importJson("""{"setting":{},"video":[]}""") }.isFailure)
            assertEquals(pending, store.data.first()[imports])

            settings.importJson("""{"setting":{},"video":{}}""")
            assertEquals(pending + setOf("setting", "video"), store.data.first()[imports])
            settings.importLegacyPreferences(JsonObject(mapOf("themeMode" to JsonPrimitive(1))), PreferenceBox.SETTING)
            settings.importLegacyPreferences(JsonObject(mapOf("playSpeedDefault" to JsonPrimitive(2))), PreferenceBox.VIDEO)
            assertTrue(settings.preferences.value.setting.isEmpty())
            assertTrue(settings.preferences.value.video.isEmpty())
            settings.importLegacyLocalCache(JsonObject(mapOf("historyPause" to JsonPrimitive(true))))
            assertTrue(settings.preferences.value.bool("historyPause"))
            settings.importJson("""{"setting":{"themeMode":1},"video":{"playSpeedDefault":1.5}}""")
            assertEquals(1.5f, settings.preferences.value.playbackSpeed, 0f)
            assertTrue(settings.preferences.value.bool("historyPause"))
        }
    }

    @Test fun pendingPlayerEditsExpireOnlyAfterSuccessfulReplacement() = runBlocking {
        withTimeout(10_000) {
            val pending = mapOf("danmakuOpacity" to JsonPrimitive(0.3))
            val initial = settings.settingsGeneration.value
            assertTrue(runCatching { settings.importJson("{") }.isFailure)
            settings.setAll(pending, generation = initial)
            assertEquals(0.3, settings.preferences.value.double("danmakuOpacity", -1.0), 0.0)

            settings.importJson("""{"setting":{"danmakuOpacity":0.7},"video":{}}""")
            settings.setAll(pending, generation = initial)
            assertEquals(0.7, settings.preferences.value.double("danmakuOpacity", -1.0), 0.0)
            for (full in listOf(false, true)) {
                val generation = settings.settingsGeneration.value
                val dismiss = CompletableDeferred<Unit>()
                val queued = async(start = CoroutineStart.UNDISPATCHED) {
                    dismiss.await()
                    settings.setAll(pending, generation = generation)
                }
                if (full) settings.resetAll() else settings.resetSettings()
                dismiss.complete(Unit)
                queued.await()
                assertNull(settings.preferences.value.value("danmakuOpacity"))
                settings.setAll(pending)
                assertEquals(0.3, settings.preferences.value.double("danmakuOpacity", -1.0), 0.0)
            }
        }
    }

    @Test fun settingsResetPreservesCacheAndFullResetRemovesIt() = runBlocking {
        withTimeout(10_000) {
            seedSettings()
            val encryptedPassword = stringPreferencesKey("webdav_password_aes_v1")
            store.edit { it[encryptedPassword] = "unreadable" }

            settings.resetSettings()
            assertEquals(setOf("blackMids", "historyPause"), settings.preferences.value.setting.keys)
            assertTrue(settings.preferences.value.video.isEmpty())
            assertNull(store.data.first()[encryptedPassword])
            assertStoredCache()

            settings.resetAll()
            settings.preferences.first { it.setting.isEmpty() && it.video.isEmpty() }
            assertEquals(setOf("legacy_settings_imports"), store.data.first().asMap().keys.map { it.name }.toSet())
        }
    }

    @Test fun historicalCompletionRetiresEachSettingsSourceWithoutReplacingTheStoredValues() = runBlocking {
        withTimeout(10_000) {
            settings.set("themeMode", JsonPrimitive(1))
            settings.rememberLegacyImport("setting")
            settings.rememberLegacyImport("video")
            settings.rememberLegacyImport("localcache")
            scope.coroutineContext.job.cancelAndJoin()
            val reopened = CoroutineScope(SupervisorJob() + Dispatchers.IO)
            try {
                val repository = SettingsRepository(openStore(reopened), reopened)
                repository.ready.first { it }
                assertEquals(ThemeMode.DARK, repository.preferences.value.themeMode)
                repository.importLegacyPreferences(JsonObject(mapOf("extra" to JsonPrimitive(42))), PreferenceBox.SETTING)
                repository.importLegacyPreferences(JsonObject(mapOf("playSpeedDefault" to JsonPrimitive(2))), PreferenceBox.VIDEO)
                repository.importLegacyLocalCache(JsonObject(mapOf(
                    "historyPause" to JsonPrimitive(true), "buvid" to JsonPrimitive("retired"),
                )))
                assertEquals(setOf("themeMode"), repository.preferences.value.setting.keys)
                assertTrue(repository.preferences.value.video.isEmpty())
                assertTrue(repository.hasLegacyImport("localcache"))
                repository.importJson("""{"setting":{"buvid":"fresh"},"video":{"playSpeedDefault":1.5}}""")
                assertEquals("fresh", repository.deviceBuvid())
                assertEquals(1.5f, repository.preferences.value.playbackSpeed, 0f)
            } finally {
                reopened.coroutineContext.job.cancelAndJoin()
            }
        }
    }

    @Test fun videoRulesPreserveNativeDisabledValuesAndIgnoreOrdinarySettingsBackup() = runBlocking {
        withTimeout(10_000) {
            settings.rememberLegacyImport("localcache")
            settings.prepareVideoDanmakuRulesImport(hasUnmarkedHive = true)
            val native = listOf(DanmakuRule("cloud:7", DanmakuRuleType.WORD, "ABC", enabled = false, cloud = true))
            settings.importVideoDanmakuRules { canReadHive ->
                assertEquals(false, canReadHive)
                native
            }
            settings.importJson("""{"setting":{"danmakuFilterRules":["wrong"]},"video":{"danmakuFilterRules":[]}}""")
            settings.resetSettings()
            assertEquals(native, settings.videoDanmakuRules.value)
            assertEquals(false, settings.exportJson().contains("danmakuFilterRules"))

            val reopened = SettingsRepository(store, scope)
            reopened.ready.first { it }
            reopened.importVideoDanmakuRules { error("A committed rule import must not be replayed") }
            assertEquals(native, reopened.videoDanmakuRules.value)
            assertEquals(false, DanmakuRuleFilter(reopened.videoDanmakuRules.value).blocks("ABC"))
        }
    }

    @Test fun failedRuleSeedCanRetryAfterCacheImportAndStoreReopen() = runBlocking {
        withTimeout(10_000) {
            val rules = listOf(DanmakuRule("hive:word:0", DanmakuRuleType.WORD, "keep"))
            settings.prepareVideoDanmakuRulesImport(hasUnmarkedHive = true)
            val failure = runCatching {
                settings.importVideoDanmakuRules { canReadHive ->
                    assertTrue(canReadHive)
                    throw IOException("Temporarily unreadable rules")
                }
            }
            assertTrue(failure.exceptionOrNull() is IOException)
            assertTrue(settings.videoDanmakuRules.value.isEmpty())
            settings.importLegacyLocalCache(JsonObject(mapOf(
                "historyPause" to JsonPrimitive(true), "buvid" to JsonPrimitive("imported"),
            )))
            assertTrue(settings.hasLegacyImport("localcache"))
            scope.coroutineContext.job.cancelAndJoin()

            val reopened = CoroutineScope(SupervisorJob() + Dispatchers.IO)
            try {
                val repository = SettingsRepository(openStore(reopened), reopened)
                repository.ready.first { it }
                // The generic import also published its external completion marker.
                repository.prepareVideoDanmakuRulesImport(hasUnmarkedHive = false)
                repository.importVideoDanmakuRules { canReadHive -> assertTrue(canReadHive); rules }
                assertEquals("imported", repository.preferences.value.buvid)
                assertEquals(rules, repository.videoDanmakuRules.value)
                repository.importVideoDanmakuRules { error("A committed rule import must not be replayed") }
            } finally {
                reopened.coroutineContext.job.cancelAndJoin()
            }
        }
    }

    @Test fun ruleResetRejectsOldSessionEditsAndRetiresLegacySources() = runBlocking {
        withTimeout(10_000) {
            val old = LegacyHiveRuleFilter(listOf("ABC"), listOf("/^spam$/"), setOf("abc")).toDanmakuRules()
            settings.prepareVideoDanmakuRulesImport(hasUnmarkedHive = true)
            settings.importVideoDanmakuRules { canReadHive -> assertTrue(canReadHive); old }
            assertEquals(old, settings.videoDanmakuRules.value)
            val generation = settings.videoDanmakuRulesGeneration

            settings.resetAll()
            settings.replaceVideoDanmakuRules(generation, old)
            val reopened = SettingsRepository(store, scope)
            reopened.ready.first { it }
            reopened.importVideoDanmakuRules { error("Reset must prevent both old sources from replaying") }
            assertTrue(reopened.videoDanmakuRules.value.isEmpty())

            val fresh = DanmakuRule("fresh", DanmakuRuleType.USER, "abcd")
            reopened.replaceVideoDanmakuRules(reopened.videoDanmakuRulesGeneration, listOf(fresh))
            assertEquals(listOf(fresh), reopened.videoDanmakuRules.value)
        }
    }

    @Test fun resetRetiresAReservedHiveRuleImportEvenWhenTheOldFileRemains() = runBlocking {
        withTimeout(10_000) {
            settings.prepareVideoDanmakuRulesImport(hasUnmarkedHive = true)
            settings.resetAll()
            val reopened = SettingsRepository(store, scope)
            reopened.ready.first { it }
            reopened.prepareVideoDanmakuRulesImport(hasUnmarkedHive = true)
            reopened.importVideoDanmakuRules { error("Reset retired the pending rule import") }
            assertTrue(reopened.videoDanmakuRules.value.isEmpty())
        }
    }

    @Test fun explicitEmptyVideoRulesStayEmptyAfterReopening() = runBlocking {
        withTimeout(10_000) {
            settings.importVideoDanmakuRules { emptyList() }
            assertEquals("[]", store.data.first()[stringPreferencesKey("video_danmaku_rules")])
            val reopened = SettingsRepository(store, scope)
            reopened.ready.first { it }
            reopened.importVideoDanmakuRules { error("A valid empty snapshot is not a missing value") }
            assertTrue(reopened.videoDanmakuRules.value.isEmpty())
        }
    }

    @Test fun replacingCorruptVideoRulesPersistsAnAuthoritativeSnapshot() = runBlocking {
        withTimeout(10_000) {
            val key = stringPreferencesKey("video_danmaku_rules")
            val imports = stringSetPreferencesKey("legacy_settings_imports")
            settings.prepareVideoDanmakuRulesImport(hasUnmarkedHive = true)
            assertEquals(setOf("localcache.danmakuFilterRules.pending"), store.data.first()[imports])
            val rule = DanmakuRule("cloud:7", DanmakuRuleType.WORD, "keep", cloud = true)
            for (snapshot in listOf(listOf(rule), emptyList())) {
                store.edit { it[key] = "{" }
                settings.replaceVideoDanmakuRules(settings.videoDanmakuRulesGeneration, snapshot)
                assertEquals(snapshot, settings.videoDanmakuRules.value)
                assertEquals(Json.encodeToString(snapshot), store.data.first()[key])
            }

            scope.coroutineContext.job.cancelAndJoin()
            val reopened = CoroutineScope(SupervisorJob() + Dispatchers.IO)
            try {
                val reopenedStore = openStore(reopened)
                val repository = SettingsRepository(reopenedStore, reopened)
                repository.ready.first { it }
                assertEquals(setOf("localcache.danmakuFilterRules"), reopenedStore.data.first()[imports])
                repository.importVideoDanmakuRules { error("An authoritative empty snapshot must not seed from legacy") }
                assertTrue(repository.videoDanmakuRules.value.isEmpty())
            } finally {
                reopened.coroutineContext.job.cancelAndJoin()
            }
        }
    }

    @Test fun fullResetSupersedesCommittedAndPendingLegacySettingsWithoutBlockingNewData() = runBlocking {
        withTimeout(10_000) {
            val old = Json.parseToJsonElement("""{"blackMids":[42],"historyPause":true,"buvid":"old"}""").jsonObject
            val oldVideo = Json.parseToJsonElement("""{"playSpeedDefault":2.0}""").jsonObject
            settings.importLegacyLocalCache(old)
            assertEquals(setOf(42L), settings.preferences.value.blackMids)
            assertEquals("old", settings.preferences.value.buvid)

            settings.resetAll()
            val reloaded = SettingsRepository(store, scope)
            reloaded.ready.first { it }
            reloaded.importLegacyLocalCache(old)
            reloaded.importLegacyPreferences(oldVideo, PreferenceBox.VIDEO)
            assertTrue(reloaded.preferences.value.setting.isEmpty())
            assertTrue(reloaded.preferences.value.video.isEmpty())

            reloaded.blockUser(43)
            reloaded.importJson("""{"setting":{"themeMode":1},"video":{"playSpeedDefault":1.5}}""")
            reloaded.importLegacyLocalCache(old)
            val fresh = SettingsRepository(store, scope)
            fresh.ready.first { it }
            assertEquals(setOf(43L), fresh.preferences.value.blackMids)
            assertEquals(ThemeMode.DARK, fresh.preferences.value.themeMode)
            assertEquals(1.5f, fresh.preferences.value.playbackSpeed, 0f)
        }
    }

    @Test fun importRecoversUnreadableSettingsAndKeepsCacheInTheReadableBox() = runBlocking {
        withTimeout(10_000) {
            seedSettings()
            store.edit { it[stringPreferencesKey("video_json")] = "[]" }
            settings.importJson("""{"setting":{"themeMode":1},"video":{"playSpeedDefault":1.5}}""")
            assertEquals(1.5f, settings.preferences.value.playbackSpeed, 0f)
            assertNull(settings.storageError.value)
            assertStoredCache()
        }
    }

    @Test fun localExportExcludesCacheFromBothBoxesAndKeepsConnectionFields() = runBlocking {
        withTimeout(10_000) {
            seedSettings()
            store.edit { it[stringPreferencesKey("video_json")] = """{"playSpeedDefault":2.0,"historyPause":false}""" }
            settings.preferences.first { it.value("historyPause", PreferenceBox.VIDEO) == JsonPrimitive(false) }
            val snapshot = settings.preferences.value
            val exported = Json.parseToJsonElement(SettingsJsonCodec.encode(snapshot.copy(
                setting = JsonObject(snapshot.setting + ("webdavPassword" to JsonPrimitive("backup-password"))),
            ))).jsonObject
            val local = Json.parseToJsonElement(settings.exportJson()).jsonObject
            assertEquals(setOf("setting", "video"), local.keys)
            assertEquals(setOf("buvid", "webdavUsername"), local.getValue("setting").jsonObject.keys)
            assertEquals(setOf("playSpeedDefault"), local.getValue("video").jsonObject.keys)
            assertEquals(JsonPrimitive("backup-password"), exported.getValue("setting").jsonObject["webdavPassword"])
            assertStoredCache()
        }
    }

    @Test fun blockedUsersCanBeRestoredWithDamagedSettingsAndAnEmptyListIsExplicit() = runBlocking {
        withTimeout(10_000) {
            seedSettings()
            val settingKey = stringPreferencesKey("setting_json")
            store.edit { it[settingKey] = "[]" }

            val reloaded = SettingsRepository(store, scope)
            reloaded.ready.first { it }
            assertEquals(setOf(6_000_000_000L), reloaded.preferences.value.blackMids)
            assertNotNull(reloaded.storageError.value)
            reloaded.restoreBlockedUsers(JsonArray(listOf(JsonPrimitive(9_007_199_254_740_993L))))
            assertEquals(setOf(9_007_199_254_740_993L), reloaded.preferences.value.blackMids)
            assertEquals("[]", store.data.first()[settingKey])
            assertEquals(2f, reloaded.preferences.value.playbackSpeed, 0f)
            assertNotNull(reloaded.storageError.value)

            reloaded.restoreBlockedUsers(JsonArray(emptyList()))
            reloaded.importLegacyLocalCache(JsonObject(mapOf("blackMids" to JsonArray(listOf(JsonPrimitive(42))))))
            val fresh = SettingsRepository(store, scope)
            fresh.ready.first { it }
            assertTrue(fresh.preferences.value.blackMids.isEmpty())
            assertEquals(JsonArray(emptyList()), fresh.preferences.value.value("blackMids"))
            assertTrue(fresh.preferences.value.bool("historyPause"))
            fresh.importJson("""{"setting":{"themeMode":1},"video":{}}""")
            assertNull(fresh.storageError.value)
            assertTrue(fresh.preferences.value.bool("historyPause"))
        }
    }

    @Test fun blacklistChangesFilterImmediatelyAndOnlyMergeOnlineRowsOnClose() = runBlocking {
        withTimeout(10_000) {
            seedSettings()
            settings.blockUser(42)
            val owner = settings.blacklistGeneration.value
            settings.editBlockedUsers(owner, add = linkedSetOf(99L, 42L))
            settings.editBlockedUsers(owner, remove = 42)
            settings.setBoolean("recordSearchHistory", false)
            assertEquals(listOf(6_000_000_000L, 99L), settings.preferences.value.blackMids.toList())
            val before = SettingsRepository(store, scope)
            before.ready.first { it }
            assertEquals(setOf(6_000_000_000L, 42L), before.preferences.value.blackMids)
            fun filtered(repository: SettingsRepository): List<Long> {
                val filter = ReplyFilter(repository.preferences.value)
                return listOf(42L, 99L, 73L).filter { filter.blocked(JsonObject(mapOf("mid" to JsonPrimitive(it)))) }
            }
            assertEquals(listOf(42L), filtered(before))
            assertEquals(listOf(99L), filtered(settings))
            settings.finishBlacklist(owner, linkedSetOf(73L, 99L)) { true }
            val after = SettingsRepository(store, scope)
            after.ready.first { it }
            assertEquals(listOf(6_000_000_000L, 99L, 73L), after.preferences.value.blackMids.toList())
            assertEquals(listOf(99L, 73L), filtered(after))
            assertTrue(after.preferences.value.bool("historyPause"))
        }
    }

    private suspend fun SettingsRepository.deliverHistoryStatusAfter(
        value: Boolean, toggle: Boolean = false, action: suspend () -> Unit,
    ) = coroutineScope {
        val started = CompletableDeferred<Unit>()
        val response = CompletableDeferred<Boolean>()
        val pending = async {
            updateHistoryPause(toggle, { true }, roleChanges) {
                started.complete(Unit)
                response.await()
            }
        }
        started.await()
        action()
        response.complete(value)
        pending.await()
    }

    @Test fun lateHistoryStatusCannotUndoToggleAndSettingsResetKeepsTheCache() = runBlocking {
        withTimeout(10_000) {
            seedSettings()
            val old = settings.deliverHistoryStatusAfter(true) {
                assertEquals(false, settings.updateHistoryPause(toggle = true, isCurrent = { true }, roleChanges = roleChanges) { false })
            }
            assertNull(old)
            assertEquals(JsonPrimitive(false), settings.preferences.value.value("historyPause"))
            settings.resetSettings()
            settings.assertHistoryCache(false)
        }
    }

    @Test fun overlappingStatusCannotSupersedePauseOrResumeInEitherResponseOrder() = runBlocking {
        withTimeout(10_000) {
            seedSettings()
            for (target in listOf(false, true)) {
                val applied = settings.deliverHistoryStatusAfter(target, toggle = true) {
                    assertEquals(!target, settings.updateHistoryPause(false, { true }, roleChanges) { !target })
                }
                assertEquals(target, applied)
                assertEquals(JsonPrimitive(target), settings.preferences.value.value("historyPause"))

                val release = CompletableDeferred<Boolean>()
                val toggle = async(start = CoroutineStart.UNDISPATCHED) {
                    settings.updateHistoryPause(true, { true }, roleChanges) { release.await() }
                }
                val stale = settings.deliverHistoryStatusAfter(!target) {
                    release.complete(target)
                    assertEquals(target, toggle.await())
                }
                assertNull(stale)
                assertEquals(JsonPrimitive(target), settings.preferences.value.value("historyPause"))
            }
            settings.assertHistoryCache(true)
        }
    }

    @Test fun failedToggleDoesNotRetireAnOverlappingStatusOrBlockTheNextToggle() = runBlocking {
        withTimeout(10_000) {
            seedSettings()
            val status = settings.deliverHistoryStatusAfter(false) {
                val failure = runCatching { settings.updateHistoryPause(true, { true }, roleChanges) { throw IOException() } }
                assertTrue(failure.exceptionOrNull() is IOException)
            }
            assertEquals(false, status)
            assertEquals(true, settings.updateHistoryPause(true, { true }, roleChanges) { true })
            settings.assertHistoryCache(true)
        }
    }

    @Test fun lateHistoryStatusCannotRestoreTheCacheAfterFullReset() = runBlocking {
        withTimeout(10_000) {
            seedSettings()
            assertNull(settings.deliverHistoryStatusAfter(true, toggle = true) {
                assertNull(settings.deliverHistoryStatusAfter(true) { settings.resetAll() })
            })
            settings.assertHistoryCache(null)
        }
    }

    @Test fun failedFullResetKeepsPendingHistoryStatusValid() = runBlocking {
        withTimeout(10_000) {
            seedSettings()
            var failReset = true
            val repository = SettingsRepository(object : DataStore<Preferences> by store {
                override suspend fun updateData(transform: suspend (Preferences) -> Preferences) = store.updateData {
                    val next = transform(it)
                    if (failReset) throw IOException("Reset failed before commit")
                    next
                }
            }, scope)
            repository.ready.first { it }
            val result = repository.deliverHistoryStatusAfter(false) {
                assertTrue(runCatching { repository.resetAll() }.exceptionOrNull() is IOException)
                failReset = false
            }
            assertEquals(false, result)
            repository.assertHistoryCache(false)
        }
    }

    @Test fun historyPauseRejectsOwnerChangeBeforeTheDataStoreTransform() = runBlocking {
        withTimeout(10_000) {
            seedSettings()
            var current = true
            val repository = SettingsRepository(object : DataStore<Preferences> by store {
                override suspend fun updateData(transform: suspend (Preferences) -> Preferences) = store.updateData {
                    current = false
                    transform(it)
                }
            }, scope)
            repository.ready.first { it }
            assertNull(repository.updateHistoryPause(false, { current }, roleChanges) { false })
            assertEquals(false, current)
            repository.assertHistoryCache(true)
        }
    }

    @Test fun retirementBeforeCommitKeepsMissingPauseAndExplicitlyEmptyBlacklist() = runBlocking {
        withTimeout(10_000) {
            settings.restoreBlockedUsers(JsonArray(emptyList()))
            val roles = Mutex()
            var current = true
            val pending = roles.withLock {
                async(start = CoroutineStart.UNDISPATCHED) {
                    settings.updateHistoryPause(true, { current }, roles) { true }
                }.also {
                    assertTrue(it.isActive)
                    current = false
                }
            }
            assertNull(pending.await())
            val reader = SettingsRepository(store, scope)
            reader.ready.first { it }
            assertNull(reader.preferences.value.value("historyPause"))
            assertEquals(JsonArray(emptyList()), reader.preferences.value.value("blackMids"))
        }
    }

    @Test fun acceptedResumeFinishesBeforeRoleRetirementEvenIfTheCallerLeaves() = runBlocking {
        withTimeout(10_000) {
            seedSettings()
            val transformed = CompletableDeferred<Unit>()
            val finish = CompletableDeferred<Unit>()
            val repository = SettingsRepository(object : DataStore<Preferences> by store {
                override suspend fun updateData(transform: suspend (Preferences) -> Preferences) = store.updateData {
                    val next = transform(it)
                    transformed.complete(Unit)
                    finish.await()
                    next
                }
            }, scope)
            repository.ready.first { it }
            val roles = Mutex()
            var current = true
            val pending = async { repository.updateHistoryPause(true, { current }, roles) { false } }
            transformed.await()
            val retire = async(start = CoroutineStart.UNDISPATCHED) {
                roles.withLock {
                    current = false
                    assertEquals(JsonPrimitive(false), repository.preferences.value.value("historyPause"))
                }
            }
            try {
                assertTrue(retire.isActive)
                assertTrue(current)
                assertTrue(repository.preferences.value.bool("historyPause"))
                pending.cancel()
            } finally { finish.complete(Unit) }
            pending.join()
            retire.await()
            repository.assertHistoryCache(false)
        }
    }

    @Test fun failedResumeWriteReleasesRoleChangesAndKeepsThePreviousSnapshot() = runBlocking {
        withTimeout(10_000) {
            seedSettings()
            val roles = Mutex()
            val repository = SettingsRepository(object : DataStore<Preferences> by store {
                override suspend fun updateData(transform: suspend (Preferences) -> Preferences): Preferences = store.updateData {
                    transform(it)
                    throw IOException("commit failed")
                }
            }, scope)
            repository.ready.first { it }
            val result = runCatching { repository.updateHistoryPause(false, { true }, roles) { false } }
            assertTrue(result.exceptionOrNull() is IOException)
            roles.withLock { repository.assertHistoryCache(true) }
        }
    }

    private suspend fun SettingsRepository.assertHistoryCache(paused: Boolean?) {
        fun checkCache(prefs: AppPreferences) {
            assertEquals(paused?.let { JsonPrimitive(it) }, prefs.value("historyPause"))
            if (paused == null) assertNull(prefs.value("blackMids"))
            else assertEquals(setOf(6_000_000_000L), prefs.blackMids)
        }
        checkCache(preferences.value)
        scope.coroutineContext.job.cancelAndJoin()
        val reopened = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val fresh = SettingsRepository(openStore(reopened), reopened)
            fresh.ready.first { it }
            assertNull(fresh.storageError.value)
            checkCache(fresh.preferences.value)
        } finally {
            reopened.coroutineContext.job.cancelAndJoin()
        }
    }

    @Test fun mainChangeWhileWaitingForStorageDropsOnlyTheOnlineChange() = runBlocking {
        withTimeout(10_000) {
            settings.blockUser(42)
            for (exit in listOf(false, true)) {
                val entered = CompletableDeferred<Unit>()
                val resume = CompletableDeferred<Unit>()
                val delayed = object : DataStore<Preferences> by store {
                    override suspend fun updateData(transform: suspend (Preferences) -> Preferences): Preferences {
                        entered.complete(Unit)
                        resume.await()
                        return store.updateData(transform)
                    }
                }
                val page = SettingsRepository(delayed, scope)
                page.ready.first { it }
                val owner = page.blacklistGeneration.value
                page.editBlockedUsers(owner, add = setOf(99L))
                val write = async {
                    if (exit) page.finishBlacklist(owner, setOf(73L)) { !resume.isCompleted }
                    else page.setUserBlocked(42, false, owner) { !resume.isCompleted }
                }
                entered.await()
                resume.complete(Unit)
                write.await()
                assertEquals(setOf(42L, 99L), page.preferences.value.blackMids)
                val reopened = SettingsRepository(store, scope)
                reopened.ready.first { it }
                assertEquals(if (exit) setOf(42L, 99L) else setOf(42L), reopened.preferences.value.blackMids)
            }
        }
    }

    @Test fun lateBlacklistExitCannotUndoArchiveReplacementOrFullReset() = runBlocking {
        withTimeout(10_000) {
            seedSettings()
            val first = settings.blacklistGeneration.value
            settings.editBlockedUsers(first, add = setOf(42L))
            settings.restoreBlockedUsers(JsonArray(listOf(JsonPrimitive(99))))
            settings.setUserBlocked(99L, false, first) { true }
            settings.finishBlacklist(first, setOf(73L)) { true }
            assertEquals(setOf(99L), settings.preferences.value.blackMids)
            val previous = settings.blacklistGeneration.value
            settings.restoreBlockedUsers(JsonArray(listOf(JsonPrimitive(99))))
            val second = settings.blacklistGeneration.value
            assertTrue(second > previous)
            settings.finishBlacklist(previous, setOf(42L)) { true }
            assertEquals(setOf(99L), settings.preferences.value.blackMids)
            settings.editBlockedUsers(second, remove = 99)
            settings.resetAll()
            settings.editBlockedUsers(second, add = setOf(88L))
            settings.setUserBlocked(42L, true, second) { true }
            settings.finishBlacklist(second, setOf(73L)) { true }
            val fresh = SettingsRepository(store, scope)
            fresh.ready.first { it }
            assertNull(fresh.preferences.value.value("blackMids"))
        }
    }

    @Test fun multipleBlockActionsMergeWithPersistedBlacklist() = runBlocking {
        withTimeout(10_000) {
            seedSettings()
            listOf(42L, 43L).map { mid -> async { settings.blockUser(mid) } }.awaitAll()
            val fresh = SettingsRepository(store, scope)
            fresh.ready.first { it }
            assertEquals(setOf(6_000_000_000L, 42L, 43L), fresh.preferences.value.blackMids)
            assertTrue(fresh.preferences.value.bool("historyPause"))
        }
    }

    @Test fun webDavUploadOmitsCacheAndRestoreKeepsTheLocalValues() = runBlocking {
        MockWebServer().use { server ->
            server.start()
            withTimeout(10_000) {
                seedSettings()
                val uri = server.url("/dav/").toString()
                settings.setAll(mapOf("webdavUri" to JsonPrimitive(uri)))
                server.enqueue(response(207, """
                    <d:multistatus xmlns:d="DAV:"><d:response><d:href>/dav/</d:href><d:propstat>
                    <d:status>HTTP/1.1 200 OK</d:status><d:prop><d:resourcetype><d:collection/>
                    </d:resourcetype></d:prop></d:propstat></d:response></d:multistatus>
                """.trimIndent()))
                server.enqueue(response(201))
                server.enqueue(response(204))
                server.enqueue(response(204))
                server.enqueue(response(200, """
                    {"setting":{"themeMode":1,"blackMids":[9],"historyPause":false},"video":{}}
                """.trimIndent()))

                val webDav = WebDavRepository(settings)
                webDav.backup()
                repeat(3) { checkNotNull(server.takeRequest(5, TimeUnit.SECONDS)) }
                val put = checkNotNull(server.takeRequest(5, TimeUnit.SECONDS))
                assertEquals("PUT /dav/PiliPlus/piliplus_settings_phone.json HTTP/1.1", put.requestLine)
                val payload = Json.parseToJsonElement(put.body!!.utf8()).jsonObject
                assertEquals(setOf("buvid", "webdavUri", "webdavUsername"), payload.getValue("setting").jsonObject.keys)
                assertEquals(setOf("playSpeedDefault"), payload.getValue("video").jsonObject.keys)

                webDav.restore()
                settings.importLegacyPreferences(JsonObject(mapOf("playSpeedDefault" to JsonPrimitive(2))), PreferenceBox.VIDEO)
                settings.importLegacyPreferences(JsonObject(mapOf("webdavUri" to JsonPrimitive(uri))), PreferenceBox.SETTING)
                assertEquals(ThemeMode.DARK, settings.preferences.value.themeMode)
                assertEquals(WebDavConfig(), webDav.currentConfiguration)
                assertTrue(settings.preferences.value.video.isEmpty())
                assertStoredCache()
            }
        }
    }

    @Test fun webDavRestoreRepairsUnreadableVideoUsingTheStoredSettingsConnection() = runBlocking {
        MockWebServer().use { server ->
            server.start()
            withTimeout(10_000) {
                seedSettings()
                val uri = server.url("/dav/").toString()
                settings.set("webdavUri", JsonPrimitive(uri))
                val videoKey = stringPreferencesKey("video_json")
                store.edit { it[videoKey] = "[]" }

                // Cold load must expose the connection without treating the video box as readable.
                val reloaded = SettingsRepository(store, scope)
                reloaded.ready.first { it }
                val webDav = WebDavRepository(reloaded)
                assertEquals(uri, webDav.currentConfiguration.uri)
                assertNotNull(reloaded.storageError.value)
                reloaded.setAll(mapOf("themeMode" to JsonPrimitive(1)))
                assertEquals(ThemeMode.DARK, reloaded.preferences.value.themeMode)
                assertEquals("[]", store.data.first()[videoKey])
                assertNotNull(reloaded.storageError.value)
                val backupFailure = try { webDav.backup(); null }
                catch (error: IllegalStateException) { error }
                assertNotNull("A backup cannot export an unreadable video box", backupFailure)
                assertEquals(0, server.requestCount)

                server.enqueue(response(207, """
                    <d:multistatus xmlns:d="DAV:"><d:response><d:href>/dav/</d:href><d:propstat>
                    <d:status>HTTP/1.1 200 OK</d:status><d:prop><d:resourcetype><d:collection/>
                    </d:resourcetype></d:prop></d:propstat></d:response></d:multistatus>
                """.trimIndent()))
                server.enqueue(response(201))
                server.enqueue(response(200, """{"setting":{},"video":{"playSpeedDefault":1.25}}"""))

                webDav.restore()

                assertEquals(1.25f, reloaded.preferences.value.playbackSpeed, 0f)
                assertEquals(JsonPrimitive(1.25), Json.parseToJsonElement(
                    checkNotNull(store.data.first()[videoKey]),
                ).jsonObject["playSpeedDefault"])
                assertNull(reloaded.storageError.value)
                assertEquals(setOf(6_000_000_000L), reloaded.preferences.value.blackMids)
            }
        }
    }

    @Test fun webDavRestoreDoesNotConnectWithUnreadableCredentials() = runBlocking {
        MockWebServer().use { server ->
            server.start()
            withTimeout(10_000) {
                val uri = server.url("/dav/").toString()
                val passwordKey = stringPreferencesKey("webdav_password_aes_v1")
                store.edit {
                    it[stringPreferencesKey("setting_json")] = JsonObject(mapOf(
                        "webdavUri" to JsonPrimitive(uri),
                        "webdavUsername" to JsonPrimitive("local"),
                    )).toString()
                    it[passwordKey] = "unreadable"
                }
                val failure = try { WebDavRepository(settings).restore(); null }
                catch (error: WebDavRepository.Failure) { error }
                assertNotNull(failure)
                assertNotNull(settings.webDavCredentialError.value)
                assertEquals(0, server.requestCount)
                assertEquals("unreadable", store.data.first()[passwordKey])
            }
        }
    }

    private suspend fun seedSettings() {
        store.edit {
            it[stringPreferencesKey("setting_json")] =
                """{"blackMids":[6000000000],"historyPause":true,"buvid":"device","webdavUsername":"local"}"""
            it[stringPreferencesKey("video_json")] = """{"playSpeedDefault":2.0}"""
        }
        settings.ready.first { it }
    }

    private suspend fun assertStoredCache() {
        val persisted = store.data.first()
        val normal = Json.parseToJsonElement(checkNotNull(persisted[stringPreferencesKey("setting_json")])).jsonObject
        assertNull(normal["blackMids"])
        assertNull(normal["historyPause"])
        val cache = Json.parseToJsonElement(checkNotNull(persisted[stringPreferencesKey("local_cache_json")])).jsonObject
        val saved = AppPreferences(setting = cache)
        assertEquals(setOf(6_000_000_000L), saved.blackMids)
        assertTrue(saved.bool("historyPause"))
        assertEquals(saved.blackMids, settings.preferences.value.blackMids)
        assertTrue(settings.preferences.value.bool("historyPause"))
    }

    private fun response(code: Int, body: String = "") = MockResponse.Builder().code(code).body(body).build()
}
