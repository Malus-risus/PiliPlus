package com.example.piliplus

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertHeightIsEqualTo
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertWidthIsEqualTo
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.example.piliplus.feature.browse.BrowseHomeTab
import com.example.piliplus.feature.browse.BrowseScrollAction
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class HomeNavigationParityTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun synchronizedHeaderCollapsesBy52DpAndExpandsWithTheListCorrection() {
        val bars = RootBarState()
        val connection = rootScrollConnection(bars, 2f, true, true, collapseHeader = true)
        compose.setContent {
            MaterialTheme {
                HomeOffsetHeader(bars, RootHeaderState(), true, 1, 2, {}, {}, {})
            }
        }
        compose.onNodeWithTag("home-search-header").assertHeightIsEqualTo(52.dp)
        compose.runOnIdle {
            assertEquals(Offset(0f, -60f), connection.onPreScroll(Offset(0f, -60f), NestedScrollSource.UserInput))
            assertEquals(30f, bars.offset, 0f)
        }
        compose.onNodeWithTag("home-search-header").assertHeightIsEqualTo(22.dp)
        compose.runOnIdle {
            assertEquals(Offset(0f, -44f), connection.onPreScroll(Offset(0f, -100f), NestedScrollSource.UserInput))
        }
        compose.onNodeWithTag("home-search-header").assertHeightIsEqualTo(0.dp)
        compose.runOnIdle {
            assertEquals(Offset(0f, 104f), connection.onPreScroll(Offset(0f, 150f), NestedScrollSource.UserInput))
        }
        compose.onNodeWithTag("home-search-header").assertHeightIsEqualTo(52.dp)
    }

    @Test
    fun refreshOverscrollExpandsHeaderWithoutCorrectingTheListAndFlingUpdatesDoNotCollapseIt() {
        val bars = RootBarState()
        val connection = rootScrollConnection(bars, 2f, true, true, true, canScrollBackward = { false })
        compose.runOnIdle {
            bars.drag(-30f)
            assertEquals(Offset.Zero, connection.onPreScroll(Offset(0f, 40f), NestedScrollSource.UserInput))
            assertEquals(30f, bars.offset, 0f)
            connection.onPostScroll(Offset.Zero, Offset(0f, 40f), NestedScrollSource.UserInput)
            assertEquals(10f, bars.offset, 0f)
            assertEquals(Offset.Zero, connection.onPreScroll(Offset(0f, -20f), NestedScrollSource.SideEffect))
            connection.onPostScroll(Offset(0f, -20f), Offset.Zero, NestedScrollSource.SideEffect)
            assertEquals(10f, bars.offset, 0f)
        }
    }

    @Test
    fun instantHeaderUsesScrollDirectionAndHonorsDisabledHiding() {
        val bars = RootBarState()
        var hide by mutableStateOf(true)
        val connection = rootScrollConnection(bars, 1f, true, false, true)
        compose.setContent {
            MaterialTheme { HomeOffsetHeader(bars, RootHeaderState(), hide, 0, 2, {}, {}, {}) }
        }
        compose.runOnIdle { connection.onPostScroll(Offset(0f, -30f), Offset.Zero, NestedScrollSource.UserInput) }
        compose.onNodeWithTag("home-search-header").assertHeightIsEqualTo(0.dp)
        compose.runOnIdle { connection.onPostScroll(Offset(0f, 30f), Offset.Zero, NestedScrollSource.UserInput) }
        compose.onNodeWithTag("home-search-header").assertHeightIsEqualTo(52.dp)
        compose.runOnIdle {
            connection.onPostScroll(Offset(0f, -30f), Offset.Zero, NestedScrollSource.UserInput)
            hide = false
        }
        compose.onNodeWithTag("home-search-header").assertHeightIsEqualTo(52.dp)
    }

    @Test
    fun searchAvatarMessageAndAllThreeBadgeModesRetainTheirActions() {
        var mode by mutableIntStateOf(0)
        var loggedIn by mutableStateOf(true)
        var searches = 0
        var mine = 0
        var messages = 0
        compose.setContent {
            MaterialTheme {
                HomeOffsetHeader(
                    RootBarState(), RootHeaderState(loggedIn, searchHint = "默认搜索词", unreadMessages = "99+"),
                    false, 1, mode, { searches++ }, { mine++ }, { messages++ },
                )
            }
        }
        compose.onNodeWithText("默认搜索词").assertIsDisplayed()
        compose.onNodeWithTag("home-message-dot", useUnmergedTree = true).assertDoesNotExist()
        compose.onNodeWithTag("home-message-number", useUnmergedTree = true).assertDoesNotExist()
        compose.onNodeWithTag("home-search").performClick()
        compose.onNodeWithTag("home-avatar").performClick()
        compose.onNodeWithTag("home-message").performClick()
        compose.runOnIdle {
            assertEquals(1, searches)
            assertEquals(1, mine)
            assertEquals(1, messages)
            assertEquals(mapOf("hintText" to "默认搜索词"), homeSearchArguments(true, "默认搜索词"))
            assertTrue(homeSearchArguments(false, "默认搜索词").isEmpty())
            mode = 1
        }
        compose.onNodeWithTag("home-message-dot", useUnmergedTree = true).assertIsDisplayed()
        compose.runOnIdle { mode = 2 }
        compose.onNodeWithTag("home-message-number", useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithText("99+", useUnmergedTree = true).assertIsDisplayed()
        compose.runOnIdle { loggedIn = false }
        compose.onNodeWithTag("home-message").assertDoesNotExist()
        compose.onNodeWithTag("home-avatar").performClick()
        compose.runOnIdle { assertEquals(2, mine) }
    }

    @Test
    fun materialLegacyAndFloatingNavigationKeepTagsOrderAndReselectCommands() {
        var style by mutableStateOf(RootNavigationStyle.MATERIAL3)
        var selected by mutableIntStateOf(RootTab.HOME.id)
        var reselect = RootReselectState()
        var now = 1000L
        val commands = mutableListOf<BrowseScrollAction>()
        val tabs = listOf(RootTab.MINE, RootTab.HOME, RootTab.DYNAMICS)
        compose.setContent {
            MaterialTheme {
                RootBottomNavigation(
                    tabs, selected, style == RootNavigationStyle.MATERIAL3, style == RootNavigationStyle.FLOATING,
                    onSelect = { tab ->
                        if (tab.id == selected) {
                            val (next, action) = reselect.selectedAgain(now)
                            reselect = next
                            commands.add(action)
                        } else selected = tab.id
                    },
                )
            }
        }
        for ((kind, tag) in listOf(
            RootNavigationStyle.MATERIAL3 to "root-style-material3",
            RootNavigationStyle.LEGACY to "root-style-legacy",
            RootNavigationStyle.FLOATING to "root-style-floating",
        )) {
            compose.runOnIdle { style = kind }
            compose.onNodeWithTag("root-navigation").assertIsDisplayed()
            compose.onNodeWithTag(tag, useUnmergedTree = true).assertIsDisplayed()
            compose.onNodeWithTag("nav-dynamics").performClick().assertIsSelected()
            compose.onNodeWithTag("nav-profile").assertIsNotSelected()
            compose.onNodeWithTag("nav-home").performClick().assertIsSelected()
        }
        compose.onNodeWithTag("nav-home").performClick()
        compose.runOnIdle { now = 1499L }
        compose.onNodeWithTag("nav-home").performClick()
        compose.runOnIdle { now = 1999L }
        compose.onNodeWithTag("nav-home").performClick()
        compose.runOnIdle {
            assertEquals(listOf(BrowseScrollAction.TOP_OR_REFRESH, BrowseScrollAction.REFRESH,
                BrowseScrollAction.TOP_OR_REFRESH), commands)
        }
    }

    @Test
    fun railAndTabletDrawerHonorHiddenLabelsAndSourceWidths() {
        var drawer by mutableStateOf(false)
        var hide by mutableStateOf(false)
        var selected by mutableIntStateOf(RootTab.HOME.id)
        compose.setContent {
            MaterialTheme {
                Box(Modifier.width(320.dp).height(600.dp)) {
                    RootSideNavigation(
                        RootTab.entries.toList(), selected, hide, drawer, RootHeaderState(), 2,
                        onSelect = { selected = it.id }, onMine = {}, onMessage = {}, onSearch = {},
                    )
                }
            }
        }
        compose.onNodeWithTag("root-navigation").assertWidthIsEqualTo(80.dp)
        compose.onNodeWithTag("root-style-rail", useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithTag("nav-dynamics").performClick().assertIsSelected()
        compose.runOnIdle { drawer = true }
        compose.onNodeWithTag("root-navigation").assertWidthIsEqualTo(130.dp)
        compose.onNodeWithTag("root-style-drawer", useUnmergedTree = true).assertIsDisplayed()
        compose.runOnIdle { hide = true }
        compose.onNodeWithTag("root-navigation").assertWidthIsEqualTo(80.dp)
        compose.onNodeWithText("首页").assertDoesNotExist()
        compose.onNodeWithTag("nav-profile").performClick().assertIsSelected()
    }

    @Test
    fun sourceWindowRuleDefaultTabAndBackUseConfiguredIds() {
        assertTrue(rootUsesBottomNavigation(599f, 400f, false))
        assertFalse(rootUsesBottomNavigation(600f, 400f, false))
        assertTrue(rootUsesBottomNavigation(800f, 800f, false))
        assertFalse(rootUsesBottomNavigation(400f, 800f, true))
        assertEquals(RootNavigationStyle.DRAWER, rootNavigationStyle(false, true, false, true, true))
        assertEquals(RootNavigationStyle.RAIL, rootNavigationStyle(false, true, true, true, false))
        assertEquals(2, initialRootTabId(listOf(2, 0), 1))
        assertEquals(0, initialRootTabId(listOf(2, 0), 0))
        assertEquals(RootBackAction.FIRST_TAB, rootBackAction(listOf(2, 0), 0, false))
        assertEquals(RootBackAction.PLATFORM_HOME, rootBackAction(listOf(2, 0), 2, false))
        assertEquals(RootBackAction.PLATFORM_HOME, rootBackAction(listOf(2, 0), 0, true))
    }

    @Test
    fun homeTabsWarpWithoutRecreatingVisitedListsAndReselectScrollsOnlyTheCurrentTab() {
        lateinit var pager: HomePagerState
        lateinit var scope: CoroutineScope
        val lists = mutableMapOf<Int, LazyListState>()
        val lifecycles = mutableMapOf<Int, Lifecycle>()
        val disposed = mutableListOf<Int>()
        var selectedActions = 0
        compose.setContent {
            MaterialTheme {
                val state = rememberHomePagerState(1)
                val coroutineScope = rememberCoroutineScope()
                SideEffect { pager = state; scope = coroutineScope }
                HomeTabsPager(
                    BrowseHomeTab.entries.toList(), state, HomeSpringDescription(), 24.0,
                    onReselect = { selectedActions++ }, onTabFeedback = {},
                ) { page, _ ->
                    val list = rememberLazyListState()
                    val lifecycle = LocalLifecycleOwner.current.lifecycle
                    SideEffect { lists[page] = list; lifecycles[page] = lifecycle }
                    DisposableEffect(page) { onDispose { disposed.add(page) } }
                    LazyColumn(state = list, modifier = Modifier.fillMaxSize().testTag("feed-$page")) {
                        items(50) { item -> Text("page $page item $item", Modifier.height(40.dp)) }
                    }
                }
            }
        }
        compose.runOnIdle { scope.launch { lists.getValue(1).scrollToItem(10, 7) } }
        compose.mainClock.autoAdvance = false
        compose.runOnIdle { scope.launch { pager.animateToPage(5, 6) } }
        compose.mainClock.advanceTimeByFrame()
        compose.runOnIdle {
            assertEquals(5, pager.selectedIndex)
            assertEquals(4, pager.slotFor(1))
            assertEquals(1, pager.slotFor(4))
            assertEquals(4.0, pager.value.page, 0.01)
        }
        compose.mainClock.advanceTimeBy(160)
        compose.runOnIdle { assertTrue(pager.value.page > 4.0 && pager.value.page < 5.0) }
        compose.mainClock.advanceTimeBy(400)
        compose.mainClock.autoAdvance = true
        compose.onNodeWithTag("home-tab-cinema").assertIsSelected().performClick()
        compose.runOnIdle {
            assertEquals(1, selectedActions)
            assertEquals(10, lists.getValue(1).firstVisibleItemIndex)
            assertEquals(7, lists.getValue(1).firstVisibleItemScrollOffset)
            assertEquals(Lifecycle.State.CREATED, lifecycles.getValue(1).currentState)
            assertTrue(disposed.isEmpty())
            pager.snapToPage(1)
        }
        compose.onNodeWithTag("feed-1").assertIsDisplayed()
        compose.onNodeWithTag("home-tab-recommend").assertIsSelected()
        compose.runOnIdle {
            assertEquals(10, lists.getValue(1).firstVisibleItemIndex)
            assertTrue(lifecycles.getValue(1).currentState.isAtLeast(Lifecycle.State.STARTED))
        }
    }

    @Test
    fun rootPagerRejectsSwipingAndKeepsVisitedPageComposition() {
        lateinit var pager: HomePagerState
        val disposed = mutableListOf<Int>()
        compose.setContent {
            MaterialTheme {
                val state = rememberHomePagerState()
                SideEffect { pager = state }
                HomePager(
                    state, listOf(0, 1, 2), HomeSpringDescription(), 24.0,
                    modifier = Modifier.testTag("root-pager-test"), userScrollEnabled = false,
                ) { page, _ ->
                    DisposableEffect(page) { onDispose { disposed.add(page) } }
                    Text("root $page", Modifier.testTag("root-test-$page"))
                }
            }
        }
        compose.onNodeWithTag("root-pager-test").performTouchInput { swipeLeft() }
        compose.runOnIdle { assertEquals(0, pager.selectedIndex); pager.snapToPage(2) }
        compose.onNodeWithTag("root-test-2").assertIsDisplayed()
        compose.runOnIdle { pager.snapToPage(0) }
        compose.onNodeWithTag("root-test-0").assertIsDisplayed()
        compose.runOnIdle { assertTrue(disposed.isEmpty()) }
    }
}
