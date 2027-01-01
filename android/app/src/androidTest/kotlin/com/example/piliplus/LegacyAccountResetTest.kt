package com.example.piliplus

import android.content.Context
import android.content.ContextWrapper
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.piliplus.core.data.AccountRole
import com.example.piliplus.core.data.LegacyHiveMigrationCoordinator
import com.example.piliplus.core.data.LocalCacheEntry
import com.example.piliplus.core.data.LocalHistoryRepository
import com.example.piliplus.core.data.PiliDatabase
import com.example.piliplus.core.data.SessionRepository
import com.example.piliplus.core.data.SettingsRepository
import com.example.piliplus.core.network.AppSigner
import com.example.piliplus.core.network.BiliApiClient
import com.example.piliplus.core.network.BiliRepository
import com.example.piliplus.feature.account.AccountDialogAction
import com.example.piliplus.feature.account.AccountViewModel
import com.example.piliplus.feature.browse.BiliBrowseDataSource
import com.example.piliplus.feature.browse.BrowseRequest
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.zip.CRC32
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import okhttp3.Cookie
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

internal suspend fun LocalHistoryRepository.blockProfileDelete() {
    withArchiveTransaction(acceptOperation()) {
        it.openHelper.writableDatabase.execSQL(
            """CREATE TRIGGER reject_profile BEFORE DELETE ON local_cache
               WHEN OLD.accountId = '100' AND OLD.`key` = 'userInfoCache:100'
               BEGIN SELECT RAISE(ABORT, 'profile delete blocked'); END""",
        )
    }
}

@RunWith(AndroidJUnit4::class)
class LegacyAccountResetTest {
    @Test fun removedMainProfileCannotReappearAfterImportingTheSameId() = runBlocking {
        withFixture { fixture ->
            val original = """{"mid":100,"name":"旧资料","face":""}"""
            val second = """{"mid":200,"name":"保留","face":""}"""
            val fresh = """{"mid":100,"name":"新资料","face":""}"""
            fixture.openStores { sessions, history, _ ->
                sessions.importAccounts(backup(100, "old", 0))
                history.bindProfile(100).save(original)
                sessions.importAccounts(backup(200, "second", 0))
                assertNull(history.bindProfile(100).read())
                history.bindProfile(200).save(second)
                history.clearCache()
                assertEquals(second, history.bindProfile(200).read())
            }
            fixture.openStores { sessions, history, _ ->
                sessions.select("100")
                val pending = history.bindProfile(100)
                assertEquals(original, pending.read())
                sessions.removeAccounts(setOf("100"))
                sessions.importAccounts(backup(100, "again", 0))
                pending.save(original)
                assertNull(pending.read())
                assertNull(history.bindProfile(100).read())
                history.bindProfile(100).save(fresh)
                pending.save(original)
                assertEquals(fresh, history.bindProfile(100).read())
            }
            fixture.openStores { sessions, history, _ ->
                assertEquals(fresh, history.bindProfile(100).read())
                sessions.removeBoundAccounts(listOf(sessions.sessionFor(AccountRole.MAIN)), AccountRole.MAIN)
                sessions.importAccounts(backup(100, "after-expiry", 0))
                assertNull(history.bindProfile(100).read())
                sessions.select("200")
                assertEquals(second, history.bindProfile(200).read())
                sessions.select(null)
                sessions.select("200")
                assertNull(history.bindProfile(200).read())
            }
        }
    }

    @Test fun failedProfileDeleteCannotReviveARemovedAccountsCache() = runBlocking {
        failedProfileDelete(removeAccount = true)
    }

    @Test fun failedProfileDeleteCannotReviveALoggedOutMainsCache() = runBlocking {
        failedProfileDelete(removeAccount = false)
    }

    private suspend fun failedProfileDelete(removeAccount: Boolean) = withFixture { fixture ->
        val original = """{"mid":100,"name":"旧资料","face":""}"""
        val other = """{"mid":200,"name":"保留","face":""}"""
        val fresh = """{"mid":100,"name":"新资料","face":""}"""
        suspend fun LocalHistoryRepository.storedProfile() = withArchiveTransaction(acceptOperation()) {
            it.localDataDao().cache("100", "userInfoCache:100", System.currentTimeMillis())?.json
        }
        var warning: String? = null
        fixture.openStores { sessions, history, _ ->
            sessions.importAccounts(backup(200, "other", 0))
            history.bindProfile(200).save(other)
            sessions.importAccounts(backup(100, "old", 0))
            history.bindProfile(100).save(original)
            history.blockProfileDelete()
            val result = runCatching {
                if (removeAccount) sessions.removeAccounts(setOf("100")) else sessions.select(null)
            }
            warning = sessions.profileCleanupError.value ?: result.exceptionOrNull()?.message
            assertNull(sessions.accountFor(AccountRole.MAIN))
            assertEquals(original, history.storedProfile())
        }
        fixture.openStores { sessions, history, store ->
            assertNull(sessions.accountFor(AccountRole.MAIN))
            assertEquals(!removeAccount, sessions.accounts.value.any { it.id == "100" })
            assertEquals(original, history.storedProfile())
            sessions.select("200")
            assertEquals(other, history.bindProfile(200).read())
            sessions.importAccounts(backup(100, "again", 0))
            val owner = history.bindProfile(100)
            assertTrue(owner.isCurrent())
            assertNull("A committed logout exposed a retired profile", owner.read())
            assertEquals("账号资料缓存清理失败", warning)
            assertEquals(warning, sessions.profileCleanupError.value)
            assertNull(sessions.storageError.value)
            assertFalse(history.canArchiveCacheEntry("100", "userInfoCache:100"))
            assertTrue(history.canArchiveCacheEntry("200", "userInfoCache:200"))
            assertTrue(history.canArchiveCacheEntry("100", "other"))
            owner.save("blocked")
            assertEquals(original, history.storedProfile())
            history.withArchiveTransaction(history.acceptOperation()) {
                it.openHelper.writableDatabase.execSQL("DROP TRIGGER reject_profile")
            }
            // The DELETE now succeeds, but the durable acknowledgement fails.
            store.failNextWrite = true
            owner.save("unacknowledged")
            assertNull(history.storedProfile())
            assertEquals(warning, sessions.profileCleanupError.value)
            if (removeAccount) {
                owner.save(fresh)
            } else {
                assertEquals(Unit, history.replaceArchiveSnapshot(history.acceptOperation()) {
                    it.localDataDao().saveCache(LocalCacheEntry("100", "userInfoCache:100", fresh, Long.MAX_VALUE))
                })
                owner.save("before-restore")
            }
            assertEquals(fresh, history.bindProfile(100).read())
            assertTrue(history.canArchiveCacheEntry("100", "userInfoCache:100"))
            assertNull(sessions.profileCleanupError.value)
            assertNull(sessions.storageError.value)
        }
        fixture.openStores { sessions, history, _ ->
            assertNull(sessions.profileCleanupError.value)
            assertNull(sessions.storageError.value)
            assertEquals(fresh, history.bindProfile(100).read())
            sessions.select("200")
            assertEquals(other, history.bindProfile(200).read())
        }
    }

    @Test fun resetRecoversRetiredProfilesAcrossReopenWithAndWithoutAnEarlierLogout() = runBlocking {
        for (priorLogout in listOf(false, true)) withFixture { fixture ->
            fixture.openStores { sessions, history, _ ->
                sessions.importAccounts(backup(100, "initial", 0))
                history.bindProfile(100).save("old")
                history.blockProfileDelete()
                if (priorLogout) sessions.removeAccounts(setOf("100"))
                sessions.importAccounts(backup(200, "other", 0))
                history.bindProfile(200).save("other")
                sessions.resetAccounts()
                assertTrue(sessions.accounts.value.isEmpty())
                assertEquals("账号资料缓存清理失败", sessions.profileCleanupError.value)
            }
            fixture.openStores { sessions, history, _ ->
                assertTrue(sessions.accounts.value.isEmpty())
                assertEquals("账号资料缓存清理失败", sessions.profileCleanupError.value)
                sessions.importAccounts(backup(200, "new-other", 0))
                assertNull(history.bindProfile(200).read())
                history.bindProfile(200).save("fresh-other")
                sessions.importAccounts(backup(100, "new", 0))
                assertNull(history.bindProfile(100).read())
                history.withArchiveTransaction(history.acceptOperation()) {
                    assertEquals("old", it.localDataDao().cache("100", "userInfoCache:100", 0)?.json)
                    it.openHelper.writableDatabase.execSQL("DROP TRIGGER reject_profile")
                }
            }
            fixture.openStores { sessions, history, _ ->
                assertNull(sessions.profileCleanupError.value)
                assertNull(sessions.storageError.value)
                val owner = history.bindProfile(100)
                assertTrue(owner.isCurrent())
                assertNull(owner.read())
                assertTrue(history.canArchiveCacheEntry("100", "userInfoCache:100"))
                sessions.select("200")
                assertEquals("fresh-other", history.bindProfile(200).read())
            }
        }
    }

