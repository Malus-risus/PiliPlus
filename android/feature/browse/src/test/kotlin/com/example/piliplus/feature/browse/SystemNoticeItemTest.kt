package com.example.piliplus.feature.browse

import com.example.piliplus.feature.tools.DeepLinkTarget
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SystemNoticeItemTest {
    @Test fun adjacentVideosAndDynamicKeepDelimitersOutsideLinks() {
        val id = "18446744073709551615"
        val bvid = "BV17x411w7KC"
        assertEquals(listOf(
            ReplySpan("前\n"),
            ReplySpan("【"), ReplySpan("170001", DeepLinkTarget("video", mapOf("aid" to "170001", "bvid" to bvid))), ReplySpan("】"),
            ReplySpan("【"), ReplySpan(bvid, DeepLinkTarget("video", mapOf("bvid" to bvid))), ReplySpan("】"),
            ReplySpan("（"), ReplySpan("查看动态", DeepLinkTarget("dynamicDetail", mapOf("id" to id))), ReplySpan("）"),
            ReplySpan(" 尾"),
        ), systemNoticeSpans("前\n【170001】【$bvid】（$id） 尾"))
    }

    @Test fun namedLinksStripQuotesOnlyFromUrlsAndPreserveDestinationsForRepeatedLabels() {
        val content = """#{"主页"}{"bilibili://space/42"}#{视频}{//www.bilibili.com/video/av170001?p=2}#{视频}{b23.tv/abc}"""
        assertEquals(listOf(
            ReplySpan("\"主页\"", DeepLinkTarget("/member", mapOf("mid" to "42"))),
            ReplySpan("视频", DeepLinkTarget("/videoV", mapOf("aid" to "170001", "p" to "2"))),
            ReplySpan("视频", DeepLinkTarget("/webview", mapOf("url" to "https://b23.tv/abc", "resolveShortLink" to "true"))),
        ), systemNoticeSpans(content))
    }

    @Test fun webLinksKeepQueryAndUseAppRoutesWhereAvailable() {
        val url = "http://example.org/info?a=1&b=2#top"
        val content = "$url　www.example.org/info\nhttps://space.bilibili.com/42 $url"
        val external = ReplySpan("🔗网页链接", DeepLinkTarget("webview", mapOf("url" to url)))
        assertEquals(listOf(
            external, ReplySpan("　"),
            ReplySpan("🔗网页链接", DeepLinkTarget("webview", mapOf("url" to "https://www.example.org/info"))),
            ReplySpan("\n"), ReplySpan("🔗网页链接", DeepLinkTarget("/member", mapOf("mid" to "42"))),
            ReplySpan(" "), external,
        ), systemNoticeSpans(content))
    }

    @Test fun invalidIdsAndUnfinishedMarkupRemainLiteral() {
        assertTrue(systemNoticeSpans("").isEmpty())
        val text = "<em>原文</em>&amp; 【】【av42】【BV1】【BV17x411w7K0】【bv17x411w7KC】" +
            "【-1】【2251799813685248】【9223372036854775808】（1a）(123)\n#{未闭合}{"
        val spans = systemNoticeSpans(text)
        assertEquals(text, spans.joinToString("") { it.text })
        assertTrue(spans.all { it.target == null })
    }

    @Test fun untrustedTargetsKeepLabelsWithoutNavigationAndDoNotConsumeFollowingLinks() {
        val content = "#{甲}{file:///private}#{乙}{ piliplus://account }#{丙}{https://user@example.org/}#{丁}{}（42）"
        assertEquals(listOf(
            ReplySpan("甲"), ReplySpan("乙"), ReplySpan("丙"), ReplySpan("丁"),
            ReplySpan("（"), ReplySpan("查看动态", DeepLinkTarget("dynamicDetail", mapOf("id" to "42"))), ReplySpan("）"),
        ), systemNoticeSpans(content))
    }
}
