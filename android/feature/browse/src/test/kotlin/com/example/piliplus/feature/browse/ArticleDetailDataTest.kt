package com.example.piliplus.feature.browse

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

// Synthetic data objects checked against Flutter 531510cc81f678e9b9344e2b81d0346d12b6a8fa.
class ArticleDetailDataTest {
    @Test fun opusReadsBasicAndTypedModulesFromItem() {
        val data = json("""
            {
              "item": {
                "id_str": "9007199254740993",
                "basic": {"comment_id_str":"9007199254740995","comment_type":12,"rid_str":"88"},
                "modules": [
                  {"module_type":"MODULE_TYPE_CONTENT","module_content":{"paragraphs":[
                    {"para_type":1,"align":0,"text":{"nodes":[{"node_type":1,"word":{"words":"正文","font_level":"regular"}}]}},
                    {"para_type":2,"pic":{"pics":[{"url":"//example.invalid/body.jpg","width":640,"height":480,"comment":"图注"}]}}
                  ]}},
                  {"module_type":"MODULE_TYPE_AUTHOR","module_author":{
                    "mid":9007199254740997,"name":"作者","face":"//example.invalid/face.jpg","pub_ts":1733600000,
                    "official":{"type":0,"desc":"认证"}
                  }},
                  {"module_type":"MODULE_TYPE_TITLE","module_title":{"text":"专栏标题"}},
                  {"module_type":"MODULE_TYPE_EXTEND","module_extend":{"items":[{"text":"标签一"},{"text":"标签二"}]}},
                  {"module_type":"MODULE_TYPE_STAT","module_stat":{
                    "comment":{"count":0},"forward":{"count":"17"},
                    "like":{"count":31,"status":"STATE_LIKE"},"favorite":{"count":4,"status":0}
                  }}
                ]
              }
            }
        """)
        val detail = parseOpusArticleDetail(data)
        val modules = data.getValue("item").jsonObject.getValue("modules") as JsonArray
        assertEquals("9007199254740993", detail.idStr)
        assertEquals(OpusArticleBasic("9007199254740995", 12, "88"), detail.basic)
        assertEquals(ArticleDetailAuthor(9007199254740997L, "作者", "//example.invalid/face.jpg",
            modules[1].jsonObject.getValue("module_author").jsonObject), detail.author)
        assertEquals(OpusArticleStat(ArticleStatCount(0, null), ArticleStatCount(17, null),
            ArticleStatCount(31, true), ArticleStatCount(4, false)), detail.stat)
        assertEquals("专栏标题", detail.title)
        assertEquals(modules[3].jsonObject.getValue("module_extend").jsonObject["items"], detail.tags)
        assertEquals(modules[0].jsonObject.getValue("module_content").jsonObject["paragraphs"], detail.paragraphs)
        assertNull(detail.blocked)
        assertNull(detail.fallbackId)
    }

    @Test fun opusReadsFallbackWithoutAnItem() {
        val detail = parseOpusArticleDetail(json("""{"fallback":{"id":"88"}}"""))
        assertEquals("88", detail.fallbackId)
        assertNull(detail.idStr)
        assertNull(detail.basic)
        assertNull(detail.paragraphs)
    }

    @Test fun opusKeepsBlockedPayloadWithoutBody() {
        val data = json("""
            {"item":{"basic":{"comment_id_str":"88","comment_type":12},"modules":[{
              "module_type":"MODULE_TYPE_BLOCKED","module_blocked":{
                "blocked_type":1,"title":"正文暂不可见","hint_message":"请检查查看权限",
                "bg_img":{"img_day":"//example.invalid/day.png","img_dark":"//example.invalid/dark.png"},
                "icon":{"img_day":"//example.invalid/icon.png"},
                "button":{"text":"了解详情","jump_url":"https://example.invalid/help","check":{"text":"查看"}}
              }
            }]}}
        """)
        val detail = parseOpusArticleDetail(data)
        val modules = data.getValue("item").jsonObject.getValue("modules") as JsonArray
        assertEquals(modules.single().jsonObject["module_blocked"], detail.blocked)
        assertNull(detail.paragraphs)
    }

