package com.example.piliplus.core.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import okhttp3.Cookie

class LoginSessionTest {
    @Test fun loginCookiesAreScopedToBilibiliHttps() {
        val session = LoginSession()
        session.importCookieHeader("SESSDATA=private; bili_jct=csrf-value; DedeUserID=123")
        assertTrue(session.cookieHeader("https://api.bilibili.com/x/web-interface/nav")!!.contains("SESSDATA=private"))
        assertEquals("csrf-value", session.csrf)
        assertNull(session.cookieHeader("https://bilibili.com.evil.example/"))
        assertNull(session.cookieHeader("http://api.bilibili.com/"))
        assertNull(session.cookieHeader("https://hdslb.com/"))
    }
    @Test fun hostOnlyAndPathCookiesKeepTheirScope() {
        val session = LoginSession()
        session.onCookies("https://passport.bilibili.com/login", listOf(Cookie.Builder().name("a").value("b").hostOnlyDomain("passport.bilibili.com").path("/login").secure().build()))
        assertEquals("a=b", session.cookieHeader("https://passport.bilibili.com/login/confirm"))
        assertNull(session.cookieHeader("https://api.bilibili.com/login"))
        assertNull(session.cookieHeader("https://passport.bilibili.com/other"))
    }
    @Test fun invalidCookieInputIsRejected() {
        assertThrows(IllegalArgumentException::class.java) { LoginSession().importCookieHeader("DedeUserID=123") }
    }
    @Test fun historyUsesWatchAccountUnlessAnonymous() {
        for (path in listOf("x/web-interface/history/search", "x/web-interface/history/cursor",
            "x/v2/history/delete", "x/v2/history/clear", "x/v2/history/shadow?jsonp=jsonp", "x/v2/history/shadow/set")) {
            val url = "https://api.bilibili.com/$path"
            assertEquals(AccountRole.HEARTBEAT, roleForUrl(url, hasWatchAccount = true))
            assertEquals(AccountRole.MAIN, roleForUrl(url, hasWatchAccount = false))
        }
        assertEquals(AccountRole.MAIN, roleForUrl("https://api.bilibili.com/x/v2/history/toview/copy", true))
    }

    @Test fun sourceAccountRolesStayIndependent() {
        assertEquals(AccountRole.HEARTBEAT, roleForUrl("https://api.bilibili.com/pugv/view/web/season"))
        assertEquals(AccountRole.MAIN, roleForUrl("https://api.bilibili.com/pugv/app/web/favorite/add"))
        assertEquals(AccountRole.MAIN, roleForUrl("https://api.bilibili.com/pugv/app/web/favorite/del"))
        assertEquals(AccountRole.VIDEO, roleForUrl("https://api.bilibili.com/x/player/wbi/playurl"))
        assertEquals(AccountRole.HEARTBEAT, roleForUrl("https://api.bilibili.com/x/click-interface/web/heartbeat"))
        assertEquals(AccountRole.RECOMMEND, roleForUrl("https://api.bilibili.com/x/web-interface/wbi/index/top/feed/rcmd"))
        assertEquals(AccountRole.MAIN, roleForUrl("https://api.bilibili.com/x/web-interface/nav"))
    }
}
