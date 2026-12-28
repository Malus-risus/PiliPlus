package com.example.piliplus.feature.account

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.viewModelScope
import androidx.test.platform.app.InstrumentationRegistry
import com.example.piliplus.core.data.AccountRole
import com.example.piliplus.core.data.SessionRepository
import com.example.piliplus.core.data.SettingsRepository
import com.example.piliplus.core.network.BiliApiClient
import com.example.piliplus.core.network.BiliRepository
import com.example.piliplus.core.network.NetworkSession
import java.io.File
import java.io.IOException
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CompletableJob
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import okhttp3.OkHttpClient
import org.junit.Assert.assertTrue

internal class AccountTestFixture {
    lateinit var sessions: SessionRepository
        private set
    lateinit var repository: BiliRepository
        private set
    lateinit var model: AccountViewModel
        private set
    lateinit var store: ControlledPreferencesStore
        private set
    lateinit var server: MockWebServer
        private set
    private lateinit var realStore: DataStore<Preferences>
    private lateinit var repositoryJob: CompletableJob
    private lateinit var storeJob: CompletableJob
    private lateinit var directory: File
    private lateinit var client: OkHttpClient
    private val viewModelStore = ViewModelStore()
    val owner = object : ViewModelStoreOwner {
        override val viewModelStore: ViewModelStore get() = this@AccountTestFixture.viewModelStore
    }
    @Volatile var remoteFailures: Set<String> = emptySet()
    @Volatile var rejectLogin = false

