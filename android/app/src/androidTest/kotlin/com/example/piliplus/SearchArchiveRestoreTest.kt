package com.example.piliplus

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.net.Uri
import android.os.Handler
import android.os.Looper
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.InterceptPlatformTextInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ComposeTimeoutException
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.isEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.printToString
import androidx.core.app.ActivityOptionsCompat
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import androidx.test.espresso.Espresso.pressBack
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.piliplus.core.data.AccountRole
import com.example.piliplus.core.data.LocalHistoryRepository
import com.example.piliplus.core.data.PiliDatabase
import com.example.piliplus.core.data.ReplyDraft
import com.example.piliplus.core.data.SearchHistory
import com.example.piliplus.core.designsystem.PiliPlusTheme
import com.example.piliplus.core.network.BiliApiClient
import com.example.piliplus.core.network.NetworkSession
import com.example.piliplus.feature.browse.BrowseDataSource
import com.example.piliplus.feature.browse.BrowsePage
import com.example.piliplus.feature.browse.BrowseRequest
import com.example.piliplus.feature.browse.BrowseScreen
import com.example.piliplus.feature.settings.AboutScreen
import java.io.File
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SearchArchiveRestoreTest {
    @get:Rule val compose = createComposeRule()

    private fun picker(file: File, action: String) = object : ActivityResultRegistryOwner {
        override val activityResultRegistry = object : ActivityResultRegistry() {
            override fun <I, O> onLaunch(
                requestCode: Int, contract: ActivityResultContract<I, O>, input: I,
                options: ActivityOptionsCompat?,
            ) {
                val intent = contract.createIntent(InstrumentationRegistry.getInstrumentation().targetContext, input)
                assertEquals(action, intent.action)
                if (action == Intent.ACTION_OPEN_DOCUMENT) {
                    assertTrue(intent.getStringArrayExtra(Intent.EXTRA_MIME_TYPES)?.contains("application/zip") == true)
                } else assertEquals("application/zip", intent.type)
                // Deliver the picker result in process, so the cache URI never crosses an app boundary.
                Handler(Looper.getMainLooper()).post {
                    dispatchResult(requestCode, Activity.RESULT_OK, Intent().setData(Uri.fromFile(file)))
                }
            }
        }
    }

    @Test fun zipExportSkipsOnlyTheRetiredProfileWhenRoomDeletionFails() = runBlocking {
        val client = OkHttpClient.Builder().addInterceptor { error("Unexpected archive network request") }.build()
        withIsolatedAppGraph(client) { graph ->
            val app = InstrumentationRegistry.getInstrumentation().targetContext
            val zip = File(app.cacheDir, "profile-${UUID.randomUUID()}.zip")
            val picker = picker(zip, Intent.ACTION_CREATE_DOCUMENT)
            val owner = object : ViewModelStoreOwner {
                override val viewModelStore = ViewModelStore()
            }
            val mounted = mutableStateOf(true)
            try {
                for (mid in listOf(100L, 200L)) {
                    graph.sessions.importAccounts("""{"$mid":{"cookies":{"SESSDATA":"fixture-$mid"},"type":[0]}}""")
                    graph.history.bindProfile(mid).save("""{"mid":$mid}""")
                }
                graph.history.blockProfileDelete()
                graph.sessions.removeAccounts(setOf("100"))
                assertEquals("账号资料缓存清理失败", graph.sessions.profileCleanupError.value)
                assertTrue(graph.database.localDataDao().cache("100", "userInfoCache:100", 0) != null)
                compose.setContent {
                    if (mounted.value) PiliPlusTheme {
                        CompositionLocalProvider(LocalViewModelStoreOwner provides owner, LocalActivityResultRegistryOwner provides picker) {
                            AboutScreen(graph.settings, graph.sessions, graph.history, onBack = {})
                        }
                    }
                }
                val archive = hasText("导入/导出所有数据")
                compose.onNode(hasScrollToIndexAction()).performScrollToNode(archive)
                compose.onNode(archive).performClick()
                compose.onNode(hasAnyAncestor(isDialog()) and hasText("导出到压缩包")).performClick()
                compose.waitUntil(15_000) {
                    zip.isFile && runCatching { ZipFile(zip).use { it.getEntry("local_data.json") != null } }.getOrDefault(false)
                }
                ZipFile(zip).use { result ->
                    fun read(name: String) = result.getInputStream(result.getEntry(name)).bufferedReader().use {
                        Json.parseToJsonElement(it.readText()).jsonObject
                    }
                    assertEquals(setOf("200"), read("account.json").keys)
                    val profile = read("local_data.json").getValue("local_cache").jsonArray.single().jsonObject
                    assertEquals("200", profile.getValue("accountId").jsonPrimitive.content)
                    assertEquals("userInfoCache:200", profile.getValue("key").jsonPrimitive.content)
                    assertEquals("""{"mid":200}""", profile.getValue("json").jsonPrimitive.content)
                }
            } finally {
                compose.runOnUiThread {
                    mounted.value = false
                    owner.viewModelStore.clear()
                }
                compose.waitForIdle()
                zip.delete()
            }
        }
    }

    @Test fun zipRestoreKeepsIndependentDataWhenOneProfileIsStillQuarantined() = runBlocking {
        val client = OkHttpClient.Builder().addInterceptor { error("Unexpected archive network request") }.build()
        withIsolatedAppGraph(client) { graph ->
            val app = InstrumentationRegistry.getInstrumentation().targetContext
            val zip = File(app.cacheDir, "restore-profile-${UUID.randomUUID()}.zip")
            val picker = picker(zip, Intent.ACTION_OPEN_DOCUMENT)
            val owner = object : ViewModelStoreOwner {
                override val viewModelStore = ViewModelStore()
            }
            val mounted = mutableStateOf(true)
            try {
                graph.sessions.importAccounts("""{"100":{"cookies":{"SESSDATA":"before-reset"},"type":[0]}}""")
                graph.history.bindProfile(100).save("""{"mid":100,"name":"retired"}""")
                graph.history.blockProfileDelete()
                graph.sessions.removeAccounts(setOf("100"))
                graph.sessions.importAccounts("""{"100":{"cookies":{"SESSDATA":"after-reset"},"type":[0]}}""")
                assertNull(graph.history.bindProfile(100).read())
                writeArchive(zip, mapOf("local_data.json" to """
                    {
                      "watch_history":[{"accountId":"100","bvid":"BVfixture","cid":42,"title":"Restored","cover":"","positionMs":1500,"durationMs":2000,"watchedAt":11}],
                      "reply_drafts":[{"accountId":"100","oid":1,"parentId":0,"text":"Restored draft","updatedAt":12}],
                      "local_cache":[
                        {"accountId":"100","key":"userInfoCache:100","json":"archived-profile","expiresAt":9223372036854775807},
                        {"accountId":"100","key":"network","json":"restored-network","expiresAt":9223372036854775807},
                        {"accountId":"200","key":"userInfoCache:200","json":"unaffected-profile","expiresAt":9223372036854775807}
                      ]
                    }
                """.trimIndent()))
                compose.setContent {
                    if (mounted.value) PiliPlusTheme {
                        CompositionLocalProvider(LocalViewModelStoreOwner provides owner, LocalActivityResultRegistryOwner provides picker) {
                            AboutScreen(graph.settings, graph.sessions, graph.history, onBack = {})
                        }
                    }
                }
                val archive = hasText("导入/导出所有数据")
                val inDialog = hasAnyAncestor(isDialog())
                val importZip = inDialog and hasText("从压缩包导入")
                compose.onNode(hasScrollToIndexAction()).performScrollToNode(archive)
                compose.onNode(archive).performClick()
                compose.onNode(importZip).performClick()
                val confirmation = inDialog and hasText("导入所有数据？")
                compose.waitUntil(10_000) {
                    compose.onAllNodes(confirmation).fetchSemanticsNodes(atLeastOneRootRequired = false).isNotEmpty()
                }
                compose.onNode(inDialog and hasText("继续")).performClick()
                withTimeout(10_000) { graph.history.records.first { rows -> rows.any { it.title == "Restored" } } }
                val local = graph.database.localDataDao()
                assertEquals("Restored draft", local.draft("100", 1, 0)?.text)
                assertEquals("restored-network", local.cache("100", "network", 0)?.json)
                assertEquals("unaffected-profile", local.cache("200", "userInfoCache:200", 0)?.json)
                assertEquals("""{"mid":100,"name":"retired"}""", local.cache("100", "userInfoCache:100", 0)?.json)
                assertNull(graph.history.bindProfile(100).read())
            } finally {
                compose.runOnUiThread {
                    mounted.value = false
                    owner.viewModelStore.clear()
                }
                compose.waitForIdle()
                zip.delete()
            }
        }
    }

    @Test fun combinedZipKeepsCommittedCredentialsWhenProfileWriteRollsBack() = runBlocking {
        restoreCombinedZip(failProfileWrite = true)
    }

    @Test fun combinedZipRestoresTheIndependentProfileWhileRetiredProfileStaysHidden() = runBlocking {
        restoreCombinedZip(failProfileWrite = false)
    }

    @Test fun combinedZipImportRefreshesTheHeartbeatRoleFromItsBackup() = runBlocking {
        val client = OkHttpClient.Builder().addInterceptor { error("Unexpected archive network request") }.build()
        withIsolatedAppGraphStorage(client) { storage ->
            storage.withGraph { graph ->
                graph.sessions.importAccounts("""{"100":{"cookies":{"SESSDATA":"main"},"type":[0]}}""")
                graph.sessions.selectTemporarily(null, AccountRole.HEARTBEAT)
                assertNull(graph.sessions.accountFor(AccountRole.HEARTBEAT))

                val feedback = importCombinedZip(graph, MineProfile(200, "Archived 200", ""))

                assertTrue(feedback, feedback.startsWith("导入成功"))
                assertEquals("100", graph.sessions.accountFor(AccountRole.MAIN)?.id)
                assertEquals("200", graph.sessions.accountFor(AccountRole.HEARTBEAT)?.id)
                assertTrue(graph.repository.canReportPlayback())
                val exported = Json.parseToJsonElement(graph.sessions.exportAccounts()).jsonObject
                assertEquals(JsonPrimitive(AccountRole.HEARTBEAT.ordinal),
                    exported.getValue("200").jsonObject.getValue("type").jsonArray.single())
            }
            storage.withGraph { graph ->
                assertEquals("200", graph.sessions.accountFor(AccountRole.HEARTBEAT)?.id)
                assertTrue(graph.repository.canReportPlayback())
            }
        }
    }

    @Test fun combinedZipImportKeepsANewerTemporaryGuestChoiceAndPersistsItsHeartbeatBackup() = runBlocking {
        val client = OkHttpClient.Builder().addInterceptor { error("Unexpected archive network request") }.build()
        val archiveStarted = AtomicBoolean(false)
        val settingsEntered = CountDownLatch(1)
        val releaseSettings = CountDownLatch(1)
        withIsolatedAppGraphStorage(client) { storage ->
            storage.withGraph(beforeSettingsCommit = { if (archiveStarted.get()) {
                settingsEntered.countDown()
                check(releaseSettings.await(10, TimeUnit.SECONDS))
            } }) { graph ->
                graph.sessions.importAccounts("""{"100":{"cookies":{"SESSDATA":"main"},"type":[0]}}""")
                archiveStarted.set(true)
                val feedback = importCombinedZip(
                    graph,
                    MineProfile(200, "Archived 200", ""),
                    settingsJson = """{"setting":{"themeMode":1},"video":{}}""",
                    afterContinue = {
                        try {
                            assertTrue(settingsEntered.await(10, TimeUnit.SECONDS))
                            runBlocking { graph.sessions.selectTemporarily(null, AccountRole.HEARTBEAT) }
                        } finally {
                            releaseSettings.countDown()
                        }
                    },
                )

                assertTrue(feedback, feedback.startsWith("导入成功"))
                assertEquals("100", graph.sessions.accountFor(AccountRole.MAIN)?.id)
                assertNull(graph.sessions.accountFor(AccountRole.HEARTBEAT))
                assertFalse(graph.repository.canReportPlayback())
                val exported = Json.parseToJsonElement(graph.sessions.exportAccounts()).jsonObject
                assertEquals(JsonPrimitive(AccountRole.HEARTBEAT.ordinal),
                    exported.getValue("200").jsonObject.getValue("type").jsonArray.single())
            }
            storage.withGraph { graph ->
                assertEquals("200", graph.sessions.accountFor(AccountRole.HEARTBEAT)?.id)
                assertTrue(graph.repository.canReportPlayback())
            }
        }
    }

    @Test fun combinedZipImportDoesNotOverrideAHeartbeatRoleChosenDuringSettingsRestore() = runBlocking {
        val client = OkHttpClient.Builder().addInterceptor { error("Unexpected archive network request") }.build()
        val archiveStarted = AtomicBoolean(false)
        val settingsEntered = CountDownLatch(1)
        val releaseSettings = CountDownLatch(1)
        withIsolatedAppGraphStorage(client) { storage ->
            storage.withGraph(beforeSettingsCommit = { if (archiveStarted.get()) {
                settingsEntered.countDown()
                check(releaseSettings.await(10, TimeUnit.SECONDS))
            } }) { graph ->
                graph.sessions.importAccounts("""{"100":{"cookies":{"SESSDATA":"main"},"type":[0]}}""")
                archiveStarted.set(true)
                val feedback = importCombinedZip(
                    graph,
                    MineProfile(200, "Archived 200", ""),
                    settingsJson = """{"setting":{"themeMode":1},"video":{}}""",
                    afterContinue = {
                        try {
                            assertTrue(settingsEntered.await(10, TimeUnit.SECONDS))
                            runBlocking { graph.sessions.select("100", AccountRole.HEARTBEAT) }
                        } finally {
                            releaseSettings.countDown()
                        }
                    },
                )

                assertTrue(feedback, feedback.startsWith("导入成功"))
                assertEquals("100", graph.sessions.accountFor(AccountRole.HEARTBEAT)?.id)
                val exported = Json.parseToJsonElement(graph.sessions.exportAccounts()).jsonObject
                assertEquals(setOf(JsonPrimitive(AccountRole.MAIN.ordinal), JsonPrimitive(AccountRole.HEARTBEAT.ordinal)),
                    exported.getValue("100").jsonObject.getValue("type").jsonArray.toSet())
                assertTrue(exported.getValue("200").jsonObject.getValue("type").jsonArray.isEmpty())
            }
            storage.withGraph { graph ->
                assertEquals("100", graph.sessions.accountFor(AccountRole.HEARTBEAT)?.id)
            }
        }
    }

    @Test fun combinedZipAccountSnapshotIsRejectedAfterResetDuringSettingsRestore() = runBlocking {
        val client = OkHttpClient.Builder().addInterceptor { error("Unexpected archive network request") }.build()
        val archiveStarted = AtomicBoolean(false)
        val settingsEntered = CountDownLatch(1)
        val releaseSettings = CountDownLatch(1)
        withIsolatedAppGraphStorage(client) { storage ->
            storage.withGraph(beforeSettingsCommit = { if (archiveStarted.get()) {
                settingsEntered.countDown()
                check(releaseSettings.await(10, TimeUnit.SECONDS))
            } }) { graph ->
                graph.sessions.importAccounts("""{"100":{"cookies":{"SESSDATA":"main"},"type":[0]}}""")
                archiveStarted.set(true)
                val feedback = importCombinedZip(
                    graph,
                    MineProfile(200, "Archived 200", ""),
                    settingsJson = """{"setting":{"themeMode":1},"video":{}}""",
                    afterContinue = {
                        try {
                            assertTrue(settingsEntered.await(10, TimeUnit.SECONDS))
                            runBlocking { graph.sessions.resetAccounts() }
                        } finally {
                            releaseSettings.countDown()
                        }
                    },
                )

                assertTrue(feedback, feedback.startsWith("导入成功"))
                assertTrue(feedback, feedback.contains("account.json：账号数据已重置"))
                assertTrue(graph.sessions.accounts.value.isEmpty())
                assertNull(graph.sessions.accountFor(AccountRole.MAIN))
                assertNull(graph.sessions.accountFor(AccountRole.HEARTBEAT))
            }
            storage.withGraph { graph ->
                assertTrue(graph.sessions.accounts.value.isEmpty())
                assertNull(graph.sessions.accountFor(AccountRole.HEARTBEAT))
            }
        }
    }

    @Test fun combinedZipSkipsAnAccountDeletedDuringSettingsRestore() = runBlocking {
        restoreZipAfterMainChange(replace = false)
    }

    @Test fun combinedZipKeepsNewCredentialsForTheSameUidDuringSettingsRestore() = runBlocking {
        restoreZipAfterMainChange(replace = true)
    }

    private val conflictingAccounts = """{"200":{"cookies":{"DedeUserID":"100","SESSDATA":"wrong"},"type":[1]}}"""

    @Test fun typedAccountConflictKeepsTheOldBindingAndShowsAnInlineError() = runBlocking {
        val client = OkHttpClient.Builder().addInterceptor { error("Unexpected account request") }.build()
        withIsolatedAppGraphStorage(client) { storage ->
            storage.withGraph { graph ->
                val sessions = graph.sessions
                sessions.importAccounts("""{"100":{"cookies":{"SESSDATA":"original"},"type":[0]}}""")
                val original = sessions.sessionFor(AccountRole.MAIN)
                val mounted = mutableStateOf(true)
                try {
                    compose.setContent {
                        if (mounted.value) PiliPlusTheme {
                            AboutScreen(graph.settings, sessions, graph.history, onBack = {})
                        }
                    }
                    val login = hasText("导入/导出登录信息")
                    val dialog = hasAnyAncestor(isDialog())
                    compose.onNode(hasScrollToIndexAction()).performScrollToNode(login)
                    compose.onNode(login).performClick()
                    compose.onNode(dialog and hasText("输入")).performClick()
                    compose.onNode(dialog and hasSetTextAction()).performTextReplacement(conflictingAccounts)
                    compose.onNode(dialog and hasText("确定") and isEnabled()).performClick()
                    compose.onNode(dialog and hasText("导入失败：账号备份格式错误")).assertIsDisplayed()
                    assertTrue(sessions.isCurrent(original, AccountRole.MAIN))
                } finally {
                    compose.runOnUiThread { mounted.value = false }
                    compose.waitForIdle()
                }
            }
            storage.withGraph { graph ->
                assertNull(graph.sessions.accountFor(AccountRole.HEARTBEAT))
                assertEquals("SESSDATA=original", graph.sessions.cookieHeader("https://api.bilibili.com/"))
            }
        }
    }

    @Test fun invalidZipAccountsPreserveProfilesWithoutBlockingIndependentDrafts() = runBlocking {
        val client = OkHttpClient.Builder().addInterceptor { error("Unexpected archive request") }.build()
        val profile = MineProfile(100, "Original", "")
        suspend fun checkRestored(graph: AppGraph) {
            assertEquals(listOf("100"), graph.sessions.accounts.value.map { it.id })
            assertNull(graph.sessions.accountFor(AccountRole.HEARTBEAT))
            assertEquals("SESSDATA=original", graph.sessions.cookieHeader("https://api.bilibili.com/"))
            assertEquals(profile, graph.mine.cachedProfile(graph.bindMainProfile(100)))
            val local = graph.database.localDataDao()
            assertEquals(listOf("100"), local.profileCacheAccountIds())
            assertEquals("Archived draft", local.draft("200", 1, 0)?.text)
        }
        withIsolatedAppGraphStorage(client) { storage ->
            storage.withGraph { graph ->
                graph.sessions.importAccounts("""{"100":{"cookies":{"SESSDATA":"original"},"type":[0]}}""")
                graph.mine.cache(graph.bindMainProfile(100), profile)
                val feedback = importCombinedZip(graph, MineProfile(200, "Archived", ""), accountJson = conflictingAccounts)
                assertTrue(feedback.contains("account.json：账号备份格式错误"))
                checkRestored(graph)
            }
            storage.withGraph { graph -> checkRestored(graph) }
        }
    }

    @Test fun pastedAccountConfirmedBeforeResetIsImportedThenCleared() = runBlocking {
        confirmQueuedAccountImport(paste = true)
    }

    @Test fun typedAccountIsAvailableToTheNextQueuedRoleSelection() = runBlocking {
        confirmQueuedAccountImport(paste = false)
    }

    private suspend fun confirmQueuedAccountImport(paste: Boolean) = coroutineScope {
        val client = OkHttpClient.Builder().addInterceptor { error("Unexpected account network request") }.build()
        val clipboard = checkNotNull(InstrumentationRegistry.getInstrumentation().targetContext
            .getSystemService(ClipboardManager::class.java))
        val text = """{"200":{"cookies":{"SESSDATA":"imported"},"type":[1]}}"""
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val notices = CopyOnWriteArrayList<String>()
        fun checkResult(graph: AppGraph) {
            val sessions = graph.sessions
            val exported = Json.parseToJsonElement(sessions.exportAccounts()).jsonObject
            if (paste) {
                assertTrue(exported.isEmpty())
                assertTrue(sessions.accounts.value.isEmpty())
            } else {
                assertEquals("100", sessions.accountFor(AccountRole.MAIN)?.id)
                assertEquals("200", sessions.accountFor(AccountRole.VIDEO)?.id)
                assertEquals("200", sessions.accountFor(AccountRole.HEARTBEAT)?.id)
                assertEquals(setOf(JsonPrimitive(1), JsonPrimitive(3)),
                    exported.getValue("200").jsonObject.getValue("type").jsonArray.toSet())
            }
        }
        withIsolatedAppGraphStorage(client) { storage ->
            storage.withGraph(beforeSettingsCommit = null, beforeAccountsCommit = {
                entered.countDown()
                check(release.await(15, TimeUnit.SECONDS))
            }) { graph ->
                val mounted = mutableStateOf(true)
                try {
                    compose.setContent {
                        if (mounted.value) PiliPlusTheme {
                            AboutScreen(graph.settings, graph.sessions, graph.history, onBack = {}, onNotice = { notices += it })
                        }
                    }
                    val login = hasText("导入/导出登录信息")
                    compose.onNode(hasScrollToIndexAction()).performScrollToNode(login)
                    compose.onNode(login).performClick()
                    val dialog = hasAnyAncestor(isDialog())
                    if (paste) {
                        compose.runOnUiThread { clipboard.setPrimaryClip(ClipData.newPlainText("fixture", """{"private-marker":""")) }
                        compose.onNode(dialog and hasText("从剪贴板导入")).performClick()
                        compose.waitUntil("invalid clipboard notice", 10_000) { notices.any { it.startsWith("导入失败") } }
                        assertEquals("导入失败：JSON 格式错误", notices.single { it.startsWith("导入失败") })
                        assertTrue(graph.sessions.accounts.value.isEmpty())
                        compose.onNode(login).performClick()
                        compose.runOnUiThread { clipboard.setPrimaryClip(ClipData.newPlainText("fixture", text)) }
                        compose.onNode(dialog and hasText("从剪贴板导入")).performClick()
                    } else {
                        compose.onNode(dialog and hasText("输入")).performClick()
                        compose.onNode(dialog and hasSetTextAction()).performTextReplacement(text)
                    }
                    val confirm = dialog and hasText("确定") and isEnabled()
                    compose.waitUntil("account confirmation", 10_000) {
                        compose.onAllNodes(confirm).fetchSemanticsNodes().size == 1
                    }
                    val first = async(start = CoroutineStart.UNDISPATCHED) {
                        graph.sessions.importAccounts("""{"100":{"cookies":{"SESSDATA":"main"},"type":[0]}}""")
                    }
                    withContext(Dispatchers.IO) { assertTrue(entered.await(10, TimeUnit.SECONDS)) }
                    compose.onNode(confirm).performClick()
                    val next = async(start = CoroutineStart.UNDISPATCHED) {
                        if (paste) graph.sessions.resetAccounts() else graph.sessions.select("200", AccountRole.VIDEO)
                    }
                    assertFalse(next.isCompleted)
                    release.countDown()
                    first.await()
                    next.await()
                    compose.waitUntil("confirmed account import", 10_000) { "导入成功" in notices }
                    checkResult(graph)
                } finally {
                    release.countDown()
                    compose.runOnUiThread {
                        mounted.value = false
                        if (paste) clipboard.setPrimaryClip(ClipData.newPlainText("", ""))
                    }
                    compose.waitForIdle()
                }
            }
            storage.withGraph { checkResult(it) }
        }
    }

    @Test fun archiveWarningConfirmationStartsAFreshImportAfterReset() = runBlocking {
        val client = OkHttpClient.Builder().addInterceptor { error("Unexpected archive network request") }.build()
        withIsolatedAppGraphStorage(client) { storage ->
            storage.withGraph { graph ->
                graph.sessions.importAccounts("""{"100":{"cookies":{"SESSDATA":"before"},"type":[0]}}""")
                val feedback = importCombinedZip(graph, MineProfile(200, "Archived 200", ""),
                    beforeWarningConfirmation = { runBlocking { graph.sessions.resetAccounts() } })
                assertEquals("导入成功", feedback)
                assertEquals("SESSDATA=archived-100",
                    graph.sessions.sessionFor(AccountRole.MAIN).cookieHeader("https://api.bilibili.com/"))
            }
            storage.withGraph { graph ->
                assertEquals("100", graph.sessions.accountFor(AccountRole.MAIN)?.id)
                assertEquals("200", graph.sessions.accountFor(AccountRole.HEARTBEAT)?.id)
            }
        }
    }

    private suspend fun restoreZipAfterMainChange(replace: Boolean) {
        val client = OkHttpClient.Builder().addInterceptor { error("Unexpected archive network request") }.build()
        val archiveStarted = AtomicBoolean(false)
        val settingsEntered = CountDownLatch(1)
        val releaseSettings = CountDownLatch(1)
        val url = "https://api.bilibili.com/"
        val restored = MineProfile(200, "Archived 200", "")

        suspend fun assertRestored(graph: AppGraph) {
            val sessions = graph.sessions
            val exported = Json.parseToJsonElement(sessions.exportAccounts()).jsonObject
            val expectedIds = if (replace) setOf("100", "200") else setOf("200")
            assertEquals(expectedIds, exported.keys)
            assertEquals(expectedIds, sessions.accounts.value.map { it.id }.toSet())
            fun assertAccount(id: String, role: AccountRole, cookie: String) {
                val account = exported.getValue(id).jsonObject
                assertEquals(JsonPrimitive(cookie), account.getValue("cookies").jsonObject.getValue("SESSDATA"))
                assertEquals(JsonPrimitive(role.ordinal), account.getValue("type").jsonArray.single())
                assertEquals(id, sessions.accountFor(role)?.id)
                val binding = sessions.sessionFor(role)
                assertTrue(sessions.isCurrent(binding, role))
                assertEquals("SESSDATA=$cookie", binding.cookieHeader(url))
            }
            if (replace) {
                assertAccount("100", AccountRole.MAIN, "new-100")
                assertEquals(sessions.accountFor(AccountRole.MAIN)?.sessionKey, sessions.currentAccount.value?.sessionKey)
            } else {
                assertNull(sessions.currentAccount.value)
                assertNull(sessions.accountFor(AccountRole.MAIN))
                assertNull(sessions.sessionForAccount("100").cookieHeader(url))
            }
            assertAccount("200", AccountRole.HEARTBEAT, "archived-200")
            assertEquals(if (replace) Json.encodeToString(MineProfile(100, "New 100", "")) else null,
                graph.database.localDataDao().cache("100", "userInfoCache:100", 0)?.json)
            assertEquals(Json.encodeToString(restored), graph.database.localDataDao().cache("200", "userInfoCache:200", 0)?.json)
        }

        withIsolatedAppGraphStorage(client) { storage ->
            storage.withGraph(beforeSettingsCommit = { if (archiveStarted.get()) {
                settingsEntered.countDown()
                check(releaseSettings.await(10, TimeUnit.SECONDS))
            } }) { graph ->
                val sessions = graph.sessions
                sessions.importAccounts("""{"100":{"cookies":{"SESSDATA":"before-100"},"type":[0]}}""")
                val original = sessions.sessionFor(AccountRole.MAIN)
                assertTrue(sessions.isCurrent(original, AccountRole.MAIN))
                lateinit var afterChange: NetworkSession
                archiveStarted.set(true)
                val feedback = importCombinedZip(
                    graph, restored,
                    settingsJson = """{"setting":{"themeMode":1},"video":{}}""",
                    afterContinue = {
                        try {
                            assertTrue(settingsEntered.await(10, TimeUnit.SECONDS))
                            runBlocking {
                                if (replace) {
                                    // Supply buvid so login doesn't need the blocked settings store.
                                    val identity = Json.parseToJsonElement(
                                        """{"cookies":{"SESSDATA":"new-100"},"buvid":"fixture-100"}""",
                                    ).jsonObject
                                    sessions.saveVerifiedLogin(sessions.newLoginSession(), 100, identity)
                                    graph.mine.cache(graph.bindMainProfile(100), MineProfile(100, "New 100", ""))
                                } else sessions.removeAccounts(setOf("100"))
                            }
                            afterChange = sessions.sessionFor(AccountRole.MAIN)
                        } finally {
                            releaseSettings.countDown()
                        }
                    },
                )

                assertEquals("导入成功，但account.json：账号信息已更改，已跳过这些账号\nlocal_data.json：账号信息已更改，已跳过这些账号的资料", feedback)
                assertFalse(sessions.isCurrent(original, AccountRole.MAIN))
                assertNull(original.cookieHeader(url))
                assertEquals(replace, sessions.isCurrent(afterChange, AccountRole.MAIN))
                assertEquals(if (replace) "SESSDATA=new-100" else null, afterChange.cookieHeader(url))
                assertRestored(graph)
            }
            storage.withGraph { graph -> assertRestored(graph) }
        }
    }

    private suspend fun restoreCombinedZip(failProfileWrite: Boolean) {
        val client = OkHttpClient.Builder().addInterceptor { error("Unexpected archive network request") }.build()
        val retired = MineProfile(100, "Retired 100", "")
        val old = MineProfile(200, "Original 200", "")
        val restored = MineProfile(200, "Archived 200", "")
        val expected = if (failProfileWrite) old else restored
        val oldDraft = ReplyDraft("200", 1, 0, "Original draft", 11)
        val draft = if (failProfileWrite) oldDraft else oldDraft.copy(text = "Archived draft", updatedAt = 12)

        withIsolatedAppGraphStorage(client) { storage ->
            storage.withGraph { graph ->
                graph.sessions.importAccounts("""{"100":{"cookies":{"SESSDATA":"before-100"},"type":[0]}}""")
                graph.mine.cache(graph.bindMainProfile(100), retired)
                assertEquals(retired, graph.mine.cachedProfile(graph.bindMainProfile(100)))
                graph.history.blockProfileDelete()
                graph.sessions.removeAccounts(setOf("100"))
                assertTrue(graph.sessions.accounts.value.isEmpty())
                assertEquals("账号资料缓存清理失败", graph.sessions.profileCleanupError.value)

                graph.sessions.importAccounts("""{"200":{"cookies":{"SESSDATA":"before-200"},"type":[0]}}""")
                graph.mine.cache(graph.bindMainProfile(200), old)
                assertEquals(old, graph.mine.cachedProfile(graph.bindMainProfile(200)))
                graph.database.localDataDao().saveDraft(oldDraft)
                if (failProfileWrite) graph.history.withArchiveTransaction(graph.history.acceptOperation()) {
                    it.openHelper.writableDatabase.execSQL(
                        """CREATE TRIGGER reject_archived_profile BEFORE INSERT ON local_cache
                           WHEN NEW.accountId = '200' AND NEW.`key` = 'userInfoCache:200'
                           BEGIN SELECT RAISE(ABORT, 'archive profile write blocked'); END""",
                    )
                }
                val feedback = importCombinedZip(graph, restored)
                assertTrue(feedback, feedback.startsWith("导入成功，但local_data.json："))
                if (failProfileWrite) {
                    assertTrue(feedback, feedback.contains("archive profile write blocked"))
                } else {
                    assertTrue(feedback, feedback.contains("部分账号资料缓存仍待清理，未导入这些资料。"))
                }
                assertCombinedRestore(graph, retired, expected, draft, pending = true)
            }
            storage.withGraph { graph ->
                assertCombinedRestore(graph, retired, expected, draft, pending = true)
                graph.history.withArchiveTransaction(graph.history.acceptOperation()) {
                    it.openHelper.writableDatabase.execSQL("DROP TRIGGER reject_profile")
                }
                // Clear the temporary choice and let the normal MAIN selection retry the pending delete.
                graph.sessions.select("100")
                assertCombinedRestore(graph, retired, expected, draft, pending = false)
            }
            storage.withGraph { graph ->
                assertCombinedRestore(graph, retired, expected, draft, pending = false)
            }
        }
    }

    private fun AppGraph.bindMainProfile(mid: Long): LocalHistoryRepository.BoundProfile {
        val main = checkNotNull(mine.current().main)
        assertEquals(mid, main.mid)
        return checkNotNull(mine.bindProfile(main)).also { assertTrue(it.isCurrent()) }
    }

    private suspend fun assertCombinedRestore(
        graph: AppGraph,
        retired: MineProfile,
        expected: MineProfile,
        draft: ReplyDraft,
        pending: Boolean,
    ) {
        val sessions = graph.sessions
        assertEquals(setOf("100", "200"), sessions.accounts.value.map { it.id }.toSet())
        for (id in listOf("100", "200")) {
            assertEquals("SESSDATA=archived-$id", sessions.sessionForAccount(id).cookieHeader("https://api.bilibili.com/"))
        }
        assertEquals(if (pending) "账号资料缓存清理失败" else null, sessions.profileCleanupError.value)
        assertEquals(!pending, graph.history.canArchiveCacheEntry("100", "userInfoCache:100"))
        assertTrue(graph.history.canArchiveCacheEntry("200", "userInfoCache:200"))
        val local = graph.database.localDataDao()
        assertEquals(if (pending) setOf("100", "200") else setOf("200"), local.profileCacheAccountIds().toSet())
        assertEquals(if (pending) Json.encodeToString(retired) else null, local.cache("100", "userInfoCache:100", 0)?.json)
        assertNull(graph.mine.cachedProfile(graph.bindMainProfile(100)))
        assertEquals(draft, local.draft("200", 1, 0))
        assertEquals(Json.encodeToString(expected), local.cache("200", "userInfoCache:200", 0)?.json)
        sessions.selectTemporarily("200", AccountRole.MAIN)
        assertEquals(expected, graph.mine.cachedProfile(graph.bindMainProfile(200)))
    }

    private fun importCombinedZip(
        graph: AppGraph,
        restored: MineProfile,
        settingsJson: String? = null,
        accountJson: String? = null,
        afterContinue: (() -> Unit)? = null,
        beforeWarningConfirmation: (() -> Unit)? = null,
    ): String {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val zip = File(instrumentation.targetContext.cacheDir, "combined-archive-${UUID.randomUUID()}.zip")
        val owner = object : ViewModelStoreOwner {
            override val viewModelStore = ViewModelStore()
        }
        val mounted = mutableStateOf(true)
        try {
            val archived100 = JsonPrimitive(Json.encodeToString(MineProfile(100, "Archived 100", "")))
            val archived200 = JsonPrimitive(Json.encodeToString(restored))
            val archiveFiles = mutableMapOf(
                "account.json" to (accountJson ?: """{
                  "100":{"cookies":{"SESSDATA":"archived-100"},"type":[0]},
                  "200":{"cookies":{"SESSDATA":"archived-200"},"type":[1]}
                }""".trimIndent()),
                "local_data.json" to """{
                  "watch_history":[],
                  "reply_drafts":[{"accountId":"200","oid":1,"parentId":0,"text":"Archived draft","updatedAt":12}],
                  "local_cache":[
                    {"accountId":"100","key":"userInfoCache:100","json":$archived100,"expiresAt":9223372036854775807},
                    {"accountId":"200","key":"userInfoCache:200","json":$archived200,"expiresAt":9223372036854775807}
                  ]
                }""".trimIndent(),
            )
            settingsJson?.let { archiveFiles["setting.json"] = it }
            writeArchive(zip, archiveFiles, formatVersion = if (beforeWarningConfirmation == null) 65536 else 65537)
            val picker = picker(zip, Intent.ACTION_OPEN_DOCUMENT)
            val notices = CopyOnWriteArrayList<String>()
            fun waitForStage(stage: String, timeoutMillis: Long, condition: () -> Boolean) {
                try {
                    compose.waitUntil(timeoutMillis, condition)
                } catch (error: ComposeTimeoutException) {
                    throw AssertionError("Waiting for $stage. About notices: $notices", error)
                }
            }
            compose.setContent {
                if (mounted.value) PiliPlusTheme {
                    CompositionLocalProvider(LocalViewModelStoreOwner provides owner, LocalActivityResultRegistryOwner provides picker) {
                        AboutScreen(graph.settings, graph.sessions, graph.history, onBack = {}, onNotice = { message ->
                            notices += message
                        })
                    }
                }
            }
            val archive = hasText("导入/导出所有数据")
            val inDialog = hasAnyAncestor(isDialog())
            compose.onNode(hasScrollToIndexAction()).performScrollToNode(archive)
            compose.onNode(archive).performClick()
            compose.onNode(inDialog and hasText("从压缩包导入")).performClick()
            val confirmation = inDialog and hasText("导入所有数据？")
            val continueImport = inDialog and hasText("继续") and isEnabled()
            waitForStage("enabled import confirmation", 10_000) {
                compose.onAllNodes(confirmation).fetchSemanticsNodes(atLeastOneRootRequired = false).size == 1 &&
                    compose.onAllNodes(continueImport).fetchSemanticsNodes(atLeastOneRootRequired = false).size == 1
            }
            compose.onNode(continueImport).performClick()
            afterContinue?.invoke()
            waitForStage("import confirmation to close", 10_000) {
                compose.onAllNodes(confirmation).fetchSemanticsNodes(atLeastOneRootRequired = false).isEmpty()
            }
            if (beforeWarningConfirmation != null) {
                waitForStage("archive format warning", 10_000) {
                    compose.onAllNodes(inDialog and hasText("注意")).fetchSemanticsNodes().size == 1 &&
                        compose.onAllNodes(continueImport).fetchSemanticsNodes().size == 1
                }
                beforeWarningConfirmation()
                compose.onNode(continueImport).performClick()
            }
            fun resultNotice() = notices.firstOrNull { it.startsWith("导入成功") || it.startsWith("导入失败") }
            waitForStage("About import result after confirmation closed", 15_000) { resultNotice() != null }
            return checkNotNull(resultNotice())
        } finally {
            compose.runOnUiThread {
                mounted.value = false
                owner.viewModelStore.clear()
            }
            compose.waitForIdle()
            zip.delete()
        }
    }

    @Test fun zipImportUpdatesOpenSearchAndLongPressSurvivesReopeningRoom() {
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as PiliPlusApplication
        val graph = runBlocking { withTimeout(30_000) { app.graph.filterNotNull().first() } }
        val name = "search-archive-${UUID.randomUUID()}.db"
        val files = File(app.cacheDir, name).apply { check(mkdir()) }
        try {
            val zip = files.resolve("search.zip").also(::writeFixture)
            val picker = picker(zip, Intent.ACTION_OPEN_DOCUMENT)
            val seed = listOf("old")
            val imported = listOf("same", "mid", "same", "tail")
            val edited = listOf("mid", "same", "tail")
            val database = PiliDatabase.create(app, name)
            try {
                val history = LocalHistoryRepository(database, graph.sessions, graph.settings)
                runBlocking {
                    withTimeout(10_000) {
                        database.historyDao().saveSearch(SearchHistory(seed.single(), 1))
                        assertFalse(database.legacyImportDao().completed("historyword"))
                    }
                }
                assertEquals(seed, searchTerms(database))
                val owner = object : ViewModelStoreOwner {
                    override val viewModelStore = ViewModelStore()
                }
                val mounted = mutableStateOf(true)
                val showAbout = mutableStateOf(false)
                val api = BiliApiClient()
                val source = object : BrowseDataSource {
                    override suspend fun load(request: BrowseRequest) = BrowsePage(emptyList())
                }
                try {
                    compose.setContent {
                        PiliPlusTheme {
                            if (mounted.value) {
                                CompositionLocalProvider(LocalViewModelStoreOwner provides owner) {
                                    Box(Modifier.fillMaxSize()) {
                                        // Keep the search composition and its collector mounted under About.
                                        Box(Modifier.fillMaxSize().testTag("archive-search")) {
                                            InterceptPlatformTextInput(interceptor = { _, _ -> awaitCancellation() }) {
                                                BrowseScreen(
                                                    route = "search", args = emptyMap(), api = api, dataSource = source,
                                                    navigate = { route, _ -> error("Unexpected navigation to $route") },
                                                    searchSettings = graph.settings, searchHistory = history,
                                                )
                                            }
                                        }
                                        if (showAbout.value) {
                                            Box(Modifier.fillMaxSize().testTag("archive-about")) {
                                                CompositionLocalProvider(LocalActivityResultRegistryOwner provides picker) {
                                                    AboutScreen(graph.settings, graph.sessions, history, onBack = { showAbout.value = false })
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                    assertSearchTerms(seed)
                    val inAbout = hasAnyAncestor(hasTestTag("archive-about"))
                    val inDialog = hasAnyAncestor(isDialog())
                    val archive = hasText("导入/导出所有数据")
                    val archiveRow = compose.onNode(inAbout and archive)
                    val importZip = inDialog and hasText("从压缩包导入")
                    compose.runOnIdle { showAbout.value = true }
                    compose.onNode(inAbout and hasScrollToIndexAction()).performScrollToNode(archive)
                    archiveRow.performClick()
                    compose.onNode(inDialog and archive).assertIsDisplayed()
                    compose.onNode(importZip).performClick()
                    val confirmation = inDialog and hasText("导入所有数据？")
                    compose.waitUntil(10_000) {
                        compose.onAllNodes(confirmation).fetchSemanticsNodes(atLeastOneRootRequired = false).isNotEmpty()
                    }
                    compose.onNode(confirmation).assertIsDisplayed()
                    assertEquals(seed, searchTerms(database))
                    compose.onNode(inDialog and hasText("继续")).performClick()
                    runBlocking {
                        withTimeout(10_000) {
                            database.historyDao().searchHistory().first { rows -> rows.map { it.term } == imported }
                        }
                    }
                    // The Room write can finish before About finishes handling local_data.json.
                    archiveRow.performClick()
                    compose.waitUntil(10_000) {
                        compose.onAllNodes(importZip and isEnabled())
                            .fetchSemanticsNodes(atLeastOneRootRequired = false).isNotEmpty()
                    }
                    pressBack()
                    compose.onNode(inAbout and hasContentDescription("返回")).performClick()

                    assertSearchTerms(imported)
                    // Press the later duplicate. Flutter removes the first match for that term.
                    compose.onAllNodes(historyChip and hasText("same"), useUnmergedTree = true)[1]
                        .performTouchInput { longClick() }
                    assertSearchTerms(edited)
                } finally {
                    compose.runOnUiThread {
                        mounted.value = false
                        owner.viewModelStore.clear()
                    }
                    compose.waitForIdle()
                }
            } finally {
                database.close()
            }
            val reopened = PiliDatabase.create(app, name)
            try {
                assertEquals(edited, searchTerms(reopened))
                assertTrue(runBlocking { withTimeout(10_000) { reopened.legacyImportDao().completed("historyword") } })
            } finally {
                reopened.close()
            }
        } finally {
            app.deleteDatabase(name)
            files.deleteRecursively()
        }
    }

    private val historyChip = hasAnyAncestor(hasTestTag("archive-search")) and
        SemanticsMatcher.keyIsDefined(SemanticsActions.OnLongClick) and
        SemanticsMatcher.keyIsDefined(SemanticsProperties.Text)

    private fun assertSearchTerms(expected: List<String>) {
        val chips = compose.onAllNodes(historyChip, useUnmergedTree = true)
        try {
            compose.waitUntil(10_000) {
                chips.fetchSemanticsNodes(atLeastOneRootRequired = false)
                    .map { it.config[SemanticsProperties.Text].single().text } == expected
            }
        } catch (timeout: ComposeTimeoutException) {
            val search = compose.onNode(hasTestTag("archive-search"), useUnmergedTree = true).printToString()
            throw AssertionError("Expected search history $expected. Search semantics:\n$search", timeout)
        }
        expected.indices.forEach { chips[it].assertIsDisplayed() }
    }

    private fun searchTerms(database: PiliDatabase): List<String> = runBlocking {
        withTimeout(10_000) { database.historyDao().listSearches().map { it.term } }
    }

    private fun writeFixture(file: File) = writeArchive(file, mapOf(
        "account.json" to "[]",
        "search.json" to """["same","mid","same","tail"]""",
        "local_data.json" to "{",
    ))

    private fun writeArchive(file: File, files: Map<String, String>, formatVersion: Int = 65536) {
        ZipOutputStream(file.outputStream()).use { zip ->
            val meta = """{"type":"data_archive","formatVersion":$formatVersion,"appName":"PiliPlus"}"""
            (mapOf("meta.json" to meta) + files).forEach { (name, body) ->
                zip.putNextEntry(ZipEntry(name))
                zip.write(body.toByteArray(Charsets.UTF_8))
                zip.closeEntry()
            }
        }
    }
}
