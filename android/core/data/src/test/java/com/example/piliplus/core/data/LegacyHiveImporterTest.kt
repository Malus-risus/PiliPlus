package com.example.piliplus.core.data

import java.io.ByteArrayInputStream
import java.io.IOException
import java.io.InputStream
import java.io.RandomAccessFile
import java.math.BigInteger
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.CRC32
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** Wire fixtures follow Hive CE 2.25.0 BinaryWriterImpl, not the importer's conversion code. */
class LegacyHiveImporterTest {
    @get:Rule val temporary = TemporaryFolder()

    @Test fun independentFrameGoldensVerifyCrcCoverageAndFloat64Integers() {
        // Independently generated length/key/value/CRC32 vectors; CRC includes the length word.
        val bytes = hex("1c00000001097468656d654d6f64650100000000000000407211e568") +
            hex("1300000001086e756c6c61626c650044899e7f")
        val box = LegacyHiveReader.read(bytes)
        assertEquals(2L, box.entries["themeMode"])
        assertTrue(box.entries.containsKey("nullable"))
        assertNull(box.entries["nullable"])
        assertTrue(box.issues.isEmpty())
    }

    @Test fun latestWritesWinAndTombstonesAreDifferentFromNullValues() {
        val box = LegacyHiveReader.read(
            frame("updated", integer(1)) + frame("removed", string("old")) +
                frame("updated", integer(2)) + frame("removed", null) +
                frame("nullable", typed(0)) + frame(0L, typed(3, byteArrayOf(1))) +
                frame(0xffffffffL, string("uint32")),
        )
        assertEquals(2L, box.entries["updated"])
        assertFalse(box.entries.containsKey("removed"))
        assertTrue(box.entries.containsKey("nullable"))
        assertEquals(true, box.entries[0L])
        assertEquals("uint32", box.entries[0xffffffffL])
    }

    @Test fun primitiveListsMapsAndNativeCeSetsKeepTheirTypes() {
        val bytes = frame("double", typed(2, doubleBytes(1.25))) +
            frame("bools", typed(8, uint32(2) + byteArrayOf(0, 2))) +
            frame("ints", typed(6, intList(-1, 0, 42))) +
            frame("doubles", typed(7, uint32(2) + doubleBytes(0.5) + doubleBytes(3.0))) +
            frame("strings", typed(9, stringList("初音+test", "", "📺"))) +
            frame("bytes", typed(5, uint32(3) + byteArrayOf(0, 127, -1))) +
            frame("list", typed(10, uint32(3) + typed(0) + integer(7) + string("x"))) +
            frame("map", typed(11, map(string("one") to integer(1), integer(2) to string("two")))) +
            frame("intSet", typed(13, intList(2, 2, 3))) +
            frame("doubleSet", typed(14, uint32(2) + doubleBytes(1.25) + doubleBytes(1.25))) +
            frame("stringSet", typed(15, stringList("x", "x", "y"))) +
            frame("set", typed(19, uint32(2) + string("x") + string("x")))
        val box = LegacyHiveReader.read(bytes)
        assertTrue(box.issues.isEmpty())
        assertEquals(1.25, box.entries["double"])
        assertEquals(listOf(false, true), box.entries["bools"])
        assertEquals(listOf(-1L, 0L, 42L), box.entries["ints"])
        assertEquals(listOf(0.5, 3.0), box.entries["doubles"])
        assertEquals(listOf("初音+test", "", "📺"), box.entries["strings"])
        assertArrayEquals(byteArrayOf(0, 127, -1), box.entries["bytes"] as ByteArray)
        assertEquals(listOf(null, 7L, "x"), box.entries["list"])
        assertEquals(mapOf("one" to 1L, 2L to "two"), box.entries["map"])
        assertEquals(setOf(2L, 3L), box.entries["intSet"])
        assertEquals(setOf(1.25), box.entries["doubleSet"])
        assertEquals(setOf("x", "y"), box.entries["stringSet"])
        assertEquals(setOf("x"), box.entries["set"])
    }

