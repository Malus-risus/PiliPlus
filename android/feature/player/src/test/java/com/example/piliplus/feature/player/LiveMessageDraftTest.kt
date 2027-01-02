package com.example.piliplus.feature.player

import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import org.junit.Assert.*
import org.junit.Test

class LiveMessageDraftTest {
    @Test fun replyLabelStaysOutOfTheMessageAndReplacingItClearsTheReply() {
        val chat = LiveChat("发送者", "原文", 0xffffff, 42, 1, 7, buildJsonObject {
            putJsonObject("extra") { put("id", "7"); put("mid", 42) }
        })
        val reply = LiveMessageDraft.replyingTo(chat)
        val label = reply.value.text
        assertEquals("@发送者 ", label)
        assertEquals(TextRange(label.length), reply.value.selection)
        assertEquals("", reply.message)
        assertEquals(chat, reply.reply)

        val body = label + "你好"
        val draft = reply.edit(TextFieldValue(body, TextRange(body.length))).insertEmote(emote("[微笑]"))
        assertEquals("你好[微笑]", draft.message)
        assertEquals(chat, draft.reply)

        val selected = draft.edit(draft.value.copy(selection = TextRange(0, label.length)))
        val replacement = "前缀 "
        val replaced = selected.edit(TextFieldValue(
            selected.value.text.replaceRange(0, label.length, replacement), TextRange(replacement.length),
        ))
        assertNull(replaced.reply)
        assertEquals("前缀 你好[微笑]", replaced.message)
    }

    @Test fun emoteReplacesSelectionAndTypingContinuesAfterIt() {
        val selected = LiveMessageDraft().edit(TextFieldValue("甲要替换乙", TextRange(4, 1)))
        val inserted = selected.insertEmote(emote("[微笑]"))
        assertEquals("甲[微笑]乙", inserted.message)
        assertEquals(TextRange(inserted.value.text.length - 1), inserted.value.selection)

        val caret = inserted.value.selection.end
        val typed = inserted.value.text.replaceRange(caret, caret, "中")
        assertEquals("甲[微笑]中乙", inserted.edit(TextFieldValue(typed, TextRange(caret + 1))).message)
    }

    @Test fun backspaceBetweenAdjacentEmotesRemovesTheOneBeforeTheCaret() {
        val both = LiveMessageDraft().insertEmote(emote("[微笑]")).insertEmote(emote("[大笑]"))
        assertEquals("[微笑][大笑]", both.message)
        val middle = both.value.text.length / 2
        val selected = both.edit(both.value.copy(selection = TextRange(middle)))
        val remaining = selected.edit(TextFieldValue(selected.value.text.drop(middle), TextRange(0)))
        assertEquals("[大笑]", remaining.message)

        val cleared = remaining.edit(TextFieldValue())
        assertEquals("", cleared.message)
        assertFalse(cleared.canSend)
    }

    @Test fun deletingAnyPartOfAReplyRemovesTheLabelAndKeepsTheFollowingEmote() {
        val chat = LiveChat("发送者", "原文", 0xffffff, 42, 1, 7, buildJsonObject {})
        val reply = LiveMessageDraft.replyingTo(chat)
        val end = reply.value.text.length
        val draft = reply.insertEmote(emote("[微笑]"))
        fun cursor(position: Int) = draft.edit(draft.value.copy(selection = TextRange(position)))
        assertEquals(TextRange(0), cursor(2).value.selection)
        assertEquals(TextRange(end), cursor(end - 1).value.selection)
        for (deleted in listOf(
            cursor(end).edit(TextFieldValue(draft.value.text.removeRange(end - 1, end), TextRange(end - 1))),
            cursor(0).edit(TextFieldValue(draft.value.text.drop(1), TextRange(0))),
        )) {
            assertNull(deleted.reply)
            assertEquals(TextRange(0), deleted.value.selection)
            assertEquals(0, deleted.blocks.single().start)
            assertEquals("[微笑]", deleted.message)
        }
    }

    private fun emote(text: String) = buildJsonObject { put("emoji", text) }
}
