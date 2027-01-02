package com.example.piliplus.feature.account

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.example.piliplus.core.data.AccountRole
import java.io.IOException
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@OptIn(ExperimentalTestApi::class)
@RunWith(AndroidJUnit4::class)
class AccountScreenInstrumentedTest {
    @get:Rule val compose = createComposeRule()
    private val fixture = AccountTestFixture()
    private val notices = CopyOnWriteArrayList<String>()
    private val remoteLoading = CopyOnWriteArrayList<Boolean>()

    @Before fun setUp() = fixture.start()
    @After fun tearDown() = fixture.close()

    @Test fun conflictingFileCannotReplaceAnotherSavedAccountOrItsRoles() = runBlocking {
        val sessions = fixture.sessions
        val original = sessions.exportAccounts()
        val roles = fixture.persistedRoles()
        val binding = sessions.sessionFor(AccountRole.MAIN)
        val pending = checkNotNull(fixture.model.importAccounts {
            """{"200":{"cookies":{"DedeUserID":"100","SESSDATA":"invalid-file"},"type":[0]}}""".byteInputStream()
        })
        withTimeout(AccountTestFixture.TIMEOUT_MS) { pending.join() }
        assertEquals("账号备份格式错误", fixture.model.state.value.error)
        assertTrue(sessions.isCurrent(binding, AccountRole.MAIN))
        assertTrue(original == sessions.exportAccounts())
        assertEquals(roles, fixture.persistedRoles())
    }

    @Test fun slowAccountFileCannotUndoDeletionOrANewerTemporaryGuest() = runBlocking {
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val sessions = fixture.sessions
        sessions.select("200", AccountRole.HEARTBEAT)
        val binding = sessions.sessionFor(AccountRole.MAIN)
        val pending = checkNotNull(fixture.model.importAccounts {
            entered.countDown()
            check(release.await(10, TimeUnit.SECONDS))
            """{
                "100":{"cookies":{"SESSDATA":"old-main"},"type":[0]},
                "200":{"cookies":{"SESSDATA":"new-watch"},"type":[1]}
            }""".byteInputStream()
        })
        try {
            assertTrue(entered.await(10, TimeUnit.SECONDS))
            withTimeout(10_000) {
                sessions.removeAccounts(setOf("100"))
                sessions.selectTemporarily(null, AccountRole.HEARTBEAT)
            }
        } finally {
            release.countDown()
        }
        withTimeout(AccountTestFixture.TIMEOUT_MS) { pending.join() }
        assertFalse(fixture.model.state.value.loading)
        assertEquals("账号信息已更改，已跳过这些账号", fixture.model.state.value.error)
        assertNull(binding.cookieHeader("https://api.bilibili.com/"))
        assertNull(sessions.accountFor(AccountRole.MAIN))
        assertNull(sessions.accountFor(AccountRole.HEARTBEAT))
        assertEquals(listOf("200"), sessions.accounts.value.map { it.id })
        assertEquals("SESSDATA=new-watch", sessions.sessionForAccount("200").cookieHeader("https://api.bilibili.com/"))
        val persisted = fixture.persistedRoles()
        assertNull(persisted[AccountRole.MAIN])
        assertEquals("200", persisted[AccountRole.HEARTBEAT])
    }

    @Test
    fun quickRoleOptionsShowExpiryOnlyForDatedAccountsAndKeepSelectionInDetail() {
        val now = System.currentTimeMillis() / 1000
        val day = 86_400L
        val backup = """{
            "200":{"cookies":{"SESSDATA":"synthetic-past"},"expires_in":${now - 3 * day - day / 2}},
            "300":{"cookies":{"SESSDATA":"synthetic-today"},"expires_in":${now - day / 2}},
            "400":{"cookies":{"SESSDATA":"synthetic-future"},"expires_in":${now + 30_000 * day + day / 2}}
        }"""
        runBlocking { withTimeout(AccountTestFixture.TIMEOUT_MS) { fixture.sessions.importAccounts(backup) } }
        compose.setContent { ScreenContent() }
        openRoles()

        fun quickOption(mid: String) =
            compose.onNode(hasText(mid) and hasClickAction()).performScrollTo().assertIsDisplayed()

        quickOption("0").assertTextEquals("0")
        quickOption("100").assertTextEquals("100").assertIsSelected()
        quickOption("200").assertTextEquals("200", "3 天前到期")
        quickOption("300").assertTextEquals("300", "0 天后到期")
        quickOption("400").assertTextEquals("400", "30000 天后到期").performClick().assertIsSelected()

        compose.onNodeWithText("详细").performClick()
        compose.onAllNodesWithText("到期", substring = true).assertCountEquals(0)
        AccountRole.entries.forEach { roleOption("400", it).assertTextEquals("400").assertIsSelected() }
    }

