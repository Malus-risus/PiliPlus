package com.example.piliplus.feature.account

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.example.piliplus.core.data.AccountRole
import java.io.IOException
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import mockwebserver3.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class AccountViewModelInstrumentedTest {
    @get:Rule val compose = createComposeRule()
    private val fixture = AccountTestFixture()

    @Before fun setUp() = fixture.start()
    @After fun tearDown() = fixture.close()

    @Test
    fun detailedRoleConfirmationPublishesOnePersistedAssignmentWithoutIntermediateRoles() {
        val beforeRoles = fixture.roleIds()
        val beforePreferences = fixture.preferences()
        val beforeWrites = fixture.store.updateCalls.get()
        val selected = mapOf(
            AccountRole.MAIN to "200",
            AccountRole.HEARTBEAT to null,
            AccountRole.RECOMMEND to "100",
            AccountRole.VIDEO to "200",
        )
        val observed = CopyOnWriteArrayList<Map<AccountRole, String?>>()
        val observer = CoroutineScope(Dispatchers.Unconfined).launch(start = CoroutineStart.UNDISPATCHED) {
            fixture.sessions.roleAccounts.collect { roles -> observed.add(roles.mapValues { it.value?.id }) }
        }
        val gate = fixture.store.pauseNextWrite()
        try {
            val job = compose.runOnIdle {
                fixture.model.openAction(AccountDialogAction.SWITCH)
                fixture.model.toggleRoleDetail()
                selected.forEach { (role, id) -> fixture.model.selectRoleDraft(id, role) }
                assertEquals(beforeRoles, fixture.roleIds())
                assertEquals(beforeWrites, fixture.store.updateCalls.get())
                val first = fixture.model.confirmRoles()
                assertNotNull(first)
                assertNull("A second confirmation cannot start another commit", fixture.model.confirmRoles())
                fixture.model.selectRoleDraft("100", AccountRole.MAIN)
                fixture.model.dismissAction()
                assertEquals(selected, fixture.model.actions.value.roleDraft?.roles)
                assertTrue(fixture.model.actions.value.loading)
                first
            }
            awaitGate(gate)
            assertEquals(beforeRoles, fixture.roleIds())
            assertEquals(beforePreferences, fixture.preferences())
            assertEquals(beforeWrites + 1, fixture.store.updateCalls.get())
            gate.release.complete(Unit)
            await(job)
            assertEquals(selected, fixture.roleIds())
            assertEquals(selected, fixture.persistedRoles())
            assertTrue("No incomplete role map is published", observed.all { it == beforeRoles || it == selected })
            assertEquals(beforeRoles, observed.first())
            assertEquals(selected, observed.last())
            assertEquals(beforeWrites + 1, fixture.store.updateCalls.get())
            assertFalse(beforePreferences == fixture.preferences())
            assertNull(fixture.model.actions.value.action)
        } finally {
            gate.release.complete(Unit)
            observer.cancel()
        }
    }

    @Test
    fun cancellingAndReopeningDiscardsEveryUncommittedRoleEdit() {
        val beforeRoles = fixture.roleIds()
        val beforePreferences = fixture.preferences()
        val beforeWrites = fixture.store.updateCalls.get()
        compose.runOnIdle {
            fixture.model.openAction(AccountDialogAction.SWITCH)
            fixture.model.toggleRoleDetail()
            fixture.model.selectRoleDraft("200", AccountRole.MAIN)
            fixture.model.selectRoleDraft(null, AccountRole.VIDEO)
            fixture.model.dismissAction()
            assertNull(fixture.model.actions.value.action)
            fixture.model.openAction(AccountDialogAction.SWITCH)
            assertEquals(beforeRoles, fixture.model.actions.value.roleDraft?.roles)
            assertTrue(fixture.model.actions.value.roleDraft?.quick == true)
        }
        assertEquals(beforeRoles, fixture.roleIds())
        assertEquals(beforePreferences, fixture.preferences())
        assertEquals(beforeWrites, fixture.store.updateCalls.get())
    }

    @Test
    fun quickConfirmationUsesTheMainDraftForAllFourRoles() {
        val beforeWrites = fixture.store.updateCalls.get()
        val job = compose.runOnIdle {
            fixture.model.openAction(AccountDialogAction.SWITCH)
            fixture.model.toggleRoleDetail()
            fixture.model.selectRoleDraft("200", AccountRole.MAIN)
            fixture.model.selectRoleDraft(null, AccountRole.VIDEO)
            fixture.model.toggleRoleDetail()
            fixture.model.confirmRoles()
        }
        await(job)
        val expected = AccountRole.entries.associateWith { "200" }
        assertEquals(expected, fixture.roleIds())
        assertEquals(expected, fixture.persistedRoles())
        assertEquals(beforeWrites + 1, fixture.store.updateCalls.get())
        assertNull(fixture.model.actions.value.action)
    }

    @Test
    fun partialRemoteLogoutClosesConfirmationAndReportsFailedAccounts() {
        fixture.remoteFailures = setOf("200")
        val notices = CopyOnWriteArrayList<String>()
        val loading = CopyOnWriteArrayList<Boolean>()
        val job = compose.runOnIdle {
            selectLogout("100", "200")
            fixture.model.logoutSelected(remote = true, onNotice = { notices.add(it) }, onRemoteLoading = { loading.add(it) })
        }
        await(job)
        assertEquals(listOf("200"), fixture.sessions.accounts.value.map { it.id })
        assertNull(fixture.model.actions.value.action)
        assertFalse(fixture.model.actions.value.logoutConfirmation)
        assertTrue(fixture.model.actions.value.logoutSelection.isEmpty())
        assertNull(fixture.model.actions.value.error)
        assertEquals(listOf("账号 200 退出登录失败"), notices.toList())
        assertEquals(listOf(true, false), loading.toList())
        assertFalse(fixture.model.actions.value.loading)
        assertFalse(fixture.model.actions.value.remoteLoading)
        assertTrue(fixture.roleIds().values.all { it == null })
        assertTrue(fixture.persistedRoles().values.all { it == null })
        assertEquals(2, fixture.server.requestCount)
    }

    @Test
    fun partialLogoutStaysBusyUntilTheSuccessfulAccountRemovalCommits() {
        fixture.remoteFailures = setOf("200")
        val beforePreferences = fixture.preferences()
        val beforeWrites = fixture.store.updateCalls.get()
        val gate = fixture.store.pauseNextWrite()
        try {
            val job = compose.runOnIdle {
                selectLogout("100", "200")
                fixture.model.logoutSelected(remote = true)
            }
            awaitGate(gate)
            compose.runOnIdle {
                assertEquals(setOf("100", "200"), fixture.model.actions.value.logoutSelection)
                assertTrue(fixture.model.actions.value.loading)
                assertNull(fixture.model.logoutSelected(remote = true))
                fixture.model.dismissAction()
                assertEquals(AccountDialogAction.LOGOUT, fixture.model.actions.value.action)
            }
            assertEquals(beforePreferences, fixture.preferences())
            assertEquals(listOf("100", "200"), fixture.sessions.accounts.value.map { it.id })
            assertEquals(2, fixture.server.requestCount)
            gate.release.complete(Unit)
            await(job)
            assertEquals(listOf("200"), fixture.sessions.accounts.value.map { it.id })
            assertNull(fixture.model.actions.value.action)
            assertTrue(fixture.model.actions.value.logoutSelection.isEmpty())
            assertFalse(fixture.model.actions.value.loading)
            assertEquals(beforeWrites + 1, fixture.store.updateCalls.get())
        } finally {
            gate.release.complete(Unit)
        }
    }

    @Test
    fun remoteSuccessDoesNotRemoveOrOfferToRetryAReimportedAccount() {
        val initial = fixture.sessions.accounts.value.first { it.id == "100" }
        val backup = fixture.sessions.exportAccounts()
        val notices = CopyOnWriteArrayList<String>()
        await(compose.runOnIdle {
            selectLogout("100")
            fixture.model.logoutSelected(remote = true, onNotice = { notices.add(it) }, onRemoteLoading = { loading ->
                if (!loading) runBlocking { withTimeout(10_000) { fixture.sessions.importAccounts(backup) } }
            })
        })
        val replacement = fixture.sessions.accounts.value.first { it.id == "100" }
        assertTrue(initial.sessionKey != replacement.sessionKey)
        assertEquals(listOf("所选账号均退出登录失败"), notices.toList())
        assertNull(fixture.model.actions.value.action)
        assertTrue(fixture.model.actions.value.logoutSelection.isEmpty())
        assertEquals(1, fixture.server.requestCount)
    }

    @Test
    fun retryAfterPartialFailureSendsOnlyTheRemainingAccount() {
        fixture.remoteFailures = setOf("200")
        await(compose.runOnIdle {
            selectLogout("100", "200")
            fixture.model.logoutSelected(remote = true)
        })
        fixture.takeRequest()
        fixture.takeRequest()
        assertNull(fixture.model.actions.value.action)
        fixture.remoteFailures = emptySet()
        await(compose.runOnIdle {
            selectLogout("200")
            fixture.model.logoutSelected(remote = true)
        })
        assertEquals("200", cookieFields(fixture.takeRequest())["DedeUserID"])
        assertEquals(3, fixture.server.requestCount)
        assertTrue(fixture.sessions.accounts.value.isEmpty())
        assertNull(fixture.model.actions.value.action)
    }

    @Test
    fun eachRemoteLogoutRequestUsesItsTargetAccountCookiesAndCsrf() {
        assertEquals("100", fixture.sessions.currentAccount.value?.id)
        await(compose.runOnIdle {
            selectLogout("100", "200")
            fixture.model.logoutSelected(remote = true)
        })
        val requests = listOf(fixture.takeRequest(), fixture.takeRequest())
        val byAccount = requests.associateBy { cookieFields(it)["DedeUserID"] }
        assertEquals(setOf("100", "200"), byAccount.keys)
        byAccount.forEach { (id, request) ->
            val cookies = cookieFields(request)
            assertEquals("synthetic-session-$id", cookies["SESSDATA"])
            assertEquals("synthetic-csrf-$id", cookies["bili_jct"])
            assertTrue(request.requestLine.startsWith("POST /login/exit/v2 "))
            val fields = request.body!!.utf8().split('&').associate {
                it.substringBefore('=') to it.substringAfter('=')
            }
            for (name in listOf("biliCSRF", "csrf", "csrf_token")) {
                assertEquals("Each CSRF field belongs to account $id", "synthetic-csrf-$id", fields[name])
            }
        }
        assertEquals(2, fixture.server.requestCount)
        assertTrue(fixture.sessions.accounts.value.isEmpty())
        assertNull(fixture.model.actions.value.action)
    }

    @Test
    fun totalRemoteFailureKeepsTheSelectionAndDoesNotWriteLocalStorage() {
        fixture.remoteFailures = setOf("100", "200")
        val beforePreferences = fixture.preferences()
        val beforeRoles = fixture.roleIds()
        val beforeWrites = fixture.store.updateCalls.get()
        val notices = CopyOnWriteArrayList<String>()
        val loading = CopyOnWriteArrayList<Boolean>()
        await(compose.runOnIdle {
            selectLogout("100", "200")
            fixture.model.logoutSelected(remote = true, onNotice = { notices.add(it) }, onRemoteLoading = { loading.add(it) })
        })
        assertEquals(listOf("100", "200"), fixture.sessions.accounts.value.map { it.id })
        assertEquals(beforeRoles, fixture.roleIds())
        assertEquals(beforePreferences, fixture.preferences())
        assertEquals(beforeWrites, fixture.store.updateCalls.get())
        assertEquals(setOf("100", "200"), fixture.model.actions.value.logoutSelection)
        assertEquals(AccountDialogAction.LOGOUT, fixture.model.actions.value.action)
        assertTrue(fixture.model.actions.value.logoutConfirmation)
        assertFalse(fixture.model.actions.value.loading)
        assertFalse(fixture.model.actions.value.remoteLoading)
        assertEquals(listOf("所选账号均退出登录失败"), notices.toList())
        assertEquals(listOf(true, false), loading.toList())
    }

    @Test
    fun duplicateOpenRequestsKeepTheSameRoleDraftAndLogoutSelection() {
        val beforeWrites = fixture.store.updateCalls.get()
        compose.runOnIdle {
            fixture.model.openAction(AccountDialogAction.SWITCH)
            fixture.model.selectRoleDraft("200")
            val roleState = fixture.model.actions.value
            repeat(3) { fixture.model.openAction(AccountDialogAction.SWITCH) }
            assertSame(roleState, fixture.model.actions.value)
            fixture.model.dismissAction()
            fixture.model.openAction(AccountDialogAction.LOGOUT)
            fixture.model.toggleLogoutAccount("200")
            val logoutState = fixture.model.actions.value
            repeat(3) { fixture.model.openAction(AccountDialogAction.LOGOUT) }
            assertSame(logoutState, fixture.model.actions.value)
            fixture.model.confirmLogoutSelection()
            fixture.model.confirmLogoutSelection()
            assertEquals(setOf("200"), fixture.model.actions.value.logoutSelection)
        }
        assertEquals(beforeWrites, fixture.store.updateCalls.get())
        assertEquals(0, fixture.server.requestCount)
    }

    @Test
    fun duplicateRemoteDestructiveClicksStartOneHttpBatchAndOneLocalCommit() {
        val beforeWrites = fixture.store.updateCalls.get()
        val job = compose.runOnIdle {
            selectLogout("100", "200")
            val first = fixture.model.logoutSelected(remote = true)
            assertNotNull(first)
            assertNull(fixture.model.logoutSelected(remote = true))
            assertNull(fixture.model.logoutSelected(remote = false))
            fixture.model.openAction(AccountDialogAction.LOGOUT)
            fixture.model.dismissAction()
            assertTrue(fixture.model.actions.value.loading)
            assertEquals(setOf("100", "200"), fixture.model.actions.value.logoutSelection)
            first
        }
        await(job)
        assertEquals(2, fixture.server.requestCount)
        assertEquals(beforeWrites + 1, fixture.store.updateCalls.get())
        assertTrue(fixture.sessions.accounts.value.isEmpty())
        assertNull(fixture.model.actions.value.action)
    }

    @Test
    fun localLogoutClosesImmediatelyAndDuplicateClicksCannotRepeatDeletion() {
        val beforeWrites = fixture.store.updateCalls.get()
        val beforePreferences = fixture.preferences()
        val gate = fixture.store.pauseNextWrite()
        try {
            val job = compose.runOnIdle {
                selectLogout("100")
                val first = fixture.model.logoutSelected(remote = false)
                assertNull(fixture.model.actions.value.action)
                assertNull(fixture.model.logoutSelected(remote = false))
                fixture.model.openAction(AccountDialogAction.LOGOUT)
                assertNull(fixture.model.actions.value.action)
                first
            }
            awaitGate(gate)
            assertEquals(listOf("100", "200"), fixture.sessions.accounts.value.map { it.id })
            assertTrue(fixture.roleIds().values.all { it == null })
            assertEquals(beforePreferences, fixture.preferences())
            gate.release.complete(Unit)
            await(job)
            assertEquals(listOf("200"), fixture.sessions.accounts.value.map { it.id })
            assertEquals(beforeWrites + 1, fixture.store.updateCalls.get())
            assertEquals(0, fixture.server.requestCount)
            assertNull(fixture.model.actions.value.action)
        } finally {
            gate.release.complete(Unit)
        }
    }

    @Test
    fun rolePersistenceFailureKeepsTheDraftAndAllowsAnAtomicRetry() {
        val beforeRoles = fixture.roleIds()
        val beforePreferences = fixture.preferences()
        val beforeWrites = fixture.store.updateCalls.get()
        fixture.store.failNextWrite(IOException("Deliberate role persistence failure"))
        await(compose.runOnIdle {
            fixture.model.openAction(AccountDialogAction.SWITCH)
            fixture.model.selectRoleDraft("200")
            fixture.model.confirmRoles()
        })
        assertEquals(beforeRoles, fixture.roleIds())
        assertEquals(beforePreferences, fixture.preferences())
        assertEquals("100", fixture.sessions.currentAccount.value?.id)
        assertEquals(AccountDialogAction.SWITCH, fixture.model.actions.value.action)
        assertEquals(AccountRole.entries.associateWith { "200" }, fixture.model.actions.value.roleDraft?.roles)
        assertEquals("Deliberate role persistence failure", fixture.model.actions.value.error)
        assertFalse(fixture.model.actions.value.loading)
        await(compose.runOnIdle { fixture.model.confirmRoles() })
        assertEquals(AccountRole.entries.associateWith { "200" }, fixture.persistedRoles())
        assertEquals(beforeWrites + 2, fixture.store.updateCalls.get())
        assertNull(fixture.model.actions.value.action)
    }

    @Test
    fun remoteLogoutPersistenceFailurePreservesVisibleAccountsAndReportsTheError() {
        assertLogoutPersistenceFailure(remote = true)
    }

    @Test
    fun localLogoutPersistenceFailurePreservesVisibleAccountsAndReportsTheError() {
        assertLogoutPersistenceFailure(remote = false)
    }

    @Test
    fun cookiePersistenceFailureCannotPublishASuccessOrDismissTheExistingDialog() {
        val beforeRoles = fixture.roleIds()
        val beforePreferences = fixture.preferences()
        fixture.store.failNextWrite(IOException("Deliberate login persistence failure"))
        compose.runOnIdle {
            fixture.model.openAction(AccountDialogAction.SWITCH)
            fixture.model.loginCookie(AccountTestFixture.LOGIN_COOKIE)
        }
        awaitLogin()
        assertFalse(fixture.model.state.value.signedIn)
        assertEquals("Deliberate login persistence failure", fixture.model.state.value.error)
        assertEquals(beforeRoles, fixture.roleIds())
        assertEquals(beforePreferences, fixture.preferences())
        assertEquals(listOf("100", "200"), fixture.sessions.accounts.value.map { it.id })
        assertEquals(AccountDialogAction.SWITCH, fixture.model.actions.value.action)
        compose.runOnIdle { fixture.model.loginCookie(AccountTestFixture.LOGIN_COOKIE) }
        awaitLogin()
        assertTrue(fixture.model.state.value.signedIn)
        assertEquals("300", fixture.sessions.currentAccount.value?.id)
        assertNull(fixture.model.actions.value.action)
        assertEquals(2, fixture.server.requestCount)
    }

    @Test
    fun duplicateCookieLoginClicksKeepTheFirstAttemptAndSendOneRequest() {
        compose.runOnIdle {
            fixture.model.loginCookie(AccountTestFixture.LOGIN_COOKIE)
            fixture.model.loginCookie(AccountTestFixture.LOGIN_COOKIE)
        }
        awaitLogin()
        assertTrue(fixture.model.state.value.signedIn)
        assertNull(fixture.model.state.value.error)
        assertEquals("300", fixture.sessions.currentAccount.value?.id)
        assertEquals(1, fixture.server.requestCount)
        assertEquals("synthetic-session-300", cookieFields(fixture.takeRequest())["SESSDATA"])
    }

    private fun assertLogoutPersistenceFailure(remote: Boolean) {
        val beforeAccounts = fixture.sessions.accounts.value.toList()
        val beforePreferences = fixture.preferences()
        val oldBinding = fixture.sessions.sessionForAccount("100")
        val notices = CopyOnWriteArrayList<String>()
        fixture.store.failNextWrite(IOException("Deliberate logout persistence failure"))
        await(compose.runOnIdle {
            selectLogout("100")
            fixture.model.logoutSelected(remote = remote, onNotice = { notices.add(it) })
        })
        assertEquals(beforeAccounts, fixture.sessions.accounts.value)
        assertEquals(beforePreferences, fixture.preferences())
        assertEquals("100", fixture.sessions.currentAccount.value?.id)
        assertTrue("Started removal already invalidates account roles", fixture.roleIds().values.all { it == null })
        assertTrue(oldBinding.cookieHeader("https://api.bilibili.com/").isNullOrEmpty())
        assertNull(oldBinding.csrf)
        assertNull(fixture.model.actions.value.action)
        assertEquals("Deliberate logout persistence failure", fixture.model.actions.value.error)
        assertEquals(listOf("Deliberate logout persistence failure"), notices.toList())
        assertFalse(fixture.model.actions.value.loading)
        assertFalse(fixture.model.actions.value.remoteLoading)
        assertEquals(if (remote) 1 else 0, fixture.server.requestCount)
    }

    private fun selectLogout(vararg ids: String) {
        fixture.model.openAction(AccountDialogAction.LOGOUT)
        ids.forEach(fixture.model::toggleLogoutAccount)
        fixture.model.confirmLogoutSelection()
    }

    private fun await(job: Job?) = runBlocking {
        withTimeout(AccountTestFixture.TIMEOUT_MS) { requireNotNull(job).join() }
    }

    private fun awaitGate(gate: ControlledPreferencesStore.Gate) = runBlocking {
        withTimeout(AccountTestFixture.TIMEOUT_MS) { gate.entered.await() }
    }

    private fun awaitLogin() {
        compose.waitUntil(timeoutMillis = AccountTestFixture.TIMEOUT_MS) { !fixture.model.state.value.loading }
    }

    private fun cookieFields(request: RecordedRequest): Map<String, String> =
        request.headers["Cookie"].orEmpty().split(';').associate {
            it.trim().substringBefore('=') to it.trim().substringAfter('=')
        }
}
