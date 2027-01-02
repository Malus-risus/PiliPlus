package com.example.piliplus

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.test.platform.app.InstrumentationRegistry
import com.example.piliplus.core.data.AccountRole
import com.example.piliplus.core.data.PiliDatabase
import com.example.piliplus.core.data.SessionRepository
import com.example.piliplus.core.data.SettingsRepository
import com.example.piliplus.core.network.BiliApiClient
import java.io.File
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient

internal fun roleAccountFixture(mid: Int, credential: String, role: AccountRole) =
    """{"$mid":{"type":[${role.ordinal}],"accessKey":"key-$credential","cookies":{"SESSDATA":"cookie-$credential","bili_jct":"csrf-$credential"}}}"""

internal fun awaitTestAppGraph(): AppGraph = runBlocking {
    val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as PiliPlusApplication
    withTimeout(30_000) { app.graph.filterNotNull().first() }
}

/** The caller must intercept every request and finish using the graph before returning. */
internal suspend fun withIsolatedAppGraph(client: OkHttpClient, block: suspend (AppGraph) -> Unit) =
    withIsolatedAppGraphStorage(client) { it.withGraph(block) }

/** Each withGraph call closes its stores before the next call opens the same files. */
internal suspend fun withIsolatedAppGraphStorage(
    client: OkHttpClient,
    block: suspend (IsolatedAppGraphStorage) -> Unit,
) {
    val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as PiliPlusApplication
    val name = "test-graph-${UUID.randomUUID()}"
    val files = File(app.cacheDir, name).apply { check(mkdir()) }
    try {
        block(IsolatedAppGraphStorage(app, client, files, "$name.db"))
    } finally {
        withContext(NonCancellable + Dispatchers.IO) {
            app.deleteDatabase("$name.db")
            files.deleteRecursively()
        }
    }
}

internal class IsolatedAppGraphStorage(
    private val app: PiliPlusApplication,
    private val client: OkHttpClient,
    private val files: File,
    private val databaseName: String,
) {
    suspend fun withGraph(block: suspend (AppGraph) -> Unit) = withGraph(null, block = block)

    suspend fun withGraph(
        beforeSettingsCommit: ((Preferences) -> Unit)?,
        beforeAccountsCommit: ((Preferences) -> Unit)? = null,
        block: suspend (AppGraph) -> Unit,
    ) {
        val job = SupervisorJob()
        val scope = CoroutineScope(job + Dispatchers.IO)
        fun store(name: String, beforeCommit: ((Preferences) -> Unit)?): DataStore<Preferences> {
            val delegate = PreferenceDataStoreFactory.create(scope = scope) { File(files, "$name.preferences_pb") }
            if (beforeCommit == null) return delegate
            return object : DataStore<Preferences> by delegate {
                override suspend fun updateData(transform: suspend (Preferences) -> Preferences) =
                    delegate.updateData { transform(it).also(beforeCommit) }
            }
        }
        var database: PiliDatabase? = null
        try {
            val settings = SettingsRepository(store("settings", beforeSettingsCommit), scope)
            val accounts = store("accounts", beforeAccountsCommit)
            database = PiliDatabase.create(app, databaseName)
            val sessions = SessionRepository(app, scope, store = accounts, deviceBuvid = settings::deviceBuvid,
                profileCache = database.localDataDao())
            withTimeout(30_000) {
                settings.ready.first { it }
                sessions.awaitReady()
            }
            settings.storageError.value?.let { error(it) }
            sessions.storageError.value?.let { error(it) }
            block(AppGraph(app, scope, settings, database, sessions, BiliApiClient(sessions, client)))
        } finally {
            withContext(NonCancellable + Dispatchers.IO) {
                job.cancelAndJoin()
                database?.close()
            }
        }
    }
}