    @Test fun opusIgnoresWrongShapesAndUsesLastModuleOfEachType() {
        val objectModules = parseOpusArticleDetail(json("""
            {"fallback":{"id":88},"id_str":"outer","item":{"modules":{"module_title":{"text":"unused"}}}}
        """))
        assertNull(objectModules.fallbackId)
        assertNull(objectModules.idStr)
        assertNull(objectModules.title)

        val detail = parseOpusArticleDetail(json("""
            {"item":{"basic":{"comment_id_str":88,"comment_type":"bad"},"modules":[
              null, 12, {"module_type":"UNKNOWN","module_author":{"name":"unused"}},
              {"module_type":"MODULE_TYPE_TITLE","module_title":{"text":"old"}},
              {"module_type":"MODULE_TYPE_TITLE","module_title":null},
              {"module_type":"MODULE_TYPE_CONTENT","module_content":{"paragraphs":[]}},
              {"module_type":"MODULE_TYPE_BLOCKED","module_blocked":[]},
              {"module_type":"MODULE_TYPE_STAT","module_stat":{"like":{"count":-1,"status":true},"comment":[]}}
            ]}}
        """))
        assertEquals(OpusArticleBasic(null, null, null), detail.basic)
        assertNull(detail.author)
        assertNull(detail.title)
        assertEquals(JsonArray(emptyList()), detail.paragraphs)
        assertNull(detail.blocked)
        assertEquals(ArticleStatCount(null, true), detail.stat?.like)
        assertNull(detail.stat?.comment)
    }

    @Test fun readUsesViewTitleNullableAuthorFirstCoverAndHtml() {
        val detail = parseReadArticleDetail(json("""
            {"title":"旧版专栏","author":null,"origin_image_urls":["//example.invalid/first.jpg","//example.invalid/second.jpg"],
             "type":0,"content":"<p>正文</p>"}
        """))
        assertEquals("旧版专栏", detail.title)
        assertNull(detail.author)
        assertEquals("//example.invalid/first.jpg", detail.cover)
        assertEquals(0, detail.type)
        assertEquals("<p>正文</p>", detail.content)
        assertNull(detail.ops)
        assertNull(detail.paragraphs)
    }

    @Test fun readKeepsViewOps() {
        val data = json("""
            {"title":"专栏","author":{"mid":"9007199254740993","name":"作者","face":"//example.invalid/face.jpg"},
             "type":3,"content":"", "ops":[
               {"insert":"正文\n","attributes":{"class":"normal"}},
               {"insert":{"video-card":{"id":"BV1Example","url":"//example.invalid/video.jpg"}},
                "attributes":{"class":"video-card card"}}
             ]}
        """)
        val detail = parseReadArticleDetail(data)
        assertEquals(9007199254740993L, detail.author?.mid)
        assertEquals("作者", detail.author?.name)
        assertEquals("//example.invalid/face.jpg", detail.author?.face)
        assertEquals(3, detail.type)
        assertEquals("", detail.content)
        assertEquals(data["ops"], detail.ops)
        assertNull(detail.paragraphs)
    }

    @Test fun readKeepsEmbeddedOpusParagraphs() {
        val data = json("""
            {"opus":{"content":{"paragraphs":[{"para_type":4,"text":{"nodes":[{"node_type":1,"word":{"words":"引文"}}]}}]}}}
        """)
        val detail = parseReadArticleDetail(data)
        assertEquals(data.getValue("opus").jsonObject.getValue("content").jsonObject["paragraphs"], detail.paragraphs)
        assertNull(detail.content)
        assertNull(detail.ops)
    }

    @Test fun readDoesNotGuessMissingOrMalformedFields() {
        val empty = ReadArticleDetail(null, null, null, null, null, null, null)
        assertEquals(empty, parseReadArticleDetail(json("{}")))
        assertEquals(empty, parseReadArticleDetail(json("""
            {"title":42,"author":[],"origin_image_urls":[null,"//example.invalid/second.jpg"],
             "type":"3","content":{},"ops":{},"opus":{"content":{"paragraphs":{}}}}
        """)))
        val detail = parseReadArticleDetail(json("""{"author":{},"origin_image_urls":[],"ops":[]}"""))
        assertNotNull(detail.author)
        assertNull(detail.author?.name)
        assertNull(detail.cover)
        assertEquals(JsonArray(emptyList()), detail.ops)
    }

    private fun json(source: String) = Json.parseToJsonElement(source).jsonObject
}
