package com.example.piliplus

import android.webkit.CookieManager
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.piliplus.core.data.AccountRole
import com.example.piliplus.core.data.SessionRepository
import com.example.piliplus.core.network.NetworkSession
import java.io.File
import java.io.IOException
import java.util.UUID
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CompletableJob
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import okhttp3.Cookie
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SessionDeletionOrderTest {
    private lateinit var repository: SessionRepository
    private lateinit var realStore: DataStore<Preferences>
    private lateinit var controlledStore: ControlledPreferencesStore
    private lateinit var repositoryJob: CompletableJob
    private lateinit var storeJob: CompletableJob
    private lateinit var directory: File

    @Before
    fun setUp() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext
        val cacheDirectory = context.cacheDir.canonicalFile
        directory = File(cacheDirectory, "session-deletion-order-${UUID.randomUUID()}").canonicalFile
        check(directory.parentFile == cacheDirectory)
        check(directory.mkdirs())
        val file = File(directory, "accounts.preferences_pb")
        storeJob = SupervisorJob()
        realStore = PreferenceDataStoreFactory.create(
            scope = CoroutineScope(storeJob + Dispatchers.IO),
            produceFile = { file },
        )
        controlledStore = ControlledPreferencesStore(realStore)
        repositoryJob = SupervisorJob()
        // Real DataStore uses IO; callback entry is deterministic for stale-write assertions.
        repository = SessionRepository(
            context = context,
            scope = CoroutineScope(repositoryJob + Dispatchers.Unconfined),
            ioDispatcher = Dispatchers.Unconfined,
            store = controlledStore,
            deviceBuvid = { "fixture-device" },
        )
    }

    @After
    fun tearDown() {
        if (this::controlledStore.isInitialized) controlledStore.releaseAllGates()
        runBlocking {
            if (this@SessionDeletionOrderTest::repositoryJob.isInitialized) repositoryJob.cancelAndJoin()
            if (this@SessionDeletionOrderTest::storeJob.isInitialized) storeJob.cancelAndJoin()
        }
        if (this::directory.isInitialized) {
            assertTrue("Only the disposable test directory is removed", directory.deleteRecursively())
        }
        // Keep the app's shared Android Keystore alias intact.
    }

    @Test
    fun removalPublishesUiAfterPersistenceAndReimportDoesNotReviveTheOldSession() = runBlocking {
        importAccountWithAllRoles()
        markBrowser()
        repository.select(null, AccountRole.HEARTBEAT)
        assertTrue(browserMarked())
        repository.select(ACCOUNT_ID, AccountRole.HEARTBEAT)
        val oldSession = repository.sessionForAccount(ACCOUNT_ID)
        assertFixtureSession(oldSession)
        val beforeAccounts = repository.accounts.value.toList()
        val beforeMain = repository.currentAccount.value
        val beforePreferences = realStore.data.first()
        val gate = controlledStore.pauseNextWrite()
        val deletion = async(start = CoroutineStart.UNDISPATCHED) {
            repository.removeAccounts(setOf(ACCOUNT_ID))
        }
        try {
            withTimeout(TIMEOUT_MS) { gate.entered.await() }
            assertAnonymousRoles()
            assertInvalidSession(oldSession)
            assertEquals(beforeAccounts, repository.accounts.value)
            assertEquals(beforeMain, repository.currentAccount.value)
            assertTrue(browserMarked())
            assertTrue("Persistence has not committed while gated", beforePreferences == realStore.data.first())
        } finally {
            gate.release.complete(Unit)
        }
        withTimeout(TIMEOUT_MS) { deletion.await() }
        assertFalse(browserMarked())
        assertTrue(repository.accounts.value.isEmpty())
        assertNull(repository.currentAccount.value)
        assertAnonymousRoles()
        assertFalse("Successful removal reaches real DataStore", beforePreferences == realStore.data.first())
        importAccountWithAllRoles()
        assertFixtureSession(repository.sessionForAccount(ACCOUNT_ID))
        assertInvalidSession(oldSession)
        assertStaleCookiesAreIgnored(oldSession)
        markBrowser()
        repository.select(null)
        assertFalse(browserMarked())
        assertFixtureSession(repository.sessionForAccount(ACCOUNT_ID))
    }

    @Test
    fun sameUidLoginIgnoresResponsesBoundBeforeCredentialReplacement() = runBlocking {
        importAccountWithAllRoles()
        val cachedClientSession = repository.requestsForAccount(ACCOUNT_ID)
        val oldSession = cachedClientSession.bind(TRUSTED_URL)
        assertFixtureSession(oldSession)
        val login = repository.newLoginSession().apply {
            importCookieHeader("SESSDATA=renewed-session; DedeUserID=100; bili_jct=renewed-csrf")
        }
        val gate = controlledStore.pauseNextWrite()
        val relogin = async(start = CoroutineStart.UNDISPATCHED) {
            repository.completeLogin(login, buildJsonObject { put("mid", JsonPrimitive(100)) }, "renewed-access")
        }
        val staleRemoval = try {
            withTimeout(TIMEOUT_MS) { gate.entered.await() }
            assertFixtureSession(oldSession)
            // These callbacks enter while the old login is still valid, but must not write after the commit.
            oldSession.onCookies(TRUSTED_URL, staleCookies())
            oldSession.onAuthenticationExpired()
            async(start = CoroutineStart.UNDISPATCHED) {
                repository.removeBoundAccounts(listOf(oldSession), AccountRole.MAIN)
            }.also { assertFalse(it.isCompleted) }
        } finally {
            gate.release.complete(Unit)
        }

        withTimeout(TIMEOUT_MS) {
            val renewed = relogin.await()
            assertEquals(ACCOUNT_ID, renewed.id)
            assertEquals(repository.currentAccount.value, renewed)
            staleRemoval.await()
            repository.select(ACCOUNT_ID) // Wait behind the queued callbacks on the repository mutex.
        }
        assertInvalidSession(oldSession)
        assertStaleCookiesAreIgnored(oldSession)
        val current = cachedClientSession.bind(TRUSTED_URL)
        assertTrue(current.cookieHeader(TRUSTED_URL)?.contains("SESSDATA=renewed-session") == true)
        assertEquals("renewed-csrf", current.csrf)
        assertEquals("renewed-access", current.accessKey)
        assertTrue(repository.isCurrent(current, AccountRole.MAIN))

        val browser = repository.webViewCookies()
        val backup = repository.exportAccounts()
        current.onCookies(TRUSTED_URL, listOf(
            Cookie.Builder().name("theme").value("dark").hostOnlyDomain("api.bilibili.com").build(),
            Cookie.Builder().name("layout").value("compact").domain("bilibili.com").path("/reader").build(),
        ))
        repository.select(ACCOUNT_ID)
        val scoped = repository.sessionFor(AccountRole.MAIN).cookieHeader("https://api.bilibili.com/reader").orEmpty()
        assertTrue("theme=dark" in scoped && "layout=compact" in scoped)
        assertTrue(repository.webViewCookies() == browser)
        assertTrue(repository.exportAccounts() == backup)

        repository.select(null, AccountRole.MAIN)
        repository.removeBoundAccounts(listOf(current), AccountRole.MAIN)
        assertEquals(listOf(ACCOUNT_ID), repository.accounts.value.map { it.id })
        repository.removeBoundAccounts(listOf(oldSession, current))
        assertTrue(repository.accounts.value.isEmpty())
    }

    @Test
    fun failedPersistenceKeepsAnonymousRolesAndThePreviousVisibleAccount() = runBlocking {
        importAccountWithAllRoles()
        markBrowser()
        val oldSession = repository.sessionForAccount(ACCOUNT_ID)
        assertFixtureSession(oldSession)
        val beforeAccounts = repository.accounts.value.toList()
        val beforeMain = repository.currentAccount.value
        val beforePreferences = realStore.data.first()
        val failure = IOException("Deliberate updateData failure")
        controlledStore.failNextWrite(failure)
        val result = runCatching {
            withTimeout(TIMEOUT_MS) { repository.removeAccounts(setOf(ACCOUNT_ID)) }
        }
        assertSame("Deletion reports the injected persistence failure", failure, result.exceptionOrNull())
        assertAnonymousRoles()
        assertInvalidSession(oldSession)
        assertEquals(beforeAccounts, repository.accounts.value)
        assertEquals(beforeMain, repository.currentAccount.value)
        assertTrue("Failed updateData leaves real preferences unchanged", beforePreferences == realStore.data.first())
        assertStaleCookiesAreIgnored(oldSession)
        assertTrue("Late cookies leave real preferences unchanged", beforePreferences == realStore.data.first())
        // MAIN is already anonymous; an explicit no-op selection must clear the retained visible login.
        assertTrue(browserMarked())
        repository.select(null)
        assertNull(repository.currentAccount.value)
        assertFalse(browserMarked())
        assertInvalidSession(oldSession)
    }

    @Test
    fun removalSurvivesCallerCancellationWhileAnOldCookieWriteOwnsTheMutex() = runBlocking {
        importAccountWithAllRoles()
        val oldSession = repository.sessionForAccount(ACCOUNT_ID)
        assertFixtureSession(oldSession)
        val beforeMain = repository.currentAccount.value
        val cookieGate = controlledStore.pauseNextWrite()
        oldSession.onCookies(TRUSTED_URL, staleCookies())
        withTimeout(TIMEOUT_MS) { cookieGate.entered.await() }
        val removalGate = controlledStore.pauseNextWrite()
        val deletion = launch(start = CoroutineStart.UNDISPATCHED) {
            repository.removeAccounts(setOf(ACCOUNT_ID))
        }
        val observedRoles = ConcurrentLinkedQueue<Map<AccountRole, String?>>()
        var observer: Job? = null
        try {
            assertAnonymousRoles()
            assertInvalidSession(oldSession)
            assertEquals(beforeMain, repository.currentAccount.value)
            observer = launch(Dispatchers.Unconfined, start = CoroutineStart.UNDISPATCHED) {
                repository.roleAccounts.collect { roles -> observedRoles.add(roles.mapValues { it.value?.id }) }
            }
            deletion.cancel()
            assertTrue("The deletion caller was cancelled", deletion.isCancelled)
            cookieGate.release.complete(Unit)
            withTimeout(TIMEOUT_MS) { removalGate.entered.await() }
            assertAnonymousRoles()
            assertEquals(beforeMain, repository.currentAccount.value)
            assertTrue(
                "The old cookie commit never republishes a deleted network role",
                observedRoles.isNotEmpty() && observedRoles.all { roles -> roles.values.all { it == null } },
            )
        } finally {
            cookieGate.release.complete(Unit)
            removalGate.release.complete(Unit)
            observer?.cancelAndJoin()
        }
        withTimeout(TIMEOUT_MS) { deletion.join() }
        assertTrue("Deletion completes after its caller is cancelled", repository.accounts.value.isEmpty())
        assertNull(repository.currentAccount.value)
        assertAnonymousRoles()
        assertInvalidSession(oldSession)
        assertStaleCookiesAreIgnored(oldSession)
    }

    private fun markBrowser() {
        CookieManager.getInstance().setCookie(BROWSER_URL, "theme=dark; Path=/")
        assertTrue(browserMarked())
    }

    private fun browserMarked() = CookieManager.getInstance().getCookie(BROWSER_URL).orEmpty().contains("theme=dark")

    private suspend fun importAccountWithAllRoles() {
        withTimeout(TIMEOUT_MS) {
            repository.awaitReady()
            repository.importAccounts(
                """
                {
                  "100": {
                    "cookies": {
                      "SESSDATA": "synthetic-session",
                      "DedeUserID": "100",
                      "bili_jct": "synthetic-csrf"
                    },
                    "accessKey": "synthetic-access-key",
                    "type": [0, 1, 2, 3],
                    "name": "Source"
                  }
                }
                """.trimIndent(),
            )
        }
        assertEquals(listOf(ACCOUNT_ID), repository.accounts.value.map { it.id })
        assertEquals(ACCOUNT_ID, repository.currentAccount.value?.id)
        AccountRole.entries.forEach { role ->
            assertEquals("The fixture covers every role: $role", ACCOUNT_ID, repository.accountFor(role)?.id)
        }
    }

    private fun assertFixtureSession(session: NetworkSession) {
        assertTrue("Fixture session cookie", session.cookieHeader(TRUSTED_URL)?.contains("SESSDATA=") == true)
        assertTrue("Fixture csrf cookie", session.csrf == "synthetic-csrf")
        assertTrue("Fixture access key", session.accessKey == "synthetic-access-key")
    }

    private fun assertAnonymousRoles() {
        AccountRole.entries.forEach { role -> assertNull("Role already anonymous: $role", repository.accountFor(role)) }
    }

    private fun assertInvalidSession(session: NetworkSession) {
        assertTrue("Invalidated binding has no cookie header", session.cookieHeader(TRUSTED_URL).isNullOrEmpty())
        assertNull(session.csrf)
        assertNull(session.csrfFor(TRUSTED_URL))
        assertNull(session.accessKey)
        assertNull(session.accessKeyFor(TRUSTED_URL))
    }

    private fun assertStaleCookiesAreIgnored(session: NetworkSession) {
        val attempts = controlledStore.updateCalls.get()
        session.onCookies(TRUSTED_URL, staleCookies())
        session.onAuthenticationExpired()
        assertEquals("Invalidated binding cannot start updateData", attempts, controlledStore.updateCalls.get())
        assertTrue("An expired response from an old binding cannot expire the current account", repository.accounts.value.none { it.needsLogin })
    }

    private fun staleCookies(): List<Cookie> = listOf(
        Cookie.Builder().name("SESSDATA").value("stale-response").domain("bilibili.com").path("/").secure().build(),
    )

    private class ControlledPreferencesStore(private val delegate: DataStore<Preferences>) : DataStore<Preferences> {
        class Gate {
            val entered = CompletableDeferred<Unit>()
            val release = CompletableDeferred<Unit>()
        }

        private sealed interface Action {
            data class Pause(val gate: Gate) : Action
            data class Fail(val cause: IOException) : Action
        }

        private val next = AtomicReference<Action?>()
        private val gates = CopyOnWriteArrayList<Gate>()
        val updateCalls = AtomicInteger()
        override val data: Flow<Preferences> = delegate.data

        fun pauseNextWrite(): Gate = Gate().also {
            check(next.compareAndSet(null, Action.Pause(it)))
            gates.add(it)
        }

        fun failNextWrite(cause: IOException) {
            check(next.compareAndSet(null, Action.Fail(cause)))
        }

        fun releaseAllGates() {
            gates.forEach { it.release.complete(Unit) }
        }

        override suspend fun updateData(transform: suspend (Preferences) -> Preferences): Preferences {
            updateCalls.incrementAndGet()
            when (val action = next.getAndSet(null)) {
                is Action.Pause -> {
                    action.gate.entered.complete(Unit)
                    action.gate.release.await()
                }
                is Action.Fail -> throw action.cause
                null -> Unit
            }
            return delegate.updateData(transform)
        }
    }

    private companion object {
        const val BROWSER_URL = "https://logout.invalid/"
        const val ACCOUNT_ID = "100"
        const val TRUSTED_URL = "https://api.bilibili.com/x/web-interface/nav"
        const val TIMEOUT_MS = 30_000L
    }
}
