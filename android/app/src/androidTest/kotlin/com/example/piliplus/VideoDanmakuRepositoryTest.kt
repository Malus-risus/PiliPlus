package com.example.piliplus

import android.content.Context
import android.content.ContextWrapper
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.offline.Download
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.piliplus.core.data.DanmakuRule
import com.example.piliplus.core.data.DanmakuRuleType
import com.example.piliplus.core.data.SessionRepository
import com.example.piliplus.core.data.SettingsRepository
import com.example.piliplus.core.data.grpcFrame
import com.example.piliplus.core.data.grpcPayload
import com.example.piliplus.core.data.grpcProto
import com.example.piliplus.core.network.BiliApiClient
import com.example.piliplus.core.network.BiliRepository
import com.example.piliplus.feature.player.OfflineDownload
import com.example.piliplus.feature.player.VideoDanmakuRepository
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.job
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
@androidx.annotation.OptIn(UnstableApi::class)
class VideoDanmakuRepositoryTest {
    @get:Rule val temporary = TemporaryFolder()

    @Test fun mobileSegmentsAndOfflineProtobufUseTheActualMainAccountAndRules() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            withTimeout(20_000) {
                val context = object : ContextWrapper(InstrumentationRegistry.getInstrumentation().targetContext) {
                    override fun getApplicationContext(): Context = this
                    override fun getFilesDir(): File = temporary.root
                }
                fun store(name: String) = PreferenceDataStoreFactory.create(scope = scope) {
                    temporary.root.resolve("$name.preferences_pb")
                }
                val settings = SettingsRepository(store("settings"), scope)
                settings.ready.first { it }
                val sessions = SessionRepository(context, scope, store = store("sessions"), deviceBuvid = settings::deviceBuvid)
                sessions.awaitReady()
                val source = VideoDanmakuRepository(settings, sessions)
                val bvid = "BV17x411w7KC"
                val group = "$bvid-42"
                val entry = OfflineDownload(group, "fixture", bvid, 42L, Download.STATE_COMPLETED, 100f, 1L, 1L, 0)
                val directory = temporary.newFolder("offline-sidecars", group)
                File(directory, "entry.json").writeText(
                    """{"format":"piliplus-media3-v1","group":"$group","cid":42,"bvid":"$bvid","files":["danmaku.pb"]}""",
                )
                val rows = listOf("a6216d9" to "hide", "blocked" to "text", "other" to "SPAM",
                    "other" to "hide", "other" to "Hide", "" to "absent")
                val protobuf = grpcProto(*rows.mapIndexed { index, (hash, text) ->
                    1 to grpcProto(1 to index + 1, 2 to 1000, 3 to 1, 6 to hash.takeIf { it.isNotEmpty() }, 7 to text)
                }.toTypedArray())
                val file = File(directory, "danmaku.pb").apply { writeBytes(protobuf) }
                val first = protobuf + grpcProto(2 to 1, 22 to "first-only")
                val second = grpcProto(1 to grpcProto(1 to 7, 2 to 1001, 7 to "second"))
                val third = grpcProto(1 to grpcProto(1 to 8, 2 to 1002, 7 to "third"))
                val replies = mapOf(1 to first, 2 to byteArrayOf(), 3 to (second + grpcProto(22 to "discard")), 4 to third)
                val requests = CopyOnWriteArrayList<Pair<Int, String?>>()
                val transport = OkHttpClient.Builder().addInterceptor { chain ->
                    val request = chain.request()
                    assertEquals("app.bilibili.com", request.url.host)
                    assertEquals("/bilibili.community.service.dm.v1.DM/DmSegMobile", request.url.encodedPath)
                    assertEquals("POST", request.method)
                    val body = Buffer().also { checkNotNull(request.body).writeTo(it) }
                    val payload = grpcPayload(body.readByteArray())
                    val index = (1..5).single { payload.contentEquals(grpcProto(2 to 42, 3 to 1, 4 to it)) }
                    requests.add(index to request.header("authorization"))
                    Response.Builder().request(request).protocol(Protocol.HTTP_1_1)
                        .code(200).message("fixture").header("grpc-status", if (index == 5) "14" else "0")
                        .body(grpcFrame(replies[index] ?: byteArrayOf()).toResponseBody()).build()
                }.build()
                val repository = BiliRepository(BiliApiClient(sessions, transport))
                settings.replaceVideoDanmakuRules(
                    settings.videoDanmakuRulesGeneration,
                    listOf(
                        DanmakuRule("1", DanmakuRuleType.USER, "blocked"),
                        DanmakuRule("2", DanmakuRuleType.REGEX, "/^spam$/"),
                        DanmakuRule("3", DanmakuRuleType.WORD, "hide"),
                        DanmakuRule("4", DanmakuRuleType.USER, "a6216d9"),
                    ),
                )
                suspend fun verify(loggedIn: Boolean, authorization: String? = null) {
                    requests.clear()
                    val online = source.segment(repository, 42, 1)
                    val empty = source.segment(repository, 42, 2)
                    val cached = source.offline(context, entry)
                    assertEquals(listOf(1 to authorization, 2 to authorization), requests.toList())
                    assertTrue(online.sendingClosed)
                    assertFalse(empty.sendingClosed)
                    assertTrue(empty.entries.isEmpty())
                    for (items in listOf(online.entries, cached)) {
                        assertEquals(if (loggedIn) listOf("hide", "Hide", "absent") else listOf("Hide", "absent"),
                            items.map { it.text })
                        assertEquals("", items.last().midHash)
                        assertEquals(if (loggedIn) listOf("a6216d9") else emptyList(),
                            items.filter { it.isSelf }.map { it.midHash })
                    }
                }
                verify(false)
                sessions.importAccounts("""{"33":{"cookies":{"SESSDATA":"fixture","DedeUserID":"33"},"accessKey":"main-key","type":[0]},"55":{"cookies":{"SESSDATA":"fixture","DedeUserID":"55"},"accessKey":"video-key","type":[3]}}""")
                verify(true, "identify_v1 main-key")
                sessions.importAccounts("""{"44":{"cookies":{"SESSDATA":"fixture","DedeUserID":"44"},"accessKey":"updated-main","type":[0]}}""")
                verify(false, "identify_v1 updated-main")
                requests.clear()
                val download = source.download(repository, 42, 1_440_000)
                assertArrayEquals(first + second + third, download)
                assertEquals(1, requests.first().first)
                assertEquals(listOf(1, 2, 3, 4), requests.map { it.first }.sorted())
                assertTrue(requests.all { it.second == "identify_v1 updated-main" })
                file.writeBytes(download)
                val failure = runCatching { source.download(repository, 42, 1_440_001) }.exceptionOrNull()
                assertEquals("grpc: 14", failure?.message)
                assertEquals(listOf("Hide", "absent", "second", "third"), source.offline(context, entry).map { it.text })
                assertTrue(source.offline(context, entry.copy(cid = 43)).isEmpty())
                assertTrue(source.offline(context, entry.copy(bvid = "other")).isEmpty())
                assertTrue(source.offline(context, entry.copy(state = Download.STATE_DOWNLOADING)).isEmpty())
                assertTrue(source.offline(context, entry.copy(groupId = "../$group")).isEmpty())
                file.writeBytes(byteArrayOf(10, 127))
                assertTrue(source.offline(context, entry).isEmpty())
                assertTrue(file.delete())
                assertTrue(source.offline(context, entry).isEmpty())
            }
        } finally {
            scope.coroutineContext.job.cancelAndJoin()
        }
    }
}