    @Test fun failedAccountResetRetainsCredentialsAndDoesNotRetireAnActiveProfile() = runBlocking {
        withFixture { fixture ->
            fixture.openStores { sessions, history, store ->
                sessions.importAccounts(backup(100, "initial", 0))
                history.bindProfile(100).save("active")
                store.failNextWrite = true
                assertTrue(runCatching { sessions.resetAccounts() }.exceptionOrNull() is IOException)
                assertEquals("active", history.bindProfile(100).read())
            }
            fixture.openStores { sessions, history, _ ->
                assertEquals("100", sessions.accountFor(AccountRole.MAIN)?.id)
                assertEquals("active", history.bindProfile(100).read())
                assertNull(sessions.profileCleanupError.value)
                assertNull(sessions.storageError.value)
            }
        }
    }

    @Test fun unreadableCleanupRecordPreservesBothAccountsAcrossImportLoginAndReopen() = runBlocking {
        withFixture { fixture ->
            val cleanup = stringPreferencesKey("encrypted_profile_deletes_v1")
            val damaged = "unreadable"
            suspend fun LocalHistoryRepository.raw(id: String, key: String) = withArchiveTransaction(acceptOperation()) {
                it.localDataDao().cache(id, key, 0)?.json
            }
            fixture.openStores { sessions, history, store ->
                sessions.importAccounts(backup(100, "a", 0))
                history.bindProfile(100).save("old-a")
                sessions.importAccounts(backup(200, "b", 0))
                history.bindProfile(200).save("old-b")
                history.withArchiveTransaction(history.acceptOperation()) {
                    it.localDataDao().saveCache(LocalCacheEntry("100", "independent", "keep", Long.MAX_VALUE))
                }
                history.blockProfileDelete()
                store.edit { it[cleanup] = damaged }
            }
            fixture.openStores { sessions, history, store ->
                assertEquals(setOf("100", "200"), sessions.accounts.value.map { it.id }.toSet())
                assertEquals("SESSDATA=b", sessions.sessionFor(AccountRole.MAIN).cookieHeader(URL))
                assertNull(sessions.storageError.value)
                assertEquals("账号资料缓存清理失败", sessions.profileCleanupError.value)
                assertEquals("old-a", history.raw("100", "userInfoCache:100"))
                assertEquals("old-b", history.raw("200", "userInfoCache:200"))
                assertNull(history.bindProfile(200).read())
                sessions.importAccounts(backup(100, "imported-a", 0))
                val owner = history.bindProfile(100)
                assertTrue(owner.isCurrent())
                assertNull(owner.read())
                owner.save("must-stay-blocked")
                assertEquals("old-a", history.raw("100", "userInfoCache:100"))
                assertFalse(history.canArchiveCacheEntry("100", "userInfoCache:100"))
                assertFalse(history.canArchiveCacheEntry("200", "userInfoCache:200"))
                assertTrue(history.canArchiveCacheEntry("100", "independent"))
                assertEquals("keep", history.raw("100", "independent"))
                val login = sessions.newLoginSession().apply { importCookieHeader("SESSDATA=logged-in-b") }
                sessions.completeLogin(login, buildJsonObject { put("mid", 200) })
                assertEquals("SESSDATA=imported-a", sessions.sessionForAccount("100").cookieHeader(URL))
                assertEquals("SESSDATA=logged-in-b", sessions.sessionFor(AccountRole.MAIN).cookieHeader(URL))
                assertEquals(damaged, store.data.first()[cleanup])
            }
            fixture.openStores { sessions, history, store ->
                assertEquals(setOf("100", "200"), sessions.accounts.value.map { it.id }.toSet())
                assertEquals("SESSDATA=imported-a", sessions.sessionForAccount("100").cookieHeader(URL))
                assertEquals("SESSDATA=logged-in-b", sessions.sessionFor(AccountRole.MAIN).cookieHeader(URL))
                assertEquals("账号资料缓存清理失败", sessions.profileCleanupError.value)
                assertNull(history.bindProfile(200).read())
                history.withArchiveTransaction(history.acceptOperation()) {
                    it.openHelper.writableDatabase.execSQL("DROP TRIGGER reject_profile")
                }
                val owner = history.bindProfile(200)
                store.failNextWrite = true
                owner.save("unacknowledged")
                assertEquals(damaged, store.data.first()[cleanup])
                assertNull(history.raw("100", "userInfoCache:100"))
                assertNull(history.raw("200", "userInfoCache:200"))
                assertEquals("keep", history.raw("100", "independent"))
                owner.save("fresh-b")
                assertNull(store.data.first()[cleanup])
                assertNull(sessions.profileCleanupError.value)
                assertEquals("fresh-b", owner.read())
            }
            fixture.openStores { sessions, history, _ ->
                assertNull(sessions.storageError.value)
                assertNull(sessions.profileCleanupError.value)
                assertEquals(setOf("100", "200"), sessions.accounts.value.map { it.id }.toSet())
                assertEquals("fresh-b", history.bindProfile(200).read())
                assertEquals("keep", history.raw("100", "independent"))
            }
        }
    }

    @Test fun failedCredentialDeletionRetainsTheStoredProfileAndResetRejectsLateWrites() = runBlocking {
        withFixture { fixture ->
            val original = """{"mid":100,"name":"旧资料","face":""}"""
            fixture.openStores { sessions, history, store ->
                sessions.importAccounts(backup(100, "old", 0))
                history.bindProfile(100).save(original)
                store.failNextWrite = true
                assertTrue(runCatching { sessions.removeAccounts(setOf("100")) }.isFailure)
            }
            fixture.openStores { sessions, history, _ ->
                val pending = history.bindProfile(100)
                assertEquals(original, pending.read())
                assertTrue(history.canArchiveCacheEntry("100", "userInfoCache:100"))
                history.clearLocalData(fixture.context)
                pending.save(original)
                assertNull(history.bindProfile(100).read())
                history.bindProfile(100).save(original)
                assertEquals(original, history.bindProfile(100).read())
            }
        }
    }

    @Test fun oldCompletionMarkersSurviveRetryAndLossOfTheExternalFiles() = runBlocking {
        withFixture { fixture ->
            val preferenceMarkers = listOf("setting", "video", "localcache").map { box ->
                File(fixture.marker.parentFile, "legacy-hive-v1.$box").apply { check(createNewFile()) }
            }
            check(fixture.marker.createNewFile())
            fixture.open { sessions, migrator, store ->
                sessions.importAccounts(backup(100, "native", 0))
                store.failNextWrite = true
                assertEquals("account", migrator.migrate().single().box)
                assertTrue(fixture.marker.isFile)
                assertEquals("SESSDATA=native", sessions.cookieHeader(URL))
                assertEquals(listOf("100"), sessions.accounts.value.map { it.id })
            }
            fixture.open { sessions, migrator, _ ->
                assertTrue(migrator.migrate().isEmpty())
                assertEquals("SESSDATA=native", sessions.cookieHeader(URL))
                sessions.removeAccounts(setOf("100"))
                assertTrue(fixture.marker.delete())
                preferenceMarkers.forEach { marker ->
                    assertTrue(marker.delete())
                    val box = marker.name.substringAfterLast('.')
                    // Retired files must be skipped even when their contents later become unreadable.
                    File(fixture.source.parentFile, "$box.hive").writeBytes(byteArrayOf(1, 2, 3))
                }
            }
            fixture.open { sessions, migrator, _ ->
                assertTrue(fixture.source.isFile)
                assertTrue(migrator.migrate().isEmpty())
                assertTrue(sessions.accounts.value.isEmpty())
                assertEquals("fixture-device", fixture.settings.deviceBuvid())
                sessions.importAccounts(backup(100, "fresh", 0))
                assertEquals("SESSDATA=fresh", sessions.cookieHeader(URL))
            }
        }
    }

