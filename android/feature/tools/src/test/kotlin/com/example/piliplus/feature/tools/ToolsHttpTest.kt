package com.example.piliplus.feature.tools

import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ToolsHttpTest {
    @Test fun queryEncodingPreservesExistingValuesAndStripsFragments() {
        assertEquals("https://example.test/path?original=a%2Bb&name=%E5%88%9D%E9%9F%B3%20%2B%20test", ToolsHttp.requestUrl(
            "https://example.test/path?original=a%2Bb#fragment", mapOf("name" to "初音 + test"),
        ))
        assertEquals("https", ToolsHttp.httpUri("HTTPS://example.test").scheme.lowercase())
        for (url in listOf("javascript:alert(1)", "file:///tmp/test", "https://user:pass@example.test", "https:///missing-host")) {
            assertTrue(runCatching { ToolsHttp.httpUri(url) }.isFailure)
        }
    }

    @Test fun responsesPreserveStatusMetadataAndDefaultRedirectsRemainExplicit() = runBlocking {
        val server = MockWebServer()
        server.start()
        try {
            server.enqueue(MockResponse.Builder().code(302).addHeader("Location", server.url("/target")).build())
            val response = ToolsHttp.request(server.url("/redirect").toString())
            assertEquals(302, response.status)
            assertEquals(1, server.requestCount)
            assertFalse(response.statusMessage.isNullOrEmpty())
            assertTrue(runCatching { response.requireSuccess() }.isFailure)
        } finally { server.close() }
    }

    @Test fun cancellationStillClosesRequestsWhileBodiesAreArriving() = runBlocking {
        val server = MockWebServer()
        server.start()
        try {
            server.enqueue(MockResponse.Builder().body("slow body").bodyDelay(5, TimeUnit.SECONDS).build())
            val request = async(Dispatchers.IO) { ToolsHttp.request(server.url("/slow").toString()) }
            assertTrue(server.takeRequest(5, TimeUnit.SECONDS) != null)
            withTimeout(2_000) { request.cancelAndJoin() }
            assertTrue(request.isCancelled)
        } finally { server.close() }
    }
}
