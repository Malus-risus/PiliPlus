package com.example.piliplus.core.data

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Test

class SavedReplyCodecTest {
    @Test fun archiveMergeUsesLastDuplicateAndRejectsAnInvalidTailBeforeWriting() {
        val rows = Json.parseToJsonElement("""[{"id":"42","ctime":"10"},{"id":42,"ctime":"20"}]""").jsonArray
        assertEquals(20L, SavedReplyCodec.records(rows).single().ctime)
        val invalid = Json.parseToJsonElement("""[{"id":"42"},{"id":"0"}]""").jsonArray
        assertThrows(IllegalArgumentException::class.java) { SavedReplyCodec.records(invalid) }
    }

    @get:org.junit.Rule val temporary = org.junit.rules.TemporaryFolder()

    @Test fun resetOnlyClearsRepliesWhenTheirBoxOpenedAtStartup() = runBlocking {
        val directory = temporary.newFolder("legacy-data-archive")
        val files = listOf("reply.json", "reply.json.migrated").map { directory.resolve(it) }
        files.forEach { it.writeText("[]") }
        var cleared = false
        resetSavedReplies(temporary.root, false) { cleared = true }
        assertEquals(false, cleared)
        assertEquals(listOf("[]", "[]"), files.map { it.readText() })
        resetSavedReplies(temporary.root, true) { cleared = true }
        assertEquals(true, cleared)
        assertFalse(files.any { it.exists() })
    }

    @Test fun preservedArchiveRetriesFailedWritesButNeverReplaysAfterSuccess() = runBlocking {
        val files = temporary.newFolder("files")
        val source = files.resolve("legacy-data-archive/reply.json")
        source.parentFile!!.mkdirs()
        val original = """[{"id":"42","ctime":"23","content":{"message":"保留"}}]"""
        source.writeText(original)
        val failed = runCatching { migratePreservedReplies(files) { throw java.io.IOException() } }
        assertEquals(true, failed.exceptionOrNull() is java.io.IOException)
        assertEquals(original, source.readText())
        val imported = mutableListOf<String>()
        migratePreservedReplies(files) { rows -> imported += rows.single().storageKey }
        migratePreservedReplies(files) { throw AssertionError("Replayed old comments") }
        assertEquals(listOf("42"), imported)
        assertFalse(source.exists())
        assertEquals(original, files.resolve("legacy-data-archive/reply.json.migrated").readText())
    }

    @Test fun postedReplyMatchesFlutterMemberEmoteAndThreadMapping() {
        val reply = Json.parseToJsonElement("""{
            "rpid":9007199254740993,"oid":12,"type":1,"root":31,"parent":42,"ctime":1700000000,
            "track_info":"discard","other":123,
            "member":{"mid":"91","uname":"用户","avatar":"avatar.png","level_info":{"current_level":5},
                "vip":{"vipStatus":1,"vipType":2},"official_verify":{"type":-1}},
            "content":{"message":"你好[笑]","members":[],"emote":{"[笑]":{"meta":{"size":2},"url":"smile.png"}},
                "pictures":[{"img_src":"photo.png","img_width":64}]}
        }""").jsonObject
        val row = SavedReplyCodec.fromPostedReply(reply)
        assertEquals("9007199254740993", row.storageKey)
        assertEquals(1700000000L, row.ctime)
        val decoded = SavedReplyCodec.decode(row)
        assertEquals(row.storageKey, decoded.getValue("id").jsonPrimitive.content)
        assertEquals("31", decoded.getValue("root").jsonPrimitive.content)
        assertEquals("42", decoded.getValue("parent").jsonPrimitive.content)
        assertFalse("trackInfo" in decoded)
        assertFalse("other" in decoded)
        val member = decoded.getValue("member").jsonObject
        assertEquals("用户", member.getValue("name").jsonPrimitive.content)
        assertEquals("avatar.png", member.getValue("face").jsonPrimitive.content)
        assertEquals("-1", member.getValue("officialVerifyType").jsonPrimitive.content)
        val content = decoded.getValue("content").jsonObject
        assertEquals("你好[笑]", content.getValue("message").jsonPrimitive.content)
        assertFalse("members" in content)
        assertEquals("2", content.getValue("emotes").jsonObject.getValue("[笑]").jsonObject.getValue("size").jsonPrimitive.content)
        assertEquals("photo.png", content.getValue("pictures").jsonArray.single().jsonObject.getValue("imgSrc").jsonPrimitive.content)
        assertEquals(decoded, SavedReplyCodec.decode(SavedReplyCodec.encode(decoded)))
    }

    @Test fun readsLegacyBinaryAndRejectsAnUnusableImportKey() {
        val legacy = SavedReply("42", byteArrayOf(16, 42, 80, 10, 98, 4, 10, 2, 104, 105), 10)
        assertEquals("hi", SavedReplyCodec.decode(legacy).getValue("content").jsonObject.getValue("message").jsonPrimitive.content)
        assertThrows(IllegalArgumentException::class.java) {
            SavedReplyCodec.encode(Json.parseToJsonElement("""{"id":"0"}""").jsonObject)
        }
    }
}
