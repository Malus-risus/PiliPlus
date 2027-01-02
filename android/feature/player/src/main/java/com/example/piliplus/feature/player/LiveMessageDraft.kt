package com.example.piliplus.feature.player

import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import kotlinx.serialization.json.JsonObject

internal data class LiveDraftBlock(
    val start: Int,
    val end: Int,
    val emote: JsonObject? = null,
    val reply: LiveChat? = null,
)

internal data class LiveMessageDraft(
    val value: TextFieldValue = TextFieldValue(),
    val blocks: List<LiveDraftBlock> = emptyList(),
) {
    val reply: LiveChat? get() = blocks.lastOrNull { it.reply != null }?.reply
    val message: String get() = buildString {
        var index = 0
        for (block in blocks) {
            append(value.text, index, block.start)
            block.emote?.let { append(it.text("emoji")) }
            index = block.end
        }
        append(value.text, index, value.text.length)
    }
    val canSend: Boolean get() = value.text.isNotBlank()

    fun insertEmote(emote: JsonObject): LiveMessageDraft {
        if (emote.text("emoji").isEmpty()) return this
        val start = value.selection.min
        val end = value.selection.max
        val updated = TextFieldValue(value.text.replaceRange(start, end, "￼"), TextRange(start + 1))
        val draft = replace(updated, start, end)
        return draft.copy(blocks = (draft.blocks + LiveDraftBlock(start, start + 1, emote = emote)).sortedBy { it.start })
    }

    fun edit(next: TextFieldValue): LiveMessageDraft {
        val before = value.text
        val after = next.text
        if (blocks.isEmpty()) return copy(value = next)
        if (before == after) {
            fun boundary(offset: Int): Int {
                val block = blocks.firstOrNull { offset > it.start && offset < it.end } ?: return offset
                return if (offset - block.start > block.end - offset) block.end else block.start
            }
            return copy(value = next.copy(selection = TextRange(boundary(next.selection.start), boundary(next.selection.end))))
        }
        val prefix = before.commonPrefixWith(after).length
        val suffix = before.commonSuffixWith(after).length
        val shift = after.length - before.length
        val caret = next.selection.min
        val start = minOf(value.selection.min, caret)
        val end = caret - shift
        val forwardDelete = value.selection.collapsed && caret == value.selection.min && shift < 0
        if (next.selection.collapsed && (end == value.selection.max || forwardDelete) &&
            start <= minOf(prefix, caret, end) && end >= before.length - suffix
        ) return replace(next, start, end)
        val shared = minOf(before.length, after.length)
        return replace(next, minOf(prefix, shared - suffix), before.length - minOf(suffix, shared - prefix))
    }

    private fun replace(next: TextFieldValue, start: Int, end: Int): LiveMessageDraft {
        val shift = next.text.length - value.text.length
        // IMEs can delete a single code unit of a mention even though the cursor skips the block.
        val first = blocks.firstOrNull { start > it.start && start < it.end }?.start ?: start
        val last = blocks.firstOrNull { end > it.start && end < it.end }?.end ?: end
        if (first != start || last != end) {
            val inserted = next.text.substring(start, end + shift)
            val updated = value.text.replaceRange(first, last, inserted)
            return replace(TextFieldValue(updated, TextRange(first + inserted.length)), first, last)
        }
        return LiveMessageDraft(next, blocks.mapNotNull {
            when {
                it.end <= start -> it
                it.start >= end -> it.copy(start = it.start + shift, end = it.end + shift)
                else -> null
            }
        })
    }

    companion object {
        fun replyingTo(chat: LiveChat): LiveMessageDraft {
            val label = "@${chat.name} "
            return LiveMessageDraft(TextFieldValue(label, TextRange(label.length)), listOf(LiveDraftBlock(0, label.length, reply = chat)))
        }
    }
}
