package com.example.piliplus.feature.settings

import com.example.piliplus.core.data.SettingsJsonCodec
import java.io.ByteArrayOutputStream
import java.nio.charset.CharacterCodingException
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsArchiveCodecTest {
    @get:org.junit.Rule val temporary = org.junit.rules.TemporaryFolder()

    @Test fun resetOnlyClearsRepliesWhenTheirBoxOpenedAtStartup() = runBlocking {
        val directory = temporary.newFolder("legacy-data-archive")
        val files = listOf("reply.json", "reply.json.migrated").map { directory.resolve(it) }
        files.forEach { it.writeText("[]") }
        var cleared = false
        resetSavedReplies(temporary.root, false) { cleared = true }
        assertTrue(!cleared && files.all { it.readText() == "[]" })
        resetSavedReplies(temporary.root, true) { cleared = true }
        assertTrue(cleared && files.none { it.exists() })
    }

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
    fun everyRecognizedJsonSectionIsValidatedBeforeRestore() {
        val invalid = mapOf(
            "setting.json" to """{"setting":{}}""",
            "account.json" to "[]",
            "blacklist.json" to """["1"]""",
            "reply.json" to "{}",
            "search.json" to "[1]",
            "local_data.json" to "{}",
        )
        invalid.forEach { (name, text) ->
            assertThrows(name, IllegalArgumentException::class.java) { decode("meta.json" to META, name to text) }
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
    fun nativeSnapshotRequiresExactColumnsAndNumericTypes() {
        val snapshot = """{"watch_history":[{"accountId":"account","bvid":"BV1","cid":1,"title":"设置","cover":"","positionMs":2,"durationMs":3,"watchedAt":4}],"search_history":[],"reply_drafts":[],"local_cache":[]}"""
        val contents = decode("meta.json" to META, "local_data.json" to snapshot)
        assertEquals(Json.parseToJsonElement(snapshot), contents.json("local_data.json"))
        for (invalid in listOf(snapshot.replace("\"cid\":1", "\"cid\":\"1\""), snapshot.replace("\"cover\":\"\",", ""))) {
            assertThrows(IllegalArgumentException::class.java) { decode("meta.json" to META, "local_data.json" to invalid) }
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
    }
}
