package com.example.piliplus.feature.browse

import com.example.piliplus.core.data.ShareContact
import java.io.IOException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class MessageShareViewModelTest {
    private val dispatcher = StandardTestDispatcher()
    private val first = ShareContact(1, "好友一", "")
    private val second = ShareContact(2, "好友二", "")

    @Before fun setMainDispatcher() { Dispatchers.setMain(dispatcher) }
    @After fun resetMainDispatcher() { Dispatchers.resetMain() }

    @Test fun emptyOrFailedRecentListOpensContactsBeforeTheSheet() = runTest(dispatcher) {
        for (fails in listOf(false, true)) {
            val model = MessageShareViewModel(recent = {
                if (fails) throw IOException("offline")
                emptyList()
            }, deliver = { _, _ -> error("No recipient") })
            assertTrue(model.state.value.loading)
            runCurrent()
            assertFalse(model.state.value.loading)
            assertTrue(model.state.value.contactsOpen)
            model.closeContacts(null)
            assertFalse(model.state.value.contactsOpen)
            assertTrue(model.state.value.recipients.isEmpty())
            model.send()
            assertEquals("请选择分享的用户", model.state.value.notice)
            model.openContacts()
            model.closeContacts(first)
            assertEquals(listOf(first), model.state.value.recipients)
            assertEquals(setOf(first.mid), model.state.value.selected)
        }
    }

    @Test fun choosingAnExistingContactMovesItToTheFrontAndKeepsOtherSelections() = runTest(dispatcher) {
        val model = MessageShareViewModel({ listOf(first, second) }, { _, _ -> true })
        runCurrent()
        model.toggle(first.mid)
        model.openContacts()
        val updated = second.copy(name = "新昵称")
        model.closeContacts(updated)
        assertEquals(listOf(updated, first), model.state.value.recipients)
        assertEquals(setOf(first.mid, second.mid), model.state.value.selected)
        assertFalse(model.state.value.contactsOpen)
    }

    @Test fun sharesInParallelOncePerRecipientWithoutSplittingTheLastCharacter() = runTest(dispatcher) {
        val response = CompletableDeferred<Boolean>()
        val requests = mutableListOf<Pair<Long, String>>()
        val model = MessageShareViewModel({ listOf(first, second) }) { mid, text ->
            requests.add(mid to text)
            response.await()
        }
        runCurrent()
        model.toggle(first.mid)
        model.toggle(second.mid)
        val message = "字".repeat(99) + "e\u0301"
        model.edit(message + "外")
        model.send()
        model.send()
        runCurrent()
        assertEquals(listOf(1L to message, 2L to message), requests)
        assertTrue(model.state.value.sending)
        response.complete(true)
        runCurrent()
        assertFalse(model.state.value.sending)
        assertTrue(model.state.value.sent)
        assertEquals("分享成功", model.state.value.notice)
    }

    @Test fun failedBatchesKeepRecipientsAndTextForRetry() = runTest(dispatcher) {
        for (partial in listOf(false, true)) {
            val model = MessageShareViewModel({ listOf(first, second) }) { mid, _ -> partial && mid == first.mid }
            runCurrent()
            model.toggle(first.mid)
            model.toggle(second.mid)
            model.edit("留言")
            model.send()
            runCurrent()
            val state = model.state.value
            assertFalse(state.sending)
            assertFalse(state.sent)
            assertEquals(setOf(first.mid, second.mid), state.selected)
            assertEquals("留言", state.message)
            assertEquals(if (partial) "部分分享失败" else "分享失败", state.notice)
        }
    }
}
