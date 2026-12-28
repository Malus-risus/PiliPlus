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
import com.example.piliplus.core.data.grpcProto
import com.example.piliplus.core.network.BiliApiClient
import com.example.piliplus.core.network.BiliRepository
import com.example.piliplus.feature.player.OfflineDownload
import com.example.piliplus.feature.player.VideoDanmakuRepository
import java.io.File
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
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
@androidx.annotation.OptIn(UnstableApi::class)
class VideoDanmakuRepositoryTest {
    @get:Rule val temporary = TemporaryFolder()

    @Test fun videoRulesApplyToOnlineXmlFallbackAndOfflineProtobufWithTheActualMainAccount() = runBlocking {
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
                val xml = rows.mapIndexed { index, (hash, text) ->
                    val sender = if (hash.isEmpty()) "" else ",0,0,$hash,${index + 1}"
                    """<d p="1,1,25,16777215$sender">$text</d>"""
                }.joinToString("", "<i>", "</i>").encodeToByteArray()
                val requests = mutableListOf<String>()
                val transport = OkHttpClient.Builder().addInterceptor { chain ->
                    val request = chain.request()
                    requests.add(request.url.encodedPath)
                    val fallback = request.url.queryParameter("segment_index") == "2"
                    val bytes = if (request.url.host == "comment.bilibili.com") xml else protobuf
                    Response.Builder().request(request).protocol(Protocol.HTTP_1_1)
                        .code(if (fallback) 503 else 200).message("fixture").body(bytes.toResponseBody()).build()
                }.build()
                val repository = BiliRepository(BiliApiClient(sessions, transport))
                settings.editVideoDanmakuRules(settings.videoDanmakuRulesGeneration) {
                    listOf(
                        DanmakuRule("1", DanmakuRuleType.USER, "blocked"),
                        DanmakuRule("2", DanmakuRuleType.REGEX, "/^spam$/"),
                        DanmakuRule("3", DanmakuRuleType.WORD, "hide"),
                        DanmakuRule("4", DanmakuRuleType.USER, "a6216d9"),
                    )
                }
                suspend fun verify(loggedIn: Boolean) {
                    requests.clear()
                    val online = source.segment(repository, 42, 1)
                    val fallback = source.segment(repository, 42, 2)
                    val cached = source.offline(context, entry)
                    assertEquals(listOf("/x/v2/dm/web/seg.so", "/x/v2/dm/web/seg.so", "/42.xml"), requests)
                    for (items in listOf(online, fallback, cached)) {
                        assertEquals(if (loggedIn) listOf("hide", "Hide", "absent") else listOf("Hide", "absent"),
                            items.map { it.text })
                        assertEquals("", items.last().midHash)
                        assertEquals(if (loggedIn) listOf("a6216d9") else emptyList(),
                            items.filter { it.isSelf }.map { it.midHash })
                    }
                }
                verify(false)
                sessions.importAccounts("""{"33":{"cookies":{"SESSDATA":"fixture","DedeUserID":"33"},"type":[0]}}""")
                verify(true)
                sessions.importAccounts("""{"44":{"cookies":{"SESSDATA":"fixture","DedeUserID":"44"},"type":[0]}}""")
                verify(false)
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
