package com.example.piliplus

import android.content.ClipData
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Tests Android intent delivery without launching screens or making network requests. */
@RunWith(AndroidJUnit4::class)
class RouteIntentTest {
    @Test fun inboxAliasesKeepTheirOwnFeedAndUnrelatedArguments() {
        for ((alias, type) in mapOf("sysMsg" to "sys", "replyMe" to "reply", "atMe" to "at", "likeMe" to "like")) {
            val route = routeFromTarget("/$alias?from=inbox", mapOf("type" to "other"))
            assertEquals("message", route.name)
            assertEquals(mapOf("type" to type, "from" to "inbox"), route.arguments)
        }
        val incoming = routeFromIntent(Intent(Intent.ACTION_VIEW, Uri.parse("piliplus://sysMsg?from=shortcut")))
        assertEquals("message", incoming?.name)
        assertEquals(mapOf("type" to "sys", "from" to "shortcut"), incoming?.arguments)
        assertEquals(mapOf("type" to "at"), routeFromTarget("message?type=at").arguments)
    }

    @Test fun customLinksCannotSupplyRichNodesOrPicturesForAnEdit() {
        for (field in listOf("editNodes", "editPics")) {
            val uri = Uri.parse("piliplus://dynamicEditor?id=52&$field=%5B%5D")
            assertNull(routeFromIntent(Intent(Intent.ACTION_VIEW, uri)))
        }
        val route = routeFromIntent(Intent(Intent.ACTION_VIEW, Uri.parse("piliplus://dynamicEditor?text=hello")))
        assertEquals("hello", route?.arguments?.get("text"))
    }

    @Test fun anEditorCannotBeReassignedOrRemoveAnotherDestination() {
        val space = routeFromTarget("member", mapOf("mid" to "42"))
        val web = routeFromTarget("webview")
        val unbound = routeFromTarget("editProfile", mapOf("profileOwnerKey" to "other"))
        assertNull(unbound.forEntry(null))
        val editor = checkNotNull(unbound.forEntry("first"))
        assertEquals("first", editor.mainOwnerKey)
        assertEquals(editor, editor.forEntry("first"))
        assertNull(editor.forEntry("other"))
        val stack = listOf(space, editor, web)
        for (current in listOf(null, "other", "first-reimported")) {
            assertEquals(listOf(space, web), stack.filterNot { it.expiredForMain(current) })
        }
    }

    @Test fun topicReportExpiresWithItsMainSessionWithoutRemovingOtherWebPages() {
        val report = routeFromTarget("webview", mapOf("inApp" to "true",
            "url" to "https://www.bilibili.com/h5/topic-active/topic-report?topic_id=7"))
        val web = report.copy(arguments = report.arguments + ("url" to "https://www.bilibili.com/"))
        assertNull(report.forEntry(null))
        val bound = checkNotNull(report.forEntry("first", 42))
        assertNull(bound.forEntry("renewed", 42))
        for (key in listOf(null, "renewed", "other")) {
            assertEquals(listOf(web), listOf(web, bound).filterNot { it.expiredForMain(key) })
        }
    }

    @Test fun dynamicDraftAndItsPickerExpireTogetherEvenWhenTheSameMidReturns() {
        val search = AppRoute("topicSearch")
        val editor = AppRoute("dynamicEditor", mapOf("text" to "私密草稿", "mainOwnerKey" to "other"))
        val picker = AppRoute("topicSearch", mapOf("returnTo" to "dynamicEditor"))
        val stack = listOf(search, editor, picker).map { checkNotNull(it.forEntry("first", 42, "guest")) }
        assertEquals(stack, stack.filterNot { it.expiredForMain("first", "guest") })
        for (current in listOf("other", "renewed", null)) {
            assertEquals(listOf(search), stack.filterNot { it.expiredForMain(current, "guest") })
            for (page in stack.drop(1)) assertNull(page.forEntry(current, 42, "guest"))
        }
        for (page in listOf(editor, picker)) {
            assertTrue(page.expiredForMain("first", "guest"))
            val guest = checkNotNull(page.forEntry(null, null, "guest"))
            assertEquals(guest, guest.forEntry(null, null, "guest"))
            assertTrue(guest.expiredForMain("first", "guest"))
            assertTrue(guest.expiredForMain(null, "next-guest"))
        }
    }