    fun start() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext
        val cacheDirectory = context.cacheDir.canonicalFile
        directory = File(cacheDirectory, "account-instrumentation-" + UUID.randomUUID()).canonicalFile
        check(directory.parentFile == cacheDirectory)
        check(directory.mkdirs())
        val file = File(directory, "accounts.preferences_pb")
        storeJob = SupervisorJob()
        realStore = PreferenceDataStoreFactory.create(
            scope = CoroutineScope(storeJob + Dispatchers.IO),
            produceFile = { file },
        )
        store = ControlledPreferencesStore(realStore)
        repositoryJob = SupervisorJob()
        sessions = SessionRepository(
            context = context,
            scope = CoroutineScope(repositoryJob + Dispatchers.IO),
            ioDispatcher = Dispatchers.IO,
            store = store,
            deviceBuvid = { "fixture-device" },
        )
        runBlocking {
            withTimeout(TIMEOUT_MS) {
                sessions.awaitReady()
                sessions.importAccounts(
                    """
                    {
                      "100": {
                        "cookies": {
                          "SESSDATA": "synthetic-session-100",
                          "DedeUserID": "100",
                          "bili_jct": "synthetic-csrf-100"
                        },
                        "type": [0, 1, 2, 3],
                        "name": "Account 100"
                      },
                      "200": {
                        "cookies": {
                          "SESSDATA": "synthetic-session-200",
                          "DedeUserID": "200",
                          "bili_jct": "synthetic-csrf-200"
                        },
                        "type": [],
                        "name": "Account 200"
                      }
                    }
                    """.trimIndent(),
                )
            }
        }
        server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.requestLine.substringAfter(' ').substringBefore(' ').substringBefore('?')
                val body = when (path) {
                    "/x/web-interface/nav" -> if (rejectLogin) {
                        """{"code":-101,"message":"Deliberate login failure"}"""
                    } else {
                        """{"code":0,"data":{"isLogin":true,"mid":300,"uname":"Cookie account"}}"""
                    }
                    "/login/exit/v2" -> {
                        val cookies = request.headers["Cookie"].orEmpty().split(';').map(String::trim)
                        if (remoteFailures.any { "DedeUserID=$it" in cookies }) {
                            """{"code":-500,"message":"Deliberate remote logout failure"}"""
                        } else {
                            """{"code":0,"data":{}}"""
                        }
                    }
                    else -> return MockResponse.Builder().code(404).body("Unexpected account request").build()
                }
                return MockResponse.Builder().addHeader("Content-Type", "application/json").body(body).build()
            }
        }
        server.start()
        client = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            check(request.url.isHttps && request.url.host.endsWith(".bilibili.com"))
            val bound = checkNotNull(request.tag(NetworkSession::class.java))
            // Localhost is untrusted; forward only the real binding's cookies for the original HTTPS URL.
            val forwarded = request.newBuilder().url(server.url(
                request.url.encodedPath + (request.url.encodedQuery?.let { "?$it" } ?: ""),
            ))
            bound.cookieHeader(request.url.toString())?.let { forwarded.header("Cookie", it) }
            chain.proceed(forwarded.build())
        }.build()
        repository = BiliRepository(BiliApiClient(session = sessions, client = client))
        val factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T {
                check(modelClass == AccountViewModel::class.java)
                return AccountViewModel(sessions, repository) as T
            }
        }
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            model = ViewModelProvider(owner, factory)[AccountViewModel::class.java]
        }
    }

    val settingsStore by lazy {
        ControlledPreferencesStore(
            PreferenceDataStoreFactory.create(scope = CoroutineScope(storeJob + Dispatchers.IO)) {
                File(directory, "settings.preferences_pb")
            },
        )
    }

    val settings by lazy { SettingsRepository(settingsStore, CoroutineScope(repositoryJob + Dispatchers.IO)) }

    fun roleIds(): Map<AccountRole, String?> = sessions.roleAccounts.value.mapValues { it.value?.id }

    fun preferences(): Preferences = runBlocking {
        withTimeout(TIMEOUT_MS) { realStore.data.first() }
    }

    fun persistedRoles(): Map<AccountRole, String?> = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext
        val reloaded = SessionRepository(
            context = context,
            scope = CoroutineScope(repositoryJob + Dispatchers.IO),
            ioDispatcher = Dispatchers.IO,
            store = realStore,
            deviceBuvid = { "fixture-device" },
        )
        withTimeout(TIMEOUT_MS) { reloaded.awaitReady() }
        assertTrue("Encrypted preferences were read successfully", reloaded.storageError.value == null)
        reloaded.roleAccounts.value.mapValues { it.value?.id }
    }

    fun takeRequest(): RecordedRequest = checkNotNull(server.takeRequest(10, TimeUnit.SECONDS))

    fun close() {
        if (this::store.isInitialized) store.releaseAllGates()
        val modelJob = if (this::model.isInitialized) model.viewModelScope.coroutineContext[Job] else null
        InstrumentationRegistry.getInstrumentation().runOnMainSync { viewModelStore.clear() }
        runBlocking {
            withTimeout(TIMEOUT_MS) {
                modelJob?.join()
                if (this@AccountTestFixture::repositoryJob.isInitialized) repositoryJob.cancelAndJoin()
                if (this@AccountTestFixture::storeJob.isInitialized) storeJob.cancelAndJoin()
            }
        }
        if (this::server.isInitialized) server.close()
        if (this::client.isInitialized) {
            client.connectionPool.evictAll()
            client.dispatcher.executorService.shutdown()
        }
        if (this::directory.isInitialized) {
            val cacheDirectory = InstrumentationRegistry.getInstrumentation().targetContext.cacheDir.canonicalFile
            check(directory.parentFile == cacheDirectory && directory.name.startsWith("account-instrumentation-"))
            assertTrue("Only this test's disposable DataStore directory is removed", directory.deleteRecursively())
        }
        // The app's shared Android Keystore alias is never deleted.
    }

    companion object {
        const val TIMEOUT_MS = 30_000L
        const val LOGIN_COOKIE = "SESSDATA=synthetic-session-300;DedeUserID=300;bili_jct=synthetic-csrf-300"
    }
}

internal class ControlledPreferencesStore(private val delegate: DataStore<Preferences>) : DataStore<Preferences> {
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