    @Test
    fun roleDialogEditsAllRolesAndDuplicateConfirmationCommitsOnlyOnce() {
        val beforeRoles = fixture.roleIds()
        val beforePreferences = fixture.preferences()
        val beforeWrites = fixture.store.updateCalls.get()
        compose.setContent { ScreenContent() }
        openRoles()
        compose.onNodeWithText("详细").performClick()
        roleOption("200", AccountRole.MAIN).performScrollTo().performClick()
        roleOption("0", AccountRole.HEARTBEAT).performScrollTo().performClick()
        roleOption("200", AccountRole.VIDEO).performScrollTo().performClick()
        assertEquals(beforeRoles, fixture.roleIds())
        assertEquals(beforePreferences, fixture.preferences())
        val expected = mapOf(
            AccountRole.MAIN to "200",
            AccountRole.HEARTBEAT to null,
            AccountRole.RECOMMEND to "100",
            AccountRole.VIDEO to "200",
        )
        val gate = fixture.store.pauseNextWrite()
        try {
            compose.onNodeWithText("确定").performClick()
            runBlocking { withTimeout(AccountTestFixture.TIMEOUT_MS) { gate.entered.await() } }
            compose.onAllNodesWithText("账号切换").assertCountEquals(1)
            compose.onNodeWithText("确定").assertIsNotEnabled().performClick()
            compose.onNodeWithText("取消").assertIsNotEnabled()
            assertEquals(beforeRoles, fixture.roleIds())
            assertEquals(beforePreferences, fixture.preferences())
            gate.release.complete(Unit)
            compose.waitUntil(timeoutMillis = AccountTestFixture.TIMEOUT_MS) { fixture.model.actions.value.action == null }
            compose.onNodeWithText("账号切换").assertDoesNotExist()
            assertEquals(expected, fixture.roleIds())
            assertEquals(expected, fixture.persistedRoles())
            assertEquals(beforeWrites + 1, fixture.store.updateCalls.get())
        } finally {
            gate.release.complete(Unit)
        }
    }

    @Test
    fun cancellingTheRoleDialogAndReopeningStartsFromCommittedAccounts() {
        val beforePreferences = fixture.preferences()
        val beforeRoles = fixture.roleIds()
        compose.setContent { ScreenContent() }
        openRoles()
        compose.onNode(hasText("200") and hasClickAction()).performClick().assertIsSelected()
        compose.onNodeWithText("取消").performClick()
        compose.onNodeWithText("账号切换").assertDoesNotExist()
        assertEquals(beforePreferences, fixture.preferences())
        assertEquals(beforeRoles, fixture.roleIds())
        openRoles()
        compose.onNode(hasText("100") and hasClickAction()).assertIsSelected()
        compose.onNode(hasText("200") and hasClickAction()).assertIsNotSelected()
        assertTrue(fixture.model.actions.value.roleDraft?.quick == true)
    }

    @Test
    fun localLogoutRunsBothDialogsRemovesOnlyTheSelectedAccountAndDismisses() {
        val beforeRoles = fixture.roleIds()
        compose.setContent { ScreenContent() }
        openLogout()
        logoutOption("200").assertIsOff().performClick().assertIsOn()
        compose.onNodeWithText("确定").performClick()
        compose.onNodeWithText("提示").assertIsDisplayed()
        compose.onNodeWithText("确认要退出以下账号登录吗\n\n200").assertIsDisplayed()
        compose.onNodeWithText("仅登出").performClick()
        compose.waitUntil(timeoutMillis = AccountTestFixture.TIMEOUT_MS) {
            fixture.sessions.accounts.value.map { it.id } == listOf("100")
        }
        compose.onNodeWithText("提示").assertDoesNotExist()
        assertEquals(beforeRoles, fixture.roleIds())
        assertNull(fixture.model.actions.value.action)
        assertEquals(0, fixture.server.requestCount)
        assertTrue(remoteLoading.isEmpty())
    }