    @Test fun recommendationAndLiveRequestsBindTheSelectedDeviceAndCredentialsTogether() = runBlocking {
        withFixture { fixture ->
            fixture.open { sessions, _, _ ->
                sessions.importAccounts("""{
                    "100":{"cookies":{"DedeUserID":"100","SESSDATA":"main"},"buvid":"main-id","type":[0]},
                    "200":{"cookies":{"DedeUserID":"200","SESSDATA":"recommend","buvid":"web","buvid3":"other"},
                        "accessKey":"recommend-key","buvid":"","type":[2]}
                }""".trimIndent())
                val requests = mutableListOf<Request>()
                val client = OkHttpClient.Builder().addInterceptor { chain ->
                    val request = chain.request()
                    requests.add(request)
                    Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                        .body("""{"code":0,"data":{"items":[],"card_list":[],"list":[]}}""".toResponseBody()).build()
                }.build()
                val source = BiliBrowseDataSource(BiliRepository(BiliApiClient(sessions, client)))
                suspend fun request(route: String, area: Boolean = false): Request {
                    val filters = if (area) mapOf("area_id" to "86") else emptyMap()
                    source.load(BrowseRequest(route, emptyMap(), filters, 1, emptyMap(), 100L))
                    return requests.single().also { requests.clear() }
                }
                val first = request("home")
                assertEquals("", first.header("buvid"))
                assertEquals("200", first.header("x-bili-mid"))
                assertEquals("recommend-key", first.url.queryParameter("access_key"))
                assertNull(first.header("Cookie"))
                sessions.setAccountBuvid(sessions.deviceIds(), 200L, "edited")
                val live = request("liveHome")
                assertEquals("edited", live.header("buvid"))
                assertEquals("200", live.header("x-bili-mid"))
                assertEquals("1", live.url.queryParameter("relation_page"))
                assertTrue(live.header("Cookie").orEmpty().contains("buvid=web"))
                sessions.selectTemporarily("100", AccountRole.RECOMMEND)
                val second = request("liveHome", area = true)
                assertEquals("/xlive/app-interface/v2/second/getList", second.url.encodedPath)
                assertEquals("main-id", second.header("buvid"))
                assertEquals("100", second.header("x-bili-mid"))
                sessions.selectTemporarily(null, AccountRole.RECOMMEND)
                val guest = request("home")
                assertEquals("fixture-device", guest.header("buvid"))
                assertNull(guest.header("x-bili-mid"))
                assertNull(guest.url.queryParameter("access_key"))
                fixture.settings.set("buvid", JsonPrimitive("new-guest"))
                assertEquals("new-guest", request("liveHome").header("buvid"))
                assertEquals("main-id", sessions.buvidFor(URL))
            }
            fixture.open { sessions, _, _ ->
                assertEquals("edited", sessions.sessionFor(AccountRole.RECOMMEND).buvidFor(URL))
                assertEquals("main-id", sessions.sessionFor(AccountRole.MAIN).buvidFor(URL))
            }
        }
    }

    @Test fun resetOrdersAnImportAwaitingTheDeviceIdBeforeNewCredentials() = runBlocking {
        withFixture { fixture ->
            val entered = CompletableDeferred<Unit>()
            val release = CompletableDeferred<Unit>()
            fixture.open(deviceBuvid = {
                entered.complete(Unit)
                release.await()
                "account-id"
            }) { sessions, _, _ ->
                withTimeout(30_000) {
                    val pending = async(start = CoroutineStart.UNDISPATCHED) {
                        sessions.importAccounts(backup(100, "before", 0))
                    }
                    try {
                        entered.await()
                        val reset = async(start = CoroutineStart.UNDISPATCHED) { sessions.resetAccounts() }
                        assertFalse(reset.isCompleted)
                        release.complete(Unit)
                        pending.await()
                        reset.await()
                    } finally {
                        release.complete(Unit)
                    }
                }
                assertTrue(sessions.accounts.value.isEmpty())
                sessions.importAccounts(backup(100, "after", 0))
                val malformed = runCatching {
                    sessions.importAccounts("""{"100":{"cookies":{"SESSDATA":"bad"},"buvid":123,"type":[0]}}""")
                }
                assertTrue(malformed.exceptionOrNull() is IllegalArgumentException)
            }
            fixture.open { sessions, _, _ ->
                assertEquals("SESSDATA=after", sessions.cookieHeader(URL))
                assertEquals("account-id", sessions.buvidFor(URL))
            }
        }
    }

    @Test fun accountExpirySurvivesReopenAndReimportWithoutCarryingOverToNewCredentials() = runBlocking {
        withFixture { fixture ->
            val expiry = JsonPrimitive(4_102_444_800L)
            fun checkExpiry(sessions: SessionRepository) {
                val exported = Json.parseToJsonElement(sessions.exportAccounts()).jsonObject
                assertEquals(expiry, exported.getValue("100").jsonObject["expires_in"])
                assertFalse("expires_in" in exported.getValue("200").jsonObject)
                sessions.assertImportedAccounts("main", "video")
            }
            fixture.open { sessions, _, _ ->
                sessions.importAccounts("""{
                    "100":{"cookies":{"SESSDATA":"main"},"type":[0],"expires_in":$expiry},
                    "200":{"cookies":{"SESSDATA":"video"},"type":[3],"expires_in":null}
                }""")
                checkExpiry(sessions)
            }
            fixture.open { sessions, _, _ ->
                checkExpiry(sessions)
                val text = sessions.exportAccounts()
                sessions.resetAccounts()
                sessions.importAccounts(text)
                checkExpiry(sessions)
                sessions.importAccounts(backup(100, "fresh", 0))
            }
            fixture.open { sessions, _, _ ->
                sessions.assertImportedAccounts("fresh", "video")
                assertFalse("expires_in" in sessions.exportAccounts())
            }
        }
    }

    @Test fun startupStoresAbsoluteExpiryAndOnlyCommitsConfirmedRefreshBelowFiveDays() = runBlocking {
        withFixture { fixture ->
            val now = 1_700_000_000L
            val fiveDays = 5 * 86_400
            fixture.open { sessions, _, _ ->
                sessions.importAccounts(startupAccounts)
                sessions.checkStartupRefresh(now, infoSeconds = fiveDays)
                sessions.assertStartupVideo("video", now + fiveDays)
            }
            fixture.open { sessions, _, _ ->
                sessions.assertStartupVideo("video", now + fiveDays)
                sessions.checkStartupRefresh(now + 1) { false }
                sessions.assertStartupVideo("video", now + fiveDays)
            }
            fixture.open { sessions, _, _ ->
                sessions.assertStartupVideo("video", now + fiveDays)
                sessions.checkStartupRefresh(now + 1) { true }
                sessions.assertStartupVideo("renewed", now + 1 + 864_000)
            }
            fixture.open { sessions, _, _ -> sessions.assertStartupVideo("renewed", now + 1 + 864_000) }
        }
    }

    @Test fun startupCanRenewAnExpiredAccountWithoutExposingItToOrdinaryRequests() = runBlocking {
        withFixture { fixture ->
            fixture.open { sessions, _, _ ->
                sessions.importAccounts(startupAccounts)
                sessions.sessionFor(AccountRole.VIDEO).onAuthenticationExpired()
                withTimeout(10_000) {
                    sessions.accounts.first { accounts -> accounts.any { it.mid == 200L && it.needsLogin } }
                }
                assertNull(sessions.sessionFor(AccountRole.VIDEO).accessKey)
                val main = sessions.accountFor(AccountRole.MAIN)
                val cookies = sessions.webViewCookies()
                sessions.checkStartupRefresh(1_700_000_000L, infoSeconds = 60) { true }
                assertEquals(main, sessions.accountFor(AccountRole.MAIN))
                assertTrue(cookies == sessions.webViewCookies())
                assertFalse(requireNotNull(sessions.accountFor(AccountRole.VIDEO)).needsLogin)
                sessions.assertStartupVideo("renewed", 1_700_864_000L)
            }
        }
    }

