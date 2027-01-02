package com.example.piliplus.feature.browse

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import com.example.piliplus.core.data.SettingsRepository
import com.example.piliplus.core.network.BiliApiClient
import com.example.piliplus.core.network.BiliEndpoints
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class ReplyMenuTest {
    private fun item(id: String = "9007199254740993") = BrowseItem(
        id = id, title = "reply", kind = BrowseKind.Reply,
        arguments = mapOf("oid" to "20", "type" to "1", "root" to "42"),
        raw = JsonObject(mapOf(
            "rpid_str" to JsonPrimitive(id), "oid" to JsonPrimitive(20),
            "type" to JsonPrimitive(1), "root_str" to JsonPrimitive("42"),
            "member" to JsonObject(mapOf("mid" to JsonPrimitive(7))),
        )),
    )

    @Test fun permissionsMatchLoggedInOwnerAndUpperRules() {
        val reply = item()
        assertEquals(ReplyMenuPermissions(true, false, true, true, false), replyMenuPermissions(reply, 9, 9, true))
        assertEquals(ReplyMenuPermissions(true, false, true, false, true), replyMenuPermissions(reply, 7, 9, false))
        assertEquals(ReplyMenuPermissions(false, true, false, false, false), replyMenuPermissions(reply, 0, 9, true))
        assertEquals(ReplyMenuPermissions(false, true, false, false, false), replyMenuPermissions(reply, null, 9, true))
        assertEquals(ReplyMenuPermissions(true, false, true, false, true), replyMenuPermissions(reply, 9, 9, false, debug = true))
        assertEquals(ReplyMenuPermissions(false, false, true, false, true), replyMenuPermissions(reply, 8, 9, false, debug = true))
    }

    @Test fun topParametersUseRawReplyIdAndFlutterActionValues() {
        assertEquals(mapOf<String, Any>("oid" to 20L, "type" to 1, "rpid" to 9007199254740993L, "action" to 0),
            replyTopParameters(item(), true))
        assertEquals(1, replyTopParameters(item(), false)["action"])
    }

    @Test fun checkInputsPreserveRawRootAndReplyIds() {
        val reply = item()
        assertEquals(mapOf<String, Any>("oid" to 20L, "type" to 1, "rpid" to 9007199254740993L, "root" to 42L),
            replyCheckParameters(reply, false))
        assertEquals(0L, replyCheckParameters(reply.copy(raw = JsonObject(reply.raw - "root_str")), true)["root"])
    }

    @Test fun posterUsesRootAndAnchorsNestedReplyWithExactIds() {
        assertEquals("bilibili://comment/detail/1/20/42/?anchor=9007199254740993", replyPosterUri(listOf(item())))
        val root = item("42").copy(raw = JsonObject(item("42").raw + ("root_str" to JsonPrimitive("0"))))
        assertEquals("bilibili://comment/detail/1/20/42/", replyPosterUri(listOf(root)))
    }

    @Test fun videoPosterKeepsTheActivePartOrEpisodeAndFallsBackToRouteIds() {
        val children = listOf(item().copy(raw = JsonObject(emptyMap())))
        val video = "https://www.bilibili.com/video/av20?comment_on=1&comment_root_id=42"
        assertEquals("$video&comment_secondary_id=9007199254740993&p=3",
            replyPosterUri(children, mapOf("videoPart" to "3")))
        assertEquals(video, replyPosterUri(listOf(item("42").copy(raw = JsonObject(emptyMap()))), mapOf("videoPart" to "1")))
        assertEquals("bilibili://comment/detail/1/20/42/?anchor=9007199254740993&enterUri=bilibili://pgc/season/ep/7",
            replyPosterUri(children, mapOf("videoEpisode" to "7")))
    }

    @Test fun parentChainContainsRootAndEveryReplyInDisplayOrder() {
        val root = item("42").copy(raw = JsonObject(item("42").raw + ("root_str" to JsonPrimitive("0"))))
        val reply = item().copy(raw = JsonObject(item().raw + ("parent_str" to JsonPrimitive("42"))))
        val chain = BrowseState(items = listOf(root, reply)).parentChain(reply)
        assertEquals(listOf("42", reply.id), chain.map { it.id })
        assertEquals("bilibili://comment/detail/1/20/42/", replyPosterUri(chain))
        assertTrue(chain.map { replyId(it) }.containsAll(listOf(42L, 9007199254740993L)))
    }

    @Test fun posterRejectsMissingIdentifiersAndEmptyChains() {
        for (rows in listOf(emptyList(), listOf(item().copy(arguments = emptyMap(), raw = JsonObject(emptyMap()))))) {
            try {
                replyPosterUri(rows)
                fail("invalid poster data must be rejected")
            } catch (_: IllegalArgumentException) { }
        }
    }

    @Test fun actionPassesSuccessfulValueToTypedCallbackAndSkipsItOnFailure() = runTest {
        var received: String? = null
        replyMenuAction({ "visible" }) { received = it }
        assertEquals("visible", received)

        var called = false
        try {
            replyMenuAction<String>({ error("failed") }) { called = true }
        } catch (_: IllegalStateException) {
            assertFalse(called)
            return@runTest
        }
        fail("failed action must not invoke its success callback")
    }

    @Test fun completedCheckKeepsItsResultDialogWhileFailuresDismiss() {
        assertFalse(replyMenuShouldDismiss(completed = true, dismissOnSuccess = false))
        assertTrue(replyMenuShouldDismiss(completed = false, dismissOnSuccess = false))
        assertTrue(replyMenuShouldDismiss(completed = true, dismissOnSuccess = true))
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test fun reportKeepsTheMenuOnFailureAndOnlyRemovesAndClosesOnSuccessfulRetry() = runBlocking {
        val firstRequest = CompletableDeferred<Unit>()
        val failFirst = CountDownLatch(1)
        val requests = AtomicInteger()
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            check(request.url.encodedPath == BiliEndpoints.replyReport && request.method == "POST")
            val body = when (requests.incrementAndGet()) {
                1 -> {
                    firstRequest.complete(Unit)
                    check(failFirst.await(10, TimeUnit.SECONDS))
                    """{"code":-400,"message":"暂时无法举报"}"""
                }
                2 -> """{"code":0}"""
                else -> error("unexpected report request")
            }
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("fixture")
                .body(body.toResponseBody()).build()
        }.build()
        val settingsJob = SupervisorJob()
        val events = mutableListOf<String>()
        Dispatchers.setMain(Dispatchers.Unconfined)
        try {
            val settings = SettingsRepository(object : DataStore<Preferences> {
                override val data = flowOf(emptyPreferences())
                override suspend fun updateData(transform: suspend (Preferences) -> Preferences): Preferences =
                    error("report must not write settings")
            }, CoroutineScope(settingsJob + Dispatchers.Unconfined))
            val vm = ReplyMenuViewModel(BiliApiClient(client = client), settings)
            fun submit(row: BrowseItem = item()) = vm.report(row, 22, "举报说明", true,
                { events += it }, { events += "close" }, { events += "remove" }, { events += "loading=$it" })

            val first = checkNotNull(submit())
            withTimeout(5_000) { firstRequest.await() }
            assertNull(submit())
            assertEquals(listOf("loading=true"), events)
            failFirst.countDown()
            withTimeout(5_000) { first.join() }
            val failed = listOf("loading=true", "loading=false", "暂时无法举报")
            assertEquals(failed, events)
            assertEquals(1, requests.get())

            val invalid = checkNotNull(submit(item(id = "").copy(raw = JsonObject(emptyMap()), arguments = emptyMap())))
            withTimeout(5_000) { invalid.join() }
            val invalidInput = failed + listOf("loading=true", "loading=false", "提交失败：评论标识缺失")
            assertEquals(invalidInput, events)
            assertEquals(1, requests.get())

            val retry = checkNotNull(submit())
            withTimeout(5_000) { retry.join() }
            assertEquals(invalidInput + listOf("loading=true", "loading=false", "remove", "举报成功", "close"), events)
            assertEquals(2, requests.get())
        } finally {
            failFirst.countDown()
            settingsJob.cancel()
            Dispatchers.resetMain()
        }
    }
}
