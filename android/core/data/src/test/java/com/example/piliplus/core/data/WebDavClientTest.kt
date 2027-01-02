package com.example.piliplus.core.data

import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import java.nio.charset.CharacterCodingException
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonPrimitive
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

    @Test fun unreadableEncryptedPasswordKeepsOtherPreferencesAndDoesNotExposeStalePlaintext() {
        val source = SettingsJsonCodec.decode("""{"setting":{"webdavPassword":"stale","themeMode":1,"future":[1,"x"]},"video":{}}""")
        val read = readWebDavPassword(source.setting, "unreadable") { throw IOException("invalid key") }
        assertNotNull(read.error)
        assertNull(read.setting["webdavPassword"])
        assertEquals(source.setting["themeMode"], read.setting["themeMode"])
        assertEquals(source.setting["future"], read.setting["future"])
    }

    @Test fun checksTheCollectionCreatesParentsAndUploadsWithBasicAuth() = runBlocking {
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

    @Test fun removeSendsDeleteWithBasicAuthAndPropagatesNon2xxFailure() = runBlocking {
        server.enqueue(response(204))
        server.enqueue(response(500))
        val client = WebDavClient()
        val config = config("/backup/")
        client.remove(config)
        val deleteError = runCatching { client.remove(config) }.exceptionOrNull()
        assertTrue(deleteError is IOException)
        val first = server.takeRequest(5, TimeUnit.SECONDS)!!
        val second = server.takeRequest(5, TimeUnit.SECONDS)!!
        assertEquals("DELETE /dav/backup/PiliPlus/piliplus_settings_phone.json HTTP/1.1", first.requestLine)
        assertEquals("DELETE /dav/backup/PiliPlus/piliplus_settings_phone.json HTTP/1.1", second.requestLine)
        assertEquals(Credentials.basic("用户", "密码", Charsets.UTF_8), first.headers["Authorization"])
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

    @Test fun webDavAllowsBackupsOverFourMiBWhileLocalJsonDecodeRetainsFourMiBCap() = runBlocking {
        val largeValue = "a".repeat(JsonBackup.MAX_BYTES + 1024)
        val largeJson = """{"setting":{"themeMode":1,"large":"$largeValue"},"video":{"playSpeedDefault":1.25}}"""
        server.enqueue(response(204))
        server.enqueue(response(200, "\uFEFF" + largeJson))
        server.enqueue(response(200, """{"setting":{"themeMode":0}}"""))
        val client = WebDavClient()
        val config = config("/large/")

        client.upload(config, largeJson)
        val uploaded = server.takeRequest(5, TimeUnit.SECONDS)!!
        assertEquals(largeJson, uploaded.body!!.utf8())

        val downloaded = client.download(config)
        val webDavDecoded = SettingsJsonCodec.decodeWebDav(downloaded)
        assertEquals(ThemeMode.DARK, webDavDecoded.themeMode)
        assertEquals(JsonPrimitive(largeValue), webDavDecoded.setting["large"])
        assertEquals(JsonPrimitive(1.25), webDavDecoded.video["playSpeedDefault"])

        val localCapError = runCatching { SettingsJsonCodec.decode(downloaded) }.exceptionOrNull()
        assertTrue(localCapError is IllegalArgumentException)
        assertEquals("设置文件超过 4 MB", localCapError!!.message)

        val incomplete = client.download(config)
        assertTrue(runCatching { SettingsJsonCodec.decodeWebDav(incomplete) }.exceptionOrNull() is IllegalArgumentException)
        assertTrue(runCatching { SettingsJsonCodec.decode(incomplete) }.exceptionOrNull() is IllegalArgumentException)
    }

    @Test fun downloadRejectsMalformedUtf8BytesStrictly() = runBlocking {
        ServerSocket(0, 1, InetAddress.getLoopbackAddress()).use { socket ->
            val badPayload = byteArrayOf(0x7B, 0x22, 0xFF.toByte(), 0xFE.toByte(), 0x80.toByte())
            val serverThread = thread(start = true, isDaemon = true) {
                runCatching {
                    socket.accept().use { conn ->
                        val input = conn.getInputStream()
                        val headerWindow = ByteArray(4)
                        var matched = 0
                        while (matched < 4) {
                            val b = input.read()
                            if (b == -1) break
                            headerWindow[0] = headerWindow[1]
                            headerWindow[1] = headerWindow[2]
                            headerWindow[2] = headerWindow[3]
                            headerWindow[3] = b.toByte()
                            if (headerWindow[0] == '\r'.code.toByte() &&
                                headerWindow[1] == '\n'.code.toByte() &&
                                headerWindow[2] == '\r'.code.toByte() &&
                                headerWindow[3] == '\n'.code.toByte()
                            ) {
                                matched = 4
                            }
                        }
                        val out = conn.getOutputStream()
                        val headers = "HTTP/1.1 200 OK\r\n" +
                            "Content-Type: application/json\r\n" +
                            "Content-Length: ${badPayload.size}\r\n" +
                            "Connection: close\r\n\r\n"
                        out.write(headers.toByteArray(Charsets.US_ASCII))
                        out.write(badPayload)
                        out.flush()
                    }
                }
            }
            try {
                val rawConfig = WebDavConfig(
                    uri = "http://127.0.0.1:${socket.localPort}/dav/",
                    username = "u",
                    password = "p",
                    directory = "/",
                )
                val error = runCatching { WebDavClient().download(rawConfig) }.exceptionOrNull()
                assertTrue(
                    "Expected CharacterCodingException on malformed UTF-8, got: $error",
                    error is CharacterCodingException,
                )
            } finally {
                serverThread.join(5_000)
            }
        }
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