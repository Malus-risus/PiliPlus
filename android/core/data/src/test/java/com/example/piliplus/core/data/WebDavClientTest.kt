package com.example.piliplus.core.data

import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.Call
import okhttp3.Credentials
import okhttp3.EventListener
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** Run only in GitHub Actions. All requests use this test's loopback server. */
class WebDavClientTest {
    private lateinit var server: MockWebServer

    @Before fun startServer() { server = MockWebServer().apply { start() } }
    @After fun closeServer() = server.close()

    private fun config(directory: String = "/") = WebDavConfig(server.url("/dav/").toString(), "用户", "密码", directory)
    private fun response(code: Int, body: String = "") = MockResponse.Builder().code(code).body(body).build()
    private fun collection(path: String, present: Boolean = true, status: Int = 200): String =
        """<?xml version="1.0"?><d:multistatus xmlns:d="DAV:"><d:response><d:href>${server.url(path)}</d:href><d:propstat><d:prop><d:resourcetype>${if (present) "<d:collection/>" else ""}</d:resourcetype></d:prop><d:status>HTTP/1.1 $status OK</d:status></d:propstat></d:response></d:multistatus>"""

    @Test fun preservesTheSourcePhoneAndTabletNamesAndEncodesDirectorySegments() {
        val config = config("/初音 未来/a+b/")
        val phone = WebDavPaths.file(config)
        assertEquals(listOf("dav", "初音 未来", "a+b", "PiliPlus", "piliplus_settings_phone.json"), phone.pathSegments)
        assertTrue(phone.encodedPath.contains("%20"))
        assertEquals("piliplus_settings_pad.json", WebDavPaths.file(config, WebDavDevice.TABLET).pathSegments.last())
        assertThrows(IllegalArgumentException::class.java) { WebDavPaths.validate(config.copy(directory = "/../outside")) }
        assertThrows(IllegalArgumentException::class.java) { WebDavPaths.validate(config.copy(uri = "https://user:secret@example.com/dav/")) }
        assertThrows(IllegalArgumentException::class.java) { WebDavPaths.validate(config.copy(uri = "https://example.com/dav/?token=secret")) }
    }

    @Test fun defaultBackupPreservesUnknownSettingsWithoutCopyingConnectionCredentials() {
        val source = SettingsJsonCodec.decode("""{"setting":{"webdavUri":"https://example.com/dav/","webdavUsername":"user","webdavPassword":"secret","webdavDirectory":"/backup","future":[1,"x"]},"video":{"playSpeedDefault":1.25}}""")
        val exported = WebDavBackupPolicy.forUpload(source, includeConnection = false)
        assertTrue(WebDavConfig.keys.none { it in exported.setting })
        assertEquals(source.setting["future"], exported.setting["future"])
        assertEquals(source.video, exported.video)
        assertEquals(exported, SettingsJsonCodec.decode(SettingsJsonCodec.encode(exported)))
        assertEquals(source, WebDavBackupPolicy.forUpload(source, includeConnection = true))
    }

    @Test fun restoreKeepsTheLocalConnectionUnlessTheUserIncludesIt() {
        val current = SettingsJsonCodec.decode("""{"setting":{"webdavUri":"https://local.example/dav/","webdavPassword":"local","themeMode":0},"video":{}}""")
        val remote = SettingsJsonCodec.decode("""{"setting":{"webdavUri":"https://remote.example/dav/","webdavPassword":"remote","themeMode":1,"future":true},"video":{"playSpeedDefault":1.5}}""")
        val preserved = WebDavBackupPolicy.forRestore(remote, current, includeConnection = false)
        assertEquals("local", preserved.string("webdavPassword"))
        assertEquals("https://local.example/dav/", preserved.string("webdavUri"))
        assertEquals(ThemeMode.DARK, preserved.themeMode)
        assertEquals(remote.video, preserved.video)
        assertEquals("remote", WebDavBackupPolicy.forRestore(remote, current, includeConnection = true).string("webdavPassword"))
    }

    @Test fun unreadableEncryptedPasswordKeepsOtherPreferencesAndDoesNotExposeStalePlaintext() {
        val source = SettingsJsonCodec.decode("""{"setting":{"webdavPassword":"stale","themeMode":1,"future":[1,"x"]},"video":{}}""")
        val read = readWebDavPassword(source.setting, "unreadable") { throw IOException("invalid key") }
        assertNotNull(read.error)
        assertNull(read.setting["webdavPassword"])
        assertEquals(source.setting["themeMode"], read.setting["themeMode"])
        assertEquals(source.setting["future"], read.setting["future"])
    }

