package com.example.piliplus.feature.browse

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ReplyMentionPickerTest {
    @Test
    fun parsesLargeUserIdsWithoutLosingPrecision() {
        val group = parseReplyMentionGroups(Json.parseToJsonElement("""{"groups":[{"group_name":"推荐","items":[{"uid":"9007199254740993","name":"用户","face":"//i.example/avatar.jpg","fans":10000}]}]}""").jsonObject).single()
        val user = group.users.single()
        assertEquals("推荐", group.name)
        assertEquals(9007199254740993L, user.mid)
        assertEquals(10000L, user.fans)
        assertEquals("https://i.example/avatar.jpg", user.face)
    }

    @Test
    fun crossGroupCheckboxesAreIndependentAndSubmissionIsOrderedBySelection() {
        val first = ReplyMention("First", 42)
        val duplicate = ReplyMention("Duplicate", 42)
        val other = ReplyMention("Other", 43)
        val initial = ReplyMentionState(groups = listOf(
            ReplyMentionGroup("One", listOf(first, other)),
            ReplyMentionGroup("Two", listOf(duplicate)),
        ))
        val checked = initial.checkRow(0, 1, true).checkRow(0, 0, true)
        assertEquals(listOf(other, first), checked.selected)
        assertFalse((1 to 0) in checked.checkedRows)
        val both = checked.checkRow(1, 0, true)
        assertEquals(listOf(other, first), both.selected)
        assertTrue((1 to 0) in both.checkedRows)
        val unchecked = both.checkRow(1, 0, false)
        assertEquals(listOf(other), unchecked.selected)
        assertTrue((0 to 0) in unchecked.checkedRows)
        assertEquals(listOf(other, duplicate), unchecked.checkRow(1, 0, true).selected)
    }

    @Test
    fun pinnedCandidateRequiresEmptyInputAndSuccessfulNonemptyGroupList() {
        val top = ReplyMention("Top", 42)
        val groups = parseReplyMentionGroups(Json.parseToJsonElement(
            """{"groups":[{"group_name":"Empty","items":[]}]}""",
        ).jsonObject)
        val state = ReplyMentionState(groups = groups, loading = false)
        assertEquals(top, state.pinnedCandidate(top))
        assertNull(state.copy(keyword = " ").pinnedCandidate(top))
        assertNull(state.copy(groups = emptyList()).pinnedCandidate(top))
        assertNull(state.copy(loading = true).pinnedCandidate(top))
        assertNull(state.copy(error = "Failure").pinnedCandidate(top))
        assertNull(state.pinnedCandidate(null))
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun typingAndKeyboardDeletionDebounceButClearButtonRefreshesImmediately() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        try {
            val queries = mutableListOf<String>()
            val user = ReplyMention("User", 42)
            val groups = listOf(ReplyMentionGroup("Group", listOf(user)))
            val model = ReplyMentionPickerViewModel { query ->
                queries += query
                groups
            }
            model.open()
            runCurrent()
            model.check(0, 0, true)
            model.edit("a")
            advanceTimeBy(150)
            model.edit("ab")
            advanceTimeBy(299)
            assertEquals(listOf(""), queries)
            assertEquals(groups, model.state.value.groups)
            assertEquals(listOf(user), model.confirm())
            assertFalse(model.state.value.showClear)

            advanceTimeBy(1)
            runCurrent()
            assertEquals(listOf("", "ab"), queries)
            assertTrue(model.confirm().isEmpty())
            assertTrue(model.state.value.showClear)

            model.check(0, 0, true)
            model.edit("")
            advanceTimeBy(299)
            assertEquals(listOf("", "ab"), queries)
            assertTrue(model.state.value.showClear)
            assertEquals(listOf(user), model.confirm())
            advanceTimeBy(1)
            runCurrent()
            assertEquals(listOf("", "ab", ""), queries)
            assertFalse(model.state.value.showClear)
            assertTrue(model.confirm().isEmpty())

            model.edit("ab")
            advanceTimeBy(300)
            runCurrent()
            model.check(0, 0, true)
            model.clear()
            assertEquals("", model.state.value.keyword)
            assertFalse(model.state.value.showClear)
            assertTrue(model.confirm().isEmpty())
            runCurrent()
            assertEquals(listOf("", "ab", "", "ab", ""), queries)
        } finally {
            Dispatchers.resetMain()
        }
    }
}