    @Test fun historyStatusAndPauseSurviveRefreshOfTheSameRoleWithoutReposting() = runBlocking {
        for (role in listOf(AccountRole.MAIN, AccountRole.HEARTBEAT)) withFixture { fixture ->
            fixture.openStores { sessions, history, _ ->
                sessions.importAccounts(startupAccounts)
                sessions.select("200", role)
                val owner = requireNotNull(sessions.accountFor(role))
                val get = CompletableDeferred<Unit>()
                val post = CompletableDeferred<Unit>()
                val releaseGet = CountDownLatch(1)
                val releasePost = CountDownLatch(1)
                val calls = AtomicInteger()
                val client = OkHttpClient.Builder().addInterceptor { chain ->
                    val request = chain.request()
                    calls.incrementAndGet()
                    if (request.method == "GET") {
                        get.complete(Unit)
                        check(releaseGet.await(20, TimeUnit.SECONDS))
                    } else {
                        post.complete(Unit)
                        check(releasePost.await(20, TimeUnit.SECONDS))
                    }
                    Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                        .body("""{"code":0,"data":false}""".toResponseBody()).build()
                }.build()
                val api = BiliApiClient(session = sessions, client = client)
                try {
                    withTimeout(15_000) {
                        val status = async { history.syncHistoryPause(api) }
                        get.await()
                        val pause = async { history.syncHistoryPause(api, true) }
                        post.await()
                        sessions.checkStartupRefresh(1_700_000_000L, infoSeconds = 60) { true }
                        val renewed = requireNotNull(sessions.accountFor(role))
                        assertEquals(owner.roleKey, renewed.roleKey)
                        assertEquals(owner.credentialRevision + 1, renewed.credentialRevision)
                        releaseGet.countDown()
                        assertEquals(false, status.await())
                        assertEquals(JsonPrimitive(false), fixture.settings.preferences.value.value("historyPause"))
                        releasePost.countDown()
                        assertEquals(true, pause.await())
                        assertEquals(JsonPrimitive(true), fixture.settings.preferences.value.value("historyPause"))
                        assertEquals(2, calls.get())
                    }
                } finally {
                    releaseGet.countDown()
                    releasePost.countDown()
                }
            }
        }
    }

    @Test fun localLogoutSkipsReplacementQueuedFirstAtRoleLock() = checkLocalLogout(LogoutOrder.ROLE_LOCK)

    @Test fun localLogoutSkipsReplacementQueuedFirstAtStore() = checkLocalLogout(LogoutOrder.STORE)

    @Test fun localLogoutInvalidatesBeforeCommitAndAllowsLaterLogin() = checkLocalLogout(LogoutOrder.LOGOUT_FIRST)

    private enum class LogoutOrder { ROLE_LOCK, STORE, LOGOUT_FIRST }

    private fun SessionRepository.replacementLogin() = newLoginSession().apply { importCookieHeader("SESSDATA=renewed") }

    private fun checkLocalLogout(order: LogoutOrder) = runBlocking {
        for (login in listOf(false, true)) withFixture { fixture ->
            val original = """{"mid":100,"name":"原资料","face":""}"""
            val fresh = """{"mid":100,"name":"新资料","face":""}"""
            val logoutFirst = order == LogoutOrder.LOGOUT_FIRST
            suspend fun verify(sessions: SessionRepository, history: LocalHistoryRepository) {
                assertEquals(listOf("100"), sessions.accounts.value.map { it.id })
                assertEquals("100", sessions.currentAccount.value?.id)
                for (role in AccountRole.entries) {
                    val assigned = role == AccountRole.MAIN || (logoutFirst && login)
                    assertEquals(if (assigned) "100" else null, sessions.accountFor(role)?.id)
                }
                assertNull(history.withArchiveTransaction(history.acceptOperation()) {
                    it.localDataDao().cache("200", "userInfoCache:200", System.currentTimeMillis())
                })
            }
            val roleLock = order == LogoutOrder.ROLE_LOCK
            val commits = if (roleLock) Dispatchers.IO.limitedParallelism(1) else Dispatchers.Unconfined
            fixture.openStores(deviceBuvid = { "fixture-device" }, commits = commits) { sessions, history, store ->
                sessions.importAccounts(startupAccounts)
                sessions.select("200")
                history.bindProfile(200).save("""{"mid":200,"name":"移除","face":""}""")
                assertTrue(history.bindProfile(200).read() != null)
                sessions.select("100")
                val old = history.bindProfile(100)
                old.save(original)
                val main = sessions.sessionForAccount("100")
                val client = OkHttpClient.Builder().addInterceptor { chain ->
                    Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                        .body("""{"code":0,"data":false}""".toResponseBody()).build()
                }.build()
                val api = BiliApiClient(session = sessions, client = client)
                val model = AccountViewModel(sessions, BiliRepository(api))
                withContext(Dispatchers.Main) {
                    model.openAction(AccountDialogAction.LOGOUT)
                    model.toggleLogoutAccount("100")
                    model.toggleLogoutAccount("200")
                    model.confirmLogoutSelection()
                }
                val before = model.actions.value.logoutTargets
                val videoRevision = requireNotNull(sessions.accountFor(AccountRole.VIDEO)).credentialRevision
                sessions.checkStartupRefresh(1_700_000_000L, infoSeconds = 60) { true }
                assertEquals(videoRevision + 1, sessions.accountFor(AccountRole.VIDEO)?.credentialRevision)
                assertEquals(before.getValue("200"), sessions.accountFor(AccountRole.VIDEO)?.sessionKey)
                suspend fun replace() {
                    if (login) sessions.completeLogin(sessions.replacementLogin(), buildJsonObject { put("mid", 100) })
                    else sessions.importAccounts(backup(100, "renewed", 0))
                }
                val pauseGate = if (roleLock) fixture.settingsStore.pauseNextWrite() else null
                val gate = store.pauseNextWrite(afterCommit = roleLock)
                val notices = mutableListOf<String>()
                withTimeout(15_000) {
                    try {
                        val pause = if (roleLock) async { history.syncHistoryPause(api) } else null
                        pauseGate?.entered?.await()
                        val writer = if (order == LogoutOrder.STORE) async { sessions.select("100", AccountRole.HEARTBEAT) } else null
                        if (writer != null) gate.entered.await()
                        val first = if (logoutFirst) null else async(Dispatchers.Unconfined) { replace() }
                        if (roleLock) {
                            gate.entered.await()
                            gate.release.complete(Unit)
                            // Drain the writer's turn so it has queued at changeRoles before logout.
                            withContext(commits) { assertFalse(requireNotNull(first).isCompleted) }
                        }
                        val logout = withContext(Dispatchers.Main) {
                            requireNotNull(model.logoutSelected(remote = false, onNotice = { notices.add(it) }))
                        }
                        if (logoutFirst) gate.entered.await()
                        assertFalse(logout.isCompleted)
                        assertEquals(roleLock, sessions.isCurrent(main, AccountRole.MAIN))
                        if (!roleLock) assertTrue(sessions.roleAccounts.value.values.all { it == null })
                        val replacement = first ?: async(start = CoroutineStart.UNDISPATCHED) { replace() }
                        gate.release.complete(Unit)
                        pauseGate?.release?.complete(Unit)
                        pause?.let { assertEquals(false, it.await()) }
                        writer?.await()
                        replacement.await()
                        logout.join()
                    } finally {
                        gate.release.complete(Unit)
                        pauseGate?.release?.complete(Unit)
                    }
                }
                assertNull(model.actions.value.action)
                assertFalse(sessions.isCurrent(main, AccountRole.MAIN))
                assertTrue(before.getValue("100") != sessions.currentAccount.value?.sessionKey)
                verify(sessions, history)
                assertEquals(if (logoutFirst) null else original, history.bindProfile(100).read())
                history.bindProfile(100).save(fresh)
                old.save(original)
                assertEquals(fresh, history.bindProfile(100).read())
                val expectedNotice = if (logoutFirst) null else "所选账号已被移除，请重新选择"
                assertEquals(expectedNotice, model.actions.value.error)
                assertEquals(listOfNotNull(expectedNotice), notices)
            }
            fixture.openStores { sessions, history, _ ->
                verify(sessions, history)
                assertEquals(fresh, history.bindProfile(100).read())
            }
        }
    }

