package com.example.piliplus.feature.browse

import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class ReplyPicturesTest {
    @Test fun cancelledOrInvalidSelectionKeepsExistingPictures() {
        val existing = listOf("content://existing/1")
        assertEquals(ReplyPictureSelection(existing, emptyList()), selectReplyPictures(existing, emptyList()))
        val result = selectReplyPictures(existing, listOf(null))
        assertEquals(existing, result.uris)
        assertEquals(listOf("无法读取图片"), result.notices)
    }

    @Test fun selectionRejectsOverflowAndPreservesValidUris() {
        val existing = List(8) { "content://existing/$it" }
        val full = existing + "content://new/1"
        val result = selectReplyPictures(existing, listOf(null, "content://new/1", "content://extra/1", "content://extra/2"))
        assertEquals(full, result.uris)
        assertEquals(listOf("无法读取图片", "最多选择9张图片"), result.notices)
        assertEquals(ReplyPictureSelection(full, listOf("最多选择9张图片")), selectReplyPictures(full, listOf("content://extra/2")))
    }

    @Test fun replyPictureLimitMatchesPickerBaseline() {
        assertEquals(9, REPLY_PICTURE_LIMIT)
    }

    @Test fun uploadedPictureUsesReplyPayloadKeysAndDimensions() {
        val picture = replyPictureJson("https://i0.hdslb.com/bfs/new.jpg", 640, 480, JsonPrimitive(12_345.5))
        assertEquals("https://i0.hdslb.com/bfs/new.jpg", picture.getValue("img_src").jsonPrimitive.content)
        assertEquals("640", picture.getValue("img_width").jsonPrimitive.content)
        assertEquals("480", picture.getValue("img_height").jsonPrimitive.content)
        assertEquals("12345.5", picture.getValue("img_size").jsonPrimitive.content)
        assertEquals("https://i0.hdslb.com/bfs/new.jpg", replyPictureJson("//i0.hdslb.com/bfs/new.jpg", 1, 1, JsonPrimitive(1)).getValue("img_src").jsonPrimitive.content)
    }

    @Test fun uploadedPictureRejectsInvalidUrlOrDimensions() {
        assertThrows(IllegalArgumentException::class.java) { replyPictureJson("https://example.com/a.jpg", 0, 1, JsonPrimitive(1)) }
        assertThrows(IllegalArgumentException::class.java) { replyPictureJson("https://user@example.com/a.jpg", 1, 1, JsonPrimitive(1)) }
        assertThrows(IllegalArgumentException::class.java) { replyPictureJson("https://i0.hdslb.com/bfs/a.jpg", 1, 1, JsonPrimitive(0)) }
    }
}
