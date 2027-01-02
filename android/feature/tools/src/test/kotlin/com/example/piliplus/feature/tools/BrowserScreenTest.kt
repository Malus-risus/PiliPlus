package com.example.piliplus.feature.tools

import com.example.piliplus.core.network.BiliApiClient
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BrowserScreenTest {
    @Test fun initialUrlsAndUserAgentsMatchTheAndroidFlutterBaseline() {
        assertEquals("https://www.bilibili.com/h5/note-app?oid=42", browserInitialUrl("http://www.bilibili.com/h5/note-app?oid=42"))
        assertEquals("https://www.bilibili.com", browserInitialUrl("//www.bilibili.com"))
        assertEquals(BiliApiClient.BROWSER_USER_AGENT, browserUserAgent(null))
        assertEquals(BiliApiClient.BROWSER_USER_AGENT, browserUserAgent("mob"))
        assertTrue(browserUserAgent("pc").contains("Version/15.2 Safari/605.1.15"))
        for (url in listOf("javascript:alert(1)", "file:///tmp/test", "https://user:pass@www.bilibili.com")) {
            assertTrue(runCatching { browserInitialUrl(url) }.isFailure)
        }
    }

    @Test fun noteAndLiveScriptsOnlyApplyToTheirOriginalTrustedPages() {
        val title = "笔记 & + \"标题\"\nnext"
        val note = browserPageScript("https://www.bilibili.com/h5/note-app?oid=42", title)!!
        assertTrue(note.contains("window.PiliPlus.finishButtonClicked()"))
        assertTrue(note.contains("window.PiliPlus.infoBarClicked()"))
        assertTrue(note.contains("var title = " + JSONObject.quote(title)))
        assertTrue(note.contains("encodeURIComponent(title)"))
        val live = browserPageScript("https://live.bilibili.com/42", null)!!
        assertTrue(live.contains("div.open-app-btn.bili-btn-warp"))
        assertTrue(live.contains("#app__display-area > div.control-panel"))
        for (url in listOf("https://www.bilibili.com/video/BV17x411w7KC", "https://www.bilibili.com.evil.test/h5/note-app", "https://live.bilibili.com.evil.test/42")) {
            assertNull(browserPageScript(url, title))
            assertFalse(browserNotePage(url))
        }
    }

    @Test fun passportLoginRequestsAreBlockedWithoutClaimingOtherHosts() {
        assertTrue(browserBlocksPassportRequest("https://passport.bilibili.com/x/passport-login/web/qrcode/poll"))
        assertFalse(browserBlocksPassportRequest("https://passport.bilibili.com/qrcode/h5/login"))
        assertFalse(browserBlocksPassportRequest("https://passport.bilibili.com.evil.test/x/passport-login/web"))
        assertFalse(browserBlocksPassportRequest("https://evil.test/x/passport-login/web"))
    }

    @Test fun externalNavigationRequiresAnExternalSchemeAndDownloadSizesKeepTheirUnits() {
        assertTrue(browserCanOpenExternally("bilibili://unknown/42"))
        assertTrue(browserCanOpenExternally("https://www.bilibili.com"))
        for (url in listOf("javascript:alert(1)", "file:///tmp/test", "content://secret", "data:text/html,test", "https://user:pass@www.bilibili.com")) {
            assertFalse(url, browserCanOpenExternally(url))
        }
        assertEquals("1.00K", browserFileSize(1_024))
        assertEquals("1.50M", browserFileSize(1_572_864))
        assertEquals("0.00B", browserFileSize(0))
    }
}
