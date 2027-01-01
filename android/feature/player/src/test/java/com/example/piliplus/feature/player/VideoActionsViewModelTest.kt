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
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class VideoActionsViewModelTest {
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
