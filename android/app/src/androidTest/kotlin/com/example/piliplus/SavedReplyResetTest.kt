package com.example.piliplus

import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import android.database.sqlite.SQLiteConstraintException
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.piliplus.core.data.LegacyHiveMigrationCoordinator
import com.example.piliplus.core.network.BiliEndpoints
import java.io.IOException
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SavedReplyResetTest {
    @get:Rule val temporary = TemporaryFolder(InstrumentationRegistry.getInstrumentation().targetContext.cacheDir)

    @Test fun successfulResetRejectsAnAlreadySentPostButSavesANewPost() = runBlocking {
        val late = post(52, "Posted before reset")
        val fresh = post(53, "Posted after reset")
        withReplyStorage(late, fresh) { storage, context ->
            storage.withGraph { graph ->
                graph.openReplyHistory(context)
                graph.importReply(41, "Before reset")
                graph.assertReplies(41 to "Before reset")
                late.send({ graph.repository.addReply(123, "Posted before reset") }) {
                    graph.history.clearLocalData(context)
                    graph.assertReplies()
                    graph.importReply(41, "Imported after reset")
                    graph.assertReplies(41 to "Imported after reset")
                }
                graph.assertReplies(41 to "Imported after reset")
                fresh.send({ graph.repository.addReply(123, "Posted after reset") })
                graph.assertReplies(41 to "Imported after reset", 53 to "Posted after reset")
            }
            storage.withGraph { graph ->
                graph.openReplyHistory(context)
                graph.assertReplies(41 to "Imported after reset", 53 to "Posted after reset")
            }
        }
    }

    @Test fun successfulResetRejectsAnAlreadySentDeleteOfAReimportedId() = runBlocking {
        val late = delete(41)
        val fresh = delete(41)
        withReplyStorage(late, fresh) { storage, context ->
            storage.withGraph { graph ->
                graph.openReplyHistory(context)
                graph.importReply(41, "Before reset")
                graph.assertReplies(41 to "Before reset")
                late.send({ graph.repository.deleteReply(123, 41) }) {
                    graph.history.clearLocalData(context)
                    graph.assertReplies()
                    graph.importReply(41, "Imported after reset")
                    graph.assertReplies(41 to "Imported after reset")
                }
                graph.assertReplies(41 to "Imported after reset")
            }
            storage.withGraph { graph ->
                graph.openReplyHistory(context)
                graph.assertReplies(41 to "Imported after reset")
                fresh.send({ graph.repository.deleteReply(123, 41) })
                graph.assertReplies()
            }
        }
    }

    @Test fun failedReplyClearPreservesRowsAndAcceptsAnAlreadySentPost() = runBlocking {
        val late = post(52, "Posted before reset")
        withReplyStorage(late) { storage, context ->
            storage.withGraph { graph ->
                graph.openReplyHistory(context)
                graph.importReply(41, "Before reset")
                graph.assertReplies(41 to "Before reset")
                withContext(Dispatchers.IO) {
                    graph.database.openHelper.writableDatabase.execSQL(
                        """CREATE TRIGGER reject_saved_reply_reset BEFORE DELETE ON saved_replies
                           BEGIN SELECT RAISE(ABORT, 'saved reply reset blocked'); END""",
                    )
                }
                late.send({ graph.repository.addReply(123, "Posted before reset") }) {
                    try {
                        graph.history.clearLocalData(context)
                        fail("Expected the saved reply reset trigger to abort the clear")
                    } catch (failure: SQLiteConstraintException) {
                        val message = failure.message.orEmpty()
                        assertTrue(message, message.contains("saved reply reset blocked"))
                    }
                    graph.assertReplies(41 to "Before reset")
                }
                graph.assertReplies(41 to "Before reset", 52 to "Posted before reset")
            }
            storage.withGraph { graph ->
                graph.openReplyHistory(context)
                graph.assertReplies(41 to "Before reset", 52 to "Posted before reset")
            }
        }
    }

    private suspend fun withReplyStorage(
        vararg calls: ReplyCall,
        block: suspend (IsolatedAppGraphStorage, Context) -> Unit,
    ) {
        val pending = ConcurrentLinkedQueue(calls.toList())
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val call = pending.poll() ?: throw IOException("Unexpected request: ${chain.request().url.encodedPath}")
            call.respond(chain.request())
        }.build()
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext
        val files = temporary.root
        val context = object : ContextWrapper(app) {
            override fun getApplicationContext(): Context = this
            override fun getFilesDir() = files
            override fun getSharedPreferences(name: String, mode: Int): SharedPreferences =
                app.getSharedPreferences("${files.name}-$name", mode)
        }
        try {
            withIsolatedAppGraphStorage(client) { block(it, context) }
            assertTrue("All scripted requests must reach OkHttp", pending.isEmpty())
        } finally {
            for (name in listOf("compose-danmaku-rules", "playback-progress")) {
                app.deleteSharedPreferences("${files.name}-$name")
            }
        }
    }

    private suspend fun AppGraph.openReplyHistory(context: Context) {
        val issues = LegacyHiveMigrationCoordinator(context, settings, sessions, history).migrate()
        assertTrue(issues.toString(), issues.isEmpty())
        assertTrue(history.replyHistoryEnabled)
    }

    private suspend fun AppGraph.importReply(id: Int, message: String) {
        history.importSavedReplies(Json.parseToJsonElement(
            """[{"id":"$id","ctime":"$id","content":{"message":"$message"}}]""",
        ).jsonArray)
    }

    private suspend fun AppGraph.assertReplies(vararg expected: Pair<Int, String>) {
        val actual = history.savedReplies().associate {
            it.getValue("id").jsonPrimitive.content.toInt() to
                it.getValue("content").jsonObject.getValue("message").jsonPrimitive.content
        }
        assertEquals(expected.toMap(), actual)
    }

    private fun post(id: Int, message: String) = ReplyCall(
        BiliEndpoints.replyAdd, "message" to message,
        Json.parseToJsonElement("""{"reply":{"rpid":$id,"oid":123,"type":1,"ctime":$id,
            "member":{"mid":"98","uname":"Fixture author"},"content":{"message":"$message"}}}""").jsonObject,
    )

    private fun delete(id: Int) = ReplyCall(
        BiliEndpoints.replyDel, "rpid" to id.toString(),
        Json.parseToJsonElement("""{"fixture":"delete complete"}""").jsonObject,
    )

    private class ReplyCall(
        private val path: String,
        private val field: Pair<String, String>,
        private val data: JsonObject,
    ) {
        private val arrived = CompletableDeferred<Request>()
        private val release = CountDownLatch(1)

        fun respond(request: Request): Response {
            arrived.complete(request)
            if (!release.await(30, TimeUnit.SECONDS)) throw IOException("Response was not released for $path")
            return Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("fixture")
                .body("""{"code":0,"data":$data}""".toResponseBody()).build()
        }

        suspend fun send(
            request: suspend () -> JsonObject,
            beforeResponse: suspend () -> Unit = {},
        ) = coroutineScope {
            val response = async { request() }
            try {
                val sent = withTimeout(10_000) { arrived.await() }
                assertEquals("POST", sent.method)
                assertEquals("api.bilibili.com", sent.url.host)
                assertEquals(path, sent.url.encodedPath)
                val form = sent.body as FormBody
                val expected = buildMap {
                    put("oid", "123")
                    put("type", "1")
                    put(field.first, field.second)
                    if (path == BiliEndpoints.replyDel) put("csrf", "")
                }
                assertEquals(expected.size, form.size)
                assertEquals(expected, (0 until form.size).associate { form.name(it) to form.value(it) })
                beforeResponse()
                assertFalse("$path completed before its response was released", response.isCompleted)
            } finally {
                release.countDown()
            }
            assertEquals(data, withTimeout(10_000) { response.await() })
        }
    }
}