    @Test fun dateTimeDurationAndBigIntAdaptersRetainPrecision() {
        val large = "9223372036854775807"
        val box = LegacyHiveReader.read(
            frame("legacyDate", typed(16, doubleBytes(1_700_000_000_000.0))) +
                frame("utcDate", typed(18, doubleBytes(1_000.125) + byteArrayOf(1))) +
                frame("negativeDate", typed(18, doubleBytes(-0.125) + byteArrayOf(0))) +
                frame("duration", typed(20, doubleBytes(1.125))) +
                frame("wide", typed(17, byteArrayOf(large.length.toByte()) + large.toByteArray())) +
                frame("minimum", integer(Long.MIN_VALUE)),
        )
        assertTrue(box.issues.isEmpty())
        assertEquals(LegacyHiveDateTime(1_700_000_000_000L), box.entries["legacyDate"])
        assertEquals(LegacyHiveDateTime(1_000, true, 125), box.entries["utcDate"])
        assertEquals(LegacyHiveDateTime(-1, false, 875), box.entries["negativeDate"])
        assertEquals(LegacyHiveDuration(1_125), box.entries["duration"])
        assertEquals(BigInteger(large), box.entries["wide"])
        assertEquals(Long.MIN_VALUE, box.entries["minimum"])
        val result = LegacyHiveImporter.importBoxes(mapOf("setting" to frame("wide", typed(17, byteArrayOf(19) + large.toByteArray()))))
        assertEquals(Long.MAX_VALUE, result.preferences.long("wide"))
    }

    @Test fun baselineAdaptersDecodeFieldsCookieMapsSetsAndRules() {
        val owner = fields(3, 0 to integer(123), 1 to string("UP"), 2 to string("face"))
        val level = fields(5, 0 to integer(6), 3 to integer(30_000))
        val info = fields(4, 4 to integer(123), 12 to string("用户"), 2 to string("avatar"), 3 to level)
        val account = account(123, 0, 1, 2, 3)
        val rules = typed(44, stringList("ABC") + stringList("/^spam$/") + stringList("aabb"))
        val result = LegacyHiveImporter.importBoxes(mapOf(
            "account.hive" to frame("123", account),
            "userInfo" to frame("userInfoCache", info),
            "localCache" to frame("owner", owner) + frame("danmakuFilterRules", rules),
            "setting" to frame("msgUnReadTypeV2", typed(43, intList(1, 2, 2))),
        ))
        assertTrue(result.issues.isEmpty())
        val imported = result.accounts.single()
        assertEquals(123L, imported.mid)
        assertEquals("用户", imported.name)
        assertEquals("avatar", imported.face)
        assertEquals(setOf(0, 1, 2, 3), imported.types)
        assertEquals("session-cookie", imported.cookies["SESSDATA"])
        assertEquals("access-key", imported.accessKey)
        assertEquals("refresh-token", imported.refresh)
        assertEquals("buvid", imported.buvid)
        assertEquals(JsonArray(listOf(JsonPrimitive(1), JsonPrimitive(2))), result.preferences.setting["msgUnReadTypeV2"])
        assertEquals(LegacyHiveRuleFilter(listOf("ABC"), listOf("/^spam$/"), setOf("aabb")), result.boxes.getValue("localcache").entries["danmakuFilterRules"])
        val json = result.accountsJson().getValue("123").jsonObject
        assertEquals(JsonArray((0..3).map(::JsonPrimitive)), json["type"])
        assertEquals(JsonPrimitive("session-cookie"), json.getValue("cookies").jsonObject["SESSDATA"])
        assertFalse(imported.toString().contains("session-cookie"))
        assertFalse(result.toString().contains("refresh-token"))
    }

