package com.example.piliplus.feature.browse

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Test

class FavoriteFoldersGridTest {
    @Test fun columnsRoundUpOnlyBeyondTheMaximumCellWidth() {
        assertEquals(1, favoriteFoldersColumnCount(0f, 240f))
        assertEquals(1, favoriteFoldersColumnCount(480f, 240f))
        assertEquals(2, favoriteFoldersColumnCount(480.5f, 240f))
        assertEquals(2, favoriteFoldersColumnCount(960f, 240f))
        assertEquals(3, favoriteFoldersColumnCount(960.5f, 240f))
        assertEquals(2, favoriteFoldersColumnCount(400f, 180f))
    }

    @Test fun invalidWidthPreferenceUsesTheFlutterDefault() {
        for (width in listOf(0f, -1f, Float.NaN, Float.POSITIVE_INFINITY)) {
            assertEquals(2, favoriteFoldersColumnCount(720f, width))
        }
    }

    @Test fun countUsesMediaCountWithoutAbbreviationOrGenericFallback() {
        assertEquals("123456个内容", favoriteFolderCountText(folder("""{"media_count":123456,"count":2}""")))
        assertEquals("0个内容", favoriteFolderCountText(folder("""{"media_count":null,"count":2}""")))
        assertEquals("0个内容", favoriteFolderCountText(folder("{}")))
    }

    @Test fun onlyTheLowAttributeBitDeterminesWhetherTheFolderIsPrivate() {
        assertEquals("公开", favoriteFolderVisibilityText(folder("{}")))
        assertEquals("公开", favoriteFolderVisibilityText(folder("""{"attr":null}""")))
        assertEquals("公开", favoriteFolderVisibilityText(folder("""{"attr":2}""")))
        assertEquals("私密", favoriteFolderVisibilityText(folder("""{"attr":3}""")))
        assertEquals("私密", favoriteFolderVisibilityText(folder("""{"attr":-1}""")))
    }

    @Test fun coverPreviewUsesFolderFieldsAndPreservesTheFolderDestination() {
        val item = folder("""{"id":9,"title":"旅行","cover":"//i0.hdslb.com/cover.jpg"}""")
        val preview = favoriteFolderCoverItem(item)

        assertEquals("旅行", preview.title)
        assertEquals("https://i0.hdslb.com/cover.jpg", preview.cover)
        assertEquals(item.destination, preview.destination)
        assertEquals(item.arguments, preview.arguments)
    }

    @Test fun missingCoverAndTitleNeverUseTheOwnerFaceOrFallbackTitle() {
        val item = folder("""{"name":"备用名称","upper":{"face":"//i0.hdslb.com/face.jpg"}}""")
        val preview = favoriteFolderCoverItem(item)

        assertEquals("", preview.title)
        assertEquals("", preview.cover)
        assertEquals("", favoriteFolderCoverItem(folder("{}")).title)
    }

    @Test fun refreshThresholdTracksTheFlutterDisplacement() {
        assertEquals(29.5f, favoriteFoldersRefreshThreshold(10f), 0f)
        assertEquals(34.5f, favoriteFoldersRefreshThreshold(20f), 0f)
        assertEquals(74.5f, favoriteFoldersRefreshThreshold(100f), 0f)
    }

    private fun folder(raw: String): BrowseItem = BrowseParsers.folder(Json.parseToJsonElement(raw).jsonObject)
}
