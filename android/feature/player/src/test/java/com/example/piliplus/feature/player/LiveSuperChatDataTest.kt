package com.example.piliplus.feature.player

import androidx.compose.ui.graphics.Color
import com.example.piliplus.core.network.AnonymousSession
import com.example.piliplus.core.network.ApiException
import com.example.piliplus.core.network.BiliApiClient
import com.example.piliplus.core.network.BiliRepository
import com.example.piliplus.core.network.NetworkSession
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.*
import org.junit.Test

class LiveSuperChatDataTest {
    @Test fun historyUsesOnlyTheResolvedRoomQueryAndEndpointSession() = runBlocking {
        val request = AtomicReference<Request>()
        val bindUrl = AtomicReference<String>()
        val selected = object : NetworkSession by AnonymousSession {}
        val routedSession = object : NetworkSession by AnonymousSession {
            override fun bind(url: String): NetworkSession {
                bindUrl.set(url)
                return selected
            }
        }
        val second = JsonObject(item + ("id" to JsonPrimitive("8")))
        val repo = repository("""{"code":0,"data":{"list":[$item,$second]}}""", routedSession, request::set)
        val history = repo.liveSuperChatHistory(99, showMedal = true)
        val sent = requireNotNull(request.get())
        assertEquals("GET", sent.method)
        assertEquals("https://api.live.bilibili.com/av/v1/SuperChat/getMessageList?room_id=99", sent.url.toString())
        assertEquals(sent.url.newBuilder().query(null).build().toString(), bindUrl.get())
        assertSame(selected, sent.tag(NetworkSession::class.java))
        assertEquals(listOf(17L, 8L), history.map { it.id })
        assertEquals(listOf(99L, 99L), history.map { it.roomId })
        assertEquals(liveSuperChat(event(item), 99, showMedal = true), history.first())
    }

    @Test fun historyDistinguishesEmptyListsFromInvalidBatchesAndApiErrors() = runBlocking {
        for (data in listOf("{}", """{"list":null}""", """{"list":[]}""")) {
            assertEquals(emptyList<LiveSuperChat>(), repository("""{"code":0,"data":$data}""")
                .liveSuperChatHistory(99, showMedal = true))
        }
        val badEntry = JsonObject(item - "token")
        for (body in listOf(
            """{"code":0,"result":{"list":[]}}""",
            """{"code":0,"data":null}""",
            """{"code":0,"data":[]}""",
            """{"code":0,"data":{"list":{}}}""",
            """{"code":0,"data":{"list":[$item,null]}}""",
            """{"code":0,"data":{"list":[$item,$badEntry]}}""",
        )) {
            val error = runCatching { repository(body).liveSuperChatHistory(99, showMedal = true) }.exceptionOrNull()
            assertEquals(-32700, (error as? ApiException)?.code)
        }
        val error = runCatching {
            repository("""{"code":-403,"message":"拒绝访问"}""").liveSuperChatHistory(99, showMedal = true)
        }.exceptionOrNull() as? ApiException
        assertEquals(-403, error?.code)
        assertEquals("拒绝访问", error?.message)
    }

    @Test fun badRealtimeItemsDoNotPoisonTheNextPacket() {
        val malformed = listOf(
            event(JsonArray(emptyList())),
            event(JsonObject(item - "user_info")),
            event(JsonObject(item + ("price" to JsonPrimitive("30")))),
            event(JsonObject(item + ("price" to JsonPrimitive(30.0)))),
            event(JsonObject(item + ("end_time" to JsonPrimitive("120.0")))),
            event(JsonObject(item + ("uid" to JsonPrimitive(true)))),
            event(JsonObject(item + ("message" to JsonPrimitive(30)))),
            event(JsonObject(item + ("background_color" to JsonPrimitive(false)))),
            event(item, cmd = "SUPER_CHAT_MESSAGE_DELETE"),
        )
        val packets = listOf(event(item)) + malformed + event(item)
        assertEquals(listOf(17L, 17L), packets.mapNotNull { liveSuperChat(it, 99, showMedal = true)?.id })
    }

    @Test fun copyNormalizesOnlySourceFieldsAndKeepsOriginalText() {
        val parsed = requireNotNull(liveSuperChat(event(item), 99, showMedal = true))
        val expected = """
            {
                "id": 17,
                "uid": 4294967312,
                "price": 30,
                "background_image": null,
                "background_color": "#EDF5FF",
                "background_bottom_color": "#2A60B2",
                "background_price_color": "#7497CD",
                "message_font_color": "#FFFFFF",
                "start_time": 100,
                "end_time": 120,
                "message": " 原文 + & ",
                "token": "report-token",
                "ts": 101,
                "user_info": {
                    "face": "//assets.invalid/face.png",
                    "face_frame": null,
                    "uname": "用户名",
                    "name_color": "#666666"
                },
                "medal": {
                    "name": "粉丝牌",
                    "level": 4,
                    "id": null,
                    "ruid": null,
                    "v2_medal_color_start": "#4C7DFF99",
                    "v2_medal_color_text": null
                },
                "roomid": 99
            }
        """.trimIndent()
        assertEquals(expected, parsed.copyJson())
        val custom = JsonObject(item + mapOf(
            "background_image" to JsonPrimitive("//assets.invalid/background.png"),
            "background_color" to JsonPrimitive("#123456"),
        ))
        val withAssets = requireNotNull(liveSuperChat(event(custom), 99, showMedal = true))
        assertEquals("//assets.invalid/background.png", withAssets.backgroundImage)
        assertEquals("#123456", withAssets.backgroundColor)
    }