    @Test fun generatedAdaptersKeepAddedFieldsAndUnknownEnumsFollowTheBaselineFallback() {
        val account = fields(
            9, 0 to typed(40, map(string("DedeUserID") to string("123"), string("SESSDATA") to string("session"))),
            3 to typed(10, uint32(1) + typed(42, byteArrayOf(255.toByte()))),
            99 to string("future"),
        )
        val result = LegacyHiveImporter.importBoxes(mapOf("account" to frame("123", account)))
        assertTrue(result.issues.isEmpty())
        assertEquals(setOf(0), result.accounts.single().types)
        val record = result.boxes.getValue("account").entries.getValue("123") as LegacyHiveObject
        assertEquals("future", record.fields[99])
        assertEquals(JsonNull, result.accountsJson().getValue("123").jsonObject["accessKey"])
    }

    @Test fun settingsKeepUnknownValuesAndEnumOrdinalsAndUseTheExistingFontMigration() {
        val nested = typed(11, map(string("future") to typed(10, uint32(2) + string("x") + typed(0))))
        val base = AppPreferences(JsonObject(mapOf("native" to JsonPrimitive(true))), JsonObject(mapOf("keep" to JsonPrimitive(3))))
        val result = LegacyHiveImporter.importBoxes(mapOf(
            "setting" to frame("themeMode", integer(1)) + frame("navBarSort", typed(6, intList(2, 0, 1))) +
                frame("unknown", nested) + frame("appFontWeight", integer(-1)),
            "video.hive" to frame("playRepeat", integer(4)) + frame("playSpeedDefault", typed(2, doubleBytes(1.25))),
        ), base)
        assertTrue(result.issues.isEmpty())
        assertEquals(1, result.preferences.int("themeMode"))
        assertEquals(listOf(2, 0, 1), result.preferences.navigationTabs)
        assertEquals(JsonObject(mapOf("future" to JsonArray(listOf(JsonPrimitive("x"), JsonNull)))), result.preferences.setting["unknown"])
        assertEquals(true, result.preferences.bool("native"))
        assertEquals(3, result.preferences.fontWeight)
        assertFalse(result.preferences.setting.containsKey("appFontWeight"))
        assertEquals(4, result.preferences.playRepeat)
        assertEquals(1.25f, result.preferences.playbackSpeed, 0.0f)
        assertEquals(3, result.preferences.int("keep", box = PreferenceBox.VIDEO))
    }

    @Test fun progressUsesCidAndMillisecondsAndSearchHistoryKeepsItsOrder() {
        val result = LegacyHiveImporter.importBoxes(mapOf(
            "watchProgress" to frame("42", integer(120_500)) + frame(43L, integer(0)) +
                frame("bad", integer(1)) + frame("44", integer(-1)),
            "historyWord" to frame("cacheList", typed(9, stringList("最新 📺", "初音+test", "重复", "重复"))),
            "reply" to frame("7", typed(5, uint32(2) + byteArrayOf(1, 2))),
        ))
        assertEquals(listOf(LegacyHiveWatchProgress(42, 120_500), LegacyHiveWatchProgress(43, 0)), result.watchProgress)
        assertEquals(listOf("最新 📺", "初音+test", "重复", "重复"), result.searchHistory)
        assertEquals(2, result.issues.count { it.box == "watchprogress" })
        assertArrayEquals(byteArrayOf(1, 2), result.boxes.getValue("reply").entries["7"] as ByteArray)
    }

    @Test fun invalidCredentialsAndTypedSearchRecordsAreNotSilentlyCoerced() {
        val bad = fields(9, 0 to typed(40, map(string("DedeUserID") to string("456"), string("SESSDATA") to string("session"))))
        val result = LegacyHiveImporter.importBoxes(mapOf(
            "account" to frame("123", bad) + frame("456", fields(9, 0 to typed(40, map(string("DedeUserID") to string("456"))))),
            "historyword" to frame("cacheList", typed(10, uint32(1) + integer(123))),
        ))
        assertTrue(result.accounts.isEmpty())
        assertTrue(result.searchHistory.isEmpty())
        assertEquals(3, result.issues.size)
    }