    @Test fun remoteLogoutRetriesOnlyTheRenewedAccountAfterPartialRemoval() = runBlocking {
        withFixture { fixture ->
            fixture.openStores { sessions, _, _ ->
                sessions.importAccounts(startupAccounts)
                val started = CompletableDeferred<Unit>()
                val release = CountDownLatch(1)
                val calls = AtomicInteger()
                val client = OkHttpClient.Builder().addInterceptor { chain ->
                    if (calls.incrementAndGet() == 2) started.complete(Unit)
                    check(release.await(20, TimeUnit.SECONDS))
                    Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                        .body("""{"code":0,"data":{}}""".toResponseBody()).build()
                }.build()
                val model = AccountViewModel(sessions, BiliRepository(BiliApiClient(session = sessions, client = client)))
                val notices = mutableListOf<String>()
                val logout = withContext(Dispatchers.Main) {
                    model.openAction(AccountDialogAction.LOGOUT)
                    model.toggleLogoutAccount("100")
                    model.toggleLogoutAccount("200")
                    model.confirmLogoutSelection()
                    requireNotNull(model.logoutSelected(remote = true, onNotice = { notices.add(it) }))
                }
                try {
                    withTimeout(10_000) { started.await() }
                    sessions.checkStartupRefresh(1_700_000_000L, infoSeconds = 60) { true }
                } finally {
                    release.countDown()
                }
                withTimeout(10_000) { logout.join() }
                assertEquals(listOf("200"), sessions.accounts.value.map { it.id })
                assertTrue(model.actions.value.logoutSelection.isEmpty())
                assertEquals(listOf("账号 200 退出登录失败"), notices)
                assertFalse(model.actions.value.logoutConfirmation)
                assertFalse(model.actions.value.loading)
                assertEquals(2, calls.get())
                val retry = withContext(Dispatchers.Main) {
                    model.openAction(AccountDialogAction.LOGOUT)
                    model.toggleLogoutAccount("200")
                    model.confirmLogoutSelection()
                    requireNotNull(model.logoutSelected(remote = true))
                }
                withTimeout(10_000) { retry.join() }
                assertEquals(3, calls.get())
                assertTrue(sessions.accounts.value.isEmpty())
                assertNull(model.actions.value.action)
            }
            fixture.openStores { sessions, _, _ -> assertTrue(sessions.accounts.value.isEmpty()) }
        }
    }

    @Test fun lateProfileFailureCannotRemoveTheRefreshedMainOrItsCache() = runBlocking {
        withFixture { fixture ->
            val profile = """{"mid":200,"name":"保留","face":""}"""
            fixture.openStores { sessions, history, _ ->
                sessions.importAccounts(startupAccounts)
                sessions.select("200")
                val pending = history.bindProfile(200)
                val main = requireNotNull(sessions.accountFor(AccountRole.MAIN))
                val page = sessions.requestsWhileRole(AccountRole.MAIN, main.roleKey)
                val cookies = sessions.webViewCookies()
                pending.save(profile)
                assertEquals(profile, pending.read())
                sessions.checkStartupRefresh(1_700_000_000L, infoSeconds = 60) { true }
                val renewed = requireNotNull(sessions.accountFor(AccountRole.MAIN))
                assertEquals(main.roleKey, renewed.roleKey)
                assertEquals(main.credentialRevision + 1, renewed.credentialRevision)
                assertTrue(cookies != sessions.webViewCookies())
                assertTrue(page.accessKey != null && page.accessKey == sessions.sessionFor(AccountRole.MAIN).accessKey)
                assertFalse(pending.isCurrent())
                pending.session.onAuthenticationExpired()
                sessions.removeBoundAccounts(listOf(pending.session), AccountRole.MAIN)
                pending.save("{}")
                assertEquals(profile, history.bindProfile(200).read())
            }
            fixture.openStores { sessions, history, _ ->
                val current = history.bindProfile(200)
                assertEquals(profile, current.read())
                sessions.removeBoundAccounts(listOf(current.session), AccountRole.MAIN)
                assertFalse(current.isCurrent())
                assertTrue(sessions.accounts.value.none { it.mid == 200L })
                sessions.importAccounts(backup(200, "fresh", 0))
                assertNull(history.bindProfile(200).read())
            }
        }
    }

    @Test fun pendingStartupConfirmationCannotOverwriteSameUidRestoredAfterReset() = runBlocking {
        withFixture { fixture ->
            fixture.open { sessions, _, _ ->
                sessions.importAccounts(startupAccounts)
                val now = 1_700_000_000L
                val confirming = CompletableDeferred<Unit>()
                val release = CountDownLatch(1)
                withTimeout(15_000) {
                    val pending = async(Dispatchers.IO) {
                        sessions.checkStartupRefresh(now, infoSeconds = 60) {
                            confirming.complete(Unit)
                            release.await(20, TimeUnit.SECONDS)
                        }
                    }
                    try {
                        confirming.await()
                        sessions.assertStartupVideo("video", now + 60)
                        sessions.resetAccounts()
                        sessions.importAccounts(startupAccounts)
                        assertFalse(pending.isCompleted)
                    } finally {
                        release.countDown()
                    }
                    pending.await()
                }
                sessions.assertStartupVideo("video", null)
            }
            fixture.open { sessions, _, _ -> sessions.assertStartupVideo("video", null) }
        }
    }

    private fun SessionRepository.assertStartupVideo(marker: String, expiry: Long?) {
        val video = Json.parseToJsonElement(exportAccounts()).jsonObject.getValue("200").jsonObject
        assertTrue(video["expires_in"] == expiry?.let { JsonPrimitive(it) })
        assertTrue(video["accessKey"] == JsonPrimitive("$marker-key"))
        assertTrue(video["refresh"] == JsonPrimitive("$marker-refresh"))
        assertTrue(video.getValue("cookies").jsonObject["SESSDATA"] == JsonPrimitive(marker))
        assertTrue(sessionFor(AccountRole.MAIN).accessKey == "main-key")
    }