    @Test fun checksTheCollectionCreatesParentsAndOverwritesWithPutWithoutDeleting() = runBlocking {
        server.enqueue(response(207, collection("/dav/")))
        repeat(2) { server.enqueue(response(201)) }
        server.enqueue(response(204))
        val client = WebDavClient()
        val config = config("/backup/")
        val data = """{"setting":{"themeMode":1},"video":{}}"""
        client.ensureDirectory(config)
        client.upload(config, data)
        val requests = List(4) { server.takeRequest(5, TimeUnit.SECONDS)!! }
        assertEquals("PROPFIND /dav/ HTTP/1.1", requests[0].requestLine)
        assertEquals("0", requests[0].headers["Depth"])
        assertEquals("MKCOL /dav/backup/ HTTP/1.1", requests[1].requestLine)
        assertEquals("MKCOL /dav/backup/PiliPlus/ HTTP/1.1", requests[2].requestLine)
        assertEquals("PUT /dav/backup/PiliPlus/piliplus_settings_phone.json HTTP/1.1", requests[3].requestLine)
        assertEquals(data, requests[3].body!!.utf8())
        requests.forEach {
            assertEquals(Credentials.basic("用户", "密码", Charsets.UTF_8), it.headers["Authorization"])
            assertNull(it.headers["Cookie"])
        }
    }

    @Test fun acceptsAnExistingDirectoryOnlyAfterItsPropertiesConfirmCollection() = runBlocking {
        server.enqueue(response(207, collection("/dav/")))
        server.enqueue(response(405))
        server.enqueue(response(207, collection("/dav/PiliPlus/")))
        WebDavClient().ensureDirectory(config())
        assertEquals(3, server.requestCount)
        server.takeRequest()
        server.takeRequest()
        assertEquals("PROPFIND /dav/PiliPlus/ HTTP/1.1", server.takeRequest().requestLine)
    }

    @Test fun refusesAnExistingFileAtTheBackupDirectoryPath() = runBlocking {
        val file = collection("/dav/PiliPlus/", present = false)
        val metadata = """<x:metadata xmlns:x="urn:custom"><d:collection/></x:metadata>"""
        val fixtures = listOf(file,
            file.replace("</d:prop>", "$metadata</d:prop>"),
            file.replace("<d:resourcetype>", "<d:resourcetype>$metadata"))
        fixtures.forEachIndexed { index, fixture ->
            server.enqueue(response(207, collection("/dav/")))
            server.enqueue(response(405))
            server.enqueue(response(207, fixture))
            assertTrue(runCatching { WebDavClient().ensureDirectory(config()) }.exceptionOrNull() is IllegalArgumentException)
            assertEquals(3 * (index + 1), server.requestCount)
        }
    }

    @Test fun failedPropstatCannotBecomeASuccessfulConnection() = runBlocking {
        server.enqueue(response(207, collection("/dav/", status = 403)))
        assertTrue(runCatching { WebDavClient().ensureDirectory(config()) }.exceptionOrNull() is IllegalArgumentException)
        assertEquals(1, server.requestCount)
    }

    @Test fun rejectsDtdBeforeParsingAnExternalEntity() = runBlocking {
        server.enqueue(response(207, """<!DOCTYPE d:multistatus [<!ENTITY remote SYSTEM "https://example.com/private">]><d:multistatus xmlns:d="DAV:">&remote;</d:multistatus>"""))
        assertTrue(runCatching { WebDavClient().ensureDirectory(config()) }.exceptionOrNull() is IllegalArgumentException)
        assertEquals(1, server.requestCount)
    }

    @Test fun redirectCannotForwardAuthorizationToAnotherPath() = runBlocking {
        server.enqueue(MockResponse.Builder().code(302).addHeader("Location", server.url("/other/")).build())
        val error = runCatching { WebDavClient().download(config()) }.exceptionOrNull()
        assertTrue(error is IOException)
        assertTrue(error!!.message.orEmpty().contains("重定向"))
        assertEquals(1, server.requestCount)
    }

    @Test fun downloadsBomBackupsAndRejectsOversizedAndIncompleteBackups() = runBlocking {
        server.enqueue(response(200, "\uFEFF" + """{"setting":{"themeMode":1},"video":{}}"""))
        server.enqueue(response(200, "x".repeat(JsonBackup.MAX_BYTES + 1)))
        server.enqueue(response(200, """{"setting":{"themeMode":0}}"""))
        val client = WebDavClient()
        assertEquals(ThemeMode.DARK, SettingsJsonCodec.decode(client.download(config())).themeMode)
        assertTrue(runCatching { client.download(config()) }.exceptionOrNull() is IllegalArgumentException)
        assertTrue(runCatching { SettingsJsonCodec.decode(client.download(config())) }.exceptionOrNull() is IllegalArgumentException)
    }

    @Test fun cancellationClosesTheCallWhileTheBackupBodyIsStillArriving() = runBlocking {
        server.enqueue(MockResponse.Builder().code(200).body("""{"setting":{},"video":{}}""").bodyDelay(5, TimeUnit.SECONDS).build())
        val cancelled = CompletableDeferred<Boolean>()
        val http = OkHttpClient.Builder().eventListener(object : EventListener() {
            override fun callFailed(call: Call, ioe: IOException) { cancelled.complete(call.isCanceled()) }
        }).build()
        val download = async(Dispatchers.IO) { WebDavClient(http).download(config()) }
        assertNotNull(server.takeRequest(5, TimeUnit.SECONDS))
        withTimeout(5_000) {
            download.cancelAndJoin()
            assertTrue(cancelled.await())
        }
        assertTrue(download.isCancelled)
        assertFalse(download.isActive)
    }
}
