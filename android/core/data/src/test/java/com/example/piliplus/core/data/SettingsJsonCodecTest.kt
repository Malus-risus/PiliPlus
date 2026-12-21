package com.example.piliplus.core.data

import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class SettingsJsonCodecTest {
    @Test fun preservesBothFlutterBoxesAndUnknownKeys() {
        val source = """{"setting":{"themeMode":1,"sliderOffset":90,"alwaysExapndIntroPanel":true,"newUpstreamKey":[1,"x"]},"video":{"playSpeedDefault":1.25,"playRepeat":2}}"""
        val loaded = SettingsJsonCodec.decode(source)
        assertEquals(ThemeMode.DARK, loaded.themeMode)
        assertEquals(1.25f, loaded.playbackSpeed)
        assertEquals(JsonPrimitive(90), loaded.setting["sliderOffset"])
        assertEquals(loaded, SettingsJsonCodec.decode(SettingsJsonCodec.encode(loaded)))
    }
    @Test fun rejectsIncompleteBackupInsteadOfResettingTheOtherBox() {
        assertThrows(IllegalArgumentException::class.java) { SettingsJsonCodec.decode("""{"setting":{"themeMode":1}}""") }
        assertThrows(IllegalArgumentException::class.java) { SettingsJsonCodec.decode("[]") }
    }
    @Test fun typedPreferencesTolerateUnknownEnumAndBadNumericValues() {
        val loaded = SettingsJsonCodec.decode("""{"setting":{"themeMode":99,"textScale":"bad"},"video":{"playSpeedDefault":20}}""")
        assertEquals(ThemeMode.SYSTEM, loaded.themeMode)
        assertEquals(1f, loaded.textScale)
        assertEquals(4f, loaded.playbackSpeed)
    }
}
