package com.example.piliplus

import android.content.Context
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.piliplus.core.data.PreferenceBox
import com.example.piliplus.core.data.SettingsJsonCodec
import com.example.piliplus.core.data.SettingsRepository
import com.example.piliplus.core.data.ThemeMode
import com.example.piliplus.core.data.WebDavConfig
import com.example.piliplus.core.data.WebDavDevice
import com.example.piliplus.core.data.WebDavRepository
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonPrimitive
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class WebDavRepositorySourceTest {
    private lateinit var context: Context
    private lateinit var scope: CoroutineScope
    private lateinit var settings: SettingsRepository
    private lateinit var repository: WebDavRepository
    private lateinit var server: MockWebServer

    @Before
    fun setUp() = runBlocking {
        context = InstrumentationRegistry.getInstrumentation().targetContext
        scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        settings = SettingsRepository(context, scope)
        withTimeout(TIMEOUT_MS) {
            settings.ready.first { it }
            settings.resetAll()
            settings.preferences.first { it.setting.isEmpty() && it.video.isEmpty() }
        }
        repository = WebDavRepository(settings)
        server = MockWebServer().apply { start() }
    }

    @After
    fun tearDown() {
        runCatching { server.close() }
        runCatching {
            runBlocking {
                withTimeout(TIMEOUT_MS) {
                    settings.resetAll()
                    settings.preferences.first { it.setting.isEmpty() && it.video.isEmpty() }
                }
            }
        }
        scope.cancel()
    }

    @Test
    fun rawFourFieldSavePersistsExactValuesIncludingEmptyUri() = runBlocking {
        val raw = WebDavConfig(
            uri = "",
            username = "  raw user  ",
            password = "raw:password",
            directory = "",
        )
        val saved = withTimeout(TIMEOUT_MS) { repository.saveConfiguration(raw) }
        assertEquals(raw, saved)
        assertEquals(raw, repository.currentConfiguration)
        assertEquals("", settings.preferences.value.string("webdavUri"))
        assertEquals("  raw user  ", settings.preferences.value.string("webdavUsername"))
        assertEquals("raw:password", settings.preferences.value.string("webdavPassword"))
        assertEquals("", settings.preferences.value.string("webdavDirectory"))
    }

    @Test
    fun backupSequenceAndPayloadMatchSourceContract() = runBlocking {
        val config = WebDavConfig(
            uri = server.url("/dav/").toString(),
            username = "用户",
            password = "密码",
            directory = "/backup-seq/",
        )
        withTimeout(TIMEOUT_MS) {
            settings.set("themeMode", JsonPrimitive(1))
            settings.set("playSpeedDefault", JsonPrimitive(1.5), PreferenceBox.VIDEO)
            settings.preferences.first {
                it.themeMode == ThemeMode.DARK && it.playbackSpeed == 1.5f
            }
            repository.saveConfiguration(config)
        }

        server.enqueue(response(207, collection("/dav/")))
        server.enqueue(response(201))
        server.enqueue(response(201))
        server.enqueue(response(500))
        server.enqueue(response(204))

        withTimeout(TIMEOUT_MS) { repository.backup(WebDavDevice.PHONE) }

        val r0 = server.takeRequest(5, TimeUnit.SECONDS)!!
        val r1 = server.takeRequest(5, TimeUnit.SECONDS)!!
        val r2 = server.takeRequest(5, TimeUnit.SECONDS)!!
        val r3 = server.takeRequest(5, TimeUnit.SECONDS)!!
        val r4 = server.takeRequest(5, TimeUnit.SECONDS)!!
        assertEquals("PROPFIND /dav/ HTTP/1.1", r0.requestLine)
        assertEquals("MKCOL /dav/backup-seq/ HTTP/1.1", r1.requestLine)
        assertEquals("MKCOL /dav/backup-seq/PiliPlus/ HTTP/1.1", r2.requestLine)
        assertEquals("DELETE /dav/backup-seq/PiliPlus/piliplus_settings_phone.json HTTP/1.1", r3.requestLine)
        assertEquals("PUT /dav/backup-seq/PiliPlus/piliplus_settings_phone.json HTTP/1.1", r4.requestLine)

        val uploaded = SettingsJsonCodec.decodeWebDav(r4.body!!.utf8())
        assertEquals(ThemeMode.DARK, uploaded.themeMode)
        assertEquals(1.5f, uploaded.playbackSpeed, 0.001f)
        assertEquals(config, WebDavConfig.from(uploaded))
    }

    @Test
    fun restoreReplacesBothBoxesAndClearsAbsentConnectionKeys() = runBlocking {
        val config = WebDavConfig(
            uri = server.url("/dav/").toString(),
            username = "本地用户",
            password = "本地密码",
            directory = "/restore-replace/",
        )
        withTimeout(TIMEOUT_MS) {
            settings.set("localOnly", JsonPrimitive(true))
            settings.set("playSpeedDefault", JsonPrimitive(2.0), PreferenceBox.VIDEO)
            settings.preferences.first {
                it.bool("localOnly") && it.playbackSpeed == 2.0f
            }
            repository.saveConfiguration(config)
        }

        val remoteJson = """{"setting":{"themeMode":0,"remoteOnly":"yes"},"video":{"playSpeedDefault":1.25}}"""
        server.enqueue(response(207, collection("/dav/")))
        server.enqueue(response(201))
        server.enqueue(response(201))
        server.enqueue(response(200, remoteJson))

        withTimeout(TIMEOUT_MS) { repository.restore(WebDavDevice.PHONE) }

        val restored = settings.preferences.value
        assertEquals(ThemeMode.LIGHT, restored.themeMode)
        assertEquals("yes", restored.string("remoteOnly"))
        assertFalse("localOnly" in restored.setting)
        assertFalse("webdavUri" in restored.setting)
        assertFalse("webdavUsername" in restored.setting)
        assertFalse("webdavPassword" in restored.setting)
        assertFalse("webdavDirectory" in restored.setting)
        assertEquals(1.25f, restored.playbackSpeed, 0.001f)
        assertEquals(WebDavConfig("", "", "", "/"), repository.currentConfiguration)

        val verifyScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val reloaded = SettingsRepository(context, verifyScope)
            withTimeout(TIMEOUT_MS) { reloaded.ready.first { it } }
            assertEquals(WebDavConfig("", "", "", "/"), WebDavConfig.from(reloaded.preferences.value))
            assertFalse("webdavPassword" in reloaded.preferences.value.setting)
        } finally {
            verifyScope.cancel()
        }
    }

    private fun response(code: Int, body: String = "") =
        MockResponse.Builder().code(code).body(body).build()

    private fun collection(path: String): String =
        """<?xml version="1.0"?><d:multistatus xmlns:d="DAV:"><d:response><d:href>${server.url(path)}</d:href><d:propstat><d:prop><d:resourcetype><d:collection/></d:resourcetype></d:prop><d:status>HTTP/1.1 200 OK</d:status></d:propstat></d:response></d:multistatus>"""

    private companion object {
        const val TIMEOUT_MS = 15_000L
    }
}