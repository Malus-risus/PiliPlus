package com.example.piliplus.feature.browse

import com.example.piliplus.core.network.BiliApiClient
import com.example.piliplus.core.network.BiliRepository
import java.io.IOException
import java.util.Collections
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HistoryDestinationTest {
    @Test fun archiveWithCidRestartsCompletedVideoWithoutLookup() = runBlocking {
        val fixture = Fixture("""{"title":"已看完的视频","cover":"https://example.com/cover.jpg","progress":-1,
            "history":{"oid":170001,"bvid":"BV17x411w7KC","business":"archive","cid":111,"page":2}}""")
        val row = fixture.history().single()

        assertEquals("video" to mapOf(
            "aid" to "170001", "oid" to "170001", "bvid" to "BV17x411w7KC", "cid" to "111",
            "business" to "archive", "startMs" to "0", "title" to "已看完的视频",
            "cover" to "https://example.com/cover.jpg", "isVertical" to "false",
        ), fixture.source.resolveDestination(row, null))
        assertEquals(listOf("/x/web-interface/history/cursor"), fixture.requests.map { it.url.encodedPath })
    }

    @Test fun archiveWithoutCidUsesRequestedPartOrFirstAndCarriesItsDimensions() = runBlocking {
        val fixture = Fixture(
            rows = """{"progress":37,"history":{"oid":170001,"business":"archive","page":2}},
                {"history":{"oid":170002,"bvid":"BVfallback","business":"archive","cid":0,"page":9}}""",
            pagelist = """{"code":0,"data":[
                {"cid":111,"dimension":{"width":1280,"height":720}},
                {"cid":222,"dimension":{"width":1920,"height":1080,"rotate":1}}]}""",
        )
        val rows = fixture.history()
        assertEquals(listOf("archive", "archive"), rows.map { it.arguments["business"] })

        val targets = rows.map { requireNotNull(fixture.source.resolveDestination(it, null)) }
        assertEquals(listOf("video", "video"), targets.map { it.first })
        val keys = listOf("cid", "dimensionWidth", "dimensionHeight", "isVertical", "startMs", "p")
        assertEquals(listOf(
            listOf("222", "1080", "1920", "true", "37000", null),
            listOf("111", "1280", "720", "false", null, null),
        ), targets.map { (_, args) -> keys.map(args::get) })
        assertEquals(listOf("/x/web-interface/history/cursor", "/x/player/pagelist", "/x/player/pagelist"),
            fixture.requests.map { it.url.encodedPath })
        assertEquals(listOf(
            mapOf("aid" to "170001", "bvid" to "BV17x411w7KC"),
            mapOf("aid" to "170002", "bvid" to "BVfallback"),
        ), fixture.requests.drop(1).map { request ->
            request.url.queryParameterNames.associateWith(request.url::queryParameter)
        })
    }

    @Test fun pgcAndCheeseUseTheirEpisodeOrSeasonIds() {
        assertEquals("video" to mapOf("epId" to "12", "startMs" to "18000"),
            json("""{"progress":18,"history":{"oid":900,"business":"pgc","epid":12}}""").historyDestination())
        for ((link, key) in listOf("ep12" to "epId", "ss12" to "seasonId")) {
            val row = json("""{"uri":"https://www.bilibili.com/cheese/play/$link","progress":23,
                "history":{"oid":900,"business":"cheese"}}""")
            assertEquals(link, "video" to mapOf(key to "12", "aid" to "900", "videoType" to "pugv",
                "startMs" to "23000"), row.historyDestination())
        }
        assertNull(json("""{"history":{"oid":900,"business":"cheese"}}""").historyDestination())
    }

    @Test fun articlesUseTheReadRouteAndOnlyLiveRoomsThatAreOnAirOpen() {
        for ((business, id) in listOf("article-list" to "222", "article" to "111")) {
            assertEquals(business, "article" to mapOf("id" to id, "type" to "read"),
                json("""{"history":{"oid":111,"cid":222,"business":"$business"}}""").historyDestination())
        }
        val offline = json("""{"live_status":0,"history":{"oid":333,"business":"live"}}""")
        assertNull(offline.historyDestination())
        assertTrue(offline.offlineHistoryRoom())
        val onAir = json("""{"live_status":1,"history":{"oid":333,"business":"live"}}""")
        assertEquals("live" to mapOf("roomId" to "333"), onAir.historyDestination())
        assertFalse(onAir.offlineHistoryRoom())
    }

    private class Fixture(rows: String, pagelist: String? = null) {
        val requests: MutableList<Request> = Collections.synchronizedList(mutableListOf())
        private val client = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            requests += request
            val body = when (request.url.encodedPath) {
                "/x/web-interface/history/cursor" -> """{"code":0,"data":{"list":[$rows]}}"""
                "/x/player/pagelist" -> pagelist
                else -> null
            } ?: throw IOException("Unexpected request ${request.url.encodedPath}")
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                .body(body.toResponseBody("application/json".toMediaType())).build()
        }.build()
        private val repository = BiliRepository(BiliApiClient(client = client))
        val source = BiliBrowseDataSource(repository)

        suspend fun history() = BrowseLibrarySource(repository).load("history",
            BrowseRequest("history", emptyMap(), emptyMap(), 1, emptyMap(), null)).items
    }

    private fun json(text: String) = Json.parseToJsonElement(text) as JsonObject
}
