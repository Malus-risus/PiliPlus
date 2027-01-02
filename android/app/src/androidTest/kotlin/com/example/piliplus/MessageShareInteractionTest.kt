package com.example.piliplus

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import com.example.piliplus.core.data.grpcFrame
import com.example.piliplus.core.data.grpcPayload
import com.example.piliplus.core.data.grpcProto
import com.example.piliplus.core.designsystem.PiliPlusTheme
import com.example.piliplus.core.network.BiliApiClient
import com.example.piliplus.core.network.BiliRepository
import com.example.piliplus.feature.browse.MessageShareSheet
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class MessageShareInteractionTest {
    @get:Rule val compose = createComposeRule()

    private val sender = 66L
    private val first = 41L
    private val second = 42L
    private val firstName = "最近好友一"
    private val secondName = "最近好友二"
    private val note = "一起看直播"
    private val content = buildJsonObject {
        put("source", "直播")
        put("sourceID", "99")
    }
    private val recentRequests = CopyOnWriteArrayList<ByteArray>()
    private val messages = CopyOnWriteArrayList<SentMessage>()
    private val notices = CopyOnWriteArrayList<String>()
    private val loading = CopyOnWriteArrayList<Boolean>()
    private val releaseSend = CountDownLatch(1)
    private var dismissals = 0

    private val send get() = compose.onNodeWithText("发送")
    private val input get() = compose.onNode(hasSetTextAction())

    @Test fun bothRecipientsReceiveTheCardAndNoteAndTheSheetCloses() {
        show()
        compose.onNodeWithText("说说你的想法吧...", useUnmergedTree = true).assertIsDisplayed()
        send.performClick()
        compose.waitUntil(10_000) { "请选择分享的用户" in notices }
        compose.onNodeWithText("分享给").assertIsDisplayed()
        compose.runOnIdle { assertEquals(0, dismissals) }
        assertTrue(messages.isEmpty())
        assertTrue(loading.isEmpty())

        selectBothAndEnterNote()
        sendAndAwait("分享成功")
        compose.runOnIdle { assertEquals(1, dismissals) }
        compose.onNodeWithText("分享给").assertDoesNotExist()
        assertEquals(listOf("请选择分享的用户", "分享成功"), notices.toList())
        assertEquals(mapOf(first to listOf(card(first), text(first)), second to listOf(card(second), text(second))),
            messages.groupBy { it.receiver })
    }

    @Test fun partialFailureKeepsBothSelectionsAndTheNote() {
        show(rejectedRecipient = second)
        selectBothAndEnterNote()
        sendAndAwait("部分分享失败")

        compose.runOnIdle { assertEquals(0, dismissals) }
        compose.onNodeWithText("分享给").assertIsDisplayed()
        compose.onNodeWithText(firstName).assertIsOn()
        compose.onNodeWithText(secondName).assertIsOn()
        input.assertIsDisplayed().assertTextEquals(note)
        send.assertIsEnabled()
        assertEquals(listOf("部分分享失败"), notices.toList())
        assertEquals(mapOf(first to listOf(card(first), text(first)), second to listOf(card(second))),
            messages.groupBy { it.receiver })
    }

    private fun show(rejectedRecipient: Long? = null) {
        val recent = grpcProto(1 to grpcProto(1 to first, 2 to firstName), 1 to grpcProto(1 to second, 2 to secondName))
        val service = "/bilibili.im.interface.v1.ImInterface"
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            check(request.method == "POST")
            val frame = Buffer().also { requireNotNull(request.body).writeTo(it) }.readByteArray()
            val payload = grpcPayload(frame)
            val (status, reply) = when (request.url.encodedPath) {
                "$service/ShareList" -> {
                    recentRequests += payload
                    0 to recent
                }
                "$service/SendMsg" -> {
                    val message = decodeSend(payload)
                    messages += message
                    check(releaseSend.await(30, TimeUnit.SECONDS)) { "Timed out waiting to release SendMsg" }
                    (if (message.receiver == rejectedRecipient) 2 else 0) to byteArrayOf()
                }
                else -> error("Unexpected request: ${request.url}")
            }
            Response.Builder().request(request).protocol(Protocol.HTTP_2).code(200).message("OK")
                .header("grpc-status", status.toString()).body(grpcFrame(reply).toResponseBody()).build()
        }.build()
        val repository = BiliRepository(BiliApiClient(client = client))
        val open = mutableStateOf(true)
        compose.setContent {
            PiliPlusTheme {
                if (open.value) MessageShareSheet(
                    repository = repository, mid = sender, buvid = { "fixture-device" }, content = content,
                    onNotice = { notices.add(it) }, onLoading = { loading.add(it) },
                    onDismiss = {
                        dismissals++
                        open.value = false
                    },
                )
            }
        }
        compose.waitUntil(10_000) {
            compose.onAllNodesWithText("分享给").fetchSemanticsNodes(atLeastOneRootRequired = false).isNotEmpty()
        }
        compose.onAllNodes(isToggleable()).assertCountEquals(2)
        assertArrayEquals(byteArrayOf(8, 5), recentRequests.single())
    }

    private fun selectBothAndEnterNote() {
        for (name in listOf(firstName, secondName)) {
            compose.onNodeWithText(name).assertIsDisplayed().assertIsOff().performClick().assertIsOn()
        }
        input.performTextInput(note)
        input.assertTextEquals(note)
    }

    private fun sendAndAwait(notice: String) {
        try {
            send.performClick()
            compose.waitUntil(10_000) { true in loading }
            send.assertIsNotEnabled()
        } finally {
            releaseSend.countDown()
        }
        compose.waitUntil(10_000) { notice in notices }
        compose.runOnIdle { assertEquals(listOf(true, false), loading.toList()) }
    }

    private data class SentMessage(val sender: Long, val receiver: Long, val type: Long, val body: String)

    private fun card(receiver: Long) = SentMessage(sender, receiver, 14, content.toString())
    private fun text(receiver: Long) = SentMessage(sender, receiver, 1, buildJsonObject { put("content", note) }.toString())

    // Decode the fields needed to compare deliveries without core:data's private protobuf dependency.
    private fun decodeSend(payload: ByteArray): SentMessage {
        val request = Buffer().write(payload)
        check(request.readVarint() == 10L)
        val message = Buffer().write(request.readByteArray(request.readVarint()))
        val numbers = mutableMapOf<Int, Long>()
        var body: String? = null
        while (!message.exhausted()) {
            val tag = message.readVarint().toInt()
            val field = tag ushr 3
            when (tag and 7) {
                0 -> numbers[field] = message.readVarint()
                2 -> {
                    val size = message.readVarint()
                    if (field == 6) body = message.readUtf8(size) else message.skip(size)
                }
                else -> error("Unexpected SendMsg field tag: $tag")
            }
        }
        return SentMessage(numbers.getValue(1), numbers.getValue(3), numbers.getValue(5), requireNotNull(body))
    }

    private fun Buffer.readVarint(): Long {
        var value = 0L
        for (shift in 0..63 step 7) {
            val byte = readByte().toInt() and 0xff
            value = value or ((byte and 0x7f).toLong() shl shift)
            if (byte < 0x80) return value
        }
        error("Invalid SendMsg varint")
    }
}