    @Test
    fun logoutDialogCannotSelectASameUidLoginImportedAfterOpening() {
        val sessions = fixture.sessions
        val backup = sessions.exportAccounts()
        compose.setContent { ScreenContent() }
        for (button in listOf("仅登出", "确认")) {
            openLogout()
            val original = sessions.accounts.value.first { it.id == "100" }
            runBlocking { withTimeout(AccountTestFixture.TIMEOUT_MS) { sessions.importAccounts(backup) } }
            val replacement = sessions.accounts.value.first { it.id == "100" }
            assertTrue(original.sessionKey != replacement.sessionKey)
            logoutOption("100").performClick()
            compose.onNodeWithText("确定").performClick()
            compose.onNodeWithText(button).performClick()
            compose.waitUntil(timeoutMillis = AccountTestFixture.TIMEOUT_MS) { notices.isNotEmpty() }
            assertEquals(listOf("所选账号已被移除，请重新选择"), notices.toList())
            notices.clear()
            compose.onNodeWithText("提示").assertDoesNotExist()
            assertEquals(replacement, sessions.accounts.value.first { it.id == "100" })
            assertEquals(0, fixture.server.requestCount)
        }
    }

    @Test
    fun cancellingLogoutConfirmationAndReopeningDiscardsSelectedAccounts() {
        val beforePreferences = fixture.preferences()
        compose.setContent { ScreenContent() }
        openLogout()
        compose.onNodeWithText("确定").assertIsNotEnabled()
        logoutOption("100").performClick()
        logoutOption("200").performClick()
        compose.onNodeWithText("确定").performClick()
        compose.onNodeWithText("确认要退出以下账号登录吗\n\n100\n200").assertIsDisplayed()
        compose.onNodeWithText("点错了").performClick()
        compose.onNodeWithText("提示").assertDoesNotExist()
        assertEquals(beforePreferences, fixture.preferences())
        assertEquals(listOf("100", "200"), fixture.sessions.accounts.value.map { it.id })
        openLogout()
        logoutOption("100").assertIsOff()
        logoutOption("200").assertIsOff()
        compose.onNodeWithText("确定").assertIsNotEnabled()
        assertTrue(fixture.model.actions.value.logoutSelection.isEmpty())
        assertEquals(0, fixture.server.requestCount)
    }

    @Test
    fun partialRemoteLogoutClosesConfirmationAndRequiresReselectionToRetry() {
        fixture.remoteFailures = setOf("200")
        compose.setContent { ScreenContent() }
        openLogout()
        logoutOption("100").performClick()
        logoutOption("200").performClick()
        compose.onNodeWithText("确定").performClick()
        compose.onNodeWithText("确认").performClick()
        compose.waitUntil(timeoutMillis = AccountTestFixture.TIMEOUT_MS) {
            fixture.sessions.accounts.value.map { it.id } == listOf("200") && !fixture.model.actions.value.loading
        }
        compose.onNodeWithText("提示").assertDoesNotExist()
        compose.onNodeWithText("确认要退出以下账号登录吗\n\n200").assertDoesNotExist()
        compose.onNodeWithText("确认要退出以下账号登录吗\n\n100\n200").assertDoesNotExist()
        assertTrue(fixture.model.actions.value.logoutSelection.isEmpty())
        assertEquals(listOf("账号 200 退出登录失败"), notices.toList())
        assertEquals(listOf(true, false), remoteLoading.toList())
        fixture.remoteFailures = emptySet()
        openLogout()
        logoutOption("200").assertIsOff().performClick()
        compose.onNodeWithText("确定").performClick()
        compose.onNodeWithText("确认要退出以下账号登录吗\n\n200").assertIsDisplayed()
        compose.onNodeWithText("确认").performClick()
        compose.waitUntil(timeoutMillis = AccountTestFixture.TIMEOUT_MS) {
            fixture.sessions.accounts.value.isEmpty() && fixture.model.actions.value.action == null
        }
        compose.onNodeWithText("提示").assertDoesNotExist()
        assertEquals(3, fixture.server.requestCount)
        assertEquals(listOf(true, false, true, false), remoteLoading.toList())
    }

