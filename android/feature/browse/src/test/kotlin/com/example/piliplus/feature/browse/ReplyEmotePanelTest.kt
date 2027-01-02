package com.example.piliplus.feature.browse

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ReplyEmotePanelTest {
    @Test fun parsesImageAndTextEmotesWithoutLeakingAnImageUrlForText() {
        val packages = parseReplyEmotePackages(Json.parseToJsonElement("""{"packages":[
            {"text":"普通表情","url":"https://i0.hdslb.com/package.png","type":1,
             "emote":[{"text":"[笑] ","url":"https://i0.hdslb.com/smile.png","meta":{"size":1}}]},
            {"text":"文字表情","type":4,"emote":[{"text":"[嗯] "}]},
            {"text":"大表情","url":"https://i0.hdslb.com/large-package.png","type":1,
             "emote":[{"text":"[大笑] ","url":"https://i0.hdslb.com/large.png"}]}
        ]}""").jsonObject)

        assertEquals(3, packages.size)
        assertEquals("https://i0.hdslb.com/package.png", packages[0].url)
        assertEquals("https://i0.hdslb.com/smile.png", packages[0].emotes.single().imageUrl)
        assertEquals(24, packages[0].emotes.single().size)
        assertNull(packages[1].emotes.single().imageUrl)
        assertNull(packages[1].emotes.single().size)
        assertEquals("[嗯] ", packages[1].emotes.single().text)
        assertEquals(42, packages[2].emotes.single().size)
    }

    @Test fun requestsTheReplyBusinessAndWebLocation() {
        assertEquals(mapOf("business" to "reply", "web_location" to "333.1245"), replyEmoteParameters())
    }

    @Test fun sizesGridColumnsByTheFlutterMaximumExtentRule() {
        assertEquals(5, replyEmoteColumnCount(300f, 60))
        assertEquals(3, replyEmoteColumnCount(300f, 100))
        assertEquals(1, replyEmoteColumnCount(20f, 100))
    }

    @Test fun previewPrefersAboveAndFlipsBelowWhenTopSpaceIsShort() {
        assertEquals(
            androidx.compose.ui.unit.IntOffset(65, 102),
            replyEmotePreviewPosition(IntRect(80, 130, 120, 170), IntSize(300, 500), IntSize(70, 20)),
        )
        assertEquals(
            androidx.compose.ui.unit.IntOffset(65, 38),
            replyEmotePreviewPosition(IntRect(80, 10, 120, 30), IntSize(300, 500), IntSize(70, 20)),
        )
    }

    @Test fun previewPositionClampsHorizontallyToWindow() {
        assertEquals(
            androidx.compose.ui.unit.IntOffset(230, 102),
            replyEmotePreviewPosition(IntRect(280, 130, 300, 170), IntSize(300, 500), IntSize(70, 20)),
        )
    }
}
