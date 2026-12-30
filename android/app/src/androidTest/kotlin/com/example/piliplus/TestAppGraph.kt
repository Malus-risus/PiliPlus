package com.example.piliplus

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.test.platform.app.InstrumentationRegistry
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

internal fun awaitTestAppGraph(): AppGraph = runBlocking {
    val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as PiliPlusApplication
    withTimeout(30_000) { app.graph.filterNotNull().first() }
}

/** The caller must intercept every request and finish using the graph before returning. */
internal suspend fun withIsolatedAppGraph(client: OkHttpClient, block: suspend (AppGraph) -> Unit) {
    val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as PiliPlusApplication
    val name = "test-graph-${UUID.randomUUID()}"
    val files = File(app.cacheDir, name).apply { check(mkdir()) }
    val job = SupervisorJob()
    val scope = CoroutineScope(job + Dispatchers.IO)
    var database: PiliDatabase? = null
    try {
        val settings = SettingsRepository(PreferenceDataStoreFactory.create(scope = scope) {
            File(files, "settings.preferences_pb")
        }, scope)
        val accounts = PreferenceDataStoreFactory.create(scope = scope) { File(files, "accounts.preferences_pb") }
        database = PiliDatabase.create(app, "$name.db")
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
            app.deleteDatabase("$name.db")
            files.deleteRecursively()
        }
    }
}
