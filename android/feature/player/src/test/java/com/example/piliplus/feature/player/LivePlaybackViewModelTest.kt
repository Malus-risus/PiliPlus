package com.example.piliplus.feature.player

import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.lifecycle.viewModelScope
import com.example.piliplus.core.data.Account
import com.example.piliplus.core.data.AccountRole
import com.example.piliplus.core.data.AppPreferences
import com.example.piliplus.core.network.BiliApiClient
import com.example.piliplus.core.network.BiliRepository
import com.example.piliplus.core.network.NetworkSession
import java.io.IOException
import java.net.URLDecoder
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import mockwebserver3.*
import okhttp3.Call
import okhttp3.Cookie
import okhttp3.EventListener
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import okio.ByteString.Companion.toByteString
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class LivePlaybackViewModelTest {
    private val main = Executors.newSingleThreadExecutor().asCoroutineDispatcher()
    private lateinit var server: MockWebServer
    private lateinit var transport: OkHttpClient
    private lateinit var model: LivePlaybackViewModel
    private val roles = MutableStateFlow<Map<AccountRole, Account?>>(emptyMap())
    private val requests = CopyOnWriteArrayList<String>()
    private val actions = Channel<RecordedRequest>(Channel.UNLIMITED)
    private val historyRequests = Channel<RecordedRequest>(Channel.UNLIMITED)
    private val tokenRequests = Channel<RecordedRequest>(Channel.UNLIMITED)
    private val cancelledTokens = Channel<Unit>(Channel.UNLIMITED)
    @Volatile private var holdTokens: CountDownLatch? = null
    @Volatile private var socketListener: WebSocketListener? = null
    private val upgrades = Channel<RecordedRequest>(Channel.UNLIMITED)
    @Volatile private var rejectBoth = false
    private val medalRequests = Channel<RecordedRequest>(Channel.UNLIMITED)
    private val cancelledSends = Channel<String>(Channel.UNLIMITED)
    private val releaseOldSend = CountDownLatch(1)
    @Volatile private var sendResponse: () -> String = { """{"code":0}""" }
    @Volatile private var likesResponse: () -> String = { """{"code":0}""" }
    @Volatile private var scHistory = """{"list":[]}"""
    private val viewerRequests = Channel<RecordedRequest>(Channel.UNLIMITED)
    @Volatile private var holdViewer: CountDownLatch? = null
    @Volatile private var viewerInfo = """{"shield_info":{"keyword_list":[],"shield_user_list":[]}}"""
    @Volatile private var userMedal = "{}"
    @Volatile private var metadataFailure = false
    @Volatile private var stopped = false

    @Before fun setUp() {
        Dispatchers.setMain(main)
        server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val target = request.requestLine.substringAfter(' ').substringBefore(' ')
                requests += target
                val path = server.url(target).encodedPath
                if (path == "/sub") {
                    upgrades.trySend(request)
                    if (request.headers["Test-Host"] == "first.invalid" || rejectBoth) return MockResponse.Builder().code(403).build()
                    return MockResponse.Builder().webSocketUpgrade(checkNotNull(socketListener)).build()
                }
                if (path == ENTRY_PATH) {
                    actions.trySend(request)
                    return MockResponse.Builder().body("""{"code":-500,"message":"History unavailable"}""").build()
                }
                if (path in setOf(SEND_PATH, SHIELD_PATH, REPORT_PATH, SC_REPORT_PATH, LIKE_PATH, WEAR_PATH)) {
                    val respond = if (path == LIKE_PATH) likesResponse else sendResponse
                    actions.trySend(request)
                    val body = if (path == SEND_PATH || path == LIKE_PATH) respond() else """{"code":0,"data":{}}"""
                    return MockResponse.Builder().addHeader("Content-Type", "application/json").body(body).build()
                }
                val data = when (path) {
                    "/x/web-interface/nav" -> """{"mid":0,"wbi_img":{"img_url":"https://i0.hdslb.com/bfs/wbi/7cd084941338484aae1ad9425b84077c.png","sub_url":"https://i0.hdslb.com/bfs/wbi/4932caff0ff746eab6f01bf08b70ac45.png"}}"""
                    "/xlive/web-room/v1/index/getH5InfoByRoom" -> {
                        if (metadataFailure) return MockResponse.Builder().body("""{"code":-404,"message":"Metadata unavailable"}""").build()
                        """{"room_info":{"room_id":99,"title":"Live","uid":71}}"""
                    }
                    "/xlive/web-room/v2/index/getRoomPlayInfo" -> """{"room_id":99,"live_status":${if (stopped) 0 else 1},"playurl_info":{"playurl":{"g_qn_desc":[{"qn":400,"desc":"服务器蓝光"}],"stream":[{"protocol_name":"http_hls","format":[{"format_name":"ts","codec":[{"codec_name":"avc","current_qn":400,"accept_qn":[10000,400],"base_url":"/live.m3u8","url_info":[{"host":"https://media.invalid","extra":""}]}]}]}]}}}"""
                    TOKEN_PATH -> {
                        tokenRequests.trySend(request)
                        holdTokens?.let { check(it.await(20, TimeUnit.SECONDS)) }
                        if (socketListener == null) """{"token":"","host_list":[]}""" else {
                            val key = request.headers["Cookie"]?.substringAfter("fixture-")
                            """{"token":"token-$key","host_list":[{"host":"first.invalid"},{"host":"chat.invalid","wss_port":443}]}"""
                        }
                    }
                    "/xlive/web-room/v1/index/getInfoByUser" -> {
                        val response = viewerInfo
                        val hold = holdViewer
                        viewerRequests.trySend(request)
                        hold?.let { check(it.await(20, TimeUnit.SECONDS)) }
                        response
                    }
                    "/xlive/app-ucenter/v1/fansMedal/user_medal_info" -> {
                        medalRequests.trySend(request)
                        userMedal
                    }
                    "/av/v1/SuperChat/getMessageList" -> {
                        historyRequests.trySend(request)
                        scHistory
                    }
                    "/xlive/web-room/v1/dM/gethistory" -> """{"room":[{"text":"原文 + &","user":{"uid":42,"base":{"name":"发送者"}},"id_str":"$RAW_DMID","dm_type":0,"check_info":{"ts":1730000000,"ct":"校验值"}}]}"""
                    else -> return MockResponse.Builder().code(404).body("Unexpected request").build()
                }
                return MockResponse.Builder().addHeader("Content-Type", "application/json").body("""{"code":0,"data":$data}""").build()
            }
        }
        server.start()
        transport = OkHttpClient.Builder().eventListener(object : EventListener() {
            override fun callFailed(call: Call, ioe: IOException) {
                if (call.isCanceled() && call.request().url.encodedPath == TOKEN_PATH) cancelledTokens.trySend(Unit)
                if (call.isCanceled() && call.request().url.encodedPath == SEND_PATH) {
                    cancelledSends.trySend(SEND_PATH)
                }
            }
        }).addInterceptor { chain ->
            val request = chain.request()
            val local = server.url("/")
            val url = request.url.newBuilder().scheme(local.scheme).host(local.host).port(local.port).build()
            chain.proceed(request.newBuilder().url(url).header("Test-Host", request.url.host).build())
        }.build()
        model = liveModel(BiliApiClient(client = transport, baseUrl = server.url("/").toString()))
    }

    private fun liveModel(api: BiliApiClient) = LivePlaybackViewModel(BiliRepository(api), roles) { _, key -> mainApi(key) }

    private suspend fun select(main: String?, mid: Long = 0, watch: String? = null) {
        roles.value = mapOf(
            AccountRole.MAIN to main?.let { Account(it, mid, it) },
            AccountRole.HEARTBEAT to watch?.let { Account(it, 200, it) },
        )
        withTimeout(5_000) { model.state.first { it.mainRoleKey == main && it.watchRoleKey == watch } }
    }

    @After fun tearDown() {
        try {
            runBlocking(main) { withTimeout(5_000) { model.viewModelScope.coroutineContext[Job]?.cancelAndJoin() } }
        } finally {
            releaseOldSend.countDown()
            try { server.close() } finally { Dispatchers.resetMain(); main.close() }
        }
    }
    private suspend fun loaded(): LivePlaybackState = withTimeout(10_000) { model.state.first { !it.loading } }

    @Test fun unavailableMetadataDoesNotBlockAPlayableRoom() = runBlocking(main) {
        metadataFailure = true
        model.load(1, 10000)
        val state = loaded()
        assertNull(state.error)
        assertNull(state.info)
        assertEquals(99L, state.roomId)
        assertEquals(400, state.streams.single().quality)
        assertEquals("服务器蓝光", state.qualityNames[400])
    }

    @Test fun aShortRoomIdIsResolvedBeforeRequestingAudioOnlyPlayback() = runBlocking(main) {
        model.load(1, 10000, onlyAudio = true)
        assertNull(loaded().error)
        val request = requests.map(server::url).first { it.encodedPath.endsWith("getRoomPlayInfo") }
        assertEquals("99", request.queryParameter("room_id"))
        assertEquals("1", request.queryParameter("only_audio"))
    }

    @Test fun unopenedRoomsUseTheOriginalDialogMessage() = runBlocking(main) {
        stopped = true
        model.load(1, 10000)
        val state = loaded()
        assertEquals("当前直播间未开播", state.error)
        assertTrue(state.streams.isEmpty())
        assertFalse(requests.any { it.startsWith(ENTRY_PATH) })
    }

    @Test fun entryUsesTheShortIdOnceEvenIfHistoryFailsAndTheStreamIsReloaded() = runBlocking(main) {
        model.viewModelScope.coroutineContext[Job]?.cancelAndJoin()
        model = liveModel(mainApi("watch"))
        stopped = true
        model.load(1, 10000)
        assertEquals("当前直播间未开播", loaded().error)
        val entry = action(ENTRY_PATH, "watch")
        assertEquals("csrf=csrf-watch", requireNotNull(entry.url).encodedQuery)
        assertEquals("application/json; charset=utf-8", entry.headers["Content-Type"])
        assertEquals("""{"room_id":1,"platform":"pc"}""", entry.body!!.utf8())
        stopped = false
        model.load(1, 400, force = true, onlyAudio = true)
        val ready = withTimeout(10_000) { model.state.first { it.roomId == 99L && !it.loading } }
        assertNull(ready.error)
        assertNull(ready.notice)
        assertEquals(1, requests.count { it.startsWith(ENTRY_PATH) })
    }

    @Test fun invalidRoomIdsFailBeforeAnyNetworkRequest() = runBlocking(main) {
        model.load(0, 10000)
        assertEquals("直播链接缺少有效的直播间编号", loaded().error)
        assertTrue(requests.isEmpty())
    }

    @Test fun normalReplyPostsMainMultipartAndKeepsTheRichDraftOnFailure() = runBlocking(main) {
        val chat = enterRoom()
        model.replyTo(chat)
        val text = model.state.value.draft.value.text + "你好"
        model.editDraft(TextFieldValue(text, TextRange(text.length)))
        model.addEmote(buildJsonObject { put("emoji", "[微笑]") })
        val draft = model.state.value.draft
        val replyFields = mapOf(
            "msg" to "你好[微笑]", "room_type" to "0", "jumpfrom" to "0", "reply_mid" to "42",
            "reply_attr" to "0", "replay_dmid" to RAW_DMID, "statistics" to """{"appId":100,"platform":5}""",
            "reply_type" to "0", "reply_uname" to "",
        )
        sendResponse = { """{"code":-400,"message":"弹幕发送被拒绝"}""" }
        var before = System.currentTimeMillis() / 1000
        model.sendDanmaku()
        assertSendFields("a", before, replyFields)
        val failed = withTimeout(5_000) { model.state.first { !it.sending && it.notice != null } }
        assertEquals("弹幕发送被拒绝", failed.notice)
        assertEquals(draft, failed.draft)
        assertTrue(failed.editorOpen)

        model.clearNotice()
        sendResponse = { """{"code":0}""" }
        before = System.currentTimeMillis() / 1000
        model.sendDanmaku()
        assertSendFields("a", before, replyFields)
        assertSendSucceeded()
    }

    @Test fun uniqueEmoteSendsItsIdWithoutTextOrReplyFields() = runBlocking(main) {
        val chat = enterRoom()
        model.replyTo(chat)
        val text = model.state.value.draft.value.text + "不是直发表情正文"
        model.editDraft(TextFieldValue(text, TextRange(text.length)))
        val before = System.currentTimeMillis() / 1000
        model.sendUniqueEmote(buildJsonObject {
            put("emoji", "[微笑]")
            put("emoticon_unique", "fixture_emote_1")
        })
        assertSendFields("a", before, mapOf(
            "msg" to "fixture_emote_1", "dm_type" to "1", "emoticonOptions" to "[object Object]",
        ))
        assertSendSucceeded()
    }

    @Test fun switchingBetweenSignedInMainAccountsCancelsTheOldSend() = runBlocking(main) {
        enterRoom()
        sendResponse = {
            check(releaseOldSend.await(10, TimeUnit.SECONDS))
            """{"code":0}"""
        }
        model.openEditor()
        model.editDraft(TextFieldValue("旧账号草稿"))
        model.sendDanmaku()
        assertEquals("旧账号草稿", multipart(action(SEND_PATH, "a"))["msg"])
        assertTrue(model.state.value.sending)

        select("b")
        assertTrue(model.state.value.signedIn)
        assertFalse(model.state.value.sending)
        assertFalse(model.state.value.editorOpen)
        assertEquals("", model.state.value.draft.message)
        model.openEditor()
        model.editDraft(TextFieldValue("新账号草稿"))
        assertEquals(SEND_PATH, withTimeout(5_000) { cancelledSends.receive() })
        releaseOldSend.countDown()
        assertEquals("新账号草稿", model.state.value.draft.message)
        assertTrue(model.state.value.editorOpen)
        assertNull(model.state.value.notice)

        sendResponse = { """{"code":0}""" }
        model.sendDanmaku()
        val fields = multipart(action(SEND_PATH, "b"))
        assertEquals("新账号草稿", fields["msg"])
        assertEquals("csrf-b", fields["csrf"])
        assertEquals("csrf-b", fields["csrf_token"])
        assertEquals("0", fields["reply_mid"])
        assertEquals("", fields["replay_dmid"])
        assertSendSucceeded()
    }

    @Test fun shieldAndReportPostMainFormsAndReportKeepsTheRawId() = runBlocking(main) {
        val chat = enterRoom()
        model.shieldSender(chat)
        assertEquals(mapOf(
            "uid" to "42", "roomid" to "99", "type" to "1", "csrf" to "csrf-a", "csrf_token" to "csrf-a",
        ), form(action(SHIELD_PATH, "a")))
        assertEquals("屏蔽成功", withTimeout(5_000) { model.state.first { it.notice != null } }.notice)
        model.clearNotice()

        model.openReport(chat)
        assertEquals(chat, model.state.value.report)
        model.report(3)
        assertEquals(mapOf(
            "id" to "0", "roomid" to "99", "tuid" to "42", "msg" to "原文 + &", "reason" to "垃圾广告",
            "ts" to "1730000000", "sign" to "校验值", "reason_id" to "3", "token" to "", "dm_type" to "0",
            "id_str" to RAW_DMID, "visit_id" to "", "csrf" to "csrf-a", "csrf_token" to "csrf-a",
        ), form(action(REPORT_PATH, "a")))
        val reported = withTimeout(5_000) { model.state.first { !it.reporting && it.notice != null } }
        assertEquals("举报成功", reported.notice)
        assertNull(reported.report)
    }

    @Test fun likesBatchClicksWithMainMidAndHeartbeatSession() = runBlocking(main) {
        select("a", 42, "watch")
        model.load(1, 10000)
        assertNull(loaded().error)
        assertTrue(model.likePress())
        model.likeRelease()
        assertTrue(model.likePress())
        model.likeRelease()
        assertEquals(2, model.state.value.likeClicks)
        val body = form(action(LIKE_PATH, "watch"))
        assertTrue(Regex("[0-9a-f]{32}").matches(body["w_rid"].orEmpty()))
        assertEquals(mapOf("room_id" to "99", "click_time" to "2", "uid" to "42", "anchor_id" to "71",
            "web_location" to "444.8", "csrf" to "csrf-watch", "wts" to WBI_TIME.toString()), body - "w_rid")
        val liked = withTimeout(5_000) { model.state.first { it.notice == "点赞成功" } }
        assertEquals(0, liked.likeClicks)
    }

    @Test fun laterPressesSurviveAnInflightLikeAndSwitchingHeartbeatClearsThePendingBatch() = runBlocking(main) {
        select("a", 42, "watch")
        model.load(1, 10000)
        assertNull(loaded().error)
        likesResponse = { check(releaseOldSend.await(10, TimeUnit.SECONDS)); """{"code":0}""" }
        assertTrue(model.likePress())
        model.likeRelease()
        assertEquals("1", form(action(LIKE_PATH, "watch"))["click_time"])
        assertTrue(model.likePress())
        model.likeRelease()
        assertEquals(2, model.state.value.likeClicks)
        likesResponse = { """{"code":-400,"message":"点赞被拒绝"}""" }
        releaseOldSend.countDown()
        assertEquals("1", form(action(LIKE_PATH, "watch"))["click_time"])
        val denied = withTimeout(5_000) { model.state.first { it.notice == "点赞被拒绝" } }
        assertEquals(0, denied.likeClicks)
        assertTrue(model.likePress())
        model.likeRelease()
        select("a", 42, "new")
        assertEquals(0, model.state.value.likeClicks)
        assertTrue(model.likePress())
        model.likeRelease()
        assertEquals("1", form(action(LIKE_PATH, "new"))["click_time"])
    }

    @Test fun pausedOrCoveredRoomCancelsPendingChatAndResumesOnlyWithTheCurrentWatchAccount() = runBlocking(main) {
        val release = CountDownLatch(1)
        holdTokens = release
        suspend fun expectToken(account: String) {
            val token = withTimeout(5_000) { tokenRequests.receive() }
            assertEquals("99", requireNotNull(token.url).queryParameter("id"))
            assertEquals("SESSDATA=fixture-$account", token.headers["Cookie"])
        }
        try {
            select("a", 42, "watch")
            model.load(1, 10000)
            assertNull(loaded().error)
            assertTrue(tokenRequests.tryReceive().isFailure)
            model.onStreamPlaybackChanged(true)
            model.onStreamPlaybackChanged(true)
            expectToken("watch")
            val row = withTimeout(5_000) { model.state.first { it.chats.isNotEmpty() } }.chats.single()
            model.onStreamPlaybackChanged(false)
            withTimeout(5_000) { cancelledTokens.receive() }
            assertEquals(listOf(row), model.state.value.chats)
            model.onStreamPlaybackChanged(true)
            expectToken("watch")
            model.onRoomCovered()
            withTimeout(5_000) { cancelledTokens.receive() }
            assertEquals(listOf(row), model.state.value.chats)
            select("a", 42, "new")
            assertTrue(model.state.value.chats.isEmpty())
            assertTrue(tokenRequests.tryReceive().isFailure)
            model.onStreamPlaybackChanged(true)
            expectToken("new")
            assertEquals(3, requests.count { it.startsWith(TOKEN_PATH) })
            model.onRoomCovered()
            withTimeout(5_000) { cancelledTokens.receive() }
        } finally { release.countDown() }
    }

    @Test fun openSocketFollowsWatchGenerationsAndStopsWhenCovered() = runBlocking(main) {
        val frames = Channel<Pair<WebSocket, ByteString>>(Channel.UNLIMITED)
        val retired = Channel<WebSocket>(Channel.UNLIMITED)
        socketListener = object : WebSocketListener() {
            override fun onMessage(webSocket: WebSocket, bytes: ByteString) { frames.trySend(webSocket to bytes) }
            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) { retired.trySend(webSocket) }
            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) { retired.trySend(webSocket) }
        }
        fun watch(mid: Long, key: String) {
            roles.value = roles.value + (AccountRole.HEARTBEAT to Account(mid.toString(), mid, "viewer", roleKey = key))
        }
        suspend fun connected(mid: Long, key: String, label: String = key): WebSocket = withTimeout(10_000) {
            if (label == key) assertEquals("SESSDATA=fixture-$key", tokenRequests.receive().headers["Cookie"])
            val rejected = upgrades.receive()
            assertEquals("first.invalid", rejected.headers["Test-Host"])
            assertNull(rejected.headers["Cookie"])
            val upgrade = upgrades.receive()
            assertEquals("chat.invalid", upgrade.headers["Test-Host"])
            assertNull(upgrade.headers["Cookie"])
            assertEquals("websocket", upgrade.headers["Upgrade"]?.lowercase())
            val (peer, bytes) = frames.receive()
            val auth = LiveDanmakuCodec.decode(bytes.toByteArray()).single()
            assertEquals(7, auth.operation)
            assertEquals(Json.parseToJsonElement("""{"roomid":99,"uid":$mid,"protover":3,"platform":"web","type":2,"key":"token-$key"}"""),
                Json.parseToJsonElement(auth.body.decodeToString()))
            val ready = LiveDanmakuCodec.packet(8, """{"code":0}""".encodeToByteArray())
            val event = LiveDanmakuCodec.packet(5, """{"cmd":"ROOM_CHANGE","data":{"title":"$label"}}""".encodeToByteArray())
            assertTrue(peer.send((ready + event).toByteString()))
            model.state.first { it.watchRoleKey == key && it.title == label }
            peer
        }
        watch(200, "initial")
        withTimeout(5_000) { model.state.first { it.watchRoleKey == "initial" } }
        model.load(1, 10000)
        assertNull(loaded().error)
        model.onStreamPlaybackChanged(true)
        try {
            var peer = connected(200, "initial")
            for (label in listOf("resumed", "uncovered")) {
                if (label == "resumed") model.onStreamPlaybackChanged(false) else model.onRoomCovered()
                assertSame(peer, withTimeout(5_000) { retired.receive() })
                model.onStreamPlaybackChanged(true)
                peer = connected(200, "initial", label)
                assertTrue(tokenRequests.tryReceive().isFailure)
            }
            for ((mid, key) in listOf(200L to "renewed", 300L to "other", 200L to "returned")) {
                watch(mid, key)
                assertSame(peer, withTimeout(5_000) { retired.receive() })
                peer = connected(mid, key)
            }
            assertTrue(frames.tryReceive().isFailure)
            model.onRoomCovered()
            assertSame(peer, withTimeout(5_000) { retired.receive() })
            assertEquals(12, requests.count { it == "/sub" })
            assertEquals(4, requests.count { it.startsWith(TOKEN_PATH) })
        } finally {
            model.onRoomCovered()
        }
    }

    @Test fun delayedAuthenticationStartsSequencedHeartbeatsOnlyAfterSuccess() = runBlocking(main) {
        val frames = Channel<Pair<WebSocket, ByteString>>(Channel.UNLIMITED)
        socketListener = object : WebSocketListener() {
            override fun onMessage(webSocket: WebSocket, bytes: ByteString) { frames.trySend(webSocket to bytes) }
        }
        val token = Json.parseToJsonElement("""{"token":"test","host_list":[{"host":"chat.invalid"}]}""").jsonObject
        val dispatcher = StandardTestDispatcher()
        val clock = dispatcher.scheduler
        val client = LiveDanmakuClient(BiliRepository(mainApi("watch")), 99, 200) { true }
        val event = async(start = CoroutineStart.UNDISPATCHED) { client.events.first() }
        val stream = async(dispatcher) { client.connect(token) }
        try {
            clock.runCurrent()
            val (peer, auth) = withTimeout(5_000) { frames.receive() }
            assertEquals(7, LiveDanmakuCodec.decode(auth.toByteArray()).single().operation)
            val missing = LiveDanmakuCodec.packet(8, "{}".encodeToByteArray())
            val early = LiveDanmakuCodec.packet(5, """{"cmd":"EARLY"}""".encodeToByteArray())
            assertTrue(peer.send((missing + early).toByteString()))
            clock.advanceTimeBy(45_000)
            assertTrue(stream.isActive)
            assertTrue(frames.tryReceive().isFailure)
            val ready = LiveDanmakuCodec.packet(8, """{"code":0}""".encodeToByteArray())
            val update = LiveDanmakuCodec.packet(5, """{"cmd":"LIVE"}""".encodeToByteArray())
            val invalid = LiveDanmakuCodec.packet(8, """{"code":"0"}""".encodeToByteArray())
            val broken = LiveDanmakuCodec.packet(8, "{".encodeToByteArray())
            val brokenEvent = LiveDanmakuCodec.packet(5, "{".encodeToByteArray())
            assertTrue(peer.send((invalid + early + broken + ready + brokenEvent + update).toByteString()))
            assertEquals("LIVE", withTimeout(5_000) { event.await() }.text("cmd"))
            for (sequence in 1..2) {
                clock.advanceTimeBy(30_000)
                assertTrue(frames.tryReceive().isFailure)
                clock.runCurrent()
                val heartbeat = withTimeout(5_000) { frames.receive() }.second
                assertArrayEquals(LiveDanmakuCodec.packet(2, byteArrayOf(), sequence), heartbeat.toByteArray())
            }
        } finally {
            event.cancel()
            stream.cancel()
            clock.runCurrent()
        }
    }

    @Test fun rejectionDisconnectAndRetirementCannotPublishPendingEvents() = runBlocking(main) {
        val peers = Channel<WebSocket>(Channel.UNLIMITED)
        socketListener = object : WebSocketListener() {
            override fun onMessage(webSocket: WebSocket, bytes: ByteString) { peers.trySend(webSocket) }
        }
        val token = Json.parseToJsonElement("""{"token":"test","host_list":[{"host":"chat.invalid"}]}""").jsonObject
        suspend fun expectNoEvents(frames: ByteArray, close: Boolean = false, retire: Boolean = false) {
            val active = AtomicBoolean(true)
            val client = LiveDanmakuClient(BiliRepository(mainApi("watch")), 99, 200, active::get)
            val event = async(start = CoroutineStart.UNDISPATCHED) { client.events.first() }
            val stream = async { client.connect(token) }
            try {
                val peer = withTimeout(5_000) { peers.receive() }
                if (retire) active.set(false)
                assertTrue(peer.send(frames.toByteString()))
                if (close) assertTrue(peer.close(1000, "done"))
                assertNull(withTimeout(5_000) { stream.await() })
                assertFalse(event.isCompleted)
            } finally {
                event.cancel()
                stream.cancel()
            }
        }
        val ready = LiveDanmakuCodec.packet(8, """{"code":0}""".encodeToByteArray())
        val update = LiveDanmakuCodec.packet(5, """{"cmd":"LIVE"}""".encodeToByteArray())
        val rejected = LiveDanmakuCodec.packet(8, """{"code":-1}""".encodeToByteArray())
        expectNoEvents(update + rejected + ready + update)
        expectNoEvents(update, close = true)
        expectNoEvents(ready + update, close = true, retire = true)
        assertEquals(3, requests.count { it == "/sub" })
    }

    @Test fun exhaustionNotifiesOnceAndAnEstablishedStreamDoesNotReconnectOnClose() = runBlocking(main) {
        val closed = Channel<Unit>(Channel.UNLIMITED)
        socketListener = object : WebSocketListener() {
            override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
                webSocket.send(LiveDanmakuCodec.packet(8, """{"code":0}""".encodeToByteArray()).toByteString())
                webSocket.close(1000, "done")
            }
            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) { closed.trySend(Unit) }
        }
        rejectBoth = true
        select("a", 42, "watch")
        model.load(1, 10000)
        assertNull(loaded().error)
        model.onStreamPlaybackChanged(true)
        val failure = withTimeout(5_000) { model.state.first { it.notice != null } }
        assertEquals("弹幕地址链接失败: Exception: all servers connect failed", failure.notice)
        assertEquals(2, requests.count { it == "/sub" })
        model.clearNotice()
        rejectBoth = false
        model.onStreamPlaybackChanged(false)
        model.onStreamPlaybackChanged(true)
        withTimeout(5_000) { closed.receive() }
        delay(2_500) // The previous retry loop reopened the stream after two seconds.
        assertNull(model.state.value.notice)
        assertEquals(1, requests.count { it.startsWith(TOKEN_PATH) })
        assertEquals(4, requests.count { it == "/sub" })
        model.onRoomCovered()
    }

    @Test fun historyOnlyPopulatesSuperChatButRealtimeAlsoReachesChatAndReportsAsMain() = runBlocking(main) {
        scHistory = """{"list":[$SC_ITEM]}"""
        viewerInfo = """{"medal":{"up_medal":{}},"shield_info":{"keyword_list":["SC"],"shield_user_list":[{"uid":42}]}}"""
        select("a", 66, "watch")
        model.load(1, 10000)
        assertNull(loaded().error)
        model.onStreamPlaybackChanged(true)
        val request = withTimeout(5_000) { historyRequests.receive() }
        assertEquals("room_id=99", requireNotNull(request.url).query)
        assertEquals("SESSDATA=fixture-watch", request.headers["Cookie"])
        val history = withTimeout(5_000) { model.state.first { it.superChats.isNotEmpty() && it.hasMedal } }
        assertEquals(7L, history.superChats.single().id)
        assertTrue(history.chats.isEmpty())
        model.configure(AppPreferences(), fullPlayer = true, foreground = true)
        val event = Json.parseToJsonElement("""{"cmd":"SUPER_CHAT_MESSAGE","data":$SC_ITEM}""").jsonObject
        model.onLiveEvent(event, now = 100)
        val current = model.state.value
        assertEquals(listOf("7:0", "7:1"), liveSuperChatKeys(current.superChats))
        val item = current.superChats.first()
        assertSame(item, current.chats.single())
        assertTrue(current.danmaku.isEmpty())
        assertEquals(110L, current.fullscreenChat?.endTime)
        assertEquals(130L, item.endTime)
        model.openReport(item)
        model.report(3)
        assertEquals(mapOf(
            "id" to "7", "roomid" to "99", "uid" to "42", "msg" to "SC + &", "reason" to "垃圾广告",
            "ts" to "101", "sign" to "", "reason_id" to "垃圾广告", "token" to "test-token",
            "id_str" to "7", "visit_id" to "", "csrf" to "csrf-a", "csrf_token" to "csrf-a",
        ), form(action(SC_REPORT_PATH, "a")))
        val done = withTimeout(5_000) { model.state.first { it.notice == "举报成功" } }
        assertNull(done.report)
        model.configure(AppPreferences(), fullPlayer = false, foreground = true)
        assertNull(model.state.value.fullscreenChat)
        model.expireSuperChat(item)
        val expired = withTimeout(5_000) { model.state.first { it.superChats.isEmpty() } }
        assertSame(item, expired.chats.single())
    }

    @Test fun disabledSuperChatDoesNotRequestHistoryAndBackgroundEventsNeverMakeFullscreenCards() = runBlocking(main) {
        fun settings(mode: Int) = AppPreferences(buildJsonObject { put("superChatType", mode) })
        model.configure(settings(2), fullPlayer = true, foreground = true)
        val chat = enterRoom()
        val event = Json.parseToJsonElement("""{"cmd":"SUPER_CHAT_MESSAGE","data":$SC_ITEM}""").jsonObject
        model.onLiveEvent(event)
        assertTrue(historyRequests.tryReceive().isFailure)
        assertTrue(model.state.value.superChats.isEmpty())
        assertEquals(listOf(chat), model.state.value.chats)
        model.configure(settings(1), fullPlayer = true, foreground = false)
        withTimeout(5_000) { historyRequests.receive() }
        model.onLiveEvent(event, now = 100)
        val item = model.state.value.superChats.single()
        model.expireSuperChat(item)
        assertNull(model.state.value.fullscreenChat)
        model.configure(settings(1), fullPlayer = true, foreground = true)
        model.onLiveEvent(event, now = 129)
        assertEquals(130L, model.state.value.fullscreenChat?.endTime)
        assertEquals(2, model.state.value.superChats.size)
        model.dismissFullscreenChat(requireNotNull(model.state.value.fullscreenChat))
        assertNull(model.state.value.fullscreenChat)
        model.configure(settings(2), fullPlayer = false, foreground = true)
        assertTrue(model.state.value.superChats.isEmpty())
        assertEquals(listOf(chat), model.state.value.chats)
    }

    @Test fun directMedalIdIsWornByMainOnlyOnRoomEntryDespiteWatchRenewalAndReselection() = runBlocking(main) {
        model.configure(AppPreferences(buildJsonObject { put("autoWearMedal", true) }), fullPlayer = false, foreground = true)
        suspend fun watch(mid: Long, key: String, current: Int) {
            viewerInfo = """{"medal":{"curr_show":{"id":$current,"ruid":8},"up_medal":{},"lookup_v2":{"id":89,"ruid":71}}}"""
            roles.value = mapOf(AccountRole.MAIN to Account("a", 66, "main"),
                AccountRole.HEARTBEAT to Account(mid.toString(), mid, "watch", roleKey = key))
            withTimeout(5_000) { model.state.first { it.watchRoleKey == key && it.mainRoleKey == "a" } }
            if (current == 1) model.load(1, 10000)
            val request = withTimeout(5_000) { viewerRequests.receive() }
            assertEquals("SESSDATA=fixture-$key", request.headers["Cookie"])
            val expected = if (current == 1) 89L else current.toLong()
            withTimeout(5_000) { model.state.first { it.medal?.number("id") == expected } }
        }
        watch(200, "original", 1)
        assertEquals("89", form(action(WEAR_PATH, "a"))["medal_id"])
        watch(200, "renewed", 2)
        watch(300, "other", 3)
        watch(200, "returned", 4)
        assertTrue(medalRequests.tryReceive().isFailure)
        assertEquals(1, requests.count { it.startsWith(WEAR_PATH) })
    }

    @Test fun delayedInitialViewerInfoCannotWearAfterWatchReplacement() = runBlocking(main) {
        model.configure(AppPreferences(buildJsonObject { put("autoWearMedal", true) }), fullPlayer = false, foreground = true)
        val release = CountDownLatch(1)
        holdViewer = release
        try {
            viewerInfo = """{"medal":{"lookup_v2":{"id":89,"ruid":71}}}"""
            select("a", 66, "old")
            model.load(1, 10000)
            assertEquals("SESSDATA=fixture-old", withTimeout(5_000) { viewerRequests.receive() }.headers["Cookie"])
            holdViewer = null
            viewerInfo = """{"medal":{"curr_show":{"id":2},"lookup_v2":{"id":90,"ruid":71}}}"""
            select("a", 66, "renewed")
            withTimeout(5_000) { model.state.first { it.medal?.number("id") == 2L } }
        } finally { release.countDown() }
        withTimeout(5_000) { while (transport.dispatcher.runningCallsCount() != 0) delay(10) }
        assertEquals(2L, model.state.value.medal?.number("id"))
        assertEquals(0, requests.count { it.startsWith(WEAR_PATH) })
    }

    @Test fun roomMedalUsesMainForMissingIdLookupAndWearThenRefreshesAfterSelection() = runBlocking(main) {
        viewerInfo = """{"medal":{"curr_show":{"id":1,"ruid":8},"up_medal":{},"lookup_v2":{"ruid":71}}}"""
        userMedal = """{"lookup_v2":{"id":89,"ruid":71}}"""
        model.configure(AppPreferences(buildJsonObject { put("autoWearMedal", true) }), fullPlayer = false, foreground = true)
        select("a", 66, "watch")
        model.load(1, 10000)
        val lookup = withTimeout(5_000) { medalRequests.receive() }
        assertEquals("SESSDATA=fixture-a", lookup.headers["Cookie"])
        assertEquals("uid=66&up_uid=71", requireNotNull(lookup.url).query)
        assertEquals(mapOf("medal_id" to "89", "target_id" to "0", "room_id" to "0",
            "csrf" to "csrf-a", "csrf_token" to "csrf-a"), form(action(WEAR_PATH, "a")))
        assertTrue(withTimeout(5_000) { model.state.first { it.medal?.number("id") == 89L } }.hasMedal)
        userMedal = """{"curr_show":{"id":89,"ruid":71},"up_medal":{}}"""
        model.refreshMedal(91)
        assertEquals("该直播间不支持展示其他粉丝牌", withTimeout(5_000) { model.state.first { it.notice != null } }.notice)
        model.onLiveEvent(Json.parseToJsonElement(
            """{"cmd":"MESSAGEBOX_USER_MEDAL_CHANGE","data":{"uinfo_medal":{"ruid":71,"id":89,"level":8}}}""",
        ).jsonObject)
        assertEquals(8L, model.state.value.medal?.number("level"))
        model.openMedals()
        assertTrue(model.state.value.pickingMedal)
        select(null, watch = "watch")
        assertFalse(model.state.value.pickingMedal)
        assertNull(model.state.value.medal)
        assertFalse(model.state.value.hasMedal)
    }

    @Test fun closingAndReopeningRestoresAnUnsentReplyWithItsEmote() = runBlocking(main) {
        val chat = enterRoom()
        model.replyTo(chat)
        model.addEmote(buildJsonObject { put("emoji", "[微笑]") })
        val draft = model.state.value.draft
        model.closeEditor()
        assertFalse(model.state.value.editorOpen)
        model.openEditor()
        assertEquals(draft, model.state.value.draft)
        assertSame(chat, draft.reply)
        assertEquals("[微笑]", draft.message)
    }

    @Test fun guestCannotQueueLikes() = runBlocking(main) {
        assertFalse(model.likePress())
        model.likeRelease()
        assertEquals(0, model.state.value.likeClicks)
        assertEquals("账号未登录", model.state.value.notice)
        assertTrue(actions.tryReceive().isFailure)
    }

    private fun mainApi(account: String?) = BiliApiClient(
        session = object : NetworkSession {
            override val csrf = "csrf-$account"
            override val accessKey: String? = null
            override fun cookieHeader(url: String) = "SESSDATA=fixture-$account"
            override fun onCookies(url: String, cookies: List<Cookie>) = Unit
        },
        client = transport, baseUrl = server.url("/").toString(), clock = { WBI_TIME },
    )

    private suspend fun enterRoom(): LiveChat {
        select("a")
        model.load(1, 10000)
        assertNull(loaded().error)
        model.onStreamPlaybackChanged(true)
        return withTimeout(5_000) { model.state.first { it.chats.isNotEmpty() } }.chats.single() as LiveChat
    }

    private suspend fun action(path: String, account: String): RecordedRequest {
        val request = withTimeout(5_000) { actions.receive() }
        assertEquals("POST", request.method)
        assertEquals(path, requireNotNull(request.url).encodedPath)
        assertEquals("SESSDATA=fixture-$account", request.headers["Cookie"])
        return request
    }

    private suspend fun assertSendFields(account: String, before: Long, expected: Map<String, String>) {
        val request = action(SEND_PATH, account)
        val url = requireNotNull(request.url)
        assertEquals(setOf("web_location", "wts", "w_rid"), url.queryParameterNames)
        assertEquals(3, url.querySize)
        assertEquals("444.8", url.queryParameter("web_location"))
        assertEquals(WBI_TIME.toString(), url.queryParameter("wts"))
        assertTrue(Regex("[0-9a-f]{32}").matches(url.queryParameter("w_rid").orEmpty()))
        val fields = multipart(request)
        val rnd = requireNotNull(fields["rnd"]?.toLongOrNull())
        assertTrue(rnd in before..(System.currentTimeMillis() / 1000))
        assertEquals(mapOf(
            "bubble" to "0", "color" to "16777215", "mode" to "1", "fontsize" to "25", "roomid" to "99",
            "csrf" to "csrf-$account", "csrf_token" to "csrf-$account",
        ) + expected, fields - "rnd")
    }

    private fun multipart(request: RecordedRequest): Map<String, String> {
        val type = requireNotNull(request.headers["Content-Type"]).toMediaType()
        assertEquals("multipart", type.type)
        assertEquals("form-data", type.subtype)
        val delimiter = "--${requireNotNull(type.parameter("boundary"))}"
        val body = requireNotNull(request.body).utf8()
        assertTrue(body.startsWith("$delimiter\r\n"))
        assertTrue(body.endsWith("\r\n$delimiter--\r\n"))
        val parts = body.removePrefix("$delimiter\r\n").removeSuffix("\r\n$delimiter--\r\n").split("\r\n$delimiter\r\n")
        val disposition = Regex("Content-Disposition: form-data; name=\"([^\"]+)\"")
        val fields = parts.associate { part ->
            val headers = part.substringBefore("\r\n\r\n")
            val name = requireNotNull(disposition.matchEntire(headers.lineSequence().first())).groupValues[1]
            assertTrue("\r\n\r\n" in part)
            name to part.substringAfter("\r\n\r\n")
        }
        assertEquals(parts.size, fields.size)
        return fields
    }

    private fun form(request: RecordedRequest): Map<String, String> {
        assertEquals("application/x-www-form-urlencoded", request.headers["Content-Type"])
        assertEquals(0, requireNotNull(request.url).querySize)
        val entries = requireNotNull(request.body).utf8().split('&')
        fun decode(value: String) = URLDecoder.decode(value, "UTF-8")
        val fields = entries.associate { decode(it.substringBefore('=')) to decode(it.substringAfter('=')) }
        assertEquals(entries.size, fields.size)
        return fields
    }

    private suspend fun assertSendSucceeded() {
        val sent = withTimeout(5_000) { model.state.first { !it.sending && it.notice != null } }
        assertEquals("发送成功", sent.notice)
        assertEquals("", sent.draft.value.text)
        assertNull(sent.draft.reply)
        assertFalse(sent.editorOpen)
    }

    private companion object {
        const val ENTRY_PATH = "/xlive/web-room/v1/index/roomEntryAction"
        const val TOKEN_PATH = "/xlive/web-room/v1/index/getDanmuInfo"
        const val SEND_PATH = "/msg/send"
        const val SHIELD_PATH = "/liveact/shield_user"
        const val REPORT_PATH = "/xlive/web-ucenter/v1/dMReport/Report"
        const val SC_REPORT_PATH = "/av/v1/SuperChat/report"
        const val WEAR_PATH = "/xlive/app-ucenter/v1/fansMedal/wear"
        const val SC_ITEM = """{"id":7,"uid":42,"price":30,"message":"SC + &","token":"test-token","ts":101,"start_time":100,"end_time":130,"user_info":{"face":"","uname":"发送者"}}"""
        const val LIKE_PATH = "/xlive/app-ucenter/v1/like_info_v3/like/likeReportV3"
        const val RAW_DMID = "009223372036854775808"
        const val WBI_TIME = 1730000000L
    }
}