    @Test fun followSearchRequiresTheOriginalMainAndItsOwnList() {
        for (key in listOf("mid", "uid", "vmid")) {
            val search = routeFromTarget("/followSearch", mapOf(key to "42", "mainOwnerKey" to "other"))
            assertNull(search.forEntry(null, null))
            assertNull(search.forEntry("other", 84))
            val bound = checkNotNull(search.forEntry("first", 42))
            assertEquals("first", bound.mainOwnerKey)
            assertNull(bound.forEntry("reimported", 42))
            assertTrue(bound.expiredForMain("reimported"))
            assertTrue(bound.expiredForMain(null))
        }
        assertNull(routeFromTarget("/followSearch?mid=invalid").forEntry("first", 42))
    }

    @Test fun laterSearchRejectsOtherListsAndExpiresOnCredentialReplacement() {
        val list = AppRoute("later")
        val route = routeFromTarget("/laterSearch?mid=42&mediaId=42&count=7")
        assertNull(route.forEntry(null))
        assertNull(route.forEntry("other", 84))
        assertNull(routeFromTarget("/laterSearch?mid=42&mediaId=84").forEntry("first", 42))
        val bound = checkNotNull(route.forEntry("first", 42))
        assertEquals(route.arguments, bound.arguments)
        assertNull(bound.forEntry("renewed", 42))
        for (current in listOf(null, "other", "renewed")) {
            assertEquals(listOf(list), listOf(list, bound).filterNot { it.expiredForMain(current) })
        }
    }

    @Test fun retiringWatchLaterLeavesTheVideoAndCannotReassignItsQueue() {
        val video = routeFromTarget("/video?sourceType=watchLater&mediaId=42&oid=11&bvid=BV11")
        val entry = checkNotNull(video.forEntry("first", 42))
        assertEquals("first", entry.mainOwnerKey)
        assertEquals(entry, entry.forEntry("renewed", 42))
        assertEquals(video, video.forEntry("other", 84))
        assertEquals(video, video.forEntry(null))
        assertEquals(listOf(entry), listOf(entry).filterNot { it.expiredForMain("other") })
    }

    @Test fun favoriteAndPlaylistEntriesKeepTheOriginalOwnerAndTheVideo() {
        for (source in listOf("fav", "playlist")) {
            val video = routeFromTarget("/video?sourceType=$source&mediaId=7&bvid=BV11&mainOwnerKey=forged")
            val entry = checkNotNull(video.forEntry("first", 42, "guest"))
            assertEquals("first", entry.mainOwnerKey)
            assertEquals(entry, entry.forEntry("renewed", 42, "guest"))
            assertEquals(entry, entry.forEntry("other", 84, "guest"))
            assertEquals(entry, entry.forEntry(null, null, "guest"))
            assertTrue(!entry.expiredForMain("other"))
            val guest = checkNotNull(video.forEntry(null, null, "guest"))
            assertEquals("guest", guest.mainOwnerKey)
            assertEquals(guest, guest.forEntry("first", 42, "guest"))
        }
        assertNull(AppRoute("video").forEntry("first", 42, "guest")?.mainOwnerKey)
    }

    @Test fun savedCommentsNeverNormalizeToTheRemoteThread() {
        assertEquals("myReply", routeFromTarget("/myReply").name)
        assertEquals("reply", routeFromTarget("/mainReply?oid=42").name)
    }

    @Test
    fun librarySearchRoutesKeepTheirScopeAndFolderArguments() {
        for (name in listOf("favSearch", "historySearch", "laterSearch")) {
            val route = routeFromTarget("/$name?type=1", mapOf("mediaId" to "42"))
            assertEquals(name, route.name)
            assertEquals(mapOf("type" to "1", "mediaId" to "42"), route.arguments)
        }
    }

    @Test
    fun sharedBvLinkPreservesPartAndStartTime() {
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(
                Intent.EXTRA_TEXT,
                "推荐视频\nhttps://www.bilibili.com/video/BV17x411w7KC?p=2&t=1.25",
            )
        }

        val route = requireRoute(intent)

        assertEquals("video", route.name)
        assertEquals("BV17x411w7KC", route.arguments["bvid"])
        assertEquals("2", route.arguments["p"])
        assertEquals("1250", route.arguments["startMs"])