    @Test fun accountIdentityRequiresAnUnambiguousNumericCookieAndMatchingBoxKey() {
        for (mid in listOf(null, "", "0", "-1", "+123", " 123", "123 ", "not-a-mid", "9223372036854775808")) {
            val cookies = listOf(string("SESSDATA") to string("session")) +
                (mid?.let { listOf(string("DedeUserID") to string(it)) } ?: emptyList())
            val result = LegacyHiveImporter.importBoxes(mapOf("account" to frame("123", fields(9, 0 to typed(40, map(*cookies.toTypedArray()))))))
            assertTrue(mid.orEmpty(), result.accounts.isEmpty())
            assertEquals("account", result.issues.single().box)
        }
        for (key in listOf("", "bad", "0", "-1", "+123", "124", "9223372036854775808")) {
            val result = LegacyHiveImporter.importBoxes(mapOf("account" to frame(key, account(123, 0))))
            assertTrue(key, result.accounts.isEmpty())
            assertEquals(1, result.issues.size)
        }
        val maximum = fields(9, 0 to typed(40, map(
            string("DedeUserID") to string(Long.MAX_VALUE.toString()), string("SESSDATA") to string("session"),
        )))
        val valid = LegacyHiveImporter.importBoxes(mapOf("account" to frame(Long.MAX_VALUE.toString(), maximum)))
        assertEquals(Long.MAX_VALUE, valid.accounts.single().mid)
        assertTrue(valid.issues.isEmpty())
    }

    @Test fun cookieSyntaxAndValueTypesAreValidatedBeforeExport() {
        val invalidCookies = listOf(
            string("SESSDATA") to integer(1), string("DedeUserID") to integer(123),
            integer(1) to string("cookie"), string("") to string("cookie"),
            string("bad;name") to string("cookie"), string("bad name") to string("cookie"), string("bad\\name") to string("cookie"),
            string("cookie") to string("value; SESSDATA=injected"), string("cookie") to string("value\r\nheader"),
            string("cookie") to string("非ASCII"), string("非ASCII") to string("value"),
            string("bad\u0000name") to string("value"), string("cookie") to string("bad\u007fvalue"),
        )
        for (invalid in invalidCookies) {
            val cookies = listOf(string("DedeUserID") to string("123"), string("SESSDATA") to string("session"), invalid)
            val result = LegacyHiveImporter.importBoxes(mapOf("account" to frame("123", fields(9, 0 to typed(40, map(*cookies.toTypedArray()))))))
            assertTrue(result.accounts.isEmpty())
            assertEquals("Invalid LoginAccount record", result.issues.single().reason)
        }
        for (session in listOf("", " ", "\t")) {
            val record = fields(9, 0 to typed(40, map(string("DedeUserID") to string("123"), string("SESSDATA") to string(session))))
            assertTrue(LegacyHiveImporter.importBoxes(mapOf("account" to frame("123", record))).accounts.isEmpty())
        }
    }

    @Test fun invalidOptionalAccountFieldsDoNotDiscardOtherAccountsOrRevealCredentials() {
        val cookies = typed(40, map(string("DedeUserID") to string("123"), string("SESSDATA") to string("private-session")))
        val invalidFields = listOf(
            1 to integer(1), 2 to typed(3, byteArrayOf(1)), 4 to integer(1),
            3 to string("not-roles"), 3 to typed(6, intList(0)),
        )
        for (field in invalidFields) {
            val result = LegacyHiveImporter.importBoxes(mapOf("account" to
                frame("123", fields(9, 0 to cookies, field)) + frame("456", account(456, 0)),
            ))
            assertEquals(listOf(456L), result.accounts.map { it.mid })
            assertEquals("account", result.issues.single().box)
            assertFalse(result.toString().contains("private-session"))
            assertFalse(result.issues.toString().contains("private-session"))
        }
    }