    @Test fun medalIsOptionalAndStrictOnlyWhenEnabledAndLit() {
        fun parse(input: JsonObject, showMedal: Boolean = true) = liveSuperChat(event(input), 99, showMedal)
        fun withMedal(medal: JsonElement) = JsonObject(item + ("uinfo" to buildJsonObject { put("medal", medal) }))
        for (input in listOf(
            JsonObject(item - "uinfo"),
            withMedal(JsonNull),
            withMedal(json("""{"is_light":0,"level":"malformed but ignored"}""")),
            withMedal(json("""{"is_light":"1"}""")),
        )) {
            val parsed = requireNotNull(parse(input))
            assertNull(parsed.medal)
            assertFalse("medal" in json(parsed.copyJson()))
        }
        val badLit = withMedal(json("""{"is_light":1,"level":"4"}"""))
        assertNull(parse(badLit))
        assertNull(parse(withMedal(JsonPrimitive(1))))
        assertNull(requireNotNull(parse(badLit, showMedal = false)).medal)
        assertFalse("medal" in json(requireNotNull(parse(item, showMedal = false)).copyJson()))
    }

    @Test fun onlyInvalidServerIdGetsTheBaselineFallback() {
        for (input in listOf(JsonObject(item - "id"), JsonObject(item + ("id" to JsonPrimitive("bad-id"))))) {
            val parsed = requireNotNull(liveSuperChat(event(input), 99, showMedal = true))
            assertTrue(parsed.id in 0L until Int.MAX_VALUE.toLong())
            assertEquals(JsonPrimitive(parsed.id), json(parsed.copyJson())["id"])
        }
        val zero = JsonObject(item + ("id" to JsonPrimitive("0")))
        assertEquals(0L, requireNotNull(liveSuperChat(event(zero), 99, showMedal = true)).id)
    }

    @Test fun exportPreservesTheResolvedRoomAndSanitizesOnlyTheUserName() {
        val chat = requireNotNull(liveSuperChat(event(item), 99, showMedal = true))
        assertEquals("Bili_SuperChat_99_用户名_￥30_17.png", superChatFileName(chat))
        val unsafe = chat.copy(userInfo = chat.userInfo.copy(name = "前/中\\后:\n"))
        assertEquals("Bili_SuperChat_99_前_中_后___￥30_17.png", superChatFileName(unsafe))
    }

    @Test fun medalBackgroundUsesRgbaButTextUsesOpaqueRgb() {
        assertEquals(Color(0x994C7DFF), superChatColor("#4C7DFF99", Color.White, medal = true))
        assertEquals(Color(0xFF4C7DFF), superChatColor("#4C7DFF", Color.White))
        assertEquals(Color(0xFF4C7DFF), superChatColor("#004C7DFF", Color.White))
        assertEquals(Color.Transparent, superChatColor("#nothex", Color.Transparent))
    }

    private val item = json("""
        {"id":"17","uid":"4294967312","price":30,"background_image":"","background_color":null,
         "start_time":"100","end_time":120.75,"message":" 原文 + & ","token":"report-token","ts":"0x65",
         "roomid":77,"user_info":{"face":"//assets.invalid/face.png","uname":"用户名","ignored":true},
         "uinfo":{"medal":{"is_light":1,"name":"粉丝牌","level":4,"v2_medal_color_start":"#4C7DFF99"}},
         "ignored":true}
    """)

    private fun event(data: JsonElement, cmd: String = "SUPER_CHAT_MESSAGE") = buildJsonObject {
        put("cmd", cmd)
        put("data", data)
        put("roomid", 88)
    }

    private fun json(source: String) = Json.parseToJsonElement(source).jsonObject

    private fun repository(
        body: String,
        session: NetworkSession = AnonymousSession,
        onRequest: (Request) -> Unit = {},
    ): BiliRepository {
        val transport = OkHttpClient.Builder().addInterceptor { chain ->
            onRequest(chain.request())
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                .code(200).message("OK").body(body.toResponseBody()).build()
        }.build()
        return BiliRepository(BiliApiClient(session = session, client = transport))
    }
}
