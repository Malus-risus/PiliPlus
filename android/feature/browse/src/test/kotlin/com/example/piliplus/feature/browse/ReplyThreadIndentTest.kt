package com.example.piliplus.feature.browse

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ReplyThreadIndentTest {
    @Test fun firstLevelReservesOneStepAndOnlyTheCurrentLineResponds() {
        assertEquals(8f, replyIndentDp(0), 0f)
        assertEquals(40f, replyIndentDp(4), 0f)
        assertTrue(hitsReplyLine(4, 33.5f))
        assertTrue(hitsReplyLine(4, 43.5f))
        assertFalse(hitsReplyLine(4, 33.49f))
        assertFalse(hitsReplyLine(4, 43.51f))
        assertFalse(hitsReplyLine(4, 29f))
    }

    @Test fun swipeClampsEachUpdateAndUsesTheReleasePosition() {
        assertEquals(0f, replySwipeDp(-5f, 10f), 0f)
        val limit = replySwipeDp(-30f, -50f)
        assertEquals(-60f, limit, 0f)
        assertTrue(shouldOpenReplyParent(limit))
        assertTrue(shouldOpenReplyParent(replySwipeDp(limit, 8f)))
        assertFalse(shouldOpenReplyParent(replySwipeDp(limit, 8.01f)))
        assertFalse(shouldOpenReplyParent(0f))
    }
}
