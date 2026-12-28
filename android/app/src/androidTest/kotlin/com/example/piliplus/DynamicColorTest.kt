package com.example.piliplus

import android.os.Build
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.piliplus.core.data.SettingsRepository
import com.example.piliplus.core.designsystem.PiliDarkColors
import com.example.piliplus.core.designsystem.PiliPlusTheme
import com.example.piliplus.core.designsystem.piliSeedColorScheme
import com.example.piliplus.core.designsystem.resolveCustomColor
import com.example.piliplus.feature.settings.SettingsScreen
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.job
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class DynamicColorTest {
    private val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as PiliPlusApplication
    @get:Rule val compose = createComposeRule()
    @get:Rule val folder = TemporaryFolder(app.cacheDir)
    private var scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private suspend fun openSettings(): SettingsRepository {
        val store = PreferenceDataStoreFactory.create(scope = scope) { folder.root.resolve("theme.preferences_pb") }
        val settings = SettingsRepository(store, scope)
        withTimeout(10_000) { settings.ready.first { it } }
        check(settings.storageError.value == null)
        return settings
    }

    @After fun closeSettings() = runBlocking { scope.coroutineContext.job.cancelAndJoin() }

    @Test fun dynamicColorStartupPersistsFallbackAndDrivesBothThemesAndSettings() {
        val graph = runBlocking { withTimeout(30_000) { app.graph.filterNotNull().first() } }
        val settings = runBlocking {
            val original = openSettings()
            original.importJson("""{"setting":{"customColor":1,"dynamicColor":true},"video":{}}""")
            original.initializeDynamicColor(app)
            scope.coroutineContext.job.cancelAndJoin()
            scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
            openSettings()
        }
        val dynamic = settings.preferences.value.dynamicColor
        if (Build.VERSION.SDK_INT < 31 || Build.VERSION.SDK_INT >= 33) {
            assertEquals(Build.VERSION.SDK_INT >= 33, dynamic)
        }
        assertEquals(1L, settings.preferences.value.customColor)
        val notices = CopyOnWriteArrayList<String>()
        var light = 0
        var dark = 0
        compose.setContent {
            val prefs by settings.preferences.collectAsStateWithLifecycle()
            PiliPlusTheme(darkTheme = false, dynamicColor = prefs.dynamicColor, customColor = prefs.customColor) {
                val root = MaterialTheme.colorScheme.primary
                SideEffect { light = root.toArgb() }
                PiliDarkColors(prefs.dynamicColor, prefs.customColor, 10, false) {
                    val live = MaterialTheme.colorScheme.primary
                    SideEffect { dark = live.toArgb() }
                }
                SettingsScreen(settings, graph.history, onBack = {}, onAccount = {}, sessions = graph.sessions,
                    repository = graph.repository, onNotice = { notices.add(it) })
            }
        }
        val seed = resolveCustomColor(1L)
        fun checkColors(system: Boolean) {
            compose.runOnIdle {
                if (system && Build.VERSION.SDK_INT >= 31) {
                    assertEquals(app.getColor(android.R.color.system_accent1_600), light)
                    assertEquals(app.getColor(android.R.color.system_accent1_200), dark)
                } else {
                    assertEquals(piliSeedColorScheme(seed, darkTheme = false).primary.toArgb(), light)
                    assertEquals(piliSeedColorScheme(seed, darkTheme = true).primary.toArgb(), dark)
                }
            }
        }
        checkColors(dynamic)
        compose.onAllNodes(hasScrollToIndexAction()).onFirst().performScrollToNode(hasText("外观设置"))
        compose.onNodeWithText("外观设置").performClick()
        compose.onAllNodes(hasScrollToIndexAction()).onLast().performScrollToNode(hasText("应用主题"))
        compose.onNodeWithText(if (dynamic) "当前主题：动态取色" else "当前主题：指定颜色").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("应用主题").performClick()
        val toggle = compose.onNodeWithText("动态取色")
        if (dynamic) {
            toggle.assertIsOn()
            compose.onNodeWithText("调色板风格").assertIsNotEnabled()
            compose.onNodeWithText("自定义").assertDoesNotExist()
            toggle.performClick()
            compose.waitUntil(10_000) { !settings.preferences.value.dynamicColor }
        }
        toggle.assertIsOff()
        compose.onNodeWithText("调色板风格").assertIsEnabled()
        compose.onNodeWithText("自定义").assertIsDisplayed()
        checkColors(false)
        // The Flutter debug build allows an explicit retry even after the unsupported-device notice.
        toggle.performClick()
        compose.waitUntil(10_000) { settings.preferences.value.dynamicColor }
        toggle.assertIsOn()
        if (!dynamic) compose.waitUntil(10_000) { "设备可能不支持动态取色" in notices }
        else assertFalse("设备可能不支持动态取色" in notices)
        checkColors(dynamic)
        runBlocking {
            settings.setBoolean("dynamicColor", false)
            settings.initializeDynamicColor(app)
        }
        assertFalse(settings.preferences.value.dynamicColor)
    }
}
