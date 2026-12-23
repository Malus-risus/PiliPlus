package com.example.piliplus.core.data

import java.io.ByteArrayInputStream
import java.nio.charset.CharacterCodingException

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsJsonCodecTest {
    @Test fun preservesBothFlutterBoxesAndUnknownKeys() {
        val source = """{"setting":{"themeMode":1,"sliderOffset":90,"alwaysExapndIntroPanel":true,"newUpstreamKey":[1,"x"]},"video":{"playSpeedDefault":1.25,"playRepeat":2}}"""
        val loaded = SettingsJsonCodec.decode(source)
        assertEquals(ThemeMode.DARK, loaded.themeMode)
        assertEquals(1.25f, loaded.playbackSpeed)
        assertEquals(JsonPrimitive(90), loaded.setting["sliderOffset"])
        assertEquals(loaded, SettingsJsonCodec.decode(SettingsJsonCodec.encode(loaded)))
    }
    @Test fun rejectsIncompleteBackupInsteadOfResettingTheOtherBox() {
        assertThrows(IllegalArgumentException::class.java) { SettingsJsonCodec.decode("""{"setting":{"themeMode":1}}""") }
        assertThrows(IllegalArgumentException::class.java) { SettingsJsonCodec.decode("[]") }
    }
    @Test fun typedPreferencesTolerateUnknownEnumAndBadNumericValues() {
        val loaded = SettingsJsonCodec.decode("""{"setting":{"themeMode":99,"textScale":"bad"},"video":{"playSpeedDefault":20}}""")
        assertEquals(ThemeMode.SYSTEM, loaded.themeMode)
        assertEquals(1f, loaded.textScale)
        assertEquals(4f, loaded.playbackSpeed)
    }
    @Test fun acceptsUtf8BomInASettingsBackup() {
        val loaded = SettingsJsonCodec.decode("\uFEFF" + """{"setting":{"themeMode":1},"video":{}}""")
        assertEquals(ThemeMode.DARK, loaded.themeMode)
    }
    @Test fun restoresLegacyFontWeightAndAllowsTheCurrentSettingToOverrideIt() {
        val legacy = SettingsJsonCodec.decode("""{"setting":{"appFontWeight":6},"video":{}}""")
        val normal = SettingsJsonCodec.decode("""{"setting":{"appFontWeight":-1},"video":{}}""")
        val updated = SettingsJsonCodec.decode("""{"setting":{"appFontWeight":6,"appFontWeightV2":1},"video":{}}""")
        assertEquals(6, legacy.fontWeight)
        assertEquals(3, normal.fontWeight)
        assertEquals(1, updated.fontWeight)
        assertNull(legacy.setting["appFontWeight"])
        val reset = legacy.copy(setting = JsonObject(legacy.setting - "appFontWeightV2"))
        assertEquals(3, reset.fontWeight)
    }
    @Test fun backupReaderStopsBeforeConsumingAnOversizedFile() {
        val input = ByteArrayInputStream(ByteArray(1_024) { 'x'.code.toByte() })
        assertThrows(IllegalArgumentException::class.java) { JsonBackup.readText(input, maxBytes = 8) }
        assertTrue(input.available() > 0)
    }
    @Test fun backupReaderCountsUtf8BytesAndKeepsTheText() {
        val text = "初音"
        val bytes = text.toByteArray(Charsets.UTF_8)
        assertEquals(text, JsonBackup.readText(ByteArrayInputStream(bytes), maxBytes = bytes.size))
        assertThrows(IllegalArgumentException::class.java) {
            JsonBackup.readText(ByteArrayInputStream(bytes), maxBytes = bytes.size - 1)
        }
    }
    @Test fun backupReaderRejectsMalformedUtf8InsteadOfReplacingBytesInsideJson() {
        val prefix = "{\"setting\":{\"unknown\":\"".toByteArray(Charsets.UTF_8)
        val suffix = "\"},\"video\":{}}".toByteArray(Charsets.UTF_8)
        val malformed = prefix + byteArrayOf(0xFF.toByte()) + suffix
        val error = assertThrows(IllegalArgumentException::class.java) {
            JsonBackup.readText(ByteArrayInputStream(malformed), maxBytes = malformed.size)
        }
        assertTrue(error.cause is CharacterCodingException)
        val truncated = byteArrayOf(0xE2.toByte(), 0x82.toByte())
        assertThrows(IllegalArgumentException::class.java) {
            JsonBackup.readText(ByteArrayInputStream(truncated), maxBytes = truncated.size)
        }
        val valid = "{\"setting\":{\"unknown\":\"\uFFFD\"},\"video\":{}}"
        val loaded = JsonBackup.readText(ByteArrayInputStream(valid.toByteArray(Charsets.UTF_8)))
        assertEquals("\uFFFD", SettingsJsonCodec.decode(loaded).string("unknown"))
    }
    @Test fun setAllValidationRejectsInvalidKeysValuesAndDeepJson() {
        assertThrows(IllegalArgumentException::class.java) {
            validateSettingEntries(mapOf(" " to JsonPrimitive(1)))
        }
        assertThrows(IllegalArgumentException::class.java) {
            validateSettingEntries(mapOf("k".repeat(129) to JsonPrimitive(1)))
        }
        assertThrows(IllegalArgumentException::class.java) {
            validateSettingEntries(mapOf("themeMode" to JsonPrimitive(3)))
        }
        assertThrows(IllegalArgumentException::class.java) {
            validateSettingEntries(mapOf("maxCacheSize" to JsonPrimitive(-1)))
        }
        assertThrows(IllegalArgumentException::class.java) {
            validateSettingEntries(mapOf("nested" to JsonObject(mapOf(" " to JsonPrimitive(1)))))
        }
        var deep: JsonElement = JsonPrimitive("leaf")
        repeat(32) { index -> deep = JsonObject(mapOf("level$index" to deep)) }
        assertThrows(IllegalArgumentException::class.java) {
            validateSettingEntries(mapOf("deep" to deep))
        }
        validateSettingEntries(mapOf("themeMode" to JsonPrimitive(2), "nested" to JsonArray(listOf(JsonPrimitive(1)))))
    }
    @Test fun setAllMergeAppliesEveryEntryAndPreservesUnrelatedSettings() {
        val current = JsonObject(mapOf(
            "themeMode" to JsonPrimitive(0),
            "unknown" to JsonArray(listOf(JsonPrimitive("keep"))),
            "webdavPassword" to JsonPrimitive("old"),
        ))
        val entries = linkedMapOf<String, JsonElement>(
            "themeMode" to JsonPrimitive(2),
            "buvid" to JsonPrimitive("custom"),
            "webdavPassword" to JsonPrimitive("new"),
        )
        val merged = mergeSettingEntries(current, entries)
        assertEquals(JsonPrimitive(2), merged["themeMode"])
        assertEquals(JsonPrimitive("custom"), merged["buvid"])
        assertEquals(JsonPrimitive("new"), merged["webdavPassword"])
        assertEquals(current["unknown"], merged["unknown"])
        assertEquals(JsonPrimitive(0), current["themeMode"])
        assertThrows(IllegalArgumentException::class.java) {
            mergeSettingEntries(current, mapOf("buvid" to JsonPrimitive("new"), "themeMode" to JsonPrimitive(3)))
        }
    }
}
