package com.example.piliplus.feature.browse

import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue

internal data class ReplyBlock(
    val start: Int, val end: Int, val raw: String,
    val mid: Long? = null, val image: String? = null, val formula: Boolean = false,
    val imageSize: Int = 24,
)

internal data class ReplyDraft(
    val item: BrowseItem? = null,
    val value: TextFieldValue = TextFieldValue(),
    val blocks: List<ReplyBlock> = emptyList(),
    val pictures: List<String> = emptyList(),
    val sync: Boolean = false,
) {
    val message: String get() = buildString {
        var start = 0
        for (block in blocks) {
            append(value.text, start, block.start)
            if (block.formula || block.mid != null) append(value.text, block.start, block.end)
            else append(block.raw)
            start = block.end
        }
        append(value.text, start, value.text.length)
    }

    val mentions: Map<String, Long> get() = buildMap {
        for (block in blocks) if (block.mid != null) putIfAbsent(block.raw, block.mid)
    }

    fun withCrop(index: Int, source: String, result: String): ReplyDraft? {
        if (pictures.getOrNull(index) != source) return null
        return copy(pictures = pictures.toMutableList().also { it[index] = result })
    }

    fun edit(next: TextFieldValue): ReplyDraft {
        val before = value.text
        val after = next.text
        if (before == after || blocks.isEmpty()) return copy(value = next)
        val prefix = before.commonPrefixWith(after).length
        val suffix = before.commonSuffixWith(after).length
        val shift = after.length - before.length
        val selection = value.selection
        val caret = next.selection.min
        val start = if (selection.collapsed) minOf(selection.min, caret) else selection.min
        val end = caret - shift
        val forwardDelete = selection.collapsed && caret == selection.min && shift < 0
        if (next.selection.collapsed && (end == selection.max || forwardDelete) &&
            start <= minOf(prefix, caret, end) && end >= before.length - suffix
        ) {
            return replace(next, start, end)
        }

        // shortcut: keep only unambiguous edges until the editor supplies actual edit ranges.
        val sharedLength = minOf(before.length, after.length)
        return replace(next, minOf(prefix, sharedLength - suffix),
            before.length - minOf(suffix, sharedLength - prefix))
    }

    private fun replace(next: TextFieldValue, start: Int, end: Int): ReplyDraft {
        val shift = next.text.length - value.text.length
        return copy(value = next, blocks = blocks.mapNotNull {
            when {
                it.end <= start -> it
                it.start >= end -> it.copy(start = it.start + shift, end = it.end + shift)
                else -> null
            }
        })
    }

    fun insertMentions(users: List<ReplyMention>, typedAt: Boolean): ReplyDraft {
        var draft = this
        for ((index, user) in users.withIndex()) {
            val cursor = draft.value.selection
            val replaceAt = index == 0 && typedAt && cursor.collapsed &&
                draft.value.text.getOrNull(cursor.end - 1) == '@'
            val range = if (replaceAt) TextRange(cursor.end - 1, cursor.end) else cursor
            draft = draft.insert("@${user.name} ", user.name, user.mid, range = range)
        }
        return draft
    }

    fun insert(
        text: String, raw: String? = null, mid: Long? = null, image: String? = null,
        formula: Boolean = false, range: TextRange = value.selection,
        imageSize: Int = 24,
    ): ReplyDraft {
        val insertionRange = if (range.min < 0 || range.max > value.text.length) TextRange(value.text.length) else range
        val start = insertionRange.min
        val end = start + text.length
        val next = TextFieldValue(value.text.replaceRange(start, insertionRange.max, text), TextRange(end))
        val draft = replace(next, start, insertionRange.max)
        if (raw == null || text.isEmpty()) return draft
        val block = ReplyBlock(start, end, raw, mid, image, formula, imageSize)
        return draft.copy(blocks = (draft.blocks + block).sortedBy { it.start })
    }

    fun toggleFormulas(notice: (String) -> Unit): ReplyDraft {
        val active = blocks.filter { it.formula }
        if (active.isNotEmpty()) return active.asReversed().fold(this) { draft, block ->
            draft.insert(block.raw, range = TextRange(block.start, block.end))
        }
        if (value.text.isBlank()) return this
        val (spans, warnings) = replyFormulas(value.text)
        if (warnings.isNotEmpty()) {
            val reason = if (spans.isEmpty()) "公式未能识别" else "无法识别"
            notice("$reason：${warnings.joinToString("、")}（已保留原文）")
        } else if (spans.isEmpty()) notice("未发现用 \$ 括起的公式")
        return spans.asReversed().fold(this) { draft, span ->
            if (blocks.any { it.start < span.end && it.end > span.start }) draft
            else draft.insert(span.converted, value.text.substring(span.start, span.end), formula = true,
                range = TextRange(span.start, span.end))
        }
    }
}
