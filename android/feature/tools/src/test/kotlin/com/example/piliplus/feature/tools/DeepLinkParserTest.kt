package com.example.piliplus.feature.tools

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DeepLinkParserTest {
    @Test fun videoSharePreservesPartAndMilliseconds() {
        val link = DeepLinkParser.parse("https://www.bilibili.com/video/BV17x411w7KC?p=2&t=1.25")!!
        assertEquals("/videoV", link.route)
        assertEquals("BV17x411w7KC", link.arguments["bvid"])
        assertEquals("2", link.arguments["p"])
        assertEquals("1250", link.arguments["startMs"])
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
    @Test fun liveAreaReportsUnmigratedDirectory() {
        val expected = DeepLinkTarget("/unavailable", mapOf("reason" to "直播目录尚未完成迁移"))
        listOf("bilibili://livearea", "bilibili://livearea?parent_area_id=9&area_id=123").forEach { link ->
            assertEquals(link, expected, DeepLinkParser.parse(link))
        }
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
    @Test fun sharedUntrustedUrlIsNotClaimed() { assertNull(DeepLinkParser.parseSharedText("查看 https://evil.test/video/170001")) }
}
