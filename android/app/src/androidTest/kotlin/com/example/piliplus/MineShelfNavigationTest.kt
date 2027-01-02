package com.example.piliplus

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.example.piliplus.core.designsystem.PiliPlusTheme
import com.example.piliplus.core.network.BiliEndpoints
import com.example.piliplus.core.network.NetworkSession
import java.io.IOException
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class MineShelfNavigationTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val requests = CopyOnWriteArrayList<String>()
    private val visits = CopyOnWriteArrayList<MineTarget>()
    private val notices = CopyOnWriteArrayList<String>()

    @Test fun laterCardsUseTheRowDimensionsAndNeverCreateAQueue() = shelf(MineTab.LATER, """
        {"title":"竖屏","bvid":"BV1","aid":1,"cid":11,"pic":"file:///one.jpg",
         "dimension":{"width":1280,"height":720,"rotate":1}},
        {"title":"补分段","bvid":"BV2","aid":2,"pic":"file:///two.jpg","dimension":{"width":900,"height":600}}
    """) {
        open(0, "竖屏", mapOf("aid" to "1", "cid" to "11", "bvid" to "BV1", "title" to "竖屏",
            "cover" to "file:///one.jpg", "viewLater" to "true", "isVertical" to "true",
            "dimensionWidth" to "720", "dimensionHeight" to "1280"))
        assertEquals(listOf("later"), requests.toList())
        open(1, "补分段", mapOf("aid" to "2", "cid" to "111", "bvid" to "BV2", "title" to "补分段",
            "cover" to "file:///two.jpg", "viewLater" to "true", "isVertical" to "false",
            "dimensionWidth" to "900", "dimensionHeight" to "600"))
        assertEquals(listOf("later", "aid=2&bvid=BV2"), requests.toList())
    }

    @Test fun invalidSeasonIsInertAndEpisodesAndCoursesResolveBeforeNavigation() = shelf(MineTab.LATER, """
        {"title":"失效番剧","aid":1,"cid":10,"is_pgc":true,"redirect_url":"/video/av1"},
        {"title":"跳转番剧","aid":2,"cid":20,"is_pgc":true,"redirect_url":"/bangumi/play/ss42"},
        {"title":"课堂视频","aid":5,"is_pugv":true}
    """) {
        tap(0, "失效番剧")
        compose.waitForIdle()
        assertEquals(emptyList<MineTarget>(), visits.toList())
        open(1, "跳转番剧", mapOf("epId" to "12", "epid" to "12", "seasonId" to "42", "cid" to "120",
            "videoType" to "pgc", "viewLater" to "true", "bvid" to "BV12", "cover" to "", "title" to ""))
        open(2, "课堂视频", mapOf("videoType" to "pugv", "seasonId" to "5", "epId" to "52", "epid" to "52",
            "aid" to "170001", "cid" to "520", "bvid" to "BV17x411w7KC", "cover" to ""))
        assertEquals(listOf("later", "season_id=42", "season_id=5"), requests.toList())
    }

    @Test fun historySelectsTheRecordedPartAndItsRotatedDimensions() = shelf(MineTab.HISTORY, """
        {"title":"记录视频","cover":"file:///three.jpg","progress":37,
         "history":{"business":"archive","oid":170001,"cid":0,"page":2}}
    """) {
        compose.waitUntil("history continuation after the only visible card", 10_000) { requests.size >= 2 }
        open(0, "记录视频", mapOf("aid" to "170001", "bvid" to "BV17x411w7KC", "cid" to "222",
            "cover" to "file:///three.jpg", "title" to "记录视频", "isVertical" to "true",
            "dimensionWidth" to "1080", "dimensionHeight" to "1920", "startMs" to "37000"))
        assertEquals(listOf("history", "history", "aid=170001&bvid=BV17x411w7KC"), requests.toList())
    }

    private fun tap(index: Int, title: String) {
        compose.onNode(hasTestTag("mine-row-LATER") or hasTestTag("mine-row-HISTORY"))
            .performScrollTo().performScrollToIndex(index)
        compose.onNodeWithText(" $title").assertIsDisplayed().performClick()
    }

    private fun open(index: Int, title: String, args: Map<String, String>) {
        val count = visits.size
        tap(index, title)
        compose.waitUntil("Mine navigation for $title", 10_000) { visits.size > count || notices.isNotEmpty() }
        assertEquals(emptyList<String>(), notices.toList())
        assertEquals(count + 1, visits.size)
        assertEquals(MineTarget("video", args), visits.last())
    }

    private fun shelf(tab: MineTab, rows: String, verify: () -> Unit) = runBlocking {
        val count = (Json.parseToJsonElement("[$rows]") as JsonArray).size
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val req = chain.request()
            val path = req.url.encodedPath
            val owner = req.tag(NetworkSession::class.java)?.accessKey
            fun reject(): Nothing {
                requests += "unexpected $path"
                throw IOException("Unexpected Mine request $path")
            }
            if (req.method != "GET" || req.url.host != "api.bilibili.com") reject()
            val field = if (path == BiliEndpoints.pgcInfo) "result" else "data"
            val data = when (path) {
                BiliEndpoints.userInfo -> """{"isLogin":true,"mid":100,"uname":"甲","wbi_img":{
                    "img_url":"https://i.invalid/7cd084941338484aae1ad9425b84077c.png",
                    "sub_url":"https://i.invalid/4932caff0ff746eab6f01bf08b70ac45.png"}}"""
                BiliEndpoints.userStatOwner -> "{}"
                BiliEndpoints.seeYouLater, BiliEndpoints.historyList -> {
                    val later = path == BiliEndpoints.seeYouLater
                    if (later != (tab == MineTab.LATER) || owner != (if (later) "main" else "watch")) reject()
                    val first = requests.isEmpty()
                    if (!later && req.url.queryParameter("max") != (if (first) "0" else "170001")) reject()
                    requests += tab.route
                    if (first) """{"count":$count,"list":[$rows]}""" else """{"list":[]}"""
                }
                BiliEndpoints.ab2c, BiliEndpoints.pgcInfo, BiliEndpoints.pugvInfo -> {
                    if (owner != "watch") reject()
                    requests += (req.url.encodedQuery ?: reject())
                    when (path) {
                        BiliEndpoints.ab2c -> """[{"cid":111,"dimension":{"width":480,"height":360}},
                            {"cid":222,"dimension":{"width":1920,"height":1080,"rotate":1}}]"""
                        BiliEndpoints.pgcInfo -> """{"season_id":42,"episodes":[{"ep_id":12,"cid":120,"bvid":"BV12"}]}"""
                        else -> """{"season_id":5,"user_status":{"progress":{"last_ep_id":52}},"episodes":[
                            {"id":51,"aid":5,"cid":510},{"id":52,"aid":170001,"cid":520}]}"""
                    }
                }
                else -> reject()
            }
            Response.Builder().request(req).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                .body("""{"code":0,"$field":$data}""".toResponseBody()).build()
        }.build()
        withIsolatedAppGraph(client) { graph ->
            graph.settings.setAll(mapOf("mineTabs" to JsonArray(listOf(JsonPrimitive(tab.ordinal)))))
            graph.sessions.importAccounts("""{
                "100":{"type":[0],"accessKey":"main","cookies":{"SESSDATA":"fixture-main"}},
                "200":{"type":[1],"accessKey":"watch","cookies":{"SESSDATA":"fixture-watch"}}
            }""")
            try {
                compose.setContent {
                    PiliPlusTheme {
                        MineScreen(graph, navigate = { route, args -> visits += MineTarget(route, args) },
                            onNotice = { notices += it })
                    }
                }
                compose.waitUntil("Mine shelf", 10_000) {
                    compose.onAllNodesWithTag("mine-row-${tab.name}").fetchSemanticsNodes().isNotEmpty()
                }
                verify()
            } finally {
                compose.activityRule.scenario.close()
            }
        }
    }
}
