package com.example.piliplus

import androidx.lifecycle.viewModelScope
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.example.piliplus.core.data.AccountRole
import com.example.piliplus.core.network.BiliEndpoints
import com.example.piliplus.core.network.NetworkSession
import com.example.piliplus.core.network.avToBv
import java.io.IOException
import java.util.concurrent.CopyOnWriteArrayList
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
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class MineNavigationOwnerTest {
    private val lookups = CopyOnWriteArrayList<String>()
    private val client = OkHttpClient.Builder().addInterceptor { chain ->
        val request = chain.request()
        val key = request.tag(NetworkSession::class.java)?.accessKey
        val mid = when (key) {
            "fixture-100", "renewed-100" -> 100
            "fixture-200" -> 200
            else -> throw IOException("Missing fixture account for ${request.url.encodedPath}")
        }
        val data = when (request.url.encodedPath) {
            BiliEndpoints.userInfo -> """{"isLogin":true,"mid":$mid,"uname":"Account $mid"}"""
            BiliEndpoints.userStatOwner -> "{}"
            BiliEndpoints.userFavFolder -> """{"list":[{"id":$mid,"title":"favorite-$mid"}]}"""
            BiliEndpoints.historyList -> """{"list":[
                {"title":"same","history":{"business":"archive","oid":170001,"page":2}},
                {"title":"inline","history":{"business":"archive","oid":170001,"cid":7}},
                {"title":"history-$mid-old","history":{"oid":$mid,"cid":${mid + 1}}},
                {"title":"history-$mid-new","history":{"oid":$mid,"cid":${mid + 2}}}
            ]}"""
            BiliEndpoints.ab2c -> {
                lookups += "$key:${request.url.encodedQuery}"
                """[{"cid":111},{"cid":222}]"""
            }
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

    @Test fun mainSwitchDropsLateClicksEvenForIdenticalHistory() = lateClicks(AccountRole.MAIN)

    @Test fun reimportDropsLateClicksEvenForIdenticalHistory() = lateClicks(AccountRole.MAIN, renew = true)

    @Test fun heartbeatSwitchDropsLateHistoryClicksButKeepsFavorites() = lateClicks(AccountRole.HEARTBEAT)

    private fun lateClicks(role: AccountRole, renew: Boolean = false) = withMine { graph, model ->
        val tab = MineTab.HISTORY
        val old = model.awaitCard(tab, "same")
        val inline = model.awaitCard(tab, "inline")
        val favorite = model.awaitCard(MineTab.FAVORITE, "favorite-100")
        if (renew) graph.sessions.importAccounts("""{
            "100":{"type":[0,1],"accessKey":"renewed-100","cookies":{"SESSDATA":"new"}}
        }""") else graph.sessions.selectTemporarily("200", role)

        val fresh = model.state.first { state ->
            state.sections[tab]?.cards?.any { it.title == "same" && it !== old } == true
        }.sections.getValue(tab).cards.single { it.title == "same" }
        assertEquals(old.raw, fresh.raw)
        assertEquals(old.target, fresh.target)
        val main = if (role == AccountRole.MAIN && !renew) 200 else 100
        val currentFavorite = model.awaitCard(MineTab.FAVORITE, "favorite-$main")
        if (role == AccountRole.HEARTBEAT) assertSame(favorite, currentFavorite)
        else assertNotSame(favorite, currentFavorite)

        model.openOnMain(tab, inline)
        model.openOnMain(tab, old)
        if (role == AccountRole.MAIN) model.openOnMain(MineTab.FAVORITE, favorite)
        model.openOnMain(MineTab.FAVORITE, currentFavorite)
        assertEquals(currentFavorite.target, model.navigation.first())
        assertEquals(emptyList<String>(), lookups.toList())
        model.openOnMain(tab, fresh)
        assertEquals(MineTarget("video", mapOf("aid" to "170001", "bvid" to "BV17x411w7KC", "cid" to "222",
            "title" to "same", "cover" to "", "isVertical" to "false")), model.navigation.first())
        val watch = when {
            renew -> "renewed-100"
            role == AccountRole.HEARTBEAT -> "fixture-200"
            else -> "fixture-100"
        }
        assertEquals(listOf("$watch:aid=170001&bvid=BV17x411w7KC"), lookups.toList())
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
