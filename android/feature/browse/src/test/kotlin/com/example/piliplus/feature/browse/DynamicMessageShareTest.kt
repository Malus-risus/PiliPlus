package com.example.piliplus.feature.browse

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DynamicMessageShareTest {
    private fun json(text: String): JsonObject = Json.parseToJsonElement(text).jsonObject

    @Test fun dynamicUsesRawDescriptionIdAndAuthorFace() {
        val item = BrowseParsers.dynamic(json("""
            {"id_str":"9007199254740993","basic":{"comment_type":17,"rid_str":"900"},
             "modules":{"module_author":{"name":"UP","mid":9007199254740995,"face":"//example.invalid/avatar.jpg"},
              "module_dynamic":{"desc":{"text":""},"major":{"opus":{"summary":{"text":"摘要"},
               "pics":[{"url":"//example.invalid/picture.jpg"}]}}}}}
        """))
        assertTrue(canShareDynamicToMessage(item.raw))
        assertEquals(json("""
            {"id":"9007199254740993","title":"","headline":"","source":11,
             "thumb":"//example.invalid/avatar.jpg","author":"UP","author_id":"9007199254740995"}
        """), dynamicMessageShareContent(item.raw))
    }

    @Test fun articleTypesUseRidAndTheFirstOpusPicture() {
        for ((type, source) in listOf("11" to 2, "\"12\"" to 6)) {
            val item = json("""
                {"id_str":"101","basic":{"comment_type":$type,"rid_str":"00042","comment_id_str":"99"},
                 "modules":{"module_author":{"name":"作者","mid":"42","face":"avatar.jpg"},
                  "module_dynamic":{"desc":{"text":null},"major":{"blocked":null,"opus":{"summary":{"text":"摘要"},
                   "pics":[{"url":"http://example.invalid/first.jpg"},{"url":"second.jpg"}]}}}}}
            """)
            assertTrue(canShareDynamicToMessage(item))
            assertEquals(json("""
                {"id":"00042","title":"摘要","headline":"","source":$source,
                 "thumb":"http://example.invalid/first.jpg","author":"作者","author_id":"42"}
            """), dynamicMessageShareContent(item))
        }
    }

    @Test fun otherCommentTypesNeverProduceACard() {
        for (type in listOf("1", "10", "13", "16", "18", "null", "\"unknown\"")) {
            val item = json("""
                {"id_str":"1","basic":{"comment_type":$type,"rid_str":"2"},
                 "modules":{"module_author":{"name":"UP","mid":42},"module_dynamic":{"desc":{"text":"正文"}}}}
            """)
            assertFalse(type, canShareDynamicToMessage(item))
            assertNull(type, dynamicMessageShareContent(item))
        }
    }

    @Test fun anyNonNullBlockedValueSuppressesAnOtherwiseValidCard() {
        for (blocked in listOf("{}", "false", "0", "\"\"")) {
            val item = json("""
                {"id_str":"1","basic":{"comment_type":17},
                 "modules":{"module_author":{"name":"UP","mid":42},
                  "module_dynamic":{"desc":{"text":"正文"},"major":{"blocked":$blocked}}}}
            """)
            assertFalse(blocked, canShareDynamicToMessage(item))
            assertNull(blocked, dynamicMessageShareContent(item))
        }
    }

    @Test fun absentAuthorFieldsKeepTheFlutterPayloadShapeAndEmptyThumbIsOmitted() {
        val article = json("""
            {"basic":{"comment_type":12,"rid_str":"2"},
             "modules":{"module_author":{"face":"avatar.jpg"},"module_dynamic":{"major":{"opus":{
              "summary":{"text":""},"pics":[{"url":""},{"url":"second.jpg"}]}}}}}
        """)
        assertEquals(json("""
            {"id":"2","title":"","headline":"","source":6,"author":null,"author_id":"null"}
        """), dynamicMessageShareContent(article))

        val dynamic = json("""
            {"id_str":9007199254740993,"basic":{"comment_type":17},
             "modules":{"module_author":{"name":"","mid":0,"face":""},"module_dynamic":{"desc":{"text":"正文"}}}}
        """)
        assertEquals(json("""
            {"id":9007199254740993,"title":"正文","headline":"","source":11,"author":"","author_id":"0"}
        """), dynamicMessageShareContent(dynamic))
    }

    @Test fun missingDynamicModuleStillShowsShareEntryButCannotBuildPayload() {
        val item = json("""
            {"id_str":"1","basic":{"comment_type":17},"modules":{"module_author":{"name":"UP","mid":42}}}
        """)
        assertTrue(canShareDynamicToMessage(item))
        assertNull(dynamicMessageShareContent(item))
    }

    @Test fun missingShareIdOrTitleDoesNotUseDisplayFallbacks() {
        for (item in listOf(
            """{"id_str":"1","basic":{"comment_type":11,"comment_id_str":"2"},
                "modules":{"module_dynamic":{"desc":{"text":"正文"}}}}""",
            """{"id_str":"1","basic":{"comment_type":17},"modules":{"module_dynamic":{"major":{"opus":{"title":"标题"}}}},
                "orig":{"modules":{"module_dynamic":{"desc":{"text":"原动态"}}}}}""",
        )) {
            assertNull(dynamicMessageShareContent(json(item)))
        }
    }

    @Test fun dynamicWithoutIdStrPreservesNullInsteadOfUsingDisplayId() {
        val item = json("""
            {"id":"1","basic":{"comment_type":17},"modules":{"module_author":{},"module_dynamic":{"desc":{"text":"正文"}}}}
        """)
        assertEquals(json("""
            {"id":null,"title":"正文","headline":"","source":11,"author":null,"author_id":"null"}
        """), dynamicMessageShareContent(item))
    }
}
