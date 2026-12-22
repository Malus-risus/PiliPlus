package com.example.piliplus.feature.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class BarSettingStateTest {
    @Test
    fun keysResolveOnlyTheTwoSupportedBars() {
        assertEquals(BarSettingKind.HOME_TABS, BarSettingKind.fromKey("tabBarSort"))
        assertEquals(BarSettingKind.NAVIGATION, BarSettingKind.fromKey("navBarSort"))
        for (key in listOf("", "TABBarSort", "navBar", "barSetting?key=tabBarSort")) {
            assertNull(BarSettingKind.fromKey(key))
        }
        assertEquals(listOf("直播", "推荐", "热门", "分区", "番剧", "影视"), BarSettingKind.HOME_TABS.labels)
        assertEquals(listOf("首页", "动态", "我的"), BarSettingKind.NAVIGATION.labels)
    }

    @Test
    fun missingCacheEnablesEveryDefaultBar() {
        for (kind in BarSettingKind.entries) {
            val state = BarSettingState.load(kind, null)
            assertEquals(kind.labels.indices.toList(), state.enabledIndices)
            assertEquals(kind.labels, state.items.map { it.label })
            assertTrue(state.items.all { it.enabled })
        }
    }

    @Test
    fun emptyCacheKeepsEveryRowDisabled() {
        val state = BarSettingState.load(BarSettingKind.NAVIGATION, emptyList())
        assertEquals(listOf(0, 1, 2), state.items.map { it.index })
        assertTrue(state.enabledIndices.isEmpty())
        assertTrue(state.items.none { it.enabled })
    }

    @Test
    fun cachedOrderIgnoresDuplicatesAndInvalidIndices() {
        val state = BarSettingState.load(BarSettingKind.HOME_TABS, listOf(5, -1, 1, 5, 6))
        assertEquals(listOf(5, 1, 0, 2, 3, 4), state.items.map { it.index })
        assertEquals(listOf(5, 1), state.enabledIndices)
        assertEquals(listOf("影视", "推荐", "直播", "热门", "分区", "番剧"), state.items.map { it.label })
    }

    @Test
    fun toggleUsesTheBarIdentityAfterReordering() {
        val state = BarSettingState.load(BarSettingKind.HOME_TABS, listOf(5, 1))
        val changed = state.toggle(5).toggle(3)
        assertEquals(listOf(1, 3), changed.enabledIndices)
        assertFalse(changed.items.first().enabled)
        assertEquals(listOf(5, 1), state.enabledIndices)
        assertEquals(changed, changed.toggle(99))
    }

    @Test
    fun moveUsesFinalPositionsAndPreservesEnabledFlags() {
        val state = BarSettingState.load(BarSettingKind.NAVIGATION, listOf(2, 0))
        val moved = state.move(0, 2)
        assertEquals(listOf(0, 1, 2), moved.items.map { it.index })
        assertEquals(listOf(0, 2), moved.enabledIndices)
        assertEquals(state.items, moved.move(2, 0).items)
        assertEquals(listOf(2, 0, 1), state.items.map { it.index })
        for ((from, to) in listOf(-1 to 0, 0 to 3, 3 to 0, 1 to 1)) {
            assertSame(state, state.move(from, to))
        }
    }
}
