package com.example.piliplus.feature.settings

import com.example.piliplus.core.data.SettingsJsonCodec
import java.io.ByteArrayOutputStream
import java.nio.charset.CharacterCodingException
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsArchiveCodecTest {
    @Test
    fun roundTripPreservesUtf8SettingsUnknownFieldsAndFontBytes() {
        val settings = """{"setting":{"unknown":"搜索","enableSponsorBlock":true},"video":{}}"""
        val files = linkedMapOf(
            "meta.json" to ("\uFEFF" + META).toByteArray(),
            "setting.json" to settings.toByteArray(),
            "search.json" to """["弹幕","设置"]""".toByteArray(),
            SettingsArchiveCodec.FONT_FILE to byteArrayOf(0, 1, -1, 42),
        )
        val output = ByteArrayOutputStream()
        SettingsArchiveCodec.encode(files, output)
        val contents = SettingsArchiveCodec.decode(output.toByteArray().inputStream())
        assertEquals(files.keys, contents.files.keys)
        files.forEach { (name, bytes) -> assertArrayEquals(bytes, contents.files.getValue(name)) }
        assertEquals(Json.parseToJsonElement(settings), contents.json("setting.json"))
        assertEquals(listOf("弹幕", "设置"), SettingsArchiveCodec.searchTerms(contents))
        assertNull(contents.json("account.json"))
        assertNull(SettingsArchiveCodec.warning(contents, 1, "1.0"))
    }

    @Test
    fun legacySettingsInAnArchiveCannotSubstituteForItsBlacklistEntry() {
        val meta = "meta.json" to META
        val settings = "setting.json" to """{"setting":{"themeMode":1,"blackMids":[42],"historyPause":true},"video":{}}"""
        val settingsOnly = decode(meta, settings)
        val backup = SettingsJsonCodec.decode(SettingsArchiveCodec.utf8(settingsOnly.files.getValue("setting.json")))
        assertEquals(setOf("themeMode"), backup.setting.keys)
        assertNull(settingsOnly.json("blacklist.json"))
        for (blacklist in listOf("[]", "[6000000000]")) {
            val archive = decode(meta, settings, "blacklist.json" to blacklist)
            assertEquals(Json.parseToJsonElement(blacklist), archive.json("blacklist.json"))
        }
    }

    @Test
    fun utf8AcceptsBomAndRejectsMalformedOrTruncatedBytes() {
        assertEquals("设置", SettingsArchiveCodec.utf8("\uFEFF设置".toByteArray()))
        for (bytes in listOf(byteArrayOf(0xFF.toByte()), byteArrayOf(0xE2.toByte(), 0x82.toByte()))) {
            assertThrows(CharacterCodingException::class.java) { SettingsArchiveCodec.utf8(bytes) }
        }
    }

    @Test
    fun missingWrongAndUnsupportedMetadataCannotBeImported() {
        assertThrows(IllegalStateException::class.java) { decode() }
        assertThrows(IllegalArgumentException::class.java) { decode("meta.json" to META.replace("data_archive", "other")) }
        assertThrows(IllegalStateException::class.java) { decode("meta.json" to META.replace("65536", "\"65536\"")) }
        assertThrows(IllegalArgumentException::class.java) { decode("meta.json" to META.replace("65536", "131072")) }
    }

    @Test
    fun damagedPublicEntriesDoNotBlockReadingOtherEntriesForRestore() {
        val valid = mapOf(
            "setting.json" to """{"setting":{},"video":{}}""",
            "account.json" to "{}",
            "blacklist.json" to "[6000000000]",
            "reply.json" to "[]",
            "search.json" to """["搜索"]""",
        )
        val invalid = mapOf(
            "setting.json" to """{"setting":{}}""",
            "account.json" to "[]",
            "blacklist.json" to """["1"]""",
            "reply.json" to "{}",
        )
        invalid.forEach { (name, text) ->
            for (damaged in listOf(text.toByteArray(), "[".toByteArray(), byteArrayOf(0xFF.toByte()))) {
                val files = (valid + ("meta.json" to META)).mapValues { it.value.toByteArray() } + (name to damaged)
                val output = ByteArrayOutputStream()
                SettingsArchiveCodec.encode(files, output)
                val contents = SettingsArchiveCodec.decode(output.toByteArray().inputStream())
                assertArrayEquals(name, damaged, contents.files.getValue(name))
                valid.forEach { (other, value) ->
                    if (other != name) assertEquals(name, Json.parseToJsonElement(value), contents.json(other))
                }
                assertEquals(listOf("搜索"), SettingsArchiveCodec.searchTerms(contents))
            }
        }
    }

    @Test
    fun nestedAndUnknownZipPathsAreIgnored() {
        val contents = decode(
            "meta.json" to META,
            "../setting.json" to "invalid",
            "nested/account.json" to "invalid",
            "unknown.json" to "invalid",
        )
        assertEquals(setOf("meta.json"), contents.files.keys)
        assertThrows(IllegalArgumentException::class.java) {
            SettingsArchiveCodec.encode(mapOf("meta.json" to META.toByteArray(), "../setting.json" to byteArrayOf()), ByteArrayOutputStream())
        }
    }

    @Test
    fun publicSearchTakesPrecedenceEvenWhenEmpty() {
        val native = "local_data.json" to withLegacySearch("""[{"term":"native","searchedAt":42}]""")
        val publicSearch = decode("meta.json" to META, native, "search.json" to """["public","other","public"]""")
        assertEquals(listOf("public", "other", "public"), SettingsArchiveCodec.searchTerms(publicSearch))
        val empty = decode("meta.json" to META, native, "search.json" to "[]")
        assertEquals(emptyList<String>(), SettingsArchiveCodec.searchTerms(empty))
    }

    @Test
    fun missingSearchDataIsDistinctFromAnEmptyLegacyList() {
        assertNull(SettingsArchiveCodec.searchTerms(decode("meta.json" to META)))
        val native = decode("meta.json" to META, "local_data.json" to NATIVE_TABLES)
        assertNull(SettingsArchiveCodec.searchTerms(native))
        val empty = decode("meta.json" to META, "local_data.json" to withLegacySearch("[]"))
        assertEquals(emptyList<String>(), SettingsArchiveCodec.searchTerms(empty))
    }

    @Test
    fun invalidPublicSearchDoesNotFallBackOrBlockNativeTables() {
        val native = withLegacySearch("""[{"term":"legacy","searchedAt":42}]""")
        for (search in listOf("[", "null", "{}", "[1]", "[null]")) {
            val contents = decode("meta.json" to META, "local_data.json" to native, "search.json" to search)
            assertThrows(search, IllegalArgumentException::class.java) { SettingsArchiveCodec.searchTerms(contents) }
            SettingsArchiveCodec.validateNativeTables(contents.json("local_data.json") as JsonObject)
        }
    }

    @Test
    fun invalidNativeSnapshotDoesNotBlockPublicSearch() {
        val invalidJson = decode("meta.json" to META, "local_data.json" to "{", "search.json" to """["public"]""")
        assertEquals(listOf("public"), SettingsArchiveCodec.searchTerms(invalidJson))
        assertThrows(IllegalArgumentException::class.java) { invalidJson.json("local_data.json") }

        val invalidTables = decode("meta.json" to META, "local_data.json" to "{}", "search.json" to """["public"]""")
        assertEquals(listOf("public"), SettingsArchiveCodec.searchTerms(invalidTables))
        assertThrows(IllegalArgumentException::class.java) {
            SettingsArchiveCodec.validateNativeTables(invalidTables.json("local_data.json") as JsonObject)
        }
    }

    @Test
    fun legacySearchSortsDescendingAndPreservesTiesAndDuplicatesIndependentlyOfNativeTables() {
        val native = """{"watch_history":null,"search_history":[
            {"term":"tie","searchedAt":7},{"term":"old","searchedAt":-1},
            {"term":"other tie","searchedAt":7},{"term":"new","searchedAt":9223372036854775807},
            {"term":"tie","searchedAt":2}]}"""
        val contents = decode("meta.json" to META, "local_data.json" to native)
        assertEquals(listOf("new", "tie", "other tie", "tie", "old"), SettingsArchiveCodec.searchTerms(contents))
        assertThrows(IllegalArgumentException::class.java) {
            SettingsArchiveCodec.validateNativeTables(contents.json("local_data.json") as JsonObject)
        }
    }

    @Test
    fun invalidLegacySearchDoesNotBlockNativeTables() {
        for (search in listOf(
            "null", "{}", "[1]", """[{"term":"legacy"}]""", """[{"term":1,"searchedAt":42}]""",
            """[{"term":"legacy","searchedAt":"42"}]""", """[{"term":"legacy","searchedAt":42.5}]""",
            """[{"term":"legacy","searchedAt":9223372036854775808}]""",
            """[{"term":"legacy","searchedAt":42,"extra":true}]""",
        )) {
            val contents = decode("meta.json" to META, "local_data.json" to withLegacySearch(search))
            assertThrows(search, IllegalArgumentException::class.java) { SettingsArchiveCodec.searchTerms(contents) }
            SettingsArchiveCodec.validateNativeTables(contents.json("local_data.json") as JsonObject)
        }
    }

    @Test
    fun nativeTablesRequireExactTablesColumnsAndTypes() {
        SettingsArchiveCodec.validateNativeTables(Json.parseToJsonElement(NATIVE_TABLES) as JsonObject)
        val invalid = listOf(
            NATIVE_TABLES.dropLast(1) + """, "unknown":[]}""",
            """{"watch_history":[],"reply_drafts":[]}""",
            NATIVE_TABLES.replace("\"cover\":\"\",", ""),
            NATIVE_TABLES.replace("\"cover\":\"\",", """"cover":"","extra":0,"""),
            NATIVE_TABLES.replace("\"text\":\"draft\"", "\"text\":false"),
        ) + listOf("\"1\"", "1.5", "true", "null", "9223372036854775808", "-9223372036854775809").map { value ->
            NATIVE_TABLES.replace("\"cid\":1", "\"cid\":$value")
        }
        for (snapshot in invalid) {
            assertThrows(snapshot, IllegalArgumentException::class.java) {
                SettingsArchiveCodec.validateNativeTables(Json.parseToJsonElement(snapshot) as JsonObject)
            }
        }
    }

    @Test
    fun nativeTablesRejectInvalidTableRowAndColumnShapes() {
        val invalid = listOf(
            """{"watch_history":null,"reply_drafts":[],"local_cache":[]}""",
            """{"watch_history":[null],"reply_drafts":[],"local_cache":[]}""",
            NATIVE_TABLES.replace("\"json\":\"{}\"", "\"json\":{}"),
            NATIVE_TABLES.replace("\"cid\":1", "\"cid\":[]"),
        )
        for (snapshot in invalid) {
            assertThrows(snapshot, IllegalStateException::class.java) {
                SettingsArchiveCodec.validateNativeTables(Json.parseToJsonElement(snapshot) as JsonObject)
            }
        }
    }

    @Test
    fun inflatedLimitAlsoCountsIgnoredEntries() {
        val output = ByteArrayOutputStream()
        ZipOutputStream(output).use { zip ->
            zip.putNextEntry(ZipEntry("ignored"))
            val chunk = ByteArray(8192)
            repeat(SettingsArchiveCodec.MAX_BYTES / chunk.size + 1) { zip.write(chunk) }
            zip.closeEntry()
        }
        assertThrows(IllegalArgumentException::class.java) {
            SettingsArchiveCodec.decode(output.toByteArray().inputStream())
        }
    }

    @Test
    fun supportedNewerArchivesWarnAboutFormatAppAndVersion() {
        val meta = META.replace("65536", "65537").replace("PiliPlus", "Other").replace("\"versionCode\":1", "\"versionCode\":2")
        val warning = SettingsArchiveCodec.warning(decode("meta.json" to meta), 1, "1.0")!!
        assertTrue(warning.contains("1.1"))
        assertTrue(warning.contains("「Other」"))
        assertTrue(warning.contains("构建号 2"))
    }

    private fun withLegacySearch(search: String): String = NATIVE_TABLES.dropLast(1) + """, "search_history":$search}"""

    private fun decode(vararg files: Pair<String, String>): SettingsArchiveContents {
        val output = ByteArrayOutputStream()
        ZipOutputStream(output).use { zip ->
            files.forEach { (name, text) ->
                zip.putNextEntry(ZipEntry(name))
                zip.write(text.toByteArray())
                zip.closeEntry()
            }
        }
        return SettingsArchiveCodec.decode(output.toByteArray().inputStream())
    }

    private companion object {
        const val META = """{"type":"data_archive","formatVersion":65536,"appName":"PiliPlus","versionCode":1,"versionName":"1.0"}"""
        const val NATIVE_TABLES = """{"watch_history":[{"accountId":"account","bvid":"BV1","cid":1,"title":"设置","cover":"","positionMs":2,"durationMs":3,"watchedAt":4}],
            "reply_drafts":[{"accountId":"account","oid":1,"parentId":0,"text":"draft","updatedAt":-9223372036854775808}],
            "local_cache":[{"accountId":"account","key":"profile","json":"{}","expiresAt":9223372036854775807}]}"""
    }
}
