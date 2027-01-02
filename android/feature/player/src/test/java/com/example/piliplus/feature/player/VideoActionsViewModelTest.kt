package com.example.piliplus.feature.player

import com.example.piliplus.core.network.AnonymousSession
import com.example.piliplus.core.network.BiliApiClient
import com.example.piliplus.core.network.BiliEndpoints
import com.example.piliplus.core.network.BiliRepository
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class VideoActionsViewModelTest {
    @Test fun createdFolderWaitsForVerifiedVideoOwnerAfterNavFailure() = runBlocking {
        Dispatchers.setMain(Dispatchers.Unconfined)
        try {
            for (outcome in listOf("same", "different", "expired", "retired")) {
                val active = AtomicBoolean(true)
                val requests = mutableListOf<String>()
                val client = OkHttpClient.Builder().addInterceptor { chain ->
                    val path = chain.request().url.encodedPath
                    requests += path
                    val body = when (path) {
                        BiliEndpoints.userInfo -> when {
                            requests.size == 1 -> """{"code":-500,"message":"加载失败"}"""
                            outcome == "expired" -> """{"code":-101,"message":"账号未登录"}"""
                            outcome == "different" -> """{"code":0,"data":{"mid":43}}"""
                            else -> {
                                if (outcome == "retired") active.set(false)
                                """{"code":0,"data":{"mid":42}}"""
                            }
                        }
                        BiliEndpoints.videoRelation -> """{"code":0,"data":{}}"""
                        BiliEndpoints.favFolder -> """{"code":0,"data":{"list":[{"id":7,"fav_state":1},{"id":8}]}}"""
                        else -> error(path)
                    }
                    Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                        .body(body.toResponseBody()).build()
                }.build()
                val model = VideoActionsViewModel(BiliRepository(BiliApiClient(AnonymousSession, client)), "a", active::get)
                val draft = FavoriteDraft(42, 11, 2, setOf(8L), setOf(7L), "a")
                val result = """{"id":9}"""
                suspend fun idle() = withTimeout(5_000) { model.state.first { !it.loading && !it.busy } }
                model.bind("BV17x411w7KC", 11, 1)
                assertEquals("加载失败", idle().navError)
                assertTrue(model.applyCreatedFolder(result, draft.copy(owner = "previous")))
                assertFalse(model.applyCreatedFolder(result, draft))
                assertEquals(listOf(BiliEndpoints.userInfo), requests)
                model.setMessage("草稿")
                model.retryFavorites()
                assertNull(idle().navError)
                assertEquals("草稿", model.state.value.message)
                val consumed = model.applyCreatedFolder(result, draft)
                if (outcome == "same") {
                    assertFalse(consumed)
                    assertEquals(listOf(7L), idle().folders.orEmpty().filter { it.selected }.map { it.id })
                    assertTrue(model.applyCreatedFolder(result, draft))
                    assertEquals(setOf(8L, 9L), model.state.value.selectedFolderIds)
                    assertEquals(1, requests.count { it == BiliEndpoints.favFolder })
                } else {
                    assertEquals(outcome != "retired", consumed)
                    assertNull(model.state.value.folders)
                    assertFalse(BiliEndpoints.favFolder in requests)
                }
                assertEquals(2, requests.count { it == BiliEndpoints.userInfo })
                assertFalse(BiliEndpoints.favVideo in requests)
            }
        } finally {
            Dispatchers.resetMain()
        }
    }

    @Test fun retiredMainCannotClearQuickFolderOrWriteAfterLookup() = runBlocking {
        val active = AtomicBoolean(true)
        val requests = mutableListOf<String>()
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val path = chain.request().url.encodedPath
            requests += path
            val data = when (path) {
                BiliEndpoints.userInfo -> """{"mid":42}"""
                BiliEndpoints.pgcLikeCoinFav -> """{"favorite":false}"""
                BiliEndpoints.favFolder -> {
                    active.set(false)
                    """{"list":[{"id":7}]}"""
                }
                else -> "{}"
            }
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                .body("""{"code":0,"data":$data}""".toResponseBody()).build()
        }.build()
        Dispatchers.setMain(Dispatchers.Unconfined)
        try {
            val model = VideoActionsViewModel(BiliRepository(BiliApiClient(AnonymousSession, client)), "a", active::get)
            model.bind("", 11, 1, episodeId = 22)
            withTimeout(5_000) { model.state.first { !it.loading } }
            var cleared = false
            model.showFavorites(quick = true, quickId = 8) { cleared = true }
            val result = withTimeout(5_000) { model.state.first { !it.busy } }
            assertFalse(cleared)
            assertFalse(result.favorited)
            assertNull(result.notice)
            assertEquals(listOf(BiliEndpoints.userInfo, BiliEndpoints.pgcLikeCoinFav, BiliEndpoints.favFolder), requests)
        } finally {
            Dispatchers.resetMain()
        }
    }
}
