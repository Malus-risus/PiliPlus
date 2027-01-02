package com.example.piliplus.feature.player

import com.example.piliplus.core.data.AppPreferences
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.*
import org.junit.Test

class LiveEmotePanelTest {
    private fun obj(json: String) = Json.parseToJsonElement(json).jsonObject

    @Test fun pagerRequiresStrictSlopAndHorizontalDominanceExceptForMouse() {
        assertFalse(acceptsLivePageDrag(14f, 0f, 14f, false))
        assertFalse(acceptsLivePageDrag(-15f, 5f, 14f, false))
        assertTrue(acceptsLivePageDrag(-15.1f, -5f, 14f, false))
        assertFalse(acceptsLivePageDrag(16f, 1f, 20f, false))
        assertTrue(acceptsLivePageDrag(2f, 20f, 14f, true))
        assertFalse(acceptsLivePageDrag(1f, 0f, 14f, true))
    }

    @Test fun onlyTypeThreeIsAnInputPackage() {
        assertTrue(obj("""{"pkg_type":3}""").isLiveEmoteInputPackage())
        for (pack in listOf("{}", """{"pkg_type":1}""", """{"pkg_type":4}""", """{"pkg_type":null}""")) {
            assertFalse(obj(pack).isLiveEmoteInputPackage())
        }
    }

    @Test fun firstEmoteSetsIndependentWidthAndHeightWithAMinimumScaleOfOne() {
        val pack = obj("""{"emoticons":[{"width":120,"height":40},{"width":480,"height":480}]}""")
        val first = pack.objects("emoticons").first()
        assertEquals(60f, first.liveEmoteScale("width") * 40, 0f)
        assertEquals(40f, first.liveEmoteScale("height") * 40, 0f)
        assertEquals(57f, first.liveEmoteScale("width") * 38, 0f)
        assertEquals(1f, obj("{}").liveEmoteScale("width"), 0f)
        assertEquals(1f, obj("""{"height":-80}""").liveEmoteScale("height"), 0f)
    }

    @Test fun gridUsesTheFlutterCeilingAndKeepsAtLeastOneColumn() {
        assertEquals(1, liveEmoteColumnCount(0f, 40f))
        assertEquals(2, liveEmoteColumnCount(96f, 40f))
        assertEquals(3, liveEmoteColumnCount(97f, 40f))
        assertEquals(5, liveEmoteColumnCount(336f, 60f))
    }

    @Test fun releaseRoundsToTheNearestPageUntilVelocityExceedsTheTolerance() {
        assertEquals(0, liveEmoteReleasePage(0.25, 20f, 3))
        assertEquals(1, liveEmoteReleasePage(0.25, 100f, 3))
        assertEquals(2, liveEmoteReleasePage(1.75, -20f, 3))
        assertEquals(1, liveEmoteReleasePage(1.75, -21f, 3))
        assertEquals(2, liveEmoteReleasePage(1.5, 0f, 3))
    }

    @Test fun releaseStaysInsideThePageRange() {
        assertEquals(0, liveEmoteReleasePage(0.0, -100f, 3))
        assertEquals(3, liveEmoteReleasePage(3.0, 100f, 3))
        assertEquals(0, liveEmoteReleasePage(0.0, 100f, 0))
    }

    @Test fun springSettingsAreConvertedToComposeStiffnessAndDampingRatio() {
        assertEquals(438.64908f to 1f, liveEmoteSpring(AppPreferences()))
        assertEquals(4f to 0.5f, liveEmoteSpring(AppPreferences(obj("""{"springDescription":[2,8,4]}"""))))
        assertEquals(438.64908f to 1f, liveEmoteSpring(AppPreferences(obj("""{"springDescription":[0,8,4]}"""))))
    }

    @Test fun previewUsesTheLabelSuffixWithoutChangingTheInputText() {
        assertEquals("微笑", "[粉丝团_微笑]".liveEmotePreviewLabel())
        assertEquals("微笑", "[活动|微笑]".liveEmotePreviewLabel())
        assertEquals("微笑", "[微笑]".liveEmotePreviewLabel())
        assertEquals("微笑", "微笑".liveEmotePreviewLabel())
    }

    @Test fun thumbnailPreservesFlutterQualityFloorsAndHttps() {
        assertNull(liveEmoteImageUrl("", 80, 10))
        assertEquals("https://i.example/a.png@10q.webp", liveEmoteImageUrl("//i.example/a.png", 1, 10))
        assertEquals("https://i.example/a.png@80q.webp", liveEmoteImageUrl("HTTP://i.example/a.png", 80, 10))
        assertEquals("https://i.example/a.png@60w_90q.webp", liveEmoteImageUrl("//i.example/a.png@60w.webp", 80, 90))
        assertEquals("https://i.example/a.png@100q.webp", liveEmoteImageUrl("//i.example/a.png", 80, 100))
        assertEquals("https://i.example/a.png", liveEmoteImageUrl("//i.example/a.png", 100, 10))
    }
}