    @Test fun duplicateNumericIdentitiesCannotSilentlyOverwriteExportedCredentials() {
        val result = LegacyHiveImporter.importBoxes(mapOf("account" to
            frame(123L, account(123, 0)) + frame("00123", fields(9, 0 to typed(40, map(
                string("DedeUserID") to string("123"), string("SESSDATA") to string("second-session"),
            )))),
        ))
        assertEquals(123L, result.accounts.single().mid)
        assertEquals("session-cookie", result.accounts.single().cookies["SESSDATA"])
        assertEquals(setOf("123"), result.accountsJson().keys)
        assertEquals("account", result.issues.single().box)
    }

    @Test fun missingRolesAndNullableTokensKeepTheBaselineAccountJsonShape() {
        val record = fields(9, 0 to typed(40, map(
            string("DedeUserID") to string("123"), string("SESSDATA") to string("session"), string("future_cookie") to string("a=b+%20"),
        )), 1 to typed(0), 2 to typed(0), 4 to typed(0))
        val result = LegacyHiveImporter.importBoxes(mapOf("account" to frame("123", record)))
        val account = result.accounts.single()
        assertTrue(result.issues.isEmpty())
        assertTrue(account.types.isEmpty())
        assertEquals("a=b+%20", account.cookies["future_cookie"])
        assertNull(account.buvid)
        assertEquals(JsonArray(emptyList()), account.toJson()["type"])
        assertEquals(JsonNull, account.toJson()["accessKey"])
        assertEquals(JsonNull, account.toJson()["refresh"])
        assertFalse(account.toJson().containsKey("buvid"))
    }

    @Test fun corruptCrcStopsAtTheValidPrefixWithoutInventingLaterRecords() {
        val corrupt = frame("broken", string("value")).also { it[it.lastIndex] = (it.last().toInt() xor 1).toByte() }
        val result = LegacyHiveImporter.importBoxes(mapOf("setting" to frame("safe", integer(1)) + corrupt + frame("later", integer(2))))
        assertEquals(1, result.preferences.int("safe"))
        assertNull(result.preferences.value("later"))
        assertEquals("setting", result.issues.single().box)
        assertTrue(result.issues.single().reason.contains("CRC32"))
    }

    @Test fun truncatedHeadersAndBodiesKeepTheValidPrefix() {
        val prefix = frame("safe", integer(1))
        val next = frame("cut", string("payload"))
        for (length in listOf(1, 2, 3, 4, next.size - 1)) {
            val box = LegacyHiveReader.read(prefix + next.copyOf(length))
            assertEquals(1L, box.entries["safe"])
            assertFalse(box.entries.containsKey("cut"))
            assertEquals(1, box.issues.size)
            assertTrue(box.issues.single().reason.contains("Truncated"))
        }
    }

    @Test fun invalidAndOversizedLengthsDoNotAllocateClaimedPayloads() {
        for (length in listOf(0L, 7L, LegacyHiveReader.MAX_FRAME_BYTES.toLong() + 1, 0xffffffffL)) {
            val box = LegacyHiveReader.read(frame("safe", integer(1)) + uint32(length))
            assertEquals(1L, box.entries["safe"])
            assertEquals(1, box.issues.size)
        }
        val box = LegacyHiveReader.read(ByteArray(LegacyHiveReader.MAX_BOX_BYTES + 1))
        assertTrue(box.entries.isEmpty())
        assertTrue(box.issues.single().reason.contains("size limit"))
    }

    @Test fun unsupportedAdaptersAndBadCollectionsStayWithinTheirVerifiedFrames() {
        var nested = typed(0)
        repeat(40) { nested = typed(10, uint32(1) + nested) }
        val bytes = frame("unknown", typed(21, byteArrayOf(0xe8.toByte(), 3))) +
            frame("count", typed(10, uint32(0xffffffffL))) +
            frame("deep", nested) + frame("later", string("valid"))
        val box = LegacyHiveReader.read(bytes)
        assertEquals(mapOf<Any, Any?>("later" to "valid"), box.entries)
        assertEquals(3, box.issues.size)
    }