    @Test
    fun cookieSurvivesLoginFailureAndRestorationAndClearsOnlyForANewSuccess() {
        fixture.rejectLogin = true
        val restoration = StateRestorationTester(compose)
        restoration.setContent { ScreenContent() }
        cookieField().performScrollTo().performTextInput(AccountTestFixture.LOGIN_COOKIE)
        clickLogin()
        awaitLogin()
        assertCookie(AccountTestFixture.LOGIN_COOKIE)
        compose.onNodeWithText("Deliberate login failure").performScrollTo().assertIsDisplayed()
        assertFalse(fixture.model.state.value.signedIn)
        restoration.emulateSavedInstanceStateRestore()
        assertCookie(AccountTestFixture.LOGIN_COOKIE)
        assertEquals(listOf("100", "200"), fixture.sessions.accounts.value.map { it.id })
        fixture.rejectLogin = false
        clickLogin()
        awaitLogin()
        assertTrue(fixture.model.state.value.signedIn)
        assertCookie("")
        assertEquals("300", fixture.sessions.currentAccount.value?.id)
        assertEquals(2, fixture.server.requestCount)
        val nextDraft = "SESSDATA=another-synthetic-draft"
        cookieField().performScrollTo().performTextReplacement(nextDraft)
        restoration.emulateSavedInstanceStateRestore()
        assertCookie(nextDraft)
        assertEquals("300", fixture.sessions.currentAccount.value?.id)
        cookieField().performTextReplacement(AccountTestFixture.LOGIN_COOKIE)
        clickLogin()
        awaitLogin()
        assertCookie("")
        assertTrue(fixture.model.state.value.signedIn)
        assertEquals(3, fixture.server.requestCount)
    }

    @Test
    fun cookiePersistenceFailureRetainsTheInputUntilTheSuccessfulRetry() {
        val beforePreferences = fixture.preferences()
        val beforeRoles = fixture.roleIds()
        fixture.store.failNextWrite(IOException("Deliberate Cookie storage failure"))
        compose.setContent { ScreenContent() }
        cookieField().performScrollTo().performTextInput(AccountTestFixture.LOGIN_COOKIE)
        clickLogin()
        awaitLogin()
        assertCookie(AccountTestFixture.LOGIN_COOKIE)
        compose.onNodeWithText("Deliberate Cookie storage failure").performScrollTo().assertIsDisplayed()
        assertFalse(fixture.model.state.value.signedIn)
        assertEquals(beforePreferences, fixture.preferences())
        assertEquals(beforeRoles, fixture.roleIds())
        assertEquals(listOf("100", "200"), fixture.sessions.accounts.value.map { it.id })
        clickLogin()
        awaitLogin()
        assertCookie("")
        assertTrue(fixture.model.state.value.signedIn)
        assertEquals("300", fixture.sessions.currentAccount.value?.id)
    }

    @Test
    fun configurationRestorationKeepsTheDetailedRoleDraftWithoutCommittingIt() {
        val beforeRoles = fixture.roleIds()
        val beforePreferences = fixture.preferences()
        val restoration = StateRestorationTester(compose)
        restoration.setContent { ScreenContent() }
        openRoles()
        compose.onNodeWithText("详细").performClick()
        roleOption("200", AccountRole.MAIN).performScrollTo().performClick()
        roleOption("0", AccountRole.HEARTBEAT).performScrollTo().performClick()
        restoration.emulateSavedInstanceStateRestore()
        compose.onAllNodesWithText("账号切换").assertCountEquals(1)
        roleOption("200", AccountRole.MAIN).assertIsSelected()
        roleOption("0", AccountRole.HEARTBEAT).assertIsSelected()
        roleOption("100", AccountRole.RECOMMEND).assertIsSelected()
        assertTrue(fixture.model.actions.value.roleDraft?.quick == false)
        assertEquals(beforeRoles, fixture.roleIds())
        assertEquals(beforePreferences, fixture.preferences())
        compose.onNodeWithText("取消").performClick()
        openRoles()
        compose.onNode(hasText("100") and hasClickAction()).assertIsSelected()
        assertEquals(beforeRoles, fixture.model.actions.value.roleDraft?.roles)
    }

    @Test
    fun configurationRestorationKeepsLogoutConfirmationWithoutSendingARequest() {
        val beforePreferences = fixture.preferences()
        val restoration = StateRestorationTester(compose)
        restoration.setContent { ScreenContent() }
        openLogout()
        logoutOption("100").performClick()
        compose.onNodeWithText("确定").performClick()
        restoration.emulateSavedInstanceStateRestore()
        compose.onAllNodesWithText("提示").assertCountEquals(1)
        compose.onNodeWithText("确认要退出以下账号登录吗\n\n100").assertIsDisplayed()
        assertEquals(setOf("100"), fixture.model.actions.value.logoutSelection)
        assertTrue(fixture.model.actions.value.logoutConfirmation)
        assertEquals(beforePreferences, fixture.preferences())
        assertEquals(0, fixture.server.requestCount)
        compose.onNodeWithText("点错了").performClick()
        openLogout()
        logoutOption("100").assertIsOff()
        assertTrue(fixture.model.actions.value.logoutSelection.isEmpty())
    }

