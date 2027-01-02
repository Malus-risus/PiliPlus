package com.example.piliplus.feature.browse

import androidx.compose.foundation.text.input.TextFieldBuffer
import androidx.compose.foundation.text.input.delete
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue

internal data class ReplyBlock(
    val start: Int, val end: Int, val raw: String,
    val mid: Long? = null, val image: String? = null, val formula: Boolean = false,
    val emote: Boolean = false, val voteId: String? = null,
) : java.io.Serializable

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

    fun clipboardText(visual: String): String? {
        val range = value.selection
        if (range.collapsed || range.length != visual.length) return null
        val images = blocks.filter { it.image != null && it.start >= range.min && it.end <= range.max }
        if (images.isEmpty()) return null
        val text = StringBuilder(value.text.substring(range.min, range.max))
        for (block in images) text[block.start - range.min] = '\u2003'
        if (!visual.contentEquals(text)) return null
        for (block in images.asReversed()) text.replace(block.start - range.min, block.end - range.min, block.raw)
        return text.toString()
    }

    fun withCrop(index: Int, source: String, result: String): ReplyDraft? {
        if (pictures.getOrNull(index) != source) return null
        return copy(pictures = pictures.toMutableList().also { it[index] = result })
    }

    fun edit(input: TextFieldBuffer): ReplyDraft {
        // Undo may have landed immediately before the next input event.
        if (!input.originalText.contentEquals(value.text)) {
            return edit(TextFieldValue(input.originalText.toString(), input.originalSelection)).edit(input)
        }
        val changes = input.changes
        if (blocks.isNotEmpty() && changes.changeCount > 1) removePartialTokens(input)
        val next = TextFieldValue(input.toString(), input.selection)
        if (changes.changeCount == 0) return edit(next)
        if (changes.changeCount == 1) return edit(next, changes.getOriginalRange(0))

        // A batch can edit both sides of a token without touching the token itself.
        return copy(value = next, blocks = blocks.mapNotNull { block ->
            var shift = 0
            for (i in 0 until changes.changeCount) {
                val old = changes.getOriginalRange(i)
                if (old.min >= block.end) break
                if (old.max > block.start) return@mapNotNull null
                shift += changes.getRange(i).length - old.length
            }
            block.copy(start = block.start + shift, end = block.end + shift)
        })
    }

    private fun removePartialTokens(input: TextFieldBuffer) {
        // Deletions update the live change list. Snapshot the untouched gaps, then work right to left.
        val changes = input.changes
        val gaps = List(changes.changeCount + 1) { i ->
            val start = if (i == 0) 0 else changes.getOriginalRange(i - 1).max
            val end = if (i == changes.changeCount) value.text.length else changes.getOriginalRange(i).min
            val shift = if (i == 0) 0 else changes.getRange(i - 1).max - start
            TextRange(start, end) to shift
        }
        for ((gap, shift) in gaps.asReversed()) {
            for (block in blocks.asReversed()) {
                if (block.start >= gap.min && block.end <= gap.max) continue
                val from = maxOf(block.start, gap.min)
                val to = minOf(block.end, gap.max)
                if (from < to) input.delete(from + shift, to + shift)
            }
        }
    }

    fun edit(next: TextFieldValue, replaced: TextRange? = null): ReplyDraft {
        if (blocks.isEmpty()) return copy(value = next)
        val before = value.text
        val after = next.text
        // A paste can replace an entire mention with identical plain text.
        if (replaced != null) {
            val end = replaced.max + after.length - before.length
            return replaceRange(replaced.min, replaced.max, after.substring(replaced.min, end), next)
        }
        if (before == after) return copy(value = next.copy(selection = TextRange(
            snapOffset(next.selection.start), snapOffset(next.selection.end),
        )))

        // Undo and redo bypass InputTransformation. Keep only unambiguous edges.
        val prefix = before.commonPrefixWith(after).length
        val suffix = before.commonSuffixWith(after).length
        val sharedLength = minOf(before.length, after.length)
        return replace(next, minOf(prefix, sharedLength - suffix),
            before.length - minOf(suffix, sharedLength - prefix))
    }

    private fun snapOffset(offset: Int): Int {
        val block = blocks.firstOrNull { offset > it.start && offset < it.end } ?: return offset
        return if (offset - block.start > block.end - offset) block.end else block.start
    }

    private fun replaceRange(start: Int, end: Int, text: String, next: TextFieldValue? = null): ReplyDraft {
        val first = blocks.firstOrNull { it.end > start && it.start < end }
        val last = blocks.lastOrNull { it.end > start && it.start < end }
        val from = minOf(start, first?.start ?: start)
        val to = maxOf(end, last?.end ?: end)
        if (next != null && from == start && to == end) return replace(next, from, to)
        val caret = from + text.length
        val composing = next?.composition?.takeIf { it.min >= start && it.max <= start + text.length }
            ?.let { TextRange(it.start + from - start, it.end + from - start) }
        return replace(TextFieldValue(value.text.replaceRange(from, to, text), TextRange(caret), composing), from, to)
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
        emote: Boolean = false, voteId: String? = null,
    ): ReplyDraft {
        val insertionRange = if (range.min < 0 || range.max > value.text.length) TextRange(value.text.length) else range
        val draft = replaceRange(insertionRange.min, insertionRange.max, text)
        if (raw == null || text.isEmpty()) return draft
        val end = draft.value.selection.end
        val start = end - text.length
        val block = ReplyBlock(start, end, raw, mid, image, formula, emote, voteId)
        return draft.copy(blocks = (draft.blocks + block).sortedBy { it.start })
    }

    fun insertEmote(text: String, url: String?) =
        insert(if (url == null) text else REPLY_IMAGE_PLACEHOLDER, text, image = url, emote = true)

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