    @Test fun malformedUtf8AndNonFiniteNumbersAreRejectedWithoutDiscardingOtherFrames() {
        val bytes = frame("utf8", typed(4, uint32(1) + byteArrayOf(0xff.toByte()))) +
            frame("nan", typed(2, doubleBytes(Double.NaN))) +
            frame("infinity", typed(1, doubleBytes(Double.POSITIVE_INFINITY))) +
            frame("overflow", typed(1, doubleBytes(Long.MAX_VALUE.toDouble()))) +
            frame("later", string("valid"))
        val box = LegacyHiveReader.read(bytes)
        assertEquals(mapOf<Any, Any?>("later" to "valid"), box.entries)
        assertEquals(4, box.issues.size)
    }

    @Test fun multibyteKeysUseUtf8ByteLengthsAndHiveReferencesKeepBoxNames() {
        val key = "界".repeat(85)
        val reference = typed(12, uint32(2) + byteArrayOf(7) + "account".toByteArray() +
            byteArrayOf(1, 3) + "123".toByteArray() + byteArrayOf(0) + uint32(4))
        val box = LegacyHiveReader.read(frame(key, string("ok")) + frame("references", reference))
        assertTrue(box.issues.isEmpty())
        assertEquals("ok", box.entries[key])
        assertEquals(LegacyHiveReferences("account", listOf("123", 4L)), box.entries["references"])
    }

    @Test fun jsonKeyCollisionsDoNotOverwriteAnExistingNativeValue() {
        val collision = typed(11, map(string("1") to string("string"), integer(1) to string("integer")))
        val base = AppPreferences(setting = JsonObject(mapOf("keep" to JsonPrimitive("native"))))
        val result = LegacyHiveImporter.importBoxes(mapOf("setting" to frame("keep", collision)), base)
        assertEquals("native", result.preferences.string("keep"))
        assertEquals(1, result.issues.size)
    }

    @Test fun bigIntegerProgressStaysWithinInt64WithoutNewerAndroidApis() {
        fun big(value: String) = typed(17, byteArrayOf(value.length.toByte()) + value.toByteArray(Charsets.US_ASCII))
        val result = LegacyHiveImporter.importBoxes(mapOf("watchprogress" to
            frame("1", big(Long.MAX_VALUE.toString())) + frame("2", big("9223372036854775808")) +
                frame("3", big(Long.MIN_VALUE.toString())) + frame("4", big("-9223372036854775809")),
        ))
        assertEquals(listOf(LegacyHiveWatchProgress(1, Long.MAX_VALUE)), result.watchProgress)
        assertEquals(3, result.issues.count { it.box == "watchprogress" })
    }

    @Test fun directoryImportUsesExactLowercaseFilesAndLeavesEverySourceUntouched() {
        val directory = temporary.newFolder("hive")
        val settings = frame("themeMode", integer(2))
        directory.resolve("setting.hive").writeBytes(settings)
        directory.resolve("account.hive").writeBytes(frame("123", account(123, 0)))
        directory.resolve("historyword.hive").writeBytes(frame("cacheList", typed(9, stringList("latest"))))
        directory.resolve("setting.hivec").writeBytes(frame("themeMode", integer(0)))
        directory.resolve("account.lock").writeText("lock")
        val before = directory.listFiles()!!.associate { it.name to it.readBytes() }
        val result = LegacyHiveImporter.importDirectory(directory)
        assertTrue(result.issues.isEmpty())
        assertEquals(2, result.preferences.int("themeMode"))
        assertEquals(123L, result.accounts.single().mid)
        assertEquals(listOf("latest"), result.searchHistory)
        before.forEach { (name, bytes) -> assertArrayEquals(bytes, directory.resolve(name).readBytes()) }
        assertEquals(5, directory.listFiles()!!.size)
    }

