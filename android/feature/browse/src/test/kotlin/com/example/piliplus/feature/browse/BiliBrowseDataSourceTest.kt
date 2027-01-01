package com.example.piliplus.feature.browse

import com.example.piliplus.core.network.AnonymousSession
import com.example.piliplus.core.network.ApiException
import com.example.piliplus.core.network.AppSigner
import com.example.piliplus.core.network.BiliApiClient
import com.example.piliplus.core.network.BiliRepository
import com.example.piliplus.core.network.NetworkSession
import com.example.piliplus.core.network.WbiSigner
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.ArrayDeque
import java.util.Collections
import java.util.zip.GZIPOutputStream
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.FormBody
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class BiliBrowseDataSourceTest {
    private class Fixture(
        vararg bodies: String,
        preferences: BrowsePreferences = BrowsePreferences(),
        recommendLoggedIn: Boolean = false,
        mainLoggedIn: Boolean = true,
        recommendAccessKey: String? = if (recommendLoggedIn) "recommend-access-key" else null,
        responseEncoding: String = "",
        private val bodyForRequest: ((Request) -> String)? = null,
    ) {
        private val responses = ArrayDeque(bodies.toList())
        val requests: MutableList<Request> = Collections.synchronizedList(mutableListOf())
        var recommendExpirations = 0
            private set
        var mainExpirations = 0
            private set
        var recommendBuvid = if (recommendLoggedIn) "recommend-buvid" else "guest-buvid"
        val recommendSession = object : NetworkSession by AnonymousSession {
            override val accessKey: String? = recommendAccessKey
            override fun accessKeyFor(url: String): String? = accessKey
            override suspend fun buvidFor(url: String) = recommendBuvid
            override fun cookieHeader(url: String): String? =
                if (recommendLoggedIn) "DedeUserID=9001; SESSDATA=recommend-cookie; buvid=web; buvid3=other" else null
            override fun onAuthenticationExpired() { recommendExpirations++ }
        }
        val mainSession = object : NetworkSession by AnonymousSession {
            override val accessKey: String = "main-access-key"
            override fun accessKeyFor(url: String): String = accessKey
            override suspend fun buvidFor(url: String) = "main-buvid"
            override val csrf: String = "main-csrf"
            override fun csrfFor(url: String): String = csrf
            override fun cookieHeader(url: String): String? = if (mainLoggedIn) "DedeUserID=42; SESSDATA=main-cookie" else null
            override fun onAuthenticationExpired() { mainExpirations++ }
        }
        val heartbeatSession = object : NetworkSession by AnonymousSession {
            override fun cookieHeader(url: String): String = "DedeUserID=81; SESSDATA=heartbeat-cookie"
        }
        private val session = object : NetworkSession by AnonymousSession {
            override fun bind(url: String): NetworkSession =
                when (url.toHttpUrl().encodedPath) {
                    in RECOMMEND_PATHS -> recommendSession
                    "/x/player/pagelist", "/pgc/view/web/season" -> heartbeatSession
                    else -> mainSession
                }
        }
        private val client = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            requests += request
            val body = if (request.url.encodedPath == "/x/web-interface/nav") WBI_KEYS else
                bodyForRequest?.invoke(request) ?: synchronized(responses) { responses.removeFirst() }
            val bytes = body.toByteArray(Charsets.UTF_8)
            val payload = if (responseEncoding == "gzip") gzip(bytes) else bytes
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1)
                .code(200).message("OK")
                .header("Content-Encoding", responseEncoding)
                .body(payload.toResponseBody("application/json".toMediaType())).build()
        }.build()
        val source = BiliBrowseDataSource(BiliRepository(BiliApiClient(
            session = session, client = client, clock = { 1702204169L },
        )), preferenceProvider = { preferences }, clockSeconds = { 1702204169L })

        fun readerRequests() = requests.filter { it.url.encodedPath != "/x/web-interface/nav" }
    }

    private fun request(route: String, page: Int = 1, number: String? = null) = BrowseRequest(
        route, emptyMap(), number?.let { mapOf("number" to it) }.orEmpty(), page, emptyMap(), null,
    )

    private fun homeRequest(
        route: String, page: Int = 1, filters: Map<String, String> = emptyMap(),
        cursor: Map<String, String> = emptyMap(), mid: Long? = 42L,
    ) = BrowseRequest(route, emptyMap(), filters, page, cursor, mid)

    private fun assertQuery(sent: Request, expected: Map<String, String>, signature: String? = null) {
        val query = sent.url.queryParameterNames.filterNot { it in setOf("wts", "w_rid", "appkey", "ts", "sign", "access_key") }
            .associateWith { requireNotNull(sent.url.queryParameter(it)) }
        assertEquals(expected, query)
        if (signature != null) {
            assertNotNull(sent.url.queryParameter(signature))
            assertEquals("1702204169", sent.url.queryParameter(if (signature == "w_rid") "wts" else "ts"))
        } else {
            assertEquals(null, sent.url.queryParameter("w_rid"))
            assertEquals(null, sent.url.queryParameter("sign"))
        }
    }

    @Test fun preciousRetainsTheOriginalSignedRequestAccountAndPlaylistMetadata() = runBlocking {
        // Flutter video.dart popularPrecious: page_size=100, page, web_location=333.934.
        val fixture = Fixture("""{"code":0,"data":{"media_id":12345678901,"list":[$VIDEO]}}""")
        val page = fixture.source.load(request("popularPrecious", page = 3))
        val sent = fixture.readerRequests().single()
        assertEquals("/x/web-interface/popular/precious", sent.url.encodedPath)
        assertEquals("100", sent.url.queryParameter("page_size"))
        assertEquals("3", sent.url.queryParameter("page"))
        assertEquals("333.934", sent.url.queryParameter("web_location"))
        assertNotNull(sent.url.queryParameter("w_rid"))
        assertEquals("1702204169", sent.url.queryParameter("wts"))
        assertEquals(PC_USER_AGENT, sent.header("User-Agent"))
        assertEquals(null, sent.header("buvid"))
        assertEquals("https://www.bilibili.com", sent.header("Origin"))
        assertEquals("https://www.bilibili.com/v/popular/history", sent.header("Referer"))
        assertSame(fixture.recommendSession, sent.tag(NetworkSession::class.java))
        assertEquals(JsonPrimitive(12345678901L), page.header!!.raw["media_id"])
        assertEquals("BV1", page.items.single().arguments["bvid"])
        assertEquals(JsonPrimitive(42), page.items.single().raw["duration"])
        assertFalse(page.hasMore)
    }

    @Test fun weeklyKeepsTheFirstEditionSelectionAndRefreshDoesNotSwitchToANewEdition() = runBlocking {
        // PopularSeriesController loads editions once, selects first.number and retains selection.
        val fixture = Fixture(
            """{"code":0,"data":{"list":[{"number":31,"name":"第31期"},{"number":30,"name":"第30期"}]}}""",
            weeklyBody(31), weeklyBody(30), weeklyBody(30),
        )
        val first = fixture.source.load(request("/popularSeries"))
        val selected = fixture.source.load(request("popularWeekly", number = "30"))
        val refreshed = fixture.source.load(request("popularWeekly"))
        val sent = fixture.readerRequests()
        assertEquals(listOf(
            "/x/web-interface/popular/series/list", "/x/web-interface/popular/series/one",
            "/x/web-interface/popular/series/one", "/x/web-interface/popular/series/one",
        ), sent.map { it.url.encodedPath })
        assertEquals(listOf(null, "31", "30", "30"), sent.map { it.url.queryParameter("number") })
        assertEquals("https://www.bilibili.com/v/popular/weekly", sent.first().header("Referer"))
        assertEquals("https://www.bilibili.com/v/popular/weekly?num=31", sent[1].header("Referer"))
        assertEquals("https://www.bilibili.com/v/popular/weekly?num=30", sent.last().header("Referer"))
        sent.forEach {
            assertEquals("333.934", it.url.queryParameter("web_location"))
            assertNotNull(it.url.queryParameter("w_rid"))
            assertEquals(PC_USER_AGENT, it.header("User-Agent"))
            assertSame(fixture.recommendSession, it.tag(NetworkSession::class.java))
        }
        val firstHeader = requireNotNull(first.header)
        assertEquals("每周必看31", firstHeader.title)
        assertEquals("第31期", firstHeader.subtitle)
        assertEquals("每周五更新", firstHeader.content)
        assertEquals(JsonPrimitive(3100), firstHeader.raw.obj("config")["media_id"])
        assertEquals(2, firstHeader.raw.list("series_list").size)
        assertEquals("30", selected.header!!.arguments["number"])
        assertEquals("30", refreshed.header!!.arguments["number"])
        assertFalse(first.hasMore)
    }

    @Test fun emptyOrNullEditionsDoNotInventANumberAndReloadRetriesTheList() = runBlocking {
        // Flutter _getSeriesList returns Success(null), and onReload retries a missing/empty list.
        for (emptyData in listOf("""{"list":[]}""", "{}", "null")) {
            val fixture = Fixture(
                """{"code":0,"data":$emptyData}""",
                """{"code":0,"data":{"list":[{"number":31,"name":"第31期"}]}}""",
                weeklyBody(31),
            )
            assertTrue(fixture.source.load(request("popularWeekly")).items.isEmpty())
            val reloaded = fixture.source.load(request("popularWeekly"))
            assertEquals("31", reloaded.header!!.arguments["number"])
            assertEquals(2, fixture.readerRequests().count {
                it.url.encodedPath == "/x/web-interface/popular/series/list"
            })
        }
    }

    @Test fun malformedFirstEditionFailsWithoutCachingTheListOrFallingBack() = runBlocking {
        for (edition in listOf("""{"name":"缺少期数"}""", """{"number":"31"}""", """{"number":31.5}""")) {
            val fixture = Fixture(
                """{"code":0,"data":{"list":[$edition,{"number":30}]}}""",
                """{"code":0,"data":{"list":[{"number":32}]}}""",
                weeklyBody(32),
            )
            val failure = runCatching { fixture.source.load(request("popularWeekly")) }.exceptionOrNull()
            assertTrue(failure is ApiException)
            assertEquals("/x/web-interface/popular/series/list", fixture.readerRequests().single().url.encodedPath)

            val reloaded = fixture.source.load(request("popularWeekly"))
            val sent = fixture.readerRequests()
            assertEquals(listOf(
                "/x/web-interface/popular/series/list", "/x/web-interface/popular/series/list",
                "/x/web-interface/popular/series/one",
            ), sent.map { it.url.encodedPath })
            assertEquals(listOf(null, null, "32"), sent.map { it.url.queryParameter("number") })
            assertEquals("32", reloaded.header!!.arguments["number"])
        }
    }

    @Test fun weeklyEditionFailureRetriesTheSelectedNumberWithoutReloadingTheList() = runBlocking {
        val fixture = Fixture(
            """{"code":0,"data":{"list":[{"number":31},{"number":30}]}}""",
            """{"code":-500,"message":"单期请求失败"}""",
            weeklyBody(30),
        )
        val failure = runCatching { fixture.source.load(request("popularWeekly", number = "30")) }.exceptionOrNull()
        assertEquals(-500, (failure as? ApiException)?.code)

        val reloaded = fixture.source.load(request("popularWeekly"))
        val sent = fixture.readerRequests()
        assertEquals(listOf(
            "/x/web-interface/popular/series/list", "/x/web-interface/popular/series/one",
            "/x/web-interface/popular/series/one",
        ), sent.map { it.url.encodedPath })
        assertEquals(listOf(null, "30", "30"), sent.map { it.url.queryParameter("number") })
        val header = requireNotNull(reloaded.header)
        assertEquals("30", header.arguments["number"])
        assertEquals(listOf(JsonPrimitive(31), JsonPrimitive(30)), header.raw.list("series_list").map { it["number"] })
    }

    @Test fun sourceApiErrorsKeepTheirMessageAndPayload() = runBlocking {
        val fixture = Fixture("""{"code":-403,"message":"原始错误文字","data":null}""")
        val failure = runCatching { fixture.source.load(request("popularPrecious")) }.exceptionOrNull()
        assertTrue(failure is ApiException)
        failure as ApiException
        assertEquals(-403, failure.code)
        assertEquals("原始错误文字", failure.message)
        assertEquals(JsonPrimitive(-403), failure.payload!!["code"])
    }

    @Test fun malformedRequiredDataOrListCannotBecomeAnEmptySuccess() = runBlocking {
        for (data in listOf(
            "null", """{"list":"invalid"}""", """{"list":[null]}""",
            """{"media_id":"123","list":[]}""", """{"list":[{"aid":1}]}""",
        )) {
            val fixture = Fixture("""{"code":0,"data":$data}""")
            val failure = runCatching { fixture.source.load(request("popularPrecious")) }.exceptionOrNull()
            assertTrue(failure is ApiException)
        }
    }

    @Test fun signedTopicHeaderUsesRecommendationButCannotCancelAnotherAccountsFavorite() = runBlocking {
        val fixture = Fixture(
            """{"code":0,"data":{"top_details":{"topic_item":{"id":7,"name":"话题","is_fav":true,"is_like":true}}}}""",
            """{"code":0}""", recommendLoggedIn = true,
        )
        val request = request("topic").copy(arguments = mapOf("id" to "7"), currentMid = 42L)
        val header = fixture.source.loadSection("topicTop", request).items.single()
        val read = fixture.requests.single()
        assertQuery(read, mapOf("topic_id" to "7", "source" to "Web"), "sign")
        assertEquals("recommend-access-key", read.url.queryParameter("access_key"))
        assertEquals("9001", read.header("x-bili-mid"))
        assertEquals(null, read.header("Cookie"))
        assertFalse("is_like" in header.raw || "is_fav" in header.raw)
        fixture.source.perform(BrowseAction("favoriteTopic", "topic", request.arguments, header, currentMid = 42L))
        val write = fixture.requests.last()
        assertEquals("/x/topic/fav/sub/add", write.url.encodedPath)
        assertEquals("42", write.header("x-bili-mid"))
        val form = write.body as FormBody
        assertEquals("main-csrf", form.value((0 until form.size).first { form.name(it) == "csrf" }))
    }

    @Test fun unimplementedRoutesFailWithoutNetworkRequestsOrAdvertisedMutations() = runBlocking {
        val fixture = Fixture()
        val failure = runCatching { fixture.source.load(request("search")) }.exceptionOrNull()
        assertTrue(failure is UnsupportedOperationException)
        assertTrue(fixture.requests.isEmpty())
        assertEquals(setOf("addLater", "likeDynamic", "deleteDynamic", "publishDynamic", "vote", "createVote",
            "likeTopic", "favoriteTopic", "follow", "unfollow", "block", "unblock", "createGroup", "createFolder",
            "toggleFolderFavorite", "cleanFolder", "deleteFolder", "removeFavorite", "removeLater", "clearLater",
            "removeHistory", "removeViewedHistory", "clearHistory", "sendReply", "likeReply", "deleteReply",
            "sendMessage", "deleteSession", "deleteSystemNotice"), fixture.source.capabilities)
        assertTrue(runCatching { fixture.source.perform(BrowseAction("delete", "search", emptyMap())) }
            .exceptionOrNull() is UnsupportedOperationException)
    }

    @Test fun allSixHomeTabsLoadTheirBaselineReaderAndRetainCardDestinations() = runBlocking {
        val cases = listOf(
            Triple("liveHome", """{"code":0,"data":{"has_more":1,"card_list":[$LIVE_CARD]}}""", "live"),
            Triple("home", """{"code":0,"data":{"items":[$APP_VIDEO]}}""", "video"),
            Triple("hot", """{"code":0,"data":{"list":[$VIDEO]}}""", "video"),
            Triple("rank", """{"code":0,"data":{"list":[$VIDEO]}}""", "video"),
            Triple("bangumi", """{"code":0,"data":{"list":[$SEASON]}}""", "video"),
            Triple("cinema", """{"code":0,"data":{"list":[$SEASON]}}""", "video"),
        )
        for ((route, body, destination) in cases) {
            val fixture = Fixture(body)
            val page = fixture.source.load(homeRequest(route))
            assertEquals(destination, page.items.single().destination)
            assertSame(fixture.recommendSession, fixture.readerRequests().single().tag(BrowseRequestAccount::class.java)?.session)
        }
    }

    @Test fun webRecommendationUsesV8WbiParametersAndZeroBasedFreshIndex() = runBlocking {
        val fixture = Fixture(
            """{"code":0,"data":{"item":[$WEB_VIDEO]}}""",
            """{"code":0,"data":{"item":[]}}""",
            preferences = BrowsePreferences(recommendSource = BrowseRecommendSource.WEB),
        )
        assertEquals("BV1", fixture.source.load(homeRequest("rcmd", page = 3)).items.single().id)
        val empty = fixture.source.load(homeRequest("home"))
        val sent = fixture.readerRequests()
        assertEquals("/x/web-interface/wbi/index/top/feed/rcmd", sent.first().url.encodedPath)
        assertQuery(sent.first(), mapOf(
            "version" to "1", "feed_version" to "V8", "homepage_ver" to "1",
            "ps" to "20", "fresh_idx" to "2", "brush" to "2", "fresh_type" to "4",
        ), "w_rid")
        assertWbiSignature(sent.first())
        assertEquals("0", sent.last().url.queryParameter("fresh_idx"))
        assertEquals("Dart/3.6 (dart:io)", sent.first().header("User-Agent"))
        assertEquals("https://www.bilibili.com", sent.first().header("Referer"))
        assertEquals(null, sent.first().header("Origin"))
        assertEquals("br,gzip", sent.first().header("Accept-Encoding"))
        assertTrue(empty.hasMore)
        assertTrue(empty.endless)
    }

    @Test fun desktopRecommendationUsesV1OfficialGridParametersForInitialRefreshAndMore() = runBlocking {
        val fixture = Fixture(*Array(3) { """{"code":0,"data":{"item":[]}}""" },
            preferences = BrowsePreferences(recommendSource = BrowseRecommendSource.DESKTOP))
        fixture.source.load(homeRequest("home"))
        fixture.source.load(homeRequest("home", page = 2))
        fixture.source.load(homeRequest("home"))
        val sent = fixture.readerRequests()
        assertEquals(listOf("0", "1", "0"), sent.map { it.url.queryParameter("fresh_idx") })
        assertEquals(listOf("0", "4", "0"), sent.map { it.url.queryParameter("fresh_type") })
        assertQuery(sent[1], mapOf(
            "plat" to "1", "feed_version" to "V1", "ps" to "30", "fresh_idx" to "1", "fresh_type" to "4",
            "x_num" to "3", "y_num" to "4", "pc_wx_install" to "0", "pc_wx_gm_install" to "0",
        ), "w_rid")
    }

    @Test fun appRecommendationSignsAllBaselineParametersWithTheRecommendRoleTokenAndHeaders() = runBlocking {
        val fixture = Fixture("""{"code":0,"data":{"items":[$APP_VIDEO]}}""",
            """{"code":0,"data":{"items":[]}}""", recommendLoggedIn = true)
        val page = fixture.source.load(homeRequest("home"))
        fixture.source.load(homeRequest("home", page = 4))
        val sent = fixture.readerRequests().first()
        assertEquals("app.bilibili.com", sent.url.host)
        assertEquals("/x/v2/feed/index", sent.url.encodedPath)
        assertQuery(sent, mapOf(
            "build" to "8430300", "c_locale" to "zh_CN", "channel" to "master", "column" to "2",
            "device" to "phone", "device_name" to "android", "device_type" to "0", "disable_rcmd" to "0",
            "flush" to "8", "fnval" to "976", "fnver" to "0", "force_host" to "2", "fourk" to "1",
            "guidance" to "1", "https_url_req" to "1", "idx" to "0", "mobi_app" to "android_i",
            "network" to "wifi", "platform" to "android", "player_net" to "1", "pull" to "true",
            "qn" to "32", "recsys_mode" to "0", "s_locale" to "zh_CN", "splash_id" to "",
            "statistics" to STATISTICS_APP, "voice_balance" to "0",
        ), "sign")
        assertEquals("recommend-access-key", sent.url.queryParameter("access_key"))
        assertEquals("dfca71928277209b", sent.url.queryParameter("appkey"))
        assertAppSignature(sent)
        assertEquals("3", fixture.readerRequests().last().url.queryParameter("idx"))
        assertEquals("false", fixture.readerRequests().last().url.queryParameter("pull"))
        assertEquals("recommend-buvid", sent.header("buvid"))
        assertEquals("9001", sent.header("x-bili-mid"))
        assertEquals(APP_USER_AGENT, sent.header("User-Agent"))
        assertEquals(null, sent.header("Origin"))
        assertEquals(null, sent.header("Cookie"))
        assertEquals(null, sent.tag(NetworkSession::class.java)?.cookieHeader(sent.url.toString()))
        assertAppHeaders(sent)
        assertEquals("170001", page.items.single().arguments["aid"])
        assertEquals("BV17x411w7KC", page.items.single().arguments["bvid"])
        assertEquals(42L, page.items.single().metadata.durationSeconds)
    }

    @Test fun anonymousRecommendationNeverBorrowsTheMainAccountsAccessKey() = runBlocking {
        val fixture = Fixture("""{"code":0,"data":{"items":[]}}""")
        fixture.source.load(homeRequest("home", mid = 42))
        val sent = fixture.readerRequests().single()
        assertEquals(null, sent.url.queryParameter("access_key"))
        assertEquals(null, sent.header("x-bili-mid"))
        assertEquals("guest-buvid", sent.header("buvid"))
        assertSame(fixture.recommendSession, sent.tag(BrowseRequestAccount::class.java)?.session)
    }

    @Test fun appRecommendationReadsEditsAndPreservesAnExplicitEmptyDeviceId() = runBlocking {
        val response = """{"code":0,"data":{"items":[]}}"""
        val fixture = Fixture(response, response, recommendLoggedIn = true)
        fixture.recommendBuvid = ""
        fixture.source.load(homeRequest("home"))
        fixture.recommendBuvid = "edited"
        fixture.source.load(homeRequest("home", page = 2))
        assertEquals(listOf("", "edited"), fixture.readerRequests().map { it.header("buvid") })
    }

    @Test fun emptyAccessKeyIsOmittedForAppRecommendationButRetainedByTheLiveReader() = runBlocking {
        val app = Fixture("""{"code":0,"data":{"items":[]}}""", recommendAccessKey = "")
        app.source.load(homeRequest("home"))
        assertEquals(null, app.readerRequests().single().url.queryParameter("access_key"))
        val live = Fixture("""{"code":0,"data":{"card_list":[]}}""", recommendAccessKey = "")
        live.source.load(homeRequest("liveHome"))
        assertEquals("", live.readerRequests().single().url.queryParameter("access_key"))
    }

    @Test fun hotUsesUnsignedPnPsAndContinuesAfterASparseFilteredPage() = runBlocking {
        val fixture = Fixture("""{"code":0,"data":{"no_more":true,"list":[$VIDEO]}}""",
            """{"code":0,"data":{"list":[]}}""")
        assertTrue(fixture.source.load(homeRequest("hot", page = 2)).hasMore)
        assertFalse(fixture.source.load(homeRequest("hot", page = 3)).hasMore)
        val sent = fixture.readerRequests().first()
        assertEquals("/x/web-interface/popular", sent.url.encodedPath)
        assertQuery(sent, mapOf("pn" to "2", "ps" to "20"))
        assertEquals("Dart/3.6 (dart:io)", sent.header("User-Agent"))
    }

    @Test fun everyRankAndZoneCategoryUsesItsExactEndpointParametersEnvelopeAndSigning() = runBlocking {
        for (tab in BrowseRankTab.entries) {
            val field = if (tab.seasonType == 1) "result" else "data"
            val item = if (tab.rid != null) VIDEO else PGC_RANK
            val fixture = Fixture("""{"code":0,"$field":{"list":[$item]}}""", recommendLoggedIn = true)
            val page = fixture.source.load(homeRequest("zone", filters = tab.arguments))
            val sent = fixture.readerRequests().single()
            assertEquals(when {
                tab.rid != null -> "/x/web-interface/ranking/v2"
                tab.seasonType == 1 -> "/pgc/web/rank/list"
                else -> "/pgc/season/rank/web/list"
            }, sent.url.encodedPath)
            assertQuery(sent, if (tab.rid != null) mapOf("rid" to tab.rid.toString(), "type" to "all")
                else mapOf("day" to "3", "season_type" to tab.seasonType.toString()), "w_rid")
            assertWbiSignature(sent)
            assertSame(fixture.recommendSession, sent.tag(NetworkSession::class.java))
            assertEquals("9001", sent.header("x-bili-mid"))
            assertEquals(if (tab.rid != null) BrowseKind.Video else BrowseKind.Season, page.items.single().kind)
            assertFalse(page.hasMore)
        }
    }

    @Test fun pgcRankReadsOnlyItsBaselineEnvelopeAndPermitsANullList() = runBlocking {
        for ((season, field) in listOf(1 to "result", 4 to "data")) {
            val wrong = if (field == "data") "result" else "data"
            val fixture = Fixture("""{"code":0,"$field":null,"$wrong":{"list":[$PGC_RANK]}}""")
            assertTrue(fixture.source.load(homeRequest("zone", filters = mapOf("season_type" to season.toString()))).items.isEmpty())
        }
        val fixture = Fixture("""{"code":0,"result":{"list":"invalid"}}""")
        assertTrue(runCatching {
            fixture.source.load(homeRequest("zone", filters = mapOf("season_type" to "1")))
        }.exceptionOrNull() is ApiException)
    }

    @Test fun bangumiAndCinemaUseTheSameHomeIndexWithOnlyCinemaIndexType102() = runBlocking {
        for (route in listOf("bangumi", "cinema")) {
            val fixture = Fixture("""{"code":0,"data":{"has_next":0,"list":[$SEASON]}}""")
            val page = fixture.source.load(homeRequest(route, page = 3))
            val sent = fixture.readerRequests().single()
            assertEquals("/pgc/season/index/result", sent.url.encodedPath)
            val expected = mapOf(
                "st" to "1", "order" to "3", "season_version" to "-1", "spoken_language_type" to "-1",
                "area" to "-1", "is_finish" to "-1", "copyright" to "-1", "season_status" to "-1",
                "season_month" to "-1", "year" to "-1", "style_id" to "-1", "sort" to "0",
                "season_type" to "1", "pagesize" to "20", "type" to "1", "page" to "3",
            ) + if (route == "cinema") mapOf("index_type" to "102") else emptyMap()
            assertQuery(sent, expected)
            assertTrue(page.hasMore)
            assertEquals("10", page.items.single().arguments["seasonId"])
            assertEquals("会员", page.items.single().metadata.badge)
        }
    }

    @Test fun liveFeedUsesSignedAppParametersAndRecommendationLoginForRelationPage() = runBlocking {
        for (loggedIn in listOf(false, true)) {
            val fixture = Fixture("""{"code":0,"data":{"has_more":0,"card_list":[$LIVE_CARD]}}""",
                recommendLoggedIn = loggedIn)
            val page = fixture.source.load(homeRequest("live", page = 1))
            val sent = fixture.readerRequests().single()
            assertEquals("api.live.bilibili.com", sent.url.host)
            assertEquals("/xlive/app-interface/v2/index/feed", sent.url.encodedPath)
            assertQuery(sent, liveParameters(1) + if (loggedIn) mapOf("relation_page" to "1") else emptyMap(), "sign")
            assertEquals(if (loggedIn) "recommend-access-key" else null, sent.url.queryParameter("access_key"))
            assertEquals(LIVE_USER_AGENT, sent.header("User-Agent"))
            assertEquals(if (loggedIn) "recommend-buvid" else "guest-buvid", sent.header("buvid"))
            assertEquals(if (loggedIn) "WFQBRw" else "", sent.header("x-bili-aurora-eid"))
            assertAppHeaders(sent)
            assertAppSignature(sent)
            assertEquals(null, sent.header("Origin"))
            val expectedCookie = if (loggedIn) "DedeUserID=9001; SESSDATA=recommend-cookie; buvid=web; buvid3=other" else ""
            assertEquals(expectedCookie, sent.header("Cookie"))
            assertSame(fixture.recommendSession, sent.tag(NetworkSession::class.java))
            assertFalse(page.hasMore)
            assertEquals("11", page.items.single().arguments["roomId"])
            assertEquals("1.2万人看过", page.items.single().metadata.watchedText)
        }
    }

    @Test fun liveAreaUsesTheSecondListAndPreservesServerCountTagsAndSortType() = runBlocking {
        val fixture = Fixture("""{"code":0,"data":{"count":2,"list":[$LIVE_ROOM],"new_tags":[{"name":"推荐","sort_type":"online"}]}}""",
            """{"code":0,"data":{"list":[$LIVE_ROOM]}}""", recommendLoggedIn = true)
        val filters = mapOf("area_id" to "86", "parent_area_id" to "2", "sort_type" to "online")
        val first = fixture.source.load(homeRequest("liveHome", filters = filters))
        val next = fixture.source.load(homeRequest("liveHome", page = 2, filters = filters, cursor = first.cursor))
        val sent = fixture.readerRequests().first()
        assertEquals("/xlive/app-interface/v2/second/getList", sent.url.encodedPath)
        assertEquals("recommend-buvid", sent.header("buvid"))
        assertQuery(sent, liveParameters(1) + mapOf(
            "area_id" to "86", "parent_area_id" to "2", "module_select" to "0", "page_size" to "20",
            "qn" to "0", "sort_type" to "online", "tag_version" to "1",
        ), "sign")
        assertEquals("online", first.sections.single().filters.single().values["sort_type"])
        assertTrue(first.hasMore)
        assertFalse(next.hasMore)
        assertEquals(mapOf("count" to "2", "loaded" to "2"), next.cursor)
    }

    @Test fun liveAreaTopRefreshAddsModuleSelectOnlyToTheFeedRequest() = runBlocking {
        val fixture = Fixture("""{"code":0,"data":{"card_list":[]}}""")
        val section = fixture.source.loadSection("liveTop", homeRequest("liveHome",
            filters = mapOf("area_id" to "0", "parent_area_id" to "9")))
        val sent = fixture.readerRequests().single()
        assertQuery(sent, liveParameters(1) + mapOf("module_select" to "1"), "sign")
        assertEquals(14, section.filters.size)
        assertEquals("虚拟主播", section.filters[1].label)
        assertEquals(null, sent.url.queryParameter("area_id"))
    }

    @Test fun pgcFollowUsesTheMainRoleAndTheActualCurrentMidWithNoInventedPageSize() = runBlocking {
        for ((route, type) in listOf("bangumi" to "1", "cinema" to "2")) {
            val fixture = Fixture("""{"code":0,"data":{"total":3,"list":[$SEASON]}}""")
            val section = fixture.source.loadSection("pgcFollow", homeRequest(route, page = 2,
                cursor = mapOf("loaded" to "1"), mid = 42))
            val sent = fixture.readerRequests().single()
            assertEquals("/x/space/bangumi/follow/list", sent.url.encodedPath)
            assertQuery(sent, mapOf("vmid" to "42", "type" to type, "pn" to "2"))
            assertSame(fixture.mainSession, sent.tag(NetworkSession::class.java))
            assertTrue(section.hasMore)
            assertEquals(if (type == "1") "最近追番" else "最近追剧", section.title)
        }
    }

    @Test fun pgcTimelineRequestsTypesOneAndFourAndMergesMatchingDatesWithoutWbi() = runBlocking {
        val fixture = Fixture(bodyForRequest = { sent ->
            val type = sent.url.queryParameter("types")
            """{"code":0,"result":[{"date":"12-22","date_ts":1,"day_of_week":2,"is_today":1,"episodes":[{"season_id":$type,"episode_id":$type,"title":"$type"}]}]}"""
        })
        val section = fixture.source.loadSection("pgcTimeline", homeRequest("bangumi"))
        assertEquals(setOf("1", "4"), fixture.readerRequests().map { it.url.queryParameter("types") }.toSet())
        fixture.readerRequests().forEach {
            assertEquals("/pgc/web/timeline", it.url.encodedPath)
            assertQuery(it, mapOf("types" to requireNotNull(it.url.queryParameter("types")), "before" to "6", "after" to "6"))
            assertSame(fixture.mainSession, it.tag(NetworkSession::class.java))
        }
        assertEquals(listOf("1", "4"), section.timeline.single().episodes.map { it.title })
    }

    @Test fun pgcTimelineKeepsTheSuccessfulTypeWhenTheOtherApiFails() = runBlocking {
        val fixture = Fixture(bodyForRequest = { sent ->
            if (sent.url.queryParameter("types") == "1") """{"code":-400,"message":"bangumi failed"}"""
            else """{"code":0,"result":[{"date":"12-22","date_ts":1,"episodes":[{"season_id":4,"title":"国创"}]}]}"""
        })
        assertEquals("国创", fixture.source.loadSection("pgcTimeline", homeRequest("bangumi"))
            .timeline.single().episodes.single().title)
    }

    @Test fun sectionGatesFollowLoginAndTheBangumiTimelinePreference() {
        val fixture = Fixture(preferences = BrowsePreferences(showPgcTimeline = false))
        assertEquals(emptyList<String>(), fixture.source.sectionIds(homeRequest("bangumi", mid = null)))
        assertEquals(listOf("pgcFollow"), fixture.source.sectionIds(homeRequest("bangumi")))
        assertEquals(listOf("pgcFollow"), fixture.source.sectionIds(homeRequest("cinema")))
        assertTrue(fixture.requests.isEmpty())
        val guest = Fixture(mainLoggedIn = false, recommendLoggedIn = true)
        assertEquals(listOf("pgcTimeline"), guest.source.sectionIds(homeRequest("bangumi")))
        assertTrue(guest.source.sectionIds(homeRequest("cinema")).isEmpty())
    }

    @Test fun malformedHomeDataCannotBecomeASuccessfulEmptyFeed() = runBlocking {
        for ((route, data) in listOf(
            "home" to """{"items":"invalid"}""",
            "hot" to """{"list":[{"aid":1}]}""",
            "bangumi" to """{"list":[null]}""",
            "liveHome" to """{"card_list":"invalid"}""",
            "cinema" to "null",
        )) {
            val fixture = Fixture("""{"code":0,"data":$data}""")
            assertTrue("$route must reject malformed data",
                runCatching { fixture.source.load(homeRequest(route)) }.exceptionOrNull() is ApiException)
        }
    }

    @Test fun invalidRecommendationOrRankFiltersFailBeforeAnyRequest() = runBlocking {
        for (request in listOf(
            homeRequest("home", filters = mapOf("source" to "unknown")),
            homeRequest("zone", filters = mapOf("rid" to "not-a-number")),
            homeRequest("zone", filters = mapOf("season_type" to "9")),
        )) {
            val fixture = Fixture()
            assertTrue(runCatching { fixture.source.load(request) }.exceptionOrNull() is IllegalArgumentException)
            assertTrue(fixture.requests.isEmpty())
        }
    }

    @Test fun seasonNavigationUsesTheHeartbeatRoleAndProgressEpisodeWithCanonicalHostEpId() = runBlocking {
        val fixture = Fixture("""{"code":0,"result":{"season_id":10,"user_status":{"progress":{"last_ep_id":12}},"episodes":[
            {"ep_id":11,"cid":111,"bvid":"BV11","title":"第一话"},
            {"ep_id":12,"cid":112,"bvid":"BV12","title":"第二话","cover":"https://example.com/ep.jpg"}]}}""")
        val target = fixture.source.resolveDestination(BrowseItem("10", "番剧", kind = BrowseKind.Season,
            destination = "video", arguments = mapOf("seasonId" to "10")), 42L)
        val sent = fixture.readerRequests().single()
        assertEquals("/pgc/view/web/season", sent.url.encodedPath)
        assertQuery(sent, mapOf("season_id" to "10"))
        assertSame(fixture.heartbeatSession, sent.tag(NetworkSession::class.java))
        assertEquals("81", sent.header("x-bili-mid"))
        assertEquals("12", target!!.second["epId"])
        assertEquals("112", target.second["cid"])
        assertEquals("BV12", target.second["bvid"])
        assertEquals("第二话", target.second["title"])
    }

    @Test fun explicitPgcEpisodeWinsOverProgressAndSectionsAreTheFallback() = runBlocking {
        val fixture = Fixture("""{"code":0,"result":{"season_id":10,"user_status":{"progress":{"last_ep_id":11}},
            "episodes":[{"ep_id":11,"cid":111,"bvid":"BV11"}],
            "section":[{"episodes":[{"ep_id":12,"cid":112,"bvid":"BV12"}]}]}}""")
        val target = fixture.source.resolveDestination(BrowseItem("12", "番剧", destination = "video",
            arguments = mapOf("epid" to "12")), null)
        assertQuery(fixture.readerRequests().single(), mapOf("ep_id" to "12"))
        assertEquals("12", target!!.second["epId"])
        assertEquals("BV12", target.second["bvid"])
    }

    @Test fun missingVideoCidUsesTheBaselineUnsignedPagelistInsteadOfInventingAnId() = runBlocking {
        val fixture = Fixture("""{"code":0,"data":[{"cid":123}]}""")
        val target = fixture.source.resolveDestination(BrowseItem("170001", "视频", cover = "https://example.com/cover.jpg",
            destination = "video", arguments = mapOf("aid" to "170001")), null)
        val sent = fixture.readerRequests().single()
        assertEquals("/x/player/pagelist", sent.url.encodedPath)
        assertQuery(sent, mapOf("aid" to "170001", "bvid" to "BV17x411w7KC"))
        assertSame(fixture.heartbeatSession, sent.tag(NetworkSession::class.java))
        assertEquals("123", target!!.second["cid"])
        assertEquals("视频", target.second["title"])
        val empty = Fixture("""{"code":0,"data":[]}""")
        assertEquals(null, empty.source.resolveDestination(BrowseItem("1", "失效", destination = "video",
            arguments = mapOf("aid" to "1")), null))
    }

    @Test fun alreadyResolvedVideosAndLiveOrWebDestinationsDoNotMakeExtraRequests() = runBlocking {
        val fixture = Fixture()
        val video = BrowseItem("BV1", "视频", destination = "video", arguments = mapOf("bvid" to "BV1", "cid" to "2"))
        assertEquals("2", fixture.source.resolveDestination(video, null)!!.second["cid"])
        val live = BrowseItem("1", "直播", destination = "live", arguments = mapOf("roomId" to "1"))
        assertEquals("live" to live.arguments, fixture.source.resolveDestination(live, null))
        assertTrue(fixture.requests.isEmpty())
    }

    @Test fun favoriteFolderActionsRequireTheBoundMainAccount() = runBlocking {
        val fixture = Fixture(
            """{"code":0,"data":{"info":{"id":321,"mid":99,"fav_state":0},"medias":[]}}""",
            """{"code":0}""",
        )
        val args = mapOf("mediaId" to "321")
        val page = fixture.source.load(BrowseRequest("favoriteFolder", args, emptyMap(), 1, emptyMap(), 42L))
        val action = BrowseAction("toggleFolderFavorite", "favoriteFolder", args, page.header, currentMid = 42L)
        val guest = Fixture(mainLoggedIn = false)
        assertTrue(runCatching { guest.source.perform(action) }.exceptionOrNull() is IllegalArgumentException)
        assertTrue(guest.requests.isEmpty())
        assertTrue(runCatching { fixture.source.perform(action.copy(currentMid = 9001L)) }
            .exceptionOrNull() is IllegalArgumentException)
        assertEquals(1, fixture.readerRequests().size)

        assertEquals(BrowseActionResult("收藏成功", refresh = false), fixture.source.perform(action))
        val sent = fixture.readerRequests().last()
        assertSame(fixture.mainSession, sent.tag(NetworkSession::class.java))
        assertEquals("DedeUserID=42; SESSDATA=main-cookie", sent.header("Cookie"))
        val body = sent.body as FormBody
        assertEquals(mapOf("media_id" to "321", "csrf" to "main-csrf"),
            (0 until body.size).associate { body.name(it) to body.value(it) })
    }

    @Test fun coverWatchLaterKeepsTheMainRoleExactFormAndServerConfirmation() = runBlocking {
        val fixture = Fixture("""{"code":0,"data":null}""")
        val result = fixture.source.perform(BrowseAction("addLater", "home", emptyMap(),
            BrowseItem("BV1", "视频", arguments = mapOf("bvid" to "BV1")), currentMid = 42L))
        val sent = fixture.readerRequests().single()
        assertEquals("/x/v2/history/toview/add", sent.url.encodedPath)
        assertEquals("POST", sent.method)
        val body = sent.body as FormBody
        assertEquals(mapOf("bvid" to "BV1", "csrf" to "main-csrf"),
            (0 until body.size).associate { body.name(it) to body.value(it) })
        assertSame(fixture.mainSession, sent.tag(NetworkSession::class.java))
        assertEquals(null, sent.header("Origin"))
        assertEquals("yeah！稍后再看", result.message)
        assertFalse(result.refresh)
        val rejected = Fixture("""{"code":-101,"message":"账号未登录"}""")
        assertTrue(runCatching { rejected.source.perform(BrowseAction("addLater", "home", emptyMap(),
            BrowseItem("BV1", "视频", arguments = mapOf("bvid" to "BV1")))) }.exceptionOrNull() is ApiException)
    }

    @Test fun compressedBrowseResponsesAreDecodedWithoutChangingTheBaselineAcceptEncoding() = runBlocking {
        val bytes = "原始 UTF-8 JSON".toByteArray(Charsets.UTF_8)
        assertArrayEquals(bytes, decodeBrowseResponse(bytes, "identity"))
        assertArrayEquals(bytes, decodeBrowseResponse(gzip(bytes), "gzip"))
        assertArrayEquals(bytes, decodeBrowseResponse(gzip(gzip(bytes)), "gzip,gzip"))
        assertTrue(runCatching { decodeBrowseResponse(bytes, "deflate") }.exceptionOrNull() is IOException)
        val fixture = Fixture("""{"code":0,"data":{"list":[$VIDEO]}}""", responseEncoding = "gzip")
        assertEquals("真实视频", fixture.source.load(homeRequest("hot")).items.single().title)
        assertEquals("br,gzip", fixture.readerRequests().single().header("Accept-Encoding"))
    }

    @Test fun malformedEnvelopeStatusAndJsonNeverBecomeASuccessfulEmptyHomePage() = runBlocking {
        for (body in listOf("not json", "[]", "{}", """{"code":"0","data":{"list":[]}}""",
                """{"code":0.5,"data":{"list":[]}}""", """{"code":true,"data":{"list":[]}}""")) {
            val fixture = Fixture(body)
            assertTrue(runCatching { fixture.source.load(homeRequest("hot")) }.exceptionOrNull() is ApiException)
        }
    }

    @Test fun authenticationExpiryIsReportedOnlyToTheReadersCapturedAccountRole() = runBlocking {
        val fixture = Fixture("""{"code":-101,"message":"推荐账号过期"}""",
            """{"code":-101,"message":"主账号过期"}""", recommendLoggedIn = true)
        assertTrue(runCatching { fixture.source.load(homeRequest("home")) }.exceptionOrNull() is ApiException)
        assertEquals(1, fixture.recommendExpirations)
        assertEquals(0, fixture.mainExpirations)
        assertTrue(runCatching { fixture.source.perform(BrowseAction("addLater", "home", emptyMap(),
            BrowseItem("BV1", "视频", arguments = mapOf("bvid" to "BV1")))) }.exceptionOrNull() is ApiException)
        assertEquals(1, fixture.recommendExpirations)
        assertEquals(1, fixture.mainExpirations)
    }

    @Test fun followedPgcRejectsARequestedMidThatIsNotTheBoundMainAccount() = runBlocking {
        val fixture = Fixture(recommendLoggedIn = true)
        assertEquals(listOf("pgcTimeline"), fixture.source.sectionIds(homeRequest("bangumi", mid = 9001)))
        assertTrue(runCatching { fixture.source.loadSection("pgcFollow", homeRequest("bangumi", mid = 9001)) }
            .exceptionOrNull() is IllegalArgumentException)
        assertTrue(fixture.requests.isEmpty())
    }

    private fun assertAppSignature(sent: Request) {
        val values = sent.url.queryParameterNames.filterNot { it in setOf("sign", "appkey", "ts") }
            .associateWith { sent.url.queryParameter(it) }
        assertEquals(AppSigner.sign(values, 1702204169L)["sign"], sent.url.queryParameter("sign"))
    }

    private fun assertWbiSignature(sent: Request) {
        val values = sent.url.queryParameterNames.filterNot { it in setOf("w_rid", "wts") }
            .associateWith { sent.url.queryParameter(it) }
        val key = WbiSigner.mixinKey("7cd084941338484aae1ad9425b84077c", "4932caff0ff746eab6f01bf08b70ac45")
        assertEquals(WbiSigner.sign(values, key, 1702204169L)["w_rid"], sent.url.queryParameter("w_rid"))
    }

    private fun assertAppHeaders(sent: Request) {
        assertEquals("1".repeat(64), sent.header("fp_local"))
        assertEquals("1".repeat(64), sent.header("fp_remote"))
        assertEquals("11111111", sent.header("session_id"))
        assertEquals("prod", sent.header("env"))
        // Flutter's bound account headers override android/android_hd on the actual wire.
        assertEquals("android64", sent.header("app-key"))
        assertEquals("sh001", sent.header("x-bili-aurora-zone"))
        assertEquals("cronet", sent.header("bili-http-engine"))
        assertEquals("11111111111111111111111111111111:1111111111111111:0:0", sent.header("x-bili-trace-id"))
    }

    private companion object {
        fun gzip(bytes: ByteArray): ByteArray = ByteArrayOutputStream().let { output ->
            GZIPOutputStream(output).use { it.write(bytes) }
            output.toByteArray()
        }
        val RECOMMEND_PATHS = setOf(
            "/x/topic/web/details/top", "/x/polymer/web-dynamic/v1/feed/topic",
            "/x/web-interface/popular/series/list", "/x/web-interface/popular/series/one",
            "/x/web-interface/popular/precious", "/x/web-interface/popular",
            "/x/web-interface/wbi/index/top/feed/rcmd", "/x/v2/feed/index", "/x/web-interface/ranking/v2",
            "/pgc/web/rank/list", "/pgc/season/rank/web/list", "/pgc/season/index/result",
            "/xlive/app-interface/v2/index/feed", "/xlive/app-interface/v2/second/getList",
        )
        const val PC_USER_AGENT = "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) " +
            "AppleWebKit/605.1.15 (KHTML, like Gecko) Version/15.2 Safari/605.1.15"
        const val VIDEO = """{"aid":1,"bvid":"BV1","cid":2,"title":"真实视频","pic":"https://example.com/cover.jpg","duration":42,"owner":{"mid":3,"name":"UP"},"stat":{"view":100,"like":5}}"""
        const val WEB_VIDEO = """{"goto":"av","id":1,"bvid":"BV1","cid":2,"title":"真实推荐","pic":"https://example.com/cover.jpg","duration":42,"owner":{"mid":3,"name":"UP"},"stat":{"view":100,"danmaku":5}}"""
        const val APP_VIDEO = """{"card_goto":"av","can_play":1,"param":"170001","title":"真实推荐","cover":"https://example.com/cover.jpg","player_args":{"aid":170001,"cid":2,"duration":42},"args":{"up_id":3,"up_name":"UP"},"cover_left_text_1":"1.2万","cover_left_text_2":"5"}"""
        const val SEASON = """{"season_id":10,"title":"番剧","cover":"https://example.com/cover.jpg","badge":"会员","index_show":"更新至第3话"}"""
        const val PGC_RANK = """{"season_id":10,"title":"排行番剧","cover":"https://example.com/cover.jpg","url":"https://www.bilibili.com/bangumi/play/ss10","new_ep":{"id":11,"index_show":"更新至第3话"},"stat":{"view":100,"follow":8}}"""
        const val LIVE_ROOM = """{"roomid":11,"uid":3,"uname":"主播","title":"直播","cover":"https://example.com/live.jpg","area_name":"游戏","watched_show":{"text_large":"1.2万人看过"}}"""
        const val LIVE_CARD = """{"card_type":"small_card_v1","card_data":{"small_card_v1":$LIVE_ROOM}}"""
        const val STATISTICS_APP = """{"appId":1,"platform":3,"version":"8.43.0","abtest":""}"""
        const val APP_USER_AGENT = "Mozilla/5.0 BiliDroid/2.0.1 (bbcallen@gmail.com) os/android " +
            "model/android_hd mobi_app/android_hd build/2001100 channel/master innerVer/2001100 osVer/15 network/2"
        const val LIVE_USER_AGENT = "Mozilla/5.0 BiliDroid/8.43.0 (bbcallen@gmail.com) os/android " +
            "model/android mobi_app/android build/8430300 channel/master innerVer/8430300 osVer/15 network/2"
        const val WBI_KEYS = """{"code":0,"data":{"wbi_img":{"img_url":"https://i0.hdslb.com/bfs/wbi/7cd084941338484aae1ad9425b84077c.png","sub_url":"https://i0.hdslb.com/bfs/wbi/4932caff0ff746eab6f01bf08b70ac45.png"}}}"""
        fun liveParameters(page: Int) = mapOf(
            "actionKey" to "appkey", "channel" to "master", "build" to "8430300", "version" to "8.43.0",
            "c_locale" to "zh_CN", "device" to "android", "device_name" to "android", "device_type" to "0",
            "fnval" to "912", "disable_rcmd" to "0", "https_url_req" to "1", "mobi_app" to "android",
            "network" to "wifi", "page" to page.toString(), "platform" to "android", "s_locale" to "zh_CN",
            "scale" to "2", "statistics" to STATISTICS_APP,
        )
        fun weeklyBody(number: Int) =
            """{"code":0,"data":{"config":{"name":"每周必看$number","label":"第${number}期","media_id":${number * 100}},"reminder":"每周五更新","list":[$VIDEO]}}"""
    }
}
