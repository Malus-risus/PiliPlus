package com.example.piliplus

import androidx.lifecycle.viewModelScope
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.example.piliplus.core.data.AccountRole
import com.example.piliplus.core.network.BiliEndpoints
import com.example.piliplus.core.network.NetworkSession
import com.example.piliplus.core.network.avToBv
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.takeWhile
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.job
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class MineNavigationOwnerTest {
    private val client = OkHttpClient.Builder().addInterceptor { chain ->
        val request = chain.request()
        val mid = when (request.tag(NetworkSession::class.java)?.accessKey) {
            "fixture-100" -> 100
            "fixture-200" -> 200
            else -> throw IOException("Missing fixture account for ${request.url.encodedPath}")
        }
        val data = when (request.url.encodedPath) {
            BiliEndpoints.userInfo -> """{"isLogin":true,"mid":$mid,"uname":"Account $mid"}"""
            BiliEndpoints.userStatOwner -> "{}"
            BiliEndpoints.userFavFolder -> """{"list":[{"id":$mid,"title":"favorite-$mid"}]}"""
            BiliEndpoints.historyList -> """{"list":[
                {"title":"history-$mid-old","history":{"oid":$mid,"cid":${mid + 1}}},
                {"title":"history-$mid-new","history":{"oid":$mid,"cid":${mid + 2}}}
            ]}"""
            else -> throw IOException("Unexpected fixture request ${request.url.encodedPath}")
        }
        Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("fixture")
            .body("""{"code":0,"data":$data}""".toResponseBody()).build()
    }.build()

    @Test fun mainRoundTripDropsBufferedHistoryAndFavorites() = withMine { graph, model ->
        model.openOnMain(MineTab.HISTORY, model.awaitCard(MineTab.HISTORY, "history-100-old"))
        model.openOnMain(MineTab.FAVORITE, model.awaitCard(MineTab.FAVORITE, "favorite-100"))

        graph.sessions.selectTemporarily("200", AccountRole.MAIN)
        model.awaitCard(MineTab.FAVORITE, "favorite-200")
        graph.sessions.selectTemporarily("100", AccountRole.MAIN)
        model.awaitCard(MineTab.FAVORITE, "favorite-100")

        val sentinel = model.awaitCard(MineTab.HISTORY, "history-100-new")
        model.openOnMain(MineTab.HISTORY, sentinel)
        assertEquals(emptyList<MineTarget>(), model.destinationsBefore(sentinel))
    }

    @Test fun heartbeatRoundTripDropsBufferedHistoryAndKeepsFavorites() = withMine { graph, model ->
        model.openOnMain(MineTab.HISTORY, model.awaitCard(MineTab.HISTORY, "history-100-old"))
        val favorite = model.awaitCard(MineTab.FAVORITE, "favorite-100")
        model.openOnMain(MineTab.FAVORITE, favorite)

        graph.sessions.selectTemporarily("200", AccountRole.HEARTBEAT)
        model.awaitCard(MineTab.HISTORY, "history-200-old")
        graph.sessions.selectTemporarily("100", AccountRole.HEARTBEAT)

        val sentinel = model.awaitCard(MineTab.HISTORY, "history-100-new")
        model.openOnMain(MineTab.HISTORY, sentinel)
        assertEquals(listOf(checkNotNull(favorite.target)), model.destinationsBefore(sentinel))
    }

    private fun withMine(block: suspend (AppGraph, MineViewModel) -> Unit) = runBlocking {
        withIsolatedAppGraph(client) { graph ->
            graph.settings.setAll(mapOf("mineTabs" to JsonArray(
                listOf(MineTab.FAVORITE, MineTab.HISTORY).map { JsonPrimitive(it.ordinal) },
            )))
            graph.sessions.importAccounts("""{
                "100":{"type":[0,1],"accessKey":"fixture-100","cookies":{"SESSDATA":"fixture-100"}},
                "200":{"accessKey":"fixture-200","cookies":{"SESSDATA":"fixture-200"}}
            }""")
            val model = withContext(Dispatchers.Main) { MineViewModel(graph.mine) }
            try {
                withTimeout(20_000) { block(graph, model) }
            } finally {
                model.viewModelScope.coroutineContext.job.cancelAndJoin()
            }
        }
    }

    private suspend fun MineViewModel.awaitCard(tab: MineTab, title: String): MineCard =
        state.first { it.sections[tab]?.cards?.any { card -> card.title == title } == true }
            .sections.getValue(tab).cards.single { it.title == title }

    // These targets resolve inline on Main.immediate and fit in the unsubscribed channel.
    private suspend fun MineViewModel.openOnMain(tab: MineTab, card: MineCard) =
        withContext(Dispatchers.Main) { open(tab, card) }

    private suspend fun MineViewModel.destinationsBefore(sentinel: MineCard): List<MineTarget> {
        val target = MineTarget("video", mapOf("aid" to "100", "cid" to "102", "bvid" to avToBv(100L),
            "title" to sentinel.title, "cover" to "", "isVertical" to "false"))
        return navigation.takeWhile { it != target }.toList()
    }
}