    private suspend fun SessionRepository.checkStartupRefresh(
        now: Long,
        infoSeconds: Int? = null,
        confirm: (() -> Boolean)? = null,
    ) {
        val paths = buildList {
            if (infoSeconds != null) add("/info")
            if (confirm != null) addAll(listOf("/refresh_token", "/confirm/refresh"))
        }
        val calls = AtomicInteger()
        val invalid = AtomicBoolean()
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            val url = request.url
            val path = paths.getOrNull(calls.getAndIncrement())
            val info = path == "/info"
            val unsigned = url.queryParameterNames.filterNot { it in setOf("appkey", "ts", "sign") }
                .associateWith(url::queryParameter)
            if (AppSigner.sign(unsigned, now) != url.queryParameterNames.associateWith(url::queryParameter) ||
                (!info && request.body?.contentLength() != 0L)) invalid.set(true)
            val confirming = path == "/confirm/refresh"
            if (path == null || !url.encodedPath.endsWith(path) ||
                request.method != (if (info) "GET" else "POST") ||
                url.queryParameter("access_key") != "video-key" ||
                url.queryParameter("refresh_token") != (if (info) null else "video-refresh") ||
                url.queryParameter("mid") != (if (confirming) "200" else null) ||
                url.queryParameter("session") != (if (confirming) "renewed" else null)
            ) {
                invalid.set(true)
                throw IOException("Unexpected startup refresh request")
            }
            val body = when (path) {
                "/info" -> """{"code":0,"data":{"expires_in":$infoSeconds}}"""
                "/refresh_token" -> """{"code":0,"data":{"status":0,
                    "cookie_info":{"cookies":[{"name":"SESSDATA","value":"renewed"},{"name":"DedeUserID","value":"200"}]},
                    "token_info":{"mid":200,"access_token":"renewed-key","refresh_token":"renewed-refresh","expires_in":864000}}}"""
                else -> if (confirm!!()) """{"code":0}""" else """{"code":-1,"message":"rejected"}"""
            }
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                .body(body.toResponseBody()).build()
        }.build()
        refreshStoredAccounts(client) { now }
        assertFalse("Unexpected startup refresh method, path or parameters", invalid.get())
        assertEquals(paths.size, calls.get())
    }

    @Test fun invalidAccountBatchAndConflictingLoginKeepTheOldIdentityAcrossReopen() = runBlocking {
        withFixture { fixture ->
            fixture.open { sessions, _, _ ->
                sessions.importAccounts(backup(100, "original", 0))
                val original = sessions.sessionFor(AccountRole.MAIN)
                val first = """"200":{"cookies":{"SESSDATA":"video"},"type":[3]}"""
                for (invalid in listOf(
                    """"100":{"cookies":{"DedeUserID":"200","SESSDATA":"bad"}}""",
                    """"100":{"cookies":{"DedeUserID":"bad","SESSDATA":"bad"}}""",
                    """"100":{"cookies":{"SESSDATA":null}}""",
                    """"100":{"cookies":{"SESSDATA":""}}""",
                    """"100":{"cookies":{"SESSDATA":"bad","DedeUserID":"200","DedeUserID":"100"}}""",
                    """"100":{"cookies":{"SESSDATA":"bad"},"expires_in":"42"}""",
                    """"100":{"cookies":{"SESSDATA":"bad"},"expires_in":1.5}""",
                    """"100":{"cookies":{"SESSDATA":"bad"},"type":[9]}""",
                    """"0200":{"cookies":{"SESSDATA":"bad"}}""",
                    first,
                )) {
                    val result = runCatching { sessions.importAccounts("{$first,$invalid}") }
                    assertTrue(result.exceptionOrNull() is IllegalArgumentException)
                    assertTrue(sessions.isCurrent(original, AccountRole.MAIN))
                    sessions.assertImportedAccounts("original")
                }
                val pending = sessions.newLoginSession().apply { importCookieHeader("SESSDATA=other; DedeUserID=200") }
                val login = runCatching { sessions.completeLogin(pending, buildJsonObject { put("mid", 100) }) }
                assertTrue(login.exceptionOrNull() is IllegalArgumentException)
                assertTrue(sessions.isCurrent(original, AccountRole.MAIN))
            }
            fixture.open { sessions, _, _ -> sessions.assertImportedAccounts("original") }
        }
    }

    @Test fun roleSessionKeysChangeOnlyForReplacedCredentials() = runBlocking {
        withFixture { fixture ->
            fixture.open { sessions, _, _ ->
                val main = backup(100, "original", 0)
                sessions.importAccounts(main)
                val first = checkNotNull(sessions.accountFor(AccountRole.MAIN))
                val bound = sessions.sessionFor(AccountRole.MAIN)
                sessions.importAccounts(backup(200, "watch", 1))
                val watch = checkNotNull(sessions.accountFor(AccountRole.HEARTBEAT))
                assertEquals(first, sessions.accountFor(AccountRole.MAIN))
                sessions.importAccounts(main)
                val renewed = checkNotNull(sessions.accountFor(AccountRole.MAIN))
                assertTrue(first.sessionKey != renewed.sessionKey)
                assertTrue(first.roleKey != renewed.roleKey)
                assertEquals(first, renewed.copy(sessionKey = first.sessionKey, roleKey = first.roleKey))
                assertEquals(watch, sessions.accountFor(AccountRole.HEARTBEAT))
                assertFalse(sessions.isCurrent(bound, AccountRole.MAIN))
                assertEquals(renewed.copy(roleKey = renewed.sessionKey), sessions.currentAccount.value)
            }
        }
    }

    @Test fun returningToTheSameMainCannotReviveAnOldProfileWrite() = runBlocking {
        withFixture { fixture ->
            fixture.openStores { sessions, history, _ ->
                sessions.importAccounts(backup(100, "main", 0))
                sessions.importAccounts(backup(200, "watch", 1))
                val original = checkNotNull(sessions.accountFor(AccountRole.MAIN))
                val watch = sessions.accountFor(AccountRole.HEARTBEAT)
                val pending = history.bindProfile(100)
                pending.save("original")
                sessions.selectTemporarily("200", AccountRole.MAIN)
                assertFalse(pending.isCurrent())
                assertTrue(history.bindProfile(200).isCurrent())
                sessions.selectTemporarily("100", AccountRole.MAIN)
                val returned = checkNotNull(sessions.accountFor(AccountRole.MAIN))
                assertEquals(original.sessionKey, returned.sessionKey)
                assertTrue(original.roleKey != returned.roleKey)
                assertEquals(watch, sessions.accountFor(AccountRole.HEARTBEAT))
                assertFalse(pending.isCurrent())
                pending.save("late")
                val fresh = history.bindProfile(100)
                assertEquals("original", fresh.read())
                sessions.select("100")
                assertTrue(fresh.isCurrent())
                fresh.save("current")
                assertEquals("current", history.bindProfile(100).read())
            }
        }
    }

    @Test fun accountDeviceFollowsTheBoundCredentialsAcrossAnEditAndReopen() = runBlocking {
        withFixture { fixture ->
            fixture.open { sessions, _, _ ->
                sessions.importAccounts(backup(100, "original", 0))
                val original = sessions.sessionFor(AccountRole.MAIN)
                assertEquals("fixture-device", original.buvidFor(URL))
                sessions.setAccountBuvid(sessions.deviceIds(), 100L, "account-device")
                assertEquals("fixture-device", original.buvidFor(URL))
                assertEquals("account-device", sessions.requestsForAccount("100").buvidFor(URL))
                assertNull(sessions.buvidFor("https://example.invalid/"))
                assertNull(sessions.buvidFor("http://api.bilibili.com/"))
                assertEquals(mapOf(100L to "account-device"), sessions.deviceIds().accounts)
            }
            fixture.open(deviceBuvid = { throw IOException("Settings unavailable") }) { sessions, _, _ ->
                val old = sessions.sessionFor(AccountRole.MAIN)
                assertEquals("account-device", old.buvidFor(URL))
                sessions.importAccounts(backup(100, "restored", 0))
                assertNull(old.buvidFor(URL))
                assertNull(sessions.buvidFor(URL))
                assertEquals("SESSDATA=restored", sessions.cookieHeader(URL))
            }
        }
    }

    @Test fun importKeepsNativeCredentialsAndAnonymousRolesAndCannotReplayDeletedAccounts() = runBlocking {
        withFixture { fixture ->
            fixture.open { sessions, migrator, _ ->
                sessions.importAccounts(backup(100, "native", 3))
                val native = sessions.sessionForAccount("100")
                assertTrue(migrator.migrate().isEmpty())
                assertEquals(listOf("100", "200"), sessions.accounts.value.map { it.id })
                assertTrue(sessions.isCurrent(native, AccountRole.VIDEO))
                assertEquals("SESSDATA=native", sessions.sessionForAccount("100").cookieHeader(URL))
                assertNull(sessions.currentAccount.value)
                assertNull(sessions.accountFor(AccountRole.MAIN))
                assertTrue(sessions.accounts.value.single { it.id == "200" }.roles.isEmpty())
                sessions.removeAccounts(setOf("200"))
                assertTrue(fixture.marker.delete())
            }
            fixture.open { sessions, migrator, _ ->
                assertTrue(migrator.migrate().isEmpty())
                assertEquals(listOf("100"), sessions.accounts.value.map { it.id })
                val old = sessions.sessionForAccount("100")
                sessions.selectTemporarily("100", AccountRole.HEARTBEAT)
                assertEquals("100", sessions.accountFor(AccountRole.HEARTBEAT)?.id)
                sessions.resetAccounts()
                assertTrue(sessions.accounts.value.isEmpty())
                assertTrue(sessions.roleAccounts.value.values.all { it == null })
                assertNull(old.cookieHeader(URL))
                sessions.importAccounts(backup(100, "explicit", 0))
                assertEquals("100", sessions.currentAccount.value?.id)
                assertNull(sessions.accountFor(AccountRole.HEARTBEAT))
                assertNull(old.cookieHeader(URL))
            }
            fixture.open { sessions, migrator, _ ->
                assertTrue(migrator.migrate().isEmpty())
                assertEquals(listOf("100"), sessions.accounts.value.map { it.id })
                assertEquals("SESSDATA=explicit", sessions.sessionFor(AccountRole.MAIN).cookieHeader(URL))
            }
        }
    }

    @Test fun emptyResetSuppressesFirstImportAndRejectsLoginCreatedBeforeReset() = runBlocking {
        withFixture { fixture ->
            fixture.open { sessions, _, _ ->
                val pending = sessions.newLoginSession().apply { importCookieHeader("SESSDATA=pending") }
                sessions.resetAccounts()
                val profile = buildJsonObject { put("mid", 200) }
                val completion = runCatching { sessions.completeLogin(pending, profile) }
                assertTrue(completion.exceptionOrNull() is IllegalStateException)
                assertTrue(sessions.accounts.value.isEmpty())
            }
            fixture.open { sessions, migrator, _ ->
                assertTrue(migrator.migrate().isEmpty())
                assertTrue(sessions.accounts.value.isEmpty())
                assertTrue(fixture.source.isFile)
                val fresh = sessions.newLoginSession().apply { importCookieHeader("SESSDATA=fresh") }
                assertEquals("200", sessions.completeLogin(fresh, buildJsonObject { put("mid", 200) }).id)
            }
        }
    }

    @Test fun failedLegacyCommitCanRetryAndFailedResetKeepsTheCurrentSession() = runBlocking {
        withFixture { fixture ->
            fixture.open { sessions, migrator, store ->
                store.failNextWrite = true
                assertEquals("account", migrator.migrate().single().box)
                assertTrue(sessions.accounts.value.isEmpty())
                assertFalse(fixture.marker.exists())
                assertTrue(migrator.migrate().isEmpty())
                assertEquals("200", sessions.currentAccount.value?.id)
                val current = sessions.sessionFor(AccountRole.MAIN)
                val pending = sessions.newLoginSession().apply { importCookieHeader("SESSDATA=still-valid") }
                store.failNextWrite = true
                val reset = runCatching { sessions.resetAccounts() }
                assertTrue(reset.exceptionOrNull() is IOException)
                assertTrue(sessions.isCurrent(current, AccountRole.MAIN))
                assertEquals("200", sessions.completeLogin(pending, buildJsonObject { put("mid", 200) }).id)
            }
            fixture.open { sessions, _, _ ->
                assertEquals(listOf("100", "200"), sessions.accounts.value.map { it.id })
                assertEquals("200", sessions.currentAccount.value?.id)
                assertEquals("SESSDATA=still-valid", sessions.sessionFor(AccountRole.MAIN).cookieHeader(URL))
            }
        }
    }

    @Test fun slowImportCannotRestoreAnAccountCreatedAndRemovedDuringTheRead() = runBlocking {
        for (retry in listOf(false, true)) withFixture { fixture ->
            fixture.open { sessions, _, _ ->
                sessions.importAccounts(backup(100, "main", 0))
                val main = sessions.sessionFor(AccountRole.MAIN)
                val snapshot = sessions.beginAccountImport()
                sessions.importAccounts(backup(200, "temporary", 3))
                sessions.removeAccounts(setOf("200"))

                val text = backup(200, "video", 3)
                val failure = runCatching { sessions.importAccounts(text, snapshot) }
                assertTrue(failure.exceptionOrNull() is IllegalStateException)
                assertTrue(sessions.isCurrent(main, AccountRole.MAIN))
                sessions.assertImportedAccounts("main")
                if (retry) {
                    sessions.importAccounts(text, sessions.beginAccountImport())
                    sessions.assertImportedAccounts("main", "video")
                }
            }
            fixture.open { sessions, _, _ ->
                sessions.assertImportedAccounts("main", if (retry) "video" else null)
            }
        }
    }

    @Test fun slowImportSkipsRenewedCredentialsButAppliesAnIndependentAccount() = runBlocking {
        withFixture { fixture ->
            fixture.open { sessions, _, _ ->
                sessions.importAccounts(backup(100, "original", 0))
                val snapshot = sessions.beginAccountImport()
                val login = sessions.replacementLogin()
                sessions.completeLogin(login, buildJsonObject { put("mid", 100) })
                val renewed = sessions.sessionFor(AccountRole.MAIN)
                val failure = runCatching { sessions.importAccounts(mixedBackup, snapshot) }
                assertTrue(failure.exceptionOrNull() is IllegalStateException)
                assertTrue(sessions.isCurrent(renewed, AccountRole.MAIN))
                sessions.assertImportedAccounts("renewed", "video")
            }
            fixture.open { sessions, _, _ -> sessions.assertImportedAccounts("renewed", "video") }
        }
    }

    @Test fun resetRejectsTheEntireOldImportEvenAfterRestoringTheSameUid() = runBlocking {
        withFixture { fixture ->
            fixture.open { sessions, _, _ ->
                sessions.importAccounts(backup(100, "original", 0))
                val snapshot = sessions.beginAccountImport()
                sessions.resetAccounts()
                sessions.importAccounts(backup(100, "restored", 0), sessions.beginAccountImport())
                val restored = sessions.sessionFor(AccountRole.MAIN)
                val failure = runCatching { sessions.importAccounts(mixedBackup, snapshot) }
                assertTrue(failure.exceptionOrNull() is IllegalStateException)
                assertTrue(sessions.isCurrent(restored, AccountRole.MAIN))
                sessions.assertImportedAccounts("restored")
            }
            fixture.open { sessions, _, _ -> sessions.assertImportedAccounts("restored") }
        }
    }

    @Test fun failedResetLeavesThePendingImportValid() = runBlocking {
        withFixture { fixture ->
            fixture.open { sessions, _, store ->
                sessions.importAccounts(backup(100, "original", 0))
                val original = sessions.sessionFor(AccountRole.MAIN)
                val snapshot = sessions.beginAccountImport()
                store.failNextWrite = true
                assertTrue(runCatching { sessions.resetAccounts() }.exceptionOrNull() is IOException)
                assertTrue(sessions.isCurrent(original, AccountRole.MAIN))
                sessions.importAccounts(backup(100, "imported", 0), snapshot)
                assertFalse(sessions.isCurrent(original, AccountRole.MAIN))
                sessions.assertImportedAccounts("imported")
            }
            fixture.open { sessions, _, _ -> sessions.assertImportedAccounts("imported") }
        }
    }

    @Test fun preResetResponsesAndDeletionCannotMutateAnExplicitRestoreOfTheSameUid() = runBlocking {
        withFixture { fixture ->
            fixture.open { sessions, _, store ->
                sessions.importAccounts(backup(100, "original", 0))
                sessions.importAccounts(backup(200, "other", 3))
                val old = sessions.sessionForAccount("100")
                val pending = sessions.newLoginSession().apply { importCookieHeader("SESSDATA=pending") }
                val editor = sessions.deviceIds()
                withTimeout(30_000) {
                    val gate = store.pauseNextWrite()
                    val reset = async(start = CoroutineStart.UNDISPATCHED) { sessions.resetAccounts() }
                    try {
                        gate.entered.await()
                        val restore = async(start = CoroutineStart.UNDISPATCHED) {
                            sessions.importAccounts(
                                """{
                                    "100": {"cookies":{"SESSDATA":"restored"},"type":[0]},
                                    "200": {"cookies":{"SESSDATA":"other-restored"},"type":[3]}
                                }""".trimIndent(),
                            )
                        }
                        old.onCookies(URL, listOf(Cookie.Builder().name("SESSDATA").value("stale")
                            .domain("bilibili.com").path("/").secure().build()))
                        old.onAuthenticationExpired()
                        val remoteDeletion = async(start = CoroutineStart.UNDISPATCHED) {
                            sessions.removeBoundAccounts(listOf(old), AccountRole.MAIN)
                        }
                        val deletion = async(start = CoroutineStart.UNDISPATCHED) { sessions.removeAccounts(setOf("200")) }
                        val login = async(start = CoroutineStart.UNDISPATCHED) {
                            runCatching { sessions.completeLogin(pending, buildJsonObject { put("mid", 100) }) }
                        }
                        assertFalse(restore.isCompleted)
                        assertFalse(remoteDeletion.isCompleted)
                        assertFalse(deletion.isCompleted)
                        gate.release.complete(Unit)
                        reset.await()
                        restore.await()
                        remoteDeletion.await()
                        deletion.await()
                        assertTrue(login.await().exceptionOrNull() is IllegalStateException)
                    } finally {
                        gate.release.complete(Unit)
                    }
                }
                assertNull(old.cookieHeader(URL))
                sessions.setAccountBuvid(editor, 100L, "stale-device")
                assertEquals("fixture-device", sessions.buvidFor(URL))
                assertEquals("SESSDATA=restored", sessions.sessionFor(AccountRole.MAIN).cookieHeader(URL))
                assertEquals("SESSDATA=other-restored", sessions.sessionFor(AccountRole.VIDEO).cookieHeader(URL))
                assertTrue(sessions.accounts.value.none { it.needsLogin })
            }
        }
    }

    @Test fun acceptedProfileInsertCannotOvertakeNewWritesAfterSwitchOrReimport() = runBlocking {
        for (change in listOf("temporary", "persistent", "reimport")) withFixture { fixture ->
            val accepted = CompletableDeferred<Unit>()
            val release = CountDownLatch(1)
            val callback = RoomDatabase.QueryCallback { sql, _ ->
                if (sql.startsWith("INSERT", ignoreCase = true) && sql.contains("local_cache") && accepted.complete(Unit)) {
                    check(release.await(20, TimeUnit.SECONDS)) { "Timed out holding profile insert" }
                }
            }
            fixture.openStores(callback = callback) { sessions, history, _ ->
                sessions.importAccounts(backup(100, "first", 0))
                sessions.importAccounts(backup(200, "second", 1))
                val original = history.bindProfile(100)
                withTimeout(15_000) {
                    val pending = async { original.save("accepted") }
                    try {
                        accepted.await()
                        when (change) {
                            "temporary" -> {
                                sessions.selectTemporarily("200", AccountRole.MAIN)
                                sessions.selectTemporarily("100", AccountRole.MAIN)
                            }
                            "persistent" -> {
                                sessions.select("200")
                                sessions.select("100")
                            }
                            else -> sessions.importAccounts(backup(100, "renewed", 0))
                        }
                        assertFalse(original.isCurrent())
                        assertFalse(pending.isCompleted)
                        val fresh = history.bindProfile(100)
                        assertTrue(fresh.isCurrent())
                        val queued = async(start = CoroutineStart.UNDISPATCHED) { fresh.save("new-$change") }
                        assertFalse(queued.isCompleted)
                        release.countDown()
                        pending.await()
                        queued.await()
                        original.save("late")
                        assertEquals("new-$change", fresh.read())
                    } finally {
                        release.countDown()
                    }
                }
            }
            fixture.openStores { sessions, history, _ ->
                assertEquals("new-$change", history.bindProfile(100).read())
                sessions.selectTemporarily("200", AccountRole.MAIN)
                assertNull(history.bindProfile(200).read())
            }
        }
    }

    private fun SessionRepository.assertImportedAccounts(main: String, video: String? = null) {
        val exported = Json.parseToJsonElement(exportAccounts()).jsonObject
        fun assertBinding(id: String, role: AccountRole, value: String) {
            assertEquals(id, accountFor(role)?.id)
            assertEquals("SESSDATA=$value", sessionFor(role).cookieHeader(URL))
            val account = exported.getValue(id).jsonObject
            assertEquals(JsonPrimitive(value), account.getValue("cookies").jsonObject["SESSDATA"])
            assertEquals(listOf(JsonPrimitive(role.ordinal)), account.getValue("type").jsonArray)
        }
        assertEquals(if (video == null) setOf("100") else setOf("100", "200"), exported.keys)
        assertBinding("100", AccountRole.MAIN, main)
        if (video == null) {
            assertNull(accountFor(AccountRole.VIDEO))
            assertNull(sessionFor(AccountRole.VIDEO).cookieHeader(URL))
        } else {
            assertBinding("200", AccountRole.VIDEO, video)
        }
    }

    private suspend fun withFixture(assertions: suspend (Fixture) -> Unit) {
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as PiliPlusApplication
        val name = "legacy-account-reset-" + UUID.randomUUID()
        val files = File(app.cacheDir, name).apply { check(mkdir()) }
        val job = SupervisorJob()
        val scope = CoroutineScope(job + Dispatchers.IO)
        try {
            val settingsStore = ControlledStore(PreferenceDataStoreFactory.create(scope = scope) {
                File(files, "settings.preferences_pb")
            })
            val settings = SettingsRepository(settingsStore, scope)
            withTimeout(30_000) { settings.ready.first { it } }
            settings.set("buvid", JsonPrimitive("fixture-device"))
            assertions(Fixture(app, name, files, settings, settingsStore))
        } finally {
            job.cancelAndJoin()
            app.deleteDatabase("$name.db")
            app.deleteSharedPreferences("$name-playback-progress")
            files.deleteRecursively()
        }
    }

    private class Fixture(
        private val app: Context,
        private val name: String,
        private val files: File,
        val settings: SettingsRepository,
        val settingsStore: ControlledStore,
    ) {
        val context = object : ContextWrapper(app) {
            override fun getApplicationContext(): Context = this
            override fun getFilesDir(): File = files
            override fun getSharedPreferences(name: String, mode: Int) =
                app.getSharedPreferences("${this@Fixture.name}-$name", mode)
        }
        val source = File(File(files, "hive").apply { check(mkdir()) }, "account.hive").apply {
            writeBytes(accountFrame("100", 3) + accountFrame("200", 0))
        }
        val marker = File(files, "legacy-hive-v1.account")

        suspend fun open(
            deviceBuvid: suspend () -> String = settings::deviceBuvid,
            assertions: suspend (SessionRepository, LegacyHiveMigrationCoordinator, ControlledStore) -> Unit,
        ) = openStores(deviceBuvid) { sessions, history, store ->
            assertions(sessions, LegacyHiveMigrationCoordinator(context, settings, sessions, history), store)
        }

        suspend fun openStores(
            deviceBuvid: suspend () -> String = settings::deviceBuvid,
            callback: RoomDatabase.QueryCallback? = null,
            commits: CoroutineDispatcher = Dispatchers.Unconfined,
            assertions: suspend (SessionRepository, LocalHistoryRepository, ControlledStore) -> Unit,
        ) {
            val job = SupervisorJob()
            val scope = CoroutineScope(job + Dispatchers.IO)
            val store = ControlledStore(PreferenceDataStoreFactory.create(scope = scope) {
                File(files, "accounts.preferences_pb")
            })
            val db = if (callback == null) PiliDatabase.create(app, "$name.db")
            else Room.databaseBuilder(app, PiliDatabase::class.java, "$name.db")
                .setQueryCallback(callback, Executor { it.run() }).build()
            try {
                val sessions = SessionRepository(
                    context, CoroutineScope(job + Dispatchers.Unconfined), commits, store, deviceBuvid,
                    profileCache = db.localDataDao(),
                )
                val history = LocalHistoryRepository(db, sessions, settings)
                sessions.awaitReady()
                assertions(sessions, history, store)
            } finally {
                job.cancelAndJoin()
                db.close()
            }
        }
    }

    private class ControlledStore(private val delegate: DataStore<Preferences>) : DataStore<Preferences> by delegate {
        class Gate(val afterCommit: Boolean) {
            val entered = CompletableDeferred<Unit>()
            val release = CompletableDeferred<Unit>()
        }

        @Volatile var failNextWrite = false
        @Volatile private var nextGate: Gate? = null

        fun pauseNextWrite(afterCommit: Boolean = false): Gate = Gate(afterCommit).also { nextGate = it }

        override suspend fun updateData(transform: suspend (Preferences) -> Preferences): Preferences {
            if (failNextWrite) {
                failNextWrite = false
                return delegate.updateData { current ->
                    transform(current)
                    throw IOException("Injected account write failure")
                }
            }
            nextGate?.let { gate ->
                nextGate = null
                val committed = if (gate.afterCommit) delegate.updateData(transform) else null
                gate.entered.complete(Unit)
                gate.release.await()
                if (committed != null) return committed
            }
            return delegate.updateData(transform)
        }
    }

    private companion object {
        const val URL = "https://api.bilibili.com/"

        val startupAccounts = """{
            "100":{"cookies":{"SESSDATA":"main"},"accessKey":"main-key","refresh":"main-refresh","type":[0],"expires_in":4102444800},
            "200":{"cookies":{"SESSDATA":"video"},"accessKey":"video-key","refresh":"video-refresh","type":[3]}
        }"""

        val mixedBackup = """{
            "100":{"cookies":{"SESSDATA":"stale"},"type":[0]},
            "200":{"cookies":{"SESSDATA":"video"},"type":[3]}
        }""".trimIndent()

        fun backup(id: Int, value: String, role: Int) =
            """{"$id":{"cookies":{"SESSDATA":"$value"},"type":[$role]}}"""

        fun int(value: Int) = ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(value).array()

        fun string(value: String) = byteArrayOf(4) + int(value.length) + value.encodeToByteArray()

        fun accountFrame(id: String, role: Int): ByteArray {
            val key = byteArrayOf(1, id.length.toByte()) + id.encodeToByteArray()
            val cookies = byteArrayOf(40) + int(2) + string("DedeUserID") + string(id) +
                string("SESSDATA") + string("legacy")
            val roles = byteArrayOf(10) + int(1) + byteArrayOf(42, role.toByte())
            val account = byteArrayOf(41, 2, 0) + cookies + byteArrayOf(3) + roles
            val frame = int(key.size + account.size + 8) + key + account
            return frame + int(CRC32().apply { update(frame) }.value.toInt())
        }
    }
}
