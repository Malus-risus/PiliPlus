package com.example.piliplus.core.data

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Test

class ReplyTreePreferenceTest {
    @Test fun foldDepthDefaultsToNoFoldingAndIgnoresVideoBox() {
        assertEquals(0, AppPreferences().foldDepth)
        val video = JsonObject(mapOf("foldDepth" to JsonPrimitive(7)))
        assertEquals(0, AppPreferences(video = video).foldDepth)
    }

    @Test fun flutterSliderDepthsRoundTripInSettings() {
        for (depth in 0..18) {
            val setting = JsonObject(mapOf("foldDepth" to JsonPrimitive(depth)))
            val encoded = SettingsJsonCodec.encode(AppPreferences(setting = setting))
            val restored = SettingsJsonCodec.decode(encoded)
            assertEquals(JsonPrimitive(depth), restored.setting["foldDepth"])
            assertEquals(depth, restored.foldDepth)
        }
    }
}
