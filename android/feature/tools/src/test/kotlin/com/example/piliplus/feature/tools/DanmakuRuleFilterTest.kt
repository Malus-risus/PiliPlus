package com.example.piliplus.feature.tools

import com.example.piliplus.core.data.DanmakuRule
import com.example.piliplus.core.data.DanmakuRuleFilter
import com.example.piliplus.core.data.DanmakuRuleType
import com.example.piliplus.core.data.videoUidHash
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DanmakuRuleFilterTest {
    @Test fun playerCountIncludesOnlyEffectiveRulesAndDistinctSenders() {
        val filter = DanmakuRuleFilter(listOf(
            DanmakuRule("a", DanmakuRuleType.WORD, "word"),
            DanmakuRule("b", DanmakuRuleType.WORD, "word"),
            DanmakuRule("c", DanmakuRuleType.USER, "sender"),
            DanmakuRule("d", DanmakuRuleType.USER, "sender"),
            DanmakuRule("e", DanmakuRuleType.REGEX, "/abc/"),
            DanmakuRule("f", DanmakuRuleType.REGEX, "["),
            DanmakuRule("g", DanmakuRuleType.USER, "off", enabled = false),
        ))
        assertEquals(4, filter.count)
    }

    @Test fun literalWordsStayCaseSensitive() {
        val filter = DanmakuRuleFilter(listOf(DanmakuRule("1", DanmakuRuleType.WORD, "ABC")))
        assertTrue(filter.blocks("xABCx"))
        assertFalse(filter.blocks("abc"))
    }
    @Test fun slashWrappedRegexIgnoresCase() {
        val filter = DanmakuRuleFilter(listOf(DanmakuRule("1", DanmakuRuleType.REGEX, "/^spam[0-9]+$/")))
        assertTrue(filter.blocks("SPAM123"))
        assertFalse(filter.blocks("spam"))
    }
    @Test fun userHashDoesNotCompareWithText() {
        val filter = DanmakuRuleFilter(listOf(DanmakuRule("1", DanmakuRuleType.USER, "aabbcc")))
        assertTrue(filter.blocks("hello", "aabbcc"))
        assertFalse(filter.blocks("aabbcc", "other"))
    }
    @Test fun uidHashesUseAsciiCrc32WithoutPaddingOrCaseConversion() {
        assertEquals("cbf43926", videoUidHash("123456789"))
        assertEquals("a6216d9", videoUidHash("33")) // Independent CRC32; the leading zero is not padded.
        listOf("", "+123", "12a", "１２３").forEach { assertTrue(runCatching { videoUidHash(it) }.isFailure) }
    }
    @Test fun regexNormalizationOnlyRemovesMatchingOuterSlashes() {
        assertEquals("^spam$", DanmakuRuleFilter.normalizeRegex("/^spam$/"))
        assertEquals("/spam", DanmakuRuleFilter.normalizeRegex("/spam"))
        val filter = DanmakuRuleFilter(listOf(
            DanmakuRule("word", DanmakuRuleType.WORD, "a.b"),
            DanmakuRule("regex", DanmakuRuleType.REGEX, "/^spam$/"),
            DanmakuRule("disabled", DanmakuRuleType.USER, "ignored", enabled = false),
        ))
        assertTrue(filter.blocks("a.b"))
        assertFalse(filter.blocks("axb", "ignored"))
        assertTrue(filter.blocks("SPAM"))
    }
    @Test fun disabledAndMalformedRulesDoNotFilter() {
        val filter = DanmakuRuleFilter(listOf(DanmakuRule("1", DanmakuRuleType.WORD, "hi", enabled = false), DanmakuRule("2", DanmakuRuleType.REGEX, "[")))
        assertFalse(filter.blocks("hi"))
    }
}
