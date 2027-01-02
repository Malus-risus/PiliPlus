package com.example.piliplus

import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.ContextWrapper
import android.content.Intent
import android.os.Build
import android.provider.Settings
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.test.platform.app.InstrumentationRegistry
import com.example.piliplus.core.designsystem.PiliPlusTheme
import com.example.piliplus.feature.settings.AboutScreen
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test

class AboutSupportedLinksTest {
    @get:Rule val compose = createComposeRule()

    @Test fun opensOnlyTheSupportedLinksPage() = clickSupportedLinks(failures = 0)

    @Test fun fallsBackToAppDetailsWhenTheFirstLaunchFails() = clickSupportedLinks(failures = 1)

    @Test fun reportsTheDetailsErrorWhenBothLaunchesFail() = clickSupportedLinks(failures = 2)

    private fun clickSupportedLinks(failures: Int) {
        val graph = awaitTestAppGraph()
        val packageName = InstrumentationRegistry.getInstrumentation().targetContext.packageName
        val launches = mutableListOf<Intent>()
        val notices = mutableListOf<String>()
        compose.setContent {
            val activity = LocalContext.current
            val host = object : ContextWrapper(activity) {
                override fun startActivity(intent: Intent) {
                    launches.add(Intent(intent))
                    if (launches.size <= failures) throw ActivityNotFoundException("launch ${launches.size}")
                }
            }
            CompositionLocalProvider(LocalContext provides host) {
                PiliPlusTheme {
                    AboutScreen(
                        graph.settings, graph.sessions, graph.history,
                        onBack = {}, onNotice = { notices.add(it) },
                    )
                }
            }
        }
        val links = hasText("打开受支持的链接")
        compose.onNode(hasScrollToIndexAction()).performScrollToNode(links)
        compose.onNode(links).performClick()
        compose.runOnIdle {
            assertEquals(if (failures == 0) 1 else 2, launches.size)
            for (intent in launches) {
                assertEquals("package:$packageName", intent.dataString)
                assertEquals(Intent.FLAG_ACTIVITY_NEW_TASK, intent.flags)
            }
            val first = launches.first()
            if (Build.VERSION.SDK_INT >= 31) {
                assertEquals(Settings.ACTION_APP_OPEN_BY_DEFAULT_SETTINGS, first.action)
                assertNull(first.component)
            } else {
                assertEquals(Intent.ACTION_MAIN, first.action)
                assertEquals(
                    ComponentName(
                        "com.android.settings",
                        "com.android.settings.applications.InstalledAppOpenByDefaultActivity",
                    ),
                    first.component,
                )
            }
            if (failures > 0) {
                assertEquals(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, launches[1].action)
                assertNull(launches[1].component)
            }
            assertEquals(if (failures == 2) listOf("无法打开系统设置：launch 2") else emptyList<String>(), notices)
        }
    }
}