    @Test fun oversizedFilesAndMissingDirectoriesReturnDiagnosticsWithoutReplacingPreferences() {
        val directory = temporary.newFolder("oversized")
        RandomAccessFile(directory.resolve("setting.hive"), "rw").use { it.setLength(LegacyHiveReader.MAX_BOX_BYTES.toLong() + 1) }
        val base = AppPreferences(setting = JsonObject(mapOf("themeMode" to JsonPrimitive(1))))
        val result = LegacyHiveImporter.importDirectory(directory, base)
        assertEquals(base, result.preferences)
        assertEquals("setting", result.issues.single().box)
        val missing = LegacyHiveImporter.importDirectory(directory.resolve("missing"), base)
        assertEquals(base, missing.preferences)
        assertEquals(1, missing.issues.size)
    }

    @Test fun streamingHandlesShortReadsAndDoesNotCloseTheCallersStream() {
        val data = ByteArrayInputStream(frame("safe", integer(1)))
        var closed = false
        val stream = object : InputStream() {
            override fun read(): Int = data.read()
            override fun read(buffer: ByteArray, offset: Int, length: Int): Int = data.read(buffer, offset, minOf(length, 3))
            override fun close() { closed = true }
        }
        assertEquals(1L, LegacyHiveReader.read(stream).entries["safe"])
        assertFalse(closed)
        val failing = object : InputStream() { override fun read(): Int = throw IOException("private detail") }
        assertEquals("Unable to read box", LegacyHiveReader.read(failing).issues.single().reason)
    }

    private fun account(mid: Long, vararg roles: Int): ByteArray = fields(
        9, 0 to typed(40, map(
            string("DedeUserID") to string(mid.toString()), string("SESSDATA") to string("session-cookie"),
            string("bili_jct") to string("csrf"),
        )),
        1 to string("access-key"), 2 to string("refresh-token"),
        3 to typed(10, uint32(roles.size.toLong()) + join(roles.map { typed(42, byteArrayOf(it.toByte())) })),
        4 to string("buvid"),
    )

    private fun fields(type: Int, vararg fields: Pair<Int, ByteArray>) = typed(
        type + 32, byteArrayOf(fields.size.toByte()) + join(fields.map { byteArrayOf(it.first.toByte()) + it.second }),
    )
    private fun typed(type: Int, payload: ByteArray = byteArrayOf()) = byteArrayOf(type.toByte()) + payload
    private fun integer(value: Long) = typed(1, doubleBytes(value.toDouble()))
    private fun string(value: String) = typed(4, rawString(value))
    private fun rawString(value: String): ByteArray = value.toByteArray(Charsets.UTF_8).let { uint32(it.size.toLong()) + it }
    private fun stringList(vararg values: String) = uint32(values.size.toLong()) + join(values.map(::rawString))
    private fun intList(vararg values: Long) = uint32(values.size.toLong()) + join(values.map { doubleBytes(it.toDouble()) })
    private fun map(vararg values: Pair<ByteArray, ByteArray>) = uint32(values.size.toLong()) + join(values.map { it.first + it.second })
    private fun uint32(value: Long) = ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(value.toInt()).array()
    private fun doubleBytes(value: Double) = ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).putDouble(value).array()
    private fun join(values: List<ByteArray>) = values.fold(byteArrayOf()) { result, value -> result + value }
    private fun hex(value: String) = value.chunked(2).map { it.toInt(16).toByte() }.toByteArray()

    private fun frame(key: Any, value: ByteArray?): ByteArray {
        val encodedKey = if (key is String) key.toByteArray(Charsets.UTF_8).let {
            require(it.size <= 255)
            byteArrayOf(1, it.size.toByte()) + it
        } else byteArrayOf(0) + uint32((key as Number).toLong())
        val payload = encodedKey + (value ?: byteArrayOf())
        val frame = uint32(payload.size.toLong() + 8) + payload
        val crc = CRC32().apply { update(frame) }.value
        return frame + uint32(crc)
    }
}
