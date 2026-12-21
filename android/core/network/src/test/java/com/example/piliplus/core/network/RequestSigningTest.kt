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

    @Test fun componentEncodingNeverUsesFormPlusForSpaces() {
        assertEquals("a%20b%2F%E4%B8%AD%E6%96%87%F0%9F%93%BA", dartEncodeComponent("a b/中文📺"))
        assertEquals("!()*'~-_.", dartEncodeComponent("!()*'~-_."))
    }

    @Test fun incompleteSigningKeysFailInsteadOfSendingAnUnsignedRequest() {
        assertTrue(runCatching { WbiSigner.mixinKey("short", "short") }.exceptionOrNull() is IllegalArgumentException)
        assertTrue(runCatching { WbiSigner.sign(emptyMap(), "", 123) }.exceptionOrNull() is IllegalArgumentException)
    }
}
