package com.example.piliplus.feature.browse

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BrowseCoverImageTest {
    @Test fun keepsOriginalNameWithoutQueryOrFragment() {
        val name = replyPictureName("https://i.test/a/图%201.JPEG?q=/x.png#y")
        assertEquals("图 1.JPEG", replyPictureFile(name, "jpg"))
        assertEquals("a.png", replyPictureFile("a", "png"))
        assertEquals("a.jpg.webp", replyPictureFile("a.jpg", "webp"))
        assertTrue(replyPictureFile("", "gif").endsWith(".gif"))
    }

    @Test fun rejectsTraversalAndEncodedSeparators() {
        for (path in listOf("../a.jpg", "%2e%2e/a.jpg", "..%2Fa.jpg", "..%5Ca.jpg")) {
            val error = runCatching { replyPictureName("https://i.test/$path") }.exceptionOrNull()
            assertTrue(path, error is IllegalArgumentException)
        }
    }
}
