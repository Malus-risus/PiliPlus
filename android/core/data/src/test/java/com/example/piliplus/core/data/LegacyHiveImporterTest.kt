package com.example.piliplus.core.data

import java.io.ByteArrayInputStream
import java.io.IOException
import java.io.InputStream
import java.io.RandomAccessFile
import java.math.BigInteger
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.CRC32
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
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
        assertNull(imported.expiresIn)
        assertEquals(JsonArray(listOf(JsonPrimitive(1), JsonPrimitive(2))), result.preferences.setting["msgUnReadTypeV2"])
        assertEquals(LegacyHiveRuleFilter(listOf("ABC"), listOf("/^spam$/"), setOf("aabb")), result.boxes.getValue("localcache").entries["danmakuFilterRules"])
        val json = result.accountsJson().getValue("123").jsonObject
        assertEquals(JsonArray((0..3).map(::JsonPrimitive)), json["type"])
        assertFalse(json.containsKey("expires_in"))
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
            5 to string("1700000000"), 5 to typed(2, doubleBytes(1.5)),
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
        )), 1 to typed(0), 2 to typed(0), 4 to typed(0), 5 to typed(0))
        val result = LegacyHiveImporter.importBoxes(mapOf("account" to frame("123", record)))
        val account = result.accounts.single()
        assertTrue(result.issues.isEmpty())
        assertTrue(account.types.isEmpty())
        assertEquals("a=b+%20", account.cookies["future_cookie"])
        assertNull(account.buvid)
        assertNull(account.expiresIn)
        assertEquals(JsonArray(emptyList()), account.toJson()["type"])
        assertEquals(JsonNull, account.toJson()["accessKey"])
        assertEquals(JsonNull, account.toJson()["refresh"])
        assertFalse(account.toJson().containsKey("buvid"))
        assertFalse(account.toJson().containsKey("expires_in"))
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

    @Test fun startupUsesSupportHiveOnlyAndRetriesOnlyUncommittedBoxes() = runBlocking {
        val files = temporary.newFolder("files")
        val writes = mutableListOf<String>()
        files.resolve("setting.hive").writeBytes(frame("ignored", integer(1)))
        assertTrue(migrateLegacyHive(files) { name, _ -> writes += name }.isEmpty())
        val hive = files.resolve("hive").apply { mkdir() }
        hive.resolve("setting.hive").writeBytes(frame("themeMode", integer(1)))
        hive.resolve("video.hive").writeBytes(frame("playRepeat", integer(4)))
        hive.resolve("account.hive").writeBytes(frame("123", account(123, 0, 3)))
        hive.resolve("userinfo.hive").writeBytes(frame("userInfoCache", fields(4, 4 to integer(123), 12 to string("昵称"))))
        hive.resolve("historyword.hive").writeBytes(frame("cacheList", typed(9, stringList("原词", "旧词"))))
        hive.resolve("watchprogress.hive").writeBytes(frame("42", integer(0)))
        hive.resolve("reply.hive").writeBytes(replyFrame("42", "102a"))
        hive.resolve("setting.hivec").writeBytes(byteArrayOf(1))
        val before = hive.listFiles()!!.associate { it.name to it.readBytes() }
        val issues = migrateLegacyHive(files) { name, data ->
            writes += name
            when (name) {
                "setting" -> assertEquals(ThemeMode.DARK, data.preferences.themeMode)
                "video" -> throw IOException("private detail")
                "account" -> assertEquals("昵称", data.accounts.single().name)
                "historyword" -> assertEquals(listOf("原词", "旧词"), data.searchHistory)
                "watchprogress" -> assertEquals(0L, data.watchProgress.single().positionMs)
                "reply" -> assertArrayEquals(byteArrayOf(16, 42), data.legacyReplies().single().proto)
                else -> throw AssertionError(name)
            }
        }
        assertEquals(listOf("setting", "video", "account", "historyword", "watchprogress", "reply"), writes)
        assertEquals("video", issues.single().box)
        assertFalse(issues.toString().contains("private detail"))
        writes.clear()
        assertTrue(migrateLegacyHive(files) { name, data ->
            writes += name
            assertEquals(4, data.preferences.playRepeat)
        }.isEmpty())
        assertEquals(listOf("video"), writes)
        assertTrue(migrateLegacyHive(files) { _, _ -> throw AssertionError("Replayed committed data") }.isEmpty())
        assertEquals(before.keys, hive.listFiles()!!.map { it.name }.toSet())
        before.forEach { (name, bytes) -> assertArrayEquals(bytes, hive.resolve(name).readBytes()) }
    }

    @Test fun replyTimesComeFromTopLevelCtimeNotStorageKeysOrNestedReplies() {
        val newest = hex("0a04100150631002500162025064509601")
        val data = LegacyHiveImporter.importBoxes(mapOf("reply.hive" to (
            replyFrame("100", "1064500a") + replyFrame("2", "0a04100150631002500162025064509601") +
                replyFrame("3", "1003")
        )))
        val rows = data.legacyReplies().associateBy { it.storageKey }
        assertEquals(150L, rows.getValue("2").ctime)
        assertEquals(10L, rows.getValue("100").ctime)
        assertEquals(0L, rows.getValue("3").ctime)
        assertArrayEquals(newest, rows.getValue("2").proto)
    }

    @Test fun replyIndexRejectsMissingIdsAndTruncatedOrOverflowingFields() {
        for (bad in listOf("", "5001", "1000", "10015080", "1001620201", "10010d00", "100100", "100150" + "ff".repeat(9) + "02")) {
            assertThrows(IllegalArgumentException::class.java) { replyCreationTime(hex(bad)) }
        }
    }

    @Test fun replyHistoryUsesStartupSettingsWithoutALegacyFile() = runBlocking {
        val files = temporary.newFolder("fresh-replies")
        var opened = false
        val issues = migrateLegacyHive(files, saveReply = { opened = true; true }) { _, _ ->
            throw AssertionError("No legacy data to import")
        }
        assertTrue(issues.isEmpty())
        assertTrue(opened)
        assertFalse(files.resolve("legacy-hive-v1.reply").exists())
    }

    @Test fun replyMigrationWaitsForTheEffectiveSettingBeforeReadingTheBox() = runBlocking {
        val files = temporary.newFolder("reply-settings")
        val hive = files.resolve("hive").apply { mkdir() }
        val settings = hive.resolve("setting.hive")
        val marker = files.resolve("legacy-hive-v1.reply")
        hive.resolve("reply.hive").writeBytes(replyFrame("42", "102a"))
        settings.writeBytes(byteArrayOf(1))
        val issues = migrateLegacyHive(files) { _, _ -> throw AssertionError("Settings unavailable") }
        assertEquals("setting", issues.single().box)
        assertFalse(marker.exists())
        settings.writeBytes(frame("saveReply", typed(3, byteArrayOf(0))))
        var enabled = true
        assertTrue(migrateLegacyHive(files, saveReply = { enabled }) { name, data ->
            assertEquals("setting", name)
            enabled = data.preferences.saveReply
        }.isEmpty())
        assertFalse(enabled)
        assertFalse(marker.exists())
        enabled = true
        assertTrue(migrateLegacyHive(files, saveReply = { enabled }) { name, data ->
            assertEquals("reply", name)
            assertEquals("42", data.legacyReplies().single().storageKey)
        }.isEmpty())
        assertTrue(marker.isFile)
    }

    @Test fun replyMigrationDefersUntilEnabledAndRetriesDamagedBoxesAndFailedWrites() = runBlocking {
        val files = temporary.newFolder("reply-files")
        val hive = files.resolve("hive").apply { mkdir() }
        val source = hive.resolve("reply.hive")
        val marker = files.resolve("legacy-hive-v1.reply")
        val key = "9007199254740993"
        val record = replyFrame(key, "102a508001")
        source.writeBytes(record + byteArrayOf(1))
        assertTrue(migrateLegacyHive(files, saveReply = { false }) { _, _ -> throw AssertionError() }.isEmpty())
        assertFalse(marker.exists())
        assertEquals("reply", migrateLegacyHive(files) { _, _ -> throw AssertionError() }.single().box)
        assertFalse(marker.exists())
        source.writeBytes(record + frame("43", integer(1)))
        assertEquals("reply", migrateLegacyHive(files) { _, data -> data.legacyReplies() }.single().box)
        assertFalse(marker.exists())
        source.writeBytes(record + replyFrame("43", "102b5080"))
        assertEquals("reply", migrateLegacyHive(files) { _, data -> data.legacyReplies() }.single().box)
        assertFalse(marker.exists())
        source.writeBytes(record + frame("43", integer(1)) + frame("43", null))
        assertEquals("reply", migrateLegacyHive(files) { _, _ -> throw IOException() }.single().box)
        assertFalse(marker.exists())
        assertTrue(migrateLegacyHive(files) { name, data ->
            assertEquals("reply", name)
            val row = data.legacyReplies().single()
            assertEquals(key, row.storageKey)
            assertEquals(128L, row.ctime)
            assertArrayEquals(byteArrayOf(16, 42, 80, -128, 1), row.proto)
        }.isEmpty())
        assertTrue(marker.isFile)
    }

    @Test fun damagedLogoutCannotReviveAnAccountAndOtherBoxesCanFinish() = runBlocking {
        val files = temporary.newFolder("files")
        val hive = files.resolve("hive").apply { mkdir() }
        val accounts = hive.resolve("account.hive")
        val login = frame("123", account(123, 0))
        val logout = frame("123", null)
        accounts.writeBytes(login + logout.dropLast(1).toByteArray())
        hive.resolve("historyword.hive").writeBytes(frame("cacheList", typed(9, stringList("旧词"))))
        val searches = mutableListOf<String>()
        val issues = migrateLegacyHive(files) { name, data ->
            assertEquals("historyword", name)
            searches += data.searchHistory
        }
        assertEquals("account", issues.single().box)
        assertFalse(issues.toString().contains("session-cookie"))
        assertEquals(listOf("旧词"), searches)
        searches.clear()
        accounts.writeBytes(login + logout)
        val retried = mutableListOf<String>()
        assertTrue(migrateLegacyHive(files) { name, data ->
            retried += name
            assertTrue(data.accounts.isEmpty())
            searches += data.searchHistory
        }.isEmpty())
        assertEquals(listOf("account"), retried)
        assertTrue(searches.isEmpty())
    }

    @Test fun cancellationAfterWriteAndConcurrentRestartsPreserveNativeValues() {
        val files = temporary.newFolder("files")
        val hive = files.resolve("hive").apply { mkdir() }
        hive.resolve("watchprogress.hive").writeBytes(
            frame("42", integer(0)) + frame(42L, integer(1)) + frame("43", integer(75)) + frame("44", integer(123_456)),
        )
        val progress = mutableMapOf("43" to 0L, "BV1-42" to 99L)
        assertThrows(CancellationException::class.java) {
            runBlocking {
                migrateLegacyHive(files) { _, data ->
                    data.importProgress(progress::containsKey) { key, ms -> progress[key] = ms }
                    throw CancellationException()
                }
            }
        }
        assertEquals(mapOf("43" to 0L, "BV1-42" to 99L, "42" to 0L, "44" to 123_456L), progress)
        progress["44"] = 2L
        var retries = 0
        runBlocking {
            List(2) {
                async {
                    migrateLegacyHive(files) { _, data ->
                        retries++
                        yield()
                        data.importProgress(progress::containsKey) { key, ms -> progress[key] = ms }
                    }
                }
            }.awaitAll().forEach { assertTrue(it.isEmpty()) }
        }
        assertEquals(1, retries)
        assertEquals(2L, progress["44"])
    }

    @Test fun nativePreferencesWinEvenWhenNullOrUsingLegacyKeysAndConnectionsCannotMix() {
        val source = SettingsJsonCodec.decode("""
            {"setting":{"themeMode":1,"rcmdSource":2,"unknown":"legacy","newKey":[1,true],
            "webdavUri":"https://legacy.invalid","webdavPassword":"synthetic"},"video":{"playRepeat":4,"cacheVideoFit":2}}
        """.trimIndent())
        val native = SettingsJsonCodec.decode("""
            {"setting":{"themeMode":0,"appRcmd":false,"unknown":null,"webdavUri":"https://native.invalid"},
            "video":{"playRepeat":0}}
        """.trimIndent())
        val merged = SettingsJsonCodec.mergeLegacyPreferences(native.setting, source.setting, false)
        assertEquals(JsonObject(native.setting + ("newKey" to source.setting.getValue("newKey"))), merged)
        assertEquals(merged, SettingsJsonCodec.mergeLegacyPreferences(merged, source.setting, false))
        val video = SettingsJsonCodec.mergeLegacyPreferences(native.video, source.video, false)
        assertEquals(JsonPrimitive(0), video["playRepeat"])
        assertEquals(JsonPrimitive(2), video["cacheVideoFit"])
        val empty = JsonObject(emptyMap())
        assertEquals(source.setting, SettingsJsonCodec.mergeLegacyPreferences(empty, source.setting, false))
        val encrypted = SettingsJsonCodec.mergeLegacyPreferences(empty, source.setting, true)
        assertFalse(encrypted.containsKey("webdavPassword"))
        assertFalse(encrypted.containsKey("webdavUri"))
    }

    @Test fun missingAccountsPreserveExistingCredentialsAndAnonymousRoleAssignments() {
        val cookies = typed(40, map(string("DedeUserID") to string("456"), string("SESSDATA") to string("session")))
        val expiresIn = 4_102_444_800L
        val data = LegacyHiveImporter.importBoxes(mapOf(
            "account" to frame("123", account(123, 0, 3)) +
                frame("456", fields(
                    9, 0 to cookies, 3 to typed(10, uint32(1) + typed(42, byteArrayOf(1))),
                    5 to integer(expiresIn),
                )),
        ))
        assertTrue(data.issues.isEmpty())
        assertEquals(expiresIn, data.accounts.single { it.mid == 456L }.expiresIn)
        assertEquals(JsonPrimitive(expiresIn), data.accountsJson().getValue("456").jsonObject["expires_in"])
        val fresh = data.missingAccounts(emptyList(), "fallback")
        assertEquals(JsonPrimitive(expiresIn), fresh.getValue("456").jsonObject["expires_in"])
        assertEquals(JsonPrimitive("buvid"), fresh.getValue("123").jsonObject["buvid"])
        assertEquals(JsonPrimitive("fallback"), fresh.getValue("456").jsonObject["buvid"])
        assertEquals(JsonArray(listOf(JsonPrimitive(1))), fresh.getValue("456").jsonObject["type"])
        val existing = Account("123", 123, "native", roles = setOf(AccountRole.MAIN))
        val missing = data.missingAccounts(listOf(existing), null)
        assertEquals(setOf("456"), missing.keys)
        assertEquals(JsonArray(emptyList()), missing.getValue("456").jsonObject["type"])
        assertEquals(JsonPrimitive(expiresIn), missing.getValue("456").jsonObject["expires_in"])
        assertTrue(data.missingAccounts(listOf(existing, Account("456", 456, "saved")), null).isEmpty())
    }

    @Test fun localCacheOnlySuppliesPersistedPreferencesAndOlderBuvidIsAFallback() {
        val data = LegacyHiveImporter.importBoxes(mapOf(
            "localcache" to frame("blackMids", typed(43, intList(42, 42, 6_000_000_000))) +
                frame("buvid", string("cache")) + frame("historyPause", typed(3, byteArrayOf(1))) +
                frame("mixinKey", string("temporary")),
        ))
        val cached = data.cachedPreferences()
        val prefs = AppPreferences(SettingsJsonCodec.mergeLegacyPreferences(JsonObject(mapOf("buvid" to JsonPrimitive("new"))), cached, false))
        assertEquals("new", prefs.buvid)
        assertEquals("cache", AppPreferences(cached).buvid)
        assertEquals(setOf(42L, 6_000_000_000L), prefs.blackMids)
        assertTrue(prefs.bool("historyPause"))
        assertNull(prefs.value("mixinKey"))
        assertTrue(AppPreferences().blackMids.isEmpty())
        assertNull(AppPreferences().buvid)
    }

    @Test fun historyKeepsFullTermsIncludingDuplicatesBelowAllNativeRows() {
        val original = "  " + "搜索".repeat(150) + " "
        val terms = listOf(original, "重复", "旧词", "重复") + List(60) { "term-$it" }
        val imported = legacySearchRecords(terms, 1000)
        assertEquals(terms, imported.map { it.term })
        assertEquals(999L, imported.first().searchedAt)
        assertTrue(imported.zipWithNext().all { (first, second) -> first.searchedAt > second.searchedAt })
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

    private fun replyFrame(key: String, payload: String): ByteArray {
        val bytes = hex(payload)
        return frame(key, typed(5, uint32(bytes.size.toLong()) + bytes))
    }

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