        val playlist = "https://m.bilibili.com/playlist/PL123/BV17x411w7KC/456?p=2&t=1.25"
        val view = requireRoute(Intent(Intent.ACTION_VIEW, Uri.parse(playlist)))
        val share = requireRoute(Intent(Intent.ACTION_SEND).putExtra(Intent.EXTRA_TEXT, "播放列表 $playlist"))
        assertEquals("video", view.name)
        assertEquals(view.name, share.name)
        assertEquals(view.arguments, share.arguments)
        assertEquals(mapOf("bvid" to "BV17x411w7KC", "mediaId" to "123", "sourceType" to "playlist",
            "favTitle" to "播放列表", "desc" to "true", "isContinuePlaying" to "true"), view.arguments)
    }

    @Test
    fun sharedAuLinkKeepsAudioIdentityWithoutAVideoId() {
        val route = requireRoute(
            Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_TEXT, "分享音频 https://www.bilibili.com/audio/AU123456。")
            },
        )

        assertEquals("audio", route.name)
        assertEquals(mapOf("oid" to "123456", "itemType" to "3"), route.arguments)
    }

    @Test
    fun musicShareKeepsItsIndependentDetailsRoute() {
        val route = requireRoute(
            Intent(Intent.ACTION_VIEW, Uri.parse("https://music.bilibili.com/h5/music-detail?music_id=MA001234")),
        )

        assertEquals("musicDetail", route.name)
        assertEquals(mapOf("musicId" to "MA001234"), route.arguments)
    }

    @Test
    fun androidCanDeliverSupportedBilibiliWebLinks() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        for (url in listOf(
            "https://music.bilibili.com/h5/music-detail?music_id=MA001234",
            "https://search.bilibili.com/all?keyword=test",
            "https://bilibili.com/video/BV17x411w7KC",
            "http://bilibili.cn/",
            "https://m.bilibili.cn/video/BV17x411w7KC",
            "https://bilibili.tv/",
            "http://a.www.bilibili.tv/en/play/42",
        )) {
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url))
                .addCategory(Intent.CATEGORY_BROWSABLE)
                .setPackage(context.packageName)
            val resolved = context.packageManager.resolveActivity(intent, PackageManager.MATCH_DEFAULT_ONLY)
            assertEquals(url, MainActivity::class.java.name, resolved?.activityInfo?.name)
        }
    }

    @Test
    fun androidDoesNotDeliverRegionalLookalikesOrNonWebLinks() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        for (url in listOf(
            "https://notbilibili.cn/",
            "http://bilibili.tv.example.invalid/",
            "ftp://bilibili.cn/",
        )) {
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url))
                .addCategory(Intent.CATEGORY_BROWSABLE)
                .setPackage(context.packageName)
            assertNull(url, context.packageManager.resolveActivity(intent, PackageManager.MATCH_DEFAULT_ONLY))
        }
    }

    @Test fun regionalViewOpensWebViewWithoutChangingSharedTextDispatch() {
        val url = "http://m.bilibili.cn/video/BV17x411w7KC?p=2#part"
        val view = requireRoute(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        assertEquals("webview", view.name)
        assertEquals(mapOf("url" to url), view.arguments)
        val share = requireRoute(Intent(Intent.ACTION_SEND).putExtra(Intent.EXTRA_TEXT, url))
        assertEquals("unavailable", share.name)
    }

    @Test
    fun piliPlusVideoAudioKeepsItsVideoAndPartIdentifiers() {
        val route = requireRoute(
            Intent(Intent.ACTION_VIEW, Uri.parse("piliplus://audio?bvid=BV17x411w7KC&cid=42")),
        )

        assertEquals("audio", route.name)
        assertEquals(mapOf("bvid" to "BV17x411w7KC", "cid" to "42"), route.arguments)
    }

    @Test
    fun sharedVideoUsesClipDataWhenTextExtraIsMissing() {
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            clipData = ClipData.newPlainText(
                "shared video",
                "https://www.bilibili.com/video/BV17x411w7KC",
            )
        }

        val route = requireRoute(intent)

        assertEquals("video", route.name)
        assertEquals(mapOf("bvid" to "BV17x411w7KC"), route.arguments)
    }

    @Test
    fun liveViewLinkOpensItsRoom() {
        val route = requireRoute(
            Intent(Intent.ACTION_VIEW, Uri.parse("https://live.bilibili.com/456?broadcast_type=0")),
        )

        assertEquals("live", route.name)
        assertEquals(mapOf("roomId" to "456"), route.arguments)
    }

    @Test
    fun searchShortcutOpensSearchWithoutArguments() {
        val route = requireRoute(
            Intent(SHORTCUT_ACTION, Uri.parse("bilibili://search")),
        )

        assertEquals("search", route.name)
        assertTrue(route.arguments.isEmpty())
    }

    @Test
    fun downloadShortcutOpensDownloadsWithoutArguments() {
        val route = requireRoute(
            Intent(SHORTCUT_ACTION, Uri.parse("bilibili://download")),
        )

        assertEquals("download", route.name)
        assertTrue(route.arguments.isEmpty())
    }

    @Test
    fun piliPlusVideoDeepLinkCanonicalizesLegacyNameAndKeepsCid() {
        val route = requireRoute(
            Intent(
                Intent.ACTION_VIEW,
                Uri.parse("piliplus://videoV?bvid=BV17x411w7KC&cid=42"),
            ),
        )

        assertEquals("video", route.name)
        assertEquals(mapOf("bvid" to "BV17x411w7KC", "cid" to "42"), route.arguments)
    }

    @Test
    fun piliPlusSearchDeepLinkDecodesUnicodeAndLiteralPlusOnce() {
        val route = requireRoute(
            Intent(
                Intent.ACTION_VIEW,
                Uri.parse("piliplus://searchResult?keyword=%E5%88%9D%E9%9F%B3%2Btest"),
            ),
        )

        assertEquals("searchResult", route.name)
        assertEquals(mapOf("keyword" to "初音+test"), route.arguments)
    }

    @Test
    fun barSettingsLinksKeepBothKeysAndTheirOwnDestination() {
        for (key in listOf("tabBarSort", "navBarSort")) {
            val target = "barSetting?key=$key"
            val toolRoute = routeFromTarget(target, emptyMap())
            val intentRoute = requireRoute(
                Intent(Intent.ACTION_VIEW, Uri.parse("piliplus://barSetting?key=$key")),
            )

            assertEquals("barSetting", canonicalRoute(target))
            assertEquals("barSetting", toolRoute.name)
            assertEquals(mapOf("key" to key), toolRoute.arguments)
            assertEquals(toolRoute.name, intentRoute.name)
            assertEquals(toolRoute.arguments, intentRoute.arguments)
        }
    }

    @Test
    fun toolTargetsDecodeQueryOnceAndExplicitArgumentsTakePrecedence() {
        val route = routeFromTarget(
            "searchResult?keyword=%E5%88%9D%E9%9F%B3%2Btest%252B&hintText=default&empty",
            mapOf("hintText" to "override"),
        )

        assertEquals("searchResult", route.name)
        assertEquals(
            mapOf("keyword" to "初音+test%2B", "hintText" to "override", "empty" to ""),
            route.arguments,
        )
    }

    @Test
    fun toolTargetsWithoutQueriesKeepExplicitArgumentsAndRootSelection() {
        val arguments = mapOf("bvid" to "BV17x411w7KC", "cid" to "42")
        val video = routeFromTarget("/videoV", arguments)
        val home = routeFromTarget("/main")

        assertEquals("video", video.name)
        assertEquals(arguments, video.arguments)
        assertEquals("home", home.name)
        assertTrue(home.arguments.isEmpty())
    }

    @Test
    fun unrecognizedLinkProducesAnUnavailableRouteWithAReason() {
        val route = requireRoute(
            Intent(Intent.ACTION_VIEW, Uri.parse("https://example.invalid/unrecognized")),
        )

        assertEquals("unavailable", route.name)
        assertTrue("An unrecognized link needs a visible explanation", !route.arguments["reason"].isNullOrBlank())
    }

    @Test
    fun missingOrBlankExternalPayloadLeavesTheInitialRouteAlone() {
        assertNull(routeFromIntent(null))
        assertNull(routeFromIntent(Intent(Intent.ACTION_MAIN)))
        assertNull(
            routeFromIntent(Intent(Intent.ACTION_SEND).putExtra(Intent.EXTRA_TEXT, "   ")),
        )
    }

    private fun requireRoute(intent: Intent): AppRoute =
        requireNotNull(routeFromIntent(intent)) { "Expected an external intent route" }

    private companion object {
        const val SHORTCUT_ACTION = "com.example.piliplus.SHORTCUT"
    }
}
