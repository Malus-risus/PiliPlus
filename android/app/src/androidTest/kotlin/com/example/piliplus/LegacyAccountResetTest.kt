package com.example.piliplus

import android.content.Context
import android.content.ContextWrapper
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.piliplus.core.data.AccountRole
import com.example.piliplus.core.data.LegacyHiveMigrationCoordinator
import com.example.piliplus.core.data.LocalHistoryRepository
import com.example.piliplus.core.data.PiliDatabase
import com.example.piliplus.core.data.SessionRepository
import com.example.piliplus.core.data.SettingsRepository
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.UUID
import java.util.zip.CRC32
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.Cookie
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class LegacyAccountResetTest {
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

    @Test fun preResetResponsesAndDeletionCannotMutateAnExplicitRestoreOfTheSameUid() = runBlocking {
        withFixture { fixture ->
            fixture.open { sessions, _, store ->
                sessions.importAccounts(backup(100, "original", 0))
                sessions.importAccounts(backup(200, "other", 3))
                val old = sessions.sessionForAccount("100")
                val pending = sessions.newLoginSession().apply { importCookieHeader("SESSDATA=pending") }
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
                assertEquals("SESSDATA=restored", sessions.sessionFor(AccountRole.MAIN).cookieHeader(URL))
                assertEquals("SESSDATA=other-restored", sessions.sessionFor(AccountRole.VIDEO).cookieHeader(URL))
                assertTrue(sessions.accounts.value.none { it.needsLogin })
            }
        }
    }

    private suspend fun withFixture(assertions: suspend (Fixture) -> Unit) {
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as PiliPlusApplication
        val settings = withTimeout(30_000) { app.graph.filterNotNull().first().settings }
        val name = "legacy-account-reset-" + UUID.randomUUID()
        val files = File(app.cacheDir, name).apply { check(mkdir()) }
        try {
            assertions(Fixture(app, name, files, settings))
        } finally {
            app.deleteDatabase("$name.db")
            files.deleteRecursively()
        }
    }

    private class Fixture(
        private val app: Context,
        private val name: String,
        private val files: File,
        private val settings: SettingsRepository,
    ) {
        private val context = object : ContextWrapper(app) {
            override fun getApplicationContext(): Context = this
            override fun getFilesDir(): File = files
        }
        val source = File(File(files, "hive").apply { check(mkdir()) }, "account.hive").apply {
            writeBytes(accountFrame("100", 3) + accountFrame("200", 0))
        }
        val marker = File(files, "legacy-hive-v1.account")

        suspend fun open(assertions: suspend (SessionRepository, LegacyHiveMigrationCoordinator, ControlledStore) -> Unit) {
            val job = SupervisorJob()
            val scope = CoroutineScope(job + Dispatchers.IO)
            val store = ControlledStore(PreferenceDataStoreFactory.create(scope = scope) {
                File(files, "accounts.preferences_pb")
            })
            val db = PiliDatabase.create(app, "$name.db")
            try {
                val sessions = SessionRepository(
                    context, CoroutineScope(job + Dispatchers.Unconfined), Dispatchers.Unconfined, store,
                )
                val history = LocalHistoryRepository(db, sessions, settings)
                sessions.awaitReady()
                assertions(sessions, LegacyHiveMigrationCoordinator(context, settings, sessions, history), store)
            } finally {
                job.cancelAndJoin()
                db.close()
            }
        }
    }

    private class ControlledStore(private val delegate: DataStore<Preferences>) : DataStore<Preferences> by delegate {
        class Gate {
            val entered = CompletableDeferred<Unit>()
            val release = CompletableDeferred<Unit>()
        }

        @Volatile var failNextWrite = false
        @Volatile private var nextGate: Gate? = null

        fun pauseNextWrite(): Gate = Gate().also { nextGate = it }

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
                gate.entered.complete(Unit)
                gate.release.await()
            }
            return delegate.updateData(transform)
        }
    }

    private companion object {
        const val URL = "https://api.bilibili.com/"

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
