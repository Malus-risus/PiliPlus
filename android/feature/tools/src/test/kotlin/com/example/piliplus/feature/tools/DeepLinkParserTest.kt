package com.example.piliplus.feature.tools

import java.net.URLEncoder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DeepLinkParserTest {
    @Test fun regionalViewLinksKeepTheOriginalUrlInAPlainWebView() {
        for (url in listOf(
            "http://bilibili.cn",
            "https://bilibili.tv/",
            "https://m.bilibili.cn/video/BV17x411w7KC?p=2#part",
            "http://a.WWW.BILIBILI.TV/a%2Fb?key=a+b&key=%252B#part%2Ftwo",
        )) {
            assertEquals(url, DeepLinkTarget("/webview", mapOf("url" to url)), DeepLinkParser.parseRegionalViewLink(url))
            assertNull(url, DeepLinkParser.parse(url))
            assertNull(url, DeepLinkParser.parseSharedText("Share $url"))
        }
    }

    @Test fun regionalViewLinksRejectLookalikeHostsAndInvalidUrls() {
        for (url in listOf(
            "https://notbilibili.cn/video/av42",
            "https://bilibili.tv.example.invalid/",
            "https://bilibili.cn@evil.test/",
            "https://user:pass@www.bilibili.tv/",
            "https://@bilibili.cn/",
            "https://www.bilibili.com/",
            "https://b23.tv/AbCd",
            "https://bili2233.cn/AbCd",
            "ftp://bilibili.cn/",
            "//bilibili.tv/",
            "https://bilibili.cn:65536/",
            "https://bilibili.tv/%ZZ",
        )) assertNull(url, DeepLinkParser.parseRegionalViewLink(url))
    }

    @Test fun videoSharePreservesPartAndMilliseconds() {
        val link = DeepLinkParser.parse("https://www.bilibili.com/video/BV17x411w7KC?p=2&t=1.25")!!
        assertEquals("/videoV", link.route)
        assertEquals("BV17x411w7KC", link.arguments["bvid"])
        assertEquals("2", link.arguments["p"])
        assertEquals("1250", link.arguments["startMs"])
    }
    @Test fun playlistLinksKeepTheQueueWithEitherVideoLocation() {
        val base = "https://m.bilibili.com/playlist/pl123"
        val expected = DeepLinkTarget("/videoV", mapOf(
            "bvid" to "BV17x411w7KC", "mediaId" to "123", "sourceType" to "playlist",
            "favTitle" to "播放列表", "desc" to "true", "isContinuePlaying" to "true",
        ))
        assertEquals(expected, DeepLinkParser.parse("$base?bvid=BV17x411w7KC"))
        assertEquals(expected, DeepLinkParser.parseSharedText("播放列表 $base/BV17x411w7KC"))
        assertEquals(expected, DeepLinkParser.parse("$base/BV1xx411c7mD?bvid=BV17x411w7KC"))
        assertEquals(expected, DeepLinkParser.parse("$base/pl456/video-BV17x411w7KC.html?p=2&cid=9&t=3"))
        assertEquals(DeepLinkTarget("/videoV", mapOf("bvid" to "BV17x411w7KC")),
            DeepLinkParser.parse("https://m.bilibili.com/playlist/123/BV17x411w7KC"))
    }
    @Test fun rawIdsOpenVideo() {
        assertEquals("170001", DeepLinkParser.parse("AV170001")!!.arguments["aid"])
        assertEquals("BV17x411w7KC", DeepLinkParser.parse("bv17x411w7KC")!!.arguments["bvid"])
    }
    @Test fun audioLinksPreserveAuIdentityAndAcceptCaseInsensitivePrefixes() {
        val expected = DeepLinkTarget("/audio", mapOf("oid" to "123456", "itemType" to "3"))
        listOf("au", "AU", "aU", "Au").forEach { prefix ->
            val url = "https://www.bilibili.com/audio/${prefix}123456"
            assertEquals(url, expected, DeepLinkParser.parse(url))
        }
        assertEquals(expected, DeepLinkParser.parseSharedText("分享音频 https://www.bilibili.com/audio/AU123456。"))
        assertEquals("9223372036854775807", DeepLinkParser.parse("https://www.bilibili.com/audio/au9223372036854775807")!!.arguments["oid"])
    }
    @Test fun audioLinksRejectInvalidOrMissingAuIdentifiers() {
        listOf("au0", "au-1", "au9223372036854775808", "123456", "-1", "au", "av123456", "au123x").forEach { id ->
            val url = "https://www.bilibili.com/audio/$id"
            assertNull(url, DeepLinkParser.parse(url))
        }
        assertNull(DeepLinkParser.parse("https://www.bilibili.com/audio"))
    }
    @Test fun musicSharesPreserveIndependentMaDetailsAndMusicId() {
        val expected = DeepLinkTarget("/musicDetail", mapOf("musicId" to "MA001234"))
        listOf("pc/music-detail", "h5-music-detail", "h5/music-detail").forEach { path ->
            val url = "https://music.bilibili.com/$path?music_id=MA001234"
            assertEquals(url, expected, DeepLinkParser.parse(url))
        }
    }
    @Test fun musicSharesRejectMissingMusicIdAndUntrustedHosts() {
        listOf(
            "https://music.bilibili.com/pc/music-detail",
            "https://music.bilibili.com/pc/music-detail?music_id=au123456",
            "https://music.bilibili.com/pc/music-detail?music_id=ma123456",
            "https://music.bilibili.com.evil.test/pc/music-detail?music_id=MA123456",
        ).forEach { assertNull(it, DeepLinkParser.parse(it)) }
    }
    @Test fun appDanmakuAnchorUsesThreeSecondLead() {
        val args = DeepLinkParser.parse("bilibili://video/170001?cid=42&dm_progress=123000&comment_root_id=7&comment_secondary_id=8")!!.arguments
        assertEquals("120000", args["startMs"])
        assertEquals("42", args["cid"])
        assertEquals("7", args["rootRpId"])
        assertEquals("8", args["secondRpId"])
    }
    @Test fun earlyDanmakuAnchorClampsToZero() {
        assertEquals("0", DeepLinkParser.parse("bilibili://video/170001?dm_progress=1")!!.arguments["startMs"])
    }
    @Test fun startProgressTakesPrecedence() {
        assertEquals("3500", DeepLinkParser.parse("bilibili://video/170001?start_progress=3500&dm_progress=9000&t=1")!!.arguments["startMs"])
    }
    @Test fun searchDecodesUnicodeExactlyOnce() {
        assertEquals("初音+test", DeepLinkParser.parse("bilibili://search?keyword=%E5%88%9D%E9%9F%B3%2Btest")!!.arguments["keyword"])
    }
    @Test fun searchDistinguishesAnAbsentKeywordFromAnEmptyOne() {
        assertEquals(DeepLinkTarget("/search"), DeepLinkParser.parse("bilibili://search"))
        for (url in listOf("https://search.bilibili.com/all?from=home#top", "https://www.bilibili.com/search?keyword=test")) {
            assertEquals(DeepLinkTarget("/webview", mapOf("url" to url)), DeepLinkParser.parse(url))
        }
        for (base in listOf("bilibili://search", "https://search.bilibili.com/all")) {
            for ((encoded, keyword) in listOf("" to "", "%20" to " ", "%E6%90%9C%2B" to "搜+")) {
                assertEquals(DeepLinkTarget("/searchResult", mapOf("keyword" to keyword)),
                    DeepLinkParser.parse("$base?keyword=$encoded"))
            }
        }
    }
    @Test fun dynamicIdsKeepLongPrecision() {
        assertEquals("832703053858603029", DeepLinkParser.parse("https://t.bilibili.com/832703053858603029")!!.arguments["dynId"])
    }
    @Test fun bangumiSupportsEpisodeAndSeason() {
        assertEquals("123456", DeepLinkParser.parse("bilibili://pgc/season/ep/123456")!!.arguments["epId"])
        assertEquals("123456", DeepLinkParser.parse("https://www.bilibili.com/bangumi/play/ss123456")!!.arguments["seasonId"])
    }
    @Test fun spaceLiveAndArticlePreserveIdentifiers() {
        assertEquals("/member", DeepLinkParser.parse("https://space.bilibili.com/123")!!.route)
        assertEquals("456", DeepLinkParser.parse("https://live.bilibili.com/456")!!.arguments["roomId"])
        assertEquals(DeepLinkTarget("/liveRoom", mapOf("roomId" to "456")), DeepLinkParser.parse("bilibili://live/456"))
        assertEquals("789", DeepLinkParser.parse("https://www.bilibili.com/read/cv789")!!.arguments["cvid"])
    }
    @Test fun liveAreaOpensStandaloneDirectoryWithoutApplyingAreaFilters() {
        val expected = DeepLinkTarget("/liveHome")
        listOf("bilibili://livearea", "bilibili://livearea?parent_area_id=9&area_id=123").forEach { link ->
            assertEquals(link, expected, DeepLinkParser.parse(link))
        }
    }
    @Test fun localAliasesSurviveIntentParserHandoff() {
        for (name in listOf("dynamic", "dynamics", "profile", "mine", "liveHome", "about", "follow",
            "subscription", "replyMe", "search", "download", "videoV", "webdavSetting", "favoriteFolder")) {
            assertEquals(DeepLinkTarget("/$name", mapOf("q" to "a+b")), DeepLinkParser.parse("piliplus://$name?q=a%2Bb"))
        }
        assertEquals(DeepLinkTarget("/"), DeepLinkParser.parse("piliplus://home"))
        for (link in listOf("piliplus://unknown", "piliplus://mine/extra", "piliplus://user@dynamic", "piliplus://mine:73"))
            assertNull(link, DeepLinkParser.parse(link))
    }

    @Test fun musicQrOpensTheThreadAndPreservesSourceAndSecondaryAnchor() {
        val url = musicReplyUri("MA001234", 47, 33, 99, 44)
        val target = DeepLinkParser.parseSharedText("分享 $url")!!
        assertEquals("/replyDetail", target.route)
        assertEquals("47", target.arguments["type"])
        assertEquals("33", target.arguments["oid"])
        assertEquals("44", target.arguments["root"])
        assertEquals("99", target.arguments["secondRpId"])
        assertEquals(musicShareUrl("MA001234"), target.arguments["enterUri"])
        assertEquals(DeepLinkTarget("/musicDetail", mapOf("musicId" to "MA001234")),
            DeepLinkParser.commentSource(target.arguments["enterUri"]))
        val legacy = musicReplyUri("MA001234", 47, 33, 44).replace("enterUri=", "enterUri=enterUri=")
        assertEquals(musicShareUrl("MA001234"), DeepLinkParser.parse(legacy)!!.arguments["enterUri"])
        assertEquals("/dynamicDetail", DeepLinkParser.parse("bilibili://comment/detail/12/33/44/?enterUri=bilibili://following/detail/67")!!.route)
        val thread = DeepLinkParser.parse("bilibili://comment/detail/16/33/44/")!!
        assertEquals("/replyDetail", thread.route)
        val source = DeepLinkParser.commentSource(thread.arguments["enterUri"])!!
        assertEquals("/dynamicDetail", source.route)
        assertEquals("33", source.arguments["id"])
        for (invalid in listOf(null, "piliplus://settings", "https://example.org/", "https://user@www.bilibili.com/",
            "bilibili://comment/detail/16/33/44/", "bilibili://bad%")) {
            assertNull(DeepLinkParser.commentSource(invalid))
        }
        assertNull(DeepLinkParser.parse("bilibili://comment/detail/47/33/44/?enterUri=javascript:alert(1)")!!.arguments["enterUri"])
    }

    @Test fun localToolDestinationsValidateAndDecodeOnce() {
        val url = "https://example.test/a?token=a%2Bb&foo=1"
        assertEquals(mapOf("url" to url, "title" to "初音+"), DeepLinkParser.parse(
            "piliplus://dlna?url=" + URLEncoder.encode(url, "UTF-8") + "&title=初音%2B")!!.arguments)
        assertEquals(DeepLinkParser.parse(musicShareUrl("MA123")), DeepLinkParser.parse("piliplus://musicDetail?musicId=MA123"))
        for (link in listOf("piliplus://musicDetail", "piliplus://musicDetail?musicId=MA%26x", "piliplus://dlna?url=file:///a",
            "piliplus://dlna?url=https://u:p@example.test", "https://www.bilibili.com/barSetting/extra?key=navBarSort"))
            assertNull(link, DeepLinkParser.parse(link))
    }

    @Test fun commentLinkPrefersAppAnchorWhenBothAnchorKeysArePresent() {
        val target = DeepLinkParser.parse("bilibili://comment/detail/1/170001/44?anchor=55&comment_secondary_id=66")!!
        assertEquals("55", target.arguments["secondRpId"])
        assertEquals("55", target.arguments["comment_secondary_id"])
    }

    @Test fun commentLinkKeepsDynamicCommentAnchor() {
        val target = DeepLinkParser.parse("bilibili://comment/detail/17/832703053858603029/238686570016?anchor=238686628816")!!
        assertEquals("/dynamicDetail", target.route)
        assertEquals("238686628816", target.arguments["secondRpId"])
    }
    @Test fun shortLinksStayInWebviewForRedirectResolution() {
        listOf(
            "https://b23.tv/AbCd?share=copy%20link",
            "http://bili2233.cn/AbCd?share=copy%20link",
            "https://www.b23.tv/AbCd",
            "https://www.bili2233.cn/AbCd",
        ).forEach { link ->
            val expected = DeepLinkTarget("/webview", mapOf("url" to link, "resolveShortLink" to "true"))
            assertEquals(link, expected, DeepLinkParser.parse(link))
        }
    }
    @Test fun schemeLessShortLinksGainHttpsWithoutChangingTheirPath() {
        listOf(
            "b23.tv/AbCd?share=copy" to "https://b23.tv/AbCd?share=copy",
            "bili2233.cn/AbCd?share=copy" to "https://bili2233.cn/AbCd?share=copy",
            "www.bili2233.cn/AbCd" to "https://www.bili2233.cn/AbCd",
            "//bili2233.cn/AbCd" to "https://bili2233.cn/AbCd",
        ).forEach { (input, url) ->
            val expected = DeepLinkTarget("/webview", mapOf("url" to url, "resolveShortLink" to "true"))
            assertEquals(input, expected, DeepLinkParser.parse(input))
        }
    }
    @Test fun rejectsUntrustedHostAndDangerousSchemes() {
        listOf(
            "https://bilibili.com.evil.test/video/BV17x411w7KC",
            "https://evil.test/video/BV17x411w7KC",
            "https://bili2233.cn.evil.test/AbCd",
            "https://evil.test/bili2233.cn/AbCd",
            "https://bili2233.cn@evil.test/AbCd",
            "javascript:alert(1)",
            "file:///etc/passwd",
            "bilibili://browser?url=javascript%3Aalert(1)",
        ).forEach { assertNull(it, DeepLinkParser.parse(it)) }
    }
    @Test fun malformedEncodingOrIdentifiersDoNotCrash() {
        listOf("https://www.bilibili.com/video/av0", "bilibili://video/not-an-id", "bilibili://search?keyword=%ZZ", "https://www.bilibili.com/video/av999999999999999999999").forEach { assertNull(it, DeepLinkParser.parse(it)) }
    }
    @Test fun unknownAppSchemeIsUnclaimed() { assertNull(DeepLinkParser.parse("bilibili://unknown/1")) }
    @Test fun shareIntentTextExtractsOwnedUrl() {
        val link = DeepLinkParser.parseSharedText("【分享视频】 https://www.bilibili.com/video/BV17x411w7KC。")!!
        assertEquals("BV17x411w7KC", link.arguments["bvid"])
    }
    @Test fun sharedShortLinkKeepsItsRedirectEntryAndOriginalUrl() {
        val url = "https://bili2233.cn/AbCd?share=copy"
        val expected = DeepLinkTarget("/webview", mapOf("url" to url, "resolveShortLink" to "true"))
        assertEquals(expected, DeepLinkParser.parseSharedText("【分享视频】 $url。"))
    }
    @Test fun barSettingsKeepBothSupportedKeysAndDecodedArguments() {
        for (key in listOf("tabBarSort", "navBarSort")) {
            val expected = DeepLinkTarget("/barSetting", mapOf("key" to key, "title" to "首页 + Navbar"))
            for (prefix in listOf("piliplus://barSetting", "bilibili://barSetting", "https://www.bilibili.com/barSetting")) {
                assertEquals(expected, DeepLinkParser.parse("$prefix?key=$key&title=%E9%A6%96%E9%A1%B5%20%2B%20Navbar"))
            }
        }
    }
    @Test fun barSettingsRejectMissingOrUnknownKeysAndUnexpectedPathSegments() {
        for (link in listOf(
            "piliplus://barSetting", "piliplus://barSetting?key=", "piliplus://barSetting?key=other",
            "piliplus://barSetting/extra?key=navBarSort", "bilibili://barSetting?key=navbarSort",
        )) assertNull(link, DeepLinkParser.parse(link))
    }
    @Test fun rawAndAppAuLinksKeepTheirOwnIdentity() {
        val expected = DeepLinkTarget("/audio", mapOf("oid" to "42", "itemType" to "3"))
        for (link in listOf("AU42", "au42", "bilibili://audio/AU42", "https://m.bilibili.com/mobile/audio/au42")) {
            assertEquals(link, expected, DeepLinkParser.parse(link))
        }
        assertEquals(expected, DeepLinkParser.parseSharedText("推荐音频 AU42。"))
        for (link in listOf("AU0", "au9223372036854775808", "bilibili://audio/au-1")) assertNull(link, DeepLinkParser.parse(link))
    }
    @Test fun nestedMusicDetailPathsStillUseTheIndependentMaDestination() {
        val expected = DeepLinkTarget("/musicDetail", mapOf("musicId" to "MA001234"))
        assertEquals(expected, DeepLinkParser.parse("https://music.bilibili.com/pc/music-detail/index?music_id=MA001234"))
        assertEquals(expected, DeepLinkParser.parseSharedText("分享 BGM https://music.bilibili.com/h5-music-detail?music_id=MA001234。"))
    }
    @Test fun passportQrLinksRemainOwnedWebPagesAndDoNotConsumeNestedVideoIds() {
        val url = "https://passport.bilibili.com/qrcode/h5/login?oauthKey=key%2Bvalue&gourl=https%3A%2F%2Fwww.bilibili.com%2Fvideo%2FBV17x411w7KC"
        val expected = DeepLinkTarget("/webview", mapOf("url" to url))
        assertEquals(expected, DeepLinkParser.parse(url))
        assertEquals(expected, DeepLinkParser.parseSharedText("【扫码登录】 <$url>"))
        val apiUrl = "https://passport.bilibili.com/x/passport-login/web/qrcode/poll?qrcode_key=abc"
        assertEquals(DeepLinkTarget("/webview", mapOf("url" to apiUrl)), DeepLinkParser.parse(apiUrl))
    }
    @Test fun localQrBrowserArgumentsDecodeTheUrlExactlyOnce() {
        val url = "https://passport.bilibili.com/qrcode/h5/login?oauthKey=a%2Bb&gourl=%2525"
        val encoded = URLEncoder.encode(url, "UTF-8")
        assertEquals(DeepLinkTarget("/webview", mapOf("url" to url, "inApp" to "true")), DeepLinkParser.parse("piliplus://webview?url=$encoded&inApp=true"))
        for (url in listOf("javascript:alert(1)", "file:///tmp/test", "https://user:pass@www.bilibili.com")) {
            assertNull(DeepLinkParser.parse("piliplus://webview?url=" + URLEncoder.encode(url, "UTF-8")))
        }
    }
    @Test fun qrLinksCannotClaimLookalikeHostsOrMalformedEncoding() {
        for (url in listOf(
            "https://passport.bilibili.com.evil.test/qrcode/h5/login",
            "https://passport.bilibili.com@evil.test/qrcode/h5/login",
            "https://passport.bilibili.com/qrcode/h5/login?oauthKey=%ZZ",
        )) assertNull(url, DeepLinkParser.parse(url))
    }
    @Test fun shortQrRedirectsRetainTheirOpaqueQuery() {
        val url = "https://b23.tv/qr?url=https%3A%2F%2Fpassport.bilibili.com%2Fqrcode%2Fh5%2Flogin&key=a%2Bb"
        assertEquals(DeepLinkTarget("/webview", mapOf("url" to url, "resolveShortLink" to "true")), DeepLinkParser.parse(url))
    }
    @Test fun firstQueryValuesWinAndNonFiniteProgressIsIgnored() {
        assertEquals("first", DeepLinkParser.parse("bilibili://search?keyword=first&keyword=second")!!.arguments["keyword"])
        for (time in listOf("NaN", "Infinity", "1e30", "-1")) {
            val target = DeepLinkParser.parse("https://www.bilibili.com/video/BV17x411w7KC?t=$time")!!
            assertNull(target.arguments["startMs"])
        }
    }
    @Test fun sharedUntrustedUrlIsNotClaimed() { assertNull(DeepLinkParser.parseSharedText("查看 https://evil.test/video/170001")) }
}
