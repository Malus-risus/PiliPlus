package com.example.piliplus.core.network

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RequestSigningTest {
    @Test fun wbiUsesTheBaselinePermutationAndAnIndependentGoldenDigest() {
        val key = WbiSigner.mixinKey("7cd084941338484aae1ad9425b84077c", "4932caff0ff746eab6f01bf08b70ac45")
        assertEquals("ea1db124af3c7062474693fa704f4ff8", key)
        val result = WbiSigner.sign(mapOf("foo" to 114, "bar" to 514, "baz" to 1919810), key, 1702204169)
        // Independent MD5 fixture: bar=514&baz=1919810&foo=114&wts=1702204169 + key.
        assertEquals("6149fdadf571698ca7e6a567265cd0ee", result["w_rid"])
        assertEquals("1702204169", result["wts"])
    }

    @Test fun wbiSanitizesOnlyTheCanonicalDigestAndReplacesStaleSignature() {
        val key = "ea1db124af3c7062474693fa704f4ff8"
        val original = WbiSigner.sign(mapOf("name" to "a!b*c('d)", "w_rid" to "stale", "missing" to null), key, 123)
        val clean = WbiSigner.sign(mapOf("name" to "abcd"), key, 123)
        assertEquals(clean["w_rid"], original["w_rid"])
        assertEquals("a!b*c('d)", original["name"])
        assertFalse(original.containsKey("missing"))
    }

    @Test fun appSignaturePreservesDartUnicodeAndPunctuationEncoding() {
        val result = AppSigner.sign(
            mapOf("name" to "空 格 📺", "punctuation" to "!()*'~", "sign" to "old", "ts" to 0),
            1702204169, appKey = "test_key", appSecret = "test_secret",
        )
        assertEquals("4a5051e986898df07d37cbfcb65cfc84", result["sign"])
        assertEquals("test_key", result["appkey"])
        assertEquals("1702204169", result["ts"])
        assertEquals("空 格 📺", result["name"])
    }

    @Test fun appRepeatedParametersSortKeysAndPreserveElementOrder() {
        val result = AppSigner.signEntries(
            linkedMapOf("z" to "last", "tag" to listOf("b", "a"), "a" to "first", "sign" to "old"),
            1702204169, appKey = "test_key", appSecret = "test_secret",
        )
        // Independent MD5 fixture: a=first&appkey=test_key&tag=b&tag=a&ts=1702204169&z=last + test_secret.
        assertEquals(
            listOf(
                "a" to "first", "appkey" to "test_key", "tag" to "b", "tag" to "a",
                "ts" to "1702204169", "z" to "last", "sign" to "36d32c5eb2305807215e0fd690bf0aa8",
            ),
            result,
        )
    }

    @Test fun appRepeatedParametersPreserveEmptyDuplicateAndEncodedValues() {
        val result = AppSigner.signEntries(
            mapOf(
                "空 键" to listOf("", "空 格 📺", "!()*'~", "空 格 📺"),
                "a&b" to listOf("x=y", "a+b"),
                "empty" to emptyList<String>(), "missing" to null,
            ),
            1702204169, appKey = "test_key", appSecret = "test_secret",
        )
        // Fixture encodes a&b as a%26b, x=y as x%3Dy, a+b as a%2Bb and each Unicode value separately.
        assertEquals(
            listOf(
                "a&b" to "x=y", "a&b" to "a+b", "appkey" to "test_key", "ts" to "1702204169",
                "空 键" to "", "空 键" to "空 格 📺", "空 键" to "!()*'~", "空 键" to "空 格 📺",
                "sign" to "b523004d4d923161fcb37aa56ab30d9f",
            ),
            result,
        )
    }

    @Test fun appElementOrderChangesTheDigestWhileMapInsertionOrderDoesNot() {
        val forward = AppSigner.signEntries(
            linkedMapOf("z" to "last", "tag" to listOf("b", "a"), "a" to "first"),
            1702204169, appKey = "test_key", appSecret = "test_secret",
        )
        val reorderedKeys = AppSigner.signEntries(
            linkedMapOf("a" to "first", "tag" to listOf("b", "a"), "z" to "last"),
            1702204169, appKey = "test_key", appSecret = "test_secret",
        )
        val reversedElements = AppSigner.signEntries(
            mapOf("a" to "first", "tag" to listOf("a", "b"), "z" to "last"),
            1702204169, appKey = "test_key", appSecret = "test_secret",
        )
        assertEquals(forward, reorderedKeys)
        assertEquals("36d32c5eb2305807215e0fd690bf0aa8", forward.last().second)
        // Independent MD5 fixture: a=first&appkey=test_key&tag=a&tag=b&ts=1702204169&z=last + test_secret.
        assertEquals("d46fd8df2f1f9d165624ea67a6167a75", reversedElements.last().second)
        assertFalse(forward.last().second == reversedElements.last().second)
    }

    @Test fun appMapCompatibilityRejectsRepeatedKeysInsteadOfFlatteningThem() {
        val failure = runCatching { AppSigner.sign(mapOf("tag" to listOf("b", "a")), 123) }.exceptionOrNull()
        assertTrue(failure is IllegalArgumentException)
        assertTrue(failure?.message.orEmpty().contains("signEntries"))

        val scalar = AppSigner.sign(mapOf("tag" to "b"), 123)
        val singleElement = AppSigner.sign(
            mapOf("tag" to listOf("b"), "empty" to emptyList<String>(), "missing" to null), 123,
        )
        assertEquals(scalar, singleElement)
        assertEquals("b", singleElement["tag"])
        assertFalse(singleElement.containsKey("empty"))
        assertFalse(singleElement.containsKey("missing"))
    }

    @Test fun componentEncodingNeverUsesFormPlusForSpaces() {
        assertEquals("a%20b%2F%E4%B8%AD%E6%96%87%F0%9F%93%BA", dartEncodeComponent("a b/中文📺"))
        assertEquals("!()*'~-_.", dartEncodeComponent("!()*'~-_."))
    }

    @Test fun incompleteSigningKeysFailInsteadOfSendingAnUnsignedRequest() {
        assertTrue(runCatching { WbiSigner.mixinKey("short", "short") }.exceptionOrNull() is IllegalArgumentException)
        assertTrue(runCatching { WbiSigner.sign(emptyMap(), "", 123) }.exceptionOrNull() is IllegalArgumentException)
    }
}
