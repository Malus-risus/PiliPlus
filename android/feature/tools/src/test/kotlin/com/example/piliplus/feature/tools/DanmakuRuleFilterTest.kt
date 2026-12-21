package com.example.piliplus.feature.tools

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DanmakuRuleFilterTest {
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
    @Test fun disabledAndMalformedRulesDoNotFilter() {
        val filter = DanmakuRuleFilter(listOf(DanmakuRule("1", DanmakuRuleType.WORD, "hi", enabled = false), DanmakuRule("2", DanmakuRuleType.REGEX, "[")))
        assertFalse(filter.blocks("hi"))
    }
}
