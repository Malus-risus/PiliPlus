package com.example.piliplus

import android.app.Activity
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
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.isEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.printToString
import androidx.core.app.ActivityOptionsCompat
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import androidx.test.espresso.Espresso.pressBack
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.piliplus.core.data.LocalHistoryRepository
import com.example.piliplus.core.data.PiliDatabase
import com.example.piliplus.core.designsystem.PiliPlusTheme
import com.example.piliplus.core.network.BiliApiClient
import com.example.piliplus.feature.browse.BrowseDataSource
import com.example.piliplus.feature.browse.BrowsePage
import com.example.piliplus.feature.browse.BrowseRequest
import com.example.piliplus.feature.browse.BrowseScreen
import com.example.piliplus.feature.settings.AboutScreen
import java.io.File
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SearchArchiveRestoreTest {
    @get:Rule val compose = createComposeRule()

    @Test fun zipImportUpdatesOpenSearchAndLongPressSurvivesReopeningRoom() {
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as PiliPlusApplication
        val graph = runBlocking { withTimeout(30_000) { app.graph.filterNotNull().first() } }
        val name = "search-archive-${UUID.randomUUID()}.db"
        val files = File(app.cacheDir, name).apply { check(mkdir()) }
        try {
            val zip = files.resolve("search.zip").also(::writeFixture)
            val picker = object : ActivityResultRegistryOwner {
                override val activityResultRegistry = object : ActivityResultRegistry() {
                    override fun <I, O> onLaunch(
                        requestCode: Int, contract: ActivityResultContract<I, O>, input: I,
                        options: ActivityOptionsCompat?,
                    ) {
                        val intent = contract.createIntent(app, input)
                        assertEquals(Intent.ACTION_OPEN_DOCUMENT, intent.action)
                        assertTrue(intent.getStringArrayExtra(Intent.EXTRA_MIME_TYPES)?.contains("application/zip") == true)
                        // Deliver the picker result in process, so the cache URI never crosses an app boundary.
                        Handler(Looper.getMainLooper()).post {
                            dispatchResult(requestCode, Activity.RESULT_OK, Intent().setData(Uri.fromFile(zip)))
                        }
                    }
                }
            }
            val seed = listOf("old")
            val imported = listOf("same", "mid", "same", "tail")
            val edited = listOf("mid", "same", "tail")
            val database = PiliDatabase.create(app, name)
            try {
                val history = LocalHistoryRepository(database, graph.sessions, graph.settings)
                runBlocking { withTimeout(10_000) { assertTrue(history.replaceSearches(seed)) } }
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

    private fun writeFixture(file: File) {
        ZipOutputStream(file.outputStream()).use { zip ->
            mapOf(
                "meta.json" to """{"type":"data_archive","formatVersion":65536,"appName":"PiliPlus"}""",
                "account.json" to "[]",
                "search.json" to """["same","mid","same","tail"]""",
                "local_data.json" to "{",
            ).forEach { (name, body) ->
                zip.putNextEntry(ZipEntry(name))
                zip.write(body.toByteArray(Charsets.UTF_8))
                zip.closeEntry()
            }
        }
    }
}
