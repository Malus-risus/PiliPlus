package com.example.piliplus.feature.browse

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Test

class FavoriteContentCardsTest {
    @Test fun articleLikesUseCompactNumbersAndPreserveDisplayStrings() {
        assertEquals("0", favoriteArticleLikeText(item("""{"stat":{"like":null}}""")))
        assertEquals("1.2万", favoriteArticleLikeText(item("""{"stat":{"like":"12000"}}""")))
        assertEquals("1亿", favoriteArticleLikeText(item("""{"stat":{"like":"100000000"}}""")))
        assertEquals("1.5万+", favoriteArticleLikeText(item("""{"stat":{"like":"1.5万+"}}""")))
    }

    @Test fun courseMarksKeepTheirOrderAndUsePipes() {
        assertEquals("限时免费|已完结", favoriteCourseMarksText(item("""{"marks":["限时免费","已完结"]}""")))
        assertEquals("", favoriteCourseMarksText(item("""{"marks":[]}""")))
        assertEquals("", favoriteCourseMarksText(item("{}")))
    }

    private fun item(raw: String) = BrowseItem(id = "1", title = "收藏", raw = Json.parseToJsonElement(raw).jsonObject)
}