    @Test
    fun successfulCookieLoginDismissesTheStandaloneActionDialogExactlyOnce() {
        val dismissals = AtomicInteger()
        compose.setContent {
            CompositionLocalProvider(LocalViewModelStoreOwner provides fixture.owner) {
                MaterialTheme {
                    AccountActionDialog(
                        sessions = fixture.sessions,
                        repository = fixture.repository,
                        action = AccountDialogAction.SWITCH,
                        onDismiss = { dismissals.incrementAndGet() },
                        onNotice = { notices.add(it) },
                        onRemoteLoading = { remoteLoading.add(it) },
                    )
                }
            }
        }
        compose.onNodeWithText("账号切换").assertIsDisplayed()
        compose.runOnIdle { fixture.model.loginCookie(AccountTestFixture.LOGIN_COOKIE) }
        awaitLogin()
        compose.waitUntil(timeoutMillis = AccountTestFixture.TIMEOUT_MS) { dismissals.get() == 1 }
        compose.onNodeWithText("账号切换").assertDoesNotExist()
        assertTrue(fixture.model.state.value.signedIn)
        assertNull(fixture.model.actions.value.action)
        assertEquals("300", fixture.sessions.currentAccount.value?.id)
        compose.runOnIdle { assertEquals(1, dismissals.get()) }
    }

    @Test
    fun loginIconDismissesTheRoleDialogBeforeCallingTheNavigationCallback() {
        val dismissals = AtomicInteger()
        val loginRequests = AtomicInteger()
        compose.setContent {
            CompositionLocalProvider(LocalViewModelStoreOwner provides fixture.owner) {
                MaterialTheme {
                    AccountActionDialog(
                        sessions = fixture.sessions,
                        repository = fixture.repository,
                        action = AccountDialogAction.SWITCH,
                        onDismiss = { dismissals.incrementAndGet() },
                        onNotice = { notices.add(it) },
                        onRemoteLoading = { remoteLoading.add(it) },
                        onLogin = {
                            assertNull(fixture.model.actions.value.action)
                            loginRequests.incrementAndGet()
                        },
                    )
                }
            }
        }
        compose.onNodeWithContentDescription("登录").performClick()
        compose.onNodeWithText("账号切换").assertDoesNotExist()
        compose.runOnIdle {
            assertEquals(1, dismissals.get())
            assertEquals(1, loginRequests.get())
            assertNull(fixture.model.actions.value.action)
        }
        assertEquals(0, fixture.server.requestCount)
    }

    @Composable
    private fun ScreenContent() {
        CompositionLocalProvider(LocalViewModelStoreOwner provides fixture.owner) {
            MaterialTheme {
                AccountScreen(
                    sessions = fixture.sessions,
                    repository = fixture.repository,
                    settings = fixture.settings,
                    onBack = {},
                    onNotice = { notices.add(it) },
                    onRemoteLoading = { remoteLoading.add(it) },
                )
            }
        }
    }

    private fun openRoles() {
        compose.onNodeWithText("切换账号").performScrollTo().performClick()
        compose.onNodeWithText("账号切换").assertIsDisplayed()
    }

    private fun openLogout() {
        compose.onNodeWithText("退出登录").performScrollTo().performClick()
        compose.onNodeWithText("选择要登出的账号uid").assertIsDisplayed()
    }

    private fun roleOption(mid: String, role: AccountRole): SemanticsNodeInteraction {
        val options = compose.onAllNodes(hasText(mid) and hasClickAction())
        options.assertCountEquals(AccountRole.entries.size)
        return options[role.ordinal]
    }

    private fun logoutOption(mid: String): SemanticsNodeInteraction =
        compose.onNode(hasText(mid) and hasClickAction())

    private fun cookieField(): SemanticsNodeInteraction = compose.onNode(hasSetTextAction())

    private fun assertCookie(expected: String) {
        assertEquals(expected, cookieField().fetchSemanticsNode().config[SemanticsProperties.EditableText].text)
    }

    private fun clickLogin() {
        compose.onNode(hasText("登录") and hasClickAction()).performScrollTo().performClick()
    }

    private fun awaitLogin() {
        compose.waitUntil(timeoutMillis = AccountTestFixture.TIMEOUT_MS) { !fixture.model.state.value.loading }
        compose.waitForIdle()
    }
}
